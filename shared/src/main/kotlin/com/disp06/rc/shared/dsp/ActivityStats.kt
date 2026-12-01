package com.disp06.rc.shared.dsp

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Minimal steps row used by the activity aggregation (decoupled from Room),
 * in the same spirit as [MetricPoint].
 */
data class StepsPoint(
    /** Start of the 5-minute analysis window. */
    val timestampMs: Long,
    /** Steps walked during that window (delta of the watch's step counter). */
    val steps: Int?,
)

/** One calendar day of walking, aggregated from 5-minute windows. */
data class DayActivity(
    /** Local midnight of the day. */
    val dayStartMs: Long,
    val date: LocalDate,
    val steps: Int,
    /** steps × stride length. An estimate, not a measurement — see [ActivityStats.strideM]. */
    val distanceM: Double,
    /** 5-minute windows with ≥ [ActivityStats.MIN_ACTIVE_STEPS] steps, × 5 minutes. */
    val activeMinutes: Int,
    /** Steps per hour of day (index 0 = 00:00–01:00 … 23 = 23:00–24:00). */
    val hourly: List<Int>,
)

object ActivityStats {
    /** Fallback stride length when body height is unknown (~0.413 × 1.79 m). */
    const val DEFAULT_STRIDE_M = 0.74
    /** Steps in one 5-minute window that count as "active" (≈ slow walking). */
    const val MIN_ACTIVE_STEPS = 40
    const val DEFAULT_GOAL = 10_000

    /**
     * Common height-based stride estimate: ≈ 0.413 × height.
     * Distance from steps is only as good as this number — treat kilometres as ±15 %.
     */
    fun strideM(heightCm: Double): Double = heightCm * 0.413 / 100.0

    fun distanceM(steps: Int, strideM: Double = DEFAULT_STRIDE_M): Double = steps * strideM

    /** Per-calendar-day aggregation, oldest first. Windows without a step count are ignored. */
    fun daily(points: List<StepsPoint>, zone: ZoneId, strideM: Double = DEFAULT_STRIDE_M): List<DayActivity> {
        val windowMin = (Analyzer.WINDOW_MS / 60_000L).toInt()
        return points.filter { it.steps != null }
            .groupBy { Instant.ofEpochMilli(it.timestampMs).atZone(zone).toLocalDate() }
            .toSortedMap()
            .map { (date, rows) ->
                val hourly = MutableList(24) { 0 }
                var steps = 0
                var active = 0
                for (r in rows) {
                    val s = r.steps ?: continue
                    steps += s
                    if (s >= MIN_ACTIVE_STEPS) active++
                    hourly[Instant.ofEpochMilli(r.timestampMs).atZone(zone).hour] += s
                }
                DayActivity(
                    dayStartMs = date.atStartOfDay(zone).toInstant().toEpochMilli(),
                    date = date,
                    steps = steps,
                    distanceM = distanceM(steps, strideM),
                    activeMinutes = active * windowMin,
                    hourly = hourly,
                )
            }
    }
}
