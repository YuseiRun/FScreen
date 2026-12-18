package org.fscreen.cast

import org.junit.Assert.assertEquals
import org.junit.Test

class AdtsTest {
    @Test
    fun headerEncodesSampleRateAndChannels() {
        val cases = listOf(
            96000 to 0,
            88200 to 1,
            64000 to 2,
            48000 to 3,
            44100 to 4,
            32000 to 5,
            24000 to 6,
            22050 to 7,
            16000 to 8,
            12000 to 9,
            11025 to 10,
            8000 to 11,
            12345 to 4, // unknown rate falls back to 44.1 kHz index
        )
        for ((rate, expectedIndex) in cases) {
            for (channels in listOf(1, 2)) {
                val adts = Adts.wrap(ByteArray(10), rate, channels)
                assertEquals(17, adts.size)
                val index = (adts[2].toInt() shr 2) and 0x0F
                assertEquals("rate $rate", expectedIndex, index)
                val channelConfig = ((adts[2].toInt() and 0x01) shl 2) or
                    ((adts[3].toInt() shr 6) and 0x03)
                assertEquals("channels for $rate", channels, channelConfig)
            }
        }
    }

    @Test
    fun frameLengthIsEncoded() {
        val adts = Adts.wrap(ByteArray(1000), 48000, 2)
        val length = ((adts[3].toInt() and 0x03) shl 11) or
            ((adts[4].toInt() and 0xFF) shl 3) or
            ((adts[5].toInt() and 0xE0) shr 5)
        assertEquals(1007, length)
    }
}
