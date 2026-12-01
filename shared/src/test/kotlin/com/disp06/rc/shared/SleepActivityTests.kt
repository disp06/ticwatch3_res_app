package com.disp06.rc.shared

import com.disp06.rc.shared.dsp.Activity
import com.disp06.rc.shared.dsp.ActivityStats
import com.disp06.rc.shared.dsp.Analyzer
import com.disp06.rc.shared.dsp.Sleep
import com.disp06.rc.shared.dsp.SleepPoint
import com.disp06.rc.shared.dsp.SleepStage
import com.disp06.rc.shared.dsp.StepsPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SleepActivityTests {

    private val zone: ZoneId = ZoneId.of("Europe/Moscow")
    private val night: LocalDate = LocalDate.of(2026, 11, 20)

    private fun at(date: LocalDate, h: Int, m: Int): Long =
        date.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private fun asleepWindow(ts: Long, hr: Double) =
        SleepPoint(ts, hr, Activity.STILL, 0)

    private fun awakeWindow(ts: Long, steps: Int = 200) =
        SleepPoint(ts, 75.0, Activity.LIGHT, steps)

    /** A full recorded night: awake 22:00–23:00, asleep 23:00–06:30, awake after. */
    private fun cleanNight(): List<SleepPoint> {
        val out = ArrayList<SleepPoint>()
        var t = at(night, 18, 0)
        val end = at(night.plusDays(1), 14, 0)
        while (t < end) {
            out += when {
                t < at(night, 23, 0) -> awakeWindow(t)
                t < at(night.plusDays(1), 6, 30) -> {
                    // HR drifts: low in the first half (deep), higher late (REM-like).
                    val deep = t < at(night.plusDays(1), 2, 0)
                    asleepWindow(t, if (deep) 52.0 else 58.0)
                }
                else -> awakeWindow(t)
            }
            t += Analyzer.WINDOW_MS
        }
        return out
    }

    @Test
    fun `clean night is detected with stages and a score`() {
        val sessions = Sleep.nights(cleanNight(), zone)
        assertEquals(1, sessions.size)
        val s = sessions[0]
        assertEquals(night, s.nightDate)
        assertEquals(at(night, 23, 0), s.onsetMs)
        assertEquals(at(night.plusDays(1), 6, 30), s.wakeMs)
        assertFalse(s.estimated)
        assertFalse(s.essentialGap)
        assertTrue(s.stats.deepMs > 0)
        assertTrue(s.stats.remMs > 0)
        assertTrue(s.stats.lightMs >= 0)
        assertNotNull(s.stats.efficiency)
        assertTrue(s.stats.efficiency!! > 0.9)
        assertNotNull(s.stats.score)
        assertTrue(s.stats.score!! >= 70)
    }

    @Test
    fun `essential mode gap is kept as one estimated session`() {
        // Recording stops at 23:30 and resumes at 06:45 — the watch was in essential mode.
        val out = ArrayList<SleepPoint>()
        var t = at(night, 18, 0)
        while (t < at(night, 23, 30)) {
            out += if (t < at(night, 22, 30)) awakeWindow(t) else asleepWindow(t, 54.0)
            t += Analyzer.WINDOW_MS
        }
        t = at(night.plusDays(1), 6, 45)
        while (t < at(night.plusDays(1), 14, 0)) {
            out += awakeWindow(t, 300)
            t += Analyzer.WINDOW_MS
        }
        val sessions = Sleep.nights(out, zone)
        assertEquals(1, sessions.size)
        val s = sessions[0]
        assertTrue(s.essentialGap)
        assertTrue(s.estimated) // wake edge reconstructed from the far side of the gap
        assertEquals(at(night.plusDays(1), 6, 45), s.wakeMs)
        assertTrue(s.stats.noDataMs >= 6 * 3_600_000L)
        assertNull(s.stats.score) // mostly unobserved → no score
        assertNull(s.stats.efficiency)
        assertTrue(s.segments.any { it.stage == SleepStage.NO_DATA })
    }

    @Test
    fun `fragmented night counts awakenings`() {
        val out = cleanNight().map { p ->
            // Two bathroom trips: 01:10 and 04:20, ten minutes each.
            val t1 = at(night.plusDays(1), 1, 10)
            val t2 = at(night.plusDays(1), 4, 20)
            if ((p.timestampMs in t1 until t1 + 10 * 60_000) || (p.timestampMs in t2 until t2 + 10 * 60_000))
                awakeWindow(p.timestampMs, 60)
            else p
        }
        val s = Sleep.nights(out, zone).single()
        assertEquals(2, s.stats.awakenings)
        assertTrue(s.stats.awakeMs >= 20 * 60_000L)
    }

    @Test
    fun `short still periods during the day are not sleep`() {
        val out = ArrayList<SleepPoint>()
        var t = at(night, 18, 0)
        while (t < at(night, 23, 30)) {
            // 30 still minutes on the sofa (too short for onset) between activity.
            val still = t in at(night, 20, 0) until at(night, 20, 30)
            out += if (still) asleepWindow(t, 60.0) else awakeWindow(t)
            t += Analyzer.WINDOW_MS
        }
        assertTrue(Sleep.nights(out, zone).isEmpty())
    }

    @Test
    fun `manual session replaces the auto session of the same night`() {
        val auto = Sleep.nights(cleanNight(), zone)
        assertEquals(1, auto.size)
        val manual = listOf(at(night, 23, 20) to at(night.plusDays(1), 6, 50))
        val merged = Sleep.mergeManual(auto, manual, zone)
        assertEquals(1, merged.size)
        assertEquals("manual", merged[0].source)
        assertTrue(merged[0].estimated)
        assertEquals(at(night, 23, 20), merged[0].onsetMs)
        assertEquals(at(night.plusDays(1), 6, 50), merged[0].wakeMs)
    }

    @Test
    fun `steps aggregate per day with distance and hourly buckets`() {
        val day1 = night
        val day2 = night.plusDays(1)
        val pts = ArrayList<StepsPoint>()
        // Day 1: 100 steps at 08:05, 300 at 08:10, 500 at 18:00.
        pts += StepsPoint(at(day1, 8, 5), 100)
        pts += StepsPoint(at(day1, 8, 10), 300)
        pts += StepsPoint(at(day1, 18, 0), 500)
        // Day 2: 1000 at 09:00, plus a null (no step counter reading).
        pts += StepsPoint(at(day2, 9, 0), 1000)
        pts += StepsPoint(at(day2, 10, 0), null)

        val days = ActivityStats.daily(pts, zone, strideM = 0.8)
        assertEquals(2, days.size)
        assertEquals(day1, days[0].date)
        assertEquals(900, days[0].steps)
        assertEquals(720.0, days[0].distanceM, 1e-9)
        assertEquals(400, days[0].hourly[8]) // 100 + 300 in the 08:00 bucket
        assertEquals(500, days[0].hourly[18])
        assertEquals(15, days[0].activeMinutes) // three windows ≥ 40 steps × 5 min
        assertEquals(1000, days[1].steps)
        assertEquals(800.0, days[1].distanceM, 1e-9)
    }

    @Test
    fun `stride estimate follows body height`() {
        assertEquals(0.74, ActivityStats.strideM(179.2), 0.01)
        assertEquals(0.62, ActivityStats.strideM(150.0), 0.01)
    }
}
