package org.fscreen.fcast

import com.google.flatbuffers.FlatBufferBuilder
import org.fscreen.fcast.v4.flat.DeviceInfo
import org.fscreen.fcast.v4.flat.Load
import org.fscreen.fcast.v4.flat.MediaCapabilities
import org.fscreen.fcast.v4.flat.MediaItem
import org.fscreen.fcast.v4.flat.Message
import org.fscreen.fcast.v4.flat.Packet
import org.fscreen.fcast.v4.flat.ReceiverCapabilities
import org.fscreen.fcast.v4.flat.ReceiverIntroduction
import org.fscreen.fcast.v4.flat.StopPlayback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class FcastV4ClientTest {
    @Test
    fun handshakeLoadPingAndStop() {
        val server = ServerSocket(0)
        val loadMessage = LinkedBlockingQueue<ByteArray>()
        val serverDone = CountDownLatch(1)

        thread(name = "mock-fcast-v4") {
            try {
                server.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    val output = DataOutputStream(socket.getOutputStream())
                    val version = readPacket(input)!!
                    assertEquals(11, version.first)
                    writePacket(output, 11, """{"version":4}""")

                    val introduction = readPacket(input)!!
                    assertEquals(20, introduction.first)

                    writePacket(output, 20, buildReceiverIntroduction(http = true, mpegts = true))

                    val load = readPacket(input)!!
                    assertEquals(20, load.first)
                    loadMessage.offer(load.second)

                    writePacket(output, 12, null) // ping
                    assertEquals(13, readPacket(input)!!.first) // pong

                    writePacket(output, 20, buildStopPlayback())
                }
            } finally {
                serverDone.countDown()
            }
        }

        val ready = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val listener = object : FcastListener {
            override fun onReady(version: Int) {
                assertEquals(4, version)
                ready.countDown()
            }

            override fun onClosed(reason: String?) = Unit
            override fun onRemoteStop() {
                stopped.countDown()
            }

            override fun onRemotePause() = Unit
            override fun onRemoteResume() = Unit
        }

        val client = FcastV4Client(
            "127.0.0.1",
            server.localPort,
            "unused-in-plaintext-test",
            listener,
        ) { socket, _, _, _ -> socket }

        assertTrue(client.connect(2000))
        assertTrue(ready.await(2, TimeUnit.SECONDS))
        assertTrue(client.play("video/mp2t", "http://192.0.2.4:9000/live.ts", "FScreen"))

        val loadBytes = loadMessage.poll(2, TimeUnit.SECONDS)!!
        val packet = Packet.getRootAsPacket(ByteBuffer.wrap(loadBytes))
        assertEquals(Message.Load.toInt(), packet.payloadType().toInt())
        val item = (packet.payload(Load()) as Load).source(MediaItem()) as MediaItem
        assertEquals("video/mp2t", item.container())
        assertEquals("http://192.0.2.4:9000/live.ts", item.sourceUrl())

        assertTrue(stopped.await(2, TimeUnit.SECONDS))
        assertTrue(serverDone.await(2, TimeUnit.SECONDS))
        client.close()
        server.close()
    }

    @Test
    fun rejectsReceiverWithoutMpegtsContainer() {
        assertConnectFails(buildReceiverIntroduction(http = true, mpegts = false))
    }

    @Test
    fun rejectsReceiverWithoutHttpProtocol() {
        assertConnectFails(buildReceiverIntroduction(http = false, mpegts = true))
    }

    @Test
    fun rejectsOldProtocolVersion() {
        val server = ServerSocket(0)
        thread(name = "mock-fcast-v3") {
            runCatching {
                server.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    val output = DataOutputStream(socket.getOutputStream())
                    readPacket(input)
                    writePacket(output, 11, """{"version":3}""")
                }
            }
        }
        val listener = silentListener()
        val client = FcastV4Client("127.0.0.1", server.localPort, "unused", listener) { socket, _, _, _ -> socket }
        assertFalse(client.connect(1000))
        client.close()
        server.close()
    }

    @Test
    fun failsWhenNothingIsListening() {
        val server = ServerSocket(0)
        val port = server.localPort
        server.close()
        val client = FcastV4Client("127.0.0.1", port, "unused", silentListener()) { socket, _, _, _ -> socket }
        assertFalse(client.connect(500))
        client.close()
    }

    private fun assertConnectFails(receiverIntroduction: ByteArray) {
        val server = ServerSocket(0)
        thread(name = "mock-fcast-v4-caps") {
            runCatching {
                server.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    val output = DataOutputStream(socket.getOutputStream())
                    readPacket(input)
                    writePacket(output, 11, """{"version":4}""")
                    readPacket(input)
                    writePacket(output, 20, receiverIntroduction)
                }
            }
        }
        val client = FcastV4Client("127.0.0.1", server.localPort, "unused", silentListener()) { socket, _, _, _ -> socket }
        assertFalse(client.connect(1000))
        client.close()
        server.close()
    }

    private fun silentListener() = object : FcastListener {
        override fun onReady(version: Int) = Unit
        override fun onClosed(reason: String?) = Unit
        override fun onRemoteStop() = Unit
        override fun onRemotePause() = Unit
        override fun onRemoteResume() = Unit
    }

    private fun buildReceiverIntroduction(http: Boolean, mpegts: Boolean): ByteArray {
        val builder = FlatBufferBuilder(512)
        val protocols = if (http) intArrayOf(builder.createString("http")) else intArrayOf()
        val containers = if (mpegts) intArrayOf(builder.createString("mpegts")) else intArrayOf()
        val protocolsVector = MediaCapabilities.createProtocolsVector(builder, protocols)
        val containersVector = MediaCapabilities.createContainersVector(builder, containers)

        MediaCapabilities.startMediaCapabilities(builder)
        MediaCapabilities.addProtocols(builder, protocolsVector)
        MediaCapabilities.addContainers(builder, containersVector)
        val media = MediaCapabilities.endMediaCapabilities(builder)

        ReceiverCapabilities.startReceiverCapabilities(builder)
        ReceiverCapabilities.addMedia(builder, media)
        val capabilities = ReceiverCapabilities.endReceiverCapabilities(builder)

        val displayName = builder.createString("Mock receiver")
        val appName = builder.createString("Kodi")
        val appVersion = builder.createString("1.0")
        val deviceInfo = DeviceInfo.createDeviceInfo(builder, displayName, appName, appVersion)

        val introduction = ReceiverIntroduction.createReceiverIntroduction(builder, deviceInfo, capabilities)
        val packet = Packet.createPacket(builder, Message.ReceiverIntroduction, introduction)
        builder.finish(packet)
        return builder.sizedByteArray()
    }

    private fun buildStopPlayback(): ByteArray {
        val builder = FlatBufferBuilder(64)
        StopPlayback.startStopPlayback(builder)
        val stop = StopPlayback.endStopPlayback(builder)
        val packet = Packet.createPacket(builder, Message.StopPlayback, stop)
        builder.finish(packet)
        return builder.sizedByteArray()
    }

    private fun writePacket(output: DataOutputStream, opcode: Int, body: ByteArray?) {
        val bytes = body ?: ByteArray(0)
        val size = bytes.size + 1
        output.write(size and 0xFF)
        output.write((size ushr 8) and 0xFF)
        output.write((size ushr 16) and 0xFF)
        output.write((size ushr 24) and 0xFF)
        output.write(opcode)
        if (bytes.isNotEmpty()) output.write(bytes)
        output.flush()
    }

    private fun writePacket(output: DataOutputStream, opcode: Int, body: String) {
        writePacket(output, opcode, body.toByteArray())
    }

    private fun readPacket(input: DataInputStream): Pair<Int, ByteArray>? {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        val b2 = input.read()
        val b3 = input.read()
        val size = b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        val opcode = input.read()
        val body = ByteArray(size - 1)
        input.readFully(body)
        return opcode to body
    }
}
