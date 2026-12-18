package org.fscreen.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

/**
 * End-to-end check of the MPEG-TS muxer: encodes real H.264/AAC with ffmpeg,
 * muxes the access units, then lets ffmpeg demux and decode the result.
 * Skipped when ffmpeg is not installed.
 */
class TsMuxerFfmpegTest {
    private val ffmpeg = File("/usr/bin/ffmpeg")
    private val ffprobe = File("/usr/bin/ffprobe")

    private sealed class Event(val ptsUs: Long) {
        class Video(ptsUs: Long, val data: ByteArray, val keyFrame: Boolean, val csd: ByteArray?) : Event(ptsUs)
        class Audio(ptsUs: Long, val data: ByteArray, val sampleRate: Int, val channels: Int) : Event(ptsUs)
    }

    @Test
    fun muxedStreamIsDecodable() {
        Assume.assumeTrue(ffmpeg.canExecute() && ffprobe.canExecute())
        val dir = Files.createTempDirectory("tsmux").toFile()
        val video = File(dir, "video.h264")
        val audio = File(dir, "audio.aac")
        val ts = File(dir, "out.ts")

        exec(
            ffmpeg.absolutePath, "-y", "-v", "error",
            "-f", "lavfi", "-i", "testsrc=size=320x240:rate=30:duration=2",
            "-c:v", "libx264", "-profile:v", "baseline", "-g", "30",
            "-pix_fmt", "yuv420p", "-f", "h264", video.absolutePath,
        )
        exec(
            ffmpeg.absolutePath, "-y", "-v", "error",
            "-f", "lavfi", "-i", "sine=frequency=440:duration=2:sample_rate=44100",
            "-ac", "2", "-c:a", "aac", "-f", "adts", audio.absolutePath,
        )

        val events = mutableListOf<Event>()
        events += videoEvents(video.readBytes())
        events += audioEvents(audio.readBytes())
        events.sortBy { it.ptsUs }

        BufferedOutputStream(FileOutputStream(ts)).use { out ->
            val muxer = TsMuxer { out.write(it) }
            events.forEach { event ->
                when (event) {
                    is Event.Video -> muxer.writeVideo(event.ptsUs, event.data, event.keyFrame, event.csd)
                    is Event.Audio -> muxer.writeAudio(event.ptsUs, event.data, event.sampleRate, event.channels)
                }
            }
        }

        val streams = execCapture(
            ffprobe.absolutePath, "-v", "error",
            "-show_entries", "stream=codec_name", "-of", "csv=p=0", ts.absolutePath,
        )
        assertTrue("expected h264, got: $streams", streams.contains("h264"))
        assertTrue("expected aac, got: $streams", streams.contains("aac"))

        val decode = ProcessBuilder(
            ffmpeg.absolutePath, "-v", "error", "-i", ts.absolutePath, "-f", "null", "-"
        ).redirectErrorStream(true).start()
        val errors = decode.inputStream.readBytes().decodeToString()
        assertEquals(errors, 0, decode.waitFor())
        assertTrue("decode produced errors:\n$errors", errors.isBlank())

        dir.deleteRecursively()
    }

    private fun videoEvents(bytes: ByteArray): List<Event.Video> {
        val nals = splitAnnexB(bytes)
        val events = mutableListOf<Event.Video>()
        var current = ByteArrayOutputStream()
        var hasVcl = false
        var key = false
        var csd: ByteArray? = null

        fun flush() {
            if (current.size() == 0) return
            val data = current.toByteArray()
            events += Event.Video(
                ptsUs = events.size * 1_000_000L / 30,
                data = data,
                keyFrame = key,
                csd = if (key) csd else null,
            )
            current = ByteArrayOutputStream()
            hasVcl = false
            key = false
        }

        for (nal in nals) {
            val type = nal[0].toInt() and 0x1F
            val annexB = START_CODE + nal
            if (type == 7 || type == 8) {
                csd = (csd ?: ByteArray(0)) + annexB
            }
            if ((type == 1 || type == 5) && hasVcl) flush()
            current.write(annexB)
            if (type == 1 || type == 5) {
                hasVcl = true
                if (type == 5) key = true
            }
        }
        flush()
        return events
    }

    private fun audioEvents(bytes: ByteArray): List<Event.Audio> {
        val events = mutableListOf<Event.Audio>()
        var offset = 0
        var samples = 0L
        while (offset + 7 <= bytes.size) {
            if (bytes[offset].toInt() and 0xFF != 0xFF || bytes[offset + 1].toInt() and 0xF0 != 0xF0) break
            val frameLength = ((bytes[offset + 3].toInt() and 0x03) shl 11) or
                ((bytes[offset + 4].toInt() and 0xFF) shl 3) or
                ((bytes[offset + 5].toInt() and 0xE0) shr 5)
            if (frameLength <= 7) break
            val samplingIndex = (bytes[offset + 2].toInt() shr 2) and 0x0F
            val sampleRate = sampleRates[samplingIndex]
            val channels = ((bytes[offset + 2].toInt() and 0x01) shl 2) or
                ((bytes[offset + 3].toInt() and 0xC0) shr 6)
            val raw = bytes.copyOfRange(offset + 7, offset + frameLength)
            events += Event.Audio(samples * 1_000_000L / sampleRate, raw, sampleRate, channels)
            samples += 1024
            offset += frameLength
        }
        return events
    }

    /** Splits Annex B data into NAL units without their start code. */
    private fun splitAnnexB(bytes: ByteArray): List<ByteArray> {
        val starts = mutableListOf<Int>()
        var i = 0
        while (i + 3 < bytes.size) {
            if (bytes[i].toInt() == 0 && bytes[i + 1].toInt() == 0) {
                if (bytes[i + 2].toInt() == 1) {
                    starts += i
                    i += 3
                    continue
                }
                if (i + 3 < bytes.size && bytes[i + 2].toInt() == 0 && bytes[i + 3].toInt() == 1) {
                    starts += i
                    i += 4
                    continue
                }
            }
            i++
        }
        return starts.mapIndexedNotNull { index, start ->
            val end = starts.getOrNull(index + 1) ?: bytes.size
            val headerOffset = if (bytes[start + 2].toInt() == 1) start + 3 else start + 4
            if (headerOffset >= end) null else bytes.copyOfRange(headerOffset, end)
        }
    }

    private fun exec(vararg command: String) {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val output = process.inputStream.readBytes().decodeToString()
        assertEquals(output, 0, process.waitFor())
    }

    private fun execCapture(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val output = process.inputStream.readBytes().decodeToString()
        process.waitFor()
        return output
    }

    companion object {
        private val START_CODE = byteArrayOf(0x00, 0x00, 0x00, 0x01)
        private val sampleRates = intArrayOf(
            96000, 88200, 64000, 48000, 44100, 32000, 24000,
            22050, 16000, 12000, 11025, 8000,
        )
    }
}
