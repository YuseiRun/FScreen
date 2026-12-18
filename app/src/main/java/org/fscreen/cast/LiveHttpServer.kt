package org.fscreen.cast

import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Tiny HTTP server that publishes [LiveStream] as an endless MPEG-TS stream.
 */
class LiveHttpServer(private val stream: LiveStream) {
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    @Volatile private var running = false

    var port: Int = 0
        private set

    fun start(): Int {
        val socket = ServerSocket(0)
        serverSocket = socket
        port = socket.localPort
        running = true
        acceptThread = thread(name = "fscreen-http") {
            while (running) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                thread(name = "fscreen-http-client") { handle(client) }
            }
        }
        return port
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
        stream.detach()
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 10_000
            val input = BufferedInputStream(socket.getInputStream())
            val requestLine = readLine(input) ?: return
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
            }
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0) ?: ""
            val path = parts.getOrNull(1)?.substringBefore('?') ?: ""
            val output = BufferedOutputStream(socket.getOutputStream())

            if (path != STREAM_PATH) {
                output.write(
                    "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        .toByteArray()
                )
                output.flush()
                socket.close()
                return
            }

            if (method == "HEAD") {
                output.write(headers(withBody = false).toByteArray())
                output.flush()
                socket.close()
                return
            }

            if (method != "GET") {
                output.write(
                    "HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        .toByteArray()
                )
                output.flush()
                socket.close()
                return
            }

            output.write(headers(withBody = true).toByteArray())
            output.flush()
            stream.attach(output) {
                runCatching { socket.close() }
                Log.i(TAG, "Stream client disconnected")
            }
            Log.i(TAG, "Stream client connected")
        } catch (e: Exception) {
            Log.w(TAG, "HTTP client failed", e)
            runCatching { socket.close() }
        }
    }

    private fun headers(withBody: Boolean): String = buildString {
        append("HTTP/1.1 200 OK\r\n")
        append("Content-Type: video/mp2t\r\n")
        append("Cache-Control: no-cache, no-store\r\n")
        append("Access-Control-Allow-Origin: *\r\n")
        append("Connection: close\r\n")
        if (!withBody) append("Content-Length: 0\r\n")
        append("\r\n")
    }

    private fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (builder.isEmpty()) null else builder.toString()
            if (b == '\n'.code) return builder.toString().trimEnd('\r')
            builder.append(b.toChar())
        }
    }

    companion object {
        private const val TAG = "LiveHttpServer"
        const val STREAM_PATH = "/live.ts"
    }
}
