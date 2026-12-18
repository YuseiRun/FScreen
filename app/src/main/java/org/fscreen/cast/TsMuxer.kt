package org.fscreen.cast

import java.io.ByteArrayOutputStream

/**
 * Minimal MPEG-TS muxer for a live H.264 + AAC stream.
 *
 * One program: PAT, PMT, one H.264 video PID and one AAC audio PID. Enough for
 * Kodi/ffmpeg to play the stream as live TV.
 */
class TsMuxer(private val sink: (ByteArray) -> Unit) {
    private val lock = Any()
    private val continuity = IntArray(PID_COUNT)
    private var videoFrames = 0L
    private var lastPcr90 = -1L

    @Volatile
    private var resyncPending = false
    @Volatile
    private var resyncDeadlineNanos = 0L

    /**
     * Catch-up: drop everything until the next video keyframe, then restart the
     * stream (fresh continuity counters, PAT/PMT, PCR) so the receiver can
     * recover cleanly instead of showing torn frames.
     */
    fun requestResync() {
        resyncDeadlineNanos = System.nanoTime() + RESYNC_TIMEOUT_NANOS
        resyncPending = true
    }

    fun writePatPmt() {
        synchronized(lock) {
            writeSection(PID_PAT, buildPat())
            writeSection(PID_PMT, buildPmt())
        }
    }

    /** Reset continuity/PCR state so a newly connected client joins cleanly. */
    fun startStream() {
        synchronized(lock) {
            resyncPending = false
            continuity.fill(0)
            lastPcr90 = -1
            videoFrames = 0
            writeSection(PID_PAT, buildPat())
            writeSection(PID_PMT, buildPmt())
        }
    }

    fun writeVideo(ptsUs: Long, data: ByteArray, keyFrame: Boolean, csd: ByteArray? = null) {
        synchronized(lock) {
            if (resyncPending) {
                if (System.nanoTime() > resyncDeadlineNanos) {
                    // Never stall the stream for ever waiting for a keyframe.
                    resyncPending = false
                } else if (!keyFrame) {
                    return
                } else {
                    resyncPending = false
                    continuity.fill(0)
                    lastPcr90 = -1
                    videoFrames = 1
                    writeSection(PID_PAT, buildPat())
                    writeSection(PID_PMT, buildPmt())
                }
            }
            val pts90 = to90k(ptsUs)
            if (videoFrames % 30L == 0L) {
                writeSection(PID_PAT, buildPat())
                writeSection(PID_PMT, buildPmt())
            }
            videoFrames++
            val frame = ByteArrayOutputStream(data.size + (csd?.size ?: 0) + 6)
            if (keyFrame && csd != null) frame.write(csd)
            frame.write(AUD)
            frame.write(data)
            val pcr = if (lastPcr90 < 0 || pts90 - lastPcr90 >= PCR_INTERVAL_90K) {
                lastPcr90 = pts90
                pts90
            } else {
                null
            }
            writePes(PID_VIDEO, 0xE0, pts90, frame.toByteArray(), video = true, keyFrame = keyFrame, pcr = pcr)
        }
    }

    fun writeAudio(ptsUs: Long, rawAac: ByteArray, sampleRate: Int, channels: Int) {
        synchronized(lock) {
            if (resyncPending) return
            writePes(
                PID_AUDIO,
                0xC0,
                to90k(ptsUs),
                Adts.wrap(rawAac, sampleRate, channels),
                video = false,
                keyFrame = false,
                pcr = null,
            )
        }
    }

    private fun writePes(
        pid: Int,
        streamId: Int,
        pts90: Long,
        payload: ByteArray,
        video: Boolean,
        keyFrame: Boolean,
        pcr: Long?,
    ) {
        val header = ByteArrayOutputStream(14)
        header.write(0x00); header.write(0x00); header.write(0x01); header.write(streamId)
        val packetLength = if (video) 0 else (payload.size + 8).coerceAtMost(0xFFFF)
        header.write((packetLength shr 8) and 0xFF); header.write(packetLength and 0xFF)
        header.write(0x80) // marker bits, no scrambling
        header.write(0x80) // PTS only
        header.write(0x05)
        header.write(ptsBytes(pts90))
        val headerBytes = header.toByteArray()

        var offset = 0
        var first = true
        while (offset < payload.size || (first && payload.isEmpty())) {
            val remaining = payload.size - offset
            val consumed = writeTsPacket(
                pid = pid,
                unitStart = first,
                pcr = if (first) pcr else null,
                randomAccess = first && keyFrame,
                payload = if (first) headerBytes + payload else payload,
                offset = if (first) 0 else offset,
                available = if (first) headerBytes.size + remaining else remaining,
            )
            if (first) {
                offset += (consumed - headerBytes.size).coerceAtLeast(0)
                first = false
            } else {
                offset += consumed
            }
            if (consumed <= 0) break
        }
    }

    /** Writes one TS packet, returns how many payload bytes were consumed. */
    private fun writeTsPacket(
        pid: Int,
        unitStart: Boolean,
        pcr: Long?,
        randomAccess: Boolean,
        payload: ByteArray,
        offset: Int,
        available: Int,
    ): Int {
        val rai = unitStart && randomAccess
        val needPcr = pcr != null
        val minAfContent = (if (needPcr) 6 else 0) + (if (rai) 0 else 0) + (if (needPcr || rai) 1 else 0)
        // Adaptation field content: flags byte (if any), PCR (6). RAI is a flag bit.
        var payloadLen: Int
        var afContent: Int

        if (minAfContent == 0) {
            if (available >= 184) {
                payloadLen = 184
                afContent = 0
            } else {
                payloadLen = available
                afContent = 183 - available
            }
        } else {
            if (available >= 183 - minAfContent) {
                payloadLen = 183 - minAfContent
                afContent = minAfContent
            } else {
                payloadLen = available
                afContent = 183 - available
            }
        }

        val packet = ByteArray(188)
        packet[0] = 0x47
        packet[1] = ((if (unitStart) 0x40 else 0) or ((pid shr 8) and 0x1F)).toByte()
        packet[2] = (pid and 0xFF).toByte()
        val cc = continuity[pid % PID_COUNT]
        continuity[pid % PID_COUNT] = (cc + 1) and 0x0F
        val hasAdaptationField = afContent > 0 || available < 184
        packet[3] = ((if (hasAdaptationField) 0x30 else 0x10) or cc).toByte()

        var pos = 4
        if (afContent > 0) {
            packet[pos++] = afContent.toByte()
            if (minAfContent > 0) {
                var flags = 0
                if (needPcr) flags = flags or 0x10
                if (rai) flags = flags or 0x40
                packet[pos++] = flags.toByte()
                if (needPcr) {
                    val pcrBytes = pcrBytes(pcr!!)
                    pcrBytes.copyInto(packet, pos)
                    pos += pcrBytes.size
                }
            }
            while (pos < 4 + 1 + afContent) packet[pos++] = 0xFF.toByte()
        } else if (afContent == 0 && available < 184) {
            // Handled above as afContent = 183 - available > 0 when available < 183.
            // available == 183 would leave no adaptation field; that cannot fill a packet.
            packet[pos++] = 0x00
        }

        payload.copyInto(packet, pos, offset, offset + payloadLen)
        sink(packet)
        return payloadLen
    }

    private fun writeSection(pid: Int, section: ByteArray) {
        val payload = ByteArray(184) { 0xFF.toByte() }
        payload[0] = 0x00
        section.copyInto(payload, 1)
        writeTsPacket(
            pid = pid,
            unitStart = true,
            pcr = null,
            randomAccess = false,
            payload = payload,
            offset = 0,
            available = 184,
        )
    }

    private fun buildPat(): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(0x00) // table id
        body.write(0xB0) // section syntax + length high bits
        body.write(0x0D) // section length 13
        body.write(0x00); body.write(0x01) // transport stream id
        body.write(0xC1) // version 0, current
        body.write(0x00); body.write(0x00) // section numbers
        body.write(0x00); body.write(0x01) // program number 1
        body.write(0xE0 or ((PID_PMT shr 8) and 0x1F)); body.write(PID_PMT and 0xFF)
        val withoutCrc = body.toByteArray()
        val crc = crc32Mpeg(withoutCrc)
        body.write((crc shr 24) and 0xFF); body.write((crc shr 16) and 0xFF)
        body.write((crc shr 8) and 0xFF); body.write(crc and 0xFF)
        return body.toByteArray()
    }

    private fun buildPmt(): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(0x02)
        body.write(0xB0)
        body.write(0x17) // section length 23
        body.write(0x00); body.write(0x01)
        body.write(0xC1)
        body.write(0x00); body.write(0x00)
        body.write(0xE0 or ((PID_VIDEO shr 8) and 0x1F)); body.write(PID_VIDEO and 0xFF) // PCR PID
        body.write(0xF0); body.write(0x00) // program info length
        // H.264
        body.write(0x1B)
        body.write(0xE0 or ((PID_VIDEO shr 8) and 0x1F)); body.write(PID_VIDEO and 0xFF)
        body.write(0xF0); body.write(0x00)
        // AAC (ADTS)
        body.write(0x0F)
        body.write(0xE0 or ((PID_AUDIO shr 8) and 0x1F)); body.write(PID_AUDIO and 0xFF)
        body.write(0xF0); body.write(0x00)
        val withoutCrc = body.toByteArray()
        val crc = crc32Mpeg(withoutCrc)
        body.write((crc shr 24) and 0xFF); body.write((crc shr 16) and 0xFF)
        body.write((crc shr 8) and 0xFF); body.write(crc and 0xFF)
        return body.toByteArray()
    }

    private fun ptsBytes(pts: Long): ByteArray {
        val p = pts and ((1L shl 33) - 1)
        return byteArrayOf(
            (0x21 or ((p shr 29) and 0x0E).toInt()).toByte(),
            ((p shr 22) and 0xFF).toByte(),
            (0x01 or ((p shr 14) and 0xFE).toInt()).toByte(),
            ((p shr 7) and 0xFF).toByte(),
            (0x01 or ((p shl 1) and 0xFE).toInt()).toByte(),
        )
    }

    private fun pcrBytes(pcr: Long): ByteArray {
        val base = pcr and ((1L shl 33) - 1)
        val ext = 0L
        return byteArrayOf(
            ((base shr 25) and 0xFF).toByte(),
            ((base shr 17) and 0xFF).toByte(),
            ((base shr 9) and 0xFF).toByte(),
            ((base shr 1) and 0xFF).toByte(),
            ((((base and 1) shl 7) or 0x7E or ((ext shr 8) and 1))).toByte(),
            (ext and 0xFF).toByte(),
        )
    }

    private fun to90k(us: Long): Long =
        (((us and Long.MAX_VALUE) * 90L + 500L) / 1000L) and ((1L shl 33) - 1)

    companion object {
        private const val PID_COUNT = 0x2000
        private const val PID_PAT = 0
        private const val PID_PMT = 0x1000
        private const val PID_VIDEO = 0x101
        private const val PID_AUDIO = 0x102
        private const val PCR_INTERVAL_90K = 36_000L // 400 ms
        private const val RESYNC_TIMEOUT_NANOS = 2_000_000_000L
        private val AUD = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x09, 0xF0.toByte())

        fun crc32Mpeg(data: ByteArray): Int {
            var crc = -1
            for (byte in data) {
                crc = crc xor ((byte.toInt() and 0xFF) shl 24)
                repeat(8) {
                    crc = if (crc and 0x80000000.toInt() != 0) {
                        (crc shl 1) xor 0x04C11DB7
                    } else {
                        crc shl 1
                    }
                }
            }
            return crc
        }
    }
}

/** ADTS framing for raw AAC access units. */
object Adts {
    fun wrap(raw: ByteArray, sampleRate: Int, channels: Int): ByteArray {
        val frameLength = raw.size + 7
        val header = ByteArray(7)
        header[0] = 0xFF.toByte()
        header[1] = 0xF1.toByte() // MPEG-4, layer 0, no CRC
        header[2] = (((2 - 1) shl 6) or (samplingIndex(sampleRate) shl 2) or ((channels shr 2) and 0x1)).toByte()
        header[3] = (((channels and 0x3) shl 6) or ((frameLength shr 11) and 0x3)).toByte()
        header[4] = ((frameLength shr 3) and 0xFF).toByte()
        header[5] = (((frameLength and 0x7) shl 5) or 0x1F).toByte()
        header[6] = 0xFC.toByte()
        return header + raw
    }

    private fun samplingIndex(sampleRate: Int): Int = when (sampleRate) {
        96000 -> 0
        88200 -> 1
        64000 -> 2
        48000 -> 3
        44100 -> 4
        32000 -> 5
        24000 -> 6
        22050 -> 7
        16000 -> 8
        12000 -> 9
        11025 -> 10
        8000 -> 11
        else -> 4
    }
}
