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

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import kotlin.math.*

// The outer glass and moving lens sample the recorded page, leaving text and icons crisp.
@RequiresApi(33)
private class Refraction {
    private val shader = android.graphics.RuntimeShader("""
        uniform shader backdrop;
        uniform float2 center;
        uniform float2 radius;
        uniform float lift;
        half4 main(float2 xy) {
            float2 uv = xy - center;
            float cap = max(0.0, radius.x - radius.y);
            float2 q = float2(uv.x - clamp(uv.x, -cap, cap), uv.y);
            float r = length(q) / radius.y;
            float inside = 1.0 - smoothstep(0.92, 1.0, r);
            float rim = smoothstep(0.42, 1.0, r);
            float2 shift = inside * (uv * (0.09 + lift * 0.07) + q * rim * 0.33);
            half4 color = backdrop.eval(xy - shift);
            color.r = backdrop.eval(xy - shift * 1.06).r;
            color.b = backdrop.eval(xy - shift * 0.94).b;
            return color;
        }
    """.trimIndent())
    fun effect(x: Float, y: Float, w: Float, h: Float, lift: Float, blur: Float): RenderEffect {
        shader.setFloatUniform("center", x, y)
        shader.setFloatUniform("radius", w * .5f, h * .5f)
        shader.setFloatUniform("lift", lift)
        val refract = android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "backdrop")
        val soft = android.graphics.RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.CLAMP)
        return android.graphics.RenderEffect.createChainEffect(refract, soft).asComposeRenderEffect()
    }
}

@Composable
fun GlassNav(pager: PagerState, modifier: Modifier, pageLayer: GraphicsLayer) {
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val feedback = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val backdrop = rememberGraphicsLayer()
    val optics = remember { if (Build.VERSION.SDK_INT >= 33) runCatching { Refraction() }.getOrNull() else null }
    val night = dark
    val primary = colors.primary
    val textTint = colors.onSurfaceVariant
    val container = colors.primaryContainer
    val glass = if (night) Color(0xFF202535) else Color(0xFFF8FBFF)
    val edge = Color.White.copy(if (night) .40f else .98f)
    val shadow = Color(0xFF102245).copy(if (night) .48f else .14f)
    val gleam = Brush.linearGradient(listOf(edge, shadow, edge, Color.Transparent, edge))
    val labels = listOf("Home", "Logs", "Settings")
    val icons = listOf(Icons.Rounded.Home, Icons.AutoMirrored.Rounded.ReceiptLong, Icons.Rounded.Settings)
    var touch by remember { mutableStateOf<Float?>(null) }
    val location = pager.currentPage + pager.currentPageOffsetFraction
    val position = touch ?: location
    val selected = position.roundToInt().coerceIn(0, 2)
    val lift by animateFloatAsState(if (touch != null) 1f else if (pager.isScrollInProgress) .58f else 0f,
        spring(.63f, 530f), label = "Lens lift")
    val lag by animateFloatAsState(position, spring(.76f, 405f), label = "Glass inertia")
    val stretch = (position - lag).coerceIn(-.58f, .58f)
    val select: (Int) -> Unit = { i ->
        scope.launch { pager.animateScrollToPage(i, animationSpec = spring(.84f, 360f)) }
    }
    val activeSelect by rememberUpdatedState(select)
    val gesture = Modifier.pointerInput(pager, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            fun pageAt(x: Float): Float {
                val point = (x / size.width * 3f - .5f).coerceIn(0f, 2f)
                return if (rtl) 2f - point else point
            }
            var moving = false
            var last = pager.currentPage
            touch = locationOf(pager)
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.pressed && abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) {
                        moving = true
                    }
                    if (moving) {
                        val target = pageAt(change.position.x)
                        touch = target
                        val pageWidth = pager.layoutInfo.pageSize
                        pager.dispatchRawDelta((target - locationOf(pager)) * pageWidth)
                        change.consume()
                        if (last != target.roundToInt()) {
                            feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            last = target.roundToInt()
                        }
                    }
                } while (change.pressed)
            } finally {
                touch = null
                if (moving) activeSelect(last)
            }
        }
    }
    val height = if (density.fontScale > 1.3f) 88.dp else 76.dp
    Box(modifier.padding(horizontal = 22.dp, vertical = 12.dp).widthIn(max = 452.dp).fillMaxWidth()
        .height(height).shadow(16.dp, CircleShape, ambientColor = shadow, spotColor = shadow)
        .clip(CircleShape).drawBehind {
            val gap = 5.dp.toPx()
            val track = (size.width - 2 * gap) / 3
            val x = gap + ((if (rtl) 2 - position else position) + .5f) * track
            val w = track * (.98f + abs(stretch) * .36f + .055f * lift)
            val h = (size.height - 2 * gap) * (.99f - abs(stretch) * .18f + .075f * lift)
            val centerLens = Offset(x, center.y)
            val origin = centerLens - Offset(w / 2, h / 2)
            val corner = CornerRadius(h / 2)
            val bounds = Size(w, h)
            val accelerated = Build.VERSION.SDK_INT >= 31 && drawContext.canvas.nativeCanvas.isHardwareAccelerated
            if (accelerated && pageLayer.size.width > 0) {
                val radius = 10.dp.toPx()
                backdrop.renderEffect = if (Build.VERSION.SDK_INT >= 33 && optics != null) {
                    optics.effect(x, center.y, w, h, lift, radius)
                } else BlurEffect(radius, radius, TileMode.Clamp)
                backdrop.record(density, layoutDirection, size.toIntSize()) {
                    val dx = (size.width - pageLayer.size.width) * .5f
                    val dy = size.height + 12.dp.toPx() - pageLayer.size.height
                    translate(dx, dy) { drawLayer(pageLayer) }
                }
                drawLayer(backdrop)
            }
            drawRect(Brush.verticalGradient(listOf(
                glass.copy(.93f), glass.copy(if (accelerated) .52f else .78f), glass.copy(.87f)
            )))
            // Light falls across the upper rim and concentrates at the opposite edge.
            drawRoundRect(Brush.verticalGradient(listOf(edge, Color.Transparent, shadow.copy(.14f), edge)),
                Offset(1.dp.toPx(), 1.dp.toPx()), Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()),
                CornerRadius(size.height / 2f), style = Stroke(2.dp.toPx()))
            for (depth in 1..5) {
                drawRoundRect(shadow.copy(alpha = .022f), origin + Offset(0f, depth.dp.toPx() * .67f), bounds,
                    corner, style = Stroke(depth.dp.toPx()))
            }
            drawRoundRect(container.copy(if (night) .76f else .64f), origin, bounds, corner)
            drawRoundRect(Brush.linearGradient(listOf(
                edge.copy(if (night) .21f else .65f), primary.copy(.06f), primary.copy(.14f), edge.copy(.35f)
            ), origin, origin + Offset(w, h)), origin, bounds, corner)
            val specular = Offset(x - w * .20f + stretch * w, origin.y)
            drawRoundRect(Brush.radialGradient(listOf(edge, Color.White.copy(.0f)), specular, w * .48f),
                origin, bounds, corner, alpha = .79f)
            val lowerLight = Offset(x + w * .18f - stretch * w * .60f, origin.y + h)
            drawRoundRect(Brush.radialGradient(listOf(edge, Color.Transparent), lowerLight, w * .41f),
                origin, bounds, corner, alpha = .73f)
            drawRoundRect(Brush.linearGradient(listOf(edge, edge.copy(.38f), shadow.copy(.21f), edge, edge),
                origin, origin + Offset(w, h)), origin, bounds, corner, style = Stroke(1.4.dp.toPx()))
            val inset = 2.5.dp.toPx()
            drawArc(edge, 201f, 56f, false, origin + Offset(inset, inset), Size(h-2*inset,h-2*inset),
                style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
            drawArc(edge, 22f, 48f, false, origin + Offset(w - h + inset, inset), Size(h-2*inset,h-2*inset),
                style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
        }.border(1.2.dp, gleam, CircleShape).padding(5.dp)) {
        Row(Modifier.fillMaxSize().then(gesture)) {
            labels.forEachIndexed { i, title ->
                val closeness = (1f - abs(i - position)).coerceIn(0f, 1f)
                val color = androidx.compose.ui.graphics.lerp(textTint, primary, closeness)
                val zoom by animateFloatAsState(1f + closeness * (.08f + lift * .13f),
                    spring(.54f, 620f), label = "Lens magnification")
                Column(Modifier.weight(1f).fillMaxHeight().selectable(selected = selected == i,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, role = Role.Tab, onClick = { select(i) }),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(icons[i], null, Modifier.size(26.dp).graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationY = -2.dp.toPx() * lift * closeness
                        rotationZ = if (i == 2) 38f * (1 - closeness) else stretch * 11f * closeness
                    }, tint = color)
                    Spacer(Modifier.height(2.dp))
                    Text(title, style = type.labelMedium, color = color, maxLines = 1,
                        fontWeight = if (selected == i) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

private fun locationOf(pager: PagerState) = pager.currentPage + pager.currentPageOffsetFraction

