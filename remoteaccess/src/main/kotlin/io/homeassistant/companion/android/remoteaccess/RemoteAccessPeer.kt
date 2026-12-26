package io.homeassistant.companion.android.remoteaccess

/**
 * Another device on the overlay network, as the node sees it.
 */
data class RemoteAccessPeer(
    /** The device's own name, which may be empty when it never set one. */
    val hostName: String,
    /** The name other devices resolve it by, or null when the network has no DNS names. */
    val dnsName: String?,
    /** Its address on the overlay network, or null while it has not been assigned one. */
    val address: String?,
    /** Whether it is currently reachable. */
    val online: Boolean,
    /** The operating system it reports, for example "android" or "linux". */
    val os: String?,
) {

    /** What to call it in a list: its name, falling back to the address it is reached at. */
    val displayName: String get() = hostName.ifEmpty { reachableName.orEmpty() }

    /** What another app on this device can reach it by, or null when it has neither name nor address. */
    val reachableName: String?
        get() = dnsName?.takeIf { it.isNotEmpty() } ?: address?.takeIf { it.isNotEmpty() }
}
