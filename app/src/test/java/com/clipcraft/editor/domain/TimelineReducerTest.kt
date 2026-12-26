package com.clipcraft.editor.domain

import com.clipcraft.editor.domain.model.AudioOverlayState
import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.domain.model.RangeColor
import com.clipcraft.editor.domain.model.SelectionCutMode
import com.clipcraft.editor.domain.model.TimelineState
import com.clipcraft.editor.domain.model.VisualRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineReducerTest {

    private fun clip(id: String, durationMs: Long) = MediaSegment(
        id = id,
        sourceUri = "content://media/$id",
        displayName = "$id.mp4",
        sourceDurationMs = durationMs
    )

    @Test
    fun visualRanges_show_red_middle_and_green_edges_when_cutting_marked_section() {
        val ranges = TimelineReducer.computeVisualRanges(
            segmentDurationMs = 10_000L,
            markStartMs = 2_000L,
            markEndMs = 6_000L,
            cutMode = SelectionCutMode.CUT_OUT_MARKED
        )
        assertEquals(
            listOf(
                VisualRange(0L, 2_000L, RangeColor.GREEN_KEEP),
                VisualRange(2_000L, 6_000L, RangeColor.RED_CUT),
                VisualRange(6_000L, 10_000L, RangeColor.GREEN_KEEP)
            ),
            ranges
        )
    }

    @Test
    fun visualRanges_show_green_middle_and_red_edges_when_keeping_only_marked_section() {
        val ranges = TimelineReducer.computeVisualRanges(
            segmentDurationMs = 10_000L,
            markStartMs = 2_000L,
            markEndMs = 7_000L,
            cutMode = SelectionCutMode.KEEP_ONLY_MARKED
        )
        assertEquals(
            listOf(
                VisualRange(0L, 2_000L, RangeColor.RED_CUT),
                VisualRange(2_000L, 7_000L, RangeColor.GREEN_KEEP),
                VisualRange(7_000L, 10_000L, RangeColor.RED_CUT)
            ),
            ranges
        )
    }

    @Test
    fun visualRanges_are_all_green_when_no_marks_set() {
        val ranges = TimelineReducer.computeVisualRanges(10_000L, 0L, 10_000L, SelectionCutMode.CUT_OUT_MARKED)
        assertEquals(listOf(VisualRange(0L, 10_000L, RangeColor.GREEN_KEEP)), ranges)
    }

    @Test
    fun applySelectionCut_cuts_out_red_middle_and_keeps_green_parts() {
        val base = TimelineReducer.appendClips(TimelineState(EditorMode.VIDEO), listOf(clip("a", 12_000L)))
        val cut = TimelineReducer.applySelectionCut(
            state = base,
            segmentId = "a",
            markStartMs = 3_000L,
            markEndMs = 8_000L,
            cutMode = SelectionCutMode.CUT_OUT_MARKED
        ) { "a_right" }

        assertEquals(2, cut.segments.size)
        assertEquals(0L, cut.segments[0].trimStartMs)
        assertEquals(3_000L, cut.segments[0].trimEndMs)
        assertEquals(8_000L, cut.segments[1].trimStartMs)
        assertEquals(12_000L, cut.segments[1].trimEndMs)
        assertEquals(7_000L, cut.totalDurationMs)
    }

    @Test
    fun applySelectionCut_keeps_only_marked_range_when_keep_mode() {
        val base = TimelineReducer.appendClips(TimelineState(EditorMode.VIDEO), listOf(clip("a", 10_000L)))
        val trimmed = TimelineReducer.applySelectionCut(
            state = base,
            segmentId = "a",
            markStartMs = 2_000L,
            markEndMs = 6_500L,
            cutMode = SelectionCutMode.KEEP_ONLY_MARKED
        )

        assertEquals(1, trimmed.segments.size)
        assertEquals(2_000L, trimmed.segments[0].trimStartMs)
        assertEquals(6_500L, trimmed.segments[0].trimEndMs)
        assertEquals(4_500L, trimmed.totalDurationMs)
    }

    @Test
    fun delete_last_remaining_segment_leaves_empty_state_cleanly() {
        val state = TimelineReducer.appendClips(TimelineState(EditorMode.VIDEO), listOf(clip("a", 4_000L)))
        val afterDelete = TimelineReducer.deleteSegment(state, "a")

        assertTrue(afterDelete.segments.isEmpty())
        assertNull(afterDelete.selectedSegmentId)
        assertEquals(0L, afterDelete.totalDurationMs)
    }

    @Test
    fun move_segment_reorders_joined_clips() {
        val state = TimelineReducer.appendClips(
            TimelineState(EditorMode.VIDEO),
            listOf(clip("a", 2_000L), clip("b", 3_000L), clip("c", 4_000L))
        )
        val moved = TimelineReducer.moveSegment(state, "c", -1)
        assertEquals(listOf("a", "c", "b"), moved.segments.map { it.id })
    }

    @Test
    fun undo_restores_previous_state_after_selection_cut() {
        val controller = TimelineController(EditorMode.VIDEO)
        controller.applyEdit { TimelineReducer.appendClips(it, listOf(clip("a", 8_000L))) }
        controller.applyEdit {
            TimelineReducer.applySelectionCut(it, "a", 2_000L, 5_000L, SelectionCutMode.CUT_OUT_MARKED) { "b" }
        }

        assertEquals(2, controller.state.segments.size)
        assertEquals(5_000L, controller.state.totalDurationMs)
        assertTrue(controller.state.canUndo)

        controller.undo()
        assertEquals(1, controller.state.segments.size)
        assertEquals(8_000L, controller.state.totalDurationMs)

        controller.undo()
        assertTrue(controller.state.segments.isEmpty())
        assertFalse(controller.state.canUndo)
    }

    @Test
    fun audio_overlay_offset_and_volume_clamping() {
        val state = TimelineState(EditorMode.VIDEO_AUDIO)
        val overlay = AudioOverlayState(
            sourceUri = "content://media/song.mp3",
            displayName = "song.mp3",
            sourceDurationMs = 30_000L,
            trimStartMs = -500L,
            trimEndMs = 40_000L,
            offsetInVideoMs = -100L,
            originalVideoVolume = 1.5f,
            overlayVolume = -0.2f
        )
        val updated = TimelineReducer.setAudioOverlay(state, overlay).audioOverlay!!

        assertEquals(0L, updated.trimStartMs)
        assertEquals(30_000L, updated.trimEndMs)
        assertEquals(0L, updated.offsetInVideoMs)
        assertEquals(1f, updated.originalVideoVolume, 0.001f)
        assertEquals(0f, updated.overlayVolume, 0.001f)
    }

    @Test
    fun keepOnlyMarked_tiny_range_leaves_state_unchanged_instead_of_deleting() {
        val base = TimelineReducer.appendClips(TimelineState(EditorMode.VIDEO), listOf(clip("a", 10_000L)))
        val unchanged = TimelineReducer.applySelectionCut(
            state = base,
            segmentId = "a",
            markStartMs = 2_000L,
            markEndMs = 2_050L,
            cutMode = SelectionCutMode.KEEP_ONLY_MARKED
        )
        assertEquals(base, unchanged)
    }

    @Test
    fun visualRanges_merges_tiny_edges_into_red_for_cut_out_mode() {
        val ranges = TimelineReducer.computeVisualRanges(
            segmentDurationMs = 10_000L,
            markStartMs = 50L,
            markEndMs = 9_950L,
            cutMode = SelectionCutMode.CUT_OUT_MARKED
        )
        assertEquals(listOf(VisualRange(0L, 10_000L, RangeColor.RED_CUT)), ranges)

        val base = TimelineReducer.appendClips(TimelineState(EditorMode.VIDEO), listOf(clip("a", 10_000L)))
        val after = TimelineReducer.applySelectionCut(
            state = base,
            segmentId = "a",
            markStartMs = 50L,
            markEndMs = 9_950L,
            cutMode = SelectionCutMode.CUT_OUT_MARKED
        )
        // Must not silently delete entire clip when nothing valid remains
        assertEquals(base, after)
    }

    @Test
    fun delete_non_selected_segment_preserves_current_selection() {
        val state = TimelineReducer.appendClips(
            TimelineState(EditorMode.VIDEO),
            listOf(clip("a", 2_000L), clip("b", 3_000L), clip("c", 4_000L))
        )
        val selectedB = TimelineReducer.selectSegment(state, "b")
        val afterDelete = TimelineReducer.deleteSegment(selectedB, "a")
        assertEquals(listOf("b", "c"), afterDelete.segments.map { it.id })
        assertEquals("b", afterDelete.selectedSegmentId)
    }

    @Test
    fun move_segment_handles_int_max_without_overflow() {
        val state = TimelineReducer.appendClips(
            TimelineState(EditorMode.VIDEO),
            listOf(clip("a", 2_000L), clip("b", 3_000L), clip("c", 4_000L))
        )
        val movedEnd = TimelineReducer.moveSegment(state, "a", Int.MAX_VALUE)
        assertEquals(listOf("b", "c", "a"), movedEnd.segments.map { it.id })
        val movedStart = TimelineReducer.moveSegment(movedEnd, "a", Int.MIN_VALUE)
        assertEquals(listOf("a", "b", "c"), movedStart.segments.map { it.id })
    }

    @Test
    fun audio_overlay_sanitizes_nan_volumes_and_negative_duration() {
        val state = TimelineState(EditorMode.VIDEO_AUDIO)
        val overlay = AudioOverlayState(
            sourceUri = "content://media/song.mp3",
            displayName = "song.mp3",
            sourceDurationMs = -100L,
            trimStartMs = 50L,
            trimEndMs = 200L,
            originalVideoVolume = Float.NaN,
            overlayVolume = Float.NaN
        )
        val sanitized = TimelineReducer.setAudioOverlay(state, overlay).audioOverlay!!
        assertEquals(0L, sanitized.sourceDurationMs)
        assertEquals(0L, sanitized.trimStartMs)
        assertEquals(0L, sanitized.trimEndMs)
        assertEquals(1f, sanitized.originalVideoVolume, 0.001f)
        assertEquals(1f, sanitized.overlayVolume, 0.001f)
    }

    @Test
    fun updateTransient_snapshots_once_per_burst_and_undo_restores_pre_drag() {
        val controller = TimelineController(EditorMode.VIDEO_AUDIO)
        controller.applyEdit { TimelineReducer.appendClips(it, listOf(clip("a", 10_000L))) }
        val overlay = AudioOverlayState("uri://m", "m.mp3", 10_000L, overlayVolume = 0.5f)
        controller.applyEdit { TimelineReducer.setAudioOverlay(it, overlay) }

        controller.updateTransient { it.copy(audioOverlay = it.audioOverlay?.copy(overlayVolume = 0.6f)) }
        controller.updateTransient { it.copy(audioOverlay = it.audioOverlay?.copy(overlayVolume = 0.9f)) }
        assertEquals(0.9f, controller.state.audioOverlay!!.overlayVolume, 0.001f)

        controller.undo()
        assertEquals(0.5f, controller.state.audioOverlay!!.overlayVolume, 0.001f)
    }
}
