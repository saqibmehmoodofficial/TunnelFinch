package org.tunnelfinch.android

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.*

private enum class Step { IDLE, EXPORT, OPEN, BUSY, REVIEW }

@Composable
internal fun TransferControls(prefs: Prefs, active: Boolean, save: (Prefs) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(Step.IDLE) }
    var archive by remember { mutableStateOf<ByteArray?>(null) }
    var incoming by remember { mutableStateOf<Incoming?>(null) }
    var message by remember { mutableStateOf("") }
    fun note(s: String) = Toast.makeText(context, s, Toast.LENGTH_LONG).show()
    fun reset() {
        archive = null
        incoming = null
        message = ""
        step = Step.IDLE
    }
    fun runTask(action: suspend () -> Unit) {
        step = Step.BUSY
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                reset()
                note("Couldn’t transfer profiles. Check the file, permissions and available space.")
            }
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = archive
        if (uri == null || bytes == null) {
            if (uri != null) note("Export interrupted. Please start again.")
            reset()
        } else runTask {
            withContext(Dispatchers.IO) {
                require(uri.scheme == "content")
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
            }
            reset()
            note("Encrypted backup saved.")
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !active) runTask {
            val bytes = withContext(Dispatchers.IO) {
                require(uri.scheme == "content")
                checkNotNull(context.contentResolver.openInputStream(uri)).use(ProfileArchive::read)
            }
            if (ProfileArchive.encrypted(bytes)) {
                archive = bytes
                step = Step.OPEN
            } else {
                incoming = withContext(Dispatchers.Default) { ProfileArchive.links(bytes) }
                step = Step.REVIEW
            }
        }
    }

    val enabled = !active && step == Step.IDLE
    Link(Icons.Rounded.FileDownload, "Import proxies",
        if (active) "Disconnect to import" else "Encrypted backup or text file with one proxy URL per line", enabled) {
        runCatching { pick.launch(arrayOf("*/*")) }.onFailure { note("No file picker available.") }
    }
    HorizontalDivider()
    Link(Icons.Rounded.FileUpload, "Export proxies", when {
        active -> "Disconnect to export"
        prefs.profiles.isEmpty() -> "Add a proxy first"
        else -> "Save all profiles in a password-protected file"
    }, enabled && prefs.profiles.isNotEmpty()) { step = Step.EXPORT }
    if (step == Step.BUSY) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (active && step != Step.BUSY) {
        LaunchedEffect(Unit) { reset() }
        return
    }
    val secure = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)
    if (step == Step.EXPORT || step == Step.OPEN) {
        val exporting = step == Step.EXPORT
        var pass by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        val valid = pass.length in 12..256 && pass.isNotBlank() && (!exporting || confirm == pass)
        AlertDialog(onDismissRequest = ::reset, properties = secure,
            title = { Text(if (exporting) "Encrypt backup" else "Unlock backup") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (exporting) "Includes all proxy logins and DNS choices. Use at least 12 characters. A lost password cannot be recovered."
                        else "Enter the password you set when exporting these proxies.")
                    @Composable fun entry(value: String, label: String, change: (String) -> Unit) {
                        OutlinedTextField(value, { if (it.length <= 256) change(it) }, label = { Text(label) },
                            singleLine = true, visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    }
                    entry(pass, "Backup password") { pass = it }
                    if (exporting) entry(confirm, "Confirm password") { confirm = it }
                    if (message.isNotEmpty()) Text(message, color = colors.error)
                    if (exporting && confirm.isNotEmpty() && confirm != pass) Text("Passwords differ.", color = colors.error)
                }
            }, dismissButton = { TextButton(onClick = ::reset) { Text("Cancel") } },
            confirmButton = { Button(enabled = valid, onClick = {
                val password = pass
                runTask {
                    if (exporting) {
                        archive = withContext(Dispatchers.Default) { ProfileArchive.export(prefs, password) }
                        create.launch("TunnelFinch-proxies.tfb")
                    } else {
                        val bytes = checkNotNull(archive)
                        val decoded = withContext(Dispatchers.Default) {
                            runCatching { ProfileArchive.decrypt(bytes, password) }.getOrNull()
                        }
                        if (decoded == null) {
                            message = "Incorrect password or damaged backup."
                            step = Step.OPEN
                        } else {
                            incoming = decoded
                            archive = null
                            step = Step.REVIEW
                        }
                    }
                }
            }) { Text(if (exporting) "Choose location" else "Unlock") } })
    }
    if (step == Step.REVIEW) {
        val batch = incoming ?: return
        val next = remember(batch, prefs) { batch.merge(prefs) }
        val added = next.profiles.drop(prefs.profiles.size)
        val skipped = batch.profiles.size - added.size
        AlertDialog(onDismissRequest = ::reset, properties = secure,
            title = { Text("Review proxies") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Only import proxies you trust. Existing profiles stay unchanged.")
                    if (skipped > 0) Text("Duplicates skipped · $skipped")
                    if (prefs.profiles.isEmpty()) Text("Default DNS · ${next.dns.label}")
                    added.forEach { p ->
                        HorizontalDivider()
                        Text(p.name + if (p.id == next.selected) " · Default" else "", style = type.titleMedium)
                        Text("${p.type} · ${p.host} · port ${p.port} · ${(p.dnsOverride ?: next.dns).label} DNS",
                            style = type.bodySmall)
                    }
                }
            }, dismissButton = { TextButton(onClick = ::reset) { Text("Cancel") } },
            confirmButton = { Button(enabled = added.isNotEmpty() && next.profiles.size <= 500, onClick = {
                if (!Connection.state.value.active) save(next)
                reset()
            }) { Text(if (next.profiles.size > 500) "500 profile limit" else "Import ${added.size}") } })
    }
}
