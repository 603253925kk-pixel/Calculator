package com.cjy.gallery.data

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val isVideo: Boolean,
    val dateTakenMs: Long,
    val dateAddedSec: Long,
    val bucketId: Long,
    val bucketName: String,
    val relativePath: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val isFavorite: Boolean,
    val isTrashed: Boolean
) {
    val displayDateMs: Long get() = if (dateTakenMs > 0) dateTakenMs else dateAddedSec * 1000
}

data class Album(
    val bucketId: Long,
    val name: String,
    val count: Int,
    val coverUri: Uri?,
    val relativePath: String
)

object MediaRepository {

    private val PROJECTION = arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.MEDIA_TYPE,
        MediaStore.Files.FileColumns.DATE_TAKEN,
        MediaStore.Files.FileColumns.DATE_ADDED,
        MediaStore.Files.FileColumns.BUCKET_ID,
        MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
        MediaStore.Files.FileColumns.RELATIVE_PATH,
        MediaStore.Files.FileColumns.DURATION,
        MediaStore.Files.FileColumns.SIZE,
        MediaStore.Files.FileColumns.IS_FAVORITE,
        MediaStore.Files.FileColumns.IS_TRASHED
    )

    private fun collectionUri(): Uri =
        if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Files.getContentUri("external")
        }

    suspend fun loadMedia(context: Context, trashedOnly: Boolean = false): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<MediaItem>()
            val selection =
                "(${MediaStore.Files.FileColumns.MEDIA_TYPE}=${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}" +
                    " OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"
            val args = Bundle().apply {
                putString(ContentResolverQueryArgs.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(
                    ContentResolverQueryArgs.QUERY_ARG_SORT_COLUMNS,
                    arrayOf(MediaStore.Files.FileColumns.DATE_TAKEN, MediaStore.Files.FileColumns.DATE_ADDED)
                )
                putInt(
                    ContentResolverQueryArgs.QUERY_ARG_SORT_DIRECTION,
                    ContentResolverQueryArgs.QUERY_SORT_DIRECTION_DESCENDING
                )
                if (Build.VERSION.SDK_INT >= 30) {
                    putInt(
                        MediaStore.QUERY_ARG_MATCH_TRASHED,
                        if (trashedOnly) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE
                    )
                }
            }
            context.contentResolver.query(collectionUri(), PROJECTION, args, null)?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val typeIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val takenIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_TAKEN)
                val addedIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
                val bucketIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_ID)
                val bucketNameIdx =
                    c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
                val relIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH)
                val durIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DURATION)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val favIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.IS_FAVORITE)
                val trashIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.IS_TRASHED)
                while (c.moveToNext()) {
                    val id = c.getLong(idIdx)
                    val isVideo =
                        c.getInt(typeIdx) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    val base = if (isVideo) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }
                    items.add(
                        MediaItem(
                            id = id,
                            uri = ContentUris.withAppendedId(base, id),
                            name = c.getString(nameIdx) ?: "",
                            isVideo = isVideo,
                            dateTakenMs = if (c.isNull(takenIdx)) 0 else c.getLong(takenIdx),
                            dateAddedSec = c.getLong(addedIdx),
                            bucketId = c.getLong(bucketIdx),
                            bucketName = c.getString(bucketNameIdx) ?: "未知相册",
                            relativePath = c.getString(relIdx) ?: "",
                            durationMs = if (c.isNull(durIdx)) 0 else c.getLong(durIdx),
                            sizeBytes = c.getLong(sizeIdx),
                            isFavorite = c.getInt(favIdx) == 1,
                            isTrashed = c.getInt(trashIdx) == 1
                        )
                    )
                }
            }
            items.sortedByDescending { it.displayDateMs }
        }

    fun albumsOf(items: List<MediaItem>): List<Album> =
        items.groupBy { it.bucketId }.map { (bucketId, list) ->
            Album(
                bucketId = bucketId,
                name = list.first().bucketName,
                count = list.size,
                coverUri = list.first().uri,
                relativePath = list.first().relativePath
            )
        }.sortedByDescending { it.count }

    /** Returns a PendingIntent the caller must launch, or null if done directly. */
    fun trashRequest(context: Context, uris: List<Uri>, trash: Boolean): PendingIntent? {
        if (Build.VERSION.SDK_INT >= 30) {
            return MediaStore.createTrashRequest(context.contentResolver, uris, trash)
        }
        // API 29 fallback: direct delete only when un-trashing is impossible; delete outright
        if (trash) {
            uris.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        }
        return null
    }

    fun favoriteRequest(context: Context, uris: List<Uri>, favorite: Boolean): PendingIntent? {
        if (Build.VERSION.SDK_INT >= 30) {
            return MediaStore.createFavoriteRequest(context.contentResolver, uris, favorite)
        }
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.IS_FAVORITE, if (favorite) 1 else 0)
        }
        uris.forEach { runCatching { context.contentResolver.update(it, values, null, null) } }
        return null
    }

    fun deleteRequest(context: Context, uris: List<Uri>): PendingIntent? {
        if (Build.VERSION.SDK_INT >= 30) {
            return MediaStore.createDeleteRequest(context.contentResolver, uris)
        }
        uris.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        return null
    }

    /**
     * Move items to a relative path (album). Tries direct update first;
     * if the platform requires consent, returns a write-request PendingIntent
     * after staging the update in [pendingMove] so the caller can retry.
     */
    var pendingMove: Pair<List<Uri>, String>? = null

    fun moveToAlbum(context: Context, uris: List<Uri>, relativePath: String): PendingIntent? {
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, relativePath)
        }
        var needsConsent = false
        uris.forEach { uri ->
            try {
                val rows = context.contentResolver.update(uri, values, null, null)
                if (rows == 0) needsConsent = true
            } catch (e: SecurityException) {
                needsConsent = true
            }
        }
        if (!needsConsent) return null
        if (Build.VERSION.SDK_INT >= 30) {
            pendingMove = uris to relativePath
            return MediaStore.createWriteRequest(context.contentResolver, uris)
        }
        return null
    }

    fun retryPendingMove(context: Context) {
        val (uris, path) = pendingMove ?: return
        pendingMove = null
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, path)
        }
        uris.forEach { runCatching { context.contentResolver.update(it, values, null, null) } }
    }

    fun canManageMedia(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 31 && MediaStore.canManageMedia(context)
}

/** Local alias so we do not need an extra import cycle in the Bundle query above. */
private object ContentResolverQueryArgs {
    const val QUERY_ARG_SQL_SELECTION = android.content.ContentResolver.QUERY_ARG_SQL_SELECTION
    const val QUERY_ARG_SORT_COLUMNS = android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS
    const val QUERY_ARG_SORT_DIRECTION = android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION
    const val QUERY_SORT_DIRECTION_DESCENDING =
        android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING
}
