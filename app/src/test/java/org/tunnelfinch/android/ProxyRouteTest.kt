package org.tunnelfinch.android

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.DatagramSocket
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProxyRouteTest {
    private val manager = RuntimeEnvironment.getApplication().getSystemService(ConnectivityManager::class.java)
    private val events = mutableListOf<ProxyRoute.Result>()

    private fun setNetwork(vpn: Boolean) {
        val caps = ShadowNetworkCapabilities.newInstance()
        with(shadowOf(caps)) {
            addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            addTransportType(if (vpn) NetworkCapabilities.TRANSPORT_VPN else NetworkCapabilities.TRANSPORT_WIFI)
        }
        shadowOf(manager).setNetworkCapabilities(checkNotNull(manager.activeNetwork), caps)
    }

    @Test fun protectSucceedsWithoutFallback() {
        val route = ProxyRoute(manager, { error("unnecessary permission check") }, events::add)
        repeat(3) { assertTrue(route.apply({ true }) { fail("unexpected fallback") }) }
        assertEquals(listOf(ProxyRoute.Result.PROTECTED), events)
    }

    @Test fun rejectedProtectionBindsOnlyTheTwoProxySockets() {
        setNetwork(false)
        val route = ProxyRoute(manager, { true }, events::add)
        val network = shadowOf(checkNotNull(manager.activeNetwork))
        Transport.upstreamSocket().use { tcp ->
            assertTrue(route.apply({ false }) { it.bindSocket(tcp) })
            assertTrue(network.isSocketBound(tcp))
            assertFalse(tcp.isConnected)
        }
        DatagramSocket(0).use { udp ->
            assertTrue(route.apply({ false }) { it.bindSocket(udp) })
            assertTrue(network.isSocketBound(udp))
            assertFalse(udp.isConnected)
        }
        assertEquals(listOf(ProxyRoute.Result.NETWORK), events)
    }

    @Test fun permissionLossAndAnotherVpnDoNotAllowFallback() {
        setNetwork(false)
        var allowed = false
        val route = ProxyRoute(manager, { allowed }, events::add)
        assertFalse(route.apply({ false }) { fail("permission revoked") })
        allowed = true
        setNetwork(true)
        assertFalse(route.apply({ false }) { fail("must never route through a VPN") })
        assertEquals(listOf(ProxyRoute.Result.UNAVAILABLE), events)
    }

    @Test fun failedBindStopsTheRequestAndLaterConnectionsCanRecover() {
        setNetwork(false)
        val route = ProxyRoute(manager, { true }, events::add)
        assertFalse(route.apply({ false }) { throw IOException("network disappeared") })
        assertTrue(route.apply({ true }) { fail("unnecessary fallback") })
        assertEquals(listOf(ProxyRoute.Result.UNAVAILABLE, ProxyRoute.Result.PROTECTED), events)
    }
}
