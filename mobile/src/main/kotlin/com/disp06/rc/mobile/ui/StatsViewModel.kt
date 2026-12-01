package com.disp06.rc.mobile.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.disp06.rc.mobile.data.AppDb
import com.disp06.rc.mobile.data.DiaryEntry
import com.disp06.rc.shared.dsp.Activity
import com.disp06.rc.shared.dsp.ActivityStats
import com.disp06.rc.shared.dsp.DayActivity
import com.disp06.rc.shared.dsp.Sleep
import com.disp06.rc.shared.dsp.SleepPoint
import com.disp06.rc.shared.dsp.SleepSession
import com.disp06.rc.shared.dsp.StepsPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * ViewModel behind [ActivityScreen] and [SleepScreen]. Deliberately separate from
 * [MainViewModel] so the new screens are pure additions — wiring them in only takes two
 * extra tabs in MainActivity (see the file headers of the screens).
 */
class StatsViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDb.get(app)
    private val zone = ZoneId.systemDefault()

    /** Last 30 days of 5-minute windows (≤ 8 640 rows) — same range MainViewModel uses. */
    private val month = db.metrics().since(System.currentTimeMillis() - 30 * 86_400_000L)

    /** Stride length for the distance estimate; adjustable on the Activity screen. */
    val strideM = MutableStateFlow(ActivityStats.DEFAULT_STRIDE_M)
    val stepGoal = MutableStateFlow(ActivityStats.DEFAULT_GOAL)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    /** Steps/distance per calendar day, oldest first. Recomputed when the stride changes. */
    val activityDays: StateFlow<List<DayActivity>> = combine(month, strideM) { l, stride ->
        ActivityStats.daily(l.map { StepsPoint(it.timestamp, it.steps) }, zone, stride)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Auto-detected nights merged with sessions logged by hand from the watch's own sleep
     * history. Manual logging matters because the watch drops into essential mode at night:
     * the middle of a recorded night is then one long NO_DATA gap, and the session the watch
     * itself shows in the morning is the only exact source.
     */
    val sleep: StateFlow<List<SleepSession>> = combine(month, db.diary().search(0, "sleep", "")) { l, diary ->
        val points = l.map {
            SleepPoint(
                it.timestamp, it.heartRate,
                runCatching { Activity.valueOf(it.activity) }.getOrDefault(Activity.UNKNOWN),
                it.steps,
            )
        }
        val manual = diary.filter { it.type == "manual" && (it.value ?: 0.0) > 0 }
            .map { (it.timestamp - (it.value!! * 3_600_000).toLong()) to it.timestamp }
        Sleep.mergeManual(Sleep.nights(points, zone), manual, zone)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Logs a night copied from the watch's sleep history. Stored as a diary entry with
     * metric "sleep" (timestamp = wake time, value = duration in hours), so no schema
     * change is needed and the night is rebuilt from those two numbers.
     */
    fun logSleep(fellAsleepMs: Long, wokeMs: Long, note: String) = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val hours = (wokeMs - fellAsleepMs) / 3_600_000.0
            require(hours in 0.5..20.0) { "sleep duration out of range" }
            db.diary().insert(
                DiaryEntry(
                    timestamp = wokeMs, type = "manual", metric = "sleep",
                    value = hours, note = note.trim(), tags = "sleep,watch-history",
                )
            )
            _messages.tryEmit("Sleep logged")
        }.onFailure { _messages.tryEmit("Error: ${it.message}") }
    }
}
