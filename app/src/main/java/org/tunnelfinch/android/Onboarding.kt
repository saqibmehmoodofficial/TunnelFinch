package org.tunnelfinch.android

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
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

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlin.math.*

@Composable
fun Onboarding(finish: () -> Unit) {
    val pages = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    val step = pages.currentPage
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(76.dp), verticalAlignment = Alignment.CenterVertically) {
            Mark()
            Spacer(Modifier.weight(1f))
            if (step < 2) TextButton(onClick = finish) { Text("Skip") }
        }
        HorizontalPager(pages, Modifier.fillMaxWidth().weight(1f)) { page ->
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.graphicsLayer {
                    val offset = pages.currentPage - page + pages.currentPageOffsetFraction
                    translationX = offset * size.width * .14f
                    rotationZ = offset * 12f
                    scaleX = 1f - abs(offset) * .18f
                    scaleY = scaleX
                }) { Orbit(page) }
                Spacer(Modifier.height(38.dp))
                Text(listOf("Your proxies,\none tap away", "Choose which\napps connect", "You’re in control")[page],
                    style = type.headlineLarge, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold,
                    letterSpacing = (-.9).sp)
                Spacer(Modifier.height(15.dp))
                Text(listOf(
                    "Save your HTTPS, SOCKS5 or HTTP proxies in one place. You’ll need server details from a provider you trust.",
                    "TunnelFinch uses Android’s VPN permission to route TCP traffic through your proxy. Choose all apps or just a few. For UDP, use a compatible SOCKS5 proxy.",
                    "Credentials stay encrypted on this device. Logs hide destinations by default. Only HTTPS proxies encrypt the link to your proxy."
                )[page], textAlign = TextAlign.Center, style = type.bodyLarge, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp))
            }
        }
        Row(Modifier.padding(vertical = 22.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(3) { i ->
                val width by animateDpAsState(if (i == step) 25.dp else 8.dp, label = "Page")
                Box(Modifier.size(width, 8.dp).background(if (i == step) colors.primary else colors.outlineVariant, CircleShape))
            }
        }
        Button(onClick = {
            if (step == 2) finish() else scope.launch { pages.animateScrollToPage(step + 1) }
        }, modifier = Modifier.fillMaxWidth().height(58.dp)) {
            AnimatedContent(step == 2, label = "Welcome action") { last ->
                Text(if (last) "Get started" else "Continue", style = type.titleMedium)
            }
            Spacer(Modifier.width(10.dp))
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(20.dp))
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Orbit(page: Int) {
    val t = rememberInfiniteTransition(label = "Orbit")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(18000, easing = LinearEasing)), label = "Travel")
    val ink = colors.primary
    val bg = if (page == 1) colors.tertiaryContainer else colors.primaryContainer
    val front = if (page == 1) colors.onTertiaryContainer else colors.onPrimaryContainer
    val paper = colors.surfaceContainerLowest
    Box(Modifier.widthIn(max = 390.dp).fillMaxWidth().aspectRatio(1.14f).clip(RoundedCornerShape(40.dp))
        .background(bg.copy(.55f)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension * .305f
            val line = Stroke(1.15.dp.toPx())
            val dim = front.copy(.21f)
            fun track(rx: Float, ry: Float, c: Color) {
                drawOval(c, center - Offset(rx, ry), Size(2 * rx, 2 * ry), style = line)
            }
            for (x in 0..16) for (y in 0..14) {
                drawCircle(front.copy(.13f), 1.dp.toPx(), Offset(size.width * x / 16, size.height * y / 14))
            }
            drawCircle(bg, r)
            drawCircle(dim, r, style = line)
            rotate(-16f) {
                for (i in 0..4) {
                    val a = (i + angle / 72f) * PI / 5
                    track(r * abs(cos(a)).toFloat(), r, dim)
                }
                for (i in -2..2) {
                    val y = i * .34f
                    val x = r * sqrt(1f - y * y)
                    drawLine(dim, center + Offset(-x, r * y), center + Offset(x, r * y), 1.dp.toPx())
                }
            }
            for (i in 0..1) rotate(if (i == 0) -28f else 40f) {
                val rx = r * 1.81f
                val ry = r * (.59f + .11f * i)
                track(rx, ry, front.copy(.48f))
                val a = Math.toRadians((angle * if (i == 0) 1f else -1f).toDouble() + i * 154)
                val point = center + Offset(rx * cos(a).toFloat(), ry * sin(a).toFloat())
                drawCircle(paper, 10.dp.toPx(), point)
                drawCircle(if (i == 0) ink else Color(0xFF7063BC), 6.5.dp.toPx(), point)
            }
            for (i in 0..2) {
                val star = center + listOf(Offset(-1.24f,-.92f), Offset(1.26f, -.83f), Offset(-.63f, 1.28f))[i] * r
                val d = (7 + 2 * sin(angle * .08f + i)).dp.toPx()
                rotate(45f, star) {
                    drawRoundRect(front, star - Offset(d,d), Size(2*d,2*d), CornerRadius(d * .28f))
                }
            }
        }
        Box(Modifier.size(88.dp).background(paper, RoundedCornerShape(28.dp)), contentAlignment = Alignment.Center) {
            if (page == 0) FinchLogo(88.dp)
            else Icon(if (page == 1) Icons.Rounded.Widgets else Icons.Rounded.VerifiedUser, null, Modifier.size(52.dp), tint = front)
        }
    }
}
