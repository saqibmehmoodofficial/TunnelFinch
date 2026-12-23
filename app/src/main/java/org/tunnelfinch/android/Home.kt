package org.tunnelfinch.android

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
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

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import java.util.Locale
import kotlin.math.*

private fun quantity(bytes: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var amount = bytes.toDouble()
    var i = 0
    while (amount >= 1024 && i < units.lastIndex) { amount /= 1024; i++ }
    return if (i == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", amount, units[i])
}
private fun duration(t: Long) = String.format(Locale.US, "%02d:%02d:%02d", t / 3600, t / 60 % 60, t % 60)

@Composable
fun Home(prefs: Prefs, status: Status, save: (Prefs) -> Unit, edit: (Profile) -> Unit,
         toggle: () -> Unit, apps: () -> Unit, help: () -> Unit) {
    val selected = prefs.current
    var deleting by remember { mutableStateOf<Profile?>(null) }
    val add = { edit(Profile()) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            Row(Modifier.fillMaxWidth().height(80.dp).padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Mark()
                Spacer(Modifier.weight(1f))
                FilledTonalButton(onClick = help, contentPadding = PaddingValues(horizontal = 15.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Help")
                }
            }
        }
        item {
            ControlPanel(status, selected) {
                if (selected == null && !status.active) add() else toggle()
            }
        }
        status.error?.let { message ->
            item { Text(message, Modifier.padding(top = 10.dp), color = colors.error, style = type.bodyMedium) }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).clip(groupShape(1, 2)).available(!status.active)
                .background(colors.surfaceContainerLowest).clickable(enabled = !status.active, onClick = apps)
                .padding(horizontal = 16.dp, vertical = 17.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Apps, null, tint = colors.primary)
                Text("App tunneling", Modifier.weight(1f).padding(start = 12.dp), style = type.titleSmall)
                Text(when (prefs.route) {
                    Route.ALL -> "All apps"
                    Route.ONLY -> "${prefs.packages.size} included"
                    Route.EXCEPT -> "${prefs.packages.size} excluded"
                }, color = colors.onSurfaceVariant, style = type.bodyMedium)
                Icon(if (status.active) Icons.Rounded.Lock else Icons.Rounded.ChevronRight, null, tint = colors.outline, modifier = Modifier.size(20.dp))
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("My proxies", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, style = type.titleLarge)
                if (selected != null) Button(onClick = add, enabled = !status.active,
                    contentPadding = PaddingValues(horizontal = 15.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Add proxy")
                }
            }
        }
        if (selected == null) item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainerLowest)
                .padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.Dns, null, Modifier.size(36.dp), tint = colors.primary)
                Spacer(Modifier.height(10.dp))
                Text("Add your first proxy", style = type.titleMedium)
                Text("Use the server details from your provider.", Modifier.padding(top = 4.dp, bottom = 14.dp),
                    textAlign = TextAlign.Center, style = type.bodyMedium, color = colors.onSurfaceVariant)
                Button(onClick = add, enabled = !status.active) { Icon(Icons.Rounded.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text("Add proxy") }
            }
        }
        itemsIndexed(prefs.profiles, key = { _, it -> it.id }) { index, profile ->
            val active = selected?.id == profile.id
            var menu by remember { mutableStateOf(false) }
            val select = { save(prefs.copy(selected = profile.id)) }
            val shape = groupShape(index, prefs.profiles.size)
            val tone by animateColorAsState(if (active) colors.primaryContainer else colors.surfaceContainerLowest, tween(350), label = "Profile")
            val rounding by animateDpAsState(if (active) 15.dp else 25.dp, spring(.56f, 450f), label = "Profile shape")
            Row(Modifier.fillMaxWidth().animateItem().padding(bottom = 4.dp).clip(shape).available(!status.active)
                .background(tone)
                .clickable(enabled = !status.active, onClickLabel = "Make default", onClick = select)
                .padding(start = 15.dp, end = 3.dp, top = 15.dp, bottom = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                val socks = profile.type == Protocol.SOCKS5
                Box(Modifier.size(46.dp).background(when {
                    active -> colors.primary
                    socks -> colors.tertiaryContainer
                    else -> colors.secondaryContainer
                }, RoundedCornerShape(rounding)),
                    contentAlignment = Alignment.Center) {
                    Icon(when (profile.type) {
                        Protocol.SOCKS5 -> Icons.Rounded.Hub
                        Protocol.HTTPS -> Icons.Rounded.Lock
                        Protocol.HTTP -> Icons.Rounded.Language
                    }, null, tint = if (active) colors.onPrimary else if (socks) colors.onTertiaryContainer else colors.onSecondaryContainer)
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(profile.name, Modifier.weight(1f, fill = false), style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        AnimatedVisibility(active, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) { Text("Default", Modifier.padding(start = 8.dp).background(colors.primary, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 2.dp), style = type.labelSmall, color = colors.onPrimary) }
                    }
                    Text("${profile.type}  ·  ${(profile.dnsOverride ?: prefs.dns).label} DNS", color = colors.onSurfaceVariant,
                        style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    IconButton(onClick = { menu = true }, enabled = !status.active) { Icon(Icons.Rounded.MoreVert, "Options for ${profile.name}") }
                    DropdownMenu(menu && !status.active, { menu = false }) {
                        if (!active) DropdownMenuItem({ Text("Make default") }, { menu = false; select() })
                        DropdownMenuItem({ Text("Edit proxy") }, { menu = false; edit(profile) })
                        DropdownMenuItem({ Text("Delete", color = colors.error) }, { menu = false; deleting = profile })
                    }
                }
            }
        }
        if (status.active) item { Text("Disconnect to change proxies or app routing.", color = colors.onSurfaceVariant, style = type.bodySmall) }
    }
    LaunchedEffect(status.active) { if (status.active) deleting = null }
    deleting?.let { p -> AlertDialog(onDismissRequest = { deleting = null },
        title = { Text("Delete ${p.name}?") }, text = { Text("This removes the saved proxy and its credentials.") },
        confirmButton = { TextButton(onClick = { if (!status.active) save(prefs.remove(p)); deleting = null }) { Text("Delete", color = colors.error) } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }) }
}

@Composable
private fun ControlPanel(status: Status, profile: Profile?, toggle: () -> Unit) {
    val on = status.phase == Phase.ON
    val busy = status.phase == Phase.STARTING || status.phase == Phase.STOPPING
    val ink by animateColorAsState(if (on) colors.tertiary else colors.primary, tween(450), label = "Signal color")
    val base by animateColorAsState(if (on) colors.tertiaryContainer else colors.primaryContainer, tween(480), label = "Connection")
    val label = if (on) colors.onTertiaryContainer else colors.onPrimaryContainer
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val scale by animateFloatAsState(if (pressed) .86f else if (busy) .92f else 1f, spring(.45f, 540f), label = "Press")
    val connected by animateFloatAsState(if (on) 1f else 0f, spring(.64f, 130f), label = "Connect")
    Column(Modifier.fillMaxWidth().clip(groupShape(0, 2)).background(base).padding(top = 10.dp, bottom = 17.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(152.dp), contentAlignment = Alignment.Center) {
            val loop = rememberInfiniteTransition(label = "Signal")
            val phase by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(6400, easing = LinearEasing)), label = "Signal flow")
            Canvas(Modifier.fillMaxSize()) {
                val a = phase * 2f * PI.toFloat()
                val radius = 68.dp.toPx() * scale
                val side = center.x - radius
                // Two dotted routes bend toward the power switch. Each packet travels along its own route.
                for (sign in listOf(-1, 1)) {
                    fun point(x: Float): Offset {
                        val y = sin(x * 5.6f + sign * .8f + .29f * sin(a)) * (18 + 9 * connected)
                        return Offset(center.x + sign * (radius + side * x), center.y + y.dp.toPx())
                    }
                    for (i in 0..15) drawCircle(ink.copy(.42f), 1.6.dp.toPx(), point(i / 15f))
                    val x = if (sign > 0) phase else 1 - phase
                    drawCircle(ink, 4.dp.toPx() * sin(PI.toFloat() * x), point(x))
                    val star = center + Offset(sign * size.width * .34f, sign * 45.dp.toPx())
                    val d = (8 + 2 * sin(a + sign)).dp.toPx()
                    val path = Path().apply {
                        moveTo(star.x, star.y - d)
                        quadraticTo(star.x, star.y, star.x + d, star.y)
                        quadraticTo(star.x, star.y, star.x, star.y + d)
                        quadraticTo(star.x, star.y, star.x - d, star.y)
                        quadraticTo(star.x, star.y, star.x, star.y - d)
                    }
                    drawPath(path, ink.copy(.74f))
                    drawCircle(ink.copy(.35f), 3.dp.toPx(), center + Offset(sign * size.width * .26f, -sign * 35.dp.toPx()))
                }
                // The scalloped surround softens into a round halo when the tunnel is active.
                val petals = Path()
                for (i in 0..240) {
                    val t = i * PI.toFloat() / 120f
                    val r = radius * (1f + (.062f - .047f * connected) * cos(12f * t + a + connected * 4f))
                    val x = center.x + cos(t) * r
                    val y = center.y + sin(t) * r
                    if (i == 0) petals.moveTo(x, y) else petals.lineTo(x, y)
                }
                petals.close()
                drawPath(petals, ink.copy(.17f))
                if (on) drawCircle(ink.copy(.6f * (1 - phase)), (54 + 22 * phase).dp.toPx(), style = Stroke(2.dp.toPx()))
            }
            Box(Modifier.size(105.dp).scale(scale).clip(CircleShape).background(ink)
                .clickable(interactionSource = interactions, indication = LocalIndication.current, role = Role.Button,
                    enabled = status.phase != Phase.STOPPING) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    toggle()
                }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PowerSettingsNew, if (status.active) "Disconnect" else if (profile == null) "Add proxy" else "Connect",
                    Modifier.size(53.dp).rotate(connected * 360f), tint = if (on) colors.onTertiary else colors.onPrimary)
            }
            if (busy) CircularProgressIndicator(Modifier.size(113.dp), strokeWidth = 3.dp)
        }
        AnimatedContent(status.phase, transitionSpec = {
            (fadeIn() + slideInVertically { it / 2 }).togetherWith(fadeOut() + slideOutVertically { -it / 2 })
        }, label = "Connection status") {
            Text(if (it == Phase.ON && status.error != null) "Routing error" else it.title, style = type.headlineMedium, color = label)
        }
        Crossfade(when {
            status.active -> if (on) status.speeds else profile?.name.orEmpty()
            profile == null -> "Add a proxy to get started"
            else -> "Tap to connect to ${profile.name}"
        }, label = "Connection hint") {
            Text(it, style = type.bodyMedium, color = label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(Triple(Icons.Rounded.SouthWest, "Download", quantity(status.down)),
            Triple(Icons.Rounded.Schedule, "Duration", duration(status.seconds)),
            Triple(Icons.Rounded.NorthEast, "Upload", quantity(status.up))).forEach { (icon, title, value) ->
            Column(Modifier.weight(1f).background(colors.surfaceContainerLowest, RoundedCornerShape(6.dp)).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, Modifier.size(15.dp), tint = colors.primary)
                    Text(title, Modifier.padding(start = 4.dp), style = type.labelMedium, color = colors.onSurfaceVariant)
                }
                AnimatedContent(value, label = "Transfer value", transitionSpec = {
                    (slideInVertically(tween(220)) { it / 3 } + fadeIn()).togetherWith(fadeOut(tween(120)))
                }) { Text(it, style = type.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1) }
            }
        }
    }
}
