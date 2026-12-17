package app.inkcard.ble

import app.inkcard.protocol.CardLink
import kotlinx.coroutines.flow.StateFlow

/** A connected, initialized link (services found, notifications on). Closed links stay closed. */
interface OpenLink : CardLink {
    val address: String

    /** False once the link is lost or closed. */
    val connected: StateFlow<Boolean>

    suspend fun close()
}

/** Opens links to cards by MAC address. The Nordic implementation is [NordicTransport]. */
fun interface CardTransport {
    /** Connects and initializes; throws [app.inkcard.protocol.CardException.Disconnected] on failure. */
    suspend fun open(address: String): OpenLink
}

/** The card answered with a different size than the image was prepared for. */
class CardMismatchException(val expectedWidth: Int, val expectedHeight: Int, val actualWidth: Int, val actualHeight: Int) :
    Exception("image is ${expectedWidth}x$expectedHeight but card is ${actualWidth}x$actualHeight")
