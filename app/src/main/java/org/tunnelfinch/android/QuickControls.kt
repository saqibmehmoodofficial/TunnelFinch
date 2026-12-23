package org.tunnelfinch.android

import android.app.PendingIntent
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

internal fun Context.stopTunnelIntent(session: String) =
    Intent(this, TunnelService::class.java).setAction("STOP")
        .setData(Uri.fromParts("finch", session, null))

internal fun Context.stopButton(session: String): PendingIntent =
    PendingIntent.getService(this, 1, stopTunnelIntent(session), FLAGS)

private fun Context.openControls() = Intent(this, ControlActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

private fun Context.openTunnelFinch() = Intent(this, MainActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

private fun Context.hint(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

// Only a direct user gesture can open this non-exported activity. A cold start must
// load the default profile before asking Android to replace an existing VPN.
class ControlActivity : ComponentActivity() {
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) connect() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean("asking") == true) {
            asking = true
            return
        }
        lifecycleScope.launch {
            val prefs = withTimeoutOrNull(5000) { (application as TunnelFinchApp).settings.filterNotNull().first() }
            if (Connection.state.value.active) return@launch finish()
            if (prefs?.current == null) {
                startActivity(openTunnelFinch())
                hint("Save a default proxy to use this control.")
                finish()
                return@launch
            }
            try {
                val permission = VpnService.prepare(this@ControlActivity)
                if (permission == null) connect()
                else {
                    asking = true
                    consent.launch(permission)
                }
            } catch (_: Exception) {
                hint("Check VPN access in Android settings.")
                finish()
            }
        }
    }

    private var asking = false
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("asking", asking)
        super.onSaveInstanceState(outState)
    }

    private fun connect() {
        if (!Connection.state.value.active) {
            runCatching { startForegroundService(Intent(this, TunnelService::class.java)) }
                .onFailure { hint("Open TunnelFinch to start your VPN.") }
        }
        finish()
    }
}

internal fun widgetViews(context: Context, wide: Boolean, status: Status, prefs: Prefs?): RemoteViews {
    val phase = status.phase
    val on = phase == Phase.ON
    val type = prefs?.current?.type
    val toggle = if (status.active) context.stopButton(status.session)
        else PendingIntent.getActivity(context, 2, context.openControls(), FLAGS)
    val title = when {
        on && status.error != null -> "Routing error"
        status.active -> phase.title
        status.error != null -> "Connection failed"
        prefs != null && type == null -> "Add a proxy"
        else -> phase.title
    }
    val action = when (phase) {
        Phase.OFF -> if (prefs != null && type == null) "Set up TunnelFinch" else "Connect TunnelFinch"
        Phase.STARTING -> "Cancel connection"
        Phase.ON -> "Disconnect TunnelFinch"
        Phase.STOPPING -> "Disconnecting"
    }
    return RemoteViews(context.packageName, if (wide) R.layout.widget_status else R.layout.widget_power).apply {
        setImageViewResource(R.id.widget_toggle, when (phase) {
            Phase.ON -> R.drawable.ic_widget_on
            Phase.OFF -> R.drawable.ic_widget_power
            else -> R.drawable.ic_widget_busy
        })
        setContentDescription(R.id.widget_toggle, action)
        setOnClickPendingIntent(R.id.widget_toggle, toggle)
        if (wide) {
            setOnClickPendingIntent(R.id.widget_open, PendingIntent.getActivity(context, 3, context.openTunnelFinch(), FLAGS))
            setTextViewText(R.id.widget_title, title)
            setTextViewText(R.id.widget_detail, when {
                status.error != null -> "TunnelFinch · View logs"
                type != null -> "TunnelFinch · $type"
                else -> "TunnelFinch"
            })
            setTextViewText(R.id.widget_speed, if (on) status.speeds else "")
            setViewVisibility(R.id.widget_speed, if (on) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_detail, if (on) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_clock, if (on) View.VISIBLE else View.GONE)
            setChronometer(R.id.widget_clock, SystemClock.elapsedRealtime() - status.seconds * 1000,
                "%s", on)
        }
    }
}

abstract class TunnelFinchWidget(private val wide: Boolean) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val app = context.applicationContext as TunnelFinchApp
        manager.updateAppWidget(ids, widgetViews(app, wide, Connection.state.value, app.settings.value))
    }
}
class PowerWidget : TunnelFinchWidget(false)
class StatusWidget : TunnelFinchWidget(true)

// The launcher advances the clock. Only send a speed update when the displayed text changes.
internal fun TunnelFinchApp.observeWidgets() {
    var previous: Pair<Status, Pair<Protocol?, Boolean>>? = null
    combine(Connection.state, settings) { status, prefs ->
        Triple(status.copy(seconds = 0, up = 0, down = 0, upRate = 0, downRate = 0),
            prefs?.current?.type to (prefs != null), status.speeds)
    }.distinctUntilChanged().onEach { (status, profile, _) ->
        val manager = AppWidgetManager.getInstance(this)
        val providers = if (previous == (status to profile)) listOf(StatusWidget()) else listOf(PowerWidget(), StatusWidget())
        previous = status to profile
        for (provider in providers) {
            runCatching {
                val ids = manager.getAppWidgetIds(ComponentName(this, provider.javaClass))
                if (ids.isNotEmpty()) provider.onUpdate(this, manager, ids)
            }
        }
    }.launchIn(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
}

class TunnelFinchTile : TileService() {
    private var listening: Job? = null
    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = CoroutineScope(Dispatchers.Main.immediate).launch {
            Connection.state.map { it.phase to it.error }.distinctUntilChanged().collect { (phase, error) ->
                qsTile?.apply {
                    state = when (phase) {
                        Phase.ON -> Tile.STATE_ACTIVE
                        Phase.STOPPING -> Tile.STATE_UNAVAILABLE
                        else -> Tile.STATE_INACTIVE
                    }
                    label = "TunnelFinch"
                    val detail = if (error != null) "Connection failed" else phase.title
                    if (Build.VERSION.SDK_INT >= 29) subtitle = detail
                    contentDescription = "TunnelFinch, $detail"
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        listening?.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val before = Connection.state.value
        if (before.phase == Phase.STOPPING) return
        val click = Runnable {
            // Re-check after unlock, when a different session might already be running.
            if (before.session == Connection.state.value.session) {
                if (before.active) {
                    runCatching { startService(stopTunnelIntent(before.session)) }
                        .onFailure { hint("Open TunnelFinch to disconnect.") }
                } else if (!startIfReady()) launchSetup()
            }
        }
        if (isLocked) unlockAndRun(click) else click.run()
    }

    private fun startIfReady(): Boolean = runCatching {
        if ((application as TunnelFinchApp).settings.value?.current == null || VpnService.prepare(this) != null) false
        else startForegroundService(Intent(this, TunnelService::class.java)) != null
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    // The PendingIntent overload only exists on API 34+. Earlier Android needs the Intent overload.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchSetup() {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 2, openControls(), FLAGS))
        else startActivityAndCollapse(openControls())
    }
}

internal fun Context.addTunnelFinchTile() {
    val manual = "Swipe down twice, tap Edit and drag TunnelFinch into Quick Settings."
    if (Build.VERSION.SDK_INT < 33) return hint(manual)
    runCatching {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, TunnelFinchTile::class.java), "TunnelFinch", Icon.createWithResource(this, R.drawable.ic_status),
            mainExecutor
        ) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> hint("TunnelFinch added to Quick Settings.")
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> hint("TunnelFinch is already in Quick Settings.")
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit
                else -> hint(manual)
            }
        }
    }.onFailure { hint(manual) }
}

internal fun Context.pinTunnelFinchWidget(wide: Boolean) {
    val manual = "Long-press your home screen, choose Widgets and find TunnelFinch."
    val provider = if (wide) StatusWidget::class.java else PowerWidget::class.java
    val manager = AppWidgetManager.getInstance(this)
    if (!runCatching {
        manager.isRequestPinAppWidgetSupported && manager.requestPinAppWidget(ComponentName(this, provider), null, null)
    }.getOrDefault(false)) hint(manual)
}
