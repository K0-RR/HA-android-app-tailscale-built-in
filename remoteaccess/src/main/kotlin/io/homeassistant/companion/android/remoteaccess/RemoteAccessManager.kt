package io.homeassistant.companion.android.remoteaccess

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.homeassistant.companion.android.remoteaccess.proxy.LocalProxy
import io.homeassistant.companion.android.remoteaccess.tailscale.NetworkInterfaces
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Owns the [EmbeddedNode]'s lifecycle and exposes its state to the UI.
 *
 * Every call into the node blocks (it is a Go call), so they all run on [Dispatchers.IO] and the
 * UI only ever reads [status] and [localProxy].
 */
@Singleton
class RemoteAccessManager @Inject constructor(
    private val node: EmbeddedNode,
    @ApplicationContext private val context: Context,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(RemoteAccessStatus())
    val status: StateFlow<RemoteAccessStatus> = _status.asStateFlow()

    /** The overlay network the node joins, for the UI to show. */
    val provider: RemoteAccessProvider = node.provider

    /** The loopback proxies of the running node, or null while it is stopped. */
    @Volatile
    var localProxy: LocalProxy? = null
        private set

    private var pollJob: Job? = null

    /** Brings the node up. [authKey] may be empty for an interactive sign-in. */
    fun connect(hostname: String, authKey: String = "") {
        if (pollJob != null) return
        val stateDir = File(context.filesDir, STATE_DIR).apply { mkdirs() }
        scope.launch {
            node.start(stateDir.absolutePath, hostname, authKey, NetworkInterfaces.describe())
            updateProxy()
        }
        pollJob = scope.launch {
            while (isActive) {
                publishStatus()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    /** Stops the node but keeps its state, so [connect] resumes without a new sign-in. */
    fun disconnect() {
        stopPolling()
        scope.launch { node.stop() }
        localProxy = null
        _status.value = RemoteAccessStatus()
    }

    /** Removes the device from the network. */
    fun logout() {
        stopPolling()
        scope.launch { node.logout() }
        localProxy = null
        _status.value = RemoteAccessStatus()
    }

    /** Re-reads the node state once, for example when the settings screen resumes. */
    fun refresh() {
        scope.launch { publishStatus() }
    }

    /** Re-reads the device's interfaces, for example after a Wi-Fi to cellular switch. */
    fun onNetworkChanged() {
        scope.launch { node.setInterfaces(NetworkInterfaces.describe()) }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun publishStatus() {
        val snapshot = runCatching { node.status() }
            .getOrElse {
                Timber.w(it, "Could not read the node status")
                RemoteAccessStatus(state = RemoteAccessState.ERROR, error = it.message)
            }
        _status.value = snapshot
        updateProxy()
    }

    private fun updateProxy() {
        val address = node.proxyAddress()
        val port = address.substringAfterLast(':', "").toIntOrNull()
        if (address.isEmpty() || port == null) {
            localProxy = null
            return
        }
        localProxy = LocalProxy(
            socks = Proxy(Proxy.Type.SOCKS, InetSocketAddress(address.substringBeforeLast(':'), port)),
            username = node.proxyUsername(),
            password = node.proxyPassword(),
            webViewAddress = node.webViewProxyAddress(),
        )
    }

    companion object {
        private const val STATE_DIR = "remoteaccess"
        private const val POLL_INTERVAL_MS = 1_000L
    }
}
