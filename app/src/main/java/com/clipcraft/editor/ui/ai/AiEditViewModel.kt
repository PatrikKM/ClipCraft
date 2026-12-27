package com.clipcraft.editor.ui.ai

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clipcraft.editor.R
import com.clipcraft.editor.data.RecentExportsRepository
import com.clipcraft.editor.domain.ai.AiEditPlan
import com.clipcraft.editor.domain.ai.AiEditPlanner
import com.clipcraft.editor.domain.ai.AiEditPreset
import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.engine.ai.AiAnalysisStage
import com.clipcraft.editor.engine.ai.AiVideoAnalyzer
import com.clipcraft.editor.engine.export.ExportRepository
import com.clipcraft.editor.engine.export.ExportRequest
import com.clipcraft.editor.engine.export.ExportState
import com.clipcraft.editor.engine.export.OutputFormat
import com.clipcraft.editor.engine.media.MediaMetadataHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface AiEditUiState {
    data object Idle : AiEditUiState
    data class Analyzing(val stage: AiAnalysisStage, val progress: Float) : AiEditUiState
    data class PlanReady(val plan: AiEditPlan) : AiEditUiState
    data class Error(val messageResId: Int) : AiEditUiState
}

class AiEditViewModel(
    @Suppress("UNUSED_PARAMETER") private val recentExportsRepository: RecentExportsRepository
) : ViewModel() {

    private val _selectedSegment = MutableStateFlow<MediaSegment?>(null)
    val selectedSegment: StateFlow<MediaSegment?> = _selectedSegment.asStateFlow()

    private val _preset = MutableStateFlow(AiEditPreset.BALANCED)
    val preset: StateFlow<AiEditPreset> = _preset.asStateFlow()

    private val _uiState = MutableStateFlow<AiEditUiState>(AiEditUiState.Idle)
    val uiState: StateFlow<AiEditUiState> = _uiState.asStateFlow()

    private val _playheadMs = MutableStateFlow(0L)
    val playheadMs: StateFlow<Long> = _playheadMs.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    val exportState: StateFlow<ExportState> = ExportRepository.state

    private var analysisJob: Job? = null

    fun selectVideo(context: Context, uri: Uri) {
        val appCtx = context.applicationContext
        cancelAnalysis()
        _uiState.value = AiEditUiState.Analyzing(AiAnalysisStage.LOADING_METADATA, 0.04f)
        analysisJob = viewModelScope.launch {
            val segment = MediaMetadataHelper.extractSegment(appCtx, uri, isVideo = true)
            if (segment == null) {
                _uiState.value = AiEditUiState.Error(R.string.error_load_media)
                return@launch
            }
            _selectedSegment.value = segment
            _playheadMs.value = 0L
            executeAnalysis(appCtx, segment, _preset.value)
        }
    }

    fun setPreset(context: Context, newPreset: AiEditPreset) {
        if (_preset.value == newPreset) return
        _preset.value = newPreset
        val seg = _selectedSegment.value ?: return
        runAnalysis(context, seg, newPreset)
    }

    fun reanalyze(context: Context) {
        val seg = _selectedSegment.value ?: return
        runAnalysis(context, seg, _preset.value)
    }

    private fun runAnalysis(context: Context, segment: MediaSegment, preset: AiEditPreset) {
        val appCtx = context.applicationContext
        cancelAnalysis()
        analysisJob = viewModelScope.launch {
            executeAnalysis(appCtx, segment, preset)
        }
    }

    private suspend fun executeAnalysis(appCtx: Context, segment: MediaSegment, preset: AiEditPreset) {
        _uiState.value = AiEditUiState.Analyzing(AiAnalysisStage.LOADING_METADATA, 0.08f)
        try {
            val plan = AiVideoAnalyzer.analyzeAndPlan(appCtx, segment, preset) { stage, progress ->
                _uiState.value = AiEditUiState.Analyzing(stage, progress)
            }
            _uiState.value = AiEditUiState.PlanReady(plan)
        } catch (_: CancellationException) {
            // Leave state reset by cancelAnalysis or replaced by new job
        } catch (_: Throwable) {
            _uiState.value = AiEditUiState.Error(R.string.ai_error_analysis)
        }
    }

    fun cancelAnalysis() {
        analysisJob?.cancel()
        analysisJob = null
        if (_uiState.value is AiEditUiState.Analyzing) {
            _uiState.value = AiEditUiState.Idle
        }
    }

    fun toggleStep(stepId: String) {
        val ready = _uiState.value as? AiEditUiState.PlanReady ?: return
        _uiState.value = AiEditUiState.PlanReady(AiEditPlanner.toggleStep(ready.plan, stepId))
    }

    fun setPlayheadMs(ms: Long) {
        val dur = _selectedSegment.value?.durationMs ?: 0L
        _playheadMs.value = ms.coerceIn(0L, dur)
    }

    fun setPlaying(playing: Boolean) {
        _isPlaying.value = playing
    }

    fun defaultExportFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "ClipCraft_AI_$stamp.mp4"
    }

    fun requestExport(context: Context, fileName: String): Boolean {
        val ready = _uiState.value as? AiEditUiState.PlanReady ?: return false
        val timeline = AiEditPlanner.materializeTimeline(ready.plan)
        if (timeline.segments.isEmpty()) return false
        val safeName = ensureMp4Extension(fileName)
        return ExportRepository.startExport(
            context.applicationContext,
            ExportRequest(timeline, safeName, OutputFormat.MP4)
        )
    }

    fun cancelExport(context: Context) {
        ExportRepository.cancelExport(context)
    }

    fun resetExportState() {
        ExportRepository.reset()
    }

    private fun ensureMp4Extension(name: String): String {
        val cleaned = name.replace('/', '_').replace('\\', '_').trim().ifEmpty { defaultExportFileName() }
        val base = cleaned.substringBeforeLast('.', cleaned)
        return "$base.mp4"
    }

    override fun onCleared() {
        analysisJob?.cancel()
        super.onCleared()
    }
}
