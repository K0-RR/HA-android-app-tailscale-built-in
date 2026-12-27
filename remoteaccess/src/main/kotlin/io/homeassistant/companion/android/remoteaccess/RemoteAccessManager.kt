package io.homeassistant.companion.android.remoteaccess

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import io.homeassistant.companion.android.remoteaccess.proxy.LocalProxy
import io.homeassistant.companion.android.remoteaccess.proxy.RemoteAccessAuthenticator
import io.homeassistant.companion.android.remoteaccess.proxy.RemoteAccessProxySelector
import java.io.File
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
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
 * Every call into a node blocks (it is a Go call), so they all run on [Dispatchers.IO] and the
 * UI only ever reads the flows and [localProxy]. The user picks one [RemoteAccessProvider]; only
 * its node ever runs.
 */
@Singleton
class RemoteAccessManager @Inject constructor(
    // Kotlin's Set is covariant, so without @JvmSuppressWildcards the generated Java signature
    // asks for Set<? extends EmbeddedNode>, which Dagger's multibinding does not provide.
    nodes: Set<@JvmSuppressWildcards EmbeddedNode>,
    @ApplicationContext private val context: Context,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val preferences: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val nodesByProvider: Map<RemoteAccessProvider, EmbeddedNode> = nodes.associateBy { it.provider }

    /** The networks this build can join, in a stable order for the chooser. */
    val providers: List<RemoteAccessProvider> = nodesByProvider.keys.sortedBy { it.ordinal }

    private val _provider = MutableStateFlow(
        RemoteAccessProvider.entries.firstOrNull { it.name == preferences.getString(KEY_PROVIDER, null) }
            ?.takeIf { it in nodesByProvider }
            ?: providers.first(),
    )

    /** The overlay network the user chose; the node for it is the one that runs. */
    val provider: StateFlow<RemoteAccessProvider> = _provider.asStateFlow()

    private val _status = MutableStateFlow(RemoteAccessStatus())
    val status: StateFlow<RemoteAccessStatus> = _status.asStateFlow()

    private val _webViewProxyAddress = MutableStateFlow<String?>(null)

    /** Loopback proxy for the WebView to route through, or null when remote access is off. */
    val webViewProxyAddress: StateFlow<String?> = _webViewProxyAddress.asStateFlow()

    /** The loopback proxies of the running node, or null while it is stopped. */
    @Volatile
    var localProxy: LocalProxy? = null
        private set

    private var pollJob: Job? = null

    private val _peers = MutableStateFlow<List<RemoteAccessPeer>>(emptyList())

    /** The devices the node can see. Empty until [refreshPeers] has run. */
    val peers: StateFlow<List<RemoteAccessPeer>> = _peers.asStateFlow()

    /**
     * A sign-in key to start the node with instead of the interactive flow. Kept in memory only:
     * it is a credential, and the node stores its own once it has signed in.
     */
    @Volatile
    private var authKey: String = ""

    init {
        // The app's own HTTP stacks resolve the JVM-wide ProxySelector (OkHttp defaults to it)
        // and answer the SOCKS challenge through the JVM-wide Authenticator. The selector reads
        // localProxy on every call, so installing it once is enough.
        ProxySelector.setDefault(RemoteAccessProxySelector({ localProxy }, { _provider.value.dnsSuffixes }))
        Authenticator.setDefault(RemoteAccessAuthenticator { localProxy })
        registerNetworkCallback()
    }

    private val _enabled = MutableStateFlow(preferences.getBoolean(KEY_ENABLED, false))

    /** Whether the user has asked for remote access; used to bring the node up on launch. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _hostname = MutableStateFlow(preferences.getString(KEY_HOSTNAME, "").orEmpty().trim())

    /** The device name to use on the overlay network, empty until the user names it. */
    val hostname: StateFlow<String> = _hostname.asStateFlow()

    /**
     * The name to use when the user has not set one: the name the phone shows for itself, reduced
     * to the single DNS label an overlay network needs, so the device is recognisable instead of
     * a name generated from the app process.
     */
    val defaultHostname: String by lazy {
        // "device_name" is what the user set in Android's settings. It needs API 25 and minSdk is
        // 24; on 24 the row is simply absent, so this falls through to the model.
        val deviceName = runCatching {
            Settings.Global.getString(context.contentResolver, "device_name")
        }.getOrNull().orEmpty().ifBlank { Build.MODEL }
        deviceName.lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(63)
            .ifBlank { "home-assistant" }
    }

    /** The name to start the node with: the one the user chose, else [defaultHostname]. */
    private fun nodeName(): String = _hostname.value.ifBlank { defaultHostname }

    private fun node(): EmbeddedNode = nodesByProvider.getValue(_provider.value)

    /**
     * Switches to another overlay network, stopping the node that was running. The new node
     * starts with the interactive flow (or its stored identity) so a key meant for the previous
     * network is never sent to the new one.
     */
    fun selectProvider(provider: RemoteAccessProvider) {
        if (provider == _provider.value || provider !in nodesByProvider) return
        val previous = node()
        val wasEnabled = _enabled.value
        stopPolling()
        localProxy = null
        _webViewProxyAddress.value = null
        _status.value = RemoteAccessStatus()
        _peers.value = emptyList()
        authKey = ""
        scope.launch { previous.stop() }
        preferences.edit().putString(KEY_PROVIDER, provider.name).apply()
        _provider.value = provider
        if (wasEnabled) connect(nodeName(), "")
    }

    /** Turns remote access on or off and remembers the choice across launches. */
    fun setEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabled.value = enabled
        if (enabled) connect(nodeName(), authKey) else disconnect()
    }

    /** Remembers the device name to use the next time the node starts. */
    fun setHostname(hostname: String) {
        val name = hostname.trim()
        preferences.edit().putString(KEY_HOSTNAME, name).apply()
        _hostname.value = name
    }

    /**
     * Signs in with [authKey] instead of the interactive flow, restarting the node when it is
     * already up so the key is actually the credential that gets used.
     */
    fun connectWithKey(authKey: String) {
        val key = authKey.trim()
        this.authKey = key
        if (key.isEmpty()) return
        stopPolling()
        val node = node()
        scope.launch {
            node.stop()
            node.start(stateDir().absolutePath, nodeName(), key, NetworkInterfaces.describe())
            updateProxy()
            startPolling()
        }
    }

    /** Brings the node up on launch when the user left remote access on. */
    fun autoConnect() {
        if (_enabled.value) connect(nodeName(), authKey)
    }

    /** Brings the node up. [authKey] may be empty for an interactive sign-in. */
    fun connect(hostname: String, authKey: String = "") {
        if (pollJob != null) return
        val node = node()
        scope.launch {
            node.start(
                stateDir().absolutePath,
                hostname.ifBlank { defaultHostname },
                authKey,
                NetworkInterfaces.describe(),
            )
            updateProxy()
        }
        startPolling()
    }

    private fun startPolling() {
        pollJob = scope.launch {
            while (isActive) {
                publishStatus()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun stateDir(): File = File(context.filesDir, STATE_DIR).apply { mkdirs() }

    /**
     * Reads the devices the node can see. Peers change slowly, so this is called when a screen
     * showing them appears rather than on every status poll.
     */
    fun refreshPeers() {
        if (pollJob == null) {
            _peers.value = emptyList()
            return
        }
        val node = node()
        scope.launch {
            _peers.value = runCatching { node.peers() }
                .getOrElse {
                    Timber.w(it, "Could not read the devices in the network")
                    emptyList()
                }
        }
    }

    /** Stops the node but keeps its state, so [connect] resumes without a new sign-in. */
    fun disconnect() {
        stopPolling()
        val node = node()
        scope.launch { node.stop() }
        localProxy = null
        _webViewProxyAddress.value = null
        _status.value = RemoteAccessStatus()
        _peers.value = emptyList()
    }

    /** Removes the device from the network. */
    fun logout() {
        stopPolling()
        val node = node()
        scope.launch { node.logout() }
        localProxy = null
        _webViewProxyAddress.value = null
        _status.value = RemoteAccessStatus()
        _peers.value = emptyList()
    }

    /** Re-reads the node state once, for example when the settings screen resumes. */
    fun refresh() {
        scope.launch { publishStatus() }
    }

    /** Re-reads the device's interfaces, for example after a Wi-Fi to cellular switch. */
    fun onNetworkChanged() {
        val node = node()
        scope.launch { node.setInterfaces(NetworkInterfaces.describe()) }
    }

    private fun registerNetworkCallback() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            connectivity.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onNetworkChanged()
                }

                override fun onLost(network: Network) {
                    onNetworkChanged()
                }
            })
        }.onFailure { Timber.w(it, "Could not watch the network for remote access") }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun publishStatus() {
        val snapshot = runCatching { node().status() }
            .getOrElse {
                Timber.w(it, "Could not read the node status")
                RemoteAccessStatus(state = RemoteAccessState.ERROR, error = it.message)
            }
        _status.value = snapshot
        updateProxy()
    }

    private fun updateProxy() {
        val node = node()
        val address = node.proxyAddress()
        val port = address.substringAfterLast(':', "").toIntOrNull()
        if (address.isEmpty() || port == null) {
            localProxy = null
            _webViewProxyAddress.value = null
            return
        }
        val webViewAddress = node.webViewProxyAddress()
        localProxy = LocalProxy(
            socks = Proxy(Proxy.Type.SOCKS, InetSocketAddress(address.substringBeforeLast(':'), port)),
            username = node.proxyUsername(),
            password = node.proxyPassword(),
            webViewAddress = webViewAddress,
        )
        _webViewProxyAddress.value = webViewAddress.takeIf { it.isNotEmpty() }
    }

    companion object {
        private const val PREFS_NAME = "remoteaccess"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_HOSTNAME = "hostname"
        private const val KEY_PROVIDER = "provider"
        private const val STATE_DIR = "remoteaccess"
        private const val POLL_INTERVAL_MS = 1_000L
    }
}
