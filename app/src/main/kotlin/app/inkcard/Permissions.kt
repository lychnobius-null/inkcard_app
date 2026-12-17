package app.inkcard

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.inkcard.llm.Endpoints
import app.inkcard.llm.LanAddress
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Runtime permissions (design §5). Each is requested where it is first needed; these helpers only check. */
object Permissions {
    const val BLUETOOTH = Manifest.permission.BLUETOOTH_CONNECT
    const val NOTIFICATIONS = Manifest.permission.POST_NOTIFICATIONS

    /** Android 17 local network permission (§3.13). */
    const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    private const val LOCAL_NETWORK_SDK = 37

    fun granted(c: Context, permission: String): Boolean =
        c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun requireBluetooth(c: Context) {
        if (!granted(c, BLUETOOTH)) throw MissingPermissionException(BLUETOOTH)
    }

    val localNetworkApplies: Boolean get() = Build.VERSION.SDK_INT >= LOCAL_NETWORK_SDK

    /**
     * True when [url] points at a LAN host (other than loopback) and the permission is still missing.
     * Resolves DNS, so it runs on [Dispatchers.IO].
     */
    suspend fun needsLocalNetwork(c: Context, url: String): Boolean = withContext(Dispatchers.IO) {
        if (!localNetworkApplies || granted(c, LOCAL_NETWORK)) return@withContext false
        val host = Endpoints.parse(url)?.host ?: return@withContext false
        val addrs = runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList())
        addrs.isNotEmpty() && addrs.all(LanAddress::isLan) && !addrs.all(LanAddress::isLoopback)
    }

    suspend fun requireLocalNetwork(c: Context, url: String) {
        if (needsLocalNetwork(c, url)) throw LocalNetworkDeniedException(Endpoints.parse(url)?.host.orEmpty())
    }
}
