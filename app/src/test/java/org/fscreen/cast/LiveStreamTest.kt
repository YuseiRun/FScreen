package org.fscreen.cast

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LiveStreamTest {
    @Test
    fun deliversBytesToAttachedClient() {
        val stream = LiveStream()
        val connected = CountDownLatch(1)
        stream.onClientConnected = { connected.countDown() }
        val received = ByteArrayOutputStream()
        stream.attach(received, {})
        assertTrue(connected.await(2, TimeUnit.SECONDS))

        stream.write(byteArrayOf(1, 2, 3))
        waitUntil { received.size() == 3 }
        assertArrayEquals(byteArrayOf(1, 2, 3), received.toByteArray())
        stream.detach()
    }

    @Test
    fun overflowRequestsKeyFrame() {
        val stream = LiveStream()
        val gate = CountDownLatch(1)
        val blocking = object : OutputStream() {
            override fun write(b: Int) {
                gate.await()
            }
        }
        val overflows = AtomicInteger()
        stream.onOverflow = { overflows.incrementAndGet() }
        stream.attach(blocking, {})

        repeat(600) { stream.write(ByteArray(1)) }
        assertTrue(overflows.get() > 0)
        gate.countDown()
        stream.detach()
    }

    @Test
    fun abruptClientFailureNotifiesDisconnect() {
        val stream = LiveStream()
        val disconnected = CountDownLatch(1)
        stream.onClientDisconnected = { disconnected.countDown() }
        val failing = object : OutputStream() {
            override fun write(b: Int) {
                throw IOException("boom")
            }
        }
        stream.attach(failing, {})
        stream.write(ByteArray(16))
        assertTrue(disconnected.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun replacingClientDoesNotReportDisconnect() {
        val stream = LiveStream()
        val disconnects = AtomicInteger()
        stream.onClientDisconnected = { disconnects.incrementAndGet() }
        val first = ByteArrayOutputStream()
        stream.attach(first, {})
        stream.attach(ByteArrayOutputStream(), {})
        Thread.sleep(200)
        assertEquals(0, disconnects.get())
        stream.detach()
    }

    @Test
    fun writeWithoutClientIsIgnored() {
        val stream = LiveStream()
        stream.write(byteArrayOf(1)) // must not throw
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 2000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(20)
        }
    }
}
