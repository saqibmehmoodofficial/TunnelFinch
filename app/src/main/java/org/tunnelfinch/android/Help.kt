package org.tunnelfinch.android

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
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

import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalFocusManager

private data class Topic(val group: String, val icon: ImageVector, val question: String, val answer: String)

private val topics by lazy { listOf(
    Topic("Setup", Icons.Rounded.Dns, "Where do I get a proxy?",
        "Ask your provider or network administrator for the proxy type, hostname, port and any login details. TunnelFinch doesn’t provide servers. Choose a provider you trust, since they can see which destinations you connect to."),
    Topic("Setup", Icons.Rounded.AddCircle, "How do I connect for the first time?",
        "1. On Home, tap Add proxy and choose the type your provider gave you.\n\n2. Name the profile, enter the address without https:// or a path, and enter its port. Turn on authentication if needed.\n\n3. Tap Test, then Save proxy. On Home, tap the power symbol and approve Android’s VPN prompt. You can disconnect from Home or the notification."),
    Topic("Setup", Icons.Rounded.Lock, "HTTPS, SOCKS5 or HTTP?",
        "HTTPS encrypts the connection to the proxy and checks its certificate. Use its exact hostname. The usual port is 443.\n\nSOCKS5 forwards TCP and can resolve hostnames remotely. Its usual port is 1080. HTTP uses CONNECT, often on 8080. Both send proxy credentials without encryption. HTTPS websites still protect their own content.\n\nUse your provider’s specific port. HTTP and HTTPS support Basic authentication. SOCKS5 supports a username and password."),
    Topic("Setup", Icons.Rounded.FileDownload, "How do I import or back up proxies?",
        "Disconnect and open Settings → Proxy files. Export encrypts your profiles, logins and DNS choices with a password. Keep that password separately. Logs, app routing and appearance stay on this device.\n\nImport a .tfb backup or a UTF-8 text file with one URL per line, such as socks5://proxy.example.org:1080#Work. HTTP, HTTPS and SOCKS5 require an explicit port. Percent-encode special characters in login details. Text files expose passwords, so keep them private. Only import trusted servers.\n\nReview the list before importing. Exact duplicates are skipped. If you already have profiles, your default proxy and default DNS stay unchanged. Otherwise the backup restores both. The limit is 500 profiles and 1 MiB per file."),
    Topic("Setup", Icons.Rounded.CheckCircle, "How do I switch or delete profiles?",
        "Disconnect first. Tap a saved profile to set it as the default, or open its three-dot menu to edit or delete it. The first profile becomes the default automatically. If you delete the default, the first remaining profile takes its place."),
    Topic("Setup", Icons.Rounded.Swipe, "How do I navigate TunnelFinch?",
        "Tap a tab, slide your finger across the glass bar or swipe between pages. In Settings, choose System, Light or Dark. On Android 12 or later you can match your wallpaper. Android’s animation settings control motion."),
    Topic("Setup", Icons.Rounded.Widgets, "How do I add a home screen widget?",
        "Open Settings → Quick controls. Choose Power for a compact toggle, or Status for the connection timer. Confirm placement. You can also long-press the home screen and choose Widgets → TunnelFinch. Tap the power symbol to connect with your default proxy or disconnect. Tap the status text to open TunnelFinch."),
    Topic("Setup", Icons.Rounded.Tune, "Where is the Quick Settings tile?",
        "Open Settings → Quick controls → Quick Settings tile. On Android 13 or later, confirm Add. You can also swipe down twice, tap Edit and drag TunnelFinch into the panel. Unlock your phone to use the tile. Tap while connecting to cancel. If prompted, approve Android VPN access."),
    Topic("Routing", Icons.Rounded.Apps, "How do I choose apps to tunnel?",
        "Disconnect and open App tunneling. All apps covers the device except TunnelFinch. Only selected apps routes just the apps you check. Exclude selected apps routes everything else. Search by name or package, save routing, then reconnect. The picker shows apps with launcher icons."),
    Topic("Routing", Icons.Rounded.AllInclusive, "How do I keep TunnelFinch always on?",
        "Connect once to grant permission. Open Settings → Always-on VPN → Open VPN settings. Tap the gear beside TunnelFinch and enable Always-on VPN. Android starts TunnelFinch with your default profile. To stop automatic restarts, turn this off in the same place."),
    Topic("Routing", Icons.Rounded.Shield, "Can I block traffic outside the VPN?",
        "In Android’s VPN settings, enable Always-on VPN and then Block connections without VPN. This can also block excluded apps. Without blocking, normal routing applies before TunnelFinch starts and after it stops. While the tunnel is running, failed proxy requests do not switch to a direct connection."),
    Topic("Routing", Icons.Rounded.Schedule, "How do I match a proxy’s time zone?",
        "Disconnect and edit the proxy. Tap Suggest time zone. Only this action contacts ipapi.co through the proxy. The result estimates the exit location, may vary across connections and is not saved. A time zone change affects the entire phone and cannot prevent fingerprinting."),
    Topic("Routing", Icons.Rounded.Public, "How do I choose a DNS provider?",
        "Disconnect, then open Settings → Default DNS. In Add or Edit proxy, tap DNS for this proxy to override it. Use default follows future Settings changes. Proxy maps standard address requests to temporary addresses so your proxy can resolve names. Google, Cloudflare, AdGuard and Quad9 receive DNS over HTTPS through your proxy. AdGuard also filters ads and trackers. Quad9 blocks known threats.\n\nTunnelFinch uses the selected provider for the VPN’s DNS server. Your device still resolves the proxy address. Strict Android Private DNS and apps that use their own DNS may override this choice. If lookups fail, try Proxy. TunnelFinch won’t silently switch providers."),
    Topic("Routing", Icons.Rounded.Hub, "Why is UDP unavailable?",
        "HTTP and HTTPS CONNECT carry TCP. Browsers often try UDP first and then switch to TCP. Some calls and games require UDP. Select a SOCKS5 proxy, turn on SOCKS5 UDP in Settings and confirm your server supports UDP ASSOCIATE. Repeated unavailable UDP sessions are grouped in Logs. TunnelFinch never sends them directly."),
    Topic("Setup", Icons.Rounded.Speed, "Where do I see live speeds?",
        "While connected, Home, the tunnel notification and the Status widget show download (↓) and upload (↑) speeds in bytes per second. TunnelFinch samples proxy traffic about once a second. Excluded apps, proxy handshakes and DNS lookups handled by TunnelFinch are not counted. The compact Power widget stays a one-tap button."),
    Topic("Privacy", Icons.Rounded.VpnKey, "Why does Android ask for VPN access?",
        "TunnelFinch uses Android’s VPN interface to route selected traffic through your proxy. It doesn’t install certificates or decrypt websites. Android normally allows one active VPN per user or work profile. Notifications show connection status and a disconnect shortcut. To show the TunnelFinch icon while connected, open Settings → Quick controls → Status bar icon and allow notifications. Android controls which icons appear."),
    Topic("Privacy", Icons.Rounded.Key, "Where are my passwords stored?",
        "Profiles and settings are encrypted on your device with an Android Keystore key. Android automatic backups are disabled. Manual exports use your backup password. App data is lost if you uninstall TunnelFinch or clear storage. The proxy editor blocks screenshots. Passwords, traffic contents and HTTP headers are excluded from session logs."),
    Topic("Privacy", Icons.Rounded.History, "How do I read and export logs?",
        "Logs lists events newest first. Choose a session by time, search or filter by type. TCP numbers link the open and close events of one stream. Load older events at the bottom.\n\nDownload exports the whole session in time order, even with a filter on. The trash button clears completed sessions. Settings controls retention. New sessions omit destination addresses. Clear old logs if they contain sensitive addresses. Review exported files before sharing."),
    Topic("Troubleshooting", Icons.Rounded.Speed, "What does the connection test check?",
        "Test asks your proxy to open a connection to example.com on port 443. It doesn’t fetch a page. The time includes the connection and handshake. If your provider restricts that destination, you can disable Check before connecting in Settings and test an allowed site in your browser."),
    Topic("Troubleshooting", Icons.Rounded.WifiOff, "Why can’t I connect?",
        "Check your internet connection, server type, address, port and login. A 407 error usually means an HTTP authentication problem. A TLS error can indicate a wrong hostname, invalid certificate or incorrect device clock. Confirm the details with your provider. If another VPN is always on, check Android’s VPN settings."),
    Topic("Troubleshooting", Icons.Rounded.NetworkCheck, "Connected, but pages won’t load?",
        "Connected means the local tunnel is running. Check the latest errors in Logs. Confirm the app is included and your proxy allows the destination port. Try reconnecting after a network change. Strict private DNS and UDP-only apps may be incompatible.\n\nHome counts data relayed since connection, excluding the initial test and protocol overhead.")
) }

@Composable
fun HelpPage(back: () -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf("All") }
    var open by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val list = rememberLazyListState()
    val results = topics.filter {
        (group == "All" || group == it.group) && ("${it.question} ${it.answer}").contains(search.trim(), true)
    }
    LaunchedEffect(group, search) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize()) {
        Header("Help", back)
        OutlinedTextField(search, {
            search = it
            group = "All"
        }, Modifier.fillMaxWidth().padding(horizontal = 18.dp), placeholder = { Text("Search help") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = CircleShape, singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Transparent,
                unfocusedContainerColor = colors.surfaceContainerHigh),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            trailingIcon = { if (search.isNotEmpty()) IconButton(onClick = { search = "" }) { Icon(Icons.Rounded.Close, "Clear search") } })
        LazyRow(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("All") + topics.map { it.group }.distinct()) { category ->
                FilterChip(group == category, { group = category; focus.clearFocus() }, { Text(category) }, shape = CircleShape)
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (results.isEmpty()) item {
                Text("No results. Try “VPN”, “port” or “logs”.", Modifier.padding(18.dp), color = colors.onSurfaceVariant)
                TextButton(onClick = { search = ""; group = "All" }) { Text("Show all topics") }
            }
            itemsIndexed(results, key = { _, it -> it.question }) { i, topic ->
                val expanded = open == topic.question
                val rotation by animateFloatAsState(if (expanded) 180f else 0f, spring(.68f, 450f), label = "Answer")
                val tone by animateColorAsState(if (expanded) colors.primaryContainer else colors.surfaceContainerLowest, label = "Topic")
                Column(Modifier.fillMaxWidth().clip(groupShape(i, results.size)).background(tone)) {
                    Row(Modifier.fillMaxWidth().semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                        .clickable {
                            focus.clearFocus()
                            open = if (expanded) "" else topic.question
                        }.padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(topic.icon, null, tint = colors.primary)
                        Text(topic.question, Modifier.weight(1f).padding(horizontal = 14.dp), style = type.titleSmall)
                        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.rotate(rotation))
                    }
                    AnimatedVisibility(expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                        Text(topic.answer, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 20.dp), style = type.bodyLarge,
                            color = colors.onPrimaryContainer)
                    }
                }
            }
        }
    }
}

fun groupShape(index: Int, size: Int): RoundedCornerShape {
    val upper = if (index == 0) 27.dp else 6.dp
    val lower = if (index == size - 1) 27.dp else 6.dp
    return RoundedCornerShape(upper, upper, lower, lower)
}
