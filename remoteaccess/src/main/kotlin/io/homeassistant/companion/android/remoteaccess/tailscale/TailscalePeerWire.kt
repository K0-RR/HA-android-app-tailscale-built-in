package io.homeassistant.companion.android.remoteaccess.tailscale

import io.homeassistant.companion.android.remoteaccess.RemoteAccessPeer
import kotlinx.serialization.Serializable

/** One entry of the JSON array the bridge's `peersJSON` returns. */
@Serializable
internal data class TailscalePeerWire(
    val hostName: String = "",
    val dnsName: String? = null,
    val ip: String? = null,
    val online: Boolean = false,
    val os: String? = null,
) {

    fun toPeer(): RemoteAccessPeer = RemoteAccessPeer(
        hostName = hostName,
        dnsName = dnsName?.takeIf { it.isNotEmpty() },
        address = ip?.takeIf { it.isNotEmpty() },
        online = online,
        os = os?.takeIf { it.isNotEmpty() },
    )
}
