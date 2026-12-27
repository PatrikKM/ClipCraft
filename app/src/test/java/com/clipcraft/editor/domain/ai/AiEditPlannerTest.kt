package com.clipcraft.editor.domain.ai

import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.domain.model.RangeColor
import com.clipcraft.editor.domain.model.VisualRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEditPlannerTest {

    private fun sampleVideo(durationMs: Long = 20_000L, hasAudio: Boolean = true) = MediaSegment(
        id = "vid1",
        sourceUri = "content://media/vid1",
        displayName = "sample.mp4",
        sourceDurationMs = durationMs,
        trimStartMs = 0L,
        trimEndMs = durationMs,
        width = 1920,
        height = 1080,
        hasAudio = hasAudio
    )

    @Test
    fun parseBlackDetect_extracts_sorted_ranges_clamped_to_duration() {
        val logs = """
            [blackdetect @ 0x1] black_start:5.5 black_end:7.25 black_duration:1.75
            [blackdetect @ 0x1] black_start:0.0 black_end:1.2 black_duration:1.2
            [blackdetect @ 0x1] black_start:19.0 black_end:25.0 black_duration:6.0
        """.trimIndent()
        val parsed = FfmpegAnalysisParser.parseBlackDetect(logs, 20_000L)
        assertEquals(
            listOf(
                TimeRangeMs(0L, 1_200L),
                TimeRangeMs(5_500L, 7_250L),
                TimeRangeMs(19_000L, 20_000L)
            ),
            parsed
        )
    }

    @Test
    fun parseSilenceDetect_closes_unclosed_trailing_silence() {
        val logs = """
            [silencedetect @ 0x1] silence_start: 1.0
            [silencedetect @ 0x1] silence_end: 3.5 | silence_duration: 2.5
            [silencedetect @ 0x1] silence_start: 17.2
        """.trimIndent()
        val parsed = FfmpegAnalysisParser.parseSilenceDetect(logs, 20_000L)
        assertEquals(
            listOf(
                TimeRangeMs(1_000L, 3_500L),
                TimeRangeMs(17_200L, 20_000L)
            ),
            parsed
        )
    }

    @Test
    fun parseFreezeDetect_and_volumeDetect_and_sceneChanges() {
        val logs = """
            [freezedetect @ 0x1] lavfi.freezedetect.freeze_start: 4.0
            [freezedetect @ 0x1] lavfi.freezedetect.freeze_end: 8.5
            [Parsed_volumedetect_1 @ 0x2] mean_volume: -24.5 dB
            [Parsed_volumedetect_1 @ 0x2] max_volume: -5.2 dB
            lavfi.scd.time: 2.500
            lavfi.scd.time: 9.750
        """.trimIndent()
        assertEquals(listOf(TimeRangeMs(4_000L, 8_500L)), FfmpegAnalysisParser.parseFreezeDetect(logs, 20_000L))
        assertEquals(-24.5 to -5.2, FfmpegAnalysisParser.parseVolumeDetect(logs))
        assertEquals(listOf(2_500L, 9_750L), FfmpegAnalysisParser.parseSceneChanges(logs))
    }

    @Test
    fun buildPlan_balanced_proposes_cuts_color_audio_and_fades() {
        val seg = sampleVideo(20_000L, hasAudio = true)
        val report = VideoAnalysisReport(
            durationMs = 20_000L,
            hasAudio = true,
            blackRanges = listOf(TimeRangeMs(0L, 1_000L)),
            silenceRanges = listOf(TimeRangeMs(5_000L, 8_000L)),
            freezeRanges = listOf(TimeRangeMs(12_000L, 16_000L)),
            sceneChangeTimestampsMs = listOf(10_000L),
            meanVolumeDb = -25.0,
            maxVolumeDb = -6.0,
            avgLuma = 70.0,
            lumaStdDev = 30.0,
            avgSaturation = 0.22
        )

        val plan = AiEditPlanner.buildPlan(seg, report, AiEditPreset.BALANCED)
        val kinds = plan.steps.map { it.kind }

        assertTrue(AiStepKind.REMOVE_BLACK_FRAMES in kinds)
        assertTrue(AiStepKind.TRIM_SILENCE in kinds)
        assertTrue(AiStepKind.REMOVE_STATIC_FREEZES in kinds)
        assertTrue(AiStepKind.ENHANCE_EXPOSURE_COLOR in kinds)
        assertTrue(AiStepKind.NORMALIZE_AUDIO in kinds)
        assertTrue(AiStepKind.ADD_SMOOTH_FADES in kinds)
        assertFalse(AiStepKind.SHARPEN_DETAIL in kinds)
        assertFalse(plan.guardrailApplied)
        assertTrue(plan.estimatedOutputDurationMs < plan.originalDurationMs)
        val enh = requireNotNull(plan.enhancement)
        assertTrue(enh.normalizeAudio)
        assertTrue(enh.brightness > 0f)
    }

    @Test
    fun buildPlan_cleanup_keeps_interior_silence_and_dynamic_adds_sharpen() {
        val seg = sampleVideo(20_000L, hasAudio = true)
        val report = VideoAnalysisReport(
            durationMs = 20_000L,
            hasAudio = true,
            silenceRanges = listOf(
                TimeRangeMs(0L, 1_500L),
                TimeRangeMs(8_000L, 10_000L)
            ),
            avgLuma = 128.0,
            lumaStdDev = 50.0,
            avgSaturation = 0.20
        )

        val cleanup = AiEditPlanner.buildPlan(seg, report, AiEditPreset.CLEANUP)
        val silenceStep = cleanup.steps.first { it.kind == AiStepKind.TRIM_SILENCE }
        assertEquals(1, silenceStep.cutRanges.size)
        assertEquals(0L, silenceStep.cutRanges.first().startMs)

        val dynamic = AiEditPlanner.buildPlan(seg, report, AiEditPreset.DYNAMIC)
        assertTrue(dynamic.steps.any { it.kind == AiStepKind.SHARPEN_DETAIL })
        assertTrue(dynamic.enhancement!!.unsharpEnabled)
    }

    @Test
    fun buildPlan_guardrail_keeps_full_video_when_cuts_would_remove_almost_everything() {
        val seg = sampleVideo(10_000L, hasAudio = false)
        val report = VideoAnalysisReport(
            durationMs = 10_000L,
            hasAudio = false,
            blackRanges = listOf(TimeRangeMs(0L, 9_500L))
        )

        val plan = AiEditPlanner.buildPlan(seg, report, AiEditPreset.BALANCED)
        assertTrue(plan.guardrailApplied)
        assertEquals(10_000L, plan.estimatedOutputDurationMs)
        assertEquals(1, plan.keptSegments.size)
    }

    @Test
    fun buildPlan_clean_video_emits_keep_clean_step_when_duration_too_short_for_fade() {
        val seg = sampleVideo(2_000L, hasAudio = false)
        val report = VideoAnalysisReport(durationMs = 2_000L, hasAudio = false)

        val plan = AiEditPlanner.buildPlan(seg, report, AiEditPreset.BALANCED)
        assertEquals(listOf(AiStepKind.KEEP_CLEAN_VIDEO), plan.steps.map { it.kind })
        assertNull(plan.enhancement)
        assertEquals(2_000L, plan.estimatedOutputDurationMs)
    }

    @Test
    fun toggleStep_recomputes_visual_ranges_and_materialized_timeline() {
        val seg = sampleVideo(10_000L, hasAudio = true)
        val report = VideoAnalysisReport(
            durationMs = 10_000L,
            hasAudio = true,
            blackRanges = listOf(TimeRangeMs(0L, 2_000L)),
            meanVolumeDb = -26.0
        )

        val plan = AiEditPlanner.buildPlan(seg, report, AiEditPreset.BALANCED)
        assertEquals(8_000L, plan.estimatedOutputDurationMs)
        assertEquals(
            listOf(
                VisualRange(0L, 2_000L, RangeColor.RED_CUT),
                VisualRange(2_000L, 10_000L, RangeColor.GREEN_KEEP)
            ),
            AiEditPlanner.computeVisualRanges(plan)
        )

        val withoutBlack = AiEditPlanner.toggleStep(plan, "step_black")
        assertEquals(10_000L, withoutBlack.estimatedOutputDurationMs)
        assertEquals(listOf(VisualRange(0L, 10_000L, RangeColor.GREEN_KEEP)), AiEditPlanner.computeVisualRanges(withoutBlack))

        val timeline = AiEditPlanner.materializeTimeline(withoutBlack)
        assertEquals(EditorMode.AI_EDIT, timeline.mode)
        assertEquals(1, timeline.segments.size)
        assertNotNull(timeline.enhancement)
    }
}
