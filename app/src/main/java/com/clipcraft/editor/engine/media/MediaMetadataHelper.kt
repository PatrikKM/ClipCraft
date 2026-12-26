package com.clipcraft.editor.engine.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.clipcraft.editor.domain.model.AudioOverlayState
import com.clipcraft.editor.domain.model.MediaSegment
import com.clipcraft.editor.engine.mp3.Mp3FrameParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

object MediaMetadataHelper {

    private const val MAX_IN_MEMORY_WAVEFORM_BYTES = 16L * 1024L * 1024L

    suspend fun extractSegment(context: Context, uri: Uri, isVideo: Boolean): MediaSegment? =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?: 0L
                if (durationMs <= 0L) return@withContext null

                val width = if (isVideo) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                } else 0
                val height = if (isVideo) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                } else 0
                val rotation = if (isVideo) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                } else 0
                val audioFlag = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                val hasAudio = if (isVideo) {
                    hasAudioTrack(context, uri, audioFlag)
                } else {
                    true
                }
                val displayName = runCatching { queryDisplayName(context, uri) }
                    .getOrElse { uri.lastPathSegment ?: "media" }

                MediaSegment(
                    id = UUID.randomUUID().toString(),
                    sourceUri = uri.toString(),
                    displayName = displayName,
                    sourceDurationMs = durationMs,
                    trimStartMs = 0L,
                    trimEndMs = durationMs,
                    width = width,
                    height = height,
                    rotationDegrees = rotation,
                    hasAudio = hasAudio
                )
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

    suspend fun extractAudioOverlay(context: Context, uri: Uri): AudioOverlayState? =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?: 0L
                if (durationMs <= 0L) return@withContext null

                val audioFlag = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                if (!hasAudioTrack(context, uri, audioFlag)) return@withContext null

                val displayName = runCatching { queryDisplayName(context, uri) }
                    .getOrElse { uri.lastPathSegment ?: "audio.mp3" }

                AudioOverlayState(
                    sourceUri = uri.toString(),
                    displayName = displayName,
                    sourceDurationMs = durationMs,
                    trimStartMs = 0L,
                    trimEndMs = durationMs
                )
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

    private fun hasAudioTrack(context: Context, uri: Uri, retrieverAudioFlag: String?): Boolean {
        if (retrieverAudioFlag != null) {
            return retrieverAudioFlag.equals("yes", ignoreCase = true)
        }
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount).any { i ->
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                mime?.startsWith("audio/") == true
            }
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    suspend fun extractAudioWaveform(context: Context, uriStr: String, bars: Int = 96): List<Float> =
        withContext(Dispatchers.IO) {
            try {
                val uri = Uri.parse(uriStr)
                val fileLength = runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                }.getOrDefault(-1L)

                if (fileLength > MAX_IN_MEMORY_WAVEFORM_BYTES) {
                    return@withContext extractWaveformStreaming(context, uri, fileLength, bars)
                }

                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext defaultWaveform(bars)
                val track = Mp3FrameParser.parse(bytes)
                if (track.frames.isEmpty()) return@withContext defaultWaveform(bars)

                val bucketSize = (track.frames.size.toFloat() / bars).coerceAtLeast(1f)
                val rawAmps = FloatArray(bars)
                var maxAmp = 1f

                for (b in 0 until bars) {
                    val startIdx = (b * bucketSize).toInt().coerceIn(0, track.frames.lastIndex)
                    val endIdx = ((b + 1) * bucketSize).toInt().coerceIn(startIdx + 1, track.frames.size)
                    var energy = 0.0
                    var count = 0
                    for (fIdx in startIdx until endIdx) {
                        val frame = track.frames[fIdx]
                        val sampleStart = (frame.byteOffset + 4).coerceAtMost(bytes.size)
                        val sampleEnd = (frame.byteOffset + frame.byteLength).coerceAtMost(bytes.size)
                        var idx = sampleStart
                        while (idx < sampleEnd) {
                            energy += abs(bytes[idx].toInt())
                            count++
                            idx += 8
                        }
                    }
                    val avg = if (count > 0) (energy / count).toFloat() else 0f
                    rawAmps[b] = avg
                    if (avg > maxAmp) maxAmp = avg
                }

                rawAmps.map { (it / maxAmp).coerceIn(0.15f, 1.0f) }
            } catch (_: Throwable) {
                defaultWaveform(bars)
            }
        }

    private fun extractWaveformStreaming(
        context: Context,
        uri: Uri,
        fileLength: Long,
        bars: Int
    ): List<Float> {
        val rawSums = DoubleArray(bars)
        val rawCounts = LongArray(bars)
        val buffer = ByteArray(64 * 1024)
        var offset = 0L

        context.contentResolver.openInputStream(uri)?.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                val bucket = ((offset.toDouble() / fileLength.coerceAtLeast(1L).toDouble()) * bars)
                    .toInt()
                    .coerceIn(0, bars - 1)
                var energy = 0.0
                var count = 0L
                var i = 0
                while (i < read) {
                    energy += abs(buffer[i].toInt())
                    count++
                    i += 32
                }
                rawSums[bucket] += energy
                rawCounts[bucket] += count
                offset += read
            }
        } ?: return defaultWaveform(bars)

        val avgs = FloatArray(bars) { b ->
            if (rawCounts[b] > 0L) (rawSums[b] / rawCounts[b]).toFloat() else 0f
        }
        val maxAmp = avgs.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        return avgs.map { (it / maxAmp).coerceIn(0.15f, 1.0f) }
    }

    private fun defaultWaveform(bars: Int): List<Float> =
        List(bars) { i -> 0.3f + ((i * 7) % 5) * 0.12f }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    cursor.getString(idx)?.let { return it }
                }
            }
        }
        return uri.lastPathSegment ?: "media"
    }
}
