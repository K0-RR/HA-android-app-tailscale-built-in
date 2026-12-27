package io.homeassistant.companion.android.remoteaccess.tailscale

import io.homeassistant.companion.android.remoteaccess.EmbeddedNode
import io.homeassistant.companion.android.remoteaccess.RemoteAccessPeer
import io.homeassistant.companion.android.remoteaccess.RemoteAccessPeerWire
import io.homeassistant.companion.android.remoteaccess.RemoteAccessProvider
import io.homeassistant.companion.android.remoteaccess.RemoteAccessStatus
import io.homeassistant.companion.android.remoteaccess.RemoteAccessStatusWire
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import timber.log.Timber

/**
 * [EmbeddedNode] backed by the embedded Tailscale bridge (`libs/overlay.aar`).
 *
 * The bridge holds a single node per process, so this is a singleton and every method talks to
 * that one node through [Tailscale]. A failing call is logged and left to surface in [status],
 * which carries the bridge's own error, rather than thrown at the caller.
 */
@Singleton
internal class TailscaleNode @Inject constructor() : EmbeddedNode {

    override val provider = RemoteAccessProvider.TAILSCALE

    private val json = Json { ignoreUnknownKeys = true }

    override fun start(stateDir: String, hostname: String, authKey: String, interfaces: String) {
        ignoringFailure("Tailscale node failed to start") {
            Tailscale.start(stateDir, hostname, authKey, interfaces)
        }
    }

    override fun stop() {
        ignoringFailure("Tailscale node failed to stop") { Tailscale.stop() }
    }

    override fun logout() {
        ignoringFailure("Tailscale node failed to log out") { Tailscale.logout() }
    }

    override fun setInterfaces(interfaces: String) {
        ignoringFailure("Tailscale node rejected its interfaces") { Tailscale.setInterfaces(interfaces) }
    }

    override fun proxyAddress(): String = runCatching { Tailscale.proxyAddr() }.getOrDefault("")

    override fun proxyUsername(): String = runCatching { Tailscale.proxyUser() }.getOrDefault("")

    override fun proxyPassword(): String = runCatching { Tailscale.proxyPassword() }.getOrDefault("")

    override fun webViewProxyAddress(): String =
        runCatching { Tailscale.webViewProxyAddr() }.getOrDefault("")

    override fun status(): RemoteAccessStatus =
        json.decodeFromString(RemoteAccessStatusWire.serializer(), Tailscale.statusJSON()).toStatus()

    override fun peers(): List<RemoteAccessPeer> =
        json.decodeFromString(ListSerializer(RemoteAccessPeerWire.serializer()), Tailscale.peersJSON())
            .map { it.toPeer() }

    /**
     * Runs a bridge call that signals failure by throwing, and logs it instead of propagating it:
     * the same error also reaches [status], and the caller is the app lifecycle, not a request.
     */
    private inline fun ignoringFailure(message: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Timber.w(e, message)
        }
    }
}
