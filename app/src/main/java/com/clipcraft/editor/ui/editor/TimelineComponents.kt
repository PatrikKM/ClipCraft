package com.clipcraft.editor.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.clipcraft.editor.R
import com.clipcraft.editor.domain.TimelineReducer
import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.domain.model.RangeColor
import com.clipcraft.editor.domain.model.SelectionCutMode
import com.clipcraft.editor.domain.model.VisualRange
import com.clipcraft.editor.ui.common.formatDurationMs

val KeepGreen = Color(0xFF22C55E)
val CutRed = Color(0xFFEF4444)
val PlayheadYellow = Color(0xFFFBBF24)

@Composable
fun CompactTransportBar(
    isPlaying: Boolean,
    playheadMs: Long,
    totalDurationMs: Long,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(
                text = formatDurationMs(playheadMs),
                style = MaterialTheme.typography.labelMedium,
                color = PlayheadYellow,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = { onSeekBy(-1000L) }, enabled = totalDurationMs > 0L) {
                Icon(Icons.Rounded.FastRewind, contentDescription = "-1s")
            }
            FilledTonalIconButton(
                onClick = onTogglePlay,
                enabled = totalDurationMs > 0L,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.action_play),
                    modifier = Modifier.size(26.dp)
                )
            }
            IconButton(onClick = { onSeekBy(1000L) }, enabled = totalDurationMs > 0L) {
                Icon(Icons.Rounded.FastForward, contentDescription = "+1s")
            }
        }

        Text(
            text = formatDurationMs(totalDurationMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Multi-clip pill bar (only shown when 2+ clips are present so single-clip view stays clean).
 */
@Composable
fun ClipSelectorStrip(
    segments: List<MediaSegment>,
    selectedSegmentId: String?,
    totalDurationMs: Long,
    onSelect: (String) -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onDelete: () -> Unit
) {
    if (segments.size <= 1) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.clips_strip_summary, segments.size, formatDurationMs(totalDurationMs)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (selectedSegmentId != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onMoveLeft, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onMoveRight, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.action_delete),
                            tint = CutRed,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            segments.forEachIndexed { idx, seg ->
                val selected = seg.id == selectedSegmentId
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
                    modifier = Modifier.clickable { onSelect(seg.id) }
                ) {
                    Text(
                        text = "#${idx + 1} (${formatDurationMs(seg.durationMs)})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

/**
 * Red/Green cutting deck with:
 * - Mode switch: "Cut out marked (Red)" vs "Keep only marked (Green)"
 * - Green/Red visual bar (tap or drag to scrub playback)
 * - Two dedicated sliders: Slider 1 from start of file, Slider 2 from end of file
 * - Action row: Apply cut / Reset marks / + Add file
 */
@Composable
fun RedGreenCuttingPanel(
    segment: MediaSegment,
    marks: SelectionMarksUi,
    visualRanges: List<VisualRange>,
    localPlayheadMs: Long,
    addLabel: String,
    onCutModeChange: (SelectionCutMode) -> Unit,
    onScrubLocalMs: (Long) -> Unit,
    onStartSliderChanged: (Long) -> Unit,
    onEndSliderChanged: (Long) -> Unit,
    onApplyCut: () -> Unit,
    onResetMarks: () -> Unit,
    onAddMore: () -> Unit
) {
    val dur = segment.durationMs.coerceAtLeast(1L)
    val hasActiveCut = !marks.awaitingSecondTap && marks.hasActiveCut(segment.durationMs)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Mode switch + Green/Red legend
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot(color = KeepGreen, label = stringResource(R.string.legend_stays))
                    LegendDot(color = CutRed, label = stringResource(R.string.legend_cuts))
                }
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = marks.cutMode == SelectionCutMode.CUT_OUT_MARKED,
                    onClick = { onCutModeChange(SelectionCutMode.CUT_OUT_MARKED) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                ) {
                    Text(stringResource(R.string.cut_mode_remove_middle), style = MaterialTheme.typography.labelMedium)
                }
                SegmentedButton(
                    selected = marks.cutMode == SelectionCutMode.KEEP_ONLY_MARKED,
                    onClick = { onCutModeChange(SelectionCutMode.KEEP_ONLY_MARKED) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                ) {
                    Text(stringResource(R.string.cut_mode_keep_middle), style = MaterialTheme.typography.labelMedium)
                }
            }

            // Red/Green visual bar with scrub support + playhead + first-tap pin
            var barWidthPx by remember { mutableStateOf(1f) }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .onSizeChanged { barWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                    .pointerInput(dur) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                            onScrubLocalMs((frac * dur).toLong())
                        }
                    }
                    .pointerInput(dur) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val frac = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                            onScrubLocalMs((frac * dur).toLong())
                        }
                    }
            ) {
                visualRanges.forEach { range ->
                    val startX = (range.startMs.toFloat() / dur.toFloat()) * size.width
                    val endX = (range.endMs.toFloat() / dur.toFloat()) * size.width
                    drawRect(
                        color = if (range.color == RangeColor.GREEN_KEEP) KeepGreen else CutRed,
                        topLeft = Offset(startX, 0f),
                        size = Size((endX - startX).coerceAtLeast(1f), size.height)
                    )
                }

                // If user tapped once in video, show red cut-start pin
                if (marks.awaitingSecondTap) {
                    val tapX = (marks.firstTapMs.toFloat() / dur.toFloat()) * size.width
                    drawLine(
                        color = CutRed,
                        start = Offset(tapX, 0f),
                        end = Offset(tapX, size.height),
                        strokeWidth = 4.dp.toPx()
                    )
                }

                // Current playback needle
                val playX = ((localPlayheadMs.toFloat() / dur.toFloat()) * size.width).coerceIn(2f, size.width - 2f)
                drawLine(
                    color = Color.White,
                    start = Offset(playX, 0f),
                    end = Offset(playX, size.height),
                    strokeWidth = 3.dp.toPx()
                )
            }

            // Slider 1: From start of file (starts left at 0)
            Column {
                Text(
                    text = stringResource(R.string.slider_from_start, formatDurationMs(marks.markStartMs)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = marks.markStartMs.coerceIn(0L, dur).toFloat(),
                    onValueChange = { v ->
                        val maxStart = (marks.markEndMs - TimelineReducer.MIN_SEGMENT_DURATION_MS).coerceAtLeast(0L)
                        val next = v.toLong().coerceIn(0L, maxStart)
                        onStartSliderChanged(next)
                        onScrubLocalMs(next)
                    },
                    valueRange = 0f..dur.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = if (marks.cutMode == SelectionCutMode.CUT_OUT_MARKED) CutRed else KeepGreen,
                        activeTrackColor = if (marks.cutMode == SelectionCutMode.CUT_OUT_MARKED) KeepGreen else CutRed,
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                )
            }

            // Slider 2: From end of file (starts right at duration, drags left)
            Column {
                val fromEndMs = (dur - marks.markEndMs).coerceAtLeast(0L)
                Text(
                    text = stringResource(
                        R.string.slider_from_end,
                        formatDurationMs(marks.markEndMs),
                        formatDurationMs(fromEndMs)
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = marks.markEndMs.coerceIn(0L, dur).toFloat(),
                    onValueChange = { v ->
                        val minEnd = (marks.markStartMs + TimelineReducer.MIN_SEGMENT_DURATION_MS).coerceAtMost(dur)
                        val next = v.toLong().coerceIn(minEnd, dur)
                        onEndSliderChanged(next)
                        onScrubLocalMs(next)
                    },
                    valueRange = 0f..dur.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = if (marks.cutMode == SelectionCutMode.CUT_OUT_MARKED) CutRed else KeepGreen,
                        activeTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        inactiveTrackColor = if (marks.cutMode == SelectionCutMode.CUT_OUT_MARKED) KeepGreen else CutRed
                    )
                )
            }

            // Action buttons row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onApplyCut,
                    enabled = hasActiveCut,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CutRed,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_apply_cut), maxLines = 1)
                }

                OutlinedButton(
                    onClick = onResetMarks,
                    enabled = hasActiveCut || marks.awaitingSecondTap
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.action_reset_marks), maxLines = 1)
                }

                OutlinedButton(onClick = onAddMore) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(addLabel, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun WaveformCanvas(
    bars: List<Float>,
    barColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (bars.isEmpty()) return@Canvas
        val barWidth = (size.width / (bars.size * 1.6f)).coerceAtLeast(2f)
        val gap = (size.width - barWidth * bars.size) / (bars.size - 1).coerceAtLeast(1)
        val centerY = size.height / 2f

        bars.forEachIndexed { i, amp ->
            val h = (size.height * amp).coerceAtLeast(4f)
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, centerY - h / 2f),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
