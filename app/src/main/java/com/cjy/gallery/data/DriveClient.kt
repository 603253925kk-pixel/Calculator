package com.cjy.gallery.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Google Drive via Drive API v3 REST.
 * Auth: AuthorizationClient (play-services-auth) with scopes
 * drive.readonly + drive.file; access token stored in CloudStore.
 */
object DriveClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun authRequest(context: Context, url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${CloudStore.driveAccessToken(context)}")

    /** List folders + media files inside [parentId] ("root" for top level). */
    suspend fun listFolder(context: Context, parentId: String): Result<List<CloudItem>> =
        withContext(Dispatchers.IO) {
            try {
                val q = "'$parentId' in parents and trashed=false"
                val fields = "files(id,name,mimeType,size,modifiedTime,thumbnailLink,videoMediaMetadata)"
                val url = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}" +
                    "&fields=${enc(fields)}&orderBy=folder,modifiedTime desc&pageSize=200"
                val json = http.newCall(authRequest(context, url).build()).execute().use { resp ->
                    val body = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) throw Exception("Drive ${resp.code}: $body")
                    JSONObject(body)
                }
                val files = json.optJSONArray("files")
                val items = mutableListOf<CloudItem>()
                if (files != null) {
                    for (i in 0 until files.length()) {
                        val o = files.getJSONObject(i)
                        val mime = o.optString("mimeType")
                        val isFolder = mime == "application/vnd.google-apps.folder"
                        val isVideo = mime.startsWith("video/")
                        val isImage = mime.startsWith("image/")
                        if (!isFolder && !isVideo && !isImage) continue
                        items.add(
                            CloudItem(
                                id = o.optString("id"),
                                name = o.optString("name"),
                                isFolder = isFolder,
                                isVideo = isVideo,
                                sizeBytes = o.optString("size").toLongOrNull() ?: 0,
                                modifiedMs = parseRfc3339(o.optString("modifiedTime")),
                                path = o.optString("id"),
                                thumbUrl = o.optString("thumbnailLink").ifEmpty { null },
                                mimeType = mime
                            )
                        )
                    }
                }
                Result.success(items)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun mediaUrl(fileId: String): String =
        "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"

    fun authHeaders(context: Context): Map<String, String> =
        mapOf("Authorization" to "Bearer ${CloudStore.driveAccessToken(context)}")

    /** Creates (or returns) the backup folder "娜娜相册备份" under root. */
    suspend fun ensureBackupFolder(context: Context): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val q = "name='娜娜相册备份' and mimeType='application/vnd.google-apps.folder' and trashed=false"
                val searchUrl = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}&fields=files(id)"
                val found = http.newCall(authRequest(context, searchUrl).build()).execute()
                    .use { resp -> JSONObject(resp.body?.string() ?: "{}") }
                val existing = found.optJSONArray("files")?.optJSONObject(0)?.optString("id")
                if (!existing.isNullOrEmpty()) return@withContext Result.success(existing)

                val meta = JSONObject()
                    .put("name", "娜娜相册备份")
                    .put("mimeType", "application/vnd.google-apps.folder")
                    .toString()
                val req = authRequest(context, "https://www.googleapis.com/drive/v3/files")
                    .post(meta.toRequestBody("application/json".toMediaType()))
                    .build()
                val created = http.newCall(req).execute().use { resp ->
                    val body = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) throw Exception("Drive ${resp.code}: $body")
                    JSONObject(body)
                }
                Result.success(created.optString("id"))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /** Multipart upload of a local file into [folderId]. */
    suspend fun uploadFile(
        context: Context,
        file: File,
        folderId: String,
        mimeType: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val meta = JSONObject()
                .put("name", file.name)
                .put("parents", org.json.JSONArray().put(folderId))
                .toString()
            val fileBody = object : RequestBody() {
                override fun contentType() = mimeType.toMediaType()
                override fun contentLength(): Long = file.length()
                override fun writeTo(sink: okio.BufferedSink) {
                    file.inputStream().use { input: InputStream ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            sink.write(buf, 0, r)
                        }
                    }
                }
            }
            val body = MultipartBody.Builder()
                .setType(MultipartBody.MIXED)
                .addPart(meta.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .addPart(fileBody)
                .build()
            val req = authRequest(
                context,
                "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart"
            ).post(body).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw Exception("Drive 上传失败 ${resp.code}: ${resp.body?.string()}")
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseRfc3339(s: String): Long {
        if (s.isEmpty()) return 0
        return try {
            java.time.Instant.parse(s).toEpochMilli()
        } catch (e: Exception) {
            0
        }
    }
}
