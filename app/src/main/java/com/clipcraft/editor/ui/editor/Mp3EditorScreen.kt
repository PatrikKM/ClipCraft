package com.clipcraft.editor.ui.editor

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.clipcraft.editor.R
import com.clipcraft.editor.domain.TimelineReducer
import com.clipcraft.editor.ui.common.formatDurationMs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Mp3EditorScreen(
    viewModel: EditorViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val timeline by viewModel.timeline.collectAsState()
    val playheadMs by viewModel.playheadMs.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val marks by viewModel.marks.collectAsState()
    val waveforms by viewModel.waveforms.collectAsState()
    val exportState by viewModel.exportState.collectAsState()

    var showExportSheet by remember { mutableStateOf(false) }
    var showLeaveDialog by remember { mutableStateOf(false) }

    val audioPlayer = remember { ExoPlayer.Builder(context).build() }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(Unit) {
        viewModel.errorEvent.collect { resId ->
            snackbarHostState.showSnackbar(context.getString(resId), duration = SnackbarDuration.Short)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                audioPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                viewModel.setPlaying(playing)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    viewModel.setPlayheadMs(viewModel.timeline.value.totalDurationMs)
                }
            }
        }
        audioPlayer.addListener(listener)
        onDispose {
            audioPlayer.removeListener(listener)
            audioPlayer.release()
        }
    }

    LaunchedEffect(timeline.segments) {
        val wasPlaying = audioPlayer.isPlaying
        audioPlayer.stop()
        audioPlayer.clearMediaItems()
        timeline.segments.forEach { seg ->
            val item = MediaItem.Builder()
                .setUri(seg.sourceUri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(seg.trimStartMs)
                        .setEndPositionMs(seg.trimEndMs)
                        .build()
                )
                .build()
            audioPlayer.addMediaItem(item)
        }
        if (timeline.segments.isNotEmpty()) {
            audioPlayer.prepare()
            val mapped = TimelineReducer.mapTimelinePosition(timeline.segments, playheadMs)
            if (mapped != null) {
                audioPlayer.seekTo(mapped.first, mapped.second)
            }
            if (wasPlaying) {
                audioPlayer.play()
            }
        }
    }

    LaunchedEffect(isPlaying, timeline.segments) {
        while (isPlaying && timeline.segments.isNotEmpty()) {
            val idx = audioPlayer.currentMediaItemIndex.coerceIn(0, timeline.segments.lastIndex)
            val prefixMs = timeline.segments.take(idx).sumOf { it.durationMs }
            viewModel.setPlayheadMs(prefixMs + audioPlayer.currentPosition.coerceAtLeast(0L))
            delay(50L)
        }
    }

    fun seekToTimelineMs(targetMs: Long) {
        val clamped = targetMs.coerceIn(0L, timeline.totalDurationMs.coerceAtLeast(0L))
        viewModel.setPlayheadMs(clamped)
        val mapped = TimelineReducer.mapTimelinePosition(timeline.segments, clamped)
        if (mapped != null) {
            audioPlayer.seekTo(mapped.first, mapped.second)
        }
    }

    val pickMp3Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        viewModel.addMediaUris(context, uris)
    }

    val handleBack = {
        if (timeline.segments.isNotEmpty()) {
            showLeaveDialog = true
        } else {
            onNavigateBack()
        }
    }

    BackHandler(onBack = handleBack)

    if (showLeaveDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveDialog = false },
            title = { Text(stringResource(R.string.unsaved_dialog_title)) },
            text = { Text(stringResource(R.string.unsaved_dialog_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showLeaveDialog = false
                    onNavigateBack()
                }) {
                    Text(stringResource(R.string.unsaved_dialog_leave))
                }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveDialog = false }) {
                    Text(stringResource(R.string.unsaved_dialog_stay))
                }
            }
        )
    }

    val exportDefaultName = remember(showExportSheet) {
        if (showExportSheet) viewModel.defaultExportFileName() else ""
    }

    if (showExportSheet) {
        ExportBottomSheet(
            mode = viewModel.mode,
            totalDurationMs = viewModel.effectiveExportDurationMs(),
            defaultFileName = exportDefaultName,
            exportState = exportState,
            onStartExport = { name ->
                audioPlayer.pause()
                viewModel.requestExport(context, name)
            },
            onCancelExport = { viewModel.cancelExport(context) },
            onDismiss = {
                showExportSheet = false
                viewModel.resetExportState()
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = handleBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                title = { Text(stringResource(R.string.mode_mp3_title)) },
                actions = {
                    IconButton(
                        onClick = { viewModel.undo() },
                        enabled = timeline.canUndo
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = stringResource(R.string.action_undo)
                        )
                    }
                    Button(
                        onClick = {
                            viewModel.resetExportState()
                            showExportSheet = true
                        },
                        enabled = timeline.segments.isNotEmpty(),
                        modifier = Modifier.padding(end = 10.dp)
                    ) {
                        Text(stringResource(R.string.action_export))
                    }
                }
            )
        }
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            val isCompactHeight = maxHeight < 640.dp
            val columnModifier = if (isCompactHeight) {
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxSize()
            }

            Column(
                modifier = columnModifier,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val previewModifier = if (isCompactHeight) {
                    Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .heightIn(min = 160.dp)
                }

                Box(
                    modifier = previewModifier
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                if (timeline.segments.isEmpty()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Audiotrack,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.editor_empty_mp3),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Button(onClick = { pickMp3Launcher.launch(arrayOf("audio/mpeg", "audio/*")) }) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_add_mp3))
                        }
                    }
                } else {
                    val activeSeg = timeline.selectedSegment ?: timeline.segments.first()
                    val fullBars = waveforms[activeSeg.sourceUri].orEmpty()
                    val bars = remember(fullBars, activeSeg.trimStartMs, activeSeg.trimEndMs, activeSeg.sourceDurationMs) {
                        if (fullBars.isEmpty() || activeSeg.sourceDurationMs <= 0L) {
                            fullBars
                        } else {
                            val startIdx = ((activeSeg.trimStartMs.toFloat() / activeSeg.sourceDurationMs) * fullBars.size)
                                .toInt().coerceIn(0, fullBars.lastIndex)
                            val endIdx = ((activeSeg.trimEndMs.toFloat() / activeSeg.sourceDurationMs) * fullBars.size)
                                .toInt().coerceIn(startIdx + 1, fullBars.size)
                            fullBars.subList(startIdx, endIdx)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(timeline.selectedSegmentId) {
                                detectTapGestures {
                                    viewModel.onPreviewSurfaceTapped()
                                }
                            }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = activeSeg.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            WaveformCanvas(
                                bars = bars,
                                barColor = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp)
                            )
                        }

                        val pillText = when {
                            marks.awaitingSecondTap -> stringResource(
                                R.string.tap_mp3_hint_waiting_end,
                                formatDurationMs(marks.firstTapMs)
                            )
                            marks.hasActiveCut(activeSeg.durationMs) -> stringResource(
                                R.string.tap_hint_ready,
                                formatDurationMs(marks.markStartMs),
                                formatDurationMs(marks.markEndMs)
                            )
                            else -> stringResource(R.string.tap_mp3_hint_idle)
                        }
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp, start = 12.dp, end = 12.dp)
                        ) {
                            Text(
                                text = pillText,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (marks.awaitingSecondTap) PlayheadYellow else Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            CompactTransportBar(
                isPlaying = isPlaying,
                playheadMs = playheadMs,
                totalDurationMs = timeline.totalDurationMs,
                onTogglePlay = {
                    if (audioPlayer.isPlaying) {
                        audioPlayer.pause()
                    } else {
                        if (audioPlayer.playbackState == Player.STATE_ENDED ||
                            (playheadMs >= timeline.totalDurationMs && timeline.totalDurationMs > 0L)
                        ) {
                            seekToTimelineMs(0L)
                        }
                        audioPlayer.play()
                    }
                },
                onSeekBy = { delta -> seekToTimelineMs(playheadMs + delta) }
            )

            val selectedSeg = timeline.selectedSegment
            if (selectedSeg != null) {
                ClipSelectorStrip(
                    segments = timeline.segments,
                    selectedSegmentId = timeline.selectedSegmentId,
                    totalDurationMs = timeline.totalDurationMs,
                    onSelect = { id ->
                        viewModel.selectSegment(id)?.let { seekToTimelineMs(it) }
                    },
                    onMoveLeft = { viewModel.moveSelectedSegment(-1) },
                    onMoveRight = { viewModel.moveSelectedSegment(1) },
                    onDelete = { viewModel.deleteSelectedSegment() }
                )

                val segStartTimelineMs = viewModel.segmentStartTimelineMs(selectedSeg.id)
                val localPlayhead = (playheadMs - segStartTimelineMs).coerceIn(0L, selectedSeg.durationMs)
                val cutAppliedTemplate = stringResource(R.string.cut_applied_feedback)

                RedGreenCuttingPanel(
                    segment = selectedSeg,
                    marks = marks,
                    visualRanges = viewModel.currentVisualRanges(),
                    localPlayheadMs = localPlayhead,
                    addLabel = stringResource(R.string.action_add_mp3),
                    onCutModeChange = { viewModel.setCutMode(it) },
                    onScrubLocalMs = { localMs ->
                        audioPlayer.pause()
                        seekToTimelineMs(segStartTimelineMs + localMs)
                    },
                    onStartSliderChanged = { viewModel.setStartMarkFromSlider(it) },
                    onEndSliderChanged = { viewModel.setEndMarkFromSlider(it) },
                    onApplyCut = {
                        audioPlayer.pause()
                        val newPos = viewModel.applyCurrentCut()
                        if (newPos != null) {
                            scope.launch {
                                val msg = String.format(
                                    cutAppliedTemplate,
                                    formatDurationMs(viewModel.timeline.value.totalDurationMs)
                                )
                                snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                            }
                        }
                    },
                    onResetMarks = { viewModel.resetMarks() },
                    onAddMore = { pickMp3Launcher.launch(arrayOf("audio/mpeg", "audio/*")) }
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}
