package org.tunnelfinch.android

import java.io.*
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class Dns(val label: String, val host: String? = null) {
    PROXY("Proxy"),
    GOOGLE("Google", "dns.google"),
    CLOUDFLARE("Cloudflare", "cloudflare-dns.com"),
    ADGUARD("AdGuard", "dns.adguard-dns.com"),
    QUAD9("Quad9", "dns.quad9.net")
}

internal const val DNS_ADDRESS = "198.18.0.2"

// Never send a resolver request on the underlying network. The supplied socket is
// already inside the selected proxy. Use a separate verified TLS layer for DoH.
internal object DnsHttps {
    fun exchange(tunnel: Socket, host: String, query: ByteArray): ByteArray {
        require(query.size in 12..65535)
        tunnel.soTimeout = 8000
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val tls = factory.createSocket(tunnel, host, 443, true) as SSLSocket
        return tls.use {
            tls.soTimeout = 8000
            tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            tls.startHandshake()
            val headers = "POST /dns-query HTTP/1.1\r\nHost: $host\r\nAccept: application/dns-message\r\n" +
                "Content-Type: application/dns-message\r\nContent-Length: ${query.size}\r\nConnection: close\r\n\r\n"
            tls.outputStream.apply {
                write(headers.toByteArray(Charsets.US_ASCII))
                write(query)
                flush()
            }
            parse(tls.inputStream.buffered(), query)
        }
    }

    internal fun parse(stream: InputStream, query: ByteArray): ByteArray {
        val answer = responseBody(stream, "application/dns-message")
        if (answer.size < 12 || answer[2].toInt() and 128 == 0 ||
            answer[0] != query[0] || answer[1] != query[1]) throw IOException("Mismatched DNS reply")
        return answer
    }

    internal fun responseBody(stream: InputStream, mediaType: String): ByteArray {
        val input = DataInputStream(stream)
        var budget = 16384
        fun line(): String = buildString {
            while (true) {
                if (--budget < 0) throw IOException("Oversized HTTP headers")
                val ch = input.readUnsignedByte()
                if (ch == 10) break
                if (ch != 13) append(ch.toChar())
            }
        }
        if (!line().matches(Regex("HTTP/1[.][01] 200( .*)?"))) throw IOException("Resolver HTTP error")
        val headers = mutableMapOf<String, String>()
        while (true) {
            val field = line()
            if (field.isEmpty()) break
            headers[field.substringBefore(':').lowercase()] = field.substringAfter(':').trim().lowercase()
        }
        if (headers["content-type"]?.substringBefore(';')?.trim() != mediaType)
            throw IOException("Expected a DNS message")
        val body = ByteArrayOutputStream()
        fun read(n: Int) {
            if (n < 0 || n > 65535 - body.size()) throw IOException("Bad DNS length")
            body.write(ByteArray(n).also(input::readFully))
        }
        when {
            headers["transfer-encoding"] == "chunked" -> while (true) {
                val n = line().substringBefore(';').trim().toIntOrNull(16) ?: throw IOException("Bad chunk")
                if (n == 0) break
                read(n)
                if (line().isNotEmpty()) throw IOException("Bad chunk delimiter")
            }
            "transfer-encoding" in headers -> throw IOException("Unsupported transfer encoding")
            "content-length" in headers -> read(headers["content-length"]?.toIntOrNull() ?: -1)
            else -> {
                val buf = ByteArray(4096)
                while (true) {
                    val n = input.read(buf)
                    if (n == -1) break
                    if (body.size() + n > 65535) throw IOException("Oversized DNS message")
                    body.write(buf, 0, n)
                }
            }
        }
        return body.toByteArray()
    }

    // Return a minimal error or truncated response. The latter asks the client to retry over TCP.
    fun shortReply(query: ByteArray, truncated: Boolean): ByteArray {
        require(query.size >= 12)
        var end = 12
        if (query[4].toInt() == 0 && query[5].toInt() == 1) {
            while (end < query.size && end < 268) {
                val len = query[end++].toInt() and 255
                if (len > 63) { end = 12; break }
                if (len == 0) { end += 4; break }
                end += len
            }
            if (end > query.size || end > 271 || end < 17 || query[end - 5].toInt() != 0) end = 12
        }
        return query.copyOf(end).apply {
            this[2] = (0x80 or (query[2].toInt() and 1) or if (truncated) 2 else 0).toByte()
            this[3] = (if (truncated) 0x80 else 0x82).toByte()
            fill(0, 4, 12)
            if (end > 12) this[5] = 1
        }
    }
}
