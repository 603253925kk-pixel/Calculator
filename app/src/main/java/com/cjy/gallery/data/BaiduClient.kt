package com.cjy.gallery.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Baidu Netdisk （百度网盘） via Baidu Open Platform OAuth2 + xpan APIs.
 *
 * The user registers their own developer app at https://openapi.baidu.com and
 * pastes Client ID / Secret in settings. Default third-party scope is
 * /apps/<appname>/ ; browsing starts at root so full-access accounts work too.
 */
object BaiduClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    const val REDIRECT_URI = "oob"

    fun authorizeUrl(clientId: String): String =
        "https://openapi.baidu.com/oauth/2.0/authorize?response_type=code" +
            "&client_id=${enc(clientId)}&redirect_uri=$REDIRECT_URI" +
            "&scope=basic,netdisk&display=mobile"

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    suspend fun exchangeCode(context: Context, code: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val clientId = CloudStore.baiduClientId(context)
                val secret = CloudStore.baiduClientSecret(context)
                val url = "https://openapi.baidu.com/oauth/2.0/token?grant_type=authorization_code" +
                    "&code=${enc(code.trim())}&client_id=${enc(clientId)}" +
                    "&client_secret=${enc(secret)}&redirect_uri=$REDIRECT_URI"
                val json = getJson(url)
                val access = json.optString("access_token")
                if (access.isEmpty()) {
                    return@withContext Result.failure(
                        Exception(json.optString("error_description", "换取令牌失败"))
                    )
                }
                CloudStore.saveBaiduTokens(
                    context,
                    access,
                    json.optString("refresh_token"),
                    json.optLong("expires_in", 2592000)
                )
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private suspend fun refreshIfNeeded(context: Context): String {
        val token = CloudStore.baiduAccessToken(context)
        val expiry = CloudStore.baiduTokenExpiryMs(context)
        if (token.isNotEmpty() && System.currentTimeMillis() < expiry - 60_000) return token
        val refresh = CloudStore.baiduRefreshToken(context)
        if (refresh.isEmpty()) return token
        return try {
            val url = "https://openapi.baidu.com/oauth/2.0/token?grant_type=refresh_token" +
                "&refresh_token=${enc(refresh)}" +
                "&client_id=${enc(CloudStore.baiduClientId(context))}" +
                "&client_secret=${enc(CloudStore.baiduClientSecret(context))}"
            val json = getJson(url)
            val access = json.optString("access_token")
            if (access.isNotEmpty()) {
                CloudStore.saveBaiduTokens(
                    context, access,
                    json.optString("refresh_token", refresh),
                    json.optLong("expires_in", 2592000)
                )
                access
            } else token
        } catch (e: Exception) {
            token
        }
    }

    private fun getJson(url: String): JSONObject {
        val req = Request.Builder().url(url).build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: "{}"
            return JSONObject(body)
        }
    }

    suspend fun listDir(context: Context, dir: String): Result<List<CloudItem>> =
        withContext(Dispatchers.IO) {
            try {
                val token = refreshIfNeeded(context)
                val url = "https://pan.baidu.com/rest/2.0/xpan/file?method=list" +
                    "&dir=${enc(dir)}&order=time&desc=1&access_token=${enc(token)}"
                val json = getJson(url)
                val errno = json.optInt("errno", -1)
                if (errno != 0) {
                    return@withContext Result.failure(
                        Exception("百度网盘错误 errno=$errno ${json.optString("errmsg")}")
                    )
                }
                val list = json.optJSONArray("list") ?: JSONArray()
                val items = mutableListOf<CloudItem>()
                for (i in 0 until list.length()) {
                    val o = list.getJSONObject(i)
                    val isDir = o.optInt("isdir") == 1
                    val name = o.optString("server_filename")
                    if (!isDir && !isMediaName(name)) continue
                    val thumbs = o.optJSONObject("thumbs")
                    items.add(
                        CloudItem(
                            id = o.optLong("fs_id").toString(),
                            name = name,
                            isFolder = isDir,
                            isVideo = isVideoName(name),
                            sizeBytes = o.optLong("size"),
                            modifiedMs = o.optLong("server_mtime") * 1000,
                            path = o.optString("path"),
                            thumbUrl = thumbs?.optString("url2")
                                ?: thumbs?.optString("url1")
                        )
                    )
                }
                Result.success(items.sortedWith(compareByDescending<CloudItem> { it.isFolder }
                    .thenByDescending { it.modifiedMs }))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /** Returns a playable/downloadable dlink (with access_token appended). */
    suspend fun downloadLink(context: Context, fsId: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val token = refreshIfNeeded(context)
                val url = "https://pan.baidu.com/rest/2.0/xpan/multimedia?method=filemetas" +
                    "&fsids=${enc("[$fsId]")}&dlink=1&access_token=${enc(token)}"
                val json = getJson(url)
                val list = json.optJSONArray("list")
                val dlink = list?.optJSONObject(0)?.optString("dlink") ?: ""
                if (dlink.isEmpty()) {
                    Result.failure(Exception("获取下载链接失败 errno=${json.optInt("errno")}"))
                } else {
                    Result.success("$dlink&access_token=${enc(token)}")
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Uploads a local file to [remoteDir] (e.g. /apps/<appname>/backup).
     * Uses precreate -> superfile2 block upload (4MB blocks) -> create.
     */
    suspend fun uploadFile(
        context: Context,
        localFile: File,
        remoteDir: String,
        onProgress: (Float) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val token = refreshIfNeeded(context)
            val remotePath = remoteDir.trimEnd('/') + "/" + localFile.name
            val blockSize = 4 * 1024 * 1024
            val blocks = mutableListOf<ByteArray>()
            val blockMd5 = mutableListOf<String>()
            localFile.inputStream().use { input ->
                val buf = ByteArray(blockSize)
                while (true) {
                    val read = readFully(input, buf)
                    if (read <= 0) break
                    val block = if (read == blockSize) buf.copyOf() else buf.copyOf(read)
                    blocks.add(block)
                    blockMd5.add(md5Hex(block))
                    if (read < blockSize) break
                }
            }
            if (blocks.isEmpty()) {
                blocks.add(ByteArray(0))
                blockMd5.add(md5Hex(ByteArray(0)))
            }
            val blockListJson = JSONArray(blockMd5).toString()

            // 1) precreate
            val preBody = FormBody.Builder()
                .add("path", remotePath)
                .add("size", localFile.length().toString())
                .add("isdir", "0")
                .add("autoinit", "1")
                .add("rtype", "1")
                .add("block_list", blockListJson)
                .build()
            val preReq = Request.Builder()
                .url("https://pan.baidu.com/rest/2.0/xpan/file?method=precreate&access_token=${enc(token)}")
                .post(preBody)
                .build()
            val preJson = http.newCall(preReq).execute().use { resp ->
                JSONObject(resp.body?.string() ?: "{}")
            }
            if (preJson.optInt("errno", -1) != 0) {
                return@withContext Result.failure(
                    Exception("预创建失败 errno=${preJson.optInt("errno")} ${preJson.optString("errmsg")}")
                )
            }
            if (preJson.optInt("return_type") == 2) {
                onProgress(1f) // 秒传
                return@withContext Result.success(Unit)
            }
            val uploadId = preJson.optString("uploadid")

            // 2) upload blocks
            blocks.forEachIndexed { index, block ->
                val upUrl = "https://d.pcs.baidu.com/rest/2.0/pcs/superfile2?method=upload" +
                    "&type=tmpfile&path=${enc(remotePath)}&uploadid=${enc(uploadId)}" +
                    "&partseq=$index&access_token=${enc(token)}"
                val body: RequestBody =
                    block.toRequestBody("application/octet-stream".toMediaType())
                val req = Request.Builder().url(upUrl).post(body).build()
                val upJson = http.newCall(req).execute().use { resp ->
                    JSONObject(resp.body?.string() ?: "{}")
                }
                if (upJson.optString("md5").isEmpty() && upJson.optInt("error_code", 0) != 0) {
                    return@withContext Result.failure(
                        Exception("分片上传失败 part=$index ${upJson.optString("error_msg")}")
                    )
                }
                onProgress((index + 1).toFloat() / blocks.size)
            }

            // 3) create
            val createBody = FormBody.Builder()
                .add("path", remotePath)
                .add("size", localFile.length().toString())
                .add("isdir", "0")
                .add("rtype", "1")
                .add("uploadid", uploadId)
                .add("block_list", blockListJson)
                .build()
            val createReq = Request.Builder()
                .url("https://pan.baidu.com/rest/2.0/xpan/file?method=create&access_token=${enc(token)}")
                .post(createBody)
                .build()
            val createJson = http.newCall(createReq).execute().use { resp ->
                JSONObject(resp.body?.string() ?: "{}")
            }
            if (createJson.optInt("errno", -1) != 0) {
                Result.failure(
                    Exception("创建文件失败 errno=${createJson.optInt("errno")} ${createJson.optString("errmsg")}")
                )
            } else {
                onProgress(1f)
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val r = input.read(buf, total, buf.size - total)
            if (r < 0) break
            total += r
        }
        return total
    }

    private fun md5Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
