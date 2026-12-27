package io.homeassistant.companion.android.remoteaccess.proxy

import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * Routes the hosts that only exist inside the overlay network through the node's loopback SOCKS
 * proxy, and leaves everything else alone: LAN, loopback and internet requests stay direct, so
 * they keep working while the node is stopped and are not slowed down by the tunnel.
 *
 * Install it as the process default (`ProxySelector.setDefault`) so OkHttp and HttpURLConnection
 * pick it up without any change.
 */
class RemoteAccessProxySelector(
    private val localProxy: () -> LocalProxy?,
    private val dnsSuffixes: () -> List<String>,
) : ProxySelector() {

    override fun select(uri: URI): List<Proxy> {
        val proxy = localProxy() ?: return NO_PROXY
        val host = uri.host ?: return NO_PROXY
        return if (isTunnelled(host, dnsSuffixes())) listOf(proxy.socks) else NO_PROXY
    }

    override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit

    companion object {
        private val NO_PROXY = listOf(Proxy.NO_PROXY)

        /**
         * Whether [host] belongs to the network: it ends with one of [dnsSuffixes], or it is a
         * literal address in 100.64.0.0/10, the shared address space every overlay network hands
         * out. Addresses are matched too because MagicDNS does not exist for every provider.
         */
        fun isTunnelled(host: String, dnsSuffixes: List<String>): Boolean =
            isOverlayAddress(host) || dnsSuffixes.any { host.endsWith(it, ignoreCase = true) }

        private fun isOverlayAddress(host: String): Boolean {
            val octets = host.split('.')
            if (octets.size != 4) return false
            val numbers = octets.map { octet ->
                if (octet.isEmpty() || octet.length > 3 || !octet.all { it in '0'..'9' }) return false
                octet.toInt()
            }
            return numbers.none { it > 255 } && numbers[0] == 100 && numbers[1] in 64..127
        }
    }
}
