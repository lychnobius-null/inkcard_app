package app.inkcard.ble

import app.inkcard.protocol.CardException
import app.inkcard.protocol.Packetizer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@OptIn(ExperimentalCoroutinesApi::class)
class CardConnectionTest {
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"
    private val data = ByteArray(1000) { it.toByte() }
    private val total = Packetizer.packetCount(data.size, 192)

    private fun TestScope.connection(t: FakeTransport) = CardConnection(t, backgroundScope)

    @Test
    fun `connect queries, reuses the link and switching cards drops the old one`() = runTest {
        val t = FakeTransport()
        val c = connection(t)
        val snap = c.connect(a)
        assertEquals(528, snap.capability.width)
        assertEquals("InkCard", snap.info?.name)
        assertEquals(LinkState.Connected(a, snap), c.state.value)

        c.connect(a.lowercase())
        assertEquals(1, t.links.size)

        c.connect(b)
        assertEquals(2, t.links.size)
        assertTrue(t.links[0].closed)
        assertEquals(b, (c.state.value as LinkState.Connected).address)
    }

    @Test
    fun `upload sends every packet once`() = runTest {
        val t = FakeTransport()
        val progress = mutableListOf<Int>()
        connection(t).upload(a, 528, 792, data) { sent, _ -> progress += sent }
        assertEquals(1, t.links.size)
        assertEquals(total, t.links[0].packets())
        assertEquals((1..total).toList(), progress)
    }

    @Test
    fun `disconnect mid-transfer reconnects and resends the whole image once`() = runTest {
        val t = FakeTransport(onPacket = { n, link, k, total ->
            if (n == 0 && k == 3) link.connected.value = false
            if (n == 1 && k == total) link.reply(byteArrayOf(0x91.toByte(), 0x02, 0x00))
        })
        val c = connection(t)
        c.upload(a, 528, 792, data)
        assertEquals(2, t.links.size)
        assertTrue(t.links[0].closed)
        assertEquals(total, t.links[1].packets())
        assertInstanceOf(LinkState.Connected::class.java, c.state.value)
    }

    @Test
    fun `refresh timeout is retried once then reported`() = runTest {
        val t = FakeTransport(onPacket = { _, _, _, _ -> })
        val c = connection(t)
        val e = assertThrows<CardException.Timeout> { c.upload(a, 528, 792, data) }
        assertEquals(CardException.Step.REFRESH_RESULT, e.step)
        assertEquals(2, t.links.size)
        assertTrue(t.links.all { it.closed })
        assertEquals(LinkState.Failed(a, e), c.state.value)
    }

    @Test
    fun `refresh failure status is not retried and keeps the link`() = runTest {
        val t = FakeTransport(onPacket = { _, link, k, total ->
            if (k == total) link.reply(byteArrayOf(0x91.toByte(), 0x02, 0x03))
        })
        val c = connection(t)
        val e = assertThrows<CardException.RefreshFailed> { c.upload(a, 528, 792, data) }
        assertEquals(3, e.status)
        assertEquals(1, t.links.size)
        assertFalse(t.links[0].closed)
        assertInstanceOf(LinkState.Connected::class.java, c.state.value)
    }

    @Test
    fun `card refusals happen before any transfer`() = runTest {
        suspend fun refused(cap: ByteArray, w: Int = 528, h: Int = 792): Exception {
            val t = FakeTransport(cap = { cap })
            val e = assertThrows<Exception> { connection(t).upload(a, w, h, data) }
            assertTrue(t.links[0].written.none { op(it) == 0x2F || op(it) == 0x02 })
            assertFalse(t.links[0].closed)
            return e
        }
        assertInstanceOf(CardException.Busy::class.java, refused(capability(busy = true)))
        assertEquals(3, (refused(capability(battery = 3)) as CardException.LowBattery).battery)
        assertInstanceOf(CardException.Unsupported::class.java, refused(capability(color = 1)))
        assertInstanceOf(CardException.Unsupported::class.java, refused(capability(w = 640, h = 480)))
        val m = refused(capability(w = 300, h = 400)) as CardMismatchException
        assertEquals(300 to 400, m.actualWidth to m.actualHeight)
    }

    @Test
    fun `connection failure is reported in the state`() = runTest {
        val t = FakeTransport().apply { failOpen = true }
        val c = connection(t)
        val e = assertThrows<CardException.Disconnected> { c.connect(a) }
        assertEquals(LinkState.Failed(a, e), c.state.value)
    }

    @Test
    fun `cancelling an upload disconnects`() = runTest {
        val t = FakeTransport(onPacket = { _, _, _, _ -> })
        val c = connection(t)
        val job = launch { c.upload(a, 528, 792, data) }
        runCurrent()
        assertEquals(total, t.links[0].packets()) // now waiting for the refresh result
        job.cancel()
        advanceUntilIdle()
        assertTrue(t.links[0].closed)
        assertEquals(LinkState.Idle, c.state.value)
    }

    @Test
    fun `link loss while idle returns to Idle and the next call reconnects`() = runTest {
        val t = FakeTransport()
        val c = connection(t)
        c.connect(a)
        t.links[0].connected.value = false
        runCurrent()
        assertEquals(LinkState.Idle, c.state.value)
        c.connect(a)
        assertEquals(2, t.links.size)
    }

    @Test
    fun `explicit disconnect closes the link`() = runTest {
        val t = FakeTransport()
        val c = connection(t)
        c.connect(a)
        c.disconnect()
        assertTrue(t.links[0].closed)
        assertEquals(LinkState.Idle, c.state.value)
    }
}

class CompanionPairingTest {
    @Test
    fun `name filter matches the vendor app rule`() {
        listOf("XIAO_6C", "InkCard-01", "holyiot 3.68", "my iot tag", "AI充电宝").forEach {
            assertTrue(CompanionPairing.matchesName(it), it)
        }
        listOf(null, "", "Pixel Buds", "Mi Band").forEach { assertFalse(CompanionPairing.matchesName(it), "$it") }
    }

    @Test
    fun `custom regex pattern validation`() {
        assertTrue(CompanionPairing.isValidPattern(""))
        assertTrue(CompanionPairing.isValidPattern("(?i).*MY_CARD.*"))
        assertFalse(CompanionPairing.isValidPattern("[unclosed"))
    }

    @Test
    fun `custom service uuid parsing and validation`() {
        assertTrue(CompanionPairing.isValidUuid(""))
        assertEquals(CompanionPairing.SERVICE_UUID, CompanionPairing.parseUuid("dd0a"))
        assertEquals(CompanionPairing.SERVICE_UUID, CompanionPairing.parseUuid("0xDD0A"))
        assertEquals(CompanionPairing.SERVICE_UUID, CompanionPairing.parseUuid("0000dd0a-0000-1000-8000-00805f9b34fb"))
        assertFalse(CompanionPairing.isValidUuid("not-a-uuid"))
    }
}
