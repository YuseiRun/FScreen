package org.fscreen.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TsMuxerTest {
    @Test
    fun writesAlignedPacketsStartingWithPat() {
        val packets = mutableListOf<ByteArray>()
        val muxer = TsMuxer { packets.add(it) }
        muxer.writePatPmt()

        assertTrue(packets.isNotEmpty())
        packets.forEach { assertEquals(188, it.size) }
        assertEquals(0x47, packets.first()[0].toInt() and 0xFF)
        val pid = ((packets.first()[1].toInt() and 0x1F) shl 8) or (packets.first()[2].toInt() and 0xFF)
        assertEquals(0, pid)
    }

    @Test
    fun patCrcIsValid() {
        val packets = mutableListOf<ByteArray>()
        val muxer = TsMuxer { packets.add(it) }
        muxer.writePatPmt()
        val packet = packets.first()
        // pointer field at 4, section starts at 5: 0x00 table id then length at 6..7
        val sectionLength = ((packet[6].toInt() and 0x0F) shl 8) or (packet[7].toInt() and 0xFF)
        val sectionStart = 5
        val sectionEnd = sectionStart + 3 + sectionLength
        val section = packet.copyOfRange(sectionStart, sectionEnd)
        val crc = TsMuxer.crc32Mpeg(section.copyOfRange(0, section.size - 4))
        val expected = ((section[section.size - 4].toInt() and 0xFF) shl 24) or
            ((section[section.size - 3].toInt() and 0xFF) shl 16) or
            ((section[section.size - 2].toInt() and 0xFF) shl 8) or
            (section[section.size - 1].toInt() and 0xFF)
        assertEquals(expected, crc)
    }

    @Test
    fun videoPesIsSplitIntoFullPackets() {
        val packets = mutableListOf<ByteArray>()
        val muxer = TsMuxer { packets.add(it) }
        val frame = ByteArray(400) { it.toByte() }
        muxer.writeVideo(1_000_000, frame, keyFrame = true)

        packets.forEach { assertEquals(188, it.size) }
        fun pidOf(packet: ByteArray) =
            ((packet[1].toInt() and 0x1F) shl 8) or (packet[2].toInt() and 0xFF)

        // The first frame also emits PAT and PMT so a late client can join.
        assertTrue(packets.any { pidOf(it) == 0 })
        assertTrue(packets.any { pidOf(it) == 0x1000 })
        val videoPackets = packets.filter { pidOf(it) == 0x101 }
        assertTrue(videoPackets.size >= 3)
    }

    @Test
    fun resyncDropsUntilNextKeyFrameAndRestartsStream() {
        val packets = mutableListOf<ByteArray>()
        val muxer = TsMuxer { packets.add(it) }
        muxer.writeVideo(1_000_000, ByteArray(100), keyFrame = true)
        packets.clear()

        muxer.requestResync()
        muxer.writeVideo(1_100_000, ByteArray(100), keyFrame = false)
        muxer.writeAudio(1_100_000, ByteArray(50), 44100, 2)
        assertTrue("nothing may be sent before the next keyframe", packets.isEmpty())

        muxer.writeVideo(1_200_000, ByteArray(100), keyFrame = true)
        val pids = packets.map {
            ((it[1].toInt() and 0x1F) shl 8) or (it[2].toInt() and 0xFF)
        }.distinct()
        assertEquals(listOf(0, 0x1000, 0x101), pids)
    }

    @Test
    fun adtsHeaderHasSyncAndLength() {
        val raw = ByteArray(100)
        val adts = Adts.wrap(raw, 44100, 2)
        assertEquals(107, adts.size)
        assertEquals(0xFF, adts[0].toInt() and 0xFF)
        assertEquals(0xF1, adts[1].toInt() and 0xFF)
        val length = ((adts[3].toInt() and 0x03) shl 11) or
            ((adts[4].toInt() and 0xFF) shl 3) or
            ((adts[5].toInt() and 0xE0) shr 5)
        assertEquals(107, length)
    }
}
