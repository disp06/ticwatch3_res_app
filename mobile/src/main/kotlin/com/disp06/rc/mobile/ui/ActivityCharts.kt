package com.disp06.rc.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.disp06.rc.shared.dsp.ActivityStats
import com.disp06.rc.shared.dsp.DayActivity
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val intFmt: NumberFormat get() = NumberFormat.getIntegerInstance()

fun fmtInt(v: Int): String = intFmt.format(v)

/** "850 m" below a kilometre, "6.24 km" above. */
fun fmtDistance(m: Double): String =
    if (m >= 1000) "%.2f km".format(m / 1000) else "${m.roundToInt()} m"

/** "7 h 25 m". */
fun fmtDuration(ms: Long): String = "${ms / 3_600_000} h %02d m".format((ms % 3_600_000) / 60_000)

/**
 * Steps per hour of one day — 24 bars, tap a bar for its readout.
 * Style follows [TimeLineChart]: recessive baseline, primary bars, touch-to-inspect.
 */
@Composable
fun StepsHourlyChart(
    hourly: List<Int>,
    modifier: Modifier = Modifier,
    strideM: Double = ActivityStats.DEFAULT_STRIDE_M,
) {
    val cs = MaterialTheme.colorScheme
    var sel by remember(hourly) { mutableStateOf<Int?>(null) }
    val total = hourly.sum()
    Column(modifier) {
        Text(
            sel?.let {
                "${fmtInt(hourly[it])} steps · ${fmtDistance(ActivityStats.distanceM(hourly[it], strideM))} · %02d:00–%02d:00".format(it, (it + 1) % 24)
            } ?: "${fmtInt(total)} steps · ${fmtDistance(ActivityStats.distanceM(total, strideM))} in total",
            style = MaterialTheme.typography.labelMedium, color = cs.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        if (total <= 0) {
            Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                Text("No steps recorded", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            return@Column
        }
        Canvas(
            Modifier.fillMaxWidth().height(140.dp).pointerInput(hourly) {
                detectTapGestures { o -> sel = (o.x / size.width * 24).toInt().coerceIn(0, 23) }
            },
        ) {
            val max = hourly.max().coerceAtLeast(1)
            val bw = size.width / 24f
            val gap = 2.dp.toPx()
            drawLine(cs.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height), 1f)
            for (h in 0..23) {
                val v = hourly.getOrElse(h) { 0 }
                if (v <= 0) continue
                val bh = (v / max.toFloat() * size.height).coerceAtLeast(2f)
                drawRoundRect(
                    cs.primary.copy(alpha = if (sel == null || sel == h) 0.9f else 0.35f),
                    Offset(h * bw + gap / 2, size.height - bh), Size(bw - gap, bh), CornerRadius(3.dp.toPx()),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (h in listOf(0, 6, 12, 18, 23)) {
                Text("%02d".format(h), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
    }
}

/**
 * Daily steps for the given days with a dashed goal line; tap a bar for steps + distance.
 * The selected day is drawn in full colour, the rest muted (same idiom as [WeekdayBars]).
 */
@Composable
fun DailyStepsChart(
    days: List<DayActivity>,
    goal: Int,
    modifier: Modifier = Modifier,
    strideM: Double = ActivityStats.DEFAULT_STRIDE_M,
) {
    val cs = MaterialTheme.colorScheme
    var sel by remember(days) { mutableStateOf(days.lastIndex.takeIf { it >= 0 }) }
    val dateFmt = remember { DateTimeFormatter.ofPattern("EEE d MMM") }
    Column(modifier) {
        Text(
            sel?.let { days.getOrNull(it) }
                ?.let { "${it.date.format(dateFmt)} · ${fmtInt(it.steps)} steps · ${fmtDistance(it.distanceM)}" } ?: "Tap a bar",
            style = MaterialTheme.typography.labelMedium, color = cs.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        if (days.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                Text("No step data yet", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            return@Column
        }
        Canvas(
            Modifier.fillMaxWidth().height(140.dp).pointerInput(days) {
                detectTapGestures { o -> sel = (o.x / size.width * days.size).toInt().coerceIn(0, days.size - 1) }
            },
        ) {
            val max = maxOf(days.maxOf { it.steps }, goal).coerceAtLeast(1)
            val bw = size.width / days.size
            val gap = 3.dp.toPx()
            // Goal line
            val gy = size.height * (1 - goal / max.toFloat())
            drawLine(
                cs.tertiary, Offset(0f, gy), Offset(size.width, gy), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
            )
            drawLine(cs.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height), 1f)
            days.forEachIndexed { i, d ->
                val bh = (d.steps / max.toFloat() * size.height).coerceAtLeast(if (d.steps > 0) 2f else 0f)
                if (bh <= 0f) return@forEachIndexed
                drawRoundRect(
                    cs.primary.copy(alpha = if (sel == null || sel == i) 0.9f else 0.35f),
                    Offset(i * bw + gap / 2, size.height - bh), Size(bw - gap, bh), CornerRadius(4.dp.toPx()),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(days.first().date.format(dateFmt), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Text("goal ${fmtInt(goal)}", style = MaterialTheme.typography.labelSmall, color = cs.tertiary)
            Text(days.last().date.format(dateFmt), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    }
}
