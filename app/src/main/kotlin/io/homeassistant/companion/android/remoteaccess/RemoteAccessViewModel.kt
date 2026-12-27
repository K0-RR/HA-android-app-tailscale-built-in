package io.homeassistant.companion.android.remoteaccess

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

/**
 * Gives the remote access panel a lifecycle-scoped view of [RemoteAccessManager].
 *
 * Everything the panel shows lives in the manager, which is a singleton: the panel is shown from
 * settings and from onboarding, and the node keeps running while neither is on screen.
 */
@HiltViewModel
internal class RemoteAccessViewModel @Inject constructor(
    private val manager: RemoteAccessManager,
) : ViewModel() {

    /** The overlay network the user chose. */
    val provider: StateFlow<RemoteAccessProvider> = manager.provider

    /** The networks this build can join. */
    val providers: List<RemoteAccessProvider> = manager.providers

    /** Whether the user has asked for remote access. */
    val enabled: StateFlow<Boolean> = manager.enabled

    /** The device name on the overlay network. */
    val hostname: StateFlow<String> = manager.hostname

    /** The name the node uses when the user has not set one. */
    val defaultHostname: String = manager.defaultHostname

    /** The current node state. */
    val status: StateFlow<RemoteAccessStatus> = manager.status

    /** The devices the node can see. Empty until [refreshPeers] has run. */
    val peers: StateFlow<List<RemoteAccessPeer>> = manager.peers

    /** Switches to another overlay network. */
    fun selectProvider(provider: RemoteAccessProvider) = manager.selectProvider(provider)

    /** Turns remote access on or off, remembering the choice. */
    fun setEnabled(enabled: Boolean) = manager.setEnabled(enabled)

    /** Remembers the device name to use the next time the node starts. */
    fun setHostname(hostname: String) = manager.setHostname(hostname)

    /** Signs in with a key instead of the interactive flow, restarting the node if needed. */
    fun connectWithKey(authKey: String) = manager.connectWithKey(authKey)

    /** Reads the devices the node can see. */
    fun refreshPeers() = manager.refreshPeers()

    /** Removes this device from the overlay network. */
    fun logout() = manager.logout()
}
