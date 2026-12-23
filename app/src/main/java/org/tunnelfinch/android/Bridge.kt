package org.tunnelfinch.android

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong

/** Authenticated, loopback-only adapter between the native TUN engine and the selected proxy. */
class Bridge(
    private val profile: Profile,
    private val protect: (Socket) -> Boolean,
    private val dns: Dns = Dns.PROXY,
    private val udp: Boolean = true,
    private val protectUdp: (DatagramSocket) -> Boolean = { false },
    private val log: (String, String) -> Unit
) : Closeable {
    val secret = UUID.randomUUID().toString()
    private val listener = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
    val port get() = listener.localPort
    private val workers = Executors.newCachedThreadPool()
    private val slots = Semaphore(80)
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val counter = AtomicLong()
    val uploaded = AtomicLong()
    val downloaded = AtomicLong()

    private fun track(s: Socket) {
        sockets.add(s)
        if (listener.isClosed) {
            sockets.remove(s)
            s.close()
            throw IOException()
        }
    }

    fun start() {
        workers.execute {
            while (!listener.isClosed) {
                try {
                    val client = listener.accept()
                    track(client)
                    if (slots.tryAcquire()) {
                        workers.execute {
                            try { client.use { serve(it) } }
                            catch (_: IOException) { /* local peer closed during handshake */ }
                            finally { sockets.remove(client); slots.release() }
                        }
                    } else {
                        sockets.remove(client)
                        client.close()
                        log("Warn", "Connection limit reached.")
                    }
                } catch (_: IOException) {
                    if (!listener.isClosed) Thread.sleep(100)
                }
            }
        }
    }

    private fun serve(client: Socket) {
        client.soTimeout = 5000
        client.tcpNoDelay = true
        val input = DataInputStream(client.getInputStream())
        val output = client.getOutputStream()
        fun field() = String(ByteArray(input.readUnsignedByte()).also(input::readFully), Charsets.US_ASCII)
        if (input.read() != 5 || input.read() != 1 || input.read() != 2) return
        output.write(byteArrayOf(5, 2))
        if (input.read() != 1 || field() != "finch" || field() != secret) return
        output.write(byteArrayOf(1, 0))
        if (input.read() != 5) return
        val command = input.read()
        input.readUnsignedByte()
        val (host, port) = readTarget(input)
        fun reply(code: Int) = output.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
        if (command == 5) {
            reply(0)
            udpStream(client, input, output)
            return
        }
        if (command != 1) { reply(7); return }
        if (resolver != null && host == DNS_ADDRESS && port == 53) {
            reply(0)
            dnsStream(input, output)
            return
        }
        val id = counter.incrementAndGet()
        val label = "port $port"
        var raw: Socket? = null
        var opened = false
        try {
            log("TCP", "#$id Opening · $label")
            Transport.open(profile, host, port) {
                raw = it
                track(it)
                if (!protect(it)) throw ProxyFailure(ROUTE_ERROR)
            }.use { remote ->
                reply(0)
                opened = true
                log("TCP", "#$id Established")
                client.soTimeout = 300000
                workers.execute {
                    try {
                        copy(client, remote, uploaded)
                        remote.shutdownOutput()
                    } catch (_: IOException) { runCatching { remote.close() } }
                }
                copy(remote, client, downloaded)
            }
        } catch (e: Exception) {
            if (!listener.isClosed) {
                log(if (opened) "Warn" else "Error", "#$id ${e.safeReason()}")
                if (!opened) runCatching { reply(1) }
            }
        } finally {
            raw?.let(sockets::remove)
            if (opened) log("TCP", "#$id Closed")
        }
    }

    private val blocked = AtomicLong()
    private val failedDns = AtomicLong()
    private val udpSlots = Semaphore(24)
    private val datagrams = ConcurrentHashMap.newKeySet<DatagramSocket>()
    private val resolver = dns.host
    private val virtualDns = DNS_ADDRESS to 53
    @Volatile private var retryAfter = 0L

    private fun blocked(reason: String) {
        if (blocked.incrementAndGet() == 1L) log("UDP", "$reason No direct fallback. Repeats grouped.")
    }

    private fun lookup(query: ByteArray, udpRequest: Boolean): ByteArray {
        if (query.size < 12 || query[2].toInt() and 128 != 0) throw IOException("Invalid DNS query")
        val host = checkNotNull(resolver)
        var raw: Socket? = null
        return try {
            Transport.open(profile, host, 443) {
                raw = it
                track(it)
                if (!protect(it)) throw ProxyFailure(ROUTE_ERROR)
            }.use { tunnel ->
                val answer = DnsHttps.exchange(tunnel, host, query)
                if (udpRequest && answer.size > 1232) DnsHttps.shortReply(query, true) else answer
            }
        } catch (_: Exception) {
            if (!listener.isClosed && failedDns.incrementAndGet() == 1L)
                log("Warn", "${dns.label} DNS unavailable through proxy. Try another resolver. Repeats grouped.")
            DnsHttps.shortReply(query, false)
        } finally { raw?.let(sockets::remove) }
    }

    private fun dnsStream(input: DataInputStream, output: OutputStream) {
        val out = DataOutputStream(output)
        while (!listener.isClosed) {
            val query = ByteArray(input.readUnsignedShort()).also(input::readFully)
            val answer = lookup(query, false)
            out.writeShort(answer.size)
            out.write(answer)
        }
    }

    private fun udpStream(client: Socket, input: DataInputStream, output: OutputStream) {
        val first = DatagramFrame.read(input)
        if (first.destination == virtualDns && resolver != null) {
            client.soTimeout = 2000
            var request = first
            while (request.destination == virtualDns && !listener.isClosed) {
                DatagramFrame(request.address, lookup(request.body, true)).write(output)
                request = DatagramFrame.read(input)
            }
            return
        }
        if (!udp || profile.type != Protocol.SOCKS5) {
            blocked(if (!udp && profile.type == Protocol.SOCKS5) "UDP forwarding is off." else "${profile.type} CONNECT supports TCP only.")
            return
        }
        if (System.nanoTime() < retryAfter || !udpSlots.tryAcquire()) {
            blocked("UDP relay unavailable.")
            return
        }
        val control = try { Transport.upstreamSocket() } catch (e: IOException) {
            udpSlots.release()
            throw e
        }
        try {
            track(control)
            if (!protect(control)) throw IOException()
            val endpoint = Transport.associate(profile, control)
            DatagramSocket(0).use { socket ->
                datagrams.add(socket)
                try {
                    if (listener.isClosed || !protectUdp(socket)) throw IOException()
                    socket.connect(endpoint)
                    client.soTimeout = 0
                    control.soTimeout = 0
                    workers.execute {
                        try { control.getInputStream().read() } catch (_: IOException) {}
                        finally { runCatching { client.close() } }
                    }
                    workers.execute {
                        try {
                            val buffer = ByteArray(65535)
                            val packet = DatagramPacket(buffer, buffer.size)
                            while (!socket.isClosed) {
                                packet.length = buffer.size
                                socket.receive(packet)
                                val response = DatagramFrame.reply(buffer, packet.length) ?: continue
                                response.write(output)
                                downloaded.addAndGet(response.body.size.toLong())
                            }
                        } catch (_: IOException) {
                            if (!listener.isClosed && !socket.isClosed) blocked("SOCKS5 UDP relay interrupted.")
                        } finally { runCatching { client.close() } }
                    }
                    var next = first
                    while (!listener.isClosed) {
                        if (resolver != null && next.destination == virtualDns) break
                        val data = next.packet()
                        socket.send(DatagramPacket(data, data.size))
                        uploaded.addAndGet(next.body.size.toLong())
                        next = DatagramFrame.read(input)
                    }
                } finally { datagrams.remove(socket) }
            }
        } catch (_: EOFException) {
            // Local tunnel released an idle UDP association.
        } catch (_: IOException) {
            if (!listener.isClosed && !client.isClosed) {
                retryAfter = System.nanoTime() + 30_000_000_000L
                blocked("Couldn’t use SOCKS5 UDP. Check provider support.")
            }
        } finally {
            sockets.remove(control)
            runCatching { control.close() }
            udpSlots.release()
        }
    }

    private fun copy(from: Socket, to: Socket, bytes: AtomicLong) {
        val buffer = ByteArray(16384)
        val input = from.getInputStream()
        val output = to.getOutputStream()
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            bytes.addAndGet(count.toLong())
        }
    }

    override fun close() {
        listener.close()
        datagrams.forEach { it.close() }
        sockets.forEach { runCatching { it.close() } }
        workers.shutdownNow()
        workers.awaitTermination(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (blocked.get() > 1) log("UDP", "Skipped ${blocked.get()} UDP sessions in total.")
        if (failedDns.get() > 1) log("Info", "Failed DNS requests · ${failedDns.get()}")
    }
}
