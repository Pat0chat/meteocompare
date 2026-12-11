package com.meteocompare.app.domain.model

import java.time.LocalDate
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** Separate from operational forecasts; never fed back into their aggregation. */
@Serializable
enum class HistoricalSource { ARCHIVE_REFERENCE, RECENT_MODEL_ESTIMATE, CALIBRATION_REFERENCE }

@Serializable
data class HistoricalDay(
    val date: String,
    val source: HistoricalSource,
    val tempMax: Double? = null,
    val tempMin: Double? = null,
    val precipitation: Double? = null,
    val wind: Double? = null,
    val gust: Double? = null,
    val sunshineSeconds: Double? = null,
    val weatherCode: Int? = null,
    val fetchedAtEpochMs: Long? = null
) {
    val hasData: Boolean get() = listOf(tempMax, tempMin, precipitation, wind, gust, sunshineSeconds, weatherCode).any { it != null }
    fun reference(variable: String): Double? = if (source == HistoricalSource.RECENT_MODEL_ESTIMATE) null else when (variable) {
        "TEMPERATURE" -> tempMax
        "PRECIPITATION" -> precipitation
        "WIND_SPEED", "WIND" -> wind
        else -> null
    }
}

@Serializable
data class HistoricalPair(
    val model: String,
    val variable: String,
    val date: String,
    val leadDay: Int,
    val forecast: Double,
    val reference: Double?,
    val issuedAtEpochMs: Long,
    val sourceApiKey: String? = null,
    val referenceSource: HistoricalSource? = null,
    val referenceFetchedAtEpochMs: Long? = null
) {
    val error: Double? get() = reference?.takeIf { referenceSource == HistoricalSource.ARCHIVE_REFERENCE || referenceSource == HistoricalSource.CALIBRATION_REFERENCE }?.let { forecast - it }
}

@Serializable
data class HistoricalSnapshot(
    val name: String,
    val variable: String,
    val date: String,
    val capturedAtEpochMs: Long,
    val value: Double,
    val sourceApiKey: String? = null
)

@Serializable
data class HistoricalAccuracy(
    val model: String,
    val variable: String,
    val count: Int,
    val meanAbsoluteError: Double,
    val bias: Double
)

@Serializable
data class HistoricalDayReport(
    val date: String,
    val reference: HistoricalDay?,
    val pairs: List<HistoricalPair>,
    val snapshots: List<HistoricalSnapshot>,
    val statistics7: List<HistoricalAccuracy>,
    val statistics30: List<HistoricalAccuracy>,
    val leadDay: Int,
    val schemaVersion: Int = 1,
    val timezone: String? = null,
    val locality: String? = null,
    val units: Map<String, String> = mapOf("TEMPERATURE" to "degC", "PRECIPITATION" to "mm", "WIND_SPEED" to "km/h", "WIND" to "km/h", "sunshineSeconds" to "s")
)

/** A fixed lead and one value per date; no missing value is interpreted as zero. */
fun historicalAccuracy(pairs: List<HistoricalPair>, endExclusive: LocalDate, days: Int, leadDay: Int): List<HistoricalAccuracy> {
    require(days == 7 || days == 30)
    val start = endExclusive.minusDays(days.toLong()).toString()
    val end = endExclusive.toString()
    return pairs.asSequence().filter { it.leadDay == leadDay && it.date >= start && it.date < end &&
        it.forecast.isFinite() && it.error?.isFinite() == true }.groupBy { it.model to it.variable }.map { (key, rows) ->
        val distinct = rows.groupBy { it.date }.values.map { sameDay -> sameDay.maxBy { it.issuedAtEpochMs } }
        HistoricalAccuracy(key.first, key.second, distinct.size, distinct.map { abs(requireNotNull(it.error)) }.average(), distinct.map { requireNotNull(it.error) }.average())
    }.sortedWith(compareBy({ it.variable }, { it.model }))
}

fun historicalDates(today: LocalDate, days: Int): List<LocalDate> =
    (days.coerceIn(0, 5) downTo 1).map { today.minusDays(it.toLong()) }

/** Missing and provisional days get a shorter retry horizon; never renew on a clock rollback. */
fun historicalCacheFresh(through: String, requestedDays: Int, fetchedAtMs: Long,
                         nowMs: Long, dates: List<LocalDate>, days: List<HistoricalDay>): Boolean {
    if (dates.isEmpty() || through != dates.last().toString() || requestedDays < dates.size) return false
    val requested = dates.map(LocalDate::toString).toSet()
    val complete = days.filter { it.date in requested }.let { covered ->
        covered.map { it.date }.toSet() == requested && covered.all { it.source == HistoricalSource.ARCHIVE_REFERENCE && it.hasData }
    }
    return nowMs - fetchedAtMs in 0 until (if (complete) 24L else 6L) * 3_600_000L
}
