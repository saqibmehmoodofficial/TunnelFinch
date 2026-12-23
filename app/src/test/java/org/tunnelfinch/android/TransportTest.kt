package org.tunnelfinch.android

import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class TransportTest {
    private val base = Profile(name = "Proxy", type = Protocol.HTTP, host = "127.0.0.1", user = "user", password = "pass")

    private fun server(serve: (Socket) -> Unit, test: (Profile) -> Unit) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { listener ->
            listener.soTimeout = 5000
            val job = CompletableFuture.runAsync {
                listener.accept().use { it.soTimeout = 5000; serve(it) }
            }
            test(base.copy(port = listener.localPort))
            job.get(6, TimeUnit.SECONDS)
        }
    }

    @Test fun validatesProfiles() {
        assertNull(base.error())
        assertNull(base.copy(host = "2001:db8::1").error())
        assertNotNull(base.copy(port = 0).error())
        assertNotNull(base.copy(host = "host\r\nHeader").error())
        assertNotNull(base.copy(host = "256.1.0.0").error())
        assertNotNull(base.copy(password = "").error())
        assertNotNull(base.copy(host = "https://host/").error())
        assertNotNull(base.copy(user = "user:name").error())
    }

    @Test fun defaultSurvivesEditingAndRemoval() {
        val other = Profile(name = "Backup", host = "backup.example")
        val prefs = Prefs().save(base, false).save(other, true)
        assertEquals(other, prefs.current)
        assertEquals(2, prefs.save(base.copy(name = "New"), false).profiles.size)
        assertEquals(base, prefs.remove(other).current)
        assertNull(prefs.remove(other).remove(base).current)
    }

    @Test fun authenticatedConnectPreservesEarlyBytes() = server({ s ->
        val reader = s.getInputStream().bufferedReader()
        assertEquals("CONNECT [::1]:443 HTTP/1.1", reader.readLine())
        assertEquals("Host: [::1]:443", reader.readLine())
        assertEquals("Proxy-Authorization: Basic dXNlcjpwYXNz", reader.readLine())
        assertEquals("", reader.readLine())
        s.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\nHello".toByteArray())
    }) { p ->
        Transport.open(p, "::1", 443).use {
            assertEquals("Hello", String(it.getInputStream().readNBytes(5)))
        }
    }

    @Test fun refusedAuthentication() = server({ s ->
        s.getInputStream().bufferedReader().readLine()
        s.getOutputStream().write("HTTP/1.1 407 Authentication required\r\n\r\n".toByteArray())
    }) { p ->
        assertThrows(ProxyFailure::class.java) { Transport.open(p, "example.com", 443) }
    }

    @Test fun rejectsPlaintextForHttps() = server({ s ->
        s.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray())
    }) { p ->
        assertThrows(java.io.IOException::class.java) { Transport.open(p.copy(type = Protocol.HTTPS), "example.com", 443) }
    }

    @Test fun socks5UsesRemoteDnsAndAuth() = server({ s ->
        val input = DataInputStream(s.getInputStream())
        val output = s.getOutputStream()
        assertArrayEquals(byteArrayOf(5, 1, 2), input.readNBytes(3))
        output.write(byteArrayOf(5, 2))
        assertEquals(1, input.read())
        assertEquals("user", String(input.readNBytes(input.read())))
        assertEquals("pass", String(input.readNBytes(input.read())))
        output.write(byteArrayOf(1, 0))
        assertArrayEquals(byteArrayOf(5, 1, 0), input.readNBytes(3))
        assertEquals("example.com" to 443, readTarget(input))
        output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0, 77))
    }) { p ->
        Transport.open(p.copy(type = Protocol.SOCKS5), "example.com", 443) { socket ->
            assertTrue("Android needs a live socket before protect", socket.isBound && socket.localPort > 0)
            assertFalse("Must protect before connect", socket.isConnected)
        }.use {
            assertEquals(77, it.getInputStream().read())
        }
    }

    @Test fun blockedRouteCannotReachTheProxy() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 200
            var attempted: Socket? = null
            assertThrows(ProxyFailure::class.java) {
                Transport.open(base.copy(port = server.localPort), "example.org", 443) {
                    attempted = it
                    throw ProxyFailure(ROUTE_ERROR)
                }
            }
            assertTrue(checkNotNull(attempted).isClosed)
            assertThrows(java.net.SocketTimeoutException::class.java) { server.accept().close() }
        }
    }

    @Test fun bridgeTransfersAndRedacts() = server({ s ->
        val reader = s.getInputStream().bufferedReader()
        assertEquals("CONNECT private.example:80 HTTP/1.1", reader.readLine())
        while (reader.readLine().isNotEmpty()) Unit
        s.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray())
        assertEquals("ping", reader.readLine())
        s.getOutputStream().write("pong".toByteArray())
    }) { p ->
        val events = CopyOnWriteArrayList<String>()
        Bridge(p, { it.isBound && !it.isConnected }) { _, msg -> events.add(msg) }.use { bridge ->
            bridge.start()
            Socket("127.0.0.1", bridge.port).use { s ->
                s.soTimeout = 5000
                val input = s.getInputStream()
                val out = s.getOutputStream()
                out.write(byteArrayOf(5, 1, 2))
                assertArrayEquals(byteArrayOf(5, 2), input.readNBytes(2))
                out.write(byteArrayOf(1, 5) + "finch".toByteArray() + 36.toByte() + bridge.secret.toByteArray())
                assertArrayEquals(byteArrayOf(1, 0), input.readNBytes(2))
                out.write(byteArrayOf(5, 1, 0, 3, 15) + "private.example".toByteArray() + byteArrayOf(0, 80))
                assertEquals(0, input.readNBytes(10)[1].toInt())
                out.write("ping\n".toByteArray())
                assertEquals("pong", String(input.readNBytes(4)))
                assertTrue(events.size >= 2)
                assertTrue(events.none { "private.example" in it || "pass" in it || "ping" in it })
            }
        }
    }
}
