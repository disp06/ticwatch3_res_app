package com.disp06.rc.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.disp06.rc.shared.dsp.ActivityStats
import kotlin.math.roundToInt

/**
 * Steps & distance screen (new tab).
 *
 * Wiring (the only edit an existing file needs) — in ui/MainActivity.kt:
 *   1. add `Tab("Activity", Icons.Filled.Favorite)` to `tabs` (before Settings),
 *   2. add `private val statsVm: StatsViewModel by viewModels()` next to `vm`,
 *   3. add a branch `3 -> ActivityScreen(statsVm)` to the AnimatedContent `when`.
 */
@Composable
fun ActivityScreen(vm: StatsViewModel) {
    val days by vm.activityDays.collectAsStateWithLifecycle()
    val stride by vm.strideM.collectAsStateWithLifecycle()
    val goal by vm.stepGoal.collectAsStateWithLifecycle()
    val today = days.lastOrNull()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle("Activity", sub = "Steps & distance from the watch's step counter")
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("Steps today", fmtInt(today?.steps ?: 0), Modifier.weight(1f))
                StatCard("Distance", fmtDistance(today?.distanceM ?: 0.0), Modifier.weight(1f))
                StatCard("Active", "${today?.activeMinutes ?: 0} min", Modifier.weight(1f))
            }
            SectionCard(title = "Daily goal") {
                GoalBar((today?.steps ?: 0) / goal.toFloat())
                Text("${fmtInt(today?.steps ?: 0)} / ${fmtInt(goal)} steps", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SectionCard(title = "Today · steps per hour") {
                StepsHourlyChart(today?.hourly ?: List(24) { 0 }, Modifier.fillMaxWidth(), stride)
            }
            SectionCard(title = "Last 14 days") {
                DailyStepsChart(days.takeLast(14), goal, Modifier.fillMaxWidth(), stride)
            }
            SectionCard(title = "Distance estimate") {
                Text(
                    "Distance = steps × stride. There is no GPS track behind this — set your stride " +
                        "(≈ 0.413 × body height) and treat kilometres as ±15 %.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { vm.strideM.value = (vm.strideM.value - 0.01).coerceAtLeast(0.40) }) { Text("−") }
                    Text("stride ${(stride * 100).roundToInt()} cm", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    OutlinedButton(onClick = { vm.strideM.value = (vm.strideM.value + 0.01).coerceAtMost(1.20) }) { Text("+") }
                }
            }
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    SectionCard(modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Simple determinate progress bar (avoids the LinearProgressIndicator API churn across BOM versions). */
@Composable
private fun GoalBar(fractionRaw: Float, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val fraction = fractionRaw.coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(8.dp)) {
        val r = CornerRadius(4.dp.toPx())
        drawRoundRect(cs.surfaceVariant, size = size, cornerRadius = r)
        if (fraction > 0f) drawRoundRect(cs.primary, size = size.copy(width = size.width * fraction), cornerRadius = r)
    }
}
