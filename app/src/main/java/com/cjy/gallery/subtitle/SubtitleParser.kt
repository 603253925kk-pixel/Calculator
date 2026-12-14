package com.cjy.gallery.subtitle

import org.json.JSONArray

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    var translated: String? = null
)

enum class SubtitleMode { ORIGINAL, CHINESE, BILINGUAL }

object SubtitleParser {

    fun parse(content: String, fileName: String): List<SubtitleCue> {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".srt") -> parseSrt(content)
            lower.endsWith(".vtt") -> parseVtt(content)
            lower.endsWith(".ass") || lower.endsWith(".ssa") -> parseAss(content)
            else -> parseSrt(content)
        }
    }

    private fun parseTimecode(tc: String): Long {
        // 00:01:23,456 or 00:01:23.456 or 01:23.456
        val cleaned = tc.trim().replace(',', '.')
        val parts = cleaned.split(":")
        return try {
            when (parts.size) {
                3 -> {
                    val h = parts[0].toLong()
                    val m = parts[1].toLong()
                    val secParts = parts[2].split(".")
                    val s = secParts[0].toLong()
                    val ms = if (secParts.size > 1) {
                        secParts[1].padEnd(3, '0').take(3).toLong()
                    } else 0
                    ((h * 60 + m) * 60 + s) * 1000 + ms
                }
                2 -> {
                    val m = parts[0].toLong()
                    val secParts = parts[1].split(".")
                    val s = secParts[0].toLong()
                    val ms = if (secParts.size > 1) {
                        secParts[1].padEnd(3, '0').take(3).toLong()
                    } else 0
                    (m * 60 + s) * 1000 + ms
                }
                else -> 0
            }
        } catch (e: Exception) {
            0
        }
    }

    private fun parseSrt(content: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val blocks = content.replace("\r\n", "\n").split("\n\n")
        for (block in blocks) {
            val lines = block.trim().lines().filter { it.isNotBlank() }
            if (lines.size < 2) continue
            val timeLineIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeLineIdx < 0) continue
            val times = lines[timeLineIdx].split("-->")
            if (times.size != 2) continue
            val text = lines.drop(timeLineIdx + 1).joinToString("\n")
                .replace(Regex("<[^>]+>"), "").trim()
            if (text.isEmpty()) continue
            cues.add(
                SubtitleCue(
                    parseTimecode(times[0]),
                    parseTimecode(times[1]),
                    text
                )
            )
        }
        return cues.sortedBy { it.startMs }
    }

    private fun parseVtt(content: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val blocks = content.replace("\r\n", "\n").split("\n\n")
        for (block in blocks) {
            val lines = block.trim().lines().filter { it.isNotBlank() }
            val timeLineIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeLineIdx < 0) continue
            val times = lines[timeLineIdx].split("-->")
            if (times.size != 2) continue
            val endPart = times[1].trim().split(" ").first()
            val text = lines.drop(timeLineIdx + 1).joinToString("\n")
                .replace(Regex("<[^>]+>"), "").trim()
            if (text.isEmpty()) continue
            cues.add(SubtitleCue(parseTimecode(times[0]), parseTimecode(endPart), text))
        }
        return cues.sortedBy { it.startMs }
    }

    private fun parseAss(content: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        var inEvents = false
        var format: List<String> = emptyList()
        for (raw in content.lines()) {
            val line = raw.trim()
            if (line.startsWith("[Events]", ignoreCase = true)) {
                inEvents = true
                continue
            }
            if (line.startsWith("[")) {
                inEvents = false
                continue
            }
            if (!inEvents) continue
            if (line.startsWith("Format:", ignoreCase = true)) {
                format = line.substringAfter(":").split(",").map { it.trim().lowercase() }
                continue
            }
            if (line.startsWith("Dialogue:", ignoreCase = true)) {
                val payload = line.substringAfter(":").trim()
                val parts = payload.split(",", limit = 10)
                if (parts.size < 10) continue
                val startIdx = format.indexOf("start").takeIf { it >= 0 } ?: 1
                val endIdx = format.indexOf("end").takeIf { it >= 0 } ?: 2
                val textIdx = format.indexOf("text").takeIf { it >= 0 } ?: 9
                val text = parts[textIdx]
                    .replace(Regex("\\{[^}]*\\}"), "")
                    .replace("\\N", "\n")
                    .replace("\\n", "\n")
                    .trim()
                if (text.isEmpty()) continue
                cues.add(
                    SubtitleCue(
                        parseTimecode(parts[startIdx]),
                        parseTimecode(parts[endIdx]),
                        text
                    )
                )
            }
        }
        return cues.sortedBy { it.startMs }
    }

    fun cuesToJson(cues: List<SubtitleCue>): String {
        val arr = JSONArray()
        cues.forEach { c ->
            arr.put(
                org.json.JSONObject()
                    .put("startMs", c.startMs)
                    .put("endMs", c.endMs)
                    .put("text", c.text)
                    .put("translated", c.translated ?: "")
            )
        }
        return arr.toString()
    }

    fun cuesFromJson(json: String): List<SubtitleCue> {
        val arr = JSONArray(json)
        val out = mutableListOf<SubtitleCue>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                SubtitleCue(
                    o.optLong("startMs"),
                    o.optLong("endMs"),
                    o.optString("text"),
                    o.optString("translated").ifEmpty { null }
                )
            )
        }
        return out
    }
}
