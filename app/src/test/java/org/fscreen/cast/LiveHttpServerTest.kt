package org.fscreen.cast

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.Socket

class LiveHttpServerTest {
    @Test
    fun servesLiveTsBytesOverHttp() {
        val live = LiveStream()
        val connected = java.util.concurrent.CountDownLatch(1)
        live.onClientConnected = { connected.countDown() }
        val server = LiveHttpServer(live)
        val port = server.start()
        try {
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5000
                socket.getOutputStream().apply {
                    write("GET /live.ts HTTP/1.1\r\nHost: test\r\n\r\n".toByteArray())
                    flush()
                }
                val input = BufferedInputStream(socket.getInputStream())
                val headers = readHeaders(input)
                org.junit.Assert.assertTrue(headers.startsWith("HTTP/1.1 200"))
                org.junit.Assert.assertTrue(connected.await(2, java.util.concurrent.TimeUnit.SECONDS))

                val payload = ByteArray(188) { if (it == 0) 0x47 else it.toByte() }
                var received: ByteArray? = null
                for (attempt in 0 until 20) {
                    live.write(payload)
                    received = tryRead(input, 188)
                    if (received != null) break
                    Thread.sleep(25)
                }
                assertArrayEquals(payload, received)
            }
        } finally {
            server.stop()
        }
    }

    private fun readHeaders(input: InputStream): String {
        val builder = StringBuilder()
        while (!builder.endsWith("\r\n\r\n")) {
            val b = input.read()
            if (b < 0) break
            builder.append(b.toChar())
        }
        return builder.toString()
    }

    private fun tryRead(input: InputStream, count: Int): ByteArray? {
        val data = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(data, read, count - read)
            if (n <= 0) return if (read == 0) null else data.copyOf(read)
            read += n
        }
        return data
    }
}
