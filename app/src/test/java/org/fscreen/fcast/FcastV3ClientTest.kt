package org.fscreen.fcast

import org.json.JSONObject
import org.fscreen.fcast.FcastListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class FcastV3ClientTest {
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

        val ready = CountDownLatch(1)
        val client = FcastV3Client("127.0.0.1", server.localPort, object : FcastListener {
            override fun onReady(version: Int) {
                ready.countDown()
            }

            override fun onClosed(reason: String?) = Unit
            override fun onRemoteStop() = Unit
            override fun onRemotePause() = Unit
            override fun onRemoteResume() = Unit
        })

        assertTrue(client.connect(2000))
        assertTrue(ready.await(2, TimeUnit.SECONDS))
        assertTrue(client.play("video/mp2t", "http://192.0.2.2:8123/live.ts", "FScreen"))

        val play = playMessage.poll(2, TimeUnit.SECONDS)!!
        assertEquals("video/mp2t", play.getString("container"))
        assertEquals("http://192.0.2.2:8123/live.ts", play.getString("url"))

        assertTrue(serverDone.await(2, TimeUnit.SECONDS))
        assertTrue(pongSeen.get())
        client.close()
        server.close()
        serverThread.join(1000)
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
