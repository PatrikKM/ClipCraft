package com.clipcraft.editor.ui.editor

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn as Media3OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.clipcraft.editor.R
import com.clipcraft.editor.domain.TimelineReducer
import com.clipcraft.editor.domain.model.AudioOverlayState
import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.ui.common.formatDurationMs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Media3OptIn(UnstableApi::class)
@Composable
fun VideoEditorScreen(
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
    val exportState by viewModel.exportState.collectAsState()

    var showExportSheet by remember { mutableStateOf(false) }
    var showLeaveDialog by remember { mutableStateOf(false) }
    var activeTab by remember { mutableIntStateOf(0) }

    val videoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            setSeekParameters(SeekParameters.EXACT)
        }
    }
    val overlayPlayer = remember { ExoPlayer.Builder(context).build() }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(Unit) {
        viewModel.errorEvent.collect { resId ->
            snackbarHostState.showSnackbar(context.getString(resId), duration = SnackbarDuration.Short)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                videoPlayer.pause()
                overlayPlayer.pause()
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
        videoPlayer.addListener(listener)
        onDispose {
            videoPlayer.removeListener(listener)
            videoPlayer.release()
            overlayPlayer.release()
        }
    }

    LaunchedEffect(timeline.segments) {
        val wasPlaying = videoPlayer.isPlaying
        videoPlayer.stop()
        videoPlayer.clearMediaItems()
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
            videoPlayer.addMediaItem(item)
        }
        if (timeline.segments.isNotEmpty()) {
            videoPlayer.prepare()
            val mapped = TimelineReducer.mapTimelinePosition(timeline.segments, playheadMs)
            if (mapped != null) {
                videoPlayer.seekTo(mapped.first, mapped.second)
            }
            if (wasPlaying) {
                videoPlayer.play()
            }
        }
    }

    val overlay = timeline.audioOverlay
    LaunchedEffect(overlay?.sourceUri, overlay?.trimStartMs, overlay?.trimEndMs) {
        if (overlay == null) {
            overlayPlayer.stop()
            overlayPlayer.clearMediaItems()
        } else {
            val item = MediaItem.Builder()
                .setUri(overlay.sourceUri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(overlay.trimStartMs)
                        .setEndPositionMs(overlay.trimEndMs)
                        .build()
                )
                .build()
            overlayPlayer.setMediaItem(item)
            overlayPlayer.prepare()
        }
    }

    LaunchedEffect(overlay?.originalVideoVolume, overlay?.overlayVolume, overlay?.isOriginalMuted) {
        if (overlay == null) {
            videoPlayer.volume = 1f
        } else {
            videoPlayer.volume = if (overlay.isOriginalMuted) 0f else overlay.originalVideoVolume
            overlayPlayer.volume = overlay.overlayVolume
        }
    }

    LaunchedEffect(overlay?.offsetInVideoMs, overlay?.trimStartMs, overlay?.trimEndMs) {
        if (overlay != null && !videoPlayer.isPlaying) {
            val relAudio = viewModel.playheadMs.value - overlay.offsetInVideoMs
            if (relAudio in 0L until overlay.durationMs) {
                overlayPlayer.seekTo(relAudio)
            } else {
                overlayPlayer.pause()
            }
        }
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            val currentTimeline = viewModel.timeline.value
            if (currentTimeline.segments.isNotEmpty()) {
                val idx = videoPlayer.currentMediaItemIndex.coerceIn(0, currentTimeline.segments.lastIndex)
                val prefixMs = currentTimeline.segments.take(idx).sumOf { it.durationMs }
                val currentPos = prefixMs + videoPlayer.currentPosition.coerceAtLeast(0L)
                viewModel.setPlayheadMs(currentPos)

                val ov = currentTimeline.audioOverlay
                if (ov != null) {
                    val relAudioMs = currentPos - ov.offsetInVideoMs
                    if (relAudioMs in 0L until ov.durationMs) {
                        if (!overlayPlayer.isPlaying || abs(overlayPlayer.currentPosition - relAudioMs) > 250L) {
                            overlayPlayer.seekTo(relAudioMs)
                        }
                        if (!overlayPlayer.isPlaying) {
                            overlayPlayer.play()
                        }
                    } else if (overlayPlayer.isPlaying) {
                        overlayPlayer.pause()
                    }
                }
            }
            delay(50L)
        }
        if (overlayPlayer.isPlaying) {
            overlayPlayer.pause()
        }
    }

    fun seekToTimelineMs(targetMs: Long) {
        val clamped = targetMs.coerceIn(0L, timeline.totalDurationMs.coerceAtLeast(0L))
        viewModel.setPlayheadMs(clamped)
        val mapped = TimelineReducer.mapTimelinePosition(timeline.segments, clamped)
        if (mapped != null) {
            videoPlayer.seekTo(mapped.first, mapped.second)
        }
        val ov = timeline.audioOverlay
        if (ov != null) {
            val relAudio = clamped - ov.offsetInVideoMs
            if (relAudio in 0L until ov.durationMs) {
                overlayPlayer.seekTo(relAudio)
            } else {
                overlayPlayer.pause()
            }
        }
    }

    val pickVideosLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        viewModel.addMediaUris(context, uris)
    }

    val pickMp3Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            viewModel.setAudioOverlayUri(context, uri)
        }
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
                videoPlayer.pause()
                overlayPlayer.pause()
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
                title = {
                    Text(
                        text = stringResource(
                            when (viewModel.mode) {
                                EditorMode.VIDEO_AUDIO -> R.string.mode_video_audio_title
                                EditorMode.EXTRACT_MP3 -> R.string.mode_extract_mp3_title
                                else -> R.string.mode_video_title
                            }
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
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
                        .height(220.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .heightIn(min = 160.dp)
                }

                // Video Preview Surface — tapping DIRECTLY ON THE VIDEO marks "Odsud" (1st tap) and "Podsud" (2nd tap)!
                Box(
                    modifier = previewModifier
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                if (timeline.segments.isEmpty()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.editor_empty_video),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Button(onClick = { pickVideosLauncher.launch(arrayOf("video/*")) }) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_add_video))
                        }
                    }
                } else {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                player = videoPlayer
                            }
                        },
                        update = { it.player = videoPlayer },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Transparent touch overlay directly over the video frame (NOT on timeline!)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(timeline.selectedSegmentId) {
                                detectTapGestures {
                                    viewModel.onPreviewSurfaceTapped()
                                }
                            }
                    )

                    // Status pill showing 1st/2nd tap-in-video state
                    val seg = timeline.selectedSegment
                    val pillText = when {
                        marks.awaitingSecondTap -> stringResource(
                            R.string.tap_hint_waiting_end,
                            formatDurationMs(marks.firstTapMs)
                        )
                        seg != null && marks.hasActiveCut(seg.durationMs) -> stringResource(
                            R.string.tap_hint_ready,
                            formatDurationMs(marks.markStartMs),
                            formatDurationMs(marks.markEndMs)
                        )
                        else -> stringResource(R.string.tap_hint_idle)
                    }
                    Surface(
                        color = Color.Black.copy(alpha = 0.68f),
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

                    if (viewModel.mode == EditorMode.EXTRACT_MP3) {
                        val badgeText = if (seg != null && !seg.hasAudio) {
                            stringResource(R.string.error_no_audio_track)
                        } else {
                            stringResource(R.string.extract_mp3_badge)
                        }
                        val badgeBg = if (seg != null && !seg.hasAudio) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        }
                        val badgeFg = if (seg != null && !seg.hasAudio) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        }
                        Surface(
                            color = badgeBg.copy(alpha = 0.92f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 10.dp, start = 12.dp, end = 12.dp)
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelMedium,
                                color = badgeFg,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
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
                    if (videoPlayer.isPlaying) {
                        videoPlayer.pause()
                    } else {
                        if (videoPlayer.playbackState == Player.STATE_ENDED ||
                            (playheadMs >= timeline.totalDurationMs && timeline.totalDurationMs > 0L)
                        ) {
                            seekToTimelineMs(0L)
                        }
                        videoPlayer.play()
                    }
                },
                onSeekBy = { delta -> seekToTimelineMs(playheadMs + delta) }
            )

            if (viewModel.mode == EditorMode.VIDEO_AUDIO) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                ) {
                    SegmentedButton(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                    ) {
                        Text(stringResource(R.string.tab_video_track))
                    }
                    SegmentedButton(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                    ) {
                        Text(stringResource(R.string.tab_audio_track))
                    }
                }
            }

            if (activeTab == 1 && viewModel.mode == EditorMode.VIDEO_AUDIO) {
                val overlayCardContent: @Composable () -> Unit = {
                    AudioOverlayStudioCard(
                        overlay = timeline.audioOverlay,
                        totalVideoDurationMs = timeline.totalDurationMs,
                        onPickMp3 = { pickMp3Launcher.launch(arrayOf("audio/mpeg", "audio/*")) },
                        onRemoveMp3 = { viewModel.removeAudioOverlay() },
                        onUpdateOverlay = { offset, start, end, origVol, mp3Vol, muted ->
                            viewModel.updateAudioOverlay(
                                offsetInVideoMs = offset,
                                trimStartMs = start,
                                trimEndMs = end,
                                originalVolume = origVol,
                                overlayVolume = mp3Vol,
                                isOriginalMuted = muted
                            )
                        }
                    )
                }
                if (isCompactHeight) {
                    overlayCardContent()
                } else {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        overlayCardContent()
                    }
                }
            } else {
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
                        addLabel = stringResource(R.string.action_add_video),
                        onCutModeChange = { viewModel.setCutMode(it) },
                        onScrubLocalMs = { localMs ->
                            videoPlayer.pause()
                            seekToTimelineMs(segStartTimelineMs + localMs)
                        },
                        onStartSliderChanged = { viewModel.setStartMarkFromSlider(it) },
                        onEndSliderChanged = { viewModel.setEndMarkFromSlider(it) },
                        onApplyCut = {
                            videoPlayer.pause()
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
                        onAddMore = { pickVideosLauncher.launch(arrayOf("video/*")) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioOverlayStudioCard(
    overlay: AudioOverlayState?,
    totalVideoDurationMs: Long,
    onPickMp3: () -> Unit,
    onRemoveMp3: () -> Unit,
    onUpdateOverlay: (
        offset: Long?,
        trimStart: Long?,
        trimEnd: Long?,
        origVol: Float?,
        mp3Vol: Float?,
        muted: Boolean?
    ) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Audiotrack,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = overlay?.displayName ?: stringResource(R.string.audio_track_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (overlay != null) {
                    Row {
                        TextButton(onClick = onPickMp3) {
                            Text(stringResource(R.string.audio_track_replace))
                        }
                        IconButton(onClick = onRemoveMp3) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.audio_track_remove))
                        }
                    }
                }
            }

            if (overlay == null) {
                Button(
                    onClick = onPickMp3,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.audio_track_pick))
                }
            } else {
                if (totalVideoDurationMs > 0L) {
                    Text(
                        text = "${stringResource(R.string.audio_offset_label)}: ${formatDurationMs(overlay.offsetInVideoMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = overlay.offsetInVideoMs.coerceAtMost(totalVideoDurationMs).toFloat(),
                        onValueChange = { onUpdateOverlay(it.toLong(), null, null, null, null, null) },
                        valueRange = 0f..totalVideoDurationMs.toFloat()
                    )
                }

                Text(
                    text = "${stringResource(R.string.trim_start_label)}: ${formatDurationMs(overlay.trimStartMs)}  –  ${stringResource(R.string.trim_end_label)}: ${formatDurationMs(overlay.trimEndMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                RangeSlider(
                    value = overlay.trimStartMs.toFloat()..overlay.trimEndMs.toFloat(),
                    onValueChange = { r ->
                        onUpdateOverlay(null, r.start.toLong(), r.endInclusive.toLong(), null, null, null)
                    },
                    valueRange = 0f..overlay.sourceDurationMs.coerceAtLeast(100L).toFloat()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${stringResource(R.string.audio_original_volume)}: ${if (overlay.isOriginalMuted) 0 else (overlay.originalVideoVolume * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium
                    )
                    FilterChip(
                        selected = overlay.isOriginalMuted,
                        onClick = { onUpdateOverlay(null, null, null, null, null, !overlay.isOriginalMuted) },
                        label = { Text(stringResource(R.string.audio_mute_original)) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (overlay.isOriginalMuted) {
                                    Icons.AutoMirrored.Rounded.VolumeOff
                                } else {
                                    Icons.AutoMirrored.Rounded.VolumeUp
                                },
                                contentDescription = null
                            )
                        }
                    )
                }
                Slider(
                    value = if (overlay.isOriginalMuted) 0f else overlay.originalVideoVolume,
                    onValueChange = { onUpdateOverlay(null, null, null, it, null, false) },
                    valueRange = 0f..1f
                )

                Text(
                    text = "${stringResource(R.string.audio_mp3_volume)}: ${(overlay.overlayVolume * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = overlay.overlayVolume,
                    onValueChange = { onUpdateOverlay(null, null, null, null, it, null) },
                    valueRange = 0f..1f
                )
            }
        }
    }
}
