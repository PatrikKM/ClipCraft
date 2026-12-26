package com.clipcraft.editor.ui.editor

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clipcraft.editor.R
import com.clipcraft.editor.data.RecentExportsRepository
import com.clipcraft.editor.domain.TimelineController
import com.clipcraft.editor.domain.TimelineReducer
import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.domain.model.RangeColor
import com.clipcraft.editor.domain.model.SelectionCutMode
import com.clipcraft.editor.domain.model.TimelineState
import com.clipcraft.editor.domain.model.VisualRange
import com.clipcraft.editor.engine.export.ExportRepository
import com.clipcraft.editor.engine.export.ExportRequest
import com.clipcraft.editor.engine.export.ExportState
import com.clipcraft.editor.engine.export.OutputFormat
import com.clipcraft.editor.engine.media.MediaMetadataHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SelectionMarksUi(
    val markStartMs: Long = 0L,
    val markEndMs: Long = 0L,
    val awaitingSecondTap: Boolean = false,
    val firstTapMs: Long = 0L,
    val cutMode: SelectionCutMode = SelectionCutMode.CUT_OUT_MARKED
) {
    fun hasActiveCut(segmentDurationMs: Long): Boolean =
        segmentDurationMs > 0L && (markStartMs > 0L || markEndMs < segmentDurationMs)
}

class EditorViewModel(
    val mode: EditorMode,
    @Suppress("UNUSED_PARAMETER") private val recentExportsRepository: RecentExportsRepository
) : ViewModel() {

    private val controller = TimelineController(mode)

    private val _timeline = MutableStateFlow(controller.state)
    val timeline: StateFlow<TimelineState> = _timeline.asStateFlow()

    private val _playheadMs = MutableStateFlow(0L)
    val playheadMs: StateFlow<Long> = _playheadMs.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _marks = MutableStateFlow(SelectionMarksUi())
    val marks: StateFlow<SelectionMarksUi> = _marks.asStateFlow()

    private val _waveforms = MutableStateFlow<Map<String, List<Float>>>(emptyMap())
    val waveforms: StateFlow<Map<String, List<Float>>> = _waveforms.asStateFlow()

    private val _errorEvent = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val errorEvent: SharedFlow<Int> = _errorEvent.asSharedFlow()

    val exportState: StateFlow<ExportState> = ExportRepository.state

    fun addMediaUris(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val appCtx = context.applicationContext
        val isVideo = mode != EditorMode.MP3
        viewModelScope.launch {
            val wasEmpty = _timeline.value.segments.isEmpty()
            val segments = uris.mapNotNull { uri ->
                MediaMetadataHelper.extractSegment(appCtx, uri, isVideo)
            }
            if (segments.isEmpty()) {
                _errorEvent.tryEmit(R.string.error_load_media)
                return@launch
            }
            if (segments.size < uris.size) {
                _errorEvent.tryEmit(R.string.error_load_media)
            }
            if (mode == EditorMode.EXTRACT_MP3 && segments.any { !it.hasAudio }) {
                _errorEvent.tryEmit(R.string.error_no_audio_track)
            }
            val updated = controller.applyEdit { TimelineReducer.appendClips(it, segments) }
            _timeline.value = updated
            if (wasEmpty) {
                _playheadMs.value = 0L
                resetMarksForSelected(updated)
            }
            if (!isVideo) {
                segments.forEach { seg ->
                    if (!_waveforms.value.containsKey(seg.sourceUri)) {
                        val wave = MediaMetadataHelper.extractAudioWaveform(appCtx, seg.sourceUri)
                        _waveforms.value = _waveforms.value + (seg.sourceUri to wave)
                    }
                }
            }
        }
    }

    fun selectSegment(id: String): Long? {
        val updated = controller.selectSegment(id)
        _timeline.value = updated
        resetMarksForSelected(updated)
        val index = updated.segments.indexOfFirst { it.id == id }
        if (index == -1) return null
        val segStart = updated.segments.take(index).sumOf { it.durationMs }
        _playheadMs.value = segStart
        return segStart
    }

    /**
     * Handles tapping directly ON THE VIDEO (or waveform preview):
     * - 1st tap sets "Cut from" (Odsud vystřihnout)
     * - 2nd tap sets "Cut to" (Podsud vystřihnout), highlighting RED between them and GREEN outside
     * - 3rd tap starts a new pair
     */
    fun onPreviewSurfaceTapped() {
        val seg = _timeline.value.selectedSegment ?: return
        val segStartTimelineMs = segmentStartTimelineMs(seg.id)
        val localMs = (_playheadMs.value - segStartTimelineMs).coerceIn(0L, seg.durationMs)
        val current = _marks.value

        if (!current.awaitingSecondTap) {
            _marks.value = current.copy(
                awaitingSecondTap = true,
                firstTapMs = localMs,
                markStartMs = localMs,
                markEndMs = seg.durationMs
            )
        } else {
            var start = minOf(current.firstTapMs, localMs)
            var end = maxOf(current.firstTapMs, localMs)
            if (end - start < TimelineReducer.MIN_SEGMENT_DURATION_MS) {
                end = (start + TimelineReducer.MIN_SEGMENT_DURATION_MS).coerceAtMost(seg.durationMs)
                if (end - start < TimelineReducer.MIN_SEGMENT_DURATION_MS) {
                    start = (end - TimelineReducer.MIN_SEGMENT_DURATION_MS).coerceAtLeast(0L)
                }
            }
            _marks.value = current.copy(
                awaitingSecondTap = false,
                markStartMs = start,
                markEndMs = end
            )
        }
    }

    fun setStartMarkFromSlider(startMs: Long) {
        val seg = _timeline.value.selectedSegment ?: return
        val current = _marks.value
        val maxStart = (current.markEndMs - TimelineReducer.MIN_SEGMENT_DURATION_MS).coerceAtLeast(0L)
        val clamped = startMs.coerceIn(0L, maxStart)
        _marks.value = current.copy(
            markStartMs = clamped,
            awaitingSecondTap = false
        )
    }

    fun setEndMarkFromSlider(endMs: Long) {
        val seg = _timeline.value.selectedSegment ?: return
        val current = _marks.value
        val minEnd = (current.markStartMs + TimelineReducer.MIN_SEGMENT_DURATION_MS).coerceAtMost(seg.durationMs)
        val clamped = endMs.coerceIn(minEnd, seg.durationMs)
        _marks.value = current.copy(
            markEndMs = clamped,
            awaitingSecondTap = false
        )
    }

    fun setCutMode(cutMode: SelectionCutMode) {
        _marks.value = _marks.value.copy(cutMode = cutMode)
    }

    fun resetMarks() {
        resetMarksForSelected(_timeline.value)
    }

    fun applyCurrentCut(): Long? {
        val prev = _timeline.value
        val seg = prev.selectedSegment ?: return null
        val m = _marks.value
        if (!m.hasActiveCut(seg.durationMs)) return null

        val segStartTimeline = segmentStartTimelineMs(seg.id)
        val next = controller.applyEdit { state ->
            val cut = TimelineReducer.applySelectionCut(
                state = state,
                segmentId = seg.id,
                markStartMs = m.markStartMs,
                markEndMs = m.markEndMs,
                cutMode = m.cutMode
            )
            clampOverlayOffset(cut)
        }
        if (next.segments == prev.segments) return null

        _timeline.value = next
        resetMarksForSelected(next)
        val targetPos = segStartTimeline.coerceIn(0L, next.totalDurationMs.coerceAtLeast(0L))
        _playheadMs.value = targetPos
        return targetPos
    }

    fun deleteSelectedSegment() {
        val selected = _timeline.value.selectedSegmentId ?: return
        val next = controller.applyEdit { state ->
            clampOverlayOffset(TimelineReducer.deleteSegment(state, selected))
        }
        _timeline.value = next
        resetMarksForSelected(next)
        syncPlayheadToSelectedOrClamp(next)
    }

    fun moveSelectedSegment(delta: Int) {
        val selected = _timeline.value.selectedSegmentId ?: return
        val next = controller.applyEdit { TimelineReducer.moveSegment(it, selected, delta) }
        _timeline.value = next
        syncPlayheadToSelectedOrClamp(next)
    }

    fun undo() {
        val next = controller.undo()
        _timeline.value = next
        resetMarksForSelected(next)
        syncPlayheadToSelectedOrClamp(next)
    }

    fun setPlayheadMs(ms: Long) {
        val current = _timeline.value
        val clamped = ms.coerceIn(0L, current.totalDurationMs.coerceAtLeast(0L))
        _playheadMs.value = clamped
    }

    private fun clampOverlayOffset(state: TimelineState): TimelineState {
        val overlay = state.audioOverlay ?: return state
        val maxOffset = state.totalDurationMs.coerceAtLeast(0L)
        return if (overlay.offsetInVideoMs > maxOffset) {
            state.copy(audioOverlay = overlay.copy(offsetInVideoMs = maxOffset))
        } else {
            state
        }
    }

    private fun syncPlayheadToSelectedOrClamp(state: TimelineState) {
        val selId = state.selectedSegmentId
        if (selId != null) {
            val idx = state.segments.indexOfFirst { it.id == selId }
            if (idx >= 0) {
                val segStart = state.segments.take(idx).sumOf { it.durationMs }
                val segEnd = segStart + state.segments[idx].durationMs
                _playheadMs.value = _playheadMs.value.coerceIn(segStart, segEnd)
                return
            }
        }
        _playheadMs.value = _playheadMs.value.coerceIn(0L, state.totalDurationMs.coerceAtLeast(0L))
    }

    fun setPlaying(playing: Boolean) {
        _isPlaying.value = playing
    }

    fun segmentStartTimelineMs(segmentId: String): Long {
        val segs = _timeline.value.segments
        val idx = segs.indexOfFirst { it.id == segmentId }
        if (idx <= 0) return 0L
        return segs.take(idx).sumOf { it.durationMs }
    }

    fun currentVisualRanges(): List<VisualRange> {
        val seg = _timeline.value.selectedSegment ?: return emptyList()
        val m = _marks.value
        if (m.awaitingSecondTap) {
            return listOf(VisualRange(0L, seg.durationMs, RangeColor.GREEN_KEEP))
        }
        return TimelineReducer.computeVisualRanges(seg.durationMs, m.markStartMs, m.markEndMs, m.cutMode)
    }

    /**
     * Returns the effective output duration including any unapplied Red/Green marks.
     */
    fun effectiveExportDurationMs(): Long = buildEffectiveExportTimeline().totalDurationMs

    fun setAudioOverlayUri(context: Context, uri: Uri) {
        val appCtx = context.applicationContext
        viewModelScope.launch {
            val overlay = MediaMetadataHelper.extractAudioOverlay(appCtx, uri)
            if (overlay == null) {
                _errorEvent.tryEmit(R.string.error_no_audio_track)
                return@launch
            }
            _timeline.value = controller.applyEdit {
                clampOverlayOffset(TimelineReducer.setAudioOverlay(it, overlay))
            }
        }
    }

    fun removeAudioOverlay() {
        _timeline.value = controller.applyEdit { TimelineReducer.setAudioOverlay(it, null) }
    }

    fun updateAudioOverlay(
        offsetInVideoMs: Long? = null,
        trimStartMs: Long? = null,
        trimEndMs: Long? = null,
        originalVolume: Float? = null,
        overlayVolume: Float? = null,
        isOriginalMuted: Boolean? = null
    ) {
        val current = _timeline.value.audioOverlay ?: return
        val updated = current.copy(
            offsetInVideoMs = offsetInVideoMs ?: current.offsetInVideoMs,
            trimStartMs = trimStartMs ?: current.trimStartMs,
            trimEndMs = trimEndMs ?: current.trimEndMs,
            originalVideoVolume = originalVolume ?: current.originalVideoVolume,
            overlayVolume = overlayVolume ?: current.overlayVolume,
            isOriginalMuted = isOriginalMuted ?: current.isOriginalMuted
        )
        _timeline.value = controller.updateTransient { TimelineReducer.setAudioOverlay(it, updated) }
    }

    fun defaultExportFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val ext = if (mode == EditorMode.MP3 || mode == EditorMode.EXTRACT_MP3) "mp3" else "mp4"
        return "ClipCraft_$stamp.$ext"
    }

    fun requestExport(context: Context, fileName: String): Boolean {
        val exportTimeline = buildEffectiveExportTimeline()
        if (exportTimeline.segments.isEmpty()) return false

        val format = if (mode == EditorMode.MP3 || mode == EditorMode.EXTRACT_MP3) OutputFormat.MP3 else OutputFormat.MP4
        val safeName = ensureExtension(fileName, format.extension)
        return ExportRepository.startExport(
            context.applicationContext,
            ExportRequest(exportTimeline, safeName, format)
        )
    }

    fun cancelExport(context: Context) {
        ExportRepository.cancelExport(context)
    }

    fun resetExportState() {
        ExportRepository.reset()
    }

    private fun buildEffectiveExportTimeline(): TimelineState {
        val base = _timeline.value
        val seg = base.selectedSegment ?: return base
        val m = _marks.value
        return if (!m.awaitingSecondTap && m.hasActiveCut(seg.durationMs)) {
            TimelineReducer.applySelectionCut(
                state = base,
                segmentId = seg.id,
                markStartMs = m.markStartMs,
                markEndMs = m.markEndMs,
                cutMode = m.cutMode
            )
        } else {
            base
        }
    }

    private fun resetMarksForSelected(state: TimelineState) {
        val seg = state.selectedSegment
        _marks.value = SelectionMarksUi(
            markStartMs = 0L,
            markEndMs = seg?.durationMs ?: 0L,
            awaitingSecondTap = false,
            firstTapMs = 0L,
            cutMode = _marks.value.cutMode
        )
    }

    private fun ensureExtension(name: String, ext: String): String {
        val cleaned = name.replace('/', '_').replace('\\', '_').trim().ifEmpty { defaultExportFileName() }
        val base = cleaned.substringBeforeLast('.', cleaned)
        return "$base.$ext"
    }
}
