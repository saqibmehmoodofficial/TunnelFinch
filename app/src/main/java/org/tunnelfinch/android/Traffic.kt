package org.tunnelfinch.android

import java.util.Locale
import kotlin.math.roundToLong

internal class TrafficMeter(private var last: Long) {
    private var previousUp = 0L
    private var previousDown = 0L

    fun sample(now: Long, up: Long, down: Long): Pair<Long, Long> {
        val ms = now - last
        if (ms <= 0) return 0L to 0L
        fun rate(delta: Long) = (delta.coerceAtLeast(0L) * 1000.0 / ms).roundToLong()
        val result = rate(up - previousUp) to rate(down - previousDown)
        previousUp = up
        previousDown = down
        last = now
        return result
    }
}

internal fun speed(bytes: Long): String {
    if (bytes < 1000) return "$bytes B/s"
    var value = bytes.toDouble()
    var index = 0
    while (value >= 999.5 && index < 4) {
        value /= 1000.0
        index++
    }
    val unit = listOf("B", "KB", "MB", "GB", "TB")[index]
    return String.format(Locale.US, if (value < 10) "%.1f %s/s" else "%.0f %s/s", value, unit)
}

internal val Status.speeds get() = "↓ ${speed(downRate)}   ↑ ${speed(upRate)}"
