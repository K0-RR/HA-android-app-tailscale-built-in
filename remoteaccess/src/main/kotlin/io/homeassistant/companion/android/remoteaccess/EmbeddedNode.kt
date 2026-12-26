package io.homeassistant.companion.android.remoteaccess

/**
 * A userspace overlay-network node embedded in the app.
 *
 * The node runs entirely inside the app: it never creates a VPN interface and never takes the
 * system VPN slot. Traffic reaches the network through a loopback proxy the node owns, so the
 * app's own HTTP stacks, and its WebView, can be pointed at it without affecting anything else on
 * the device.
 *
 * Each provider ships its own implementation — Tailscale now, NetBird later — but the rest of the
 * app depends only on this contract.
 */
interface EmbeddedNode {

    /** The overlay network this node joins. */
    val provider: RemoteAccessProvider

    /**
     * Starts the node. Returns as soon as it begins starting, not when it is up: poll [status] for
     * progress and for the login URL. [authKey] may be empty when the device is already signed in
     * from a previous run, or when the user signs in interactively.
     */
    fun start(stateDir: String, hostname: String, authKey: String, interfaces: String)

    /** Stops the node but keeps its state, so the next [start] resumes without another sign-in. */
    fun stop()

    /** Removes the device from the network and stops the node. */
    fun logout()

    /**
     * Hands the device's network interfaces to the node and asks it to re-check the network now.
     * Android denies apps the netlink socket the node would otherwise use to find them itself.
     */
    fun setInterfaces(interfaces: String)

    /** Loopback SOCKS5 address (`host:port`) for the app's own HTTP stacks, or "" while stopped. */
    fun proxyAddress(): String

    /** Username for [proxyAddress]. */
    fun proxyUsername(): String

    /** Password for [proxyAddress]. */
    fun proxyPassword(): String

    /**
     * Loopback HTTP address (`host:port`) for the WebView, which cannot send proxy credentials, or
     * "" while stopped.
     */
    fun webViewProxyAddress(): String

    /** Reads the node state now. Blocking: call it off the main thread. */
    fun status(): RemoteAccessStatus

    /** Reads the devices the node can see now. Blocking: call it off the main thread. */
    fun peers(): List<RemoteAccessPeer>
}
