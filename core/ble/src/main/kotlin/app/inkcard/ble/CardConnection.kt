package app.inkcard.ble

import app.inkcard.protocol.CardException
import app.inkcard.protocol.CardSnapshot
import app.inkcard.protocol.Capability
import app.inkcard.protocol.SessionTimeouts
import app.inkcard.protocol.XiaoSession
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface LinkState {
    data object Idle : LinkState
    data class Connecting(val address: String) : LinkState
    data class Connected(val address: String, val snapshot: CardSnapshot) : LinkState
    data class Failed(val address: String, val error: Throwable) : LinkState
}

/** [minBattery]: uploads below this percentage are refused. [retries]: full resends after a link failure. */
data class UploadPolicy(val minBattery: Int = 5, val retries: Int = 1)

/**
 * The single connection to the current card (design §3.1, §4.2). Operations are serialized; connecting to another
 * card drops the old link first. Cancelling an operation disconnects.
 */
class CardConnection(
    private val transport: CardTransport,
    private val scope: CoroutineScope,
    private val timeouts: SessionTimeouts = SessionTimeouts(),
    private val policy: UploadPolicy = UploadPolicy(),
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    val state: StateFlow<LinkState> = _state.asStateFlow()

    private var link: OpenLink? = null
    private var watcher: Job? = null

    /** Connects to [address] if needed and queries device info and capability. */
    suspend fun connect(address: String): CardSnapshot = mutex.withLock {
        guarded(address) { query(address).second }
    }

    suspend fun disconnect() = mutex.withLock {
        withContext(NonCancellable) { dropLink() }
        _state.value = LinkState.Idle
    }

    /**
     * Connects, queries, checks the card against the [width]×[height] image, then sends [data]. After a write
     * failure, disconnect or timeout, reconnects and resends the whole image up to [UploadPolicy.retries] times.
     */
    suspend fun upload(
        address: String,
        width: Int,
        height: Int,
        data: ByteArray,
        onProgress: (sent: Int, total: Int) -> Unit = { _, _ -> },
    ): CardSnapshot = mutex.withLock {
        guarded(address) { uploadWithRetry(address, width, height, data, onProgress) }
    }

    private suspend fun uploadWithRetry(
        address: String,
        width: Int,
        height: Int,
        data: ByteArray,
        onProgress: (Int, Int) -> Unit,
    ): CardSnapshot {
        var attempt = 0
        while (true) {
            val (l, snap) = query(address)
            val cap = snap.capability
            validate(cap, width, height)
            try {
                alive(l) { XiaoSession(l, timeouts).upload(data, cap.packetContentBytes, onProgress) }
                return snap
            } catch (e: Exception) {
                if (e is CancellationException || !isLinkError(e) || attempt >= policy.retries) throw e
                attempt++
                withContext(NonCancellable) { dropLink() }
            }
        }
    }

    private fun validate(cap: Capability, width: Int, height: Int) {
        if (cap.format?.isSupported != true) throw CardException.Unsupported(cap)
        if (cap.width != width || cap.height != height) {
            throw CardMismatchException(width, height, cap.width, cap.height)
        }
        if (cap.busy) throw CardException.Busy()
        if (cap.battery < policy.minBattery) throw CardException.LowBattery(cap.battery)
    }

    private suspend fun query(address: String): Pair<OpenLink, CardSnapshot> {
        val l = ensureLink(address)
        val snap = alive(l) { XiaoSession(l, timeouts).query() }
        _state.value = LinkState.Connected(l.address, snap)
        return l to snap
    }

    private suspend fun ensureLink(address: String): OpenLink {
        link?.let { if (it.address.equals(address, ignoreCase = true) && it.connected.value) return it }
        withContext(NonCancellable) { dropLink() }
        _state.value = LinkState.Connecting(address)
        val l = transport.open(address)
        link = l
        watcher = scope.launch {
            l.connected.first { !it }
            _state.update { if (it is LinkState.Connected && link === l) LinkState.Idle else it }
        }
        return l
    }

    /** Runs [block], failing fast with [CardException.Disconnected] if the link drops meanwhile. */
    private suspend fun <T> alive(l: OpenLink, block: suspend () -> T): T = coroutineScope {
        val lost = launch {
            l.connected.first { !it }
            throw CardException.Disconnected()
        }
        try {
            block()
        } finally {
            lost.cancel()
        }
    }

    /** Link errors drop the connection; card-level refusals (busy, unsupported, low battery…) keep it. */
    private suspend fun <T> guarded(address: String, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        withContext(NonCancellable) { dropLink() }
        _state.value = LinkState.Idle
        throw e
    } catch (e: Exception) {
        if (isLinkError(e) || link == null) {
            withContext(NonCancellable) { dropLink() }
            _state.value = LinkState.Failed(address, e)
        }
        throw e
    }

    private fun isLinkError(e: Exception) =
        e is CardException.Disconnected || e is CardException.Timeout || e is IOException

    private suspend fun dropLink() {
        watcher?.cancel()
        watcher = null
        val l = link ?: return
        link = null
        try {
            l.close()
        } catch (_: Exception) {
        }
    }
}
