package org.tunnelfinch.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xhdpi")
class RenderTest {
    @Test fun renderScreens() {
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        val p = Profile(name = "London office", host = "lon.example.org")
        val prefs = Prefs(introSeen = true).save(p, true)
            .save(Profile(name = "Home server", type = Protocol.SOCKS5, host = "home.example.org"), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val app = activity.application as TunnelFinchApp
        val view = activity.window.decorView
        val dir = File("build/screens").apply { mkdirs() }
        fun waitForFrames(ms: Long) {
            shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
        }
        fun capture(name: String) {
            val target = if (name == "dns") checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView else view
            val bitmap = Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
            target.draw(Canvas(bitmap))
            check(bitmap.width > 0 && bitmap.height > 0)
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        fun slide(start: Float, end: Float, y: Float = 824f) {
            val t = SystemClock.uptimeMillis()
            fun touch(action: Int, x: Float) {
                val ev = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, x * 2, y * 2, 0)
                activity.dispatchTouchEvent(ev)
                ev.recycle()
                waitForFrames(32)
            }
            touch(MotionEvent.ACTION_DOWN, start)
            if (start != end) for (n in 1..22) {
                touch(MotionEvent.ACTION_MOVE, start + (end - start) * n / 22)
                if (n == 11) capture("slide")
            }
            touch(MotionEvent.ACTION_UP, end)
            repeat(30) { waitForFrames(32) }
        }
        fun snap(name: String, night: Boolean = false, content: @androidx.compose.runtime.Composable () -> Unit) {
            activity.setContent {
                TunnelFinchTheme(night) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.padding(top = 28.dp, bottom = 18.dp)) { content() }
                    }
                }
            }
            repeat(30) { waitForFrames(32) }
            capture(name)
        }
        snap("welcome") { Onboarding {} }
        snap("empty") { TunnelFinchRoot(Prefs(introSeen = true), Status(), app, {}, {}) }
        val database = app.journal
        database.record("demo", "Info", "Starting HTTPS · All apps")
        database.record("demo", "Info", "Proxy check passed")
        database.record("demo", "Info", "VPN established · Proxy DNS · TCP only")
        database.record("demo", "TCP", "#1 Opening · port 443")
        database.record("demo", "TCP", "#1 Established")
        snap("home") { TunnelFinchRoot(prefs, Status(), app, {}, {}) }
        repeat(24) { waitForFrames(32) }
        slide(86f, 206f)
        capture("logs")
        slide(206f, 326f)
        capture("settings")
        slide(86f, 86f)
        slide(350f, 350f, 68f)
        capture("help")
        slide(175f, 175f, 228f)
        capture("answer")
        check(!File(dir, "help.png").readBytes().contentEquals(File(dir, "answer.png").readBytes()))
        check(!File(dir, "logs.png").readBytes().contentEquals(File(dir, "settings.png").readBytes()))
        snap("connected", true) { TunnelFinchRoot(prefs, Status(Phase.ON, seconds = 843, up = 2450132, down = 30902314, downRate = 3450000, upRate = 120000), app, {}, {}) }
        snap("locked") { SettingsPage(prefs, true, {}, {}, {}) }
        snap("dns") { DnsDialog(Dns.CLOUDFLARE, {}) {} }
        snap("editor") { ProfileEditor(Profile(), prefs, {}) { _, _ -> } }
        snap("apps") { AppPicker(prefs, {}) {} }
        database.clear()
        controller.pause().stop().destroy()
    }
}
