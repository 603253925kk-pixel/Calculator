package com.cjy.gallery.data

/** A photo/video/folder entry from a cloud drive. */
data class CloudItem(
    val id: String,               // Baidu fs_id or Drive file id or path
    val name: String,
    val isFolder: Boolean,
    val isVideo: Boolean,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val path: String,             // Baidu: full path; Drive: id-based (parent chain handled by UI)
    val thumbUrl: String? = null,
    val mimeType: String = ""
)

enum class CloudProvider { BAIDU, DRIVE }

fun isVideoName(name: String): Boolean {
    val lower = name.lowercase()
    return listOf(".mp4", ".mkv", ".mov", ".avi", ".webm", ".m4v", ".3gp", ".ts", ".flv")
        .any { lower.endsWith(it) }
}

fun isImageName(name: String): Boolean {
    val lower = name.lowercase()
    return listOf(".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp", ".heic", ".heif", ".avif")
        .any { lower.endsWith(it) }
}

fun isMediaName(name: String): Boolean = isVideoName(name) || isImageName(name)
