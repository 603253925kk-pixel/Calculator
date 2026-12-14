package com.cjy.gallery.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.security.MessageDigest

/**
 * Lightweight SQLite index cache for fast repeat scans.
 * Keyed by absolute path; stores size/mtime for stat-compare plus
 * lazily computed hashes (SHA-256 for exact dupes, pHash for similar).
 */
class IndexDb(context: Context) : SQLiteOpenHelper(context, "gallery_index.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE files(
                path TEXT PRIMARY KEY,
                size INTEGER NOT NULL,
                mtime INTEGER NOT NULL,
                is_video INTEGER NOT NULL,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                width INTEGER NOT NULL DEFAULT 0,
                height INTEGER NOT NULL DEFAULT 0,
                sha256 TEXT,
                phash INTEGER,
                vphash TEXT,
                playable INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_files_sha ON files(sha256)")
        db.execSQL("CREATE INDEX idx_files_size ON files(size)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}

    data class Entry(
        val path: String,
        val size: Long,
        val mtime: Long,
        val isVideo: Boolean,
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val sha256: String?,
        val phash: Long?,
        val vphash: String?,
        val playable: Boolean
    )

    fun get(path: String): Entry? {
        readableDatabase.query(
            "files", null, "path=?", arrayOf(path), null, null, null
        ).use { c ->
            if (!c.moveToFirst()) return null
            return Entry(
                path = c.getString(0),
                size = c.getLong(1),
                mtime = c.getLong(2),
                isVideo = c.getInt(3) == 1,
                durationMs = c.getLong(4),
                width = c.getInt(5),
                height = c.getInt(6),
                sha256 = if (c.isNull(7)) null else c.getString(7),
                phash = if (c.isNull(8)) null else c.getLong(8),
                vphash = if (c.isNull(9)) null else c.getString(9),
                playable = c.getInt(10) == 1
            )
        }
    }

    fun put(e: Entry) {
        val cv = ContentValues().apply {
            put("path", e.path)
            put("size", e.size)
            put("mtime", e.mtime)
            put("is_video", if (e.isVideo) 1 else 0)
            put("duration_ms", e.durationMs)
            put("width", e.width)
            put("height", e.height)
            e.sha256?.let { put("sha256", it) }
            e.phash?.let { put("phash", it) }
            e.vphash?.let { put("vphash", it) }
            put("playable", if (e.playable) 1 else 0)
        }
        writableDatabase.insertWithOnConflict(
            "files", null, cv, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun updateHash(path: String, sha256: String?, phash: Long?, vphash: String?) {
        val cv = ContentValues()
        sha256?.let { cv.put("sha256", it) }
        phash?.let { cv.put("phash", it) }
        vphash?.let { cv.put("vphash", it) }
        if (cv.size() > 0) {
            writableDatabase.update("files", cv, "path=?", arrayOf(path))
        }
    }

    fun all(): List<Entry> {
        val out = mutableListOf<Entry>()
        readableDatabase.query("files", null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Entry(
                        path = c.getString(0),
                        size = c.getLong(1),
                        mtime = c.getLong(2),
                        isVideo = c.getInt(3) == 1,
                        durationMs = c.getLong(4),
                        width = c.getInt(5),
                        height = c.getInt(6),
                        sha256 = if (c.isNull(7)) null else c.getString(7),
                        phash = if (c.isNull(8)) null else c.getLong(8),
                        vphash = if (c.isNull(9)) null else c.getString(9),
                        playable = c.getInt(10) == 1
                    )
                )
            }
        }
        return out
    }

    fun deleteMissing(existingPaths: Set<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val allPaths = mutableListOf<String>()
            db.query("files", arrayOf("path"), null, null, null, null, null).use { c ->
                while (c.moveToNext()) allPaths.add(c.getString(0))
            }
            allPaths.filter { it !in existingPaths }.forEach { p ->
                db.delete("files", "path=?", arrayOf(p))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

object Hashing {
    fun sha256(file: File): String? {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r < 0) break
                    md.update(buf, 0, r)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            null
        }
    }

    /** 64-bit perceptual hash (DCT pHash) of a bitmap. */
    fun phash(bitmap: android.graphics.Bitmap): Long {
        val size = 32
        val small = android.graphics.Bitmap.createScaledBitmap(bitmap, size, size, true)
        val gray = Array(size) { DoubleArray(size) }
        for (y in 0 until size) {
            for (x in 0 until size) {
                val p = small.getPixel(x, y)
                gray[y][x] = 0.299 * android.graphics.Color.red(p) +
                    0.587 * android.graphics.Color.green(p) +
                    0.114 * android.graphics.Color.blue(p)
            }
        }
        // DCT
        val dct = Array(size) { DoubleArray(size) }
        for (v in 0 until size) {
            for (u in 0 until size) {
                var sum = 0.0
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        sum += gray[y][x] *
                            kotlin.math.cos((2 * x + 1) * u * Math.PI / (2 * size)) *
                            kotlin.math.cos((2 * y + 1) * v * Math.PI / (2 * size))
                    }
                }
                dct[v][u] = sum
            }
        }
        val low = mutableListOf<Double>()
        for (v in 0 until 8) for (u in 0 until 8) {
            if (v == 0 && u == 0) continue
            low.add(dct[v][u])
        }
        val sorted = low.sorted()
        val median = sorted[sorted.size / 2]
        var hash = 0L
        var bit = 0
        for (v in 0 until 8) for (u in 0 until 8) {
            if (v == 0 && u == 0) continue
            if (dct[v][u] > median) hash = hash or (1L shl bit)
            bit++
        }
        return hash
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}
