package com.meteocompare.app.data.repository

import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.domain.model.DayNormals
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

/** Same-calendar-day means. A valid date contributes at most one complete physical pair.
 * For duplicate dates, retain the first valid pair in response order. Invalid rows never
 * consume that date. Keep summation order unchanged for valid, unique input. */
internal object ClimateArchiveAggregation {
    private const val MIN_COVERAGE = 0.95
    const val YEARS_OF_HISTORY = 10
    private class Acc(var max: Double = 0.0, var min: Double = 0.0, var count: Int = 0)
    private class Scan {
        val dates = HashSet<LocalDate>()
        val years = HashSet<Int>()
        val pairedDates = HashSet<LocalDate>()
        val byDay = HashMap<Int, Acc>()

        fun normals(): List<DayNormals> = byDay.entries.sortedBy { it.key }.map { (key, acc) ->
            DayNormals(key / 100, key % 100, acc.max / acc.count, acc.min / acc.count, null, null)
        }
    }

    private fun scan(response: ArchiveResponseDto, start: LocalDate?, end: LocalDate?): Scan {
        val result = Scan()
        val daily = response.daily
        daily.time.forEachIndexed { index, raw ->
            val date = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return@forEachIndexed
            if ((start != null && date < start) || (end != null && date > end)) return@forEachIndexed
            result.dates.add(date)
            result.years.add(date.year)
            val max = ForecastPhysicalLimits.temperature(daily.tempMax.getOrNull(index)) ?: return@forEachIndexed
            val min = ForecastPhysicalLimits.temperature(daily.tempMin?.getOrNull(index)) ?: return@forEachIndexed
            if (max < min || !result.pairedDates.add(date)) return@forEachIndexed
            val acc = result.byDay.getOrPut(DayNormals.key(date.monthValue, date.dayOfMonth)) { Acc() }
            acc.max += max
            acc.min += min
            acc.count++
        }
        return result
    }

    fun aggregate(response: ArchiveResponseDto): List<DayNormals> = scan(response, null, null).normals()

    /** Validate and aggregate in a single traversal; outside-request rows cannot affect means. */
    fun completeNormals(response: ArchiveResponseDto, start: LocalDate, end: LocalDate): List<DayNormals>? {
        if (end < start) return null
        val days = ChronoUnit.DAYS.between(start, end) + 1L
        if (days <= 4000L) return completeBoundedNormals(response, start, days.toInt())
        val required = ceil(days * MIN_COVERAGE).toLong()
        val result = scan(response, start, end)
        if (result.years.size < YEARS_OF_HISTORY || result.dates.size.toLong() < required ||
            result.pairedDates.size.toLong() < required) return null
        return result.normals()
    }

    /** Bounded history: primitive arrays avoid per-date hash nodes and boxed sums.
     * Dates and valid pairs are counted independently; additions stay in response order. */
    private fun completeBoundedNormals(response: ArchiveResponseDto, start: LocalDate, days: Int): List<DayNormals>? {
        val first = start.toEpochDay()
        val dates = BooleanArray(days)
        val paired = BooleanArray(days)
        val years = HashSet<Int>()
        val maxSum = DoubleArray(1300)
        val minSum = DoubleArray(1300)
        val counts = IntArray(1300)
        var dateCount = 0
        var pairCount = 0
        val daily = response.daily
        daily.time.forEachIndexed { index, raw ->
            val date = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return@forEachIndexed
            val offset = date.toEpochDay() - first
            if (offset < 0 || offset >= days) return@forEachIndexed
            val pos = offset.toInt()
            if (!dates[pos]) {
                dates[pos] = true
                dateCount++
                years.add(date.year)
            }
            val max = ForecastPhysicalLimits.temperature(daily.tempMax.getOrNull(index)) ?: return@forEachIndexed
            val min = ForecastPhysicalLimits.temperature(daily.tempMin?.getOrNull(index)) ?: return@forEachIndexed
            if (max < min || paired[pos]) return@forEachIndexed
            paired[pos] = true
            pairCount++
            val key = DayNormals.key(date.monthValue, date.dayOfMonth)
            maxSum[key] += max
            minSum[key] += min
            counts[key]++
        }
        val required = ceil(days * MIN_COVERAGE).toLong()
        if (years.size < YEARS_OF_HISTORY || dateCount < required || pairCount < required) return null
        return buildList {
            for (key in counts.indices) {
                val count = counts[key]
                if (count != 0) add(DayNormals(key / 100, key % 100, maxSum[key] / count, minSum[key] / count, null, null))
            }
        }
    }

}
