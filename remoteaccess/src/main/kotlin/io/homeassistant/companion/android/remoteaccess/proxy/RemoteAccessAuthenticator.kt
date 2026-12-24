package io.homeassistant.companion.android.remoteaccess.proxy

import java.net.Authenticator
import java.net.PasswordAuthentication

/**
 * Answers the SOCKS5 proxy's authentication challenge with the node's per-process credentials.
 *
 * Install it as the process default (`Authenticator.setDefault`). The credentials are only ever
 * used for the loopback proxy, which is the one place that asks for them.
 */
class RemoteAccessAuthenticator(
    private val localProxy: () -> LocalProxy?,
) : Authenticator() {

    override fun getPasswordAuthentication(): PasswordAuthentication? {
        if (requestorType != RequestorType.PROXY) return null
        val proxy = localProxy() ?: return null
        return PasswordAuthentication(proxy.username, proxy.password.toCharArray())
    }
}
