package com.clipcraft.editor.engine.export

import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.domain.model.TimelineState

enum class OutputFormat(val extension: String, val mimeType: String, val isVideo: Boolean) {
    MP4("mp4", "video/mp4", true),
    MP3("mp3", "audio/mpeg", false)
}

data class ExportRequest(
    val timelineState: TimelineState,
    val outputFileName: String,
    val format: OutputFormat
)

sealed class ExportState {
    data object Idle : ExportState()
    data class Running(val fileName: String, val progress: Float) : ExportState()
    data class Success(
        val uri: String,
        val fileName: String,
        val mimeType: String,
        val durationMs: Long,
        val sizeBytes: Long,
        val mode: EditorMode
    ) : ExportState()
    data class Error(val message: String) : ExportState()
    data object Cancelled : ExportState()
}
