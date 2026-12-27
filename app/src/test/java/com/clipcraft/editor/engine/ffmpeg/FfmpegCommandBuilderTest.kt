package com.clipcraft.editor.engine.ffmpeg

import com.clipcraft.editor.domain.model.AudioOverlayState
import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.domain.model.TimelineState
import com.clipcraft.editor.domain.model.VideoEnhancement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FfmpegCommandBuilderTest {

    @Test
    fun resolveCanvasSize_swaps_portrait_rotation_and_caps_4k_to_even_1080p() {
        val portrait4k = MediaSegment("1", "uri://1", "v.mp4", 5000L, width = 3840, height = 2160, rotationDegrees = 90)
        assertEquals(CanvasSize(1080, 1920), FfmpegCommandBuilder.resolveCanvasSize(portrait4k))

        val landscape1080 = MediaSegment("2", "uri://2", "v.mp4", 5000L, width = 1920, height = 1080, rotationDegrees = 0)
        assertEquals(CanvasSize(1920, 1080), FfmpegCommandBuilder.resolveCanvasSize(landscape1080))
    }

    @Test
    fun buildVideoArgs_joins_cut_segments_from_single_input_with_silent_fallback() {
        val state = TimelineState(
            mode = EditorMode.VIDEO,
            segments = listOf(
                MediaSegment("s1", "uri://a", "a.mp4", 10_000L, 0L, 3_000L, 1080, 1920, hasAudio = true),
                MediaSegment("s2", "uri://a", "a.mp4", 10_000L, 6_000L, 10_000L, 1080, 1920, hasAudio = false)
            )
        )
        val args = FfmpegCommandBuilder.buildVideoArgs(
            state = state,
            resolvedInputs = mapOf("uri://a" to "/tmp/a.mp4"),
            outputPath = "/tmp/out.mp4"
        ).toList()

        // Unique input URI passed only once
        assertEquals(1, args.count { it == "/tmp/a.mp4" })
        val fc = args[args.indexOf("-filter_complex") + 1]
        assertTrue(fc.contains("trim=start=0.000:end=3.000"))
        assertTrue(fc.contains("trim=start=6.000:end=10.000"))
        assertTrue(fc.contains("anullsrc=channel_layout=stereo:sample_rate=48000:d=4.000[a1]"))
        assertTrue(fc.contains("concat=n=2:v=1:a=1[vout][origa]"))
        assertTrue(args.contains("libx264"))
        assertEquals("/tmp/out.mp4", args.last())
    }

    @Test
    fun buildVideoArgs_mixes_mp3_overlay_with_delay_and_volumes() {
        val state = TimelineState(
            mode = EditorMode.VIDEO_AUDIO,
            segments = listOf(
                MediaSegment("s1", "uri://v", "v.mp4", 15_000L, 0L, 15_000L, 1920, 1080, hasAudio = true)
            ),
            audioOverlay = AudioOverlayState(
                sourceUri = "uri://m",
                displayName = "song.mp3",
                sourceDurationMs = 30_000L,
                trimStartMs = 2_000L,
                trimEndMs = 20_000L,
                offsetInVideoMs = 1_500L,
                originalVideoVolume = 0.35f,
                overlayVolume = 0.85f,
                isOriginalMuted = false
            )
        )
        val args = FfmpegCommandBuilder.buildVideoArgs(
            state = state,
            resolvedInputs = mapOf("uri://v" to "saf:1", "uri://m" to "saf:2"),
            outputPath = "/tmp/mix.mp4"
        ).toList()

        val fc = args[args.indexOf("-filter_complex") + 1]
        assertTrue(fc.contains("[1:a]atrim=start=2.000:end=20.000"))
        assertTrue(fc.contains("adelay=1500|1500"))
        assertTrue(fc.contains("volume=0.85"))
        assertTrue(fc.contains("[origa]volume=0.35[origscaled]"))
        assertTrue(fc.contains("amix=inputs=2:duration=first"))
    }

    @Test
    fun buildMp3Args_cuts_and_joins_mp3_segments_with_libmp3lame() {
        val state = TimelineState(
            mode = EditorMode.MP3,
            segments = listOf(
                MediaSegment("m1", "uri://1", "1.mp3", 10_000L, 0L, 4_000L),
                MediaSegment("m2", "uri://2", "2.mp3", 10_000L, 2_000L, 7_000L)
            )
        )
        val args = FfmpegCommandBuilder.buildMp3Args(
            state = state,
            resolvedInputs = mapOf("uri://1" to "saf:1", "uri://2" to "saf:2"),
            outputPath = "/tmp/out.mp3"
        ).toList()

        val fc = args[args.indexOf("-filter_complex") + 1]
        assertTrue(fc.contains("[0:a]atrim=start=0.000:end=4.000"))
        assertTrue(fc.contains("[1:a]atrim=start=2.000:end=7.000"))
        assertTrue(fc.contains("concat=n=2:v=0:a=1[aout]"))
        assertTrue(args.contains("libmp3lame"))
    }

    @Test
    fun buildMp3Args_extracts_audio_from_video_in_extract_mp3_mode() {
        val state = TimelineState(
            mode = EditorMode.EXTRACT_MP3,
            segments = listOf(
                MediaSegment("v1", "uri://video", "clip.mp4", 20_000L, 3_000L, 12_000L, 1920, 1080, hasAudio = true)
            )
        )
        val args = FfmpegCommandBuilder.buildMp3Args(
            state = state,
            resolvedInputs = mapOf("uri://video" to "saf:10"),
            outputPath = "/tmp/extracted.mp3"
        ).toList()

        val fc = args[args.indexOf("-filter_complex") + 1]
        assertTrue(fc.contains("[0:a]atrim=start=3.000:end=12.000"))
        assertTrue(fc.contains("[aout]"))
        assertTrue(args.contains("libmp3lame"))
        assertEquals("/tmp/extracted.mp3", args.last())
    }

    @Test
    fun buildVideoArgs_muted_original_still_connects_origa_graph() {
        val state = TimelineState(
            mode = EditorMode.VIDEO_AUDIO,
            segments = listOf(
                MediaSegment("s1", "uri://v", "v.mp4", 10_000L, 0L, 10_000L, 1920, 1080, hasAudio = true)
            ),
            audioOverlay = AudioOverlayState(
                sourceUri = "uri://m",
                displayName = "song.mp3",
                sourceDurationMs = 20_000L,
                trimStartMs = 0L,
                trimEndMs = 15_000L,
                offsetInVideoMs = 0L,
                originalVideoVolume = 1.0f,
                overlayVolume = 0.7f,
                isOriginalMuted = true
            )
        )
        val args = FfmpegCommandBuilder.buildVideoArgs(
            state = state,
            resolvedInputs = mapOf("uri://v" to "saf:1", "uri://m" to "saf:2"),
            outputPath = "/tmp/muted_mix.mp4"
        ).toList()

        val fc = args[args.indexOf("-filter_complex") + 1]
        assertTrue(fc.contains("[origa]volume=0.00[origscaled]"))
        assertTrue(fc.contains("amix=inputs=2:duration=first:dropout_transition=0:normalize=0[aout]"))
    }

    @Test
    fun buildVideoArgs_normalizes_sar_before_pad() {
        val state = TimelineState(
            mode = EditorMode.VIDEO,
            segments = listOf(
                MediaSegment("s1", "uri://v", "v.mp4", 5_000L, 0L, 5_000L, 1080, 1920, hasAudio = true)
            )
        )
        val args = FfmpegCommandBuilder.buildVideoArgs(
            state = state,
            resolvedInputs = mapOf("uri://v" to "saf:1"),
            outputPath = "/tmp/sar.mp4"
        ).toList()

        val fc = args[args.indexOf("-filter_complex") + 1]
        assertTrue(fc.contains("scale=iw*sar:ih,setsar=1"))
        assertTrue(fc.contains("force_divisible_by=2"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildVideoArgs_rejects_zero_duration_segment() {
        val state = TimelineState(
            mode = EditorMode.VIDEO,
            segments = listOf(MediaSegment("s1", "uri://v", "v.mp4", 5_000L, 2_000L, 2_000L))
        )
        FfmpegCommandBuilder.buildVideoArgs(state, mapOf("uri://v" to "saf:1"), "/tmp/out.mp4")
    }

    @Test
    fun buildVideoArgs_applies_ai_enhancement_filters_and_skips_loudnorm_on_silent_video() {
        val withAudio = TimelineState(
            mode = EditorMode.AI_EDIT,
            segments = listOf(MediaSegment("s1", "uri://v", "v.mp4", 10_000L, 0L, 10_000L, 1920, 1080, hasAudio = true)),
            enhancement = VideoEnhancement(
                brightness = 0.08f,
                contrast = 1.08f,
                saturation = 1.05f,
                unsharpEnabled = true,
                normalizeAudio = true,
                fadeInOutMs = 300L
            )
        )
        val args = FfmpegCommandBuilder.buildVideoArgs(withAudio, mapOf("uri://v" to "saf:1"), "/tmp/ai.mp4").toList()
        val fc = args[args.indexOf("-filter_complex") + 1]
        assertTrue(fc.contains("eq=brightness=0.08:contrast=1.08:saturation=1.05"))
        assertTrue(fc.contains("unsharp=5:5:0.45:5:5:0.0"))
        assertTrue(fc.contains("fade=t=in:st=0:d=0.300"))
        assertTrue(fc.contains("fade=t=out:st=9.700:d=0.300"))
        assertTrue(fc.contains("loudnorm=I=-16:TP=-1.5:LRA=11,aresample=48000"))
        assertEquals("[vfinal]", args[args.indexOf("-map") + 1])
        assertTrue(args.contains("[afinal]"))

        val silent = withAudio.copy(
            segments = listOf(MediaSegment("s1", "uri://v", "v.mp4", 10_000L, 0L, 10_000L, 1920, 1080, hasAudio = false))
        )
        val silentArgs = FfmpegCommandBuilder.buildVideoArgs(silent, mapOf("uri://v" to "saf:1"), "/tmp/ai_silent.mp4").toList()
        val silentFc = silentArgs[silentArgs.indexOf("-filter_complex") + 1]
        assertTrue(!silentFc.contains("loudnorm"))
    }
}
