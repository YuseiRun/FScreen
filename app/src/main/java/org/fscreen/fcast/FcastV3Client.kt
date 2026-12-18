package org.fscreen.fcast

import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * FCast v3 (JSON) sender, as used by the Kodi FCast receiver add-on.
 *
 * The receiver plays whatever URL it is handed, so the app serves a live
 * MPEG-TS stream and sends its URL with a [play] message.
 */
class FcastV3Client(
    private val address: String,
    private val port: Int,
    private val listener: FcastListener,
) : FcastClient {

    private val writeLock = Any()
    private val closed = AtomicBoolean(false)
    @Volatile private var socket: Socket? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var running = false
    @Volatile private var peerVersion = 0
    private var reader: Thread? = null

    override fun connect(timeoutMs: Int): Boolean {
        return try {
            val s = Socket()
            s.connect(InetSocketAddress(InetAddress.getByName(address), port), timeoutMs)
            s.tcpNoDelay = true
            socket = s
            output = BufferedOutputStream(s.getOutputStream())
            running = true
            send(OP_VERSION, JSONObject().put("version", VERSION).toString())
            reader = thread(name = "fcast-v3-reader") { readLoop(s) }
            true
        } catch (e: Exception) {
            Log.w(TAG, "connect failed", e)
            close()
            false
        }
    }

    override fun play(container: String, url: String, title: String?): Boolean {
        val body = JSONObject().apply {
            put("container", container)
            put("url", url)
            put("time", 0.0)
            put("speed", 1.0)
            if (!title.isNullOrBlank()) {
                put("metadata", JSONObject().put("title", title))
            }
        }
        return send(OP_PLAY, body.toString())
    }

    fun stopPlayback(): Boolean = send(OP_STOP, null)

    override fun close() {
        running = false
        runCatching { socket?.close() }
        socket = null
        output = null
        reader?.interrupt()
        reader = null
    }

    private fun send(opcode: Int, body: String?): Boolean {
        val out = output ?: return false
        val bytes = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        return try {
            synchronized(writeLock) {
                writeIntLe(out, bytes.size + 1)
                out.write(opcode)
                if (bytes.isNotEmpty()) out.write(bytes)
                out.flush()
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "send failed", e)
            close()
            false
        }
    }

    private fun readLoop(s: Socket) {
        var reason: String? = null
        try {
            val input = DataInputStream(BufferedInputStream(s.getInputStream()))
            while (running) {
                val size = readIntLe(input) ?: break
                if (size <= 0 || size > MAX_PACKET) {
                    reason = "invalid packet size $size"
                    break
                }
                val opcode = input.read()
                if (opcode < 0) break
                val body = ByteArray(size - 1)
                input.readFully(body)
                handle(opcode, String(body, Charsets.UTF_8))
            }
        } catch (e: Exception) {
            if (running) reason = e.message ?: e.javaClass.simpleName
        } finally {
            close()
            if (closed.compareAndSet(false, true)) listener.onClosed(reason)
        }
    }

    private fun handle(opcode: Int, body: String) {
        when (opcode) {
            OP_VERSION -> {
                peerVersion = runCatching { JSONObject(body).optInt("version", 1) }.getOrDefault(1)
                listener.onReady(peerVersion)
            }
            OP_PING -> send(OP_PONG, null)
            OP_STOP -> listener.onRemoteStop()
            OP_PAUSE -> listener.onRemotePause()
            OP_RESUME -> listener.onRemoteResume()
            else -> Unit
        }
    }

    companion object {
        private const val TAG = "FcastV3Client"
        private const val VERSION = 3
        private const val MAX_PACKET = 1 shl 20

        const val OP_PLAY = 1
        const val OP_PAUSE = 2
        const val OP_RESUME = 3
        const val OP_STOP = 4
        const val OP_VERSION = 11
        const val OP_PING = 12
        const val OP_PONG = 13

        private fun writeIntLe(out: OutputStream, value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }

        private fun readIntLe(input: DataInputStream): Int? {
            val b0 = input.read()
            if (b0 < 0) return null
            val b1 = input.read()
            val b2 = input.read()
            val b3 = input.read()
            if (b1 < 0 || b2 < 0 || b3 < 0) return null
            return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }
    }
}
