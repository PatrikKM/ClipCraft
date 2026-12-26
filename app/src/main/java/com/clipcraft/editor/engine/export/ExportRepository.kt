package com.clipcraft.editor.engine.export

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicReference

object ExportRepository {

    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = _state.asStateFlow()

    private val pendingRequest = AtomicReference<ExportRequest?>(null)

    internal fun consumePendingRequest(): ExportRequest? = pendingRequest.getAndSet(null)

    internal fun updateState(newState: ExportState) {
        _state.value = newState
    }

    @Synchronized
    fun startExport(context: Context, request: ExportRequest): Boolean {
        if (_state.value is ExportState.Running) return false
        pendingRequest.set(request)
        _state.value = ExportState.Running(request.outputFileName, 0f)
        val intent = Intent(context, ExportForegroundService::class.java).apply {
            action = ExportForegroundService.ACTION_START
        }
        return try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (t: Throwable) {
            pendingRequest.set(null)
            _state.value = ExportState.Error(t.localizedMessage ?: "Unable to start export service")
            false
        }
    }

    fun cancelExport(context: Context) {
        if (_state.value !is ExportState.Running) return
        val intent = Intent(context, ExportForegroundService::class.java).apply {
            action = ExportForegroundService.ACTION_CANCEL
        }
        runCatching { context.startService(intent) }
    }

    fun reset() {
        if (_state.value !is ExportState.Running) {
            _state.value = ExportState.Idle
        }
    }
}
