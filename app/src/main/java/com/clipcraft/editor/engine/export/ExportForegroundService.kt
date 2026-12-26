package com.clipcraft.editor.engine.export

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import com.clipcraft.editor.ClipCraftApp
import com.clipcraft.editor.MainActivity
import com.clipcraft.editor.R
import com.clipcraft.editor.data.RecentExport
import com.clipcraft.editor.engine.ffmpeg.FfmpegCommandBuilder
import com.clipcraft.editor.engine.storage.MediaStorePublisher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class ExportForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelled = AtomicBoolean(false)
    private val isExportRunning = AtomicBoolean(false)
    private val isPublishing = AtomicBoolean(false)

    @Volatile
    private var activeSession: FFmpegSession? = null
    @Volatile
    private var activeTempFile: File? = null
    @Volatile
    private var lastNotifTimeMs: Long = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                handleCancel()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val request = ExportRepository.consumePendingRequest()
                if (request == null) {
                    if (isExportRunning.get()) {
                        return START_NOT_STICKY
                    }
                    startForegroundWithNotification("", 0)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundWithNotification(request.outputFileName, 0)
                runFfmpegExport(request)
            }
            else -> {
                if (isExportRunning.get()) {
                    return START_NOT_STICKY
                }
                startForegroundWithNotification("", 0)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleCancel()
    }

    private fun runFfmpegExport(request: ExportRequest) {
        cancelled.set(false)
        isExportRunning.set(true)
        lastNotifTimeMs = 0L
        acquireWakeLock()

        val tempFile = MediaStorePublisher.createTempExportFile(this, request.format.extension)
        activeTempFile = tempFile

        serviceScope.launch {
            try {
                val uniqueUris = LinkedHashSet<String>().apply {
                    request.timelineState.segments.forEach { add(it.sourceUri) }
                    request.timelineState.audioOverlay?.let { add(it.sourceUri) }
                }

                val resolvedInputs = mutableMapOf<String, String>()
                for (uriStr in uniqueUris) {
                    val uri = Uri.parse(uriStr)
                    val path = if (uri.scheme == "file") {
                        uri.path ?: error("Invalid file URI: $uriStr")
                    } else {
                        FFmpegKitConfig.getSafParameterForRead(this@ExportForegroundService, uri)
                    }
                    resolvedInputs[uriStr] = path
                }

                if (cancelled.get()) {
                    tempFile.delete()
                    finishCancelled()
                    return@launch
                }

                val args = if (request.format == OutputFormat.MP3) {
                    FfmpegCommandBuilder.buildMp3Args(
                        state = request.timelineState,
                        resolvedInputs = resolvedInputs,
                        outputPath = tempFile.absolutePath
                    )
                } else {
                    FfmpegCommandBuilder.buildVideoArgs(
                        state = request.timelineState,
                        resolvedInputs = resolvedInputs,
                        outputPath = tempFile.absolutePath
                    )
                }

                val totalMs = request.timelineState.totalDurationMs.coerceAtLeast(1L)

                activeSession = FFmpegKit.executeWithArgumentsAsync(
                    args,
                    { session ->
                        val returnCode = session.returnCode
                        if (cancelled.get() || ReturnCode.isCancel(returnCode)) {
                            tempFile.delete()
                            finishCancelled()
                        } else if (ReturnCode.isSuccess(returnCode)) {
                            serviceScope.launch {
                                isPublishing.set(true)
                                try {
                                    val sizeBytes = tempFile.length()
                                    val publishedUri = MediaStorePublisher.publishToMediaStore(
                                        context = this@ExportForegroundService,
                                        tempFile = tempFile,
                                        displayName = request.outputFileName,
                                        mimeType = request.format.mimeType,
                                        isVideo = request.format.isVideo
                                    )
                                    val finalName = queryPublishedName(publishedUri) ?: request.outputFileName
                                    finishSuccess(publishedUri, finalName, request, sizeBytes)
                                } catch (t: Throwable) {
                                    tempFile.delete()
                                    finishError(t.localizedMessage ?: "Failed to save to Download")
                                } finally {
                                    isPublishing.set(false)
                                }
                            }
                        } else {
                            tempFile.delete()
                            val logs = session.allLogsAsString?.takeLast(350) ?: "FFmpeg failed (${returnCode?.value})"
                            finishError(logs)
                        }
                    },
                    { /* FFmpeg log callback */ },
                    { stats ->
                        if (!cancelled.get()) {
                            val timeMs = stats.time
                            if (timeMs.isFinite() && timeMs >= 0.0) {
                                val progress = (timeMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 0.99f)
                                updateProgress(request.outputFileName, progress)
                            }
                        }
                    }
                )
            } catch (t: Throwable) {
                tempFile.delete()
                finishError(t.localizedMessage ?: "FFmpeg export failed to start")
            }
        }
    }

    private fun handleCancel() {
        cancelled.set(true)
        activeSession?.let { FFmpegKit.cancel(it.sessionId) }
        activeSession = null
        if (!isPublishing.get()) {
            activeTempFile?.delete()
            finishCancelled()
        }
    }

    private fun updateProgress(fileName: String, progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        ExportRepository.updateState(ExportState.Running(fileName, clamped))
        val now = System.currentTimeMillis()
        if (now - lastNotifTimeMs >= PROGRESS_NOTIF_INTERVAL_MS) {
            lastNotifTimeMs = now
            val percent = (clamped * 100).toInt()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID_PROGRESS, buildProgressNotification(fileName, percent))
        }
    }

    private fun finishSuccess(uri: Uri, finalName: String, request: ExportRequest, sizeBytes: Long) {
        isExportRunning.set(false)
        releaseWakeLock()
        val recent = RecentExport(
            id = UUID.randomUUID().toString(),
            uri = uri.toString(),
            displayName = finalName,
            mimeType = request.format.mimeType,
            mode = request.timelineState.mode,
            durationMs = request.timelineState.totalDurationMs,
            sizeBytes = sizeBytes,
            createdAtEpochMs = System.currentTimeMillis()
        )
        (application as? ClipCraftApp)?.recentExportsRepository?.add(recent)
        ExportRepository.updateState(
            ExportState.Success(
                uri = uri.toString(),
                fileName = finalName,
                mimeType = request.format.mimeType,
                durationMs = request.timelineState.totalDurationMs,
                sizeBytes = sizeBytes,
                mode = request.timelineState.mode
            )
        )
        showCompletionNotification(finalName, uri, request.format.mimeType)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun finishError(message: String) {
        isExportRunning.set(false)
        releaseWakeLock()
        ExportRepository.updateState(ExportState.Error(message))
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(getString(R.string.notif_export_failed_title))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID_RESULT, notif)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun finishCancelled() {
        isExportRunning.set(false)
        releaseWakeLock()
        ExportRepository.updateState(ExportState.Cancelled)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun queryPublishedName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    private fun startForegroundWithNotification(fileName: String, percent: Int) {
        val notification = buildProgressNotification(fileName, percent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (Build.VERSION.SDK_INT >= 35) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            // Call Service.startForeground directly: androidx.core 1.15.0 ServiceCompat masks out API 35 MEDIA_PROCESSING (0x2000).
            startForeground(NOTIFICATION_ID_PROGRESS, notification, type)
        } else {
            startForeground(NOTIFICATION_ID_PROGRESS, notification)
        }
    }

    private fun buildProgressNotification(fileName: String, percent: Int): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ExportForegroundService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.notif_exporting_title, fileName))
            .setContentText("$percent%")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notif_cancel_action),
                cancelIntent
            )
            .build()
    }

    private fun showCompletionNotification(fileName: String, uri: Uri, mimeType: String) {
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val viewPending = PendingIntent.getActivity(
            this,
            2,
            viewIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(getString(R.string.notif_export_done_title))
            .setContentText(fileName)
            .setAutoCancel(true)
            .setContentIntent(viewPending)
            .build()
        nm.notify(NOTIFICATION_ID_RESULT, notif)
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
        }
        nm.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        releaseWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ClipCraft:ExportWakeLock").apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        isExportRunning.set(false)
        activeSession?.let { FFmpegKit.cancel(it.sessionId) }
        activeSession = null
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.clipcraft.editor.EXPORT_START"
        const val ACTION_CANCEL = "com.clipcraft.editor.EXPORT_CANCEL"
        private const val CHANNEL_ID = "clipcraft_export"
        private const val NOTIFICATION_ID_PROGRESS = 1001
        private const val NOTIFICATION_ID_RESULT = 1002
        private const val WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L
        private const val PROGRESS_NOTIF_INTERVAL_MS = 400L
    }
}
