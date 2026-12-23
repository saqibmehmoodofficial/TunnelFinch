package org.tunnelfinch.android

import java.io.DataInputStream
import java.io.IOException
import java.net.*
import java.util.Base64
import java.util.UUID
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class Protocol(val port: Int) { HTTPS(443), SOCKS5(1080), HTTP(8080) }

data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val type: Protocol = Protocol.HTTPS,
    val host: String = "",
    val port: Int = type.port,
    val user: String = "",
    val password: String = "",
    val dnsOverride: Dns? = null
) {
    fun error(): String? = when {
        name.isBlank() || name.length > 60 || name.any { it.isISOControl() } ->
            "Enter a name between 1 and 60 characters."
        !validHost(host) -> "Enter a hostname or IP address without a scheme or port."
        port !in 1..65535 -> "Port must be between 1 and 65535."
        user.isEmpty() != password.isEmpty() -> "Enter both username and password."
        type != Protocol.SOCKS5 && ':' in user -> "HTTP usernames can’t contain a colon."
        listOf(user, password).any { it.toByteArray().size > 255 || it.any(Char::isISOControl) } ->
            "Use up to 255 bytes per field without control characters."
        else -> null
    }
}

fun validHost(host: String): Boolean {
    if (host.length !in 1..253) return false
    if (':' in host) return host.matches(Regex("[A-Fa-f0-9:.]+")) &&
        runCatching { InetAddress.getByName(host) }.isSuccess
    if (host.all { it.isDigit() || it == '.' }) return host.split('.').let { parts ->
        parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 && (it.length == 1 || !it.startsWith("0")) }
    }
    return host.removeSuffix(".").split('.').all {
        it.matches(Regex("[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?"))
    }
}

class ProxyFailure(val reason: String) : IOException(reason)
fun Throwable.safeReason() = when (this) {
    is ProxyFailure -> reason
    is javax.net.ssl.SSLException -> "Couldn’t verify the secure proxy connection. Check the hostname and certificate."
    is UnknownHostException -> "Proxy hostname not found."
    is SocketTimeoutException -> "Connection timed out."
    is ConnectException -> "Couldn’t reach the proxy. Check its address and port."
    is SecurityException -> "Android denied access. Check VPN permission."
    else -> "Connection interrupted."
}

private fun expect(ok: Boolean, reason: String = "Unexpected proxy response.") {
    if (!ok) throw ProxyFailure(reason)
}

object Transport {
    // Android can defer creation of the kernel socket until bind or connect. Give
    // VpnService.protect a live descriptor before any packets go to the proxy.
    internal fun upstreamSocket(): Socket {
        val socket = Socket(Proxy.NO_PROXY)
        try {
            socket.bind(InetSocketAddress(0))
            return socket
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }

    fun open(p: Profile, host: String, port: Int, register: (Socket) -> Unit = {}): Socket {
        expect(validHost(host) && port in 1..65535, "Invalid destination.")
        val raw = upstreamSocket()
        try {
            register(raw)
            raw.connect(InetSocketAddress(p.host, p.port), 10000)
            raw.soTimeout = 12000
            raw.tcpNoDelay = true
            val socket = if (p.type == Protocol.HTTPS) {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = factory.createSocket(raw, p.host, p.port, true) as SSLSocket
                ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                ssl.startHandshake()
                ssl
            } else raw
            if (p.type == Protocol.SOCKS5) socks(socket, p, host, port)
            else http(socket, p, host, port)
            socket.soTimeout = 300000
            return socket
        } catch (e: Exception) {
            raw.close()
            throw e
        }
    }

    // RFC 1928 UDP ASSOCIATE. The TCP control connection stays open for the association.
    internal fun associate(p: Profile, control: Socket): InetSocketAddress {
        require(p.type == Protocol.SOCKS5)
        control.connect(InetSocketAddress(p.host, p.port), 8000)
        control.soTimeout = 8000
        val (host, port) = socks(control, p, "0.0.0.0", 0, 3)
        expect(port != 0, "Proxy returned an invalid UDP port.")
        val peer = control.inetAddress
        // Do not follow a proxy-supplied address to an unrelated host or resolve it locally.
        expect(host == "0.0.0.0" || host == "0:0:0:0:0:0:0:0" || host == peer.hostAddress ||
            host.equals(p.host, true), "Separate SOCKS5 UDP relay address unsupported.")
        return InetSocketAddress(peer, port)
    }

    private fun socks(s: Socket, p: Profile, host: String, port: Int, command: Int = 1): Pair<String, Int> {
        val input = DataInputStream(s.getInputStream())
        val out = s.getOutputStream()
        val method = if (p.user.isEmpty()) 0 else 2
        out.write(byteArrayOf(5, 1, method.toByte()))
        expect(input.readUnsignedByte() == 5)
        expect(input.readUnsignedByte() == method, "Proxy rejected the authentication method.")
        if (method == 2) {
            val user = p.user.toByteArray()
            val pass = p.password.toByteArray()
            out.write(byteArrayOf(1, user.size.toByte()) + user + pass.size.toByte() + pass)
            expect(input.read() == 1 && input.read() == 0, "Check your username and password.")
        }
        val addr = if (':' in host || host.all { it.isDigit() || it == '.' }) {
            val ip = InetAddress.getByName(host).address
            byteArrayOf(if (ip.size == 4) 1 else 4) + ip
        } else byteArrayOf(3, host.length.toByte()) + host.toByteArray()
        out.write(byteArrayOf(5, command.toByte(), 0) + addr + (port shr 8).toByte() + port.toByte())
        expect(input.read() == 5)
        val code = input.readUnsignedByte()
        if (command == 3 && code != 0) throw ProxyFailure("SOCKS5 refused UDP (code $code).")
        expect(code == 0, "SOCKS5 refused this destination (code $code).")
        input.readUnsignedByte()
        return readTarget(input)
    }

    // Read exactly through the header terminator. A buffered reader can swallow tunneled bytes.
    private fun http(s: Socket, p: Profile, host: String, port: Int) {
        val target = if (':' in host) "[$host]:$port" else "$host:$port"
        val auth = if (p.user.isEmpty()) "" else {
            val token = Base64.getEncoder().encodeToString("${p.user}:${p.password}".toByteArray())
            "Proxy-Authorization: Basic $token\r\n"
        }
        s.getOutputStream().write("CONNECT $target HTTP/1.1\r\nHost: $target\r\n$auth\r\n".toByteArray())
        val input = s.getInputStream()
        val headers = StringBuilder()
        while (!headers.endsWith("\r\n\r\n")) {
            val b = input.read()
            expect(b >= 0 && headers.length < 16384)
            headers.append(b.toChar())
        }
        val status = Regex("""^HTTP/1\.[01] (\d{3})(?: |\r)""").find(headers)?.groupValues?.get(1)?.toInt()
        expect(status != 407, "Check your username and password.")
        expect(status in 200..299, "CONNECT refused (HTTP ${status ?: "invalid response"}).")
    }
}

fun readTarget(input: DataInputStream): Pair<String, Int> {
    fun bytes(n: Int) = ByteArray(n).also { input.readFully(it) }
    val host = when (input.readUnsignedByte()) {
        1 -> InetAddress.getByAddress(bytes(4)).hostAddress!!
        4 -> InetAddress.getByAddress(bytes(16)).hostAddress!!
        3 -> String(bytes(input.readUnsignedByte()), Charsets.US_ASCII)
        else -> throw ProxyFailure("Unsupported address format.")
    }
    return host to input.readUnsignedShort()
}
