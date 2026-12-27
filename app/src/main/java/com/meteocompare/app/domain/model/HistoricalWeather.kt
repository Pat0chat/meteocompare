package com.meteocompare.app.domain.model

import java.time.LocalDate
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** Separate from operational forecasts; never fed back into their aggregation. */
@Serializable
enum class HistoricalSource { ARCHIVE_REFERENCE, RECENT_MODEL_ESTIMATE, CALIBRATION_REFERENCE, STATION_OBSERVATION }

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
    val fetchedAtEpochMs: Long? = null,
    val apparentMax: Double? = null,
    val apparentMin: Double? = null,
    val cloudCoverPercent: Int? = null,
    val humidityPercent: Int? = null,
    val dewPointC: Double? = null,
    val pressureHpa: Double? = null,
    val windDirectionDeg: Int? = null,
    val uvIndex: Double? = null,
    val capeMax: Double? = null,
    val precipitationPeakMm: Double? = null
) {
    val hasData: Boolean get() = tempMax != null || tempMin != null || precipitation != null ||
        wind != null || gust != null || sunshineSeconds != null || weatherCode != null ||
        apparentMax != null || apparentMin != null || cloudCoverPercent != null || humidityPercent != null ||
        dewPointC != null || pressureHpa != null || windDirectionDeg != null || uvIndex != null || capeMax != null || precipitationPeakMm != null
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
    val error: Double? get() = reference?.takeIf { referenceSource != null && referenceSource != HistoricalSource.RECENT_MODEL_ESTIMATE }?.let { forecast - it }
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
    /** ICAO id of the station whose measurements are the Tmax reference, when there is one. */
    val referenceStation: String? = null,
    val units: Map<String, String> = mapOf("TEMPERATURE" to "degC", "PRECIPITATION" to "mm", "WIND_SPEED" to "km/h", "WIND" to "km/h", "sunshineSeconds" to "s")
)

/** A fixed lead and one value per date; no missing value is interpreted as zero. */
fun historicalAccuracy(pairs: List<HistoricalPair>, endExclusive: LocalDate, days: Int, leadDay: Int): List<HistoricalAccuracy> {
    require(days == 7 || days == 30)
    return accuracyWindows(pairs, endExclusive, leadDay, days == 7, days == 30).let { if (days == 7) it.first else it.second }
}

/** Compute the two overlapping windows in one pass over the unique valid errors. */
internal fun historicalAccuracies(pairs: List<HistoricalPair>, endExclusive: LocalDate, leadDay: Int, unique: Boolean = false) =
    accuracyWindows(pairs, endExclusive, leadDay, week = true, month = true, unique = unique)

private fun accuracyWindows(pairs: List<HistoricalPair>, endExclusive: LocalDate, leadDay: Int,
                            week: Boolean, month: Boolean, unique: Boolean = false): Pair<List<HistoricalAccuracy>, List<HistoricalAccuracy>> {
    val start7 = endExclusive.minusDays(7).toString()
    val start30 = endExclusive.minusDays(30).toString()
    val start = if (month) start30 else start7
    val end = endExclusive.toString()
    val candidates = pairs.asSequence().filter { row ->
        row.leadDay == leadDay && row.date >= start && row.date < end && row.forecast.isFinite() && row.error?.isFinite() == true
    }
    val distinct = if (unique) candidates else {
        val byDate = linkedMapOf<Triple<String, String, String>, HistoricalPair>()
        for (row in candidates) {
            val key = Triple(row.model, row.variable, row.date)
            if (byDate[key]?.let { it.issuedAtEpochMs >= row.issuedAtEpochMs } != true) byDate[key] = row
        }
        byDate.values.asSequence()
    }
    class Accumulator {
        var count = 0
        var sum = 0.0
        var absolute = 0.0
        fun add(error: Double) { count++; sum += error; absolute += abs(error) }
        fun result(key: Pair<String, String>) = HistoricalAccuracy(key.first, key.second, count, absolute / count, sum / count)
    }
    val weekly = mutableMapOf<Pair<String, String>, Accumulator>()
    val monthly = mutableMapOf<Pair<String, String>, Accumulator>()
    for (row in distinct) {
        val error = requireNotNull(row.error)
        val key = row.model to row.variable
        if (week && row.date >= start7) weekly.getOrPut(key, ::Accumulator).add(error)
        if (month) monthly.getOrPut(key, ::Accumulator).add(error)
    }
    fun finish(rows: Map<Pair<String, String>, Accumulator>) = rows.map { (key, acc) -> acc.result(key) }
        .sortedWith(compareBy({ it.variable }, { it.model }))
    return finish(weekly) to finish(monthly)
}

fun historicalDates(today: LocalDate, days: Int): List<LocalDate> =
    (days.coerceIn(0, 5) downTo 1).map { today.minusDays(it.toLong()) }
