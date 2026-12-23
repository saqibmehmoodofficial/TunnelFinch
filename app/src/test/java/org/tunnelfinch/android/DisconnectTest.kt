package org.tunnelfinch.android

import android.content.Intent
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DisconnectTest {
    @Test fun stopInterruptsStalledProxyAndIgnoresObsoleteSession() {
        val controller = Robolectric.buildService(TunnelService::class.java).create()
        val service = controller.get()
        val app = service.application as TunnelFinchApp
        try {
            waitUntil { app.settings.value != null }
            java.nio.channels.ServerSocketChannel.open().use { proxy ->
                proxy.bind(java.net.InetSocketAddress("127.0.0.1", 0))
                proxy.configureBlocking(false)
                app.settings.value = Prefs().save(Profile(name = "Local", host = "127.0.0.1",
                    type = Protocol.HTTP, port = proxy.socket().localPort), true)
                service.onStartCommand(Intent(), 0, 1)
                // Pump Android's main looper during cold service and database startup.
                // Keep the shorter timeout below for the actual disconnect.
                var peer: java.net.Socket? = null
                waitUntil(2500) {
                    check(Connection.state.value.active) { "Proxy failed before request: ${Connection.state.value}" }
                    peer = proxy.accept()?.socket()
                    peer != null
                }
                checkNotNull(peer).use { remote ->
                    remote.soTimeout = 2000
                    assertTrue(remote.getInputStream().read() >= 0)
                    val session = Connection.state.value.session
                    service.onStartCommand(service.stopTunnelIntent("obsolete"), 0, 2)
                    assertEquals(Phase.STARTING, Connection.state.value.phase)
                    service.onStartCommand(service.stopTunnelIntent(session), 0, 3)
                    waitUntil { Connection.state.value.phase == Phase.OFF }
                    assertNull(Connection.state.value.error)
                    assertTrue(shadowOf(service).isForegroundStopped)
                    while (remote.getInputStream().read() != -1) { /* drain request */ }
                }
            }
        } finally {
            controller.destroy()
            Connection.state.value = Status()
        }
    }

    private fun waitUntil(attempts: Int = 400, condition: () -> Boolean) {
        val loop = shadowOf(Looper.getMainLooper())
        repeat(attempts) {
            loop.idle()
            if (condition()) return
            Thread.sleep(5)
        }
        fail("Timed out waiting for state change, last status ${Connection.state.value}")
    }

    @Test fun repeatedStopDuringStartupAlsoAllowsReconnect() {
        val controller = Robolectric.buildService(TunnelService::class.java).create()
        val service = controller.get()
        val app = service.application as TunnelFinchApp
        try {
            waitUntil { app.settings.value != null }
            app.settings.value = null
            repeat(2) { n ->
                service.onStartCommand(Intent(), 0, n*3+1)
                val session = Connection.state.value.session
                assertEquals(Phase.STARTING, Connection.state.value.phase)
                service.onStartCommand(Intent("STOP"), 0, n*3+2)
                service.onStartCommand(Intent("STOP"), 0, n*3+3)
                waitUntil { Connection.state.value.phase == Phase.OFF }
                assertNull(Connection.state.value.error)
                assertEquals(1, app.journal.events(session, "", "", 10).count { it.message == "Session ended" })
                assertTrue(shadowOf(service).isStoppedBySelf)
                assertTrue(shadowOf(service).isForegroundStopped)
            }
        } finally {
            controller.destroy()
            Connection.state.value = Status()
        }
    }
}
