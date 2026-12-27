package com.clipcraft.editor.domain.ai

import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.domain.model.VideoEnhancement

enum class AiEditPreset(
    val minSilenceSec: Double,
    val silencePaddingMs: Long,
    val minFreezeSec: Double,
    val cutMidSilence: Boolean,
    val enableSharpen: Boolean
) {
    BALANCED(
        minSilenceSec = 1.2,
        silencePaddingMs = 200L,
        minFreezeSec = 2.5,
        cutMidSilence = true,
        enableSharpen = false
    ),
    DYNAMIC(
        minSilenceSec = 0.75,
        silencePaddingMs = 120L,
        minFreezeSec = 1.5,
        cutMidSilence = true,
        enableSharpen = true
    ),
    CLEANUP(
        minSilenceSec = 1.0,
        silencePaddingMs = 250L,
        minFreezeSec = 4.0,
        cutMidSilence = false,
        enableSharpen = false
    )
}

data class TimeRangeMs(
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)
}

data class VideoAnalysisReport(
    val durationMs: Long,
    val hasAudio: Boolean,
    val blackRanges: List<TimeRangeMs> = emptyList(),
    val silenceRanges: List<TimeRangeMs> = emptyList(),
    val freezeRanges: List<TimeRangeMs> = emptyList(),
    val sceneChangeTimestampsMs: List<Long> = emptyList(),
    val meanVolumeDb: Double? = null,
    val maxVolumeDb: Double? = null,
    val avgLuma: Double? = null,
    val lumaStdDev: Double? = null,
    val avgSaturation: Double? = null
)

enum class AiStepKind {
    REMOVE_BLACK_FRAMES,
    TRIM_SILENCE,
    REMOVE_STATIC_FREEZES,
    ENHANCE_EXPOSURE_COLOR,
    SHARPEN_DETAIL,
    NORMALIZE_AUDIO,
    ADD_SMOOTH_FADES,
    KEEP_CLEAN_VIDEO
}

data class AiPlanStep(
    val id: String,
    val kind: AiStepKind,
    val enabled: Boolean = true,
    val cutRanges: List<TimeRangeMs> = emptyList(),
    val totalCutMs: Long = 0L,
    val metricPrimary: Double = 0.0,
    val metricSecondary: Double = 0.0,
    val brightnessDelta: Float = 0f,
    val contrastVal: Float = 1f,
    val saturationVal: Float = 1f
)

data class AiEditPlan(
    val preset: AiEditPreset,
    val sourceSegment: MediaSegment,
    val report: VideoAnalysisReport,
    val steps: List<AiPlanStep>,
    val keptSegments: List<MediaSegment>,
    val enhancement: VideoEnhancement?,
    val originalDurationMs: Long,
    val estimatedOutputDurationMs: Long,
    val guardrailApplied: Boolean = false
)
