package com.clipcraft.editor.ui.ai

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn as Media3OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Gradient
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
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
import com.clipcraft.editor.domain.ai.AiEditPlan
import com.clipcraft.editor.domain.ai.AiEditPlanner
import com.clipcraft.editor.domain.ai.AiEditPreset
import com.clipcraft.editor.domain.ai.AiPlanStep
import com.clipcraft.editor.domain.ai.AiStepKind
import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.domain.model.RangeColor
import com.clipcraft.editor.domain.model.VisualRange
import com.clipcraft.editor.engine.ai.AiAnalysisStage
import com.clipcraft.editor.ui.common.formatDurationMs
import com.clipcraft.editor.ui.editor.CompactTransportBar
import com.clipcraft.editor.ui.editor.CutRed
import com.clipcraft.editor.ui.editor.ExportBottomSheet
import com.clipcraft.editor.ui.editor.KeepGreen
import kotlinx.coroutines.delay

private val ExperimentalAmberBg = Color(0xFFFEF3C7)
private val ExperimentalAmberFg = Color(0xFF92400E)

@OptIn(ExperimentalMaterial3Api::class)
@Media3OptIn(UnstableApi::class)
@Composable
fun AiEditScreen(
    viewModel: AiEditViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val selectedSegment by viewModel.selectedSegment.collectAsState()
    val preset by viewModel.preset.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val playheadMs by viewModel.playheadMs.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val exportState by viewModel.exportState.collectAsState()

    var showExportSheet by remember { mutableStateOf(false) }
    var showLeaveDialog by remember { mutableStateOf(false) }

    val videoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            setSeekParameters(SeekParameters.EXACT)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                videoPlayer.pause()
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
                    val dur = viewModel.selectedSegment.value?.durationMs ?: 0L
                    viewModel.setPlayheadMs(dur)
                }
            }
        }
        videoPlayer.addListener(listener)
        onDispose {
            videoPlayer.removeListener(listener)
            videoPlayer.release()
        }
    }

    LaunchedEffect(selectedSegment?.sourceUri) {
        val seg = selectedSegment
        videoPlayer.stop()
        videoPlayer.clearMediaItems()
        if (seg != null) {
            videoPlayer.setMediaItem(MediaItem.fromUri(seg.sourceUri))
            videoPlayer.prepare()
            videoPlayer.seekTo(0L)
        }
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            viewModel.setPlayheadMs(videoPlayer.currentPosition.coerceAtLeast(0L))
            delay(50L)
        }
    }

    val pickVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            videoPlayer.pause()
            viewModel.selectVideo(context, uri)
        }
    }

    val handleBack = {
        if (uiState is AiEditUiState.Analyzing || uiState is AiEditUiState.PlanReady) {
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
            text = { Text(stringResource(R.string.ai_unsaved_leave_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showLeaveDialog = false
                    viewModel.cancelAnalysis()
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

    val readyPlan = (uiState as? AiEditUiState.PlanReady)?.plan
    if (showExportSheet && readyPlan != null) {
        ExportBottomSheet(
            mode = EditorMode.AI_EDIT,
            totalDurationMs = readyPlan.estimatedOutputDurationMs,
            defaultFileName = exportDefaultName,
            exportState = exportState,
            onStartExport = { name ->
                videoPlayer.pause()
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.mode_ai_edit_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        ExperimentalBadge()
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "offline_notice") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.ai_offline_notice),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            item(key = "preview_card") {
                val seg = selectedSegment
                val boxModifier = if (seg == null) {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 210.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black)
                        .clickable { pickVideoLauncher.launch(arrayOf("video/*")) }
                } else {
                    Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black)
                }
                Box(
                    modifier = boxModifier,
                    contentAlignment = Alignment.Center
                ) {
                    if (seg == null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = Color(0xFFFBBF24),
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = stringResource(R.string.ai_pick_video_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.88f),
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Button(onClick = { pickVideoLauncher.launch(arrayOf("video/*")) }) {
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
                    }
                }
            }

            selectedSegment?.let { seg ->
                item(key = "transport") {
                    CompactTransportBar(
                        isPlaying = isPlaying,
                        playheadMs = playheadMs,
                        totalDurationMs = seg.durationMs,
                        onTogglePlay = {
                            if (videoPlayer.isPlaying) {
                                videoPlayer.pause()
                            } else {
                                if (videoPlayer.playbackState == Player.STATE_ENDED ||
                                    (playheadMs >= seg.durationMs && seg.durationMs > 0L)
                                ) {
                                    videoPlayer.seekTo(0L)
                                    viewModel.setPlayheadMs(0L)
                                }
                                videoPlayer.play()
                            }
                        },
                        onSeekBy = { delta ->
                            val target = (playheadMs + delta).coerceIn(0L, seg.durationMs)
                            videoPlayer.seekTo(target)
                            viewModel.setPlayheadMs(target)
                        }
                    )
                }
            }

            item(key = "preset_selector") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.ai_preset_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val presets = listOf(
                        AiEditPreset.BALANCED to R.string.ai_preset_balanced,
                        AiEditPreset.DYNAMIC to R.string.ai_preset_dynamic,
                        AiEditPreset.CLEANUP to R.string.ai_preset_cleanup
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        presets.forEachIndexed { idx, (itemPreset, labelRes) ->
                            SegmentedButton(
                                selected = preset == itemPreset,
                                onClick = { viewModel.setPreset(context, itemPreset) },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = presets.size),
                                enabled = uiState !is AiEditUiState.Analyzing
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            when (val state = uiState) {
                is AiEditUiState.Idle -> {
                    if (selectedSegment == null) {
                        item(key = "add_video_idle") {
                            Button(
                                onClick = { pickVideoLauncher.launch(arrayOf("video/*")) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_add_video))
                            }
                        }
                    } else {
                        item(key = "reanalyze_idle") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { viewModel.reanalyze(context) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.ai_reanalyze))
                                }
                                OutlinedButton(onClick = { pickVideoLauncher.launch(arrayOf("video/*")) }) {
                                    Text(stringResource(R.string.ai_change_video))
                                }
                            }
                        }
                    }
                }

                is AiEditUiState.Analyzing -> {
                    item(key = "analyzing_card") {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = stringResource(R.string.ai_analyzing_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    text = stageLabel(state.stage),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                LinearProgressIndicator(
                                    progress = { state.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedButton(
                                    onClick = { viewModel.cancelAnalysis() },
                                    modifier = Modifier.align(Alignment.End)
                                ) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                            }
                        }
                    }
                }

                is AiEditUiState.Error -> {
                    item(key = "error_card") {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = stringResource(state.messageResId),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                                OutlinedButton(onClick = { pickVideoLauncher.launch(arrayOf("video/*")) }) {
                                    Text(stringResource(R.string.ai_change_video))
                                }
                            }
                        }
                    }
                }

                is AiEditUiState.PlanReady -> {
                    val plan = state.plan

                    item(key = "summary_card") {
                        val visualRanges = remember(plan) { AiEditPlanner.computeVisualRanges(plan) }
                        AiSummaryCard(
                            plan = plan,
                            visualRanges = visualRanges,
                            playheadMs = playheadMs,
                            onScrubMs = { targetMs ->
                                videoPlayer.pause()
                                videoPlayer.seekTo(targetMs)
                                viewModel.setPlayheadMs(targetMs)
                            }
                        )
                    }

                    if (plan.guardrailApplied) {
                        item(key = "guardrail_card") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ExperimentalAmberBg,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Info,
                                        contentDescription = null,
                                        tint = ExperimentalAmberFg,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.ai_guardrail_notice),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ExperimentalAmberFg
                                    )
                                }
                            }
                        }
                    }

                    item(key = "plan_header") {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.ai_plan_header),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.ai_plan_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    itemsIndexed(plan.steps, key = { _, step -> step.id }) { idx, step ->
                        AiPlanStepCard(
                            index = idx + 1,
                            step = step,
                            onToggle = { viewModel.toggleStep(step.id) }
                        )
                    }

                    item(key = "plan_actions") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    videoPlayer.pause()
                                    viewModel.resetExportState()
                                    showExportSheet = true
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.ai_apply_and_save))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { viewModel.reanalyze(context) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.ai_reanalyze), maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { pickVideoLauncher.launch(arrayOf("video/*")) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.ai_change_video), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ExperimentalBadge() {
    Surface(
        color = ExperimentalAmberBg,
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = stringResource(R.string.badge_experimental),
            style = MaterialTheme.typography.labelSmall,
            color = ExperimentalAmberFg,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun AiSummaryCard(
    plan: AiEditPlan,
    visualRanges: List<VisualRange>,
    playheadMs: Long,
    onScrubMs: (Long) -> Unit
) {
    val origMs = plan.originalDurationMs.coerceAtLeast(1L)
    val outMs = plan.estimatedOutputDurationMs.coerceIn(0L, origMs)
    val savedPct = (((origMs - outMs).toDouble() / origMs.toDouble()) * 100.0).toInt().coerceIn(0, 100)

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.ai_summary_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(
                        R.string.ai_summary_stats,
                        formatDurationMs(origMs),
                        formatDurationMs(outMs),
                        savedPct
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }

            // Red/Green AI cut bar with scrub support
            var barWidthPx by remember { mutableFloatStateOf(1f) }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .onSizeChanged { barWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                    .pointerInput(origMs) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                            onScrubMs((frac * origMs).toLong())
                        }
                    }
                    .pointerInput(origMs) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val frac = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                            onScrubMs((frac * origMs).toLong())
                        }
                    }
            ) {
                visualRanges.forEach { range ->
                    val startX = (range.startMs.toFloat() / origMs.toFloat()) * size.width
                    val endX = (range.endMs.toFloat() / origMs.toFloat()) * size.width
                    drawRect(
                        color = if (range.color == RangeColor.GREEN_KEEP) KeepGreen else CutRed,
                        topLeft = Offset(startX, 0f),
                        size = Size((endX - startX).coerceAtLeast(1f), size.height)
                    )
                }
                val playX = ((playheadMs.toFloat() / origMs.toFloat()) * size.width).coerceIn(2f, size.width - 2f)
                drawLine(
                    color = Color.White,
                    start = Offset(playX, 0f),
                    end = Offset(playX, size.height),
                    strokeWidth = 3.dp.toPx()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.ai_summary_clips, plan.keptSegments.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (plan.report.sceneChangeTimestampsMs.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.ai_scenes_detected, plan.report.sceneChangeTimestampsMs.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AiLegendDot(color = KeepGreen, label = stringResource(R.string.legend_stays))
                AiLegendDot(color = CutRed, label = stringResource(R.string.legend_cuts))
            }
        }
    }
}

@Composable
private fun AiLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(text = label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun AiPlanStepCard(
    index: Int,
    step: AiPlanStep,
    onToggle: () -> Unit
) {
    val isInformational = step.kind == AiStepKind.KEEP_CLEAN_VIDEO
    val icon: ImageVector = when (step.kind) {
        AiStepKind.REMOVE_BLACK_FRAMES -> Icons.Rounded.DarkMode
        AiStepKind.TRIM_SILENCE -> Icons.Rounded.ContentCut
        AiStepKind.REMOVE_STATIC_FREEZES -> Icons.Rounded.PauseCircle
        AiStepKind.ENHANCE_EXPOSURE_COLOR -> Icons.Rounded.Brightness6
        AiStepKind.SHARPEN_DETAIL -> Icons.Rounded.AutoFixHigh
        AiStepKind.NORMALIZE_AUDIO -> Icons.AutoMirrored.Rounded.VolumeUp
        AiStepKind.ADD_SMOOTH_FADES -> Icons.Rounded.Gradient
        AiStepKind.KEEP_CLEAN_VIDEO -> Icons.Rounded.CheckCircle
    }

    val titleRes = when (step.kind) {
        AiStepKind.REMOVE_BLACK_FRAMES -> R.string.ai_step_black_title
        AiStepKind.TRIM_SILENCE -> R.string.ai_step_silence_title
        AiStepKind.REMOVE_STATIC_FREEZES -> R.string.ai_step_freeze_title
        AiStepKind.ENHANCE_EXPOSURE_COLOR -> R.string.ai_step_color_title
        AiStepKind.SHARPEN_DETAIL -> R.string.ai_step_sharpen_title
        AiStepKind.NORMALIZE_AUDIO -> R.string.ai_step_loudnorm_title
        AiStepKind.ADD_SMOOTH_FADES -> R.string.ai_step_fades_title
        AiStepKind.KEEP_CLEAN_VIDEO -> R.string.ai_step_clean_title
    }

    val descText = when (step.kind) {
        AiStepKind.REMOVE_BLACK_FRAMES -> stringResource(
            R.string.ai_step_black_desc,
            step.metricPrimary.toInt(),
            formatDurationMs(step.totalCutMs)
        )
        AiStepKind.TRIM_SILENCE -> stringResource(
            R.string.ai_step_silence_desc,
            step.metricPrimary.toInt(),
            formatDurationMs(step.totalCutMs)
        )
        AiStepKind.REMOVE_STATIC_FREEZES -> stringResource(
            R.string.ai_step_freeze_desc,
            step.metricPrimary.toInt(),
            formatDurationMs(step.totalCutMs)
        )
        AiStepKind.ENHANCE_EXPOSURE_COLOR -> stringResource(
            R.string.ai_step_color_desc,
            step.brightnessDelta * 100f,
            step.contrastVal,
            step.saturationVal
        )
        AiStepKind.SHARPEN_DETAIL -> stringResource(R.string.ai_step_sharpen_desc)
        AiStepKind.NORMALIZE_AUDIO -> stringResource(
            R.string.ai_step_loudnorm_desc,
            step.metricPrimary,
            step.metricSecondary
        )
        AiStepKind.ADD_SMOOTH_FADES -> stringResource(
            R.string.ai_step_fades_desc,
            step.metricPrimary.toInt()
        )
        AiStepKind.KEEP_CLEAN_VIDEO -> stringResource(R.string.ai_step_clean_desc)
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (step.enabled || isInformational) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(
                        if (step.enabled || isInformational) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (step.enabled || isInformational) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$index. ${stringResource(titleRes)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (step.enabled || isInformational) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = descText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (step.cutRanges.isNotEmpty()) {
                    val preview = step.cutRanges.take(4).joinToString(", ") {
                        "${formatDurationMs(it.startMs)}–${formatDurationMs(it.endMs)}"
                    } + if (step.cutRanges.size > 4) " …" else ""
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.ai_ranges_preview, preview),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (step.enabled) CutRed else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (!isInformational) {
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = step.enabled,
                    onCheckedChange = { onToggle() }
                )
            }
        }
    }
}

@Composable
private fun stageLabel(stage: AiAnalysisStage): String = stringResource(
    when (stage) {
        AiAnalysisStage.LOADING_METADATA -> R.string.ai_stage_loading
        AiAnalysisStage.ANALYZING_AUDIO -> R.string.ai_stage_audio
        AiAnalysisStage.ANALYZING_VISUALS -> R.string.ai_stage_visual
        AiAnalysisStage.ANALYZING_COLOR -> R.string.ai_stage_color
        AiAnalysisStage.BUILDING_PLAN -> R.string.ai_stage_plan
    }
)
