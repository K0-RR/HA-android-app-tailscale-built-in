package io.homeassistant.companion.android.remoteaccess

/**
 * A kind of userspace overlay network an [EmbeddedNode] can join.
 *
 * [displayName] is what the user sees when choosing a network. [dnsSuffixes] are the host name
 * endings that only resolve inside the network, so the app can route exactly those requests
 * through the node and leave LAN and internet traffic direct. Every provider also hands out
 * addresses in 100.64.0.0/10, which [proxy.RemoteAccessProxySelector] treats as its own.
 */
enum class RemoteAccessProvider(val displayName: String, val dnsSuffixes: List<String>) {
    TAILSCALE(displayName = "Tailscale", dnsSuffixes = listOf(".ts.net")),
    // NetBird peers reached by IP are covered by the 100.64.0.0/10 rule; the cloud suffix only
    // helps when MagicDNS is available.
    NETBIRD(displayName = "NetBird", dnsSuffixes = listOf(".netbird.cloud")),
}
