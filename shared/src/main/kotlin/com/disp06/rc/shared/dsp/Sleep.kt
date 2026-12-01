package com.disp06.rc.shared.dsp

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** Minimal night-time metric row (decoupled from Room), like [MetricPoint] but with steps. */
data class SleepPoint(
    /** Start of the 5-minute analysis window. */
    val timestampMs: Long,
    val heartRate: Double?,
    val activity: Activity,
    /** Steps inside the window; 0 or null while asleep. */
    val steps: Int?,
)

enum class SleepStage { AWAKE, LIGHT, DEEP, REM, NO_DATA }

data class StageSegment(val startMs: Long, val endMs: Long, val stage: SleepStage)

data class SleepStats(
    /** onset → wake. */
    val durationMs: Long,
    val asleepMs: Long,
    val awakeMs: Long,
    val deepMs: Long,
    val lightMs: Long,
    val remMs: Long,
    /** Time inside the session with no data at all (essential mode / watch off). */
    val noDataMs: Long,
    /** Number of awake segments inside the session. */
    val awakenings: Int,
    /** asleep / observed in-bed time; null when > ⅓ of the night is unobserved. */
    val efficiency: Double?,
    /** 0..100; null when the night is mostly unobserved (see [Sleep.score]). */
    val score: Int?,
)

data class SleepSession(
    /** Local date of the evening the night started. */
    val nightDate: LocalDate,
    val onsetMs: Long,
    val wakeMs: Long,
    val segments: List<StageSegment>,
    val stats: SleepStats,
    /** True when onset/wake were reconstructed from gap edges or entered by hand. */
    val estimated: Boolean,
    /** True when ≥ [Sleep.ESSENTIAL_GAP_MS] of the session is missing (essential mode). */
    val essentialGap: Boolean,
    /** "auto" (from sensor windows) or "manual" (logged from the watch's sleep history). */
    val source: String,
)

/**
 * Sleep detection over 5-minute windows.
 *
 * The TicWatch drops into essential mode at night, so the middle of a typical night is one long
 * hole in the data. This analyzer is built around that: a hole ≥ [GAP_MS] becomes a NO_DATA
 * segment instead of breaking the session, and when the hole is ≥ 2 h the session edges are
 * reconstructed from the last window before and the first window after the gap (marked
 * `estimated`, no score). For exact numbers the user can copy the session from the watch's own
 * sleep history — [mergeManual] folds those entries in.
 *
 * Staging is a wrist heuristic, not polysomnography: motion-free windows with HR in the lowest
 * session quartile count as DEEP, motion-free windows with HR in the top quartile during the
 * second half of the night count as REM-like, everything else asleep is LIGHT.
 */
object Sleep {
    /** A night spans 18:00 local → next day 14:00 local. */
    const val EVENING_HOUR = 18
    const val MORNING_HOUR = 14
    /** No windows for longer than this = NO_DATA segment. */
    const val GAP_MS = 30 * 60_000L
    /** A NO_DATA stretch this long means the watch was (almost certainly) in essential mode. */
    const val ESSENTIAL_GAP_MS = 45 * 60_000L
    /** Gap from which a session may be reconstructed from its edges alone. */
    private const val RECONSTRUCT_GAP_MS = 2 * 60 * 60_000L
    private const val MIN_SESSION_MS = 60 * 60_000L
    /** Consecutive asleep windows needed to count as sleep onset (3 × 5 min). */
    private const val ONSET_RUN = 3
    /** More steps than this in a 5-minute window = definitely awake. */
    private const val AWAKE_STEPS = 10

    /** True when the window looks like sleep: still wrist and no walking. */
    private fun asleep(p: SleepPoint): Boolean {
        if ((p.steps ?: 0) > AWAKE_STEPS) return false
        return when (p.activity) {
            Activity.STILL -> true
            Activity.UNKNOWN -> (p.steps ?: 0) == 0
            Activity.LIGHT, Activity.MODERATE, Activity.ACTIVE -> false
        }
    }

    /** All detectable nights in [points], oldest first. */
    fun nights(points: List<SleepPoint>, zone: ZoneId): List<SleepSession> {
        if (points.isEmpty()) return emptyList()
        val sorted = points.sortedBy { it.timestampMs }
        val out = ArrayList<SleepSession>()
        var d = nightDate(sorted.first().timestampMs, zone)
        val last = nightDate(sorted.last().timestampMs, zone)
        while (!d.isAfter(last)) {
            nightSession(d, sorted, zone)?.let { out += it }
            d = d.plusDays(1)
        }
        return out
    }

    /** The night a timestamp belongs to: before 14:00 → the previous evening's night. */
    private fun nightDate(ts: Long, zone: ZoneId): LocalDate {
        val z = Instant.ofEpochMilli(ts).atZone(zone)
        return if (z.hour >= MORNING_HOUR) z.toLocalDate() else z.toLocalDate().minusDays(1)
    }

    private fun nightSession(night: LocalDate, all: List<SleepPoint>, zone: ZoneId): SleepSession? {
        val from = night.atTime(EVENING_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val to = night.plusDays(1).atTime(MORNING_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val w = all.filter { it.timestampMs in from until to }
        if (w.isEmpty()) return null

        // Longest hole between consecutive windows — essential mode's signature.
        // gapStart = end of the last window before the hole, gapEnd = start of the first one after.
        var gapStart = -1L
        var gapEnd = -1L
        var gapLen = 0L
        for (i in 1 until w.size) {
            val g = w[i].timestampMs - w[i - 1].timestampMs
            if (g > gapLen) { gapLen = g; gapStart = w[i - 1].timestampMs + Analyzer.WINDOW_MS; gapEnd = w[i].timestampMs }
        }

        // Sleep onset = first run of ONSET_RUN consecutive asleep windows; wake = end of the last run.
        val runs = asleepRuns(w)
        var estimated = false
        var onset: Long
        var wake: Long
        if (runs.isEmpty()) {
            // Nothing measurable — but a long hole still tells us roughly when we slept.
            if (gapLen < RECONSTRUCT_GAP_MS) return null
            onset = gapStart; wake = gapEnd; estimated = true
        } else {
            onset = runs.first().first
            wake = runs.last().second
            // A ≥2 h hole touching a session edge means the run-based edge is just where the
            // recording stopped (essential mode) — extend to the far side of the hole.
            if (gapLen >= RECONSTRUCT_GAP_MS && gapStart in onset..wake) {
                if (gapEnd > wake) { wake = gapEnd; estimated = true }
                if (gapStart < onset + Analyzer.WINDOW_MS) { onset = gapStart; estimated = true }
            }
        }
        if (wake - onset < MIN_SESSION_MS) return null

        val segments = segments(w, onset, wake)
        val deep = sumStage(segments, SleepStage.DEEP)
        val rem = sumStage(segments, SleepStage.REM)
        val light = sumStage(segments, SleepStage.LIGHT)
        val awakeMs = sumStage(segments, SleepStage.AWAKE)
        val noData = sumStage(segments, SleepStage.NO_DATA)
        val asleepMs = deep + rem + light
        val awakenings = segments.count { it.stage == SleepStage.AWAKE }
        val durationMs = wake - onset
        val efficiency = if (noData * 3 > durationMs) null
            else asleepMs.toDouble() / (durationMs - noData).coerceAtLeast(1L)
        val essentialGap = noData >= ESSENTIAL_GAP_MS
        return SleepSession(
            nightDate = night,
            onsetMs = onset, wakeMs = wake,
            segments = segments,
            stats = SleepStats(
                durationMs = durationMs, asleepMs = asleepMs, awakeMs = awakeMs,
                deepMs = deep, lightMs = light, remMs = rem, noDataMs = noData,
                awakenings = awakenings,
                efficiency = efficiency,
                score = if (efficiency == null) null else score(asleepMs, efficiency, deep + rem, awakenings),
            ),
            estimated = estimated,
            essentialGap = essentialGap,
            source = "auto",
        )
    }

    /** Runs of ≥ [ONSET_RUN] consecutive asleep windows, as (startMs, endMs) pairs. */
    private fun asleepRuns(w: List<SleepPoint>): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var runStart = -1L
        var prevEnd = -1L
        fun close() {
            if (runStart >= 0 && prevEnd - runStart >= ONSET_RUN * Analyzer.WINDOW_MS) out += runStart to prevEnd
            runStart = -1
        }
        for (p in w) {
            if (asleep(p)) {
                if (runStart < 0) runStart = p.timestampMs
                prevEnd = p.timestampMs + Analyzer.WINDOW_MS
            } else close()
        }
        close()
        return out
    }

    /** Stage segments covering [onset, wake]; holes longer than [GAP_MS] become NO_DATA. */
    private fun segments(w: List<SleepPoint>, onset: Long, wake: Long): List<StageSegment> {
        val inSession = w.filter { it.timestampMs in onset until wake }
        val hrs = inSession.filter { asleep(it) }.mapNotNull { it.heartRate }
        val p25 = percentile(hrs, 0.25)
        val p75 = percentile(hrs, 0.75)
        val stratify = hrs.size >= 12 // need ≈ 1 h of asleep HR to stratify meaningfully

        val out = ArrayList<StageSegment>()
        var cur: StageSegment? = null
        fun push(stage: SleepStage, start: Long, end: Long) {
            val c = cur
            if (c != null && c.stage == stage && c.endMs >= start) cur = StageSegment(c.startMs, end, stage)
            else { c?.let { out += it }; cur = StageSegment(start, end, stage) }
        }
        var prevEnd = onset
        for (p in inSession) {
            if (p.timestampMs - prevEnd > GAP_MS) push(SleepStage.NO_DATA, prevEnd, p.timestampMs)
            val end = minOf(p.timestampMs + Analyzer.WINDOW_MS, wake)
            push(stageOf(p, p25, p75, onset, wake, stratify), p.timestampMs, end)
            prevEnd = end
        }
        if (wake - prevEnd > GAP_MS) push(SleepStage.NO_DATA, prevEnd, wake)
        cur?.let { out += it }
        return out
    }

    private fun stageOf(p: SleepPoint, p25: Double, p75: Double, onset: Long, wake: Long, stratify: Boolean): SleepStage {
        if (!asleep(p)) return SleepStage.AWAKE
        val hr = p.heartRate ?: return SleepStage.LIGHT
        if (!stratify) return SleepStage.LIGHT
        if (hr <= p25) return SleepStage.DEEP
        // REM-like: relatively high HR while motionless, in the second half of the night.
        if (hr >= p75 && p.timestampMs - onset > (wake - onset) / 2) return SleepStage.REM
        return SleepStage.LIGHT
    }

    /**
     * 0–100: 40 duration (vs 8 h), 30 efficiency (95 %+ = full), 20 restorative share
     * (deep + REM ≥ 40 % of sleep = full), 10 continuity (0 awakenings = full).
     */
    fun score(asleepMs: Long, efficiency: Double, restorativeMs: Long, awakenings: Int): Int {
        val durScore = (asleepMs / (8 * 3_600_000.0)).coerceIn(0.0, 1.0) * 40
        val effScore = ((efficiency - 0.70) / 0.25).coerceIn(0.0, 1.0) * 30
        val restScore = if (asleepMs <= 0) 0.0
            else (restorativeMs.toDouble() / asleepMs / 0.40).coerceIn(0.0, 1.0) * 20
        val contScore = (1 - awakenings / 6.0).coerceIn(0.0, 1.0) * 10
        return (durScore + effScore + restScore + contScore).roundToInt()
    }

    /**
     * Folds manually logged sessions (e.g. copied from the watch's own sleep history) into the
     * auto-detected list. A manual session replaces the auto session of the same night.
     * [manual] = (fellAsleepMs, wokeMs) pairs. Manual sessions have no stages; their score is
     * duration-only. Result is sorted oldest first.
     */
    fun mergeManual(auto: List<SleepSession>, manual: List<Pair<Long, Long>>, zone: ZoneId): List<SleepSession> {
        val manualSessions = manual.filter { it.second - it.first >= MIN_SESSION_MS }.map { (s, e) ->
            val dur = e - s
            SleepSession(
                nightDate = nightDate(s + dur / 2, zone),
                onsetMs = s, wakeMs = e,
                segments = listOf(StageSegment(s, e, SleepStage.LIGHT)),
                stats = SleepStats(
                    durationMs = dur, asleepMs = dur, awakeMs = 0,
                    deepMs = 0, lightMs = dur, remMs = 0, noDataMs = 0,
                    awakenings = 0, efficiency = null,
                    score = (dur / (8 * 3_600_000.0)).coerceIn(0.0, 1.0).times(100).roundToInt(),
                ),
                estimated = true, essentialGap = false, source = "manual",
            )
        }
        val manualNights = manualSessions.map { it.nightDate }.toSet()
        return (auto.filter { it.nightDate !in manualNights } + manualSessions).sortedBy { it.onsetMs }
    }

    private fun sumStage(segments: List<StageSegment>, s: SleepStage) =
        segments.filter { it.stage == s }.sumOf { it.endMs - it.startMs }

    private fun percentile(v: List<Double>, p: Double): Double {
        if (v.isEmpty()) return Double.NaN
        val s = v.sorted()
        return s[((s.size - 1) * p).toInt()]
    }
}
