package com.meteocompare.app.data.repository

import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.domain.model.DayNormals
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import com.meteocompare.app.data.remote.dto.ArchiveDailyDto
import org.junit.Test

/** Same-calendar-day means. A valid date contributes at most one complete physical pair.
 * For duplicate dates, retain the first valid pair in response order. Invalid rows never
 * consume that date. Keep summation order unchanged for valid, unique input. */
internal object ReferenceArchiveAggregation {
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
        val required = ceil((ChronoUnit.DAYS.between(start, end) + 1L) * MIN_COVERAGE).toLong()
        val result = scan(response, start, end)
        if (result.years.size < YEARS_OF_HISTORY || result.dates.size.toLong() < required ||
            result.pairedDates.size.toLong() < required) return null
        return result.normals()
    }
}

class ClimateBoundedEquivalenceTest {
    private val archiveStart = LocalDate.of(2016, 1, 1)
    private val archiveEnd = LocalDate.of(2025, 12, 31)
    private val history = generateSequence(archiveStart) { it.plusDays(1).takeIf { d -> d <= archiveEnd } }.toList()
    private val archive = ArchiveResponseDto(0.0, 0.0, "UTC", ArchiveDailyDto(
        history.map(LocalDate::toString), List(history.size) { 25.0 }, List(history.size) { 15.0 }))
    @Test fun oneHundredFiftyArchivesMatchV1250() {
        val rng = kotlin.random.Random(1251)
        repeat(150) { i ->
            val indices = history.indices.shuffled(rng).take(if (i % 3 == 0) 3400 else history.size).toMutableList()
            if (i % 2 == 0) indices.addAll(indices.take(25))
            val dates = indices.map { history[it].toString() }.toMutableList()
            val max = indices.map { 15.0 + rng.nextDouble()*30 }.toMutableList<Double?>()
            val min = indices.map { -15.0 + rng.nextDouble()*15 }.toMutableList<Double?>()
            repeat(20) { val at = rng.nextInt(dates.size); when (it % 5) { 0 -> dates[at] = "2024-02-30"; 1 -> max[at] = Double.NaN; 2 -> min[at] = 80.0; 3 -> dates[at] = "2015-12-31"; else -> min[at] = null } }
            val data = archive.copy(daily = ArchiveDailyDto(dates,max,min))
            check(ClimateArchiveAggregation.completeNormals(data,archiveStart,archiveEnd) == ReferenceArchiveAggregation.completeNormals(data,archiveStart,archiveEnd)) { "case $i" }
        }
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=archive_v1251 cases=150")
    }
}
