package com.clipcraft.editor.engine.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.ReturnCode
import com.clipcraft.editor.domain.ai.AiEditPlan
import com.clipcraft.editor.domain.ai.AiEditPlanner
import com.clipcraft.editor.domain.ai.AiEditPreset
import com.clipcraft.editor.domain.ai.FfmpegAnalysisParser
import com.clipcraft.editor.domain.ai.VideoAnalysisReport
import com.clipcraft.editor.domain.model.MediaSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.sqrt

enum class AiAnalysisStage {
    LOADING_METADATA,
    ANALYZING_AUDIO,
    ANALYZING_VISUALS,
    ANALYZING_COLOR,
    BUILDING_PLAN
}

object AiVideoAnalyzer {

    private const val COLOR_SAMPLE_COUNT = 6

    private data class ColorMetrics(
        val avgLuma: Double,
        val lumaStdDev: Double,
        val avgSaturation: Double
    )

    suspend fun analyzeAndPlan(
        context: Context,
        segment: MediaSegment,
        preset: AiEditPreset,
        onProgress: (stage: AiAnalysisStage, progress: Float) -> Unit
    ): AiEditPlan = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val uri = Uri.parse(segment.sourceUri)
        val durationMs = segment.durationMs.coerceAtLeast(1L)

        // Pass 1: Audio analysis (silence + loudness)
        var silenceRanges = emptyList<com.clipcraft.editor.domain.ai.TimeRangeMs>()
        var meanDb: Double? = null
        var maxDb: Double? = null

        if (segment.hasAudio) {
            onProgress(AiAnalysisStage.ANALYZING_AUDIO, 0.12f)
            currentCoroutineContext().ensureActive()
            val audioSaf = resolveReadPath(appCtx, uri)
            val minSilenceStr = String.format(Locale.US, "%.2f", preset.minSilenceSec)
            val audioArgs = arrayOf(
                "-hide_banner", "-nostats",
                "-i", audioSaf,
                "-vn",
                "-af", "silencedetect=noise=-32dB:d=$minSilenceStr,volumedetect",
                "-f", "null", "-"
            )
            val (rc, audioLogs) = executeFfmpegAsync(audioArgs, durationMs) { frac ->
                onProgress(AiAnalysisStage.ANALYZING_AUDIO, 0.12f + frac * 0.23f)
            }
            if (ReturnCode.isCancel(rc)) throw CancellationException("AI audio analysis cancelled")
            if (ReturnCode.isSuccess(rc)) {
                silenceRanges = FfmpegAnalysisParser.parseSilenceDetect(audioLogs, durationMs)
                val (m, mx) = FfmpegAnalysisParser.parseVolumeDetect(audioLogs)
                meanDb = m
                maxDb = mx
            }
        }

        // Pass 2: Visual analysis (black frames, static freezes, scene changes)
        onProgress(AiAnalysisStage.ANALYZING_VISUALS, 0.36f)
        currentCoroutineContext().ensureActive()
        val visualSaf = resolveReadPath(appCtx, uri)
        val minFreezeStr = String.format(Locale.US, "%.2f", preset.minFreezeSec)
        val visualArgs = arrayOf(
            "-hide_banner", "-nostats",
            "-i", visualSaf,
            "-an",
            "-vf", "scale=320:-2,fps=4,blackdetect=d=0.35:pix_th=0.10,freezedetect=n=-45dB:d=$minFreezeStr,scdet=t=12",
            "-f", "null", "-"
        )
        var (vRc, visualLogs) = executeFfmpegAsync(visualArgs, durationMs) { frac ->
            onProgress(AiAnalysisStage.ANALYZING_VISUALS, 0.36f + frac * 0.44f)
        }
        if (ReturnCode.isCancel(vRc)) throw CancellationException("AI visual analysis cancelled")

        var blackRanges = FfmpegAnalysisParser.parseBlackDetect(visualLogs, durationMs)
        var freezeRanges = FfmpegAnalysisParser.parseFreezeDetect(visualLogs, durationMs)
        var sceneChanges = FfmpegAnalysisParser.parseSceneChanges(visualLogs)

        // Graceful fallback if freezedetect/scdet is unavailable or fails on unusual codec
        if (!ReturnCode.isSuccess(vRc)) {
            currentCoroutineContext().ensureActive()
            val fallbackSaf = resolveReadPath(appCtx, uri)
            val fallbackArgs = arrayOf(
                "-hide_banner", "-nostats",
                "-i", fallbackSaf,
                "-an",
                "-vf", "scale=320:-2,fps=4,blackdetect=d=0.35:pix_th=0.10",
                "-f", "null", "-"
            )
            val (fRc, fLogs) = executeFfmpegAsync(fallbackArgs, durationMs) { frac ->
                onProgress(AiAnalysisStage.ANALYZING_VISUALS, 0.55f + frac * 0.25f)
            }
            if (ReturnCode.isCancel(fRc)) throw CancellationException("AI visual fallback cancelled")
            if (ReturnCode.isSuccess(fRc)) {
                blackRanges = FfmpegAnalysisParser.parseBlackDetect(fLogs, durationMs)
                freezeRanges = emptyList()
                sceneChanges = emptyList()
            }
        }

        // Pass 3: Exposure & color sampling via MediaMetadataRetriever
        onProgress(AiAnalysisStage.ANALYZING_COLOR, 0.82f)
        currentCoroutineContext().ensureActive()
        val colorMetrics = sampleColorMetrics(appCtx, uri, durationMs)
        onProgress(AiAnalysisStage.ANALYZING_COLOR, 0.94f)

        // Build transparent, editable plan
        onProgress(AiAnalysisStage.BUILDING_PLAN, 0.97f)
        val report = VideoAnalysisReport(
            durationMs = durationMs,
            hasAudio = segment.hasAudio,
            blackRanges = blackRanges,
            silenceRanges = silenceRanges,
            freezeRanges = freezeRanges,
            sceneChangeTimestampsMs = sceneChanges,
            meanVolumeDb = meanDb,
            maxVolumeDb = maxDb,
            avgLuma = colorMetrics?.avgLuma,
            lumaStdDev = colorMetrics?.lumaStdDev,
            avgSaturation = colorMetrics?.avgSaturation
        )
        val plan = AiEditPlanner.buildPlan(segment, report, preset)
        onProgress(AiAnalysisStage.BUILDING_PLAN, 1.0f)
        plan
    }

    private fun resolveReadPath(context: Context, uri: Uri): String {
        return if (uri.scheme == "file") {
            uri.path ?: error("Invalid file URI: $uri")
        } else {
            FFmpegKitConfig.getSafParameterForRead(context, uri)
        }
    }

    private suspend fun executeFfmpegAsync(
        args: Array<String>,
        totalDurationMs: Long,
        onFraction: (Float) -> Unit
    ): Pair<ReturnCode?, String> = suspendCancellableCoroutine { cont ->
        val logsBuffer = StringBuilder()
        val session = FFmpegKit.executeWithArgumentsAsync(
            args,
            { completedSession ->
                if (cont.isActive) {
                    val combinedLogs = synchronized(logsBuffer) { logsBuffer.toString() }
                        .ifBlank { completedSession.allLogsAsString.orEmpty() }
                    cont.resume(completedSession.returnCode to combinedLogs)
                }
            },
            { log ->
                val msg = log?.message
                if (!msg.isNullOrEmpty()) {
                    synchronized(logsBuffer) {
                        if (logsBuffer.length < 250_000) {
                            logsBuffer.append(msg)
                        }
                    }
                }
            },
            { stats ->
                val timeMs = stats.time
                if (timeMs.isFinite() && timeMs >= 0.0) {
                    onFraction((timeMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f))
                }
            }
        )
        cont.invokeOnCancellation {
            FFmpegKit.cancel(session.sessionId)
        }
    }

    private fun sampleColorMetrics(
        context: Context,
        uri: Uri,
        durationMs: Long
    ): ColorMetrics? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            var lumaSum = 0.0
            var lumaSqSum = 0.0
            var satSum = 0.0
            var totalSamples = 0L
            val hsv = FloatArray(3)

            for (i in 0 until COLOR_SAMPLE_COUNT) {
                val frac = (i + 0.5) / COLOR_SAMPLE_COUNT.toDouble()
                val timeUs = (durationMs * 1000.0 * frac).toLong()
                val rawBitmap: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                if (rawBitmap == null) continue
                try {
                    val w = rawBitmap.width
                    val h = rawBitmap.height
                    val stepX = (w / 24).coerceAtLeast(1)
                    val stepY = (h / 24).coerceAtLeast(1)
                    var y = 0
                    while (y < h) {
                        var x = 0
                        while (x < w) {
                            val pixel = rawBitmap.getPixel(x, y)
                            val r = Color.red(pixel)
                            val g = Color.green(pixel)
                            val b = Color.blue(pixel)
                            // Rec.601 luma
                            val luma = 0.299 * r + 0.587 * g + 0.114 * b
                            lumaSum += luma
                            lumaSqSum += luma * luma
                            Color.RGBToHSV(r, g, b, hsv)
                            satSum += hsv[1].toDouble()
                            totalSamples++
                            x += stepX
                        }
                        y += stepY
                    }
                } finally {
                    rawBitmap.recycle()
                }
            }

            if (totalSamples == 0L) return null
            val meanLuma = lumaSum / totalSamples
            val variance = ((lumaSqSum / totalSamples) - (meanLuma * meanLuma)).coerceAtLeast(0.0)
            ColorMetrics(
                avgLuma = meanLuma,
                lumaStdDev = sqrt(variance),
                avgSaturation = satSum / totalSamples
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
