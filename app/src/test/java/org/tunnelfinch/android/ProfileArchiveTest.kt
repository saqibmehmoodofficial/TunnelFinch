package org.tunnelfinch.android

import org.junit.Assert.*
import org.junit.Test

class ProfileArchiveTest {
    private val pass = "A strong local password 🔑"
    private val first = Profile(name = "London 📌", host = "example.org", user = "alex", password = "private-test-value")
    private val second = Profile(name = "東京", host = "2001:db8::1", type = Protocol.SOCKS5, dnsOverride = Dns.PROXY)
    private val prefs = Prefs(dns = Dns.ADGUARD, route = Route.EXCEPT, packages = setOf("test.pkg"))
        .save(first, true).save(second, true)

    @Test fun protectedRoundTripAndSafeMerge() {
        val blob = ProfileArchive.export(prefs, pass)
        assertTrue(ProfileArchive.encrypted(blob))
        assertFalse(blob.decodeToString().contains(first.password))
        assertFalse(ProfileArchive.export(prefs, pass).contentEquals(blob))
        val data = ProfileArchive.decrypt(blob, pass)
        val restored = data.merge(Prefs())
        assertEquals(prefs.profiles.map { it.copy(id="") }, restored.profiles.map { it.copy(id="") })
        assertNotEquals(first.id, restored.profiles.first().id)
        assertEquals(second.name, restored.current?.name)
        assertEquals(Dns.ADGUARD, restored.dns)
        assertEquals(Dns.PROXY, restored.effectiveDns)
        assertEquals(Route.ALL, restored.route)
        assertTrue(restored.packages.isEmpty())
        val existing = Prefs(dns = Dns.GOOGLE).save(first, true)
        val merged = data.merge(existing)
        assertEquals(2, merged.profiles.size)
        assertEquals(first, merged.current)
        assertEquals(Dns.GOOGLE, merged.dns)
        assertEquals(merged, data.merge(merged))
    }

    @Test fun wrongPasswordAndTamperingDoNotRestore() {
        val blob = ProfileArchive.export(prefs, pass)
        assertTrue(runCatching { ProfileArchive.decrypt(blob, pass + "!") }.isFailure)
        blob[blob.lastIndex] = (blob.last().toInt() xor 1).toByte()
        assertTrue(runCatching { ProfileArchive.decrypt(blob, pass) }.isFailure)
        assertTrue(runCatching { ProfileArchive.export(prefs, "short") }.isFailure)
    }

    @Test fun decodeProxyList() {
        val list = ProfileArchive.links(("https://alice:p%40ss+w@example.org:443#Home%20server\r\n" +
            "http://127.0.0.1:3128\nsocks5://[2001:db8::1]:1080").toByteArray()).profiles
        assertEquals(3, list.size)
        assertEquals("Home server", list.first().name)
        assertEquals("p@ss+w", list.first().password)
        assertEquals("2001:db8::1", list.last().host)
        assertEquals(Protocol.SOCKS5, list.last().type)
    }

    @Test fun invalidOrLargeFilesAreRejectedAsAUnit() {
        for (bad in listOf("file:///sdcard", "socks5://bad:65536", "https://missing",
            "http://user@localhost:80", "http://foo:80/?bad", "https://foo:80#bad%0Aname")) {
            assertTrue(runCatching { ProfileArchive.links("https://ok:443\n$bad".toByteArray()) }.isFailure)
        }
        assertTrue(runCatching { ProfileArchive.read(ByteArray(1048577).inputStream()) }.isFailure)
        assertTrue(runCatching { ProfileArchive.links("https://ok:443\n".repeat(501).toByteArray()) }.isFailure)
    }
}
