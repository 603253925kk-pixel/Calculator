package com.cjy.gallery.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

data class DuplicateGroup(
    val items: List<MediaItem>,
    val kind: String, // exact / similar-image / similar-video
    val recommendedKeepId: Long
) {
    val reclaimableBytes: Long
        get() = items.filter { it.id != recommendedKeepId }.sumOf { it.size }
}

object DuplicateDetector {

    fun recommendedKeep(items: List<MediaItem>): MediaItem =
        items.sortedWith(
            compareByDescending<MediaItem> { it.width.toLong() * it.height }
                .thenByDescending { it.size }
                .thenBy { it.dateAdded }
        ).first()

    /**
     * Incremental detection over the index cache. Hashes computed lazily and
     * cached in IndexDb, so repeat runs are fast.
     */
    suspend fun detect(
        context: Context,
        items: List<MediaItem>,
        index: IndexDb,
        onProgress: (String, Float) -> Unit = { _, _ -> }
    ): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        val groups = mutableListOf<DuplicateGroup>()
        val grouped = mutableSetOf<Long>()

        // 1) Exact duplicates: same size -> SHA-256
        onProgress("计算文件指纹", 0.1f)
        val bySize = items.groupBy { it.size }.filter { it.value.size > 1 && it.key > 0 }
        val totalToHash = bySize.values.sumOf { it.size }.coerceAtLeast(1)
        var hashed = 0
        val byHash = mutableMapOf<String, MutableList<MediaItem>>()
        for ((_, sameSize) in bySize) {
            for (item in sameSize) {
                coroutineContext.ensureActive()
                val path = item.filePath ?: continue
                val entry = index.get(path)
                var sha = entry?.sha256
                if (sha == null) {
                    sha = Hashing.sha256(File(path))
                    if (sha != null) index.updateHash(path, sha, null, null)
                }
                hashed++
                onProgress("计算文件指纹", 0.1f + 0.3f * hashed / totalToHash)
                if (sha != null) byHash.getOrPut(sha) { mutableListOf() }.add(item)
            }
        }
        byHash.values.filter { it.size > 1 }.forEach { dupes ->
            groups.add(DuplicateGroup(dupes, "exact", recommendedKeep(dupes).id))
            dupes.forEach { grouped.add(it.id) }
        }

        // 2) Similar images: pHash Hamming distance <= 6
        onProgress("分析相似图片", 0.5f)
        val images = items.filter { !it.isVideo && it.id !in grouped }
        val imageHashes = mutableListOf<Pair<MediaItem, Long>>()
        images.forEachIndexed { idx, item ->
            coroutineContext.ensureActive()
            val path = item.filePath
            var ph = path?.let { index.get(it)?.phash }
            if (ph == null) {
                val bmp = try {
                    if (path != null) BitmapFactory.decodeFile(path)
                    else context.contentResolver.openInputStream(item.uri)?.use {
                        BitmapFactory.decodeStream(it)
                    }
                } catch (e: Exception) {
                    null
                }
                if (bmp != null) {
                    ph = Hashing.phash(bmp)
                    bmp.recycle()
                    if (path != null) index.updateHash(path, null, ph, null)
                }
            }
            if (ph != null) imageHashes.add(item to ph)
            onProgress("分析相似图片", 0.5f + 0.25f * (idx + 1) / images.size.coerceAtLeast(1))
        }
        val usedImg = mutableSetOf<Long>()
        for (i in imageHashes.indices) {
            val (a, ha) = imageHashes[i]
            if (a.id in usedImg) continue
            val group = mutableListOf(a)
            for (j in i + 1 until imageHashes.size) {
                val (b, hb) = imageHashes[j]
                if (b.id in usedImg) continue
                if (Hashing.hamming(ha, hb) <= 6) group.add(b)
            }
            if (group.size > 1) {
                groups.add(DuplicateGroup(group, "similar-image", recommendedKeep(group).id))
                group.forEach { usedImg.add(it.id); grouped.add(it.id) }
            }
        }

        // 3) Similar videos: duration ±1s + frame pHashes at 10/50/90%
        onProgress("分析相似视频", 0.8f)
        val videos = items.filter { it.isVideo && it.id !in grouped && it.durationMs > 0 }
        val videoPrints = mutableListOf<Pair<MediaItem, List<Long>>>()
        videos.forEachIndexed { idx, item ->
            coroutineContext.ensureActive()
            val path = item.filePath
            var vp = path?.let { index.get(it)?.vphash }
            if (vp == null) {
                val prints = videoFingerprint(context, item)
                if (prints.isNotEmpty()) {
                    vp = prints.joinToString(",")
                    if (path != null) index.updateHash(path, null, null, vp)
                }
            }
            if (vp != null) {
                videoPrints.add(
                    item to vp.split(",").mapNotNull { it.toLongOrNull() }
                )
            }
            onProgress("分析相似视频", 0.8f + 0.2f * (idx + 1) / videos.size.coerceAtLeast(1))
        }
        val usedVid = mutableSetOf<Long>()
        for (i in videoPrints.indices) {
            val (a, pa) = videoPrints[i]
            if (a.id in usedVid) continue
            val group = mutableListOf(a)
            for (j in i + 1 until videoPrints.size) {
                val (b, pb) = videoPrints[j]
                if (b.id in usedVid) continue
                if (kotlin.math.abs(a.durationMs - b.durationMs) > 1000) continue
                val sizeRatio = minOf(a.size, b.size).toDouble() /
                    maxOf(a.size, b.size).coerceAtLeast(1)
                if (sizeRatio < 0.5) continue
                val matches = pa.zip(pb).count { (x, y) -> Hashing.hamming(x, y) <= 8 }
                if (matches >= 2) group.add(b)
            }
            if (group.size > 1) {
                groups.add(DuplicateGroup(group, "similar-video", recommendedKeep(group).id))
                group.forEach { usedVid.add(it.id) }
            }
        }

        onProgress("完成", 1f)
        groups.sortedByDescending { it.reclaimableBytes }
    }

    private fun videoFingerprint(context: Context, item: MediaItem): List<Long> {
        val r = MediaMetadataRetriever()
        return try {
            if (item.filePath != null) r.setDataSource(item.filePath)
            else r.setDataSource(context, item.uri)
            val durUs = item.durationMs * 1000
            listOf(0.1, 0.5, 0.9).mapNotNull { frac ->
                val bmp = r.getFrameAtTime(
                    (durUs * frac).toLong(),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                )
                bmp?.let {
                    val h = Hashing.phash(it)
                    it.recycle()
                    h
                }
            }
        } catch (e: Exception) {
            emptyList()
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
    }
}
