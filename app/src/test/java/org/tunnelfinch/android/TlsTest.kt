package org.tunnelfinch.android

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.nio.file.Files
import java.security.KeyStore
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

class TlsTest {
    private fun withTestTls(body: (SSLContext) -> Unit) {
        val original = SSLContext.getDefault()
        val temp = Files.createTempDirectory("finch-tls")
        val path = temp.resolve("fixture.p12")
        val password = "local-test"
        try {
            val tool = ProcessBuilder(
                checkNotNull(System.getProperty("java.home")) + "/bin/keytool", "-genkeypair",
                "-alias", "fixture", "-keyalg", "EC", "-keystore", path.toString(), "-storetype", "PKCS12",
                "-storepass", password, "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,dns:dns.google,dns:ipapi.co"
            ).redirectErrorStream(true).start()
            val diagnostic = tool.inputStream.bufferedReader().readText()
            assertEquals(diagnostic, 0, tool.waitFor())
            val ks = KeyStore.getInstance("PKCS12").apply {
                Files.newInputStream(path).use { load(it, password.toCharArray()) }
            }
            val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(ks, password.toCharArray())
            }
            val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
            val tls = SSLContext.getInstance("TLS").apply { init(km.keyManagers, tm.trustManagers, null) }
            SSLContext.setDefault(tls)
            body(tls)
        } finally {
            SSLContext.setDefault(original)
            Files.deleteIfExists(path)
            Files.deleteIfExists(temp)
        }
    }

    @Test fun trustedProxyStillRequiresMatchingHostname() = withTestTls { tls ->
            tls.serverSocketFactory.createServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 7000
                val peer = CompletableFuture.runAsync {
                    server.accept().use { s ->
                        s.soTimeout = 5000
                        val input = s.getInputStream().bufferedReader()
                        assertEquals("CONNECT example.com:443 HTTP/1.1", input.readLine())
                        while (input.readLine().isNotEmpty()) Unit
                        s.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray())
                        s.getOutputStream().flush()
                        s.getInputStream().read()
                    }
                    server.accept().use { s ->
                        s.soTimeout = 5000
                        runCatching { (s as SSLSocket).startHandshake() }
                    }
                }
                val profile = Profile(name = "TLS", host = "localhost", port = server.localPort)
                try {
                    Transport.open(profile, "example.com", 443).close()
                } catch (e: Exception) {
                    peer.get(8, TimeUnit.SECONDS)
                    throw e
                }
                assertThrows(SSLException::class.java) {
                    Transport.open(profile.copy(host = "127.0.0.1"), "example.com", 443)
                }
                peer.get(8, TimeUnit.SECONDS)
            }
    }

    @Test fun encryptedDnsTraversesProxyAndRejectsWrongHostname() = withTestTls { tls ->
        val query = byteArrayOf(23, 3, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 97, 0, 0, 1, 0, 1)
        val answer = query.copyOf().apply { this[2] = 0x81.toByte(); this[3] = 0x80.toByte() }
        java.net.ServerSocket(0, 3, InetAddress.getByName("127.0.0.1")).use { proxy ->
            proxy.soTimeout = 7000
            val peer = CompletableFuture.runAsync {
                for (dns in listOf(Dns.GOOGLE, Dns.CLOUDFLARE)) {
                    proxy.accept().use { plain ->
                        plain.soTimeout = 6000
                        val request = plain.getInputStream().bufferedReader()
                        assertEquals("CONNECT ${dns.host}:443 HTTP/1.1", request.readLine())
                        while (request.readLine().isNotEmpty()) Unit
                        plain.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray())
                        (tls.socketFactory.createSocket(plain, "localhost", 443, true) as SSLSocket).use { secure ->
                            secure.useClientMode = false
                            if (dns == Dns.GOOGLE) {
                                secure.startHandshake()
                                val input = secure.inputStream
                                val header = StringBuilder()
                                while (!header.endsWith("\r\n\r\n")) {
                                    val octet = input.read()
                                    check(octet != -1 && header.length < 4096)
                                    header.append(octet.toChar())
                                }
                                assertTrue(header.startsWith("POST /dns-query HTTP/1.1\r\nHost: dns.google\r\n"))
                                val received = ByteArray(query.size)
                                java.io.DataInputStream(input).readFully(received)
                                assertArrayEquals(query, received)
                                val ok = "HTTP/1.1 200 OK\r\nContent-Type: application/dns-message\r\nContent-Length: ${answer.size}\r\n\r\n"
                                secure.outputStream.write(ok.toByteArray() + answer)
                                secure.outputStream.flush()
                                runCatching { input.read() }
                            } else {
                                // The local certificate deliberately has no SAN for this resolver.
                                runCatching { secure.startHandshake() }
                            }
                        }
                    }
                }
            }
            val profile = Profile(name = "test", type = Protocol.HTTP, host = "127.0.0.1", port = proxy.localPort)
            for (dns in listOf(Dns.GOOGLE, Dns.CLOUDFLARE)) {
                Bridge(profile, { it.isBound && !it.isConnected }, dns, udp = false) { _, _ -> }.use { bridge ->
                    bridge.start()
                    localUdpClient(bridge).use { client ->
                        client.soTimeout = 8000
                        val dest = byteArrayOf(1, -58, 18, 0, 2, 0, 53)
                        DatagramFrame(dest, query).write(client.getOutputStream())
                        val reply = DatagramFrame.read(java.io.DataInputStream(client.getInputStream()))
                        if (peer.isCompletedExceptionally) peer.get()
                        assertArrayEquals(dest, reply.address)
                        assertArrayEquals(if (dns == Dns.GOOGLE) answer else DnsHttps.shortReply(query, false), reply.body)
                    }
                }
            }
            peer.get(10, TimeUnit.SECONDS)
        }
    }

    @Test fun timeZoneUsesOnlyTheConfiguredTunnel() = withTestTls { tls ->
        java.net.ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { proxy ->
            proxy.soTimeout = 7000
            val peer = CompletableFuture.runAsync {
                proxy.accept().use { socket ->
                    socket.soTimeout = 6000
                    val request = socket.getInputStream().bufferedReader()
                    assertEquals("CONNECT ipapi.co:443 HTTP/1.1", request.readLine())
                    while (request.readLine().isNotEmpty()) Unit
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray())
                    (tls.socketFactory.createSocket(socket, "localhost", 443, true) as SSLSocket).use {
                        it.useClientMode = false
                        val get = it.inputStream.bufferedReader()
                        assertEquals("GET /timezone/ HTTP/1.1", get.readLine())
                        assertEquals("Host: ipapi.co", get.readLine())
                        assertEquals("Accept: text/plain", get.readLine())
                        assertEquals("Connection: close", get.readLine())
                        assertEquals("", get.readLine())
                        val reply = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 12\r\n\r\nAsia/Karachi"
                        it.outputStream.write(reply.toByteArray())
                        it.outputStream.flush()
                    }
                }
            }
            val p = Profile(name = "test", type = Protocol.HTTP, host = "127.0.0.1", port = proxy.localPort)
            assertEquals("Asia/Karachi", lookupZone(p))
            peer.get(8, TimeUnit.SECONDS)
        }
    }
}
