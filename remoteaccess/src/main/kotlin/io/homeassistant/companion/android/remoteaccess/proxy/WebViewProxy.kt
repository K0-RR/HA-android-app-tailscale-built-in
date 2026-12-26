package io.homeassistant.companion.android.remoteaccess.proxy

import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController

/**
 * Points the app's WebViews at the node's loopback HTTP proxy.
 *
 * A WebView cannot send proxy credentials, which is why the node serves a second, unauthenticated
 * proxy for it. Call [apply] when the node starts and [clear] when it stops.
 */
object WebViewProxy {

    private const val SCHEME = "http://"

    /**
     * Local destinations stay direct. The node dials every request it is handed, so a LAN address
     * reaching it would have to be resolved by the node instead of the phone and would fail —
     * which would break the app at home, where the server is on the local network.
     */
    private val LOCAL_RULES = listOf(
        "localhost",
        "127.0.0.1",
        "[::1]",
        "*.local",
        "10.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "169.254.0.0/16",
    )

    /** Sends the app's WebViews through the node at [address] (`host:port`), local hosts excepted. */
    fun apply(webView: WebView, address: String) {
        val config = ProxyConfig.Builder()
            .addProxyRule(SCHEME + address)
            .bypassSimpleHostnames()
        LOCAL_RULES.forEach { config.addBypassRule(it) }
        ProxyController.getInstance().setProxyOverride(
            config.build(),
            ContextCompat.getMainExecutor(webView.context),
        ) {}
    }

    /** Stops routing the app's WebViews through the node. */
    fun clear(webView: WebView) {
        ProxyController.getInstance().clearProxyOverride(
            ContextCompat.getMainExecutor(webView.context),
        ) {}
    }
}
