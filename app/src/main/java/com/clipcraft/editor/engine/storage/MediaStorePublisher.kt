package com.clipcraft.editor.engine.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

object MediaStorePublisher {

    private const val EXPORTS_CACHE_DIR = "exports"

    fun createTempExportFile(context: Context, extension: String): File {
        val dir = File(context.cacheDir, EXPORTS_CACHE_DIR).apply { mkdirs() }
        return File.createTempFile("temp_", ".$extension", dir)
    }

    fun cleanupOrphanTempFiles(context: Context) {
        val dir = File(context.cacheDir, EXPORTS_CACHE_DIR)
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith("temp_")) {
                file.delete()
            }
        }
    }

    /**
     * Publishes exported video/audio directly into the public Download directory.
     */
    fun publishToMediaStore(
        context: Context,
        tempFile: File,
        displayName: String,
        mimeType: String,
        @Suppress("UNUSED_PARAMETER") isVideo: Boolean
    ): Uri {
        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val uri = resolver.insert(collection, values)
                ?: throw IOException("Failed to create Download entry for $displayName")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    tempFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: throw IOException("Unable to open output stream for $uri")

                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            } finally {
                tempFile.delete()
            }
            return uri
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                .apply { mkdirs() }
            val destFile = resolveUniqueFile(downloadsDir, displayName)
            try {
                tempFile.inputStream().use { input ->
                    destFile.outputStream().use { out ->
                        input.copyTo(out)
                    }
                }
                MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf(mimeType), null)
                return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", destFile)
            } catch (t: Throwable) {
                if (destFile.exists()) destFile.delete()
                throw t
            } finally {
                tempFile.delete()
            }
        }
    }

    private fun resolveUniqueFile(dir: File, displayName: String): File {
        val candidate = File(dir, displayName)
        if (!candidate.exists()) return candidate
        val dotIdx = displayName.lastIndexOf('.')
        val base = if (dotIdx > 0) displayName.substring(0, dotIdx) else displayName
        val ext = if (dotIdx > 0) displayName.substring(dotIdx) else ""
        var counter = 1
        while (true) {
            val next = File(dir, "$base ($counter)$ext")
            if (!next.exists()) return next
            counter++
        }
    }
}
