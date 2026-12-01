package com.disp06.rc.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * Sleep screen (new tab).
 *
 * Designed around the TicWatch's essential mode: when the watch sleeps, so does the recording,
 * and the night arrives as a few evening/morning windows around one long gap. Auto detection
 * still gives onset/wake (marked "est."); the hypnogram shows the gap explicitly, and the
 * "Log sleep from watch history" button lets you copy the exact session the watch itself
 * tracked overnight — it replaces the auto estimate for that night.
 *
 * Wiring: same as ActivityScreen — one more Tab ("Sleep", Icons.Filled.Star) and a branch
 * `4 -> SleepScreen(statsVm)` in MainActivity's AnimatedContent.
 */
@Composable
fun SleepScreen(vm: StatsViewModel) {
    val sessions by vm.sleep.collectAsStateWithLifecycle()
    var showLog by remember { mutableStateOf(false) }
    val last = sessions.lastOrNull()
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()) }
    val dateFmt = remember { DateTimeFormatter.ofPattern("EEE d MMM") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle("Sleep", sub = "Gap-aware detection for essential-mode nights")
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (last == null) {
                SectionCard {
                    Text(
                        "No nights detected yet. Sleep is found from still, step-free windows between 18:00 and 14:00; " +
                            "nights when the watch was in essential mode are reconstructed from the gap edges. " +
                            "You can also log a night straight from the watch's sleep history below.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                SectionCard(title = "Night of ${last.nightDate.format(dateFmt)}") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(fmtDuration(last.stats.asleepMs), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                "asleep · ${timeFmt.format(Instant.ofEpochMilli(last.onsetMs))}–${timeFmt.format(Instant.ofEpochMilli(last.wakeMs))}" +
                                    if (last.estimated) " (est.)" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(last.stats.score?.toString() ?: "—", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                            Text(
                                last.stats.efficiency?.let { "score · eff. ${(it * 100).roundToInt()} %" } ?: "score",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (last.essentialGap) {
                        Text(
                            "The watch was in essential mode for ${fmtDuration(last.stats.noDataMs)} of this night — " +
                                "that stretch is reconstructed from the edges and has no stages. " +
                                "Log the night from the watch's sleep history for exact numbers.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (last.source == "manual") {
                        Text(
                            "Logged from the watch's sleep history.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                SectionCard(title = "Stages") {
                    HypnogramChart(last, Modifier.fillMaxWidth())
                    StageBreakdownBar(last.stats, Modifier.fillMaxWidth())
                }
            }
            OutlinedButton(onClick = { showLog = true }, Modifier.fillMaxWidth()) {
                Text("Log sleep from watch history")
            }
            SectionCard(title = "History") {
                if (sessions.isEmpty()) {
                    Text("Nothing yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    sessions.takeLast(7).reversed().forEach { s ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(s.nightDate.format(dateFmt), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                buildString {
                                    append(fmtDuration(s.stats.durationMs))
                                    s.stats.score?.let { append(" · $it") }
                                    if (s.source == "manual") append(" · manual") else if (s.estimated) append(" · est.")
                                },
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
    if (showLog) {
        LogSleepDialog(
            onDismiss = { showLog = false },
            onSave = { f, w, n -> vm.logSleep(f, w, n); showLog = false },
        )
    }
}

/** Manual entry of a night as shown by the watch's own sleep history (TicSleep). */
@Composable
private fun LogSleepDialog(onDismiss: () -> Unit, onSave: (fellAsleepMs: Long, wokeMs: Long, note: String) -> Unit) {
    var asleep by remember { mutableStateOf("") }
    var woke by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val parsed = remember(asleep, woke) { parseSleepTimes(asleep, woke) }
    val touched = asleep.isNotBlank() && woke.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log sleep from watch") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Copy the times from the watch's sleep history. The entry replaces the auto estimate for that night.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    asleep, { asleep = it }, label = { Text("Fell asleep (HH:mm)") }, placeholder = { Text("23:20") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    woke, { woke = it }, label = { Text("Woke up (HH:mm)") }, placeholder = { Text("06:45") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    note, { note = it }, label = { Text("Note (optional, e.g. deep 1 h 20 m)") }, modifier = Modifier.fillMaxWidth(),
                )
                if (touched && parsed == null) {
                    Text("Use HH:mm, e.g. 23:40", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let { (f, w) -> onSave(f, w, note) } }, enabled = parsed != null) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * "23:20" + "06:45" → timestamps of the most recent matching night: wake is the latest past
 * occurrence of the wake time, onset is the latest time before it matching the asleep time.
 */
private fun parseSleepTimes(asleepTxt: String, wokeTxt: String): Pair<Long, Long>? {
    fun parse(s: String): Pair<Int, Int>? {
        val m = Regex("""(\d{1,2})[:.](\d{2})""").matchEntire(s.trim()) ?: return null
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) h to min else null
    }
    val a = parse(asleepTxt) ?: return null
    val w = parse(wokeTxt) ?: return null
    val zone = ZoneId.systemDefault()
    val now = ZonedDateTime.now(zone)
    var wake = now.withHour(w.first).withMinute(w.second).withSecond(0).withNano(0)
    if (wake.isAfter(now)) wake = wake.minusDays(1)
    var onset = wake.withHour(a.first).withMinute(a.second)
    if (!onset.isBefore(wake)) onset = onset.minusDays(1)
    return onset.toInstant().toEpochMilli() to wake.toInstant().toEpochMilli()
}
