package com.disp06.rc.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.disp06.rc.shared.dsp.SleepSession
import com.disp06.rc.shared.dsp.SleepStage
import com.disp06.rc.shared.dsp.SleepStats
import com.disp06.rc.shared.dsp.StageSegment
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun stageLabel(s: SleepStage) = when (s) {
    SleepStage.AWAKE -> "Awake"
    SleepStage.REM -> "REM"
    SleepStage.LIGHT -> "Light"
    SleepStage.DEEP -> "Deep"
    SleepStage.NO_DATA -> "No data"
}

@Composable
private fun stageColor(s: SleepStage): Color {
    val cs = MaterialTheme.colorScheme
    return when (s) {
        SleepStage.AWAKE -> cs.error
        SleepStage.REM -> cs.tertiary
        SleepStage.LIGHT -> cs.primary.copy(alpha = 0.45f)
        SleepStage.DEEP -> cs.primary
        SleepStage.NO_DATA -> cs.outlineVariant
    }
}

/**
 * Hypnogram of one night: Awake on top, Deep at the bottom. Stretches with no recording
 * (essential mode) are drawn as a dashed-outline grey band at Light level. Touch/drag for a
 * per-segment readout, like [TimeLineChart]'s crosshair.
 */
@Composable
fun HypnogramChart(session: SleepSession, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    var sel by remember(session) { mutableStateOf<StageSegment?>(null) }
    val fmt = remember { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()) }
    val rows = listOf(SleepStage.AWAKE, SleepStage.REM, SleepStage.LIGHT, SleepStage.DEEP)
    // Resolve colours here — the Canvas draw block below is not a composable context.
    val colors = SleepStage.entries.associateWith { stageColor(it) }
    Column(modifier) {
        Text(
            sel?.let {
                "${fmt.format(Instant.ofEpochMilli(it.startMs))}–${fmt.format(Instant.ofEpochMilli(it.endMs))} · " +
                    if (it.stage == SleepStage.NO_DATA) "no data (essential mode)" else stageLabel(it.stage)
            } ?: " ",
            style = MaterialTheme.typography.labelMedium, color = cs.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Row {
            Column(Modifier.height(140.dp).width(44.dp), verticalArrangement = Arrangement.SpaceBetween) {
                rows.forEach { Text(stageLabel(it), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) }
            }
            Canvas(
                Modifier.weight(1f).height(140.dp)
                    .pointerInput(session) {
                        fun pick(x: Float) {
                            val t = session.onsetMs + (x / size.width * (session.wakeMs - session.onsetMs)).toLong()
                            sel = session.segments.lastOrNull { t >= it.startMs && t < it.endMs }
                        }
                        detectDragGestures(onDragEnd = { }, onDragStart = { pick(it.x) }) { c, _ -> pick(c.position.x) }
                    }
                    .pointerInput(session) {
                        detectTapGestures { o ->
                            val t = session.onsetMs + (o.x / size.width * (session.wakeMs - session.onsetMs)).toLong()
                            sel = session.segments.lastOrNull { t >= it.startMs && t < it.endMs }
                        }
                    },
            ) {
                val span = (session.wakeMs - session.onsetMs).coerceAtLeast(1).toFloat()
                val bandH = size.height / 4f
                fun topOf(s: SleepStage) = when (s) {
                    SleepStage.AWAKE -> 0f
                    SleepStage.REM -> bandH
                    SleepStage.LIGHT, SleepStage.NO_DATA -> bandH * 2
                    SleepStage.DEEP -> bandH * 3
                }
                for (s in session.segments) {
                    val x = (s.startMs - session.onsetMs) / span * size.width
                    val w = ((s.endMs - s.startMs) / span * size.width).coerceAtLeast(1.5f)
                    val y = topOf(s.stage)
                    val sz = Size(w, bandH)
                    if (s.stage == SleepStage.NO_DATA) {
                        drawRoundRect(cs.outlineVariant.copy(alpha = 0.25f), Offset(x, y), sz, CornerRadius(2.dp.toPx()))
                        drawRoundRect(
                            cs.outlineVariant, Offset(x, y), sz, CornerRadius(2.dp.toPx()),
                            style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))),
                        )
                    } else {
                        drawRoundRect(colors.getValue(s.stage), Offset(x, y), sz, CornerRadius(2.dp.toPx()))
                    }
                    if (sel === s) drawRoundRect(cs.onSurface, Offset(x, y), sz, CornerRadius(2.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                }
                drawLine(cs.outlineVariant, Offset(0f, size.height), Offset(size.width, size.height), 1f)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 44.dp, top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmt.format(Instant.ofEpochMilli(session.onsetMs)), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Text(fmt.format(Instant.ofEpochMilli(session.wakeMs)), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    }
}

/** Stacked stage bar (deep / REM / light / awake / no data) with a legend of durations. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StageBreakdownBar(stats: SleepStats, modifier: Modifier = Modifier) {
    val parts = listOf(
        Triple(SleepStage.DEEP, stats.deepMs, stageColor(SleepStage.DEEP)),
        Triple(SleepStage.REM, stats.remMs, stageColor(SleepStage.REM)),
        Triple(SleepStage.LIGHT, stats.lightMs, stageColor(SleepStage.LIGHT)),
        Triple(SleepStage.AWAKE, stats.awakeMs, stageColor(SleepStage.AWAKE)),
        Triple(SleepStage.NO_DATA, stats.noDataMs, stageColor(SleepStage.NO_DATA)),
    ).filter { it.second > 0 }
    val total = parts.sumOf { it.second }.coerceAtLeast(1)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))) {
            parts.forEach { (_, ms, color) ->
                Box(Modifier.weight((ms / total.toFloat()).coerceAtLeast(0.02f)).fillMaxHeight().background(color))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            parts.forEach { (stage, ms, color) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "${stageLabel(stage)} ${fmtDuration(ms)}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
