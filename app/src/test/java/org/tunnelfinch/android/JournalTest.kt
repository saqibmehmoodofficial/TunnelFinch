package org.tunnelfinch.android

import java.io.StringWriter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JournalTest {
    @Test fun roundTripProfilesAndRouting() {
        val data = Prefs(route = Route.ONLY, packages = setOf("org.example.browser"),
            introSeen = true, theme = Theme.DARK, checkProxy = false, dns = Dns.ADGUARD, udp = false)
            .save(Profile(name = "A", host = "a.test", user = "test", password = "fixture"), true)
            .save(Profile(name = "B", host = "b.test", type = Protocol.SOCKS5), true)
        assertEquals(data, Prefs.parse(data.json()))
        val legacy = org.json.JSONObject(data.json()).apply { remove("dns"); remove("udp") }
        assertEquals(data.copy(dns = Dns.PROXY, udp = true), Prefs.parse(legacy.toString()))
    }

    @Test fun sessionIsolationFilteringExportAndClear() {
        val app = RuntimeEnvironment.getApplication() as TunnelFinchApp
        val db = app.journal
        val previous = Connection.state.value
        try {
            db.record("past", "Info", "Session ended")
            Connection.state.value = Status(Phase.ON, session = "live")
            db.record("live", "Info", "Connected")
            repeat(155) { db.record("live", "TCP", "Stream $it opened") }
            db.record("live", "Error", "Timeout")
            db.record("expired", "Info", "Old session")
            db.writableDatabase.execSQL("UPDATE events SET time=1 WHERE session=?", arrayOf("expired"))
            db.prune(7)
            assertEquals(listOf("live", "past"), db.sessions().map { it.id })
            assertEquals(157, db.sessions().first().count)
            assertEquals("Timeout", db.events("live", "", "", 150).first().message)
            assertEquals(150, db.events("live", "TCP", "", 150).size)
            assertEquals(155, db.events("live", "TCP", "OPENED", 300).size)
            assertTrue(db.events("past", "TCP", "", 300).isEmpty())
            val export = StringWriter()
            db.export("live", export)
            val lines = export.toString().lines().filter(String::isNotEmpty)
            assertEquals(157, lines.size)
            assertTrue(lines.first().endsWith("[Info] Connected"))
            assertTrue(lines.last().endsWith("[Error] Timeout"))
            db.clear()
            assertEquals("live", db.sessions().single().id)
        } finally {
            Connection.state.value = previous
            db.clear()
        }
    }
}
