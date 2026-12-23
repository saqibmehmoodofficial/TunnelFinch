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

import androidx.compose.foundation.pager.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.ExperimentalTextApi
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.core.view.WindowCompat

private val Day = lightColorScheme(
    primary = Color(0xFF294CC4), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE5FF), onPrimaryContainer = Color(0xFF102E83),
    secondary = Color(0xFF505C80), secondaryContainer = Color(0xFFE2E8FA),
    onSecondaryContainer = Color(0xFF213362), tertiary = Color(0xFF38621F), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCEF5A4), onTertiaryContainer = Color(0xFF284811),
    surface = Color(0xFFF4F6FE), background = Color(0xFFF4F6FE), surfaceContainerLowest = Color.White,
    surfaceContainer = Color(0xFFE8EDF9), surfaceContainerHigh = Color(0xFFDFE6F8),
    surfaceContainerLow = Color(0xFFEEF2FC), surfaceContainerHighest = Color(0xFFDCE2F2),
    onSurface = Color(0xFF171C2A), onSurfaceVariant = Color(0xFF51596D),
    outline = Color(0xFF747D93), outlineVariant = Color(0xFFCFD6E9)
)
private val Night = darkColorScheme(
    primary = Color(0xFFB2C5FF), onPrimary = Color(0xFF002573),
    primaryContainer = Color(0xFF263D79), onPrimaryContainer = Color(0xFFDCE5FF),
    secondary = Color(0xFFB9C8F2), secondaryContainer = Color(0xFF303C59),
    onSecondaryContainer = Color(0xFFDDE5FF), tertiary = Color(0xFFC0F398), onTertiary = Color(0xFF183507),
    tertiaryContainer = Color(0xFF38532D), onTertiaryContainer = Color(0xFFD9F9BD),
    surface = Color(0xFF10131B), background = Color(0xFF10131B),
    surfaceContainerLowest = Color(0xFF1C202D), surfaceContainer = Color(0xFF212737),
    surfaceContainerLow = Color(0xFF181D2A), surfaceContainerHigh = Color(0xFF2B3242),
    surfaceContainerHighest = Color(0xFF343C4D), onSurface = Color(0xFFF1F2FB),
    onSurfaceVariant = Color(0xFFBFC6D8), outline = Color(0xFF929BB1), outlineVariant = Color(0xFF434C63)
)

@OptIn(ExperimentalTextApi::class)
private fun finchTypography(): Typography {
    val family = FontFamily(*listOf(400, 500, 600, 700).map { weight ->
        Font(R.font.google_sans_flex, FontWeight(weight), variationSettings = FontVariation.Settings(
            FontVariation.weight(weight), FontVariation.Setting("ROND", 42f)))
    }.toTypedArray())
    fun style(size: Int, line: Int, weight: Int, tracking: Float = 0f) = TextStyle(
        fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight),
        letterSpacing = tracking.sp)
    return Typography(
        headlineLarge = style(36, 43, 600, -1f), headlineMedium = style(30, 36, 600, -.65f),
        headlineSmall = style(25, 31, 600, -.5f), titleLarge = style(22, 28, 600, -.35f),
        titleMedium = style(17, 23, 500, -.2f), titleSmall = style(15, 21, 500),
        bodyLarge = style(16, 24, 400), bodyMedium = style(14, 20, 400), bodySmall = style(13, 18, 400),
        labelLarge = style(14, 20, 600), labelMedium = style(12, 16, 500), labelSmall = style(11, 15, 600))
}

val colors @Composable get() = MaterialTheme.colorScheme
val type @Composable get() = MaterialTheme.typography
val dark @Composable get() = colors.surface.luminance() < .4f

class MainActivity : ComponentActivity() {
    private fun feedback(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    private fun start() {
        runCatching { startForegroundService(Intent(this, TunnelService::class.java)) }
            .onFailure { feedback("Android couldn’t start TunnelFinch. Check VPN settings.") }
    }
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) start() else feedback("VPN permission is required to connect.")
    }
    private fun prepare() {
        runCatching {
            val ask = VpnService.prepare(this)
            if (ask == null) start() else consent.launch(ask)
        }.onFailure { feedback("VPN access unavailable. Check your device settings.") }
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { prepare() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val app = application as TunnelFinchApp
        setContent {
            val prefs by app.settings.collectAsState()
            val problem by app.storageError.collectAsState()
            val status by Connection.state.collectAsState()
            val current = prefs
            val night = when (current?.theme) {
                Theme.DARK -> true
                Theme.LIGHT -> false
                else -> isSystemInDarkTheme()
            }
            val view = LocalView.current
            SideEffect {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !night
                    isAppearanceLightNavigationBars = !night
                }
            }
            TunnelFinchTheme(night, current?.wallpaper == true) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        if (current == null) {
                            if (problem == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
                            else Text(problem.orEmpty(), Modifier.align(Alignment.Center).padding(24.dp))
                        } else {
                            LaunchedEffect(problem) { problem?.let(::feedback) }
                            TunnelFinchRoot(current, status, app, app::save) {
                                if (status.active) startService(stopTunnelIntent(status.session))
                                else if (Build.VERSION.SDK_INT >= 33) notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                else prepare()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable fun TunnelFinchTheme(night: Boolean, wallpaper: Boolean = false, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val palette = when {
        wallpaper && Build.VERSION.SDK_INT >= 31 -> if (night) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        night -> Night
        else -> Day
    }
    MaterialTheme(colorScheme = palette, typography = remember { finchTypography() },
        content = content)
}

private enum class Screen { WELCOME, MAIN, EDIT, ROUTING, HELP }

@Composable
fun TunnelFinchRoot(prefs: Prefs, status: Status, app: TunnelFinchApp, save: (Prefs) -> Unit, toggle: () -> Unit) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    var screen by rememberSaveable { mutableStateOf(if (prefs.introSeen) Screen.MAIN else Screen.WELCOME) }
    var editingId by rememberSaveable { mutableStateOf("") }
    val states = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val back = { screen = Screen.MAIN }
    val apps = { screen = Screen.ROUTING }
    val help = { screen = Screen.HELP }
    BackHandler(screen != Screen.WELCOME && (screen != Screen.MAIN || pager.currentPage != 0)) {
        if (screen != Screen.MAIN) back()
        else scope.launch { pager.animateScrollToPage(0) }
    }
    AnimatedContent(screen, Modifier.fillMaxSize(), label = "Screen", transitionSpec = {
        val forward = targetState.ordinal > initialState.ordinal
        val enter = if (forward) 1 else -1
        (slideInHorizontally(tween(380, easing = LinearOutSlowInEasing)) { it * enter / 4 } +
            fadeIn(tween(235, 45)) + scaleIn(tween(340), initialScale = .96f))
            .togetherWith(slideOutHorizontally(tween(250)) { -it * enter / 7 } + fadeOut(tween(155)))
    }) { route ->
        when (route) {
            Screen.WELCOME -> Onboarding {
                save(prefs.copy(introSeen = true))
                back()
            }
            Screen.HELP -> HelpPage(back)
            Screen.EDIT -> {
                val profile = remember { prefs.profiles.find { it.id == editingId } ?: Profile() }
                ProfileEditor(profile, prefs, back, status.active) { p, default ->
                    if (!status.active) save(prefs.save(p, default))
                    back()
                }
            }
            Screen.ROUTING -> AppPicker(prefs, back, status.active) {
                if (!status.active) save(it)
                back()
            }
            Screen.MAIN -> states.SaveableStateProvider("tabs") {
                Box(Modifier.fillMaxSize()) {
                    val layer = rememberGraphicsLayer()
                    val deviceDensity = androidx.compose.ui.platform.LocalDensity.current
                    HorizontalPager(pager, beyondViewportPageCount = 1, modifier = Modifier.fillMaxSize().drawWithContent {
                        if (Build.VERSION.SDK_INT >= 31 && drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                            layer.record(deviceDensity, layoutDirection, size.toIntSize()) {
                                this@drawWithContent.draw(deviceDensity, layoutDirection, drawContext.canvas, size, layer) {
                                    this@drawWithContent.drawContent()
                                }
                            }
                            drawLayer(layer)
                        } else drawContent()
                    }) { index ->
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            val distance = kotlin.math.abs(pager.currentPage + pager.currentPageOffsetFraction - index).coerceIn(0f, 1f)
                            alpha = 1f - distance * .46f
                            scaleX = 1f - .045f * distance
                            scaleY = scaleX
                        }) {
                            when (index) {
                                0 -> Home(prefs, status, save, { editingId = it.id; screen = Screen.EDIT }, toggle, apps, help)
                                1 -> Logs(app.journal, status.session)
                                2 -> SettingsPage(prefs, status.active, save, apps, help)
                            }
                        }
                    }
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(118.dp)
                        .background(Brush.verticalGradient(listOf(colors.surface.copy(0f), colors.surface.copy(.60f)))))
                    GlassNav(pager, Modifier.align(Alignment.BottomCenter), layer)
                }
            }
        }
    }
}

@Composable
fun Header(title: String, back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = if (back == null) 92.dp else 74.dp).padding(start = if (back == null) 22.dp else 6.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (back != null) IconButton(onClick = back) { Icon(Icons.Rounded.ArrowBackIosNew, "Back", Modifier.size(20.dp)) }
        Text(title, Modifier.weight(1f), style = if (back == null) type.headlineLarge else type.headlineSmall,
            fontWeight = FontWeight.SemiBold)
        actions()
    }
}

// Reuse the adaptive launcher artwork, cropping its system mask padding.
@Composable
internal fun FinchLogo(size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(30)).background(Color(0xFF4047BF))) {
        Image(androidx.compose.ui.res.painterResource(R.drawable.ic_finch), null,
            Modifier.fillMaxSize().scale(108f / 76f))
    }
}

@Composable
fun Mark() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FinchLogo(36.dp)
        Spacer(Modifier.width(8.dp))
        Text("TunnelFinch", fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
    }
}
