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

    /** Sends every request from the app's WebViews through the node at [address] (`host:port`). */
    fun apply(webView: WebView, address: String) {
        ProxyController.getInstance().setProxyOverride(
            ProxyConfig.Builder().addProxyRule(SCHEME + address).build(),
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
