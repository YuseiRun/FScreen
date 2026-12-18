package org.fscreen.fcast

import org.junit.Assert.assertTrue
import org.junit.Test

class FcastClientDefaultsTest {
    @Test
    fun defaultArgumentsAreUsable() {
        val client = object : FcastClient {
            override fun connect(timeoutMs: Int): Boolean = timeoutMs == 4000

            override fun play(container: String, url: String, title: String?): Boolean =
                container == "video/mp2t" && url == "http://receiver/live.ts" && title == null

            override fun close() = Unit
        }
        assertTrue(client.connect())
        assertTrue(client.play("video/mp2t", "http://receiver/live.ts"))
        client.close()
    }
}
