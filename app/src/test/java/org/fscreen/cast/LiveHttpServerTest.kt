package org.fscreen.cast

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LiveHttpServerTest {
    @Test
    fun servesLiveTsBytesOverHttp() {
        withServer { port, live ->
            val connected = CountDownLatch(1)
            live.onClientConnected = { connected.countDown() }
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5000
                send(socket, "GET /live.ts HTTP/1.1\r\nHost: test\r\n\r\n")
                val input = BufferedInputStream(socket.getInputStream())
                assertTrue(readHeaders(input).startsWith("HTTP/1.1 200"))
                assertTrue(connected.await(2, TimeUnit.SECONDS))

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
        }
    }

    @Test
    fun unknownPathReturns404() {
        withServer { port, _ ->
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5000
                send(socket, "GET /nope HTTP/1.1\r\nHost: test\r\n\r\n")
                assertTrue(readHeaders(BufferedInputStream(socket.getInputStream())).startsWith("HTTP/1.1 404"))
            }
        }
    }

    @Test
    fun headReturnsHeadersWithoutBody() {
        withServer { port, _ ->
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5000
                send(socket, "HEAD /live.ts HTTP/1.1\r\nHost: test\r\n\r\n")
                val input = BufferedInputStream(socket.getInputStream())
                val headers = readHeaders(input)
                assertTrue(headers.startsWith("HTTP/1.1 200"))
                assertTrue(headers.contains("Content-Type: video/mp2t"))
                assertEquals(-1, input.read())
            }
        }
    }

    @Test
    fun postReturns405() {
        withServer { port, _ ->
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5000
                send(socket, "POST /live.ts HTTP/1.1\r\nHost: test\r\n\r\n")
                assertTrue(readHeaders(BufferedInputStream(socket.getInputStream())).startsWith("HTTP/1.1 405"))
            }
        }
    }

    private fun withServer(block: (port: Int, live: LiveStream) -> Unit) {
        val live = LiveStream()
        val server = LiveHttpServer(live)
        val port = server.start()
        try {
            block(port, live)
        } finally {
            server.stop()
        }
    }

    private fun send(socket: Socket, request: String) {
        socket.getOutputStream().apply {
            write(request.toByteArray())
            flush()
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
