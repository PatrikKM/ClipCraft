package com.clipcraft.editor.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class EditorMode {
    VIDEO,
    MP3,
    VIDEO_AUDIO,
    EXTRACT_MP3
}

enum class SelectionCutMode {
    /** Marked [markStartMs..markEndMs] is RED (cut out); outside is GREEN (kept). */
    CUT_OUT_MARKED,

    /** Marked [markStartMs..markEndMs] is GREEN (kept); outside is RED (cut off). */
    KEEP_ONLY_MARKED
}

enum class RangeColor {
    GREEN_KEEP,
    RED_CUT
}

data class VisualRange(
    val startMs: Long,
    val endMs: Long,
    val color: RangeColor
)

data class MediaSegment(
    val id: String,
    val sourceUri: String,
    val displayName: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val width: Int = 0,
    val height: Int = 0,
    val rotationDegrees: Int = 0,
    val hasAudio: Boolean = true
) {
    val durationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
}

data class AudioOverlayState(
    val sourceUri: String,
    val displayName: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val offsetInVideoMs: Long = 0L,
    val originalVideoVolume: Float = 1f,
    val overlayVolume: Float = 0.8f,
    val isOriginalMuted: Boolean = false
) {
    val durationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
}

data class TimelineState(
    val mode: EditorMode,
    val segments: List<MediaSegment> = emptyList(),
    val selectedSegmentId: String? = null,
    val audioOverlay: AudioOverlayState? = null,
    val canUndo: Boolean = false
) {
    val totalDurationMs: Long
        get() = segments.sumOf { it.durationMs }

    val selectedSegment: MediaSegment?
        get() = segments.firstOrNull { it.id == selectedSegmentId }
}
