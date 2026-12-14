package com.cjy.gallery.subtitle

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

enum class AsrModel(
    val id: String,
    val label: String,
    val sizeLabel: String,
    val downloadUrl: String,
    val fileName: String,
    val isSherpa: Boolean
) {
    TURBO(
        "turbo", "高质量（默认）", "约 550MB",
        "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
        "ggml-large-v3-turbo-q5_0.bin", false
    ),
    SENSEVOICE(
        "sensevoice", "中文优先", "约 230MB",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
        "sense-voice-int8", true
    ),
    BASE(
        "base", "省空间", "约 140MB",
        "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin",
        "ggml-base.bin", false
    )
}

object ModelManager {
    fun modelDir(context: Context): File =
        File(context.filesDir, "asr-models").apply { mkdirs() }

    fun modelFile(context: Context, model: AsrModel): File =
        File(modelDir(context), model.fileName)

    fun isDownloaded(context: Context, model: AsrModel): Boolean {
        val f = modelFile(context, model)
        return if (model.isSherpa) {
            File(f, "model.int8.onnx").exists() && File(f, "tokens.txt").exists()
        } else {
            f.exists() && f.length() > 1_000_000
        }
    }

    fun selectedModel(context: Context): AsrModel {
        val prefs = context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
        val id = prefs.getString("asr_model", AsrModel.TURBO.id)
        return AsrModel.entries.firstOrNull { it.id == id } ?: AsrModel.TURBO
    }

    fun selectModel(context: Context, model: AsrModel) {
        context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
            .edit().putString("asr_model", model.id).apply()
    }

    suspend fun download(
        context: Context,
        model: AsrModel,
        onProgress: (Float) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val http = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
            val target = modelFile(context, model)
            val tmp = File(modelDir(context), model.fileName + ".download")
            val req = Request.Builder().url(model.downloadUrl).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw Exception("下载失败 HTTP ${resp.code}")
                val body = resp.body ?: throw Exception("空响应")
                val total = body.contentLength()
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    val input = body.byteStream()
                    while (true) {
                        coroutineContext.ensureActive()
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        done += r
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
            if (model.isSherpa) {
                // extract tar.bz2 (contains model.int8.onnx + tokens.txt)
                target.mkdirs()
                val pb = ProcessBuilder(
                    "tar", "-xjf", tmp.absolutePath, "-C", target.absolutePath,
                    "--strip-components=1"
                )
                // Android has no tar binary; fall back to manual note
                val proc = try {
                    pb.start()
                } catch (e: Exception) {
                    null
                }
                if (proc == null || proc.waitFor() != 0) {
                    // Use Apache Commons Compress if available on classpath is not guaranteed;
                    // extract via BZip2 stream manually below.
                    extractTarBz2(tmp, target)
                }
                tmp.delete()
            } else {
                tmp.renameTo(target)
            }
            onProgress(1f)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun delete(context: Context, model: AsrModel) {
        modelFile(context, model).deleteRecursively()
    }

    private fun extractTarBz2(archive: File, destDir: File) {
        // Minimal tar.bz2 reader using commons-compress (bundled dependency).
        org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
            org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream(
                archive.inputStream().buffered()
            )
        ).use { tar ->
            var entry = tar.nextEntry
            while (entry != null) {
                val name = entry.name.substringAfter('/', entry.name)
                if (!entry.isDirectory && name.isNotEmpty()) {
                    val out = File(destDir, name)
                    out.parentFile?.mkdirs()
                    out.outputStream().use { tar.copyTo(it) }
                }
                entry = tar.nextEntry
            }
        }
    }
}

object Transcriber {

    /** Cache key: media id + size + mtime + model id. */
    fun cacheFile(context: Context, cacheKey: String, model: AsrModel): File {
        val dir = File(context.filesDir, "subtitle-cache").apply { mkdirs() }
        val hash = MessageDigest.getInstance("MD5")
            .digest(cacheKey.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash-${model.id}.json")
    }

    suspend fun transcribeVideo(
        context: Context,
        uri: android.net.Uri,
        cacheKey: String,
        headers: Map<String, String> = emptyMap(),
        onProgress: (stage: String, fraction: Float) -> Unit
    ): Result<List<SubtitleCue>> {
        val model = ModelManager.selectedModel(context)
        val cache = cacheFile(context, cacheKey, model)
        if (cache.exists()) {
            return try {
                Result.success(SubtitleParser.cuesFromJson(cache.readText()))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        if (!ModelManager.isDownloaded(context, model)) {
            return Result.failure(Exception("模型未下载，请先在设置里下载字幕模型"))
        }
        return withContext(Dispatchers.Default) {
            try {
                onProgress("提取音频", 0f)
                val wav = AudioExtractor.extractToWav(context, uri, headers) { f ->
                    onProgress("提取音频", f * 0.3f)
                } ?: return@withContext Result.failure(Exception("音频提取失败（可能没有音轨）"))

                val durationMs = AudioExtractor.wavDurationMs(wav)
                val chunkMs = 10 * 60 * 1000L
                val cues = mutableListOf<SubtitleCue>()
                var offset = 0L
                val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)

                val senseRecognizer: OfflineRecognizer? = if (model.isSherpa) {
                    val dir = ModelManager.modelFile(context, model)
                    val config = OfflineRecognizerConfig(
                        modelConfig = OfflineModelConfig(
                            senseVoice = OfflineSenseVoiceModelConfig(
                                model = File(dir, "model.int8.onnx").absolutePath,
                                language = "",
                                useInverseTextNormalization = true
                            ),
                            tokens = File(dir, "tokens.txt").absolutePath,
                            numThreads = threads,
                            provider = "cpu"
                        )
                    )
                    OfflineRecognizer(null, config)
                } else null

                while (offset < durationMs) {
                    coroutineContext.ensureActive()
                    val slice = AudioExtractor.readWavSlice(wav, offset, chunkMs)
                    if (slice.isEmpty()) break
                    onProgress(
                        "识别字幕",
                        0.3f + 0.7f * (offset.toFloat() / durationMs.coerceAtLeast(1))
                    )
                    if (model.isSherpa) {
                        val stream = senseRecognizer!!.createStream()
                        stream.acceptWaveform(slice, 16000)
                        senseRecognizer.decode(stream)
                        val result = senseRecognizer.getResult(stream)
                        cues.addAll(senseVoiceToCues(result.text, result.tokens, result.timestamps, offset))
                        stream.release()
                    } else {
                        val modelPath = ModelManager.modelFile(context, model).absolutePath
                        val json = WhisperJni.transcribe(modelPath, slice, threads, "auto")
                        val arr = JSONArray(json)
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            val text = o.optString("text").trim()
                            if (text.isEmpty()) continue
                            cues.add(
                                SubtitleCue(
                                    offset + o.optLong("startMs"),
                                    offset + o.optLong("endMs"),
                                    text
                                )
                            )
                        }
                    }
                    offset += chunkMs
                }
                senseRecognizer?.release()
                wav.delete()
                cache.writeText(SubtitleParser.cuesToJson(cues))
                onProgress("完成", 1f)
                Result.success(cues)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private fun senseVoiceToCues(
        text: String,
        tokens: Array<String>,
        timestamps: FloatArray,
        offsetMs: Long
    ): List<SubtitleCue> {
        if (tokens.isEmpty() || timestamps.isEmpty()) {
            return if (text.isBlank()) emptyList()
            else listOf(SubtitleCue(offsetMs, offsetMs + 3000, text.trim()))
        }
        val cues = mutableListOf<SubtitleCue>()
        val sb = StringBuilder()
        var startSec = timestamps.first()
        var lastSec = timestamps.first()
        val punct = setOf("。", "！", "？", ".", "!", "?", "；", ";")
        tokens.forEachIndexed { i, tok ->
            sb.append(tok)
            lastSec = timestamps.getOrElse(i) { lastSec }
            val shouldBreak = punct.any { tok.endsWith(it) } || (lastSec - startSec > 6f)
            if (shouldBreak && sb.isNotBlank()) {
                cues.add(
                    SubtitleCue(
                        offsetMs + (startSec * 1000).toLong(),
                        offsetMs + ((lastSec + 0.5f) * 1000).toLong(),
                        sb.toString().trim()
                    )
                )
                sb.clear()
                startSec = timestamps.getOrElse(i + 1) { lastSec }
            }
        }
        if (sb.isNotBlank()) {
            cues.add(
                SubtitleCue(
                    offsetMs + (startSec * 1000).toLong(),
                    offsetMs + ((lastSec + 0.5f) * 1000).toLong(),
                    sb.toString().trim()
                )
            )
        }
        return cues
    }
}
