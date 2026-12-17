package app.inkcard.protocol

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Transport to one connected card. Implementations: the Nordic BLE manager in :core:ble, and fakes in tests.
 * [notifications] must be hot: frames that arrive while nobody collects are dropped.
 */
interface CardLink {
    val notifications: Flow<ByteArray>

    /** Writes one frame to the NUS RX characteristic and suspends until the stack accepts it. */
    suspend fun write(frame: ByteArray)
}

sealed class CardException(message: String) : Exception(message) {
    class Timeout(val step: Step) : CardException("timeout waiting for $step")
    class Busy : CardException("card is busy")
    class RefreshFailed(val status: Int) : CardException("refresh failed, status $status")
    class Unsupported(val capability: Capability) :
        CardException("unsupported card ${capability.width}x${capability.height} colorType ${capability.colorTypeCode}")
    class LowBattery(val battery: Int) : CardException("battery too low: $battery%")
    class Disconnected(cause: Throwable? = null) : CardException("card disconnected") {
        init { cause?.let { initCause(it) } }
    }

    enum class Step { DEVICE_INFO, CAPABILITY, TRANSFER_READY, REFRESH_RESULT }
}

data class SessionTimeouts(
    val replyMs: Long = 5_000,
    val transferReadyTotalMs: Long = 15_000,
    val transferReadyRetryMs: Long = 1_000,
    val refreshResultMs: Long = 90_000,
)

data class CardSnapshot(val info: DeviceInfo?, val capability: Capability)

/** Xiao six-color command/response logic on top of a [CardLink]. Stateless apart from the link. */
class XiaoSession(
    private val link: CardLink,
    private val timeouts: SessionTimeouts = SessionTimeouts(),
) {

    /** `AC FF CA` (optional, tolerated if unanswered) then `AC 20 CA 04 00 00 00 00`. */
    suspend fun query(): CardSnapshot {
        val info = try {
            request(XiaoCommands.DEVICE_INFO, CardException.Step.DEVICE_INFO) { XiaoReplies.parseDeviceInfo(it) }
        } catch (_: CardException.Timeout) {
            null
        }
        val cap = request(XiaoCommands.capability(), CardException.Step.CAPABILITY) { XiaoReplies.parseCapability(it) }
        return CardSnapshot(info, cap)
    }

    /**
     * Sends an encoded image: poll `AC 2F CA` until ready, write all `AC 02` packets, then wait for `91 02 <st>`.
     * No `AC 03 CA` end frame: that is only for three-color devices.
     */
    suspend fun upload(
        data: ByteArray,
        packetContentBytes: Int,
        onProgress: (sent: Int, total: Int) -> Unit = { _, _ -> },
    ) {
        awaitTransferReady()
        val packets = Packetizer.build(data, packetContentBytes)
        coroutineScope {
            // Subscribe before the last packet goes out so a fast reply is not missed.
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                link.notifications.mapNotNull { XiaoReplies.parseRefreshResult(it) }.first()
            }
            packets.forEachIndexed { i, p ->
                link.write(p)
                onProgress(i + 1, packets.size)
            }
            val status = withTimeoutOrNull(timeouts.refreshResultMs) { result.await() }
            if (status == null) {
                result.cancel()
                throw CardException.Timeout(CardException.Step.REFRESH_RESULT)
            }
            if (status != 0) throw CardException.RefreshFailed(status)
        }
    }

    private suspend fun awaitTransferReady() {
        val ready = withTimeoutOrNull(timeouts.transferReadyTotalMs) {
            do {
                val status = try {
                    request(XiaoCommands.TRANSFER_READY, CardException.Step.TRANSFER_READY) {
                        XiaoReplies.parseTransferReady(it)
                    }
                } catch (_: CardException.Timeout) {
                    null
                }
                if (status != 0) delay(timeouts.transferReadyRetryMs)
            } while (status != 0)
            true
        }
        if (ready == null) throw CardException.Timeout(CardException.Step.TRANSFER_READY)
    }

    private suspend fun <T : Any> request(
        frame: ByteArray,
        step: CardException.Step,
        parse: (ByteArray) -> T?,
    ): T = coroutineScope {
        val reply = async(start = CoroutineStart.UNDISPATCHED) {
            link.notifications.mapNotNull(parse).first()
        }
        link.write(frame)
        try {
            withTimeout(timeouts.replyMs) { reply.await() }
        } catch (e: TimeoutCancellationException) {
            reply.cancel()
            currentCoroutineContext().ensureActive() // an outer timeout or cancellation wins
            throw CardException.Timeout(step)
        }
    }
}
