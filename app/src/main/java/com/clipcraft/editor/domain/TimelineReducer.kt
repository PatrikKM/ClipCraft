package com.clipcraft.editor.domain

import com.clipcraft.editor.domain.model.AudioOverlayState
import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.domain.model.RangeColor
import com.clipcraft.editor.domain.model.SelectionCutMode
import com.clipcraft.editor.domain.model.TimelineState
import com.clipcraft.editor.domain.model.VisualRange
import java.util.UUID

object TimelineReducer {

    const val MIN_SEGMENT_DURATION_MS = 100L

    fun appendClips(state: TimelineState, newSegments: List<MediaSegment>): TimelineState {
        if (newSegments.isEmpty()) return state
        val valid = newSegments.filter { it.durationMs >= MIN_SEGMENT_DURATION_MS }
        if (valid.isEmpty()) return state
        val combined = state.segments + valid
        val selected = state.selectedSegmentId ?: valid.first().id
        return state.copy(
            segments = combined,
            selectedSegmentId = selected
        )
    }

    fun selectSegment(state: TimelineState, segmentId: String?): TimelineState {
        if (segmentId == null || state.segments.none { it.id == segmentId }) {
            return state.copy(selectedSegmentId = null)
        }
        return state.copy(selectedSegmentId = segmentId)
    }

    fun deleteSegment(state: TimelineState, segmentId: String): TimelineState {
        val index = state.segments.indexOfFirst { it.id == segmentId }
        if (index == -1) return state

        val updated = state.segments.toMutableList().apply { removeAt(index) }
        val nextSelected = when {
            updated.isEmpty() -> null
            state.selectedSegmentId != segmentId &&
                state.selectedSegmentId != null &&
                updated.any { it.id == state.selectedSegmentId } -> state.selectedSegmentId
            index < updated.size -> updated[index].id
            else -> updated.last().id
        }
        return state.copy(
            segments = updated,
            selectedSegmentId = nextSelected
        )
    }

    fun moveSegment(state: TimelineState, segmentId: String, delta: Int): TimelineState {
        if (delta == 0) return state
        val index = state.segments.indexOfFirst { it.id == segmentId }
        if (index == -1) return state
        val targetIndex = (index.toLong() + delta.toLong())
            .coerceIn(0L, state.segments.lastIndex.toLong())
            .toInt()
        if (targetIndex == index) return state

        val updated = state.segments.toMutableList().apply {
            val item = removeAt(index)
            add(targetIndex, item)
        }
        return state.copy(segments = updated)
    }

    /**
     * Computes GREEN (kept) and RED (cut out) intervals for a segment of [segmentDurationMs]
     * given local marks [markStartMs]..[markEndMs] and [cutMode].
     */
    fun computeVisualRanges(
        segmentDurationMs: Long,
        markStartMs: Long,
        markEndMs: Long,
        cutMode: SelectionCutMode
    ): List<VisualRange> {
        if (segmentDurationMs <= 0L) return emptyList()
        val start = minOf(markStartMs, markEndMs).coerceIn(0L, segmentDurationMs)
        val end = maxOf(markStartMs, markEndMs).coerceIn(start, segmentDurationMs)

        // If no mark range is active (0..duration), everything stays GREEN
        if (start == 0L && end == segmentDurationMs) {
            return listOf(VisualRange(0L, segmentDurationMs, RangeColor.GREEN_KEEP))
        }

        val ranges = mutableListOf<VisualRange>()
        when (cutMode) {
            SelectionCutMode.CUT_OUT_MARKED -> {
                val redStart = if (start < MIN_SEGMENT_DURATION_MS) 0L else start
                val redEnd = if (segmentDurationMs - end < MIN_SEGMENT_DURATION_MS) segmentDurationMs else end
                if (redStart > 0L) ranges.add(VisualRange(0L, redStart, RangeColor.GREEN_KEEP))
                if (redEnd > redStart) ranges.add(VisualRange(redStart, redEnd, RangeColor.RED_CUT))
                if (redEnd < segmentDurationMs) ranges.add(VisualRange(redEnd, segmentDurationMs, RangeColor.GREEN_KEEP))
            }
            SelectionCutMode.KEEP_ONLY_MARKED -> {
                if (start > 0L) ranges.add(VisualRange(0L, start, RangeColor.RED_CUT))
                if (end > start) ranges.add(VisualRange(start, end, RangeColor.GREEN_KEEP))
                if (end < segmentDurationMs) ranges.add(VisualRange(end, segmentDurationMs, RangeColor.RED_CUT))
            }
        }
        return ranges
    }

    /**
     * Applies [markStartMs]..[markEndMs] (relative to segment's start 0..durationMs) using [cutMode].
     * Red regions are removed; green regions remain in order.
     */
    fun applySelectionCut(
        state: TimelineState,
        segmentId: String,
        markStartMs: Long,
        markEndMs: Long,
        cutMode: SelectionCutMode,
        idGenerator: () -> String = { UUID.randomUUID().toString() }
    ): TimelineState {
        val index = state.segments.indexOfFirst { it.id == segmentId }
        if (index == -1) return state

        val seg = state.segments[index]
        val dur = seg.durationMs
        val start = minOf(markStartMs, markEndMs).coerceIn(0L, dur)
        val end = maxOf(markStartMs, markEndMs).coerceIn(start, dur)

        if (start == 0L && end == dur) return state
        if (end - start < MIN_SEGMENT_DURATION_MS) {
            return state
        }

        val visual = computeVisualRanges(dur, start, end, cutMode)
        val kept = visual
            .filter { it.color == RangeColor.GREEN_KEEP && (it.endMs - it.startMs) >= MIN_SEGMENT_DURATION_MS }
            .mapIndexed { i, r ->
                val newId = if (i == 0) seg.id else idGenerator()
                seg.copy(
                    id = newId,
                    trimStartMs = seg.trimStartMs + r.startMs,
                    trimEndMs = seg.trimStartMs + r.endMs
                )
            }

        if (kept.isEmpty()) {
            return state
        }

        val updated = state.segments.toMutableList().apply {
            removeAt(index)
            addAll(index, kept)
        }
        return state.copy(
            segments = updated,
            selectedSegmentId = kept.first().id
        )
    }

    fun setAudioOverlay(state: TimelineState, overlay: AudioOverlayState?): TimelineState {
        if (overlay == null) return state.copy(audioOverlay = null)
        val safeDuration = overlay.sourceDurationMs.coerceAtLeast(0L)
        val clampedStart = overlay.trimStartMs.coerceIn(0L, (safeDuration - MIN_SEGMENT_DURATION_MS).coerceAtLeast(0L))
        val clampedEnd = overlay.trimEndMs.coerceIn(
            (clampedStart + MIN_SEGMENT_DURATION_MS).coerceAtMost(safeDuration),
            safeDuration
        )
        val safeOrigVol = if (overlay.originalVideoVolume.isNaN()) 1f else overlay.originalVideoVolume.coerceIn(0f, 1f)
        val safeOverlayVol = if (overlay.overlayVolume.isNaN()) 1f else overlay.overlayVolume.coerceIn(0f, 1f)
        val sanitized = overlay.copy(
            sourceDurationMs = safeDuration,
            trimStartMs = clampedStart,
            trimEndMs = clampedEnd,
            offsetInVideoMs = overlay.offsetInVideoMs.coerceAtLeast(0L),
            originalVideoVolume = safeOrigVol,
            overlayVolume = safeOverlayVol
        )
        return state.copy(audioOverlay = sanitized)
    }

    fun mapTimelinePosition(segments: List<MediaSegment>, timelinePositionMs: Long): Pair<Int, Long>? {
        if (segments.isEmpty() || timelinePositionMs < 0L) return null
        var accumulated = 0L
        for (i in segments.indices) {
            val dur = segments[i].durationMs
            val nextAccumulated = accumulated + dur
            if (timelinePositionMs < nextAccumulated || (i == segments.lastIndex && timelinePositionMs <= nextAccumulated)) {
                return i to (timelinePositionMs - accumulated)
            }
            accumulated = nextAccumulated
        }
        return null
    }
}

class TimelineController(initialMode: EditorMode) {
    private val undoStack = ArrayDeque<TimelineState>()
    private var transientUndoCaptured = false
    var state: TimelineState = TimelineState(mode = initialMode)
        private set

    fun applyEdit(transform: (TimelineState) -> TimelineState): TimelineState {
        val next = transform(state)
        if (next.copy(canUndo = state.canUndo) != state) {
            undoStack.addLast(state.copy(canUndo = undoStack.isNotEmpty()))
            if (undoStack.size > MAX_UNDO_STEPS) {
                undoStack.removeFirst()
            }
            transientUndoCaptured = false
            state = next.copy(canUndo = true)
        }
        return state
    }

    fun updateTransient(transform: (TimelineState) -> TimelineState): TimelineState {
        val next = transform(state)
        if (!transientUndoCaptured && next.copy(canUndo = state.canUndo) != state) {
            undoStack.addLast(state.copy(canUndo = undoStack.isNotEmpty()))
            if (undoStack.size > MAX_UNDO_STEPS) {
                undoStack.removeFirst()
            }
            transientUndoCaptured = true
        }
        state = next.copy(canUndo = undoStack.isNotEmpty())
        return state
    }

    fun selectSegment(segmentId: String?): TimelineState {
        transientUndoCaptured = false
        state = TimelineReducer.selectSegment(state, segmentId).copy(canUndo = undoStack.isNotEmpty())
        return state
    }

    fun undo(): TimelineState {
        transientUndoCaptured = false
        if (undoStack.isEmpty()) return state
        val previous = undoStack.removeLast()
        state = previous.copy(canUndo = undoStack.isNotEmpty())
        return state
    }

    companion object {
        private const val MAX_UNDO_STEPS = 40
    }
}
