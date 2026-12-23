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

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.flow.conflate

@Composable
fun Logs(journal: Journal, live: String) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf(false) }
    var sessions by remember { mutableStateOf<List<Session>>(emptyList()) }
    var filter by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var exportId by rememberSaveable { mutableStateOf("") }
    var revision by remember { mutableLongStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { journal.export(exportId, it) }
                }.isSuccess
            }
            Toast.makeText(context, if (ok) "Session exported" else "Couldn’t export session", Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(journal) {
        journal.revision.collect {
            sessions = withContext(Dispatchers.IO) { journal.sessions() }
            ready = true
            revision = it
            delay(500)
        }
    }
    val current = sessions.find { it.id == chosen } ?: sessions.firstOrNull()
    var limit by remember(current?.id, query, filter) { mutableIntStateOf(150) }
    var loaded by remember(current?.id, filter, query) { mutableStateOf(false) }
    var rows by remember(current?.id, filter, query) { mutableStateOf<List<Event>>(emptyList()) }
    LaunchedEffect(current?.id, revision, filter, query, limit) {
        if (current != null) {
            rows = withContext(Dispatchers.IO) { journal.events(current.id, filter, query, limit + 1) }
            loaded = true
        }
    }
    Column(Modifier.fillMaxSize()) {
        Header("Logs") {
            IconButton(onClick = { searching = !searching; query = "" }, enabled = current != null) {
                Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, "Search logs")
            }
            IconButton(onClick = {
                if (current != null) {
                    exportId = current.id
                    export.launch("TunnelFinch-${timestamp(current.start, "yyyyMMdd-HHmmss")}.txt")
                }
            }, enabled = current != null) { Icon(Icons.Rounded.FileDownload, "Export full session") }
            IconButton(onClick = { clear = true }, enabled = sessions.any { it.id != live }) {
                Icon(Icons.Rounded.DeleteOutline, "Clear previous sessions")
            }
        }
        if (!ready) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        } else if (current == null) {
            Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 36.dp).padding(bottom = 100.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(92.dp).background(colors.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Rounded.ReceiptLong, null, Modifier.size(44.dp), tint = colors.primary)
                }
                Spacer(Modifier.height(20.dp))
                Text("No sessions yet", style = type.headlineSmall)
                Text("Connect a proxy to see a timeline of events, transfers and errors here.", Modifier.padding(top = 8.dp),
                    textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 120.dp)) {
                item {
                    Box {
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(colors.secondaryContainer)
                            .clickable { menu = true }.padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Schedule, null, tint = colors.primary)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(if (live == current.id) "Live session" else timestamp(current.start, "EEE, MMM d · yyyy"),
                                    style = type.titleMedium)
                                Text("${timestamp(current.start, "HH:mm:ss")} – ${if (live == current.id) "now" else timestamp(current.end, "HH:mm:ss")}  ·  ${current.count} events",
                                    style = type.bodySmall)
                            }
                            Icon(Icons.Rounded.ExpandMore, "Select session")
                        }
                        DropdownMenu(menu, { menu = false }, modifier = Modifier.heightIn(max = 390.dp)) {
                            sessions.forEachIndexed { i, s ->
                                DropdownMenuItem(text = { Text(timestamp(s.start, "MMM d · HH:mm:ss") + if (live == s.id) "  ·  Live" else "") },
                                    onClick = { chosen = if (i == 0) null else s.id; menu = false })
                            }
                        }
                    }
                    AnimatedVisibility(searching) { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 12.dp),
                        placeholder = { Text("Search events") }, shape = CircleShape, singleLine = true) }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf("", "Info", "TCP", "UDP", "Warn", "Error").forEach { kind ->
                            FilterChip(selected = filter == kind, onClick = { filter = kind }, label = { Text(kind.ifEmpty { "All" }) })
                        }
                    }
                    if (loaded && rows.isEmpty()) Text("No matching events", color = colors.onSurfaceVariant)
                }
                itemsIndexed(rows.take(limit), key = { _, event -> event.id }) { index, e ->
                    val color = when (e.kind) {
                        "Error" -> colors.error
                        "Warn" -> if (dark) Color(0xFFFFCA80) else Color(0xFF8C5200)
                        "TCP", "UDP" -> colors.tertiary
                        else -> colors.primary
                    }
                    Row(Modifier.fillMaxWidth().animateItem().padding(bottom = 3.dp)
                        .background(colors.surfaceContainerLowest, groupShape(index, minOf(limit, rows.size))).padding(15.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(39.dp).background(color.copy(.12f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(when (e.kind) {
                                "Error" -> Icons.Rounded.ErrorOutline
                                "Warn" -> Icons.Rounded.WarningAmber
                                "TCP", "UDP" -> Icons.Rounded.SwapVert
                                else -> Icons.Rounded.Info
                            }, null, Modifier.size(21.dp), tint = color)
                        }
                        Column(Modifier.weight(1f).padding(start = 13.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(e.kind, fontWeight = FontWeight.Bold, style = type.labelMedium, color = color)
                                Spacer(Modifier.weight(1f))
                                Text(timestamp(e.time), fontFamily = FontFamily.Monospace, style = type.labelMedium, color = colors.onSurfaceVariant)
                            }
                            Text(e.message, Modifier.padding(top = 2.dp), style = type.bodyMedium)
                        }
                    }
                }
                if (rows.size > limit) item { TextButton(onClick = { limit += 150 }) { Text("Load older events") } }
            }
        }
    }
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Clear past sessions?") },
        text = { Text("This permanently deletes all logs except the current connection.") },
        confirmButton = { TextButton(onClick = { clear = false; scope.launch(Dispatchers.IO) { journal.clear() } }) { Text("Clear", color = colors.error) } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } })
}
