package app.inkcard.ble

import app.inkcard.protocol.CardException
import app.inkcard.protocol.Packetizer
import app.inkcard.protocol.hexToBytes
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

internal fun op(frame: ByteArray) = if (frame.size >= 2) frame[1].toInt() and 0xFF else -1

/** `ac 20 ca 00 <screen> <color> W H packetBytes battery|busy`. */
internal fun capability(w: Int = 528, h: Int = 792, color: Int = 4, battery: Int = 85, busy: Boolean = false) =
    byteArrayOf(
        0xAC.toByte(), 0x20, 0xCA.toByte(), 0, 4, color.toByte(),
        (w shr 8).toByte(), w.toByte(), (h shr 8).toByte(), h.toByte(), 0, 192.toByte(),
        (battery or if (busy) 0x80 else 0).toByte(),
    )

internal val INFO_REPLY = "acffca00112233445566496e6b436172640000".hexToBytes()

internal class FakeLink(
    override val address: String,
    private val behavior: (FakeLink, ByteArray) -> Unit,
) : OpenLink {
    override val notifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val connected = MutableStateFlow(true)
    val written = mutableListOf<ByteArray>()
    var closed = false

    fun reply(frame: ByteArray) = check(notifications.tryEmit(frame))

    override suspend fun write(frame: ByteArray) {
        if (!connected.value) throw CardException.Disconnected()
        written += frame
        behavior(this, frame)
    }

    override suspend fun close() {
        closed = true
        connected.value = false
    }

    fun packets() = written.count { op(it) == 0x02 }
}

/**
 * Scripted card. For connection number `n` (0-based), [cap] gives the capability reply and [onPacket] decides
 * what happens after the k-th image packet (1-based) of `total`.
 */
internal class FakeTransport(
    private val dataSize: Int = 1000,
    private val cap: (n: Int) -> ByteArray = { capability() },
    private val onPacket: (n: Int, link: FakeLink, k: Int, total: Int) -> Unit = { _, link, k, total ->
        if (k == total) link.reply("910200".hexToBytes())
    },
) : CardTransport {
    val links = mutableListOf<FakeLink>()
    var failOpen = false

    override suspend fun open(address: String): OpenLink {
        if (failOpen) throw CardException.Disconnected(RuntimeException("gatt 133"))
        val n = links.size
        val total = Packetizer.packetCount(dataSize, 192)
        var k = 0
        val link = FakeLink(address) { l, f ->
            when (op(f)) {
                0xFF -> l.reply(INFO_REPLY)
                0x20 -> l.reply(cap(n))
                0x2F -> l.reply("ac2fca00".hexToBytes())
                0x02 -> onPacket(n, l, ++k, total)
            }
        }
        links += link
        return link
    }
}
