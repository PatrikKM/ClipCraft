package com.clipcraft.editor.engine.ffmpeg

import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.domain.model.TimelineState
import java.util.Locale
import kotlin.math.roundToInt

data class CanvasSize(val width: Int, val height: Int)

object FfmpegCommandBuilder {

    const val DEFAULT_WIDTH = 1280
    const val DEFAULT_HEIGHT = 720
    const val MAX_LONG_EDGE = 1920

    fun resolveCanvasSize(firstSegment: MediaSegment): CanvasSize {
        if (firstSegment.width <= 0 || firstSegment.height <= 0) {
            return CanvasSize(DEFAULT_WIDTH, DEFAULT_HEIGHT)
        }
        val normalizedRotation = ((firstSegment.rotationDegrees % 360) + 360) % 360
        var w = if (normalizedRotation == 90 || normalizedRotation == 270) {
            firstSegment.height
        } else {
            firstSegment.width
        }
        var h = if (normalizedRotation == 90 || normalizedRotation == 270) {
            firstSegment.width
        } else {
            firstSegment.height
        }

        val longEdge = maxOf(w, h)
        if (longEdge > MAX_LONG_EDGE) {
            val scale = MAX_LONG_EDGE.toDouble() / longEdge.toDouble()
            w = (w * scale).roundToInt()
            h = (h * scale).roundToInt()
        }

        // libx264 yuv420p requires even dimensions
        val evenW = ((w / 2) * 2).coerceAtLeast(2)
        val evenH = ((h / 2) * 2).coerceAtLeast(2)
        return CanvasSize(evenW, evenH)
    }

    fun formatSeconds(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        return String.format(Locale.US, "%.3f", safe / 1000.0)
    }

    /**
     * Builds FFmpeg arguments for VIDEO or VIDEO_AUDIO export.
     * [resolvedInputs] maps each unique sourceUri (segments + optional audioOverlay.sourceUri)
     * to a local or SAF path readable by FFmpeg.
     */
    fun buildVideoArgs(
        state: TimelineState,
        resolvedInputs: Map<String, String>,
        outputPath: String
    ): Array<String> {
        require(state.segments.isNotEmpty()) { "Cannot export empty video timeline" }
        require(state.segments.all { it.trimEndMs > it.trimStartMs }) { "All segments must have positive duration" }

        val uniqueUris = LinkedHashSet<String>()
        state.segments.forEach { uniqueUris.add(it.sourceUri) }
        val overlay = if (state.mode == EditorMode.VIDEO_AUDIO) state.audioOverlay else null
        if (overlay != null) {
            uniqueUris.add(overlay.sourceUri)
        }
        val uriToInputIndex = uniqueUris.withIndex().associate { (idx, uri) -> uri to idx }

        val args = mutableListOf("-y")
        uniqueUris.forEach { uri ->
            val path = resolvedInputs[uri] ?: error("Missing resolved input path for $uri")
            args.add("-i")
            args.add(path)
        }

        val canvas = resolveCanvasSize(state.segments.first())
        val filterParts = mutableListOf<String>()
        val concatInputs = StringBuilder()

        val n = state.segments.size
        state.segments.forEachIndexed { idx, seg ->
            val inIdx = uriToInputIndex.getValue(seg.sourceUri)
            val startSec = formatSeconds(seg.trimStartMs)
            val endSec = formatSeconds(seg.trimEndMs)
            val durSec = formatSeconds(seg.durationMs)
            val vLabel = if (n == 1) "[vout]" else "[v$idx]"
            val aLabel = if (n == 1) "[origa]" else "[a$idx]"

            filterParts.add(
                "[$inIdx:v]trim=start=$startSec:end=$endSec,setpts=PTS-STARTPTS," +
                    "scale=iw*sar:ih,setsar=1," +
                    "scale=${canvas.width}:${canvas.height}:force_original_aspect_ratio=decrease:force_divisible_by=2," +
                    "pad=${canvas.width}:${canvas.height}:(ow-iw)/2:(oh-ih)/2," +
                    "setsar=1,format=yuv420p$vLabel"
            )

            if (seg.hasAudio) {
                filterParts.add(
                    "[$inIdx:a]atrim=start=$startSec:end=$endSec,asetpts=PTS-STARTPTS," +
                        "aformat=sample_rates=48000:channel_layouts=stereo$aLabel"
                )
            } else {
                filterParts.add(
                    "anullsrc=channel_layout=stereo:sample_rate=48000:d=$durSec$aLabel"
                )
            }
            if (n > 1) {
                concatInputs.append("[v$idx][a$idx]")
            }
        }

        if (n > 1) {
            filterParts.add("${concatInputs}concat=n=$n:v=1:a=1[vout][origa]")
        }

        val finalAudioLabel: String
        if (overlay != null) {
            val ovInIdx = uriToInputIndex.getValue(overlay.sourceUri)
            val ovStart = formatSeconds(overlay.trimStartMs)
            val ovEnd = formatSeconds(overlay.trimEndMs)
            val ovVol = String.format(Locale.US, "%.2f", overlay.overlayVolume.coerceIn(0f, 1f))
            val delayMs = overlay.offsetInVideoMs.coerceAtLeast(0L)

            val delayFilter = if (delayMs > 0L) ",adelay=${delayMs}|${delayMs}" else ""
            filterParts.add(
                "[$ovInIdx:a]atrim=start=$ovStart:end=$ovEnd,asetpts=PTS-STARTPTS," +
                    "aformat=sample_rates=48000:channel_layouts=stereo$delayFilter,volume=$ovVol[ova]"
            )

            // Always consume [origa] and preserve full video duration via amix(duration=first)
            val origVol = if (overlay.isOriginalMuted || overlay.originalVideoVolume <= 0.001f) {
                "0.00"
            } else {
                String.format(Locale.US, "%.2f", overlay.originalVideoVolume.coerceIn(0f, 1f))
            }
            filterParts.add("[origa]volume=$origVol[origscaled]")
            filterParts.add("[origscaled][ova]amix=inputs=2:duration=first:dropout_transition=0:normalize=0[aout]")
            finalAudioLabel = "[aout]"
        } else {
            finalAudioLabel = "[origa]"
        }

        val enh = state.enhancement
        val totalOutputMs = state.totalDurationMs
        val applyFades = enh != null && enh.fadeInOutMs > 0L && totalOutputMs >= enh.fadeInOutMs * 3L

        val finalVideoLabel: String
        if (enh != null && (enh.hasEqFilter || enh.unsharpEnabled || applyFades)) {
            val vFilters = mutableListOf<String>()
            if (enh.hasEqFilter) {
                val b = String.format(Locale.US, "%.2f", enh.brightness.coerceIn(-0.3f, 0.3f))
                val c = String.format(Locale.US, "%.2f", enh.contrast.coerceIn(0.7f, 1.5f))
                val s = String.format(Locale.US, "%.2f", enh.saturation.coerceIn(0.5f, 1.6f))
                vFilters.add("eq=brightness=$b:contrast=$c:saturation=$s")
            }
            if (enh.unsharpEnabled) {
                vFilters.add("unsharp=5:5:0.45:5:5:0.0")
            }
            if (applyFades) {
                val fadeSec = formatSeconds(enh.fadeInOutMs)
                val outStartSec = formatSeconds(totalOutputMs - enh.fadeInOutMs)
                vFilters.add("fade=t=in:st=0:d=$fadeSec")
                vFilters.add("fade=t=out:st=$outStartSec:d=$fadeSec")
            }
            vFilters.add("format=yuv420p")
            filterParts.add("[vout]${vFilters.joinToString(",")}[vfinal]")
            finalVideoLabel = "[vfinal]"
        } else {
            finalVideoLabel = "[vout]"
        }

        val mappedAudioLabel: String
        val anyAudioTrack = state.segments.any { it.hasAudio } || overlay != null
        val applyLoudnorm = enh != null && enh.normalizeAudio && anyAudioTrack
        if (enh != null && (applyLoudnorm || applyFades)) {
            val aFilters = mutableListOf<String>()
            if (applyLoudnorm) {
                aFilters.add("loudnorm=I=-16:TP=-1.5:LRA=11")
                aFilters.add("aresample=48000")
            }
            if (applyFades) {
                val fadeSec = formatSeconds(enh.fadeInOutMs)
                val outStartSec = formatSeconds(totalOutputMs - enh.fadeInOutMs)
                aFilters.add("afade=t=in:st=0:d=$fadeSec")
                aFilters.add("afade=t=out:st=$outStartSec:d=$fadeSec")
            }
            filterParts.add("$finalAudioLabel${aFilters.joinToString(",")}[afinal]")
            mappedAudioLabel = "[afinal]"
        } else {
            mappedAudioLabel = finalAudioLabel
        }

        args.add("-filter_complex")
        args.add(filterParts.joinToString(";"))
        args.add("-map")
        args.add(finalVideoLabel)
        args.add("-map")
        args.add(mappedAudioLabel)
        args.add("-c:v")
        args.add("libx264")
        args.add("-preset")
        args.add("veryfast")
        args.add("-crf")
        args.add("20")
        args.add("-pix_fmt")
        args.add("yuv420p")
        args.add("-c:a")
        args.add("aac")
        args.add("-b:a")
        args.add("192k")
        args.add("-movflags")
        args.add("+faststart")
        args.add(outputPath)

        return args.toTypedArray()
    }

    /**
     * Builds FFmpeg arguments for standalone MP3 cutting/joining or EXTRACT_MP3 from video.
     */
    fun buildMp3Args(
        state: TimelineState,
        resolvedInputs: Map<String, String>,
        outputPath: String
    ): Array<String> {
        require(state.segments.isNotEmpty()) { "Cannot export empty MP3 timeline" }
        require(state.segments.all { it.trimEndMs > it.trimStartMs }) { "All segments must have positive duration" }

        val uniqueUris = LinkedHashSet<String>()
        state.segments.forEach { uniqueUris.add(it.sourceUri) }
        val uriToInputIndex = uniqueUris.withIndex().associate { (idx, uri) -> uri to idx }

        val args = mutableListOf("-y")
        uniqueUris.forEach { uri ->
            val path = resolvedInputs[uri] ?: error("Missing resolved input path for $uri")
            args.add("-i")
            args.add(path)
        }

        val filterParts = mutableListOf<String>()
        val concatInputs = StringBuilder()

        val n = state.segments.size
        state.segments.forEachIndexed { idx, seg ->
            val inIdx = uriToInputIndex.getValue(seg.sourceUri)
            val startSec = formatSeconds(seg.trimStartMs)
            val endSec = formatSeconds(seg.trimEndMs)
            val durSec = formatSeconds(seg.durationMs)
            val aLabel = if (n == 1) "[aout]" else "[a$idx]"
            if (seg.hasAudio) {
                filterParts.add(
                    "[$inIdx:a]atrim=start=$startSec:end=$endSec,asetpts=PTS-STARTPTS," +
                        "aformat=sample_rates=44100:channel_layouts=stereo$aLabel"
                )
            } else {
                filterParts.add(
                    "anullsrc=channel_layout=stereo:sample_rate=44100:d=$durSec$aLabel"
                )
            }
            if (n > 1) {
                concatInputs.append("[a$idx]")
            }
        }

        if (n > 1) {
            filterParts.add("${concatInputs}concat=n=$n:v=0:a=1[aout]")
        }

        args.add("-filter_complex")
        args.add(filterParts.joinToString(";"))
        args.add("-map")
        args.add("[aout]")
        args.add("-c:a")
        args.add("libmp3lame")
        args.add("-q:a")
        args.add("2")
        args.add("-ar")
        args.add("44100")
        args.add("-ac")
        args.add("2")
        args.add(outputPath)

        return args.toTypedArray()
    }
}
