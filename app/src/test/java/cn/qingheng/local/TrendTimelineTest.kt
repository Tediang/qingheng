package cn.qingheng.local

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TrendTimelineTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 11, 1)
    private val hour = 3_600_000.0

    @Test fun readingsAreSpacedByElapsedTimeNotCount() {
        val window = calendarWindow(day, day.plusDays(29), zone)
        val first = PlotPoint(window.timeAt(1.0 / 30).toLong(), 70.0, "first")
        val nextDay = PlotPoint((first.x + 24 * hour).toLong(), 71.0, "next")
        val twoWeeksLater = PlotPoint((nextDay.x + 14 * 24 * hour).toLong(), 69.0, "later")
        val dayDistance = window.fractionAt(nextDay.x) - window.fractionAt(first.x)
        val gapDistance = window.fractionAt(twoWeeksLater.x) - window.fractionAt(nextDay.x)
        assertEquals(dayDistance * 14, gapDistance, .000001)
        assertEquals(30 * 24 * hour, window.span, 0.0)
        assertEquals(first.x, window.timeAt(window.fractionAt(first.x)), .001)
        assertTrue(connectReadings(nextDay, twoWeeksLater))
        assertFalse(connectReadings(first, twoWeeksLater))
    }

    @Test fun zoomKeepsSameDayReadingsDistinctAndCentresOnAnchor() {
        val window = calendarWindow(day, day, zone)
        val middle = window.timeAt(.5)
        val earlier = PlotPoint((middle - 15 * 60_000).toLong(), 70.0, "before")
        val later = PlotPoint((middle + 15 * 60_000).toLong(), 69.0, "after")
        val zoomed = window.transform(.5, 0.0, 8f, window.start, window.end)
        assertEquals(middle, zoomed.timeAt(.5), 0.0)
        assertEquals(3 * hour, zoomed.span, 0.0)
        assertEquals(later, pointAt(listOf(earlier, later), zoomed.timeAt(.6)))
        assertEquals(earlier, pointAt(listOf(earlier, later), zoomed.timeAt(.4)))
        assertEquals(hour, zoomed.transform(.5, 0.0, 8f, window.start, window.end).span, 0.0)
    }

    @Test fun tickLabelsAdaptToSpanAndMeasuredSpace() {
        val month = calendarWindow(day, day.plusDays(29), zone)
        val normal = timeTicks(month, zone, 40f, 272f, 328f, 8f, 4) { it.length * 10f }
        val large = timeTicks(month, zone, 70f, 176f, 262f, 8f, 4) { it.length * 18f }
        assertTrue(normal.size in 2..4)
        assertTrue(large.isNotEmpty() && large.size < normal.size)
        assertTrue(normal.all { it.label.matches(Regex("11月[0-9]+日")) })
        large.zipWithNext().forEach { (a, b) ->
            assertTrue(b.center - a.center >= (a.label.length + b.label.length) * 9 + 8)
        }
        val midday = Window(month.start + 8 * hour, month.start + 16 * hour)
        val intraday = timeTicks(midday, zone, 40f, 272f, 328f, 8f, 4) { it.length * 8f }
        assertTrue(intraday.size in 2..4)
        assertTrue(intraday.all { it.label.matches(Regex("[0-9]{2}:[0-9]{2}")) })
        val years = calendarWindow(day.minusYears(5), day, zone)
        val yearly = timeTicks(years, zone, 40f, 272f, 328f, 8f, 4) { it.length * 10f }
        assertTrue(yearly.size in 2..4)
        assertTrue(yearly.all { it.label.matches(Regex("[0-9]{4}年")) })
    }

    @Test fun localDayUsesCalendarBoundariesOnClockChange() {
        val newYork = ZoneId.of("America/New_York")
        val window = calendarWindow(LocalDate.of(2026, 3, 8), LocalDate.of(2026, 3, 8), newYork)
        assertEquals(23 * hour, window.span, 0.0)
        val ticks = timeTicks(window, newYork, 30f, 530f, 580f, 8f, 7) { it.length * 8f }
        assertTrue(ticks.size >= 2)
        assertTrue(ticks.all { tick ->
            val local = Instant.ofEpochMilli(tick.time.toLong()).atZone(newYork)
            local.dayOfMonth == 8 && local.hour != 2 && ':' in tick.label
        })
    }
}
