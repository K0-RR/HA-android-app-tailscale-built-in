package io.homeassistant.companion.android.remoteaccess.proxy

import java.net.Proxy

/**
 * The loopback proxies of a running [io.homeassistant.companion.android.remoteaccess.EmbeddedNode].
 *
 * [socks] serves the app's own HTTP stacks, which can send the [username] and [password]
 * credentials. The WebView cannot, so it gets [webViewAddress] instead: a second, unauthenticated
 * proxy that exists only while the node runs and only listens on `127.0.0.1`.
 */
data class LocalProxy(
    val socks: Proxy,
    val username: String,
    val password: String,
    val webViewAddress: String,
)
