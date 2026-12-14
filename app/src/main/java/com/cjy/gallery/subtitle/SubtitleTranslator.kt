package com.cjy.gallery.subtitle

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** On-device translation via ML Kit (offline after model download). */
object SubtitleTranslator {

    fun targetLanguage(context: Context): String {
        val prefs = context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
        return prefs.getString("target_lang", TranslateLanguage.CHINESE) ?: TranslateLanguage.CHINESE
    }

    fun setTargetLanguage(context: Context, lang: String) {
        context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
            .edit().putString("target_lang", lang).apply()
    }

    fun subtitleMode(context: Context): SubtitleMode {
        val prefs = context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
        return when (prefs.getString("subtitle_mode", "bilingual")) {
            "original" -> SubtitleMode.ORIGINAL
            "chinese" -> SubtitleMode.CHINESE
            else -> SubtitleMode.BILINGUAL
        }
    }

    fun setSubtitleMode(context: Context, mode: SubtitleMode) {
        val v = when (mode) {
            SubtitleMode.ORIGINAL -> "original"
            SubtitleMode.CHINESE -> "chinese"
            SubtitleMode.BILINGUAL -> "bilingual"
        }
        context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
            .edit().putString("subtitle_mode", v).apply()
    }

    /** Detects source language from sample cues; returns ML Kit language tag or null. */
    suspend fun detectLanguage(cues: List<SubtitleCue>): String? = withContext(Dispatchers.IO) {
        try {
            val sample = cues.take(20).joinToString(" ") { it.text }.take(1000)
            if (sample.isBlank()) return@withContext null
            val identifier = LanguageIdentification.getClient()
            val code = Tasks.await(identifier.identifyLanguage(sample))
            identifier.close()
            if (code == "und") null else TranslateLanguage.fromLanguageTag(code)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Translates cues in place (fills `translated`). Downloads the ML Kit model
     * on first use. Returns true on success.
     */
    suspend fun translateCues(
        context: Context,
        cues: List<SubtitleCue>,
        onProgress: (Float) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val target = targetLanguage(context)
            val source = detectLanguage(cues) ?: return@withContext false
            if (source == target) {
                cues.forEach { it.translated = it.text }
                return@withContext true
            }
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(source)
                .setTargetLanguage(target)
                .build()
            val translator = Translation.getClient(options)
            val conditions = DownloadConditions.Builder().build()
            Tasks.await(translator.downloadModelIfNeeded(conditions))
            cues.forEachIndexed { idx, cue ->
                if (cue.translated == null) {
                    cue.translated = try {
                        Tasks.await(translator.translate(cue.text))
                    } catch (e: Exception) {
                        cue.text
                    }
                }
                onProgress((idx + 1).toFloat() / cues.size.coerceAtLeast(1))
            }
            translator.close()
            true
        } catch (e: Exception) {
            false
        }
    }
}
