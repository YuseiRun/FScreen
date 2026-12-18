package org.fscreen.fcast

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class FcastV3ClientTest {
    private class RecordingListener : FcastListener {
        val ready = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val stopped = AtomicInteger()
        val paused = AtomicInteger()
        val resumed = AtomicInteger()
        val closeReason = AtomicReference<String?>(null)

        override fun onReady(version: Int) {
            ready.countDown()
        }

        override fun onClosed(reason: String?) {
            closeReason.set(reason)
            closed.countDown()
        }

        override fun onRemoteStop() {
            stopped.incrementAndGet()
        }

        override fun onRemotePause() {
            paused.incrementAndGet()
        }

        override fun onRemoteResume() {
            resumed.incrementAndGet()
        }
    }

    @Test
    fun handshakePlayAndPingPong() {
        val server = ServerSocket(0)
        val playMessage = LinkedBlockingQueue<JSONObject>()
        val pongSeen = AtomicReference(false)
        val serverDone = CountDownLatch(1)

        val serverThread = thread(name = "mock-kodi") {
            try {
                server.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    val output = DataOutputStream(socket.getOutputStream())

                    val version = readPacket(input)!!
                    assertEquals(11, version.first)
                    writePacket(output, 11, """{"version":3}""")

                    val play = readPacket(input)!!
                    assertEquals(1, play.first)
                    playMessage.offer(JSONObject(String(play.second)))

                    writePacket(output, 12, null)
                    val pong = readPacket(input)!!
                    if (pong.first == 13) pongSeen.set(true)
                }
            } finally {
                serverDone.countDown()
            }
        }

        val listener = RecordingListener()
        val client = FcastV3Client("127.0.0.1", server.localPort, listener)

        assertTrue(client.connect(2000))
        assertTrue(listener.ready.await(2, TimeUnit.SECONDS))
        assertTrue(client.play("video/mp2t", "http://192.0.2.2:8123/live.ts", "FScreen"))

        val play = playMessage.poll(2, TimeUnit.SECONDS)!!
        assertEquals("video/mp2t", play.getString("container"))
        assertEquals("http://192.0.2.2:8123/live.ts", play.getString("url"))
        assertEquals("FScreen", play.getJSONObject("metadata").getString("title"))

        assertTrue(serverDone.await(2, TimeUnit.SECONDS))
        assertTrue(pongSeen.get())
        client.close()
        server.close()
        serverThread.join(1000)
    }

    @Test
    fun remoteControlsAreDispatchedAndCloseReported() {
        val server = ServerSocket(0)
        thread(name = "mock-kodi-controls") {
            server.accept().use { socket ->
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())
                readPacket(input)
                writePacket(output, 11, """{"version":3}""")
                writePacket(output, 4, null) // stop
                writePacket(output, 2, null) // pause
                writePacket(output, 3, null) // resume
            }
        }

        val listener = RecordingListener()
        val client = FcastV3Client("127.0.0.1", server.localPort, listener)
        assertTrue(client.connect(2000))
        assertTrue(listener.ready.await(2, TimeUnit.SECONDS))
        assertTrue(listener.closed.await(2, TimeUnit.SECONDS))
        assertEquals(1, listener.stopped.get())
        assertEquals(1, listener.paused.get())
        assertEquals(1, listener.resumed.get())
        client.close()
        server.close()
    }

    @Test
    fun oversizedPacketClosesConnection() {
        val server = ServerSocket(0)
        thread(name = "mock-kodi-oversized") {
            server.accept().use { socket ->
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())
                readPacket(input)
                writePacket(output, 11, """{"version":3}""")
                // 10 MiB declared, no body
                output.write(byteArrayOf(0x00, 0x00, 0xA0.toByte(), 0x00))
                output.flush()
            }
        }

        val listener = RecordingListener()
        val client = FcastV3Client("127.0.0.1", server.localPort, listener)
        assertTrue(client.connect(2000))
        assertTrue(listener.closed.await(2, TimeUnit.SECONDS))
        assertNotNull(listener.closeReason.get())
        assertTrue(listener.closeReason.get()!!.contains("invalid packet size"))
        client.close()
        server.close()
    }

    @Test
    fun connectFailsWhenNothingIsListening() {
        val server = ServerSocket(0)
        val port = server.localPort
        server.close()

        val listener = RecordingListener()
        val client = FcastV3Client("127.0.0.1", port, listener)
        assertFalse(client.connect(500))
        client.close()
    }

    private fun writePacket(output: DataOutputStream, opcode: Int, body: String?) {
        val bytes = body?.toByteArray() ?: ByteArray(0)
        val size = bytes.size + 1
        output.write(size and 0xFF)
        output.write((size ushr 8) and 0xFF)
        output.write((size ushr 16) and 0xFF)
        output.write((size ushr 24) and 0xFF)
        output.write(opcode)
        if (bytes.isNotEmpty()) output.write(bytes)
        output.flush()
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
