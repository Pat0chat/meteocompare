package com.meteocompare.app.domain.usecase

import com.meteocompare.app.core.util.apiTimezoneOrAuto
import com.meteocompare.app.core.util.localDateIn
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.core.util.validZoneOrNull
import com.meteocompare.app.data.remote.PreviousRunsApi
import com.meteocompare.app.di.IoDispatcher
import com.meteocompare.app.domain.model.BiasVariable
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.ModelBias
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.HistoricalForecastCell
import com.meteocompare.app.domain.model.HistoricalRequestGate
import com.meteocompare.app.domain.model.StorageWriteGate
import com.meteocompare.app.domain.model.storageWrites
import com.meteocompare.app.domain.model.HISTORY_FAILURE_TTL
import com.meteocompare.app.domain.model.HISTORY_PARTIAL_TTL
import com.meteocompare.app.domain.model.historyRanges
import com.meteocompare.app.domain.model.missingPreviousRuns
import com.meteocompare.app.domain.repository.BiasSampleRepository
import com.meteocompare.app.domain.repository.ForecastBiasRecord
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** Résultat synthétique d'un bootstrap historique J+1…J+7. */
data class BiasHistoryBootstrapResult(
    val requestedDays: Int,
    val coveredDays: Int,
    val coveredModels: Int,
    val forecastRecords: Int,
    /** Compatibilité : couverture J+1, utilisée par les écrans historiques. */
    val coverageByModel: Map<WeatherModel, Map<BiasVariable, Int>> = emptyMap(),
    /** Couverture réelle par échéance. */
    val coverageByLeadDay: Map<Int, Map<WeatherModel, Map<BiasVariable, Int>>> = emptyMap()
) {
    val hasUsableData: Boolean get() = forecastRecords > 0

    fun sampleCount(model: WeatherModel, variable: BiasVariable, leadDay: Int = 1): Int =
        if (leadDay == 1) {
            coverageByModel[model]?.get(variable) ?: 0
        } else {
            coverageByLeadDay[leadDay]?.get(model)?.get(variable) ?: 0
        }

    fun forecastReadyModels(variable: BiasVariable, leadDay: Int = 1): Int =
        (if (leadDay == 1) coverageByModel else coverageByLeadDay[leadDay].orEmpty())
            .count { (_, coverage) ->
                (coverage[variable] ?: 0) >= ModelBias.MIN_SAMPLES_FOR_BIAS
            }
}

/**
 * Initialise/actualise le suivi de calibration à échéance fixe J+1…J+7.
 *
 * Open-Meteo fournit les séries `_previous_day1` … `_previous_day7`. Chaque
 * série présente est agrégée séparément ; l'absence d'un lead pour un modèle
 * ne crée aucun échantillon artificiel. Le `leadDay` est persisté et l'heure
 * d'émission est normalisée au début de `targetDate - leadDay` dans le fuseau
 * local de la ville.
 */
@Singleton
class BootstrapBiasHistoryUseCase @Inject constructor(
    private val api: PreviousRunsApi,
    private val biasRepository: BiasSampleRepository,
    @param:IoDispatcher private val io: CoroutineDispatcher,
    private val clock: Clock = Clock.systemUTC()
) {

    // Compact per-model/day receipts: one bit per variable and lead, not another copy of forecast values.
    // Shared by the worker and popup. A worker can reuse a just-completed overlapping request,
    // but its normal daily refresh is never suppressed for six hours.
    private data class LocationKey(val id: String, val lat: Double, val lon: Double, val zone: String?, val generation: Long)
    private data class CellKey(val model: WeatherModel, val date: LocalDate)
    private data class Receipt(val at: Long, val mask: Int, val succeeded: Boolean)
    private val receipts = object : LinkedHashMap<LocationKey, MutableMap<CellKey, Receipt>>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LocationKey, MutableMap<CellKey, Receipt>>?) = size > 32
    }
    private fun key(city: City, ticket: StorageWriteGate.Ticket) = LocationKey(city.id, city.latitude, city.longitude, city.timezone, ticket.generation)
    private fun recent(city: City, model: WeatherModel, date: LocalDate, ticket: StorageWriteGate.Ticket, worker: Boolean): Receipt? = synchronized(receipts) {
        receipts[key(city, ticket)]?.get(CellKey(model, date))?.takeIf {
            clock.millis() - it.at in 0 until (if (worker || !it.succeeded) HISTORY_FAILURE_TTL else HISTORY_PARTIAL_TTL) &&
                (!worker || it.succeeded)
        }
    }
    private fun bit(variable: BiasVariable, lead: Int) = 1 shl ((lead - 1) * BiasVariable.entries.size + variable.ordinal)
    private fun rememberAttempt(city: City, models: List<WeatherModel>, dates: List<LocalDate>, records: List<ForecastBiasRecord>, ticket: StorageWriteGate.Ticket, success: Boolean,
                                existing: Set<HistoricalForecastCell> = emptySet()) {
        val masks = mutableMapOf<CellKey, Int>()
        existing.forEach { row ->
            if (row.lead !in 1..7) return@forEach
            val cell = CellKey(row.model, row.date)
            masks[cell] = (masks[cell] ?: 0) or bit(row.variable, row.lead)
        }
        records.forEach { row ->
            val cell = CellKey(row.model, row.targetDate)
            masks[cell] = (masks[cell] ?: 0) or bit(row.variable, row.leadDay)
        }
        val now = clock.millis()
        synchronized(receipts) {
            val values = receipts.getOrPut(key(city, ticket)) { mutableMapOf() }
            values.entries.removeAll { now - it.value.at !in 0 until HISTORY_PARTIAL_TTL }
            models.forEach { model -> dates.forEach { date ->
                val cell = CellKey(model, date)
                values[cell] = Receipt(now, masks[cell] ?: 0, success)
            } }
            // Bound even if the use case is invoked for unusual historical windows.
            if (values.size > 1024) values.keys.toList().take(values.size - 1024).forEach { values.remove(it) }
        }
    }

    suspend operator fun invoke(
        city: City,
        models: List<WeatherModel>,
        today: LocalDate = clock.instant().localDateIn(city.timezone),
        requestedDays: Int = DEFAULT_BOOTSTRAP_LOOKBACK_DAYS
    ): BiasHistoryBootstrapResult = withContext(io) {
        require(requestedDays > 0) { "requestedDays must be positive" }
        val distinct = models.distinct()
        val dates = (requestedDays downTo 1).map { today.minusDays(it.toLong()) }
        val storageTicket = storageWrites.ticket(city.id)
        HistoricalRequestGate.previous(city.id) {
            val coverage = mutableMapOf<CellKey, Receipt>()
            distinct.forEach { model -> dates.forEach { date -> recent(city, model, date, storageTicket, worker = true)?.let { coverage[CellKey(model, date)] = it } } }
            val missing = distinct.associateWith { model -> dates.filter { CellKey(model, it) !in coverage } }
            for ((range, group) in groupedRanges(missing)) {
                val records = request(city, group, range, storageTicket)
                records.forEach { row ->
                    val cell = CellKey(row.model, row.targetDate)
                    val old = coverage[cell]?.mask ?: 0
                    coverage[cell] = Receipt(clock.millis(), old or bit(row.variable, row.leadDay), true)
                }
            }
            val byLead = linkedMapOf<Int, MutableMap<WeatherModel, MutableMap<BiasVariable, Int>>>()
            var records = 0
            coverage.forEach { (cell, receipt) ->
                for (lead in 1..7) for (variable in BiasVariable.entries) if (receipt.mask and bit(variable, lead) != 0) {
                    byLead.increment(lead, cell.model, variable)
                    records++
                }
            }
            val immutable = byLead.mapValues { (_, rows) -> rows.mapValues { (_, counts) -> counts.toMap() } }
            val covered = coverage.filterValues { it.mask != 0 }.keys
            BiasHistoryBootstrapResult(requestedDays, covered.map { it.date }.distinct().size,
                covered.map { it.model }.distinct().size, records, immutable[1].orEmpty(), immutable)
        }
    }

    /** Read Room only after acquiring the same gate as the scheduled refresh.
     * Request only missing model/date ranges; unavailable leads have a bounded retry delay. */
    internal suspend fun fillMissing(city: City, models: List<WeatherModel>, today: LocalDate,
                                     dates: List<LocalDate>, coverage: suspend () -> Set<HistoricalForecastCell>): Set<HistoricalForecastCell> = withContext(io) {
        if (models.isEmpty() || dates.isEmpty() || dates.any { it >= today }) return@withContext emptySet()
        val storageTicket = storageWrites.ticket(city.id)
        HistoricalRequestGate.previous(city.id) {
            val existing = coverage()
            val available = existing.toMutableSet()
            val missing = missingPreviousRuns(models, dates, existing).mapValues { (model, days) ->
                days.filter { recent(city, model, it, storageTicket, worker = false) == null }
            }
            for ((range, group) in groupedRanges(missing)) {
                val wanted = group.flatMap { model -> range.flatMap { date ->
                    (1..7).flatMap { lead -> BiasVariable.entries.map { variable -> HistoricalForecastCell(model, date, variable, lead) } }
                } }.filterNot { it in existing }.toSet()
                if (wanted.isNotEmpty()) request(city, group, range, storageTicket, wanted, existing).forEach { row ->
                    available.add(HistoricalForecastCell(row.model, row.targetDate, row.variable, row.leadDay))
                }
            }
            available
        }
    }

    private fun groupedRanges(missing: Map<WeatherModel, List<LocalDate>>): Map<List<LocalDate>, List<WeatherModel>> =
        missing.flatMap { (model, dates) -> historyRanges(dates).map { it to model } }.groupBy({ it.first }, { it.second })

    private suspend fun request(city: City, models: List<WeatherModel>, dates: List<LocalDate>,
                                storageTicket: StorageWriteGate.Ticket,
                                wanted: Set<HistoricalForecastCell>? = null,
                                existing: Set<HistoricalForecastCell> = emptySet()): List<ForecastBiasRecord> {
        try {
            val records = fetchRange(city, models, dates.first(), dates.last(), wanted, storageTicket)
            coroutineContext.ensureActive()
            // Include validated cells already present in Room when reporting coverage to a concurrent worker.
            rememberAttempt(city, models, dates, records, storageTicket, success = true, existing = existing)
            return records
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            rememberAttempt(city, models, dates, emptyList(), storageTicket, success = false)
            throw error
        }
    }

    private suspend fun fetchRange(city: City, models: List<WeatherModel>, startDate: LocalDate, endDate: LocalDate,
                                   wanted: Set<HistoricalForecastCell>?, storageTicket: StorageWriteGate.Ticket): List<ForecastBiasRecord> {
        val requestedDays = (endDate.toEpochDay() - startDate.toEpochDay() + 1).toInt()
        val hourlyVariables = wanted?.map { cell ->
            val base = when (cell.variable) {
                BiasVariable.TEMPERATURE -> "temperature_2m"
                BiasVariable.PRECIPITATION -> "precipitation"
                BiasVariable.WIND_SPEED -> "wind_speed_10m"
            }
            "${base}_previous_day${cell.lead}"
        }?.distinct()?.sorted()?.joinToString(",") ?: PreviousRunsApi.ALL_LEAD_HOURLY_VARS
        val response = api.getPreviousDayOne(
            latitude = city.latitude,
            longitude = city.longitude,
            models = models.joinToString(",", transform = WeatherModel::apiKey),
            hourly = hourlyVariables,
            timezone = apiTimezoneOrAuto(city.timezone),
            startDate = startDate.format(ISO_DATE),
            // Precipitation at next day's 00:00 covers the final hour of endDate.
            // Temperature/wind observations from that extra day are ignored.
            endDate = endDate.plusDays(1).format(ISO_DATE)
        )

        val hourly = response.hourly
            ?: return emptyList()
        val zone = validZoneOrNull(city.timezone) ?: resolveZoneOrUtc(response.timezone)
        val timeline = parseTimeline(hourly, startDate, endDate, zone)
        if (timeline.isEmpty()) {
            return emptyList()
        }

        val expectedHoursByDate = timeline.mapNotNull { entry ->
            entry.date.takeIf { it >= startDate && it <= endDate }
        }.groupingBy { it }.eachCount()
        val expectedPrecipitationHoursByDate = timeline.mapNotNull { entry ->
            entry.precipitationDate.takeIf { it >= startDate && it <= endDate }
        }.groupingBy { it }.eachCount()
        val records = ArrayList<ForecastBiasRecord>(
            models.size * requestedDays * BiasVariable.entries.size * PreviousRunsApi.MAX_LEAD_DAY
        )
        val singleModelMode = models.size == 1

        for (leadDay in PreviousRunsApi.MIN_LEAD_DAY..PreviousRunsApi.MAX_LEAD_DAY) {
            for (model in models) {
                coroutineContext.ensureActive()
                val temperature = hourly.lookupSeries(
                    baseKey = "temperature_2m",
                    model = model,
                    leadDay = leadDay,
                    singleModelMode = singleModelMode
                )
                val precipitation = hourly.lookupSeries(
                    baseKey = "precipitation",
                    model = model,
                    leadDay = leadDay,
                    singleModelMode = singleModelMode
                )
                val wind = hourly.lookupSeries(
                    baseKey = "wind_speed_10m",
                    model = model,
                    leadDay = leadDay,
                    singleModelMode = singleModelMode
                )
                if (temperature.isEmpty() && precipitation.isEmpty() && wind.isEmpty()) continue

                val accumulators = linkedMapOf<LocalDate, DailyAccumulator>()
                for (entry in timeline) {
                    if (entry.date >= startDate && entry.date <= endDate) {
                        val accumulator = accumulators.getOrPut(entry.date, ::DailyAccumulator)
                        ForecastPhysicalLimits.temperature(temperature.getOrNull(entry.sourceIndex))
                            ?.let(accumulator::addTemperature)
                        ForecastPhysicalLimits.wind(wind.getOrNull(entry.sourceIndex))
                            ?.let(accumulator::addWind)
                    }
                    // The precipitation ending at H belongs to [H-1h,H):
                    // midnight H is part of the previous local civil day.
                    if (entry.precipitationDate >= startDate && entry.precipitationDate <= endDate) {
                        val accumulator = accumulators.getOrPut(entry.precipitationDate, ::DailyAccumulator)
                        ForecastPhysicalLimits.precipitation(precipitation.getOrNull(entry.sourceIndex))
                            ?.let(accumulator::addPrecipitation)
                    }
                }

                for ((date, values) in accumulators) {
                    val expectedHours = expectedHoursByDate[date] ?: 0
                    val expectedPrecipHours = expectedPrecipitationHoursByDate[date] ?: 0
                    // A normal day has 24 hours, DST days have 23 or 25.
                    // A 23-hour partial ordinary day must NOT be called complete.
                    val civilDayHours = Duration.between(
                        date.atStartOfDay(zone).toInstant(),
                        date.plusDays(1).atStartOfDay(zone).toInstant()
                    ).toHours().toInt()
                    if (expectedHours != civilDayHours) continue
                    val issuedAt = date.minusDays(leadDay.toLong()).atStartOfDay(zone).toInstant()

                    values.temperatureMax(expectedHours)?.let { value ->
                        records += ForecastBiasRecord(
                            city.id, model, BiasVariable.TEMPERATURE, date, issuedAt, value, leadDay
                        )
                    }
                    values.precipitationSum(expectedPrecipHours)
                        ?.takeIf { expectedPrecipHours == civilDayHours }
                        ?.let { value ->
                        records += ForecastBiasRecord(
                            city.id, model, BiasVariable.PRECIPITATION, date, issuedAt, value, leadDay
                        )
                    }
                    values.windMax(expectedHours)?.let { value ->
                        records += ForecastBiasRecord(
                            city.id, model, BiasVariable.WIND_SPEED, date, issuedAt, value, leadDay
                        )
                    }
                }
            }
        }

        coroutineContext.ensureActive()
        val missingRecords = if (wanted == null) records else records.filter {
            HistoricalForecastCell(it.model, it.targetDate, it.variable, it.leadDay) in wanted
        }
        if (missingRecords.isNotEmpty() && !storageWrites.persist(storageTicket) { biasRepository.recordForecasts(missingRecords) }) {
            return emptyList()
        }
        return missingRecords
    }

    private fun parseTimeline(
        hourly: JsonObject,
        startDate: LocalDate,
        endDate: LocalDate,
        zone: ZoneId
    ): List<TimelineEntry> = (hourly[KEY_TIME] as? JsonArray).orEmpty()
        .mapIndexedNotNull { index, element ->
            val instant = parseTime(element, zone) ?: return@mapIndexedNotNull null
            val date = instant.atZone(zone).toLocalDate()
            val precipitationDate = instant.minusSeconds(3_600L).atZone(zone).toLocalDate()
            if ((date < startDate || date > endDate) &&
                (precipitationDate < startDate || precipitationDate > endDate)) return@mapIndexedNotNull null
            TimelineEntry(index, instant, date, precipitationDate)
        }.distinctBy(TimelineEntry::instant)

    /** Production requests timeformat=unixtime; ISO local timestamps are accepted
     * for legacy fixtures but cannot disambiguate an autumn repeated hour. */
    private fun parseTime(element: JsonElement, zone: ZoneId): Instant? {
        val value = element as? JsonPrimitive ?: return null
        if (!value.isString) return value.longOrNull?.let { Instant.ofEpochSecond(it) }
        return runCatching { Instant.parse(value.content) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(value.content).atZone(zone).toInstant() }.getOrNull()
    }

    private data class TimelineEntry(
        val sourceIndex: Int,
        val instant: Instant,
        val date: LocalDate,
        val precipitationDate: LocalDate
    )

    private class DailyAccumulator {
        private var temperatureCount = 0
        private var temperatureMax: Double? = null
        private var precipitationCount = 0
        private var precipitationSum = 0.0
        private var windCount = 0
        private var windMax: Double? = null

        fun addTemperature(value: Double) {
            temperatureCount++
            temperatureMax = maxOf(temperatureMax ?: value, value)
        }

        fun addPrecipitation(value: Double) {
            precipitationCount++
            precipitationSum += value
        }

        fun addWind(value: Double) {
            windCount++
            windMax = maxOf(windMax ?: value, value)
        }

        fun temperatureMax(expectedHours: Int): Double? =
            temperatureMax.takeIf { coverageIsSufficient(temperatureCount, expectedHours) }

        fun precipitationSum(expectedHours: Int): Double? =
            precipitationSum.takeIf { coverageIsSufficient(precipitationCount, expectedHours) }

        fun windMax(expectedHours: Int): Double? =
            windMax.takeIf { coverageIsSufficient(windCount, expectedHours) }
    }

    companion object {
        internal const val DEFAULT_BOOTSTRAP_LOOKBACK_DAYS = 21
        private const val KEY_TIME = "time"
        private val COMPLETE_CIVIL_DAY_HOURS = 23..25
        private val ISO_DATE: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

        private fun coverageIsSufficient(validCount: Int, expectedCount: Int): Boolean =
            expectedCount in COMPLETE_CIVIL_DAY_HOURS && validCount == expectedCount
    }
}

private fun MutableMap<Int, MutableMap<WeatherModel, MutableMap<BiasVariable, Int>>>.increment(
    leadDay: Int,
    model: WeatherModel,
    variable: BiasVariable
) {
    val byModel = getOrPut(leadDay) { linkedMapOf() }
    val coverage = byModel.getOrPut(model) { linkedMapOf() }
    coverage[variable] = (coverage[variable] ?: 0) + 1
}

private fun JsonObject.lookupSeries(
    baseKey: String,
    model: WeatherModel,
    leadDay: Int,
    singleModelMode: Boolean
): List<Double?> {
    val leadKey = "${baseKey}_previous_day$leadDay"
    val candidates = buildList {
        (listOf(model.apiKey) + model.apiKeyAliases).forEach { apiKey ->
            add("${leadKey}_${apiKey}")
            add("${baseKey}_${apiKey}_previous_day$leadDay")
        }
        if (singleModelMode) add(leadKey)
    }
    return candidates.firstNotNullOfOrNull { key -> this[key]?.asNullableDoubles() }
        .orEmpty()
}

private fun JsonElement.asNullableDoubles(): List<Double?> =
    (this as? JsonArray)?.map { element ->
        when (element) {
            is JsonNull -> null
            is JsonPrimitive -> element.doubleOrNull
            else -> null
        }
    }.orEmpty()
