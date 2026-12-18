package org.fscreen.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun fingerprintIsUsedForStableIds() {
        assertEquals("fp:abc", Receiver.idFor("Living Room", "192.0.2.5", "abc"))
        assertEquals("name:Living Room", Receiver.idFor("Living Room", "192.0.2.5", null))
    }

    @Test
    fun decodeListRejectsMissingAndInvalidEntries() {
        assertTrue(Receiver.decodeList(null).isEmpty())
        assertTrue(Receiver.decodeList("").isEmpty())
        assertTrue(Receiver.decodeList("not json").isEmpty())
        assertTrue(Receiver.decodeList("""[{"name":"no address"}]""").isEmpty())
    }

    @Test
    fun encodeDecodeListKeepsOrderAndComputesMissingId() {
        val list = listOf(
            Receiver(id = "a", name = "A", address = "10.0.0.1"),
            Receiver(id = "b", name = "B", address = "10.0.0.2", customName = "Bee"),
        )
        val decoded = Receiver.decodeList(Receiver.encodeList(list))
        assertEquals(listOf("a", "b"), decoded.map { it.id })
        assertEquals("Bee", decoded[1].label)

        val raw = """[{"name":"Kitchen","address":"10.0.0.3"}]"""
        assertEquals(
            Receiver.idFor("Kitchen", "10.0.0.3", null),
            Receiver.decodeList(raw).single().id,
        )
    }

    @Test
    fun labelFallsBackToAddress() {
        val receiver = Receiver(id = "x", name = "", address = "10.0.0.9")
        assertEquals("10.0.0.9", receiver.label)
    }
}
