package com.cjy.gallery.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Broad file discovery: download dirs + SAF folders + format sniffing.
 * MediaStore misses many Thunder/Baidu downloads; this scanner finds them.
 */
object FormatSupport {
    val videoExts = setOf(
        "mp4", "mkv", "avi", "mov", "webm", "ts", "m2ts", "flv", "wmv",
        "rmvb", "3gp", "mpg", "mpeg", "vob", "asf", "f4v", "m4v", "m3u8"
    )
    val imageExts = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif",
        "bmp", "tiff", "tif", "dng"
    )
    /** Containers ExoPlayer (Media3) has extractors for. */
    val playableVideoExts = setOf(
        "mp4", "mkv", "mov", "webm", "ts", "m2ts", "3gp", "m4v", "f4v", "m3u8", "avi", "flv"
    )
    /** Listed but not playable in ExoPlayer (no extractor / legacy codecs). */
    val listOnlyVideoExts = setOf("wmv", "rmvb", "vob", "asf", "mpg", "mpeg")

    fun extOf(name: String): String =
        name.substringAfterLast('.', "").lowercase()

    fun isVideoName(name: String): Boolean = extOf(name) in videoExts
    fun isImageName(name: String): Boolean = extOf(name) in imageExts

    fun isPlayableVideo(name: String): Boolean = extOf(name) in playableVideoExts

    /** Sniff container by header when extension is missing/wrong. Returns ext or null. */
    fun sniffExt(file: File): String? {
        return try {
            val head = ByteArray(16)
            file.inputStream().use { it.read(head) }
            val h = head
            fun ascii(from: Int, len: Int) = String(h, from, len, Charsets.US_ASCII)
            when {
                ascii(4, 4) == "ftyp" -> "mp4"
                h[0] == 0x1A.toByte() && h[1] == 0x45.toByte() &&
                    h[2] == 0xDF.toByte() && h[3] == 0xA3.toByte() -> "mkv"
                ascii(0, 4) == "RIFF" && ascii(8, 4) == "AVI " -> "avi"
                ascii(0, 3) == "FLV" -> "flv"
                h[0] == 0x47.toByte() -> "ts"
                ascii(0, 7) == "#EXTM3U" -> "m3u8"
                h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() -> "jpg"
                h[0] == 0x89.toByte() && ascii(1, 3) == "PNG" -> "png"
                ascii(0, 4) == "RIFF" && ascii(8, 4) == "WEBP" -> "webp"
                ascii(0, 3) == "GIF" -> "gif"
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }
}

data class ScannedFile(
    val file: File?,
    val uri: Uri,
    val name: String,
    val size: Long,
    val mtime: Long,
    val isVideo: Boolean,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val playable: Boolean,
    val badge: String?
)

object FileScanner {

    fun downloadDirs(): List<File> {
        val root = Environment.getExternalStorageDirectory()
        val candidates = listOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            File(root, "Download"),
            File(root, "Xunlei"),
            File(root, "Thunder"),
            File(root, "迅雷下载"),
            File(root, "BaiduNetdisk"),
            File(root, "百度网盘"),
            File(root, "Android/data/com.xunlei.downloadprovider/files/Download"),
            File(root, "Android/data/com.baidu.netdisk/files"),
            File(root, "Android/data/com.baidu.netdisk/files/Download")
        )
        return candidates.filter { it.exists() && it.isDirectory }
    }

    suspend fun scanFileDirs(
        dirs: List<File>,
        index: IndexDb,
        onFound: suspend (List<ScannedFile>) -> Unit
    ) = withContext(Dispatchers.IO) {
        val batch = mutableListOf<ScannedFile>()
        for (dir in dirs) {
            walk(dir, index, batch) {
                if (batch.size >= 50) {
                    val copy = batch.toList()
                    batch.clear()
                    onFound(copy)
                }
            }
        }
        if (batch.isNotEmpty()) onFound(batch.toList())
    }

    private suspend fun walk(
        dir: File,
        index: IndexDb,
        batch: MutableList<ScannedFile>,
        flushCheck: suspend () -> Unit
    ) {
        coroutineContext.ensureActive()
        val children = try {
            dir.listFiles()
        } catch (e: Exception) {
            null
        } ?: return
        for (child in children) {
            if (child.isDirectory) {
                walk(child, index, batch, flushCheck)
            } else {
                scanOne(child, index)?.let { batch.add(it) }
                flushCheck()
            }
        }
    }

    private fun scanOne(file: File, index: IndexDb): ScannedFile? {
        var ext = FormatSupport.extOf(file.name)
        var isVideo = ext in FormatSupport.videoExts
        var isImage = ext in FormatSupport.imageExts
        if (!isVideo && !isImage) {
            val sniffed = FormatSupport.sniffExt(file) ?: return null
            ext = sniffed
            isVideo = ext in FormatSupport.videoExts
            isImage = ext in FormatSupport.imageExts
            if (!isVideo && !isImage) return null
        }
        val size = file.length()
        val mtime = file.lastModified()
        val cached = index.get(file.absolutePath)
        if (cached != null && cached.size == size && cached.mtime == mtime) {
            return ScannedFile(
                file, Uri.fromFile(file), file.name, size, mtime, cached.isVideo,
                cached.durationMs, cached.width, cached.height, cached.playable,
                badgeFor(ext, cached.playable, file)
            )
        }
        var duration = 0L
        var w = 0
        var h = 0
        var playable = if (isVideo) FormatSupport.isPlayableVideo(file.name) else true
        if (isVideo) {
            if (ext == "m3u8") {
                val parsed = M3u8Parser.parseLocal(file)
                duration = parsed.durationMs
                playable = parsed.complete
            } else {
                val probed = probeVideo(file)
                duration = probed.first
                w = probed.second
                h = probed.third
                if (duration == 0L && playable) {
                    // keep playable=true; ExoPlayer may still play it
                }
            }
        } else {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            w = opts.outWidth
            h = opts.outHeight
            if (w <= 0 && ext in setOf("tiff", "tif", "dng")) playable = false
        }
        index.put(
            IndexDb.Entry(
                file.absolutePath, size, mtime, isVideo, duration, w, h,
                null, null, null, playable
            )
        )
        return ScannedFile(
            file, Uri.fromFile(file), file.name, size, mtime, isVideo,
            duration, w, h, playable, badgeFor(ext, playable, file)
        )
    }

    private fun badgeFor(ext: String, playable: Boolean, file: File): String? = when {
        ext == "m3u8" && !playable -> "分片不完整"
        ext in FormatSupport.listOnlyVideoExts -> "格式可能不支持"
        !playable -> "可能无法播放"
        else -> null
    }

    fun probeVideo(file: File): Triple<Long, Int, Int> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            Triple(d, w, h)
        } catch (e: Exception) {
            Triple(0L, 0, 0)
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
    }

    suspend fun scanSafTree(
        context: Context,
        treeUri: Uri,
        onFound: suspend (List<ScannedFile>) -> Unit
    ) = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext
        val batch = mutableListOf<ScannedFile>()
        suspend fun walkDoc(doc: DocumentFile) {
            coroutineContext.ensureActive()
            if (doc.isDirectory) {
                doc.listFiles().forEach { walkDoc(it) }
            } else {
                val name = doc.name ?: return
                val isVideo = FormatSupport.isVideoName(name)
                val isImage = FormatSupport.isImageName(name)
                if (!isVideo && !isImage) return
                val playable = if (isVideo) FormatSupport.isPlayableVideo(name) else true
                batch.add(
                    ScannedFile(
                        null, doc.uri, name, doc.length(), doc.lastModified(),
                        isVideo, 0, 0, 0, playable,
                        if (!playable) "格式可能不支持" else null
                    )
                )
                if (batch.size >= 50) {
                    onFound(batch.toList())
                    batch.clear()
                }
            }
        }
        walkDoc(root)
        if (batch.isNotEmpty()) onFound(batch.toList())
    }
}

object M3u8Parser {
    data class Result(val durationMs: Long, val complete: Boolean, val segmentCount: Int)

    fun parseLocal(file: File): Result {
        return try {
            val text = file.readText()
            parseText(text) { seg ->
                File(file.parentFile, seg).exists()
            }
        } catch (e: Exception) {
            Result(0, false, 0)
        }
    }

    fun parseText(text: String, segmentExists: (String) -> Boolean): Result {
        var durationSec = 0.0
        var segments = 0
        var missing = 0
        var pendingInf: Double? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:") -> {
                    pendingInf = line.removePrefix("#EXTINF:")
                        .substringBefore(",").toDoubleOrNull()
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    segments++
                    durationSec += pendingInf ?: 0.0
                    pendingInf = null
                    if (!line.startsWith("http") && !segmentExists(line)) missing++
                }
            }
        }
        return Result((durationSec * 1000).toLong(), missing == 0 && segments > 0, segments)
    }
}
