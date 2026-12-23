package org.tunnelfinch.android

import java.io.DataInputStream
import java.io.IOException
import java.net.*
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Test

class NetworkTest {
    private val localhost = InetAddress.getByName("127.0.0.1")
    private val profile = Profile(name = "Local", host = "127.0.0.1", type = Protocol.SOCKS5)
    private val frame = DatagramFrame(byteArrayOf(1, -64, 0, 2, 1, 1, -69), "ping".toByteArray())

    @Test fun socksUdpRoundTripAndByteAccounting() {
        ServerSocket(0, 2, localhost).use { server ->
            server.soTimeout = 5000
            DatagramSocket(0, localhost).use { relay ->
                relay.soTimeout = 5000
                Bridge(profile.copy(port = server.localPort), { it.isBound && !it.isConnected },
                    protectUdp = { it.isBound && !it.isConnected }) { _, _ -> }.use { bridge ->
                    bridge.start()
                    localUdpClient(bridge).use { client ->
                        frame.write(client.getOutputStream())
                        server.accept().use { control ->
                            control.soTimeout = 4000
                            val input = control.getInputStream()
                            val out = control.getOutputStream()
                            assertArrayEquals(byteArrayOf(5, 1, 0), input.readNBytes(3))
                            out.write(byteArrayOf(5, 0))
                            assertArrayEquals(byteArrayOf(5, 3, 0, 1, 0, 0, 0, 0, 0, 0), input.readNBytes(10))
                            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, (relay.localPort shr 8).toByte(), relay.localPort.toByte()))
                            val datagram = DatagramPacket(ByteArray(4096), 4096)
                            relay.receive(datagram)
                            assertArrayEquals(frame.packet(), datagram.data.copyOf(datagram.length))
                            relay.send(datagram)
                            val response = DatagramFrame.read(DataInputStream(client.getInputStream()))
                            assertEquals("192.0.2.1" to 443, response.destination)
                            assertEquals("ping", String(response.body))
                        }
                    }
                    // A successful write wakes the reader before the worker increments its counter.
                    // Inspect totals after close has joined the workers.
                    bridge
                }.also { stopped ->
                    assertEquals(4L, stopped.uploaded.get())
                    assertEquals(4L, stopped.downloaded.get())
                }
            }
        }
    }

    @Test fun unsupportedUdpIsGroupedAndNeverUsesABareSocket() {
        val events = CopyOnWriteArrayList<String>()
        Bridge(profile.copy(type = Protocol.HTTP), { error("unexpected TCP") }, protectUdp = { error("unexpected UDP") }) { _, message -> events.add(message) }.use { bridge ->
            bridge.start()
            repeat(4) {
                localUdpClient(bridge).use { client ->
                    frame.write(client.getOutputStream())
                    assertEquals(-1, client.getInputStream().read())
                }
            }
            assertEquals(1, events.size)
        }
        assertEquals(2, events.size)
        assertTrue(events.last().contains("4 UDP"))
        assertNull(DatagramFrame.reply(frame.packet().apply { this[2] = 1 }, frame.packet().size))
    }

    @Test fun refusedUdpDoesNotRetryContinuously() {
        ServerSocket(0, 2, localhost).use { server ->
            server.soTimeout = 5000
            val events = CopyOnWriteArrayList<String>()
            Bridge(profile.copy(port = server.localPort), { true }) { _, message -> events.add(message) }.use { bridge ->
                bridge.start()
                localUdpClient(bridge).use { client ->
                    frame.write(client.getOutputStream())
                    server.accept().use { serverSide ->
                        serverSide.soTimeout = 5000
                        assertEquals(3, serverSide.getInputStream().readNBytes(3).size)
                        serverSide.getOutputStream().write(byteArrayOf(5, 0))
                        assertEquals(3, serverSide.getInputStream().readNBytes(10)[1].toInt())
                        serverSide.getOutputStream().write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0))
                        assertEquals(-1, client.getInputStream().read())
                    }
                }
                localUdpClient(bridge).use { client ->
                    frame.write(client.getOutputStream())
                    assertEquals(-1, client.getInputStream().read())
                }
                assertEquals(1, events.size)
            }
        }
    }

    @Test fun dohResponsesAreBoundedAndValidated() {
        val query = byteArrayOf(12, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 97, 0, 0, 1, 0, 1)
        val answer = DnsHttps.shortReply(query, false)
        assertEquals(2, answer[3].toInt() and 15)
        assertEquals(2, DnsHttps.shortReply(query, true)[2].toInt() and 2)
        val head = "HTTP/1.1 200 OK\r\nContent-Type: application/dns-message\r\n"
        val chunked = (head + "Transfer-Encoding: chunked\r\n\r\n13\r\n").toByteArray() + answer + "\r\n0\r\n\r\n".toByteArray()
        assertArrayEquals(answer, DnsHttps.parse(chunked.inputStream(), query))
        assertThrows(IOException::class.java) { DnsHttps.parse(chunked.inputStream(), query.copyOf().apply { this[0] = 7 }) }
        assertThrows(IOException::class.java) {
            DnsHttps.parse((head + "Content-Length: 65536\r\n\r\n").byteInputStream(), query)
        }
    }

    @Test fun liveRatesUseElapsedTimeAndClearWhileIdle() {
        val m = TrafficMeter(1000)
        assertEquals(2000L to 100L, m.sample(2500, 3000, 150))
        assertEquals(0L to 0L, m.sample(3500, 3000, 150))
        assertEquals("↓ 2.3 MB/s   ↑ 345 KB/s", Status(upRate = 345000, downRate = 2300000).speeds)
    }

    @Test fun dnsSelectionRemovesOnlyTheMappingBlock() {
        val config = "socks5:\n  udp: tcp\nmapdns:\n  port: 53\nmisc:\n  max-session-count: 128"
        assertEquals(config, engineConfig(config, Dns.PROXY))
        for (dns in Dns.entries.drop(1)) {
            assertEquals("socks5:\n  udp: tcp\nmisc:\n  max-session-count: 128", engineConfig(config, dns))
            assertTrue(validHost(dns.host!!))
        }
    }
}

internal fun localUdpClient(bridge: Bridge): Socket {
        val s = Socket("127.0.0.1", bridge.port)
        s.soTimeout = 5000
        val input = s.getInputStream()
        val out = s.getOutputStream()
        out.write(byteArrayOf(5, 1, 2))
        assertArrayEquals(byteArrayOf(5, 2), input.readNBytes(2))
        out.write(byteArrayOf(1, 5) + "finch".toByteArray() + 36.toByte() + bridge.secret.toByteArray())
        assertArrayEquals(byteArrayOf(1, 0), input.readNBytes(2))
        out.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
        assertEquals(0, input.readNBytes(10)[1].toInt())
        return s
    }

