package com.meteocompare.app.domain.model

import java.time.LocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** Separate bounded locks for Previous Runs and archive/reference transactions.
 * Waiters recheck local data after acquiring the lock; no detached network jobs.
 * A cancelled owner releases the lock and Retrofit cancels its request. */
internal object HistoricalRequestGate {
    private val archives = Array(32) { Mutex() }
    private val forecasts = Array(32) { Mutex() }
    private fun index(cityId: String) = (cityId.hashCode() and Int.MAX_VALUE) % archives.size
    suspend fun <T> archive(cityId: String, block: suspend () -> T): T = archives[index(cityId)].withLock { block() }
    suspend fun <T> previous(cityId: String, block: suspend () -> T): T = forecasts[index(cityId)].withLock { block() }
}

@Serializable
internal data class HistoricalAttempt(val at: Long, val delayMs: Long) {
    fun fresh(now: Long): Boolean = now - at in 0 until delayMs
}

internal const val HISTORY_COMPLETE_TTL = 24 * 3_600_000L
internal const val HISTORY_PARTIAL_TTL = 6 * 3_600_000L
internal const val HISTORY_FAILURE_TTL = 2 * 60_000L

internal fun HistoricalDay.completeDaily(): Boolean = tempMax != null && tempMin != null &&
    precipitation != null && wind != null && gust != null && sunshineSeconds != null && weatherCode != null &&
    apparentMax != null && apparentMin != null && cloudCoverPercent != null && humidityPercent != null &&
    dewPointC != null && pressureHpa != null && windDirectionDeg != null && precipitationPeakMm != null

/** Keep one daily record per source. Never combine estimates and references. */
internal fun mergeHistoricalDays(old: List<HistoricalDay>, new: List<HistoricalDay>): List<HistoricalDay> =
    (old + new).groupBy { it.date to it.source }.values.map { rows ->
        rows.sortedBy { it.fetchedAtEpochMs ?: 0L }.reduce { a, b ->
            b.copy(tempMax = b.tempMax ?: a.tempMax, tempMin = b.tempMin ?: a.tempMin,
                precipitation = b.precipitation ?: a.precipitation, wind = b.wind ?: a.wind,
                gust = b.gust ?: a.gust, sunshineSeconds = b.sunshineSeconds ?: a.sunshineSeconds,
                weatherCode = b.weatherCode ?: a.weatherCode,
                apparentMax = b.apparentMax ?: a.apparentMax, apparentMin = b.apparentMin ?: a.apparentMin,
                cloudCoverPercent = b.cloudCoverPercent ?: a.cloudCoverPercent, humidityPercent = b.humidityPercent ?: a.humidityPercent,
                dewPointC = b.dewPointC ?: a.dewPointC, pressureHpa = b.pressureHpa ?: a.pressureHpa,
                windDirectionDeg = b.windDirectionDeg ?: a.windDirectionDeg, uvIndex = b.uvIndex ?: a.uvIndex,
                capeMax = b.capeMax ?: a.capeMax, precipitationPeakMm = b.precipitationPeakMm ?: a.precipitationPeakMm)
        }.let { day ->
            // Combining partial responses must not create invalid pairs.
            val (max, min) = ForecastPhysicalLimits.dailyTemperaturePair(day.tempMax, day.tempMin)
            val (apparentMax, apparentMin) = ForecastPhysicalLimits.dailyTemperaturePair(day.apparentMax, day.apparentMin)
            day.copy(tempMax = max, tempMin = min, apparentMax = apparentMax, apparentMin = apparentMin,
                dewPointC = day.dewPointC?.takeIf { max == null || it <= max },
                gust = day.gust?.takeIf { day.wind == null || it >= day.wind })
        }
    }.sortedWith(compareBy({ it.date }, { it.source.ordinal }))

internal fun missingHistoryDates(dates: List<LocalDate>, attempts: Map<String, HistoricalAttempt>, now: Long): List<LocalDate> =
    dates.filter { attempts[it.toString()]?.fresh(now) != true }

/** Group only adjacent missing dates, avoiding downloading already covered days. */
internal fun historyRanges(dates: List<LocalDate>): List<List<LocalDate>> {
    val ranges = mutableListOf<MutableList<LocalDate>>()
    dates.distinct().sorted().forEach { date ->
        val last = ranges.lastOrNull()
        if (last != null && last.last().plusDays(1) == date) last.add(date)
        else ranges.add(mutableListOf(date))
    }
    return ranges
}

/** A complete Previous Runs cell is specific to model, variable, date and lead. */
internal data class HistoricalForecastCell(val model: WeatherModel, val date: LocalDate, val variable: BiasVariable, val lead: Int)

internal fun missingPreviousRuns(models: List<WeatherModel>, dates: List<LocalDate>, cells: Set<HistoricalForecastCell>): Map<WeatherModel, List<LocalDate>> =
    models.distinct().associateWith { model ->
        dates.filter { date -> (1..7).any { lead -> BiasVariable.entries.any { variable -> HistoricalForecastCell(model, date, variable, lead) !in cells } } }
    }.filterValues { it.isNotEmpty() }
