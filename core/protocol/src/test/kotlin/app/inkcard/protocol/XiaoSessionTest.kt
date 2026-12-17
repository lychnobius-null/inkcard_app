package app.inkcard.protocol

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Scripted card: [reply] maps each written frame to the frames the card sends back (possibly none). */
private class FakeLink(val reply: (ByteArray) -> List<ByteArray>) : CardLink {
    override val notifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    val written = mutableListOf<ByteArray>()

    override suspend fun write(frame: ByteArray) {
        written += frame
        reply(frame).forEach { check(notifications.tryEmit(it)) }
    }
}

private fun op(frame: ByteArray) = if (frame.size >= 2) frame[1].toInt() and 0xFF else -1

@OptIn(ExperimentalCoroutinesApi::class)
class XiaoSessionTest {

    private val capReply = "ac20ca0004040210031800c0d5".hexToBytes() // 528x792, 192 B, busy, 85 %
    private val infoReply = "acffca00112233445566496e6b436172640000".hexToBytes()

    @Test
    fun `query parses info and capability`() = runTest {
        val link = FakeLink {
            when (op(it)) {
                0xFF -> listOf(infoReply)
                0x20 -> listOf("deadbeef".hexToBytes(), capReply) // unrelated frame is skipped
                else -> emptyList()
            }
        }
        val snap = XiaoSession(link).query()
        assertEquals("11:22:33:44:55:66", snap.info?.mac)
        assertEquals("InkCard", snap.info?.name)
        with(snap.capability) {
            assertEquals(528, width)
            assertEquals(792, height)
            assertEquals(ColorType.SIX, colorType)
            assertEquals(192, packetContentBytes)
            assertEquals(85, battery)
            assertTrue(busy)
            assertTrue(format!!.isSupported)
        }
    }

    @Test
    fun `extended 42-byte device info parses chip type and software version`() {
        val raw = "acffca26000000000000ff00000000000001010000000000000000000000000000000000000000000000".hexToBytes()
        val info = XiaoReplies.parseDeviceInfo(raw)!!
        assertNull(info.mac)
        assertEquals(0xFF, info.chipType)
        assertEquals("V0.1.1", info.softwareVersion)
        assertNull(info.hardwareVersion)
        assertNull(info.productModel)
    }

    @Test
    fun `missing device info is tolerated`() = runTest {
        val link = FakeLink { if (op(it) == 0x20) listOf(capReply) else emptyList() }
        val snap = XiaoSession(link).query()
        assertNull(snap.info)
        assertEquals(5_000, currentTime)
    }

    @Test
    fun `missing capability times out`() = runTest {
        val e = assertThrows<CardException.Timeout> { XiaoSession(FakeLink { emptyList() }).query() }
        assertEquals(CardException.Step.CAPABILITY, e.step)
    }

    @Test
    fun `upload polls until ready then streams packets and reports progress`() = runTest {
        var polls = 0
        val data = ByteArray(1000) { it.toByte() }
        val total = Packetizer.packetCount(data.size, 192)
        var received = 0
        val link = FakeLink {
            when (op(it)) {
                0x2F -> listOf(byteArrayOf(0xAC.toByte(), 0x2F, 0xCA.toByte(), if (++polls < 3) 1 else 0))
                0x02 -> if (++received == total) listOf("910200".hexToBytes()) else emptyList()
                else -> emptyList()
            }
        }
        val progress = mutableListOf<Pair<Int, Int>>()
        XiaoSession(link).upload(data, 192) { s, t -> progress += s to t }
        assertEquals(3, polls)
        assertEquals(2_000, currentTime) // two 1 s retry delays
        assertEquals((1..total).map { it to total }, progress)
        val packets = link.written.filter { op(it) == 0x02 }
        assertEquals(total, packets.size)
        assertEquals(data.toList(), packets.flatMap { it.drop(4) })
        assertTrue(link.written.none { op(it) == 0x03 }, "six-color flow must not send AC 03 CA")
    }

    @Test
    fun `refresh result written before the last packet is still seen`() = runTest {
        val link = FakeLink {
            when (op(it)) {
                0x2F -> listOf("ac2fca00".hexToBytes())
                0x02 -> listOf("910200".hexToBytes()) // card answers immediately
                else -> emptyList()
            }
        }
        XiaoSession(link).upload(ByteArray(10), 192)
    }

    @Test
    fun `refresh failure carries status`() = runTest {
        val link = FakeLink {
            when (op(it)) {
                0x2F -> listOf("ac2fca00".hexToBytes())
                0x02 -> listOf("910207".hexToBytes())
                else -> emptyList()
            }
        }
        val e = assertThrows<CardException.RefreshFailed> { XiaoSession(link).upload(ByteArray(10), 192) }
        assertEquals(7, e.status)
    }

    @Test
    fun `card that stays busy times out on transfer ready`() = runTest {
        val link = FakeLink { if (op(it) == 0x2F) listOf("ac2fca01".hexToBytes()) else emptyList() }
        val e = assertThrows<CardException.Timeout> { XiaoSession(link).upload(ByteArray(10), 192) }
        assertEquals(CardException.Step.TRANSFER_READY, e.step)
        assertTrue(link.written.none { op(it) == 0x02 })
    }

    @Test
    fun `missing refresh result times out`() = runTest {
        val link = FakeLink { if (op(it) == 0x2F) listOf("ac2fca00".hexToBytes()) else emptyList() }
        val e = assertThrows<CardException.Timeout> { XiaoSession(link).upload(ByteArray(10), 192) }
        assertEquals(CardException.Step.REFRESH_RESULT, e.step)
        assertEquals(90_000, currentTime)
    }

    @Test
    fun `zero packet size in capability falls back to default`() {
        val cap = XiaoReplies.parseCapability("ac20ca000404012c0190000032".hexToBytes())!!
        assertEquals(300, cap.width)
        assertEquals(400, cap.height)
        assertEquals(Packetizer.DEFAULT_PACKET_CONTENT_BYTES, cap.packetContentBytes)
        assertEquals(50, cap.battery)
    }
}
