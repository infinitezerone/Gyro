package dev.gyro.core.data.thumbnail

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.ThumbnailUtils
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.min

/**
 * Lightweight MPEG-TS demuxer + MediaCodec frame grabber for HEVC streams.
 *
 * Android's framework MediaMetadataRetriever/MediaExtractor do not parse MPEG-TS containers, so
 * direct-link TS downloads would otherwise never get a cover. This parser extracts the video PID's
 * Annex-B stream, splits access units and decodes one representative frame.
 */
internal object LocalTsFrameExtractor {

    private const val TS_PACKET_SIZE = 188
    private const val SYNC_BYTE = 0x47
    private const val MAX_SCAN_BYTES = 24 * 1024 * 1024
    private const val MAX_VIDEO_BYTES = 8 * 1024 * 1024
    private const val MAX_ACCESS_UNITS = 180
    private const val MAX_DECODE_LOOPS = 1200
    private const val TARGET_FRAME_INDEX = 24
    private const val MIN_FRAME_INDEX = 4
    private const val MIN_BRIGHTNESS = 20
    private const val CODEC_TIMEOUT_US = 10_000L
    private const val FRAME_WIDTH = 320
    private const val FRAME_HEIGHT = 180
    private const val STREAM_TYPE_HEVC = 0x24

    private data class VideoTrack(val pid: Int, val streamType: Int)

    private data class NalRange(val start: Int, val nalStart: Int, val end: Int)

    fun extract(file: File): Bitmap? {
        if (!looksLikeTs(file)) return null
        val data = readHead(file) ?: return null
        if (data.size < TS_PACKET_SIZE || data[0] != SYNC_BYTE.toByte()) return null
        val track = findVideoTrack(data) ?: return null
        if (track.streamType != STREAM_TYPE_HEVC) return null
        val annexB = extractVideoAnnexB(data, track.pid) ?: return null
        val dimensions = parseHevcSpsDimensions(annexB) ?: return null
        val accessUnits = splitHevcAccessUnits(annexB)
        if (accessUnits.isEmpty()) return null
        val parameterSets = extractHevcParameterSets(annexB)
        return decodeHevcFrame(
            width = dimensions.first,
            height = dimensions.second,
            parameterSets = parameterSets,
            accessUnits = accessUnits,
        )
    }

    private fun looksLikeTs(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val header = ByteArray(TS_PACKET_SIZE * 2)
            var read = 0
            while (read < header.size) {
                val count = input.read(header, read, header.size - read)
                if (count < 0) break
                read += count
            }
            read >= TS_PACKET_SIZE && header[0] == SYNC_BYTE.toByte() &&
                (read < TS_PACKET_SIZE * 2 || header[TS_PACKET_SIZE] == SYNC_BYTE.toByte())
        }
    }.getOrDefault(false)

    private fun readHead(file: File): ByteArray? = runCatching {
        file.inputStream().use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var remaining = MAX_SCAN_BYTES
            while (remaining > 0) {
                val read = input.read(buffer, 0, min(buffer.size, remaining))
                if (read < 0) break
                out.write(buffer, 0, read)
                remaining -= read
            }
            out.toByteArray()
        }
    }.getOrNull()

    private fun findVideoTrack(data: ByteArray): VideoTrack? {
        var pmtPid = -1
        var offset = 0
        while (offset + TS_PACKET_SIZE <= data.size) {
            val packet = offset
            if (data[packet] != SYNC_BYTE.toByte()) {
                offset++
                continue
            }
            val pid = packetPid(data, packet)
            val payloadStart = payloadOffset(data, packet)
            if (payloadStart >= 0 && isPayloadUnitStart(data, packet)) {
                if (pid == 0 && pmtPid < 0) {
                    pmtPid = parsePat(data, payloadStart)
                } else if (pmtPid >= 0 && pid == pmtPid) {
                    parsePmt(data, payloadStart)?.let { return it }
                }
            }
            offset += TS_PACKET_SIZE
        }
        return null
    }

    private fun packetPid(data: ByteArray, packet: Int): Int =
        ((data[packet + 1].toInt() and 0x1F) shl 8) or (data[packet + 2].toInt() and 0xFF)

    private fun isPayloadUnitStart(data: ByteArray, packet: Int): Boolean =
        (data[packet + 1].toInt() and 0x40) != 0

    private fun payloadOffset(data: ByteArray, packet: Int): Int {
        val afc = (data[packet + 3].toInt() shr 4) and 0x03
        if (afc == 0 || afc == 2) return -1
        var offset = packet + 4
        if (afc == 3) {
            val adaptationLength = data[offset].toInt() and 0xFF
            offset += 1 + adaptationLength
        }
        return if (offset < packet + TS_PACKET_SIZE) offset else -1
    }

    private fun sectionStart(data: ByteArray, payloadStart: Int): Int {
        val pointer = data[payloadStart].toInt() and 0xFF
        return payloadStart + 1 + pointer
    }

    private fun parsePat(data: ByteArray, payloadStart: Int): Int {
        val start = sectionStart(data, payloadStart)
        if (start + 8 > data.size || data[start].toInt() and 0xFF != 0x00) return -1
        val sectionLength = ((data[start + 1].toInt() and 0x0F) shl 8) or
            (data[start + 2].toInt() and 0xFF)
        val end = min(start + 3 + sectionLength, data.size)
        var position = start + 8
        while (position + 4 <= end) {
            val programNumber = ((data[position].toInt() and 0xFF) shl 8) or
                (data[position + 1].toInt() and 0xFF)
            val pid = ((data[position + 2].toInt() and 0x1F) shl 8) or
                (data[position + 3].toInt() and 0xFF)
            if (programNumber != 0) return pid
            position += 4
        }
        return -1
    }

    private fun parsePmt(data: ByteArray, payloadStart: Int): VideoTrack? {
        val start = sectionStart(data, payloadStart)
        if (start + 12 > data.size || data[start].toInt() and 0xFF != 0x02) return null
        val sectionLength = ((data[start + 1].toInt() and 0x0F) shl 8) or
            (data[start + 2].toInt() and 0xFF)
        val end = min(start + 3 + sectionLength, data.size)
        val programInfoLength = ((data[start + 10].toInt() and 0x0F) shl 8) or
            (data[start + 11].toInt() and 0xFF)
        var position = start + 12 + programInfoLength
        while (position + 5 <= end) {
            val streamType = data[position].toInt() and 0xFF
            val pid = ((data[position + 1].toInt() and 0x1F) shl 8) or
                (data[position + 2].toInt() and 0xFF)
            val esInfoLength = ((data[position + 3].toInt() and 0x0F) shl 8) or
                (data[position + 4].toInt() and 0xFF)
            if (streamType == STREAM_TYPE_HEVC) return VideoTrack(pid, streamType)
            position += 5 + esInfoLength
        }
        return null
    }

    private fun extractVideoAnnexB(data: ByteArray, videoPid: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        var offset = 0
        while (offset + TS_PACKET_SIZE <= data.size && out.size() < MAX_VIDEO_BYTES) {
            val packet = offset
            offset += TS_PACKET_SIZE
            if (data[packet] != SYNC_BYTE.toByte()) continue
            if (packetPid(data, packet) != videoPid) continue
            val payloadStart = payloadOffset(data, packet)
            if (payloadStart < 0) continue
            val packetEnd = packet + TS_PACKET_SIZE
            var dataStart = payloadStart
            if (isPayloadUnitStart(data, packet)) {
                if (payloadStart + 9 > packetEnd) continue
                if (data[payloadStart] != 0.toByte() ||
                    data[payloadStart + 1] != 0.toByte() ||
                    data[payloadStart + 2] != 1.toByte()
                ) {
                    continue
                }
                val pesHeaderLength = data[payloadStart + 8].toInt() and 0xFF
                dataStart = payloadStart + 9 + pesHeaderLength
            }
            if (dataStart >= packetEnd) continue
            val remaining = MAX_VIDEO_BYTES - out.size()
            val length = min(packetEnd - dataStart, remaining)
            if (length > 0) out.write(data, dataStart, length)
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    private fun findNalUnits(data: ByteArray): List<NalRange> {
        val result = mutableListOf<NalRange>()
        var index = 0
        var currentStart = -1
        var currentNalStart = -1
        while (index + 2 < data.size) {
            val isThreeByte = data[index] == 0.toByte() &&
                data[index + 1] == 0.toByte() && data[index + 2] == 1.toByte()
            val isFourByte = !isThreeByte && index + 3 < data.size &&
                data[index] == 0.toByte() && data[index + 1] == 0.toByte() &&
                data[index + 2] == 0.toByte() && data[index + 3] == 1.toByte()
            if (isThreeByte || isFourByte) {
                val prefix = if (isThreeByte) 3 else 4
                val nalStart = index + prefix
                if (currentStart >= 0 && currentNalStart >= 0) {
                    result += NalRange(currentStart, currentNalStart, index)
                }
                currentStart = index
                currentNalStart = nalStart
                index += prefix
            } else {
                index++
            }
        }
        if (currentStart >= 0 && currentNalStart >= 0) {
            result += NalRange(currentStart, currentNalStart, data.size)
        }
        return result
    }

    private fun hevcNalType(data: ByteArray, nal: NalRange): Int {
        if (nal.nalStart >= nal.end) return -1
        return (data[nal.nalStart].toInt() ushr 1) and 0x3F
    }

    private fun extractHevcParameterSets(data: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        for (nal in findNalUnits(data)) {
            val type = hevcNalType(data, nal)
            if (type == 32 || type == 33 || type == 34) {
                out.write(data, nal.start, nal.end - nal.start)
            }
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    private fun splitHevcAccessUnits(data: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        var auStart = -1
        var auEnd = -1
        var hasVcl = false
        for (nal in findNalUnits(data)) {
            val type = hevcNalType(data, nal)
            val isVcl = type in 0..31
            val firstSlice = isVcl && nal.nalStart + 2 < nal.end &&
                (data[nal.nalStart + 2].toInt() and 0x80) != 0
            val startsNewAu = (isVcl && firstSlice && hasVcl) || (!isVcl && hasVcl)
            if (startsNewAu && auStart >= 0 && auEnd > auStart) {
                result += data.copyOfRange(auStart, auEnd)
                if (result.size >= MAX_ACCESS_UNITS) return result
                auStart = -1
                hasVcl = false
            }
            if (auStart < 0) auStart = nal.start
            auEnd = nal.end
            if (isVcl) hasVcl = true
        }
        if (auStart >= 0 && auEnd > auStart) result += data.copyOfRange(auStart, auEnd)
        return result
    }

    private fun parseHevcSpsDimensions(data: ByteArray): Pair<Int, Int>? {
        for (nal in findNalUnits(data)) {
            if (hevcNalType(data, nal) != 33) continue
            val rbsp = removeEmulationPrevention(data, nal.nalStart + 2, nal.end)
            try {
                val reader = BitReader(rbsp)
                reader.skipBits(4)
                val maxSubLayersMinus1 = reader.readBits(3)
                reader.skipBits(1)
                skipProfileTierLevel(reader, maxSubLayersMinus1)
                reader.readUe()
                val chromaFormatIdc = reader.readUe()
                if (chromaFormatIdc == 3) reader.skipBits(1)
                val width = reader.readUe()
                val height = reader.readUe()
                var displayWidth = width
                var displayHeight = height
                if (reader.readBit() == 1) {
                    val left = reader.readUe()
                    val right = reader.readUe()
                    val top = reader.readUe()
                    val bottom = reader.readUe()
                    val subWidth = if (chromaFormatIdc == 1 || chromaFormatIdc == 2) 2 else 1
                    val subHeight = if (chromaFormatIdc == 1) 2 else 1
                    displayWidth = width - (left + right) * subWidth
                    displayHeight = height - (top + bottom) * subHeight
                }
                if (displayWidth > 0 && displayHeight > 0) return displayWidth to displayHeight
            } catch (_: Throwable) {
                continue
            }
        }
        return null
    }

    private fun skipProfileTierLevel(reader: BitReader, maxSubLayersMinus1: Int) {
        reader.skipBits(8 + 32 + 4 + 44 + 8)
        val profilePresent = BooleanArray(maxSubLayersMinus1)
        val levelPresent = BooleanArray(maxSubLayersMinus1)
        for (index in 0 until maxSubLayersMinus1) {
            profilePresent[index] = reader.readBit() == 1
            levelPresent[index] = reader.readBit() == 1
        }
        for (index in 0 until maxSubLayersMinus1) {
            if (profilePresent[index]) reader.skipBits(88)
            if (levelPresent[index]) reader.skipBits(8)
        }
        if (maxSubLayersMinus1 > 0) {
            reader.skipBits(2 * (8 - maxSubLayersMinus1))
        }
    }

    private fun removeEmulationPrevention(data: ByteArray, start: Int, end: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var zeroCount = 0
        for (index in start until end) {
            val value = data[index].toInt() and 0xFF
            if (zeroCount >= 2 && value == 0x03) {
                zeroCount = 0
                continue
            }
            out.write(value)
            zeroCount = if (value == 0) zeroCount + 1 else 0
        }
        return out.toByteArray()
    }

    private fun decodeHevcFrame(
        width: Int,
        height: Int,
        parameterSets: ByteArray?,
        accessUnits: List<ByteArray>,
    ): Bitmap? {
        var codec: MediaCodec? = null
        return try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height)
            if (parameterSets != null && parameterSets.isNotEmpty()) {
                format.setByteBuffer("csd-0", ByteBuffer.wrap(parameterSets))
            }
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputIndex = 0
            var inputDone = false
            var outputFrames = 0
            var fallback: Bitmap? = null
            var loops = 0
            while (loops < MAX_DECODE_LOOPS) {
                loops++
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)
                        if (buffer != null) {
                            buffer.clear()
                            if (inputIndex < accessUnits.size) {
                                val au = accessUnits[inputIndex]
                                if (au.size <= buffer.capacity()) {
                                    buffer.put(au)
                                    codec.queueInputBuffer(inIndex, 0, au.size, inputIndex * 33_333L, 0)
                                } else {
                                    codec.queueInputBuffer(inIndex, 0, 0, inputIndex * 33_333L, 0)
                                }
                                inputIndex++
                            } else {
                                codec.queueInputBuffer(
                                    inIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            }
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
                if (outIndex >= 0) {
                    val hasFrame = info.size > 0 &&
                        (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                    if (hasFrame) {
                        val image = codec.getOutputImage(outIndex)
                        val bitmap = image?.let { yuvImageToBitmap(it) }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (bitmap != null) {
                            outputFrames++
                            if (fallback == null) fallback = bitmap
                            if (outputFrames >= MIN_FRAME_INDEX &&
                                averageLuma(bitmap) >= MIN_BRIGHTNESS
                            ) {
                                return bitmap
                            }
                            if (outputFrames >= TARGET_FRAME_INDEX) {
                                return bitmap
                            }
                        }
                    } else {
                        codec.releaseOutputBuffer(outIndex, false)
                    }
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
            fallback
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    private fun yuvImageToBitmap(image: Image): Bitmap? {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        val planes = image.planes
        if (planes.size < 3) return null
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val yRowStride = yPlane.rowStride
        val uvRowStride = uPlane.rowStride
        val yPixelStride = yPlane.pixelStride.coerceAtLeast(1)
        val uvPixelStride = uPlane.pixelStride.coerceAtLeast(1)
        val argb = IntArray(width * height)
        for (y in 0 until height) {
            val yRow = y * yRowStride
            val uvRow = (y / 2) * uvRowStride
            for (x in 0 until width) {
                val yValue = yBuffer.get(yRow + x * yPixelStride).toInt() and 0xFF
                val uvX = (x / 2) * uvPixelStride
                val uValue = uBuffer.get(uvRow + uvX).toInt() and 0xFF
                val vValue = vBuffer.get(uvRow + uvX).toInt() and 0xFF
                val yf = (yValue - 16).coerceAtLeast(0)
                val uf = uValue - 128
                val vf = vValue - 128
                val red = (1.164f * yf + 1.596f * vf).toInt().coerceIn(0, 255)
                val green = (1.164f * yf - 0.392f * uf - 0.813f * vf).toInt().coerceIn(0, 255)
                val blue = (1.164f * yf + 2.017f * uf).toInt().coerceIn(0, 255)
                argb[y * width + x] = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        val full = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        full.setPixels(argb, 0, width, 0, 0, width, height)
        return ThumbnailUtils.extractThumbnail(full, FRAME_WIDTH, FRAME_HEIGHT)
    }

    private fun averageLuma(bitmap: Bitmap): Int {
        var sum = 0L
        var count = 0
        val stepX = (bitmap.width / 16).coerceAtLeast(1)
        val stepY = (bitmap.height / 16).coerceAtLeast(1)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val red = (pixel shr 16) and 0xFF
                val green = (pixel shr 8) and 0xFF
                val blue = pixel and 0xFF
                sum += (red * 299 + green * 587 + blue * 114) / 1000
                count++
                x += stepX
            }
            y += stepY
        }
        return if (count == 0) 0 else (sum / count).toInt()
    }

    private class BitReader(private val data: ByteArray) {
        private var bitPosition = 0
        private val totalBits = data.size * 8

        fun skipBits(count: Int) {
            bitPosition += count
            if (bitPosition > totalBits) throw IllegalArgumentException("Bitstream overrun")
        }

        fun readBit(): Int {
            if (bitPosition >= totalBits) throw IllegalArgumentException("Bitstream overrun")
            val value = data[bitPosition ushr 3].toInt() and 0xFF
            val bit = (value ushr (7 - (bitPosition and 7))) and 1
            bitPosition++
            return bit
        }

        fun readBits(count: Int): Int {
            var result = 0
            repeat(count) {
                result = (result shl 1) or readBit()
            }
            return result
        }

        fun readUe(): Int {
            var zeros = 0
            while (readBit() == 0) {
                zeros++
                if (zeros > 31) throw IllegalArgumentException("Invalid ue(v)")
            }
            val suffix = if (zeros == 0) 0 else readBits(zeros)
            return ((1 shl zeros) - 1) + suffix
        }
    }
}
