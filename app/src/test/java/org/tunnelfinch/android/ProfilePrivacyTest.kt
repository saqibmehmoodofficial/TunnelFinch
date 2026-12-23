package org.tunnelfinch.android

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProfilePrivacyTest {
    @Test fun legacyProfileFollowsDefaultAndOverrideSurvivesRestart() {
        val original = Profile(name = "A", host = "a.test")
        val other = Profile(name = "B", host = "b.test", dnsOverride = Dns.PROXY)
        val legacy = Prefs(dns = Dns.GOOGLE).save(original, true)
        assertFalse(legacy.json().contains("dnsOverride"))
        assertEquals(Dns.GOOGLE, Prefs.parse(legacy.json()).effectiveDns)
        val updated = Prefs.parse(legacy.save(other, true).json()).copy(dns = Dns.QUAD9)
        assertEquals(Dns.PROXY, updated.effectiveDns)
        assertEquals(Dns.QUAD9, updated.copy(selected = original.id).effectiveDns)
        assertEquals(Dns.QUAD9, updated.save(other.copy(dnsOverride = null), false).effectiveDns)
        for (dns in Dns.entries) {
            val copy = updated.save(other.copy(dnsOverride = dns), true)
            assertEquals(dns, Prefs.parse(copy.json()).effectiveDns)
        }
    }

    private fun zone(body: String, status: Int = 200) = parseZone(
        "HTTP/1.1 $status Reply\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.length}\r\n\r\n$body".byteInputStream()
    )

    @Test fun validTimeZone() {
        assertEquals("Asia/Karachi", zone("Asia/Karachi\n"))
    }

    @Test fun noRedirectsOrUntrustedLabels() {
        assertTrue(runCatching { zone("Asia/Karachi", 302) }.isFailure)
        assertTrue(runCatching { zone("192.0.2.10") }.isFailure)
        assertTrue(runCatching { zone("Bad/Zone") }.isFailure)
    }
}
