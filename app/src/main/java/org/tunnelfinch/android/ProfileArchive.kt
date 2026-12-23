package org.tunnelfinch.android

import java.io.*
import java.net.URI
import java.net.URLDecoder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal data class Incoming(val profiles: List<Profile>, val selected: Int = 0, val dns: Dns? = null) {
    init {
        require(profiles.size in 1..500 && selected in profiles.indices)
        require(profiles.all { it.error() == null })
    }

    // File IDs never become local keys. Preserve existing profiles and the chosen default.
    fun merge(current: Prefs): Prefs {
        val known = current.profiles.associateBy { it.copy(id = "") }.toMutableMap()
        val added = mutableListOf<Profile>()
        val resolved = profiles.map { p ->
            known.getOrPut(p.copy(id = "")) { p.also(added::add) }
        }
        return current.copy(profiles = current.profiles + added,
            selected = current.current?.id ?: resolved[selected].id,
            dns = if (current.profiles.isEmpty()) dns ?: current.dns else current.dns)
    }
}

internal object ProfileArchive {
    private const val MAX_BYTES = 1024 * 1024
    private val magic = "TFBK1".toByteArray()

    fun read(stream: InputStream): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            require(n > 0 && result.size() + n <= MAX_BYTES)
            result.write(buffer, 0, n)
        }
        return result.toByteArray()
    }

    fun encrypted(data: ByteArray) = data.size >= magic.size &&
        magic.indices.all { data[it] == magic[it] }

    private fun cipher(pass: String, salt: ByteArray, iv: ByteArray? = null): Cipher {
        require(pass.length in 12..256 && pass.isNotBlank())
        val spec = PBEKeySpec(pass.toCharArray(), salt, 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                // The key is unique per archive. Random IV follows the salt in the header.
                val k = SecretKeySpec(key, "AES")
                if (iv == null) init(Cipher.ENCRYPT_MODE, k)
                else init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
            }
        } finally { key.fill(0) }
    }

    fun export(prefs: Prefs, pass: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        require(prefs.profiles.size in 1..500)
        DataOutputStream(bytes).use { out ->
            out.writeUTF(prefs.dns.name)
            out.writeInt(prefs.profiles.indexOf(prefs.current))
            out.writeInt(prefs.profiles.size)
            for (p in prefs.profiles) {
                require(p.error() == null)
                out.writeUTF(p.name)
                out.writeUTF(p.type.name)
                out.writeUTF(p.host)
                out.writeInt(p.port)
                out.writeUTF(p.user)
                out.writeUTF(p.password)
                out.writeUTF(p.dnsOverride?.name.orEmpty())
            }
        }
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val cipher = cipher(pass, salt)
        require(cipher.iv.size == 12)
        cipher.updateAAD(magic)
        return (magic + salt + cipher.iv + cipher.doFinal(bytes.toByteArray())).also { require(it.size <= MAX_BYTES) }
    }

    fun decrypt(data: ByteArray, pass: String): Incoming {
        require(encrypted(data) && data.size in 50..MAX_BYTES)
        val cipher = cipher(pass, data.copyOfRange(5, 21), data.copyOfRange(21, 33))
        cipher.updateAAD(magic)
        val clear = cipher.doFinal(data, 33, data.size - 33)
        return try {
            DataInputStream(clear.inputStream()).use { input ->
                val dns = Dns.valueOf(input.readUTF())
                val selected = input.readInt()
                val count = input.readInt()
                require(count in 1..500)
                val profiles = List(count) {
                    Profile(name = input.readUTF(), type = Protocol.valueOf(input.readUTF()),
                        host = input.readUTF(), port = input.readInt(), user = input.readUTF(),
                        password = input.readUTF(), dnsOverride = input.readUTF().takeIf(String::isNotEmpty)?.let(Dns::valueOf))
                }
                require(input.read() == -1)
                Incoming(profiles, selected, dns)
            }
        } finally { clear.fill(0) }
    }

    // Parse files locally. Never open the links or resolve the proxy host during import.
    fun links(data: ByteArray): Incoming {
        require(data.size <= MAX_BYTES)
        val rows = data.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
            .lineSequence().map(String::trim).filter(String::isNotEmpty).take(501).toList()
        require(rows.size in 1..500)
        fun decode(s: String) = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        return Incoming(rows.map { row ->
            require(row.length <= 4096)
            val uri = URI(row)
            val protocol = Protocol.valueOf(uri.scheme.uppercase())
            val host = requireNotNull(uri.host).removeSurrounding("[", "]")
            require(uri.rawQuery == null && uri.rawPath in listOf("", "/") && uri.port in 1..65535)
            val auth = uri.rawUserInfo?.split(':', limit = 2)
            require(auth == null || (auth.size == 2 && auth.all(String::isNotEmpty)))
            Profile(name = uri.rawFragment?.let(::decode)?.ifBlank { null } ?: host.take(60),
                type = protocol, host = host, port = uri.port,
                user = auth?.let { decode(it[0]) }.orEmpty(), password = auth?.let { decode(it[1]) }.orEmpty())
        })
    }
}
