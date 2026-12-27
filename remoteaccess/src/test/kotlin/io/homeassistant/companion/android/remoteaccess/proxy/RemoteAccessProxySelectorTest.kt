package io.homeassistant.companion.android.remoteaccess.proxy

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RemoteAccessProxySelectorTest {

    private val suffixes = listOf(".ts.net")

    @Test
    fun `tunnels the network's own host names`() {
        assertTrue(RemoteAccessProxySelector.isTunnelled("nas.tail1a2b.ts.net", suffixes))
        assertTrue(RemoteAccessProxySelector.isTunnelled("NAS.Tail1a2b.TS.NET", suffixes))
    }

    @Test
    fun `leaves LAN and internet host names direct`() {
        assertFalse(RemoteAccessProxySelector.isTunnelled("homeassistant.local", suffixes))
        assertFalse(RemoteAccessProxySelector.isTunnelled("example.com", suffixes))
        assertFalse(RemoteAccessProxySelector.isTunnelled("ts.net.evil.example", suffixes))
    }

    @Test
    fun `tunnels the overlay address range both networks hand out`() {
        assertTrue(RemoteAccessProxySelector.isTunnelled("100.64.0.1", suffixes))
        assertTrue(RemoteAccessProxySelector.isTunnelled("100.127.255.254", suffixes))
    }

    @Test
    fun `leaves addresses outside the overlay range direct`() {
        assertFalse(RemoteAccessProxySelector.isTunnelled("100.128.0.1", suffixes))
        assertFalse(RemoteAccessProxySelector.isTunnelled("99.64.0.1", suffixes))
        assertFalse(RemoteAccessProxySelector.isTunnelled("192.168.1.1", suffixes))
        assertFalse(RemoteAccessProxySelector.isTunnelled("100.64.0.256", suffixes))
        assertFalse(RemoteAccessProxySelector.isTunnelled("100.64.0", suffixes))
    }
}
