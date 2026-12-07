package cn.qingheng.local

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

private const val minTrendSpan = 3_600_000.0
private val maxConnectedGap = Duration.ofDays(14).toMillis()

data class PlotPoint(val time: Long, val value: Double, val id: String) {
    val x get() = time.toDouble()
}

data class Window(val start: Double, val end: Double) {
    val span get() = end - start
    fun fractionAt(time: Double) = (time - start) / span
    fun timeAt(fraction: Double) = start + span * fraction

    fun transform(anchor: Double, panFraction: Double, zoom: Float, lower: Double, upper: Double, minSpan: Double = minTrendSpan): Window {
        val maxSpan = upper - lower
        val newSpan = (span / zoom.coerceIn(.1f, 10f)).coerceIn(minSpan.coerceAtMost(maxSpan), maxSpan)
        val s = (timeAt(anchor) - newSpan * anchor - panFraction * newSpan).coerceIn(lower, max(lower, upper - newSpan))
        return Window(s, s + newSpan)
    }
}

fun pointAt(points: List<PlotPoint>, x: Double) = points.minByOrNull { abs(it.x - x) }

internal fun calendarWindow(first: LocalDate, last: LocalDate, zone: ZoneId) = Window(
    first.atStartOfDay(zone).toInstant().toEpochMilli().toDouble(),
    last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli().toDouble(),
)

internal fun connectReadings(a: PlotPoint, b: PlotPoint) = b.time - a.time <= maxConnectedGap

internal data class TimeTick(val time: Double, val label: String, val center: Float)

private enum class TickStep(val unit: ChronoUnit, val stride: Long) {
    QuarterHour(ChronoUnit.MINUTES, 15), HalfHour(ChronoUnit.MINUTES, 30),
    Hour(ChronoUnit.HOURS, 1), TwoHours(ChronoUnit.HOURS, 2), ThreeHours(ChronoUnit.HOURS, 3),
    SixHours(ChronoUnit.HOURS, 6), TwelveHours(ChronoUnit.HOURS, 12),
    Day(ChronoUnit.DAYS, 1), TwoDays(ChronoUnit.DAYS, 2), Week(ChronoUnit.DAYS, 7), Fortnight(ChronoUnit.DAYS, 14),
    Month(ChronoUnit.MONTHS, 1), TwoMonths(ChronoUnit.MONTHS, 2), Quarter(ChronoUnit.MONTHS, 3), HalfYear(ChronoUnit.MONTHS, 6),
    Year(ChronoUnit.YEARS, 1), TwoYears(ChronoUnit.YEARS, 2), FiveYears(ChronoUnit.YEARS, 5), Decade(ChronoUnit.YEARS, 10);

    fun floor(local: LocalDateTime): LocalDateTime {
        val date = local.toLocalDate()
        return when (unit) {
            ChronoUnit.MINUTES -> local.withMinute((local.minute / stride * stride).toInt()).withSecond(0).withNano(0)
            ChronoUnit.HOURS -> date.atTime((local.hour / stride * stride).toInt(), 0)
            ChronoUnit.DAYS -> {
                val anchor = if (stride >= 7) 4L else 0L // Monday, 1970-01-05, for weekly ticks.
                val day = date.toEpochDay()
                LocalDate.ofEpochDay(day - Math.floorMod(day - anchor, stride)).atStartOfDay()
            }
            ChronoUnit.MONTHS -> date.withDayOfMonth(1).withMonth(((date.monthValue - 1) / stride * stride + 1).toInt()).atStartOfDay()
            else -> LocalDate.of((Math.floorDiv(date.year.toLong(), stride) * stride).toInt(), 1, 1).atStartOfDay()
        }
    }

    fun format(crossesDay: Boolean, crossesYear: Boolean) = DateTimeFormatter.ofPattern(when (unit) {
        ChronoUnit.MINUTES, ChronoUnit.HOURS -> if (crossesDay) "M月d日 HH:mm" else "HH:mm"
        ChronoUnit.DAYS -> if (crossesYear) "uuuu/M/d" else "M月d日"
        ChronoUnit.MONTHS -> if (crossesYear) "uuuu年M月" else "M月"
        else -> "uuuu年"
    }, Locale.CHINA)
}

/** Use the finest calendar stride whose measured labels fit without overlap. */
internal fun timeTicks(
    window: Window, zone: ZoneId, plotLeft: Float, plotWidth: Float, labelWidth: Float,
    gap: Float, maxLabels: Int, measure: (String) -> Float,
): List<TimeTick> {
    val start = Instant.ofEpochMilli(window.start.toLong()).atZone(zone).toLocalDateTime()
    val end = Instant.ofEpochMilli(kotlin.math.ceil(window.end).toLong() - 1).atZone(zone).toLocalDateTime()
    var fallback = emptyList<TimeTick>()
    for (step in TickStep.entries) {
        // Rule out very dense strides without walking the entire date range.
        if (window.span / step.unit.duration.toMillis() / step.stride > maxLabels + 2) continue
        val format = step.format(start.toLocalDate() != end.toLocalDate(), start.year != end.year)
        val labels = mutableListOf<TimeTick>()
        var previousRight = -gap
        var fits = true
        var local = step.floor(start)
        while (local <= end) {
            val zoned = local.atZone(zone)
            val time = zoned.toInstant().toEpochMilli().toDouble()
            // A skipped hour is not a clock tick. A skipped midnight can still mark its date.
            val validLocal = !step.unit.isTimeBased || zoned.toLocalDateTime() == local
            if (validLocal && time >= window.start && time < window.end && (labels.lastOrNull()?.time ?: Double.NEGATIVE_INFINITY) < time) {
                val label = format.format(local)
                val half = measure(label) / 2f
                if (2 * half <= labelWidth) {
                    val center = (plotLeft + plotWidth * window.fractionAt(time).toFloat()).coerceIn(half, labelWidth - half)
                    fits = fits && center - half >= previousRight + gap
                    labels += TimeTick(time, label, center)
                    previousRight = center + half
                } else fits = false
            }
            if (labels.size > maxLabels) break
            local = local.plus(step.stride, step.unit)
        }
        if (fits && labels.size in 2..maxLabels) return labels
        if (fallback.isEmpty() && labels.size in 1..maxLabels) {
            fallback = listOf(labels.minBy { abs(it.time - window.timeAt(.5)) })
        }
    }
    if (fallback.isNotEmpty()) return fallback
    // A narrow viewport around a clock change may contain no aligned local tick.
    val minute = Instant.ofEpochMilli(window.timeAt(.5).toLong()).truncatedTo(ChronoUnit.MINUTES)
    val label = TickStep.Hour.format(start.toLocalDate() != end.toLocalDate(), false).format(minute.atZone(zone))
    val half = measure(label) / 2
    return if (window.span <= Duration.ofHours(12).toMillis() && 2 * half <= labelWidth) {
        val time = minute.toEpochMilli().toDouble()
        val center = (plotLeft + plotWidth * window.fractionAt(time).toFloat()).coerceIn(half, labelWidth - half)
        listOf(TimeTick(time, label, center))
    } else emptyList()
}
