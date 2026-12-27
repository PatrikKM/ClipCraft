package com.clipcraft.editor.domain.ai

import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.domain.model.RangeColor
import com.clipcraft.editor.domain.model.TimelineState
import com.clipcraft.editor.domain.model.VideoEnhancement
import com.clipcraft.editor.domain.model.VisualRange
import java.util.UUID

object AiEditPlanner {

    private const val MIN_BLACK_MS = 200L
    private const val MIN_KEPT_SLIVER_MS = 350L
    private const val MIN_RETAINED_MS = 1_000L
    private const val MIN_RETAINED_RATIO = 0.15
    private const val EDGE_TOLERANCE_MS = 500L
    private const val FADE_DURATION_MS = 300L
    private const val MIN_DURATION_FOR_FADE_MS = 2_500L

    fun buildPlan(
        segment: MediaSegment,
        report: VideoAnalysisReport,
        preset: AiEditPreset
    ): AiEditPlan {
        val durationMs = segment.durationMs.coerceAtLeast(report.durationMs)
        val steps = mutableListOf<AiPlanStep>()
        val claimedCuts = mutableListOf<TimeRangeMs>()

        // 1. Black frames
        val blackCuts = mergeRanges(
            report.blackRanges
                .map { TimeRangeMs(it.startMs.coerceIn(0L, durationMs), it.endMs.coerceIn(0L, durationMs)) }
                .filter { it.durationMs >= MIN_BLACK_MS }
        )
        if (blackCuts.isNotEmpty()) {
            claimedCuts.addAll(blackCuts)
            steps.add(
                AiPlanStep(
                    id = "step_black",
                    kind = AiStepKind.REMOVE_BLACK_FRAMES,
                    cutRanges = blackCuts,
                    totalCutMs = blackCuts.sumOf { it.durationMs },
                    metricPrimary = blackCuts.size.toDouble()
                )
            )
        }

        // 2. Silence trimming
        if (report.hasAudio && report.silenceRanges.isNotEmpty()) {
            val rawSilences = report.silenceRanges.mapNotNull { range ->
                val clampedStart = range.startMs.coerceIn(0L, durationMs)
                val clampedEnd = range.endMs.coerceIn(clampedStart, durationMs)
                val isLeading = clampedStart <= EDGE_TOLERANCE_MS
                val isTrailing = durationMs - clampedEnd <= EDGE_TOLERANCE_MS

                if (!preset.cutMidSilence && !isLeading && !isTrailing) {
                    return@mapNotNull null
                }

                val cutStart = if (isLeading) clampedStart else clampedStart + preset.silencePaddingMs
                val cutEnd = if (isTrailing) clampedEnd else clampedEnd - preset.silencePaddingMs
                if (cutEnd - cutStart >= MIN_BLACK_MS) TimeRangeMs(cutStart, cutEnd) else null
            }
            val silenceCuts = subtractRanges(mergeRanges(rawSilences), mergeRanges(claimedCuts))
                .filter { it.durationMs >= MIN_BLACK_MS }

            if (silenceCuts.isNotEmpty()) {
                claimedCuts.addAll(silenceCuts)
                steps.add(
                    AiPlanStep(
                        id = "step_silence",
                        kind = AiStepKind.TRIM_SILENCE,
                        cutRanges = silenceCuts,
                        totalCutMs = silenceCuts.sumOf { it.durationMs },
                        metricPrimary = silenceCuts.size.toDouble()
                    )
                )
            }
        }

        // 3. Static freeze frames (non-overlapping remainder after black/silence)
        if (report.freezeRanges.isNotEmpty()) {
            val filteredFreezes = report.freezeRanges.mapNotNull { range ->
                val clampedStart = range.startMs.coerceIn(0L, durationMs)
                val clampedEnd = range.endMs.coerceIn(clampedStart, durationMs)
                val isEdge = clampedStart <= EDGE_TOLERANCE_MS || durationMs - clampedEnd <= EDGE_TOLERANCE_MS
                if (preset == AiEditPreset.CLEANUP && (!isEdge || clampedEnd - clampedStart < 4_000L)) {
                    return@mapNotNull null
                }
                if (clampedEnd - clampedStart >= (preset.minFreezeSec * 1000.0).toLong()) {
                    val pad = if (isEdge) 0L else 250L
                    val cutStart = clampedStart + pad
                    val cutEnd = clampedEnd - pad
                    if (cutEnd - cutStart >= 500L) TimeRangeMs(cutStart, cutEnd) else null
                } else {
                    null
                }
            }
            val freezeCuts = subtractRanges(mergeRanges(filteredFreezes), mergeRanges(claimedCuts))
                .filter { it.durationMs >= 500L }

            if (freezeCuts.isNotEmpty()) {
                claimedCuts.addAll(freezeCuts)
                steps.add(
                    AiPlanStep(
                        id = "step_freeze",
                        kind = AiStepKind.REMOVE_STATIC_FREEZES,
                        cutRanges = freezeCuts,
                        totalCutMs = freezeCuts.sumOf { it.durationMs },
                        metricPrimary = freezeCuts.size.toDouble()
                    )
                )
            }
        }

        // 4. Exposure & color enhancement
        val avgLuma = report.avgLuma
        if (avgLuma != null) {
            var brightness = 0f
            var contrast = 1.0f
            var saturation = 1.0f

            when {
                avgLuma < 85.0 -> {
                    brightness = if (avgLuma < 55.0) 0.10f else 0.06f
                    contrast = 1.06f
                }
                avgLuma > 195.0 -> {
                    brightness = -0.05f
                    contrast = 1.05f
                }
            }
            val stdDev = report.lumaStdDev
            if (stdDev != null && stdDev < 36.0) {
                contrast = maxOf(contrast, 1.10f)
                saturation = maxOf(saturation, 1.08f)
            }
            val avgSat = report.avgSaturation
            if (preset == AiEditPreset.DYNAMIC && avgSat != null && avgSat < 0.30) {
                saturation = maxOf(saturation, 1.10f)
            }

            if (brightness != 0f || contrast != 1.0f || saturation != 1.0f) {
                steps.add(
                    AiPlanStep(
                        id = "step_color",
                        kind = AiStepKind.ENHANCE_EXPOSURE_COLOR,
                        metricPrimary = avgLuma,
                        metricSecondary = stdDev ?: 0.0,
                        brightnessDelta = brightness,
                        contrastVal = contrast,
                        saturationVal = saturation
                    )
                )
            }
        }

        // 5. Detail sharpen in DYNAMIC preset
        if (preset.enableSharpen) {
            steps.add(
                AiPlanStep(
                    id = "step_sharpen",
                    kind = AiStepKind.SHARPEN_DETAIL
                )
            )
        }

        // 6. Audio loudness normalization
        if (report.hasAudio) {
            val meanDb = report.meanVolumeDb
            val maxDb = report.maxVolumeDb
            val needsNorm = (meanDb != null && (meanDb < -20.0 || meanDb > -10.0)) ||
                (maxDb != null && maxDb < -3.0)
            if (needsNorm) {
                steps.add(
                    AiPlanStep(
                        id = "step_loudnorm",
                        kind = AiStepKind.NORMALIZE_AUDIO,
                        metricPrimary = meanDb ?: -24.0,
                        metricSecondary = maxDb ?: -6.0
                    )
                )
            }
        }

        // 7. Smooth intro/outro fade
        if (durationMs >= MIN_DURATION_FOR_FADE_MS) {
            steps.add(
                AiPlanStep(
                    id = "step_fades",
                    kind = AiStepKind.ADD_SMOOTH_FADES,
                    metricPrimary = FADE_DURATION_MS.toDouble()
                )
            )
        }

        // 8. Clean-video informational step if nothing actionable was proposed
        if (steps.isEmpty()) {
            steps.add(
                AiPlanStep(
                    id = "step_clean",
                    kind = AiStepKind.KEEP_CLEAN_VIDEO
                )
            )
        }

        val initialPlan = AiEditPlan(
            preset = preset,
            sourceSegment = segment,
            report = report,
            steps = steps,
            keptSegments = listOf(segment),
            enhancement = null,
            originalDurationMs = durationMs,
            estimatedOutputDurationMs = durationMs,
            guardrailApplied = false
        )
        return recomputePlan(initialPlan)
    }

    fun toggleStep(plan: AiEditPlan, stepId: String): AiEditPlan {
        val updatedSteps = plan.steps.map { step ->
            if (step.id == stepId && step.kind != AiStepKind.KEEP_CLEAN_VIDEO) {
                step.copy(enabled = !step.enabled)
            } else {
                step
            }
        }
        return recomputePlan(plan.copy(steps = updatedSteps))
    }

    fun recomputePlan(plan: AiEditPlan): AiEditPlan {
        val durationMs = plan.originalDurationMs
        val seg = plan.sourceSegment
        val enabledCuts = mergeRanges(
            plan.steps
                .filter { it.enabled && it.cutRanges.isNotEmpty() }
                .flatMap { it.cutRanges }
        )

        var guardrailApplied = false
        val keptRanges: List<TimeRangeMs> = if (enabledCuts.isEmpty()) {
            listOf(TimeRangeMs(0L, durationMs))
        } else {
            val rawKept = subtractRanges(listOf(TimeRangeMs(0L, durationMs)), enabledCuts)
                .filter { it.durationMs >= MIN_KEPT_SLIVER_MS }
            val totalKept = rawKept.sumOf { it.durationMs }
            val minAllowed = if (durationMs >= 3_000L) {
                maxOf(MIN_RETAINED_MS, (durationMs * MIN_RETAINED_RATIO).toLong())
            } else {
                minOf(MIN_RETAINED_MS, durationMs)
            }
            if (rawKept.isEmpty() || totalKept < minAllowed) {
                guardrailApplied = true
                listOf(TimeRangeMs(0L, durationMs))
            } else {
                rawKept
            }
        }

        val keptSegments = keptRanges.mapIndexed { idx, r ->
            val id = if (idx == 0) seg.id else "${seg.id}_ai_$idx"
            seg.copy(
                id = id,
                trimStartMs = seg.trimStartMs + r.startMs,
                trimEndMs = seg.trimStartMs + r.endMs
            )
        }
        val outputDuration = keptSegments.sumOf { it.durationMs }

        val colorStep = plan.steps.firstOrNull { it.enabled && it.kind == AiStepKind.ENHANCE_EXPOSURE_COLOR }
        val sharpenStep = plan.steps.firstOrNull { it.enabled && it.kind == AiStepKind.SHARPEN_DETAIL }
        val normStep = plan.steps.firstOrNull { it.enabled && it.kind == AiStepKind.NORMALIZE_AUDIO }
        val fadeStep = plan.steps.firstOrNull { it.enabled && it.kind == AiStepKind.ADD_SMOOTH_FADES }

        val enhancement = VideoEnhancement(
            brightness = colorStep?.brightnessDelta ?: 0f,
            contrast = colorStep?.contrastVal ?: 1.0f,
            saturation = colorStep?.saturationVal ?: 1.0f,
            unsharpEnabled = sharpenStep != null,
            normalizeAudio = normStep != null && seg.hasAudio,
            fadeInOutMs = if (fadeStep != null && outputDuration >= FADE_DURATION_MS * 3L) FADE_DURATION_MS else 0L
        ).takeIf { it.hasVideoFilter || it.normalizeAudio }

        return plan.copy(
            keptSegments = keptSegments,
            enhancement = enhancement,
            estimatedOutputDurationMs = outputDuration,
            guardrailApplied = guardrailApplied
        )
    }

    fun computeVisualRanges(plan: AiEditPlan): List<VisualRange> {
        val durationMs = plan.originalDurationMs
        if (durationMs <= 0L) return emptyList()
        val baseTrimStart = plan.sourceSegment.trimStartMs
        val ranges = mutableListOf<VisualRange>()
        var cursor = 0L

        for (seg in plan.keptSegments) {
            val relStart = (seg.trimStartMs - baseTrimStart).coerceIn(0L, durationMs)
            val relEnd = (seg.trimEndMs - baseTrimStart).coerceIn(relStart, durationMs)
            if (relStart > cursor) {
                ranges.add(VisualRange(cursor, relStart, RangeColor.RED_CUT))
            }
            if (relEnd > relStart) {
                ranges.add(VisualRange(relStart, relEnd, RangeColor.GREEN_KEEP))
            }
            cursor = relEnd
        }
        if (cursor < durationMs) {
            ranges.add(VisualRange(cursor, durationMs, RangeColor.RED_CUT))
        }
        return ranges
    }

    fun materializeTimeline(plan: AiEditPlan): TimelineState {
        return TimelineState(
            mode = EditorMode.AI_EDIT,
            segments = plan.keptSegments,
            selectedSegmentId = plan.keptSegments.firstOrNull()?.id,
            enhancement = plan.enhancement
        )
    }

    internal fun mergeRanges(ranges: List<TimeRangeMs>): List<TimeRangeMs> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedBy { it.startMs }
        val merged = mutableListOf(sorted.first())
        for (i in 1 until sorted.size) {
            val prev = merged.last()
            val cur = sorted[i]
            if (cur.startMs <= prev.endMs) {
                merged[merged.lastIndex] = TimeRangeMs(prev.startMs, maxOf(prev.endMs, cur.endMs))
            } else {
                merged.add(cur)
            }
        }
        return merged
    }

    internal fun subtractRanges(base: List<TimeRangeMs>, cuts: List<TimeRangeMs>): List<TimeRangeMs> {
        if (base.isEmpty()) return emptyList()
        if (cuts.isEmpty()) return base
        val mergedCuts = mergeRanges(cuts)
        val result = mutableListOf<TimeRangeMs>()

        for (b in base) {
            var cursor = b.startMs
            for (c in mergedCuts) {
                if (c.endMs <= cursor) continue
                if (c.startMs >= b.endMs) break
                if (c.startMs > cursor) {
                    result.add(TimeRangeMs(cursor, c.startMs))
                }
                cursor = maxOf(cursor, c.endMs)
                if (cursor >= b.endMs) break
            }
            if (cursor < b.endMs) {
                result.add(TimeRangeMs(cursor, b.endMs))
            }
        }
        return result
    }
}
