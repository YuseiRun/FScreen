package org.fscreen.fcast

import org.fscreen.fcast.v4.flat.DeviceInfo
import org.fscreen.fcast.v4.flat.Load
import org.fscreen.fcast.v4.flat.MediaItem
import org.fscreen.fcast.v4.flat.MediaSource
import org.fscreen.fcast.v4.flat.Message
import org.fscreen.fcast.v4.flat.Packet
import org.fscreen.fcast.v4.flat.SenderIntroduction
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class FcastV4MessagesTest {
    @Test
    fun loadPacketRoundTrips() {
        val url = "http://192.0.2.2:9000/live.ts"
        val bytes = FcastV4Client.buildLoad("video/mp2t", url, "FScreen")

        val packet = Packet.getRootAsPacket(ByteBuffer.wrap(bytes))
        assertEquals(Message.Load.toInt(), packet.payloadType().toInt())

        val load = packet.payload(Load()) as Load
        assertEquals(MediaSource.Single.toInt(), load.sourceType().toInt())

        val item = load.source(MediaItem()) as MediaItem
        assertEquals("video/mp2t", item.container())
        assertEquals(url, item.sourceUrl())
        assertEquals("FScreen", item.title())
    }

    @Test
    fun senderIntroductionRoundTrips() {
        val bytes = FcastV4Client.buildSenderIntroduction("FScreen", "0.1.0")

        val packet = Packet.getRootAsPacket(ByteBuffer.wrap(bytes))
        assertEquals(Message.SenderIntroduction.toInt(), packet.payloadType().toInt())

        val introduction = packet.payload(SenderIntroduction()) as SenderIntroduction
        val info = introduction.deviceInfo() as DeviceInfo
        assertEquals("FScreen", info.displayName())
        assertEquals("0.1.0", info.appVersion())
    }
}
