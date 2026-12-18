package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.domain.util.DailyThermalAnomalies
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.serialization.Serializable

/** The actual displayed forecast, not an estimate reconstructed from historical weather. */
@Serializable
internal data class PastForecastSnapshot(
    val capturedAtEpochMs: Long,
    val fetchedAtEpochMs: Long,
    val point: SimplifiedTimelinePoint,
    val anomalies: DailyThermalAnomalies? = null,
    val ranges: DailyThermalRanges? = null
) {
    private fun lead(zone: ZoneId): Long = ChronoUnit.DAYS.between(
        Instant.ofEpochMilli(capturedAtEpochMs).atZone(zone).toLocalDate(), requireNotNull(point.date)
    )
    fun leadDays(zone: ZoneId): Int = lead(zone).toInt()

    fun valid(zone: ZoneId): Boolean = point.date != null && point.instant == null && point.pastForecastLeadDays == null &&
        fetchedAtEpochMs <= capturedAtEpochMs && lead(zone) in 1L..PastForecastPolicy.FUTURE_DAYS.toLong() &&
        Instant.ofEpochMilli(fetchedAtEpochMs).atZone(zone).toLocalDate() ==
        Instant.ofEpochMilli(capturedAtEpochMs).atZone(zone).toLocalDate()

    fun displayPoint(zone: ZoneId) = point.copy(pastForecastLeadDays = leadDays(zone))
}

/** A bounded rolling window. Keep today (for tomorrow's history), five past
 * dates and at most five future targets; exactly one snapshot per target. */
internal object PastForecastPolicy {
    const val PAST_DAYS = 5
    const val FUTURE_DAYS = 5
    const val MAX_CITY_BYTES = 128 * 1024
    const val MAX_CITIES = 32
    fun captureAllowed(fetchedAt: Instant, calculatedAt: Instant, now: Instant, zone: ZoneId): Boolean {
        val today = now.atZone(zone).toLocalDate()
        return fetchedAt <= calculatedAt && calculatedAt <= now &&
            fetchedAt.atZone(zone).toLocalDate() == today && calculatedAt.atZone(zone).toLocalDate() == today
    }

    fun trim(rows: List<PastForecastSnapshot>, today: LocalDate, zone: ZoneId): List<PastForecastSnapshot> =
        rows.filter { row -> row.valid(zone) && row.point.date!! in today.minusDays(PAST_DAYS.toLong())..today.plusDays(FUTURE_DAYS.toLong()) }
            .groupBy { it.point.date }.values.map { group -> group.maxWith(compareBy<PastForecastSnapshot>({ it.fetchedAtEpochMs }, { it.capturedAtEpochMs })) }
            .sortedBy { it.point.date }

    fun merge(old: List<PastForecastSnapshot>, candidates: List<PastForecastSnapshot>, now: Instant, zone: ZoneId): List<PastForecastSnapshot> {
        val today = now.atZone(zone).toLocalDate()
        val rows = trim(old, today, zone).associateBy { it.point.date }.toMutableMap()
        for (next in candidates) {
            val date = next.point.date ?: continue
            if (!next.valid(zone) || date <= today || date > today.plusDays(FUTURE_DAYS.toLong()) ||
                next.capturedAtEpochMs > now.toEpochMilli() ||
                Instant.ofEpochMilli(next.capturedAtEpochMs).atZone(zone).toLocalDate() != today) continue
            val prev = rows[date]
            if (prev != null) {
                if (next.fetchedAtEpochMs < prev.fetchedAtEpochMs || next.capturedAtEpochMs < prev.capturedAtEpochMs) continue
                // A ticker/recomposition must not rewrite an identical forecast. Same fetch
                // can still gain late UV/normals, or a genuinely different engine consensus.
                if (next.fetchedAtEpochMs == prev.fetchedAtEpochMs && next.point == prev.point &&
                    next.anomalies == prev.anomalies && next.ranges == prev.ranges) continue
                // Reopening the screen can briefly remove asynchronous enrichments. Keep
                // the richer snapshot of the same consensus until those inputs arrive.
                if (next.fetchedAtEpochMs == prev.fetchedAtEpochMs &&
                    next.point.copy(uvIndex = null) == prev.point.copy(uvIndex = null) &&
                    ((prev.point.uvIndex != null && next.point.uvIndex == null) ||
                        (prev.anomalies != null && next.anomalies == null) ||
                        (prev.ranges != null && next.ranges == null))) continue
            }
            rows[date] = next
        }
        return rows.values.sortedBy { it.point.date }
    }
}
