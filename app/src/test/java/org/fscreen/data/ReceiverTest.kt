package org.fscreen.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiverTest {
    @Test
    fun customNameRoundTripsAndKeepsStableId() {
        val receiver = Receiver(
            id = "name:Kodi - box",
            name = "Kodi - box",
            address = "192.0.2.5",
            protocol = 3,
            customName = "Living Room",
        )
        val decoded = Receiver.fromJson(receiver.toJson())!!
        assertEquals("Living Room", decoded.label)
        assertEquals(receiver.id, decoded.id)
        assertEquals("192.0.2.5", decoded.address)
    }

    @Test
    fun blankCustomNameFallsBackToReceiverName() {
        val receiver = Receiver(
            id = "name:Kodi - box",
            name = "Kodi - box",
            address = "192.0.2.5",
            customName = "   ",
        )
        assertEquals("Kodi - box", receiver.label)
        assertNull(Receiver.fromJson(receiver.toJson())!!.customName)
    }
}
