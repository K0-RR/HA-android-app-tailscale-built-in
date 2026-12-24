package io.homeassistant.companion.android.remoteaccess

/**
 * A kind of userspace overlay network an [EmbeddedNode] can join.
 *
 * [dnsSuffixes] are the host name endings that only resolve inside the network, so the app can
 * route exactly those requests through the node and leave LAN and internet traffic direct.
 */
enum class RemoteAccessProvider(val dnsSuffixes: List<String>) {
    TAILSCALE(listOf(".ts.net")),
}
