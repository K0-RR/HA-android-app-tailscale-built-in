package io.homeassistant.companion.android.remoteaccess.tailscale

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import timber.log.Timber

/**
 * Serialises the device's network interfaces for the node.
 *
 * Go's `net.Interfaces` reads netlink, which Android denies to apps, so the node would otherwise
 * see no interfaces at all. One line per interface:
 *
 *     name index mtu up broadcast loopback pointToPoint multicast | addr/prefix ...
 */
internal object NetworkInterfaces {

    private const val DEFAULT_MTU = 1500

    fun describe(): String {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            ?: return ""
        val description = buildString {
            for (iface in interfaces) {
                val addresses = runCatching { iface.inetAddresses?.toList().orEmpty() }
                    .getOrDefault(emptyList())
                if (addresses.isEmpty()) continue
                val mtu = runCatching { iface.mtu }.getOrDefault(0)
                append(iface.name)
                    .append(' ').append(runCatching { iface.index }.getOrDefault(0))
                    .append(' ').append(if (mtu > 0) mtu else DEFAULT_MTU)
                    .append(' ').append(runCatching { iface.isUp }.getOrDefault(false))
                    .append(' ').append(addresses.any { it is Inet4Address && !it.isLoopbackAddress })
                    .append(' ').append(runCatching { iface.isLoopback }.getOrDefault(false))
                    .append(' ').append(false)
                    .append(' ').append(addresses.any { it is Inet6Address && it.isMulticastAddress })
                    .append(" |")
                for (address in addresses) {
                    // java.net hides the prefix length; the usual host sizes are enough for the
                    // node to pick a usable source address.
                    val bits = when (address) {
                        is Inet4Address -> 24
                        is Inet6Address -> 64
                        else -> continue
                    }
                    append(' ').append(address.hostAddress).append('/').append(bits)
                }
                append('\n')
            }
        }
        if (description.isEmpty()) Timber.i("No network interfaces to describe")
        return description
    }
}
