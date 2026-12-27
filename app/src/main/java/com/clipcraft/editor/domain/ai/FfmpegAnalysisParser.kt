package com.clipcraft.editor.domain.ai

import kotlin.math.roundToLong

object FfmpegAnalysisParser {

    private val blackDetectRegex = Regex("""black_start:([0-9]+(?:\.[0-9]+)?)\s+black_end:([0-9]+(?:\.[0-9]+)?)""")
    private val silenceStartRegex = Regex("""silence_start:\s*(-?[0-9]+(?:\.[0-9]+)?)""")
    private val silenceEndRegex = Regex("""silence_end:\s*(-?[0-9]+(?:\.[0-9]+)?)""")
    private val freezeStartRegex = Regex("""freeze_start:\s*([0-9]+(?:\.[0-9]+)?)""")
    private val freezeEndRegex = Regex("""freeze_end:\s*([0-9]+(?:\.[0-9]+)?)""")
    private val meanVolumeRegex = Regex("""mean_volume:\s*(-?[0-9]+(?:\.[0-9]+)?)\s*dB""")
    private val maxVolumeRegex = Regex("""max_volume:\s*(-?[0-9]+(?:\.[0-9]+)?)\s*dB""")
    private val sceneChangeRegex = Regex("""lavfi\.scd\.time:\s*([0-9]+(?:\.[0-9]+)?)""")

    fun parseBlackDetect(logs: String, durationMs: Long): List<TimeRangeMs> {
        if (durationMs <= 0L || logs.isBlank()) return emptyList()
        return blackDetectRegex.findAll(logs).mapNotNull { match ->
            val start = secToMs(match.groupValues[1], durationMs) ?: return@mapNotNull null
            val end = secToMs(match.groupValues[2], durationMs) ?: return@mapNotNull null
            if (end > start) TimeRangeMs(start, end) else null
        }.sortedBy { it.startMs }.toList()
    }

    fun parseSilenceDetect(logs: String, durationMs: Long): List<TimeRangeMs> {
        return parseStartEndPairs(logs, silenceStartRegex, silenceEndRegex, durationMs)
    }

    fun parseFreezeDetect(logs: String, durationMs: Long): List<TimeRangeMs> {
        return parseStartEndPairs(logs, freezeStartRegex, freezeEndRegex, durationMs)
    }

    fun parseVolumeDetect(logs: String): Pair<Double?, Double?> {
        if (logs.isBlank()) return null to null
        val mean = meanVolumeRegex.findAll(logs).lastOrNull()?.groupValues?.get(1)?.toDoubleOrNull()
        val max = maxVolumeRegex.findAll(logs).lastOrNull()?.groupValues?.get(1)?.toDoubleOrNull()
        return mean to max
    }

    fun parseSceneChanges(logs: String): List<Long> {
        if (logs.isBlank()) return emptyList()
        return sceneChangeRegex.findAll(logs)
            .mapNotNull { match ->
                match.groupValues[1].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
                    ?.let { (it * 1000.0).roundToLong() }
            }
            .distinct()
            .sorted()
            .toList()
    }

    private fun parseStartEndPairs(
        logs: String,
        startRegex: Regex,
        endRegex: Regex,
        durationMs: Long
    ): List<TimeRangeMs> {
        if (durationMs <= 0L || logs.isBlank()) return emptyList()
        val ranges = mutableListOf<TimeRangeMs>()
        var openStartMs: Long? = null

        for (line in logs.lineSequence()) {
            val startMatch = startRegex.find(line)
            if (startMatch != null) {
                val startMs = secToMs(startMatch.groupValues[1], durationMs)
                if (startMs != null) {
                    openStartMs = startMs
                }
            }
            val endMatch = endRegex.find(line)
            if (endMatch != null) {
                val endMs = secToMs(endMatch.groupValues[1], durationMs)
                val startMs = openStartMs
                if (startMs != null && endMs != null && endMs > startMs) {
                    ranges.add(TimeRangeMs(startMs, endMs))
                }
                openStartMs = null
            }
        }

        // Handle unclosed trailing silence/freeze at EOF
        openStartMs?.let { trailingStart ->
            if (durationMs > trailingStart) {
                ranges.add(TimeRangeMs(trailingStart, durationMs))
            }
        }

        return ranges.sortedBy { it.startMs }
    }

    private fun secToMs(token: String, maxMs: Long): Long? {
        val sec = token.toDoubleOrNull() ?: return null
        if (!sec.isFinite()) return null
        return (sec * 1000.0).roundToLong().coerceIn(0L, maxMs)
    }
}
