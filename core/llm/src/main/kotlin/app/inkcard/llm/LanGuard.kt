package app.inkcard.llm

import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import okhttp3.Interceptor
import okhttp3.Response

/** Address ranges treated as "local network" (design §3.13). */
object LanAddress {

    fun isLan(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress) return true
        val b = addr.address
        return when (addr) {
            // 100.64.0.0/10 (CGNAT, Tailscale)
            is Inet4Address -> b[0].toInt() and 0xFF == 100 && b[1].toInt() and 0xC0 == 0x40
            // fc00::/7 unique local
            is Inet6Address -> b[0].toInt() and 0xFE == 0xFC
            else -> false
        }
    }

    fun isLoopback(addr: InetAddress): Boolean = addr.isLoopbackAddress

    /**
     * Resolves [host] and reports whether every address is local. Blocking (DNS); call off the main thread.
     * Unresolvable hosts are not local.
     */
    fun hostIsLan(host: String): Boolean {
        val all = try {
            InetAddress.getAllByName(host)
        } catch (_: IOException) {
            return false
        }
        return all.isNotEmpty() && all.all(::isLan)
    }
}

/** Thrown by [CleartextGuardInterceptor]; an [IOException] so OkHttp propagates it unchanged. */
class CleartextBlockedException(val host: String, val address: String?) :
    IOException("cleartext HTTP to $host (${address ?: "via proxy"}) is only allowed on the local network")

/**
 * Network interceptor: an `http://` request may only go out over a direct connection to a [LanAddress].
 * Runs after the connection is established and before any request byte is written, so neither the key
 * nor the prompt leaks in cleartext to the internet.
 */
class CleartextGuardInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.isHttps) {
            val route = chain.connection()?.route()
            val socket = route?.socketAddress
            val direct = route?.proxy?.type() == Proxy.Type.DIRECT
            val addr = socket?.address
            if (!direct || addr == null || !LanAddress.isLan(addr)) {
                throw CleartextBlockedException(request.url.host, addr?.hostAddress)
            }
        }
        return chain.proceed(request)
    }
}
