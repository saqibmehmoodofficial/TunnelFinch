package org.tunnelfinch.android

import android.app.*
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import hev.htproxy.TProxyService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.io.File
import java.net.Socket
import java.util.UUID

enum class Phase(val title: String) {
    OFF("Disconnected"), STARTING("Connecting"), ON("Connected"), STOPPING("Disconnecting")
}
data class Status(
    val phase: Phase = Phase.OFF, val session: String = "", val error: String? = null,
    val seconds: Long = 0, val up: Long = 0, val down: Long = 0,
    val upRate: Long = 0, val downRate: Long = 0, val lockdown: Boolean? = null
) { val active get() = phase != Phase.OFF }
object Connection { val state = MutableStateFlow(Status()) }

class TunnelService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as TunnelFinchApp
    private var job: Job? = null
    @Volatile private var probe: Socket? = null
    private val state = Connection.state

    private fun foreground(message: String, title: String? = null) {
        val nm = getSystemService(NotificationManager::class.java)
        if (title == null) nm.createNotificationChannel(NotificationChannel("vpn", "Tunnel status", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = stopButton(state.value.session)
        val notification = Notification.Builder(this, "vpn")
            .setSmallIcon(R.drawable.ic_status).setContentTitle(title ?: "TunnelFinch").setContentText(message).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_SECRET).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Disconnect", stop).build()).build()
        if (title == null) startForeground(10, notification) else nm.notify(10, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            val requested = intent.data?.schemeSpecificPart
            if (job == null || requested == null || requested == state.value.session) disconnect()
            return START_NOT_STICKY
        }
        if (job != null) return START_STICKY
        val session = UUID.randomUUID().toString()
        state.value = Status(Phase.STARTING, session)
        foreground("Starting tunnel…")
        job = scope.launch(start = CoroutineStart.LAZY) {
            var error: String? = null
            try {
                val prefs = withTimeoutOrNull(6000) { app.settings.filterNotNull().first() }
                    ?: throw ProxyFailure("Couldn’t load the saved profile.")
                withContext(Dispatchers.IO) { runTunnel(session, prefs) }
            } catch (_: CancellationException) {
                // The user, system or notification requested disconnect.
            } catch (e: Exception) {
                if (isActive) error = e.safeReason()
            } catch (_: UnsatisfiedLinkError) {
                error = "Tunnel engine unavailable for this device."
            } finally {
                // Keep the entire transition on the main dispatcher. Switching back from
                // NonCancellable + IO to a cancelled job can discard the return to Main.
                withContext(NonCancellable) {
                    try {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                error?.let { app.journal.record(session, "Error", it) }
                                app.journal.record(session, "Info", "Session ended")
                            }
                        }
                    } finally {
                        job = null
                        if (state.value.session == session) {
                            state.value = Status(error = error)
                            try { stopForeground(STOP_FOREGROUND_REMOVE) }
                            finally { stopSelf() }
                        }
                    }
                }
            }
        }
        job?.start()
        return START_STICKY
    }

    private fun disconnect() {
        val running = job ?: return stopSelf()
        if (state.value.phase == Phase.STOPPING) return
        state.value = state.value.copy(phase = Phase.STOPPING)
        running.cancel()
        runCatching { probe?.close() }
    }

    override fun onRevoke() { scope.launch { disconnect() } }
    override fun onDestroy() {
        job?.cancel()
        runCatching { probe?.close() }
        scope.cancel()
        super.onDestroy()
    }

    private fun establish(prefs: Prefs): ParcelFileDescriptor {
        val builder = Builder().setSession("TunnelFinch").setMtu(1500)
            .addAddress("198.18.0.1", 32).addAddress("fd00:35::1", 128)
            .addDnsServer("198.18.0.2").addRoute("0.0.0.0", 0).addRoute("::", 0)
            .setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE))
        if (prefs.route != Route.ONLY) builder.addDisallowedApplication(packageName)
        if (prefs.route != Route.ALL) {
            var added = 0
            prefs.packages.filter { it != packageName }.forEach {
                try {
                    if (prefs.route == Route.ONLY) builder.addAllowedApplication(it)
                    else builder.addDisallowedApplication(it)
                    added++
                } catch (_: android.content.pm.PackageManager.NameNotFoundException) { /* uninstalled */ }
            }
            if (prefs.route == Route.ONLY && added == 0) throw ProxyFailure("Choose at least one installed app in Settings.")
        }
        return builder.establish() ?: throw ProxyFailure("VPN permission was revoked. Connect again to approve it.")
    }

    private suspend fun runTunnel(session: String, prefs: Prefs) {
        fun log(kind: String, message: String) = app.journal.record(session, kind, message)
        val profile = prefs.current ?: throw ProxyFailure("Add a default proxy in TunnelFinch first.")
        profile.error()?.let { throw ProxyFailure(it) }
        log("Info", "Starting ${profile.type} · ${prefs.route.label}")
        val route = ProxyRoute(getSystemService(ConnectivityManager::class.java), { prepare(this) == null }) { result ->
            val error = if (result == ProxyRoute.Result.UNAVAILABLE) ROUTE_ERROR else null
            state.update { current ->
                if (current.session == session && current.phase != Phase.STOPPING) current.copy(error = error)
                else current
            }
            when (result) {
                ProxyRoute.Result.NETWORK -> log("Info", "Proxy sockets bound to the active non-VPN network.")
                ProxyRoute.Result.PROTECTED -> log("Info", "Android protected the proxy socket.")
                ProxyRoute.Result.UNAVAILABLE -> log("Error", ROUTE_ERROR)
            }
        }
        fun routeTcp(socket: Socket) = route.apply({ protect(socket) }) { it.bindSocket(socket) }
        if (prefs.checkProxy) {
            log("Info", "Checking proxy access to example.com on port 443")
            val connection = currentCoroutineContext()
            try {
                Transport.open(profile, "example.com", 443) {
                    probe = it
                    connection.ensureActive()
                    if (!routeTcp(it)) throw ProxyFailure(ROUTE_ERROR)
                }.close()
            } finally { probe = null }
            log("Info", "Proxy check passed")
        }
        currentCoroutineContext().ensureActive()
        Bridge(profile, ::routeTcp, prefs.effectiveDns, prefs.udp, { socket ->
            route.apply({ protect(socket) }) { it.bindSocket(socket) }
        }, ::log).use { bridge ->
            val config = File(cacheDir, "tunnel.yml")
            config.writeText("""
                tunnel:
                  mtu: 1500
                socks5:
                  address: 127.0.0.1
                  port: ${bridge.port}
                  username: finch
                  password: '${bridge.secret}'
                  udp: tcp
                mapdns:
                  address: 198.18.0.2
                  port: 53
                  network: 100.64.0.0
                  netmask: 255.192.0.0
                  cache-size: 10000
                misc:
                  log-file: null
                  max-session-count: 128
            """.trimIndent().let { engineConfig(it, prefs.effectiveDns) })
            try {
                bridge.start()
                currentCoroutineContext().ensureActive()
                establish(prefs).use { tun ->
                    currentCoroutineContext().ensureActive()
                    if (!TProxyService.TProxyStartService(config.path, tun.fd))
                        throw ProxyFailure("Couldn’t start the tunnel engine.")
                    try {
                        delay(200)
                        val start = SystemClock.elapsedRealtime()
                        val meter = TrafficMeter(start)
                        var lastMessage = ""
                        val routing = if (profile.type == Protocol.SOCKS5 && prefs.udp) "TCP + SOCKS5 UDP" else "TCP only"
                        log("Info", "VPN established · ${prefs.effectiveDns.label} DNS · $routing")
                        while (currentCoroutineContext().isActive) {
                            if (!TProxyService.TProxyIsRunning()) throw ProxyFailure("Tunnel engine stopped.")
                            val now = SystemClock.elapsedRealtime()
                            val up = bridge.uploaded.get()
                            val down = bridge.downloaded.get()
                            val lockdown = if (android.os.Build.VERSION.SDK_INT >= 29)
                                runCatching { isLockdownEnabled }.getOrNull() else null
                            val (upRate, downRate) = meter.sample(now, up, down)
                            state.update { current ->
                                if (current.session != session || current.phase == Phase.STOPPING) current
                                else current.copy(phase = Phase.ON, lockdown = lockdown, seconds = (now - start) / 1000,
                                    up = up, down = down, upRate = upRate, downRate = downRate)
                            }
                            val snapshot = state.value
                            val message = snapshot.error ?: snapshot.speeds
                            if (snapshot.session == session && snapshot.phase == Phase.ON && message != lastMessage) {
                                val title = if (snapshot.error == null) "TunnelFinch · Connected · ${profile.type}" else "TunnelFinch · Routing error"
                                runCatching { foreground(message, title) }.onSuccess { lastMessage = message }
                            }
                            delay(1000)
                        }
                    } finally {
                        TProxyService.TProxyStopService()
                        log("Info", "Transferred ${bridge.uploaded.get()} B up · ${bridge.downloaded.get()} B down")
                    }
                }
            } finally { config.delete() }
        }
    }
}

// The native mapping block must be absent for DoH so the bridge receives real DNS packets.
internal fun engineConfig(template: String, dns: Dns): String =
    if (dns == Dns.PROXY) template else template.substringBefore("mapdns:") + "misc:" + template.substringAfter("misc:")
