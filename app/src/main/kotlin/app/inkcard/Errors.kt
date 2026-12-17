package app.inkcard

import android.content.Context
import app.inkcard.ble.CardMismatchException
import app.inkcard.ble.PairingException
import app.inkcard.llm.LlmException
import app.inkcard.protocol.CardException
import app.inkcard.render.RenderTimeoutException

class MissingPermissionException(val permission: String) : Exception("missing permission $permission")
class NoCardException : Exception("no card added")
class NotConfiguredException(val chat: Boolean) : Exception("endpoint not configured")
class LocalNetworkDeniedException(val host: String) : Exception("local network permission denied for $host")
class NoHtmlException : Exception("reply contains no HTML")
class TruncatedException : Exception("reply truncated by max tokens")

/** User-facing, localized text for an error. Never includes API keys (LlmException already redacts them). */
fun Context.describe(e: Throwable): String = when (e) {
    is CardException.Timeout -> getString(R.string.err_card_timeout)
    is CardException.Busy -> getString(R.string.err_card_busy)
    is CardException.RefreshFailed -> getString(R.string.err_card_refresh, e.status)
    is CardException.Unsupported -> getString(R.string.err_card_unsupported)
    is CardException.LowBattery -> getString(R.string.err_card_battery, e.battery)
    is CardException.Disconnected -> getString(R.string.err_card_disconnected)
    is CardMismatchException -> getString(R.string.err_card_mismatch, e.actualWidth, e.actualHeight)
    is PairingException -> getString(R.string.err_pairing, e.message.orEmpty())
    is MissingPermissionException -> getString(R.string.err_permission)
    is NoCardException -> getString(R.string.err_no_card)
    is NotConfiguredException -> getString(R.string.err_not_configured)
    is LocalNetworkDeniedException -> getString(R.string.err_local_network, e.host)
    is NoHtmlException -> getString(R.string.err_no_html)
    is TruncatedException -> getString(R.string.err_truncated)
    is RenderTimeoutException -> getString(R.string.err_render_timeout)
    is LlmException.Api -> getString(R.string.err_api, e.status, e.serverMessage.take(300))
    is LlmException.Timeout -> getString(R.string.err_llm_timeout)
    is LlmException.CleartextBlocked -> getString(R.string.err_cleartext, e.host)
    is LlmException.TooLarge -> getString(R.string.err_too_large)
    is LlmException.UnsupportedEndpoint -> getString(R.string.err_endpoint)
    is LlmException.Network -> getString(R.string.err_network, e.message.orEmpty())
    is LlmException -> e.message.orEmpty()
    else -> e.message ?: e.javaClass.simpleName
}
