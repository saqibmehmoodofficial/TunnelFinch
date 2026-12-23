package org.tunnelfinch.android

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.InputStream
import java.time.ZoneId
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal fun parseZone(input: InputStream): String {
    val zone = DnsHttps.responseBody(input, "text/plain").toString(Charsets.US_ASCII).trim()
    require(zone in ZoneId.getAvailableZoneIds())
    return zone
}

// One fixed endpoint, no redirects, local destination lookup, cookies or IP storage.
internal fun lookupZone(profile: Profile): String {
    val host = "ipapi.co"
    return Transport.open(profile, host, 443).use { tunnel ->
        tunnel.soTimeout = 8000
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        (factory.createSocket(tunnel, host, 443, true) as SSLSocket).use { tls ->
            tls.soTimeout = 8000
            tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            tls.startHandshake()
            val get = "GET /timezone/ HTTP/1.1\r\nHost: $host\r\nAccept: text/plain\r\nConnection: close\r\n\r\n"
            tls.outputStream.write(get.toByteArray(Charsets.US_ASCII))
            tls.outputStream.flush()
            parseZone(tls.inputStream.buffered())
        }
    }
}

@Composable
internal fun ZoneSuggestion(profile: Profile, enabled: Boolean) {
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var zone by remember(profile) { mutableStateOf<String?>(null) }
    var failed by remember(profile) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Proxy time zone", style = type.titleMedium)
        Text("Optional lookup through this proxy. ipapi.co sees its exit IP. The suggested zone is approximate and does not change your phone.",
            style = type.bodySmall, color = colors.onSurfaceVariant)
        OutlinedButton(enabled = enabled && !busy, onClick = {
            busy = true
            failed = false
            zone = null
            scope.launch {
                try {
                    zone = withContext(Dispatchers.IO) { lookupZone(profile) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                } finally { busy = false }
            }
        }) { Text(if (busy) "Checking…" else "Suggest time zone") }
        if (failed) Text("Lookup unavailable. Check your proxy or retry later.", color = colors.error)
        zone?.let {
            Text("Suggested · $it", style = type.titleMedium, color = colors.primary)
            Text("Device · ${ZoneId.systemDefault().id}", style = type.bodyMedium)
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_DATE_SETTINGS)) }
            }) { Text("Open date and time settings") }
        }
    }
}
