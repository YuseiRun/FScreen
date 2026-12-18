package org.fscreen.cast

import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Fan-out point between the muxer and the HTTP client (Kodi). Writes are
 * buffered so a slow client never blocks the encoder; on overflow the buffered
 * data is dropped and a fresh keyframe is requested.
 */
class LiveStream {
    private val queue = ArrayBlockingQueue<ByteArray>(QUEUE_CAPACITY)
    @Volatile private var output: OutputStream? = null
    private var writer: Thread? = null
    private val lock = Any()

    var onClientConnected: (() -> Unit)? = null
    var onOverflow: (() -> Unit)? = null
    var onClientDisconnected: (() -> Unit)? = null

    fun attach(stream: OutputStream, disconnect: () -> Unit) {
        synchronized(lock) {
            detachLocked()
            queue.clear()
            output = stream
            writer = Thread({ writeLoop(stream, disconnect) }, "fscreen-ts-writer").apply {
                isDaemon = true
                start()
            }
        }
        onClientConnected?.invoke()
    }

    fun write(bytes: ByteArray) {
        if (output == null) return
        if (!queue.offer(bytes)) {
            queue.clear()
            onOverflow?.invoke()
        }
    }

    fun detach() {
        synchronized(lock) { detachLocked() }
    }

    private fun detachLocked() {
        output = null
        writer?.interrupt()
        writer = null
        queue.clear()
    }

    private fun writeLoop(stream: OutputStream, disconnect: () -> Unit) {
        try {
            while (true) {
                val bytes = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                stream.write(bytes)
                stream.flush()
            }
        } catch (_: InterruptedException) {
            // stop requested
        } catch (_: Exception) {
            // client went away
        } finally {
            val wasCurrent = synchronized(lock) {
                if (output === stream) {
                    output = null
                    writer = null
                    true
                } else {
                    false
                }
            }
            runCatching { stream.close() }
            disconnect()
            if (wasCurrent) onClientDisconnected?.invoke()
        }
    }

    companion object {
        // Keep only ~1 second of video buffered. If the receiver falls behind,
        // dropping to the latest keyframe keeps the stream live instead of
        // growing an ever longer delay.
        private const val QUEUE_CAPACITY = 32
    }
}
