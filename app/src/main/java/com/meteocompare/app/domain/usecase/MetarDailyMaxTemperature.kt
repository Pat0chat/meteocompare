package com.meteocompare.app.domain.usecase

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Daily Tmax of a station from its hourly METAR reports (IEM CSV
 * `station,valid,tmpc,…`, times in UTC).
 *
 * Same definition as the forecast side ([BootstrapBiasHistoryUseCase]): the
 * maximum of the hourly values over the local civil day. Exact port of
 * `metar_daily` in the test bench (`scripts/backtest/dataset.py`):
 *   - one report per local hour, the closest to the full hour (on a tie, the
 *     first one read);
 *   - temperatures outside [-70, 60] °C are ignored;
 *   - a day counts only with at least [MIN_OBSERVED_HOURS] hours.
 *
 * Official SYNOP maxima cover other time windows and are deliberately not used.
 */
object MetarDailyMaxTemperature {
    const val MIN_OBSERVED_HOURS = 20
    private val VALID_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    private data class Slot(val offsetMinutes: Int, val temperature: Double?)

    /** Null when [csv] is not a METAR CSV (rate-limit notice, error page). */
    fun parse(csv: String, zone: ZoneId): Map<LocalDate, Double>? {
        val lines = csv.lineSequence().map(String::trim).filter(String::isNotEmpty).iterator()
        if (!lines.hasNext()) return null
        val header = lines.next().split(',')
        val validIndex = header.indexOf("valid")
        val tempIndex = header.indexOf("tmpc")
        if (validIndex < 0 || tempIndex < 0) return null

        val best = HashMap<Instant, Slot>()
        val order = ArrayList<Instant>()
        lines.forEach { line ->
            val cells = line.split(',')
            val utc = runCatching {
                LocalDateTime.parse(cells.getOrNull(validIndex), VALID_FORMAT).toInstant(ZoneOffset.UTC)
            }.getOrNull() ?: return@forEach
            val local = utc.atZone(zone)
            val minute = local.minute
            var hour = local.truncatedTo(ChronoUnit.HOURS)
            if (minute > 30) hour = hour.plusHours(1)
            val offset = if (minute <= 30) minute else 60 - minute
            val temperature = cells.getOrNull(tempIndex)?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in -70.0..60.0 }
            val key = hour.toInstant()
            val current = best[key]
            if (current == null) order += key
            if (current == null || offset < current.offsetMinutes) best[key] = Slot(offset, temperature)
        }

        val byDay = LinkedHashMap<LocalDate, MutableList<Double>>()
        order.forEach { key ->
            val temperature = best.getValue(key).temperature ?: return@forEach
            byDay.getOrPut(key.atZone(zone).toLocalDate(), ::mutableListOf) += temperature
        }
        return byDay
            .filterValues { it.size >= MIN_OBSERVED_HOURS }
            .mapValues { (_, values) -> values.max() }
    }
}
