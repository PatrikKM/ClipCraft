package com.clipcraft.editor.engine.mp3

import java.io.InputStream

data class Mp3FrameInfo(
    val byteOffset: Int,
    val byteLength: Int,
    val startTimeMs: Double,
    val durationMs: Double,
    val sampleRateHz: Int,
    val channelMode: Int,
    val isStereo: Boolean
)

data class Mp3TrackInfo(
    val frames: List<Mp3FrameInfo>,
    val sampleRateHz: Int,
    val isStereo: Boolean,
    val totalDurationMs: Long
)

object Mp3FrameParser {

    // MPEG-1 Layer III bitrates (kbps)
    private val BITRATES_MPEG1_L3 = intArrayOf(
        0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0
    )

    // MPEG-2 / 2.5 Layer III bitrates (kbps)
    private val BITRATES_MPEG2_L3 = intArrayOf(
        0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0
    )

    private val SAMPLE_RATES_MPEG1 = intArrayOf(44100, 48000, 32000, 0)
    private val SAMPLE_RATES_MPEG2 = intArrayOf(22050, 24000, 16000, 0)
    private val SAMPLE_RATES_MPEG25 = intArrayOf(11025, 12000, 8000, 0)

    fun parse(inputStream: InputStream): Mp3TrackInfo = parse(inputStream.readBytes())

    fun parse(bytes: ByteArray): Mp3TrackInfo {
        if (bytes.size < 4) {
            return Mp3TrackInfo(emptyList(), 0, true, 0L)
        }

        val endLimit = if (bytes.size >= 128 &&
            bytes[bytes.size - 128] == 'T'.code.toByte() &&
            bytes[bytes.size - 127] == 'A'.code.toByte() &&
            bytes[bytes.size - 126] == 'G'.code.toByte()
        ) {
            bytes.size - 128
        } else {
            bytes.size
        }

        var pos = skipId3v2(bytes)
        val frames = mutableListOf<Mp3FrameInfo>()
        var timeMs = 0.0

        while (pos + 4 <= endLimit) {
            val header = tryParseHeader(bytes, pos)
            if (header == null || pos + header.frameLength > endLimit) {
                pos++
                continue
            }

            // Confirm sync on next frame if not at the very end, avoiding false sync inside junk bytes
            val nextPos = pos + header.frameLength
            if (frames.isEmpty() && nextPos + 4 <= endLimit && tryParseHeader(bytes, nextPos) == null) {
                pos++
                continue
            }

            frames.add(
                Mp3FrameInfo(
                    byteOffset = pos,
                    byteLength = header.frameLength,
                    startTimeMs = timeMs,
                    durationMs = header.durationMs,
                    sampleRateHz = header.sampleRateHz,
                    channelMode = header.channelMode,
                    isStereo = header.channelMode != 3
                )
            )
            timeMs += header.durationMs
            pos = nextPos
        }

        val first = frames.firstOrNull()
        return Mp3TrackInfo(
            frames = frames,
            sampleRateHz = first?.sampleRateHz ?: 0,
            isStereo = first?.isStereo ?: true,
            totalDurationMs = timeMs.toLong()
        )
    }

    private fun skipId3v2(bytes: ByteArray): Int {
        if (bytes.size >= 10 &&
            bytes[0] == 'I'.code.toByte() &&
            bytes[1] == 'D'.code.toByte() &&
            bytes[2] == '3'.code.toByte()
        ) {
            val flags = bytes[5].toInt() and 0xFF
            val hasFooter = (flags and 0x10) != 0
            val size = ((bytes[6].toInt() and 0x7F) shl 21) or
                ((bytes[7].toInt() and 0x7F) shl 14) or
                ((bytes[8].toInt() and 0x7F) shl 7) or
                (bytes[9].toInt() and 0x7F)
            val total = 10 + size + if (hasFooter) 10 else 0
            return total.coerceAtMost(bytes.size)
        }
        return 0
    }

    private data class ParsedHeader(
        val frameLength: Int,
        val durationMs: Double,
        val sampleRateHz: Int,
        val channelMode: Int
    )

    private fun tryParseHeader(bytes: ByteArray, offset: Int): ParsedHeader? {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        val b3 = bytes[offset + 3].toInt() and 0xFF

        // 11-bit frame sync: 0xFFE
        if (b0 != 0xFF || (b1 and 0xE0) != 0xE0) return null

        val versionBits = (b1 ushr 3) and 0x03 // 0=2.5, 1=reserved, 2=2, 3=1
        val layerBits = (b1 ushr 1) and 0x03   // 1=Layer III
        if (versionBits == 1 || layerBits != 1) return null

        val bitrateIndex = (b2 ushr 4) and 0x0F
        val sampleRateIndex = (b2 ushr 2) and 0x03
        val padding = (b2 ushr 1) and 0x01
        val channelMode = (b3 ushr 6) and 0x03 // 3 = mono, 0/1/2 = stereo variants

        if (bitrateIndex == 0 || bitrateIndex == 15 || sampleRateIndex == 3) return null

        val isMpeg1 = versionBits == 3
        val bitrateKbps = if (isMpeg1) BITRATES_MPEG1_L3[bitrateIndex] else BITRATES_MPEG2_L3[bitrateIndex]
        val sampleRateHz = when (versionBits) {
            3 -> SAMPLE_RATES_MPEG1[sampleRateIndex]
            2 -> SAMPLE_RATES_MPEG2[sampleRateIndex]
            0 -> SAMPLE_RATES_MPEG25[sampleRateIndex]
            else -> 0
        }
        if (bitrateKbps == 0 || sampleRateHz == 0) return null

        val samplesPerFrame = if (isMpeg1) 1152 else 576
        val frameLength = ((samplesPerFrame / 8) * (bitrateKbps * 1000) / sampleRateHz) + padding
        if (frameLength < 4) return null

        val durationMs = (samplesPerFrame.toDouble() / sampleRateHz.toDouble()) * 1000.0
        return ParsedHeader(
            frameLength = frameLength,
            durationMs = durationMs,
            sampleRateHz = sampleRateHz,
            channelMode = channelMode
        )
    }
}
