package org.tunnelfinch.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.service.quicksettings.Tile
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowVpnService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickControlsTest {
    @Test fun bothWidgetSizesRouteTapsAndShowState() {
        val app = RuntimeEnvironment.getApplication() as TunnelFinchApp
        val prefs = Prefs().save(Profile(name = "Private", host = "secret.test"), true)
        val dir = File("build/screens").apply { mkdirs() }
        for (wide in listOf(false, true)) for (phase in Phase.entries) {
            val on = phase == Phase.ON
            val current = Status(phase, if (phase == Phase.OFF) "" else "session", seconds = 811, downRate = 3450000, upRate = 120000)
            val view = widgetViews(app, wide, current, prefs).apply(app, FrameLayout(app))
            val width = if (wide) 476 else 136
            val height = 136
            fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
            view.measure(exact(width), exact(height))
            view.layout(0, 0, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "widget-$wide-$phase.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (wide) {
                assertEquals(phase.title, view.findViewById<TextView>(R.id.widget_title).text)
                assertEquals(on, view.findViewById<View>(R.id.widget_clock).visibility == View.VISIBLE)
                val rates = view.findViewById<TextView>(R.id.widget_speed)
                assertEquals(on, rates.visibility == View.VISIBLE)
                if (on) assertEquals("↓ 3.5 MB/s   ↑ 120 KB/s", rates.text.toString())
                assertFalse(view.findViewById<TextView>(R.id.widget_detail).text.contains("Private"))
                assertTrue(view.findViewById<View>(R.id.widget_open).performClick())
                assertEquals(MainActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
            }
            assertTrue(view.findViewById<View>(R.id.widget_toggle).performClick())
            if (current.active) {
                val stop = shadowOf(app).nextStartedService
                assertEquals("STOP", stop.action)
                assertEquals("session", stop.data?.schemeSpecificPart)
            } else assertEquals(ControlActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
        }
    }

    @Test fun quickConnectRequiresSavedProfileAndPermission() {
        val app = RuntimeEnvironment.getApplication() as TunnelFinchApp
        for (n in 1..200) {
            if (app.settings.value != null) break
            Thread.sleep(5)
        }
        assertNotNull(app.settings.value)
        ShadowVpnService.setPrepareResult(null)
        app.settings.value = Prefs()
        val setup = Robolectric.buildActivity(ControlActivity::class.java).create()
        assertEquals(MainActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
        assertNull(shadowOf(app).nextStartedService)
        setup.destroy()
        app.settings.value = Prefs().save(Profile(name = "A", host = "example.org"), true)
        ShadowVpnService.setPrepareResult(android.content.Intent("consent"))
        val permission = Robolectric.buildActivity(ControlActivity::class.java).create()
        assertEquals("consent", shadowOf(permission.get()).nextStartedActivityForResult.intent.action)
        assertNull(shadowOf(app).nextStartedService)
        permission.destroy()
        ShadowVpnService.setPrepareResult(null)
        val ready = Robolectric.buildActivity(ControlActivity::class.java).create()
        assertEquals(TunnelService::class.java.name, shadowOf(app).nextStartedService.component?.className)
        ready.destroy()
    }

    @Test fun panelTileTracksConnectionAndDisconnects() {
        val controller = Robolectric.buildService(TunnelFinchTile::class.java).create()
        val tile = controller.get()
        val app = tile.application as TunnelFinchApp
        try {
            shadowOf(tile).setLocked(false)
            tile.onStartListening()
            assertEquals(Tile.STATE_INACTIVE, tile.qsTile.state)
            Connection.state.value = Status(Phase.ON, "panel")
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Tile.STATE_ACTIVE, tile.qsTile.state)
            tile.onClick()
            assertEquals("panel", shadowOf(app).nextStartedService.data?.schemeSpecificPart)
            Connection.state.value = Status(Phase.STOPPING, "panel")
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Tile.STATE_UNAVAILABLE, tile.qsTile.state)
            Connection.state.value = Status()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Tile.STATE_INACTIVE, tile.qsTile.state)
            ShadowVpnService.setPrepareResult(null)
            app.settings.value = Prefs().save(Profile(name = "A", host = "example.org"), true)
            tile.onClick()
            assertEquals(TunnelService::class.java.name, shadowOf(app).nextStartedService.component?.className)
        } finally {
            tile.onStopListening()
            // Robolectric 4.14 ShadowTileService is not a ShadowService. Stop listening directly.
            Connection.state.value = Status()
        }
    }
}
