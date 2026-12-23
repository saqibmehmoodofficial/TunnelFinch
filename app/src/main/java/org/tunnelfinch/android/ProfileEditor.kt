package org.tunnelfinch.android

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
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

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.*
import androidx.compose.ui.platform.LocalFocusManager

@Composable
fun ProfileEditor(initial: Profile, prefs: Prefs, back: () -> Unit, locked: Boolean = false, save: (Profile, Boolean) -> Unit) {
    val existing = prefs.profiles.any { it.id == initial.id }
    val required = prefs.profiles.isEmpty() || prefs.current?.id == initial.id
    var name by remember { mutableStateOf(initial.name) }
    var protocol by remember { mutableStateOf(initial.type) }
    var host by remember { mutableStateOf(initial.host) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var auth by remember { mutableStateOf(initial.user.isNotEmpty()) }
    var username by remember { mutableStateOf(initial.user) }
    var password by remember { mutableStateOf(initial.password) }
    var visible by remember { mutableStateOf(false) }
    var default by remember { mutableStateOf(required) }
    var dns by remember { mutableStateOf(initial.dnsOverride) }
    var pickingDns by remember { mutableStateOf(false) }
    if (pickingDns && !locked) DnsDialog(dns, { pickingDns = false }, prefs.dns) {
        dns = it
        pickingDns = false
    }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val profile = initial.copy(dnsOverride = dns, name = name.trim(), type = protocol, host = host.trim().removeSurrounding("[", "]"),
        port = port.toIntOrNull() ?: 0, user = if (auth) username else "", password = if (auth) password else "")
    val error = profile.error() ?: if (auth && username.isBlank()) "Enter your username and password." else null
    var feedback by remember(profile, auth) { mutableStateOf<String?>(null) }
    var success by remember(profile, auth) { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxSize()) {
        Header(if (existing) "Edit proxy" else "Add proxy", back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Proxy type", style = type.titleMedium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Protocol.entries.forEachIndexed { index, p ->
                    SegmentedButton(selected = p == protocol, onClick = {
                        if (port.isEmpty() || port == protocol.port.toString()) port = p.port.toString()
                        protocol = p
                    }, shape = SegmentedButtonDefaults.itemShape(index, 3)) { Text(p.name, style = type.labelMedium) }
                }
            }
            AnimatedContent(protocol, transitionSpec = {
                (fadeIn() + slideInHorizontally { it / 6 }).togetherWith(fadeOut())
            }, label = "Protocol guidance") { selected ->
                Row(Modifier.fillMaxWidth().background(if (selected == Protocol.HTTPS) colors.tertiaryContainer
                    else colors.secondaryContainer, RoundedCornerShape(22.dp)).padding(17.dp)) {
                    Icon(if (selected == Protocol.HTTPS) Icons.Rounded.VerifiedUser else Icons.Rounded.Info,
                        null, Modifier.size(23.dp), tint = if (selected == Protocol.HTTPS) colors.onTertiaryContainer else colors.onSecondaryContainer)
                    Text(when (selected) {
                        Protocol.HTTPS -> "Encrypted connection. Use the hostname on the proxy’s TLS certificate."
                        Protocol.HTTP -> "Requires CONNECT support. The link to the proxy and your login details are unencrypted."
                        Protocol.SOCKS5 -> "UDP support depends on your provider. The link to the proxy and your login details are unencrypted."
                    }, Modifier.padding(start = 12.dp), style = type.bodyMedium,
                        color = if (selected == Protocol.HTTPS) colors.onTertiaryContainer else colors.onSecondaryContainer)
                }
            }
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Proxy name") },
                placeholder = { Text("Work") }, shape = shape, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(host, { host = it }, Modifier.weight(1f), label = { Text("Server address") },
                    placeholder = { Text("proxy.example.com") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = shape, singleLine = true)
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.width(104.dp),
                    label = { Text("Port") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = shape, singleLine = true)
            }
            SettingSwitch(if (protocol == Protocol.SOCKS5) "Username and password" else "Basic authentication",
                "Enable if your provider requires a login.", auth) { auth = it }
            AnimatedVisibility(auth) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("Username") },
                        shape = shape, singleLine = true)
                    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") },
                        trailingIcon = {
                            IconButton(onClick = { visible = !visible }) {
                                Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (visible) "Hide password" else "Show password")
                            }
                        }, shape = shape, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation())
                }
            }
            Link(Icons.Rounded.Dns, "DNS for this proxy", dns?.label ?: "Use default · ${prefs.dns.label}", !locked && !testing) {
                pickingDns = true
            }
            SettingSwitch("Default proxy", "Used for one-tap and always-on connections.", default, !required) { default = it }
            Text("Test opens a connection to example.com on port 443 through this proxy.", color = colors.onSurfaceVariant, style = type.bodySmall)
            ZoneSuggestion(profile, !locked && !testing && error == null)
            Spacer(Modifier.height(4.dp))
        }
        Column(Modifier.padding(20.dp)) {
            AnimatedVisibility(feedback != null) {
                Text(feedback.orEmpty(), Modifier.padding(bottom = 12.dp), color = if (success) colors.primary else colors.error, style = type.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = {
                    focus.clearFocus()
                    if (error != null) feedback = error
                    else scope.launch {
                        testing = true
                        success = false
                        feedback = null
                        val start = System.nanoTime()
                        val result = withContext(Dispatchers.IO) { runCatching { Transport.open(profile, "example.com", 443).close() } }
                        testing = false
                        success = result.isSuccess
                        feedback = result.exceptionOrNull()?.safeReason() ?: "Proxy reachable · ${(System.nanoTime() - start) / 1000000} ms"
                    }
                }, enabled = !testing && !locked, modifier = Modifier.weight(1f).height(54.dp)) {
                    if (testing) CircularProgressIndicator(Modifier.size(22.dp)) else Text("Test")
                }
                Button(onClick = {
                    focus.clearFocus()
                    if (error == null) save(profile, default) else feedback = error
                }, enabled = !locked && !testing, modifier = Modifier.weight(1.55f).height(54.dp)) { Text(if (locked) "Disconnect to save" else if (existing) "Save changes" else "Save proxy") }
            }
        }
    }
}
