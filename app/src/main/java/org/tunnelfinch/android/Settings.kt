package org.tunnelfinch.android

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.core.graphics.drawable.toBitmap

internal fun Modifier.available(enabled: Boolean): Modifier = if (enabled) this else drawWithCache {
    val muted = Paint().apply {
        alpha = .55f
        colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    }
    onDrawWithContent {
        val canvas = drawContext.canvas
        canvas.saveLayer(Rect(Offset.Zero, size), muted)
        drawContent()
        canvas.restore()
    }
}

@Composable
fun SettingSwitch(title: String, details: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, change).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).available(enabled).padding(end = 12.dp)) {
            Text(title, style = type.titleMedium)
            Text(details, style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        Switch(checked, null, enabled = enabled, thumbContent = {
            AnimatedVisibility(checked, enter = scaleIn(spring(.54f, 520f)), exit = scaleOut()) {
                Icon(Icons.Rounded.Check, null, Modifier.size(16.dp))
            }
        })
    }
}

@Composable
private fun Group(title: String, body: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(top = 18.dp, bottom = 9.dp, start = 6.dp), color = colors.primary, style = type.titleSmall)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainerLowest)
        .padding(horizontal = 16.dp, vertical = 8.dp), content = body)
}

@Composable
internal fun Link(icon: ImageVector, title: String, detail: String, enabled: Boolean = true, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().available(enabled).clickable(enabled, onClick = click).padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(colors.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = colors.onSecondaryContainer)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = type.titleMedium)
            Text(detail, style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        Icon(if (enabled) Icons.Rounded.ChevronRight else Icons.Rounded.Lock, null, tint = colors.outline)
    }
}

@Composable
fun SettingsPage(prefs: Prefs, active: Boolean, save: (Prefs) -> Unit, apps: () -> Unit, help: () -> Unit) {
    var dialog by remember { mutableStateOf("") }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("Settings") {
            FilledTonalIconButton(onClick = help) { Icon(Icons.AutoMirrored.Rounded.MenuBook, "Help") }
        }
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 120.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Theme.entries.forEachIndexed { index, mode ->
                    val activeTheme = mode == prefs.theme
                    val background by animateColorAsState(if (activeTheme) colors.primary else colors.surfaceContainerLowest, label = "Theme")
                    val foreground by animateColorAsState(if (activeTheme) colors.onPrimary else colors.onSurface, label = "Theme label")
                    val tilt by animateFloatAsState(if (activeTheme) 0f else -16f, spring(.45f, 280f), label = "Theme tilt")
                    val corner by animateDpAsState(if (activeTheme) 34.dp else 20.dp, spring(.53f, 350f), label = "Theme corner")
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(corner)).background(background)
                        .clickable { save(prefs.copy(theme = mode)) }.padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(listOf(Icons.Rounded.BrightnessAuto, Icons.Rounded.LightMode, Icons.Rounded.DarkMode)[index],
                            null, Modifier.size(28.dp).rotate(tilt), tint = foreground)
                        Text(mode.label, Modifier.padding(top = 6.dp), style = type.labelLarge, color = foreground)
                    }
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                Box(Modifier.fillMaxWidth().padding(top = 6.dp).background(colors.surfaceContainerLowest, RoundedCornerShape(22.dp))
                    .padding(horizontal = 17.dp, vertical = 5.dp)) {
                    SettingSwitch("Wallpaper colors", "Match the colors on your device.", prefs.wallpaper) {
                        save(prefs.copy(wallpaper = it))
                    }
                }
            }
            Group("Proxy files") {
                TransferControls(prefs, active, save)
            }
            Group("Connection") {
                Link(Icons.Rounded.Apps, "App tunneling", if (active) "Disconnect to change routing" else prefs.route.label, !active, apps)
                HorizontalDivider(color = colors.outlineVariant.copy(.6f))
                Link(Icons.Rounded.Dns, "Default DNS", prefs.dns.label + if (active) " · Disconnect to change" else "", !active) {
                    dialog = "dns"
                }
                HorizontalDivider(color = colors.outlineVariant.copy(.6f))
                val socks = prefs.current?.type == Protocol.SOCKS5
                SettingSwitch("SOCKS5 UDP", when {
                    !socks -> "Select a SOCKS5 proxy to use UDP."
                    active -> "Disconnect to change UDP forwarding."
                    else -> "For calls and games. Requires UDP support from your proxy."
                }, socks && prefs.udp, socks && !active) { save(prefs.copy(udp = it)) }
                HorizontalDivider(color = colors.outlineVariant.copy(.6f))
                val status by Connection.state.collectAsState()
                Link(Icons.Rounded.AllInclusive, "Always-on VPN", when {
                    prefs.route != Route.ALL -> "Some apps are outside the tunnel"
                    status.lockdown == true -> "Android blocks connections without VPN"
                    status.lockdown == false -> "Blocking is off · Traffic can bypass a stopped VPN"
                    else -> "Set up Block connections without VPN"
                }) { dialog = "vpn" }
                HorizontalDivider(color = colors.outlineVariant.copy(.6f))
                SettingSwitch("Check before connecting", "Test example.com on port 443 through your proxy before starting the VPN.",
                    prefs.checkProxy, !active) { save(prefs.copy(checkProxy = it)) }
            }
            Group("Quick controls") {
                Link(Icons.Rounded.Tune, "Quick Settings tile", "Connect from the pull-down panel") { context.addTunnelFinchTile() }
                HorizontalDivider(color = colors.outlineVariant.copy(.6f))
                Link(Icons.Rounded.Notifications, "Status bar icon", "Manage the tunnel notification in Android") {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }.onFailure {
                        Toast.makeText(context, "Open Android Settings → Apps → TunnelFinch → Notifications.", Toast.LENGTH_LONG).show()
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(.6f))
                Link(Icons.Rounded.PowerSettingsNew, "Power widget", "1 × 1 · Tap to connect or disconnect") { context.pinTunnelFinchWidget(false) }
                HorizontalDivider(color = colors.outlineVariant.copy(.6f))
                Link(Icons.Rounded.Widgets, "Status widget", "3 × 1 · Live speeds, timer and power button") { context.pinTunnelFinchWidget(true) }
            }
            Group("Privacy & logs") {
                Text("New logs omit destination addresses. Clear older sessions in Logs if you previously recorded them.",
                    Modifier.padding(vertical = 12.dp), style = type.bodyMedium)
                HorizontalDivider(color = colors.outlineVariant.copy(.6f))
                Link(Icons.Rounded.History, "Keep session logs", if (prefs.retention == 1) "1 day" else "${prefs.retention} days") { dialog = "days" }
                HorizontalDivider(color = colors.outlineVariant.copy(.6f))
                Link(Icons.Rounded.Shield, "How TunnelFinch works", "Traffic, privacy and permissions") { dialog = "privacy" }
            }
            Group("About") {
                Link(Icons.AutoMirrored.Rounded.MenuBook, "Help", "Search topics and troubleshooting", click = help)
                Link(Icons.Rounded.Code, "TunnelFinch 1.5.0", "Open source · GPL-3.0-only") { dialog = "licenses" }
            }
        }
    }
    val dismiss = { dialog = "" }
    LaunchedEffect(active) { if (active && dialog == "dns") dismiss() }
    if (dialog == "dns" && !active) DnsDialog(prefs.dns, dismiss) {
        save(prefs.copy(dns = checkNotNull(it)))
        dismiss()
    }
    if (dialog == "days") AlertDialog(onDismissRequest = dismiss, title = { Text("Keep session logs") },
        text = { Column {
            Text("Older completed sessions are deleted when you change this setting or reopen TunnelFinch.")
            listOf(1, 7, 14, 30).forEach { n ->
                Row(Modifier.fillMaxWidth().clickable { save(prefs.copy(retention = n)); dismiss() }.padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(n == prefs.retention, null)
                    Text(if (n == 1) "1 day" else "$n days", Modifier.padding(start = 12.dp))
                }
            }
        } }, confirmButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
    if (dialog == "vpn") AlertDialog(onDismissRequest = dismiss, title = { Text("Always-on VPN") },
        text = { Text("Use All apps in App tunneling. Connect once to grant VPN access. In Android’s VPN settings, tap the gear next to TunnelFinch and turn on Always-on VPN. Android will start TunnelFinch with your default proxy.\n\nTo prevent traffic before connection and after a failure, enable Block connections without VPN. This can also block excluded apps and internet access if your proxy fails.") },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = {
            dismiss()
            runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }.onFailure {
                Toast.makeText(context, "Open Settings and search for VPN.", Toast.LENGTH_LONG).show()
            }
        }) { Text("Open VPN settings") } })
    if (dialog == "privacy" || dialog == "licenses") {
        val privacy = dialog == "privacy"
        AlertDialog(onDismissRequest = dismiss, title = { Text(if (privacy) "How TunnelFinch works" else "Licenses") },
            text = {
                val message = if (privacy) """
                    Selected apps use a local Android VPN. Proxy DNS lets the proxy resolve names. Other providers receive encrypted DNS requests through the proxy. General UDP needs a SOCKS5 server that supports it. TunnelFinch never sends unsupported traffic directly.

                    Use a trusted proxy. HTTPS protects the link to it. HTTP and SOCKS5 send proxy credentials without encryption. Your proxy sees your network IP and destinations. A proxy can disclose your IP. Your network may resolve the proxy hostname. Optional time zone suggestions contact ipapi.co through the proxy. TunnelFinch does not decrypt app traffic.

                    Before the VPN starts, normal routing applies. Connected means the local tunnel is running. If your proxy stops working, new requests fail and are logged. Android’s VPN settings control always-on and blocking.

                    Settings and profiles use Android Keystore encryption. Session events stay in app-private storage unless you export them. Logs never include passwords or packet contents. No ads or analytics.
                """.trimIndent() else remember { listOf("LICENSE", "original-MIT.txt", "native-notices.txt", "Apache-2.0.txt", "Google-Sans-Flex-OFL.txt").joinToString("\n\n") {
                    context.assets.open(it).bufferedReader().use { r -> r.readText() }
                } }
                Text(message, Modifier.verticalScroll(rememberScrollState()), style = type.bodyMedium)
            }, confirmButton = { TextButton(onClick = dismiss) { Text("Done") } })
    }
}

@Composable
internal fun DnsDialog(selected: Dns?, dismiss: () -> Unit, inherited: Dns? = null, choose: (Dns?) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (inherited == null) "Default DNS" else "DNS for this proxy") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Choose who looks up website addresses. Encrypted DNS requests travel through your proxy.",
                style = type.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 14.dp))
            if (inherited != null) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .background(if (selected == null) colors.primaryContainer else colors.surfaceContainerLowest)
                    .clickable(role = Role.RadioButton) { choose(null) }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected == null, null)
                    Text("Use default · ${inherited.label}", Modifier.padding(start = 12.dp), style = type.titleMedium)
                }
                Spacer(Modifier.height(8.dp))
            }
            Dns.entries.forEachIndexed { index, item ->
                val checked = selected == item
                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(groupShape(index, Dns.entries.size))
                    .background(if (checked) colors.primaryContainer else colors.surfaceContainerLowest)
                    .clickable(role = Role.RadioButton) { choose(item) }
                    .padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(checked, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(item.label, style = type.titleMedium)
                        Text(when (item) {
                            Dns.PROXY -> "Resolved by proxy"
                            Dns.ADGUARD -> "Encrypted · Filters ads and trackers"
                            Dns.QUAD9 -> "Encrypted · Blocks known threats"
                            else -> "Encrypted · DNS over HTTPS"
                        }, style = type.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

private data class Installed(val pkg: String, val title: String)

@Composable
fun AppPicker(prefs: Prefs, back: () -> Unit, locked: Boolean = false, save: (Prefs) -> Unit) {
    var route by remember { mutableStateOf(prefs.route) }
    var packages by remember { mutableStateOf(prefs.packages) }
    var search by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val pm = context.packageManager
    val apps by produceState<List<Installed>?>(null) {
        value = withContext(Dispatchers.IO) {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { Installed(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                .filter { it.pkg != context.packageName }.distinctBy { it.pkg }.sortedBy { it.title.lowercase() }
        }
    }
    val chosen = packages.intersect(apps.orEmpty().map { it.pkg }.toSet())
    Column(Modifier.fillMaxSize()) {
        Header("App tunneling", back)
        LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            item {
                Text("Choose which apps use the proxy. Other apps follow normal routing unless Android blocks connections outside the VPN.",
                    style = type.bodyMedium, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                Column(Modifier.background(colors.surfaceContainerLowest, RoundedCornerShape(20.dp))) {
                    Route.entries.forEach { mode ->
                        Row(Modifier.fillMaxWidth().clickable { route = mode }.animateContentSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(mode == route, null)
                            Text(mode.label, Modifier.padding(start = 14.dp), style = type.titleMedium)
                        }
                    }
                }
            }
            if (route != Route.ALL) {
                item {
                    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true,
                        placeholder = { Text("Search apps") }, shape = CircleShape)
                    Text("${chosen.size} selected · Apps with launcher icons", color = colors.onSurfaceVariant, style = type.labelLarge)
                    if (apps == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                items(apps.orEmpty().filter { it.title.contains(search, true) || it.pkg.contains(search, true) }, key = { it.pkg }) { app ->
                    val checked = app.pkg in packages
                    var bitmap by remember(app.pkg) { mutableStateOf<ImageBitmap?>(null) }
                    LaunchedEffect(app.pkg) {
                        bitmap = withContext(Dispatchers.IO) {
                            runCatching { pm.getApplicationIcon(app.pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                        }
                    }
                    Row(Modifier.fillMaxWidth().animateItem().toggleable(checked) {
                        packages = if (it) packages + app.pkg else packages - app.pkg
                    }.padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        bitmap?.let { Image(it, null, Modifier.size(38.dp)) }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(app.title, style = type.titleMedium)
                            Text(app.pkg, style = type.bodySmall, color = colors.onSurfaceVariant)
                        }
                        Checkbox(checked, null)
                    }
                }
            }
        }
        Button(onClick = { save(prefs.copy(route = route, packages = if (route == Route.ALL) emptySet() else chosen)) },
            enabled = !locked && (route == Route.ALL || chosen.isNotEmpty()), modifier = Modifier.fillMaxWidth().padding(20.dp).height(54.dp)) { Text(if (locked) "Disconnect to save" else "Save routing") }
    }
}
