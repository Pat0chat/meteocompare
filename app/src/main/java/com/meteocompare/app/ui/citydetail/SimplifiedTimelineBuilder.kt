@file:kotlinx.serialization.UseSerializers(com.meteocompare.app.core.util.ArchiveInstantSerializer::class, com.meteocompare.app.core.util.ArchiveDateSerializer::class, com.meteocompare.app.core.util.ArchiveZoneSerializer::class)

package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.domain.usecase.estimatedHourlySunshineDetailsFromModels
import com.meteocompare.app.domain.usecase.SunshineEstimate
import com.meteocompare.app.domain.usecase.estimatedSunshineDetails
import com.meteocompare.app.domain.util.forecastSolarWindow
import com.meteocompare.app.domain.util.nightAt
import com.meteocompare.app.domain.util.dailyAtmosphericMetrics
import com.meteocompare.app.domain.util.dailyMoisture

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.UvForecast
import com.meteocompare.app.domain.model.ForecastDisplayHorizon
import com.meteocompare.app.domain.model.ForecastEngineContext
import com.meteocompare.app.domain.model.ForecastEngineVariable
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.PrecipitationThresholds
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.effectiveCloudCover
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.domain.usecase.ForecastEngineV3
import com.meteocompare.app.domain.usecase.WeatherConditionConsensus
import com.meteocompare.app.domain.util.dailyCloudCoverMean
import com.meteocompare.app.domain.util.toDailyConditionResolution
import com.meteocompare.app.domain.util.ForecastConditionResolver
import com.meteocompare.app.domain.util.ForecastSolarWindow
import com.meteocompare.app.domain.util.DailyConditionPeriod
import com.meteocompare.app.domain.util.PrecipitationEvidence
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.HourlySampling
import com.meteocompare.app.domain.util.DailyPrecipitationPeak
import com.meteocompare.app.domain.util.DailyConvectivePotential
import com.meteocompare.app.domain.util.ConditionDecisionEngine
import com.meteocompare.app.domain.util.inZone
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionReason
import com.meteocompare.app.domain.util.ConditionStatus
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Origine du signal pluie affiché dans la chronologie. */
@kotlinx.serialization.Serializable
internal enum class PrecipitationSignalSource(
    val usesProbability: Boolean
) {
    /** Probabilité d'occurrence agrégée et équilibrée par familles. */
    MODEL_PROBABILITY(usesProbability = true),

    /** Mélange de probabilités natives et de votes déterministes humide/sec. */
    MIXED(usesProbability = true),

    /** Part des modèles déterministes qui prévoient un cumul au-dessus du seuil pluie. */
    MODEL_AGREEMENT(usesProbability = false)
}

/** Variable principalement responsable d'un désaccord entre les modèles. */
@kotlinx.serialization.Serializable
internal enum class DivergenceReason {
    TEMPERATURE,
    PRECIPITATION,
    WIND,
    CONDITION
}

/** Niveau synthétique de convergence multi-modèles à une échéance. */
@kotlinx.serialization.Serializable
internal enum class ModelConsensusLevel {
    HIGH,
    MEDIUM,
    LOW
}

/** Variable évaluée séparément dans le consensus multi-modèles. */
@kotlinx.serialization.Serializable
internal enum class ForecastMetric {
    TEMPERATURE,
    PRECIPITATION,
    WIND,
    CONDITION
}

/**
 * Consensus propre à une variable. Le score global de la timeline reste une
 * synthèse visuelle, mais les événements et les insights utilisent ce détail.
 */
@kotlinx.serialization.Serializable
internal data class MetricConsensus(
    val metric: ForecastMetric,
    val percent: Int,
    val modelCount: Int,
    val level: ModelConsensusLevel,
    val minimum: Double? = null,
    val maximum: Double? = null,
    val isDivergent: Boolean = false
)

/** Point synthétique d'une chronologie de consensus multi-modèles. */
@kotlinx.serialization.Serializable
internal data class SimplifiedTimelinePoint(
    val instant: Instant? = null,
    val date: LocalDate? = null,
    val temperatureC: Double? = null,
    /** Model median of the estimated apparent temperature, hourly only. */
    val apparentTemperatureC: Double? = null,
    val apparentTemperatureMinAcrossModels: Double? = null,
    val apparentTemperatureMaxAcrossModels: Double? = null,
    val apparentTemperatureModelCount: Int = 0,
    val apparentMinC: Double? = null,
    val apparentMaxC: Double? = null,
    val apparentMinMinAcrossModels: Double? = null,
    val apparentMinMaxAcrossModels: Double? = null,
    val apparentMinModelCount: Int = 0,
    val apparentMaxMinAcrossModels: Double? = null,
    val apparentMaxMaxAcrossModels: Double? = null,
    val apparentMaxModelCount: Int = 0,
    /** Sea-level atmospheric pressure (hPa), hourly or daily mean. */
    val pressureHpa: Double? = null,
    val pressureMinAcrossModels: Double? = null,
    val pressureMaxAcrossModels: Double? = null,
    val pressureModelCount: Int = 0,
    /** Multi-model central relative humidity (%), hourly or daily mean. */
    val humidityPercent: Int? = null,
    val humidityMinAcrossModels: Int? = null,
    val humidityMaxAcrossModels: Int? = null,
    val humidityModelCount: Int = 0,
    /** Multi-model central dew point (°C), hourly or daily mean. */
    val dewPointC: Double? = null,
    val dewPointMinAcrossModels: Double? = null,
    val dewPointMaxAcrossModels: Double? = null,
    val dewPointModelCount: Int = 0,
    val tempMinC: Double? = null,
    val tempMaxC: Double? = null,
    /** Étendue de la température principale entre les modèles à cette échéance. */
    val temperatureMinAcrossModels: Double? = null,
    val temperatureMaxAcrossModels: Double? = null,
    /** Daily low-temperature spread, independent of the daily high-temperature spread. */
    val tempMinMinAcrossModels: Double? = null,
    val tempMinMaxAcrossModels: Double? = null,
    val tempMinModelCount: Int = 0,
    val precipitationPercent: Int? = null,
    val precipitationSource: PrecipitationSignalSource? = null,
    val precipitationModelCount: Int = 0,
    val wetModelCount: Int = 0,
    /** Quantité centrale déterministe consensus robuste (0 si P(pluie) < 50 %). */
    val precipitationMm: Double? = null,
    /** Médiane pondérée des seuls scénarios humides. */
    val precipitationConditionalMm: Double? = null,
    /** Espérance P(pluie) × quantité conditionnelle. */
    val precipitationExpectedMm: Double? = null,
    val precipitationMinAcrossModelsMm: Double? = null,
    val precipitationMaxAcrossModelsMm: Double? = null,
    val precipitationAmountModelCount: Int = 0,
    val precipitationProbabilityModelCount: Int = 0,
    /** Accord entre familles sur la quantité de précipitations (mm), comme dans TodaySummaryCard. */
    val precipitationAmountConvergencePercent: Int? = null,
    /** Plage de probabilités lorsque plusieurs modèles la fournissent. */
    val precipitationProbabilityMin: Int? = null,
    val precipitationProbabilityMax: Int? = null,
    /** Couverture nuageuse médiane entre modèles, 0-100%. */
    val cloudCoverPercent: Int? = null,
    /** Estimated clear-sky-equivalent hours (0..1 hourly, daily daylight total). */
    val estimatedSunHours: Double? = null,
    val cloudCoverMinAcrossModels: Int? = null,
    val cloudCoverMaxAcrossModels: Int? = null,
    val cloudCoverModelCount: Int = 0,
    val windKmh: Double? = null,
    val windMinAcrossModels: Double? = null,
    val windMaxAcrossModels: Double? = null,
    /** Rafale médiane entre modèles à l'échéance (ou maximum journalier). */
    val windGustKmh: Double? = null,
    val windGustMinAcrossModels: Double? = null,
    val windGustMaxAcrossModels: Double? = null,
    val windGustModelCount: Int = 0,
    /** Direction d'origine du vent agrégée circulairement, en degrés météo. */
    val windDirectionDeg: Int? = null,
    val condition: WeatherCondition? = null,
    /** Diagnostic de résolution non probabiliste, commun aux sorties horaires et daily. */
    val conditionDiagnostic: ConditionDecision? = null,
    /** Condition dominante du soleil levé au soleil couché (daily uniquement). */
    val dayCondition: WeatherCondition? = null,
    /** Diagnostic preserving partial coverage and competing daily scenarios. */
    val dayConditionDiagnostic: ConditionDecision? = null,
    /** Condition dominante du coucher du soleil au lever suivant (daily uniquement). */
    val nightCondition: WeatherCondition? = null,
    val nightConditionDiagnostic: ConditionDecision? = null,
    /** UV from one location-based best-match forecast, not a model consensus. */
    val uvIndex: Double? = null,
    /** Vrai la nuit pour les échéances horaires quand les heures solaires sont connues. */
    val isNight: Boolean? = null,
    val solarSlotPhase: com.meteocompare.app.domain.util.SolarSlotPhase? = null,
    val precipitationProbabilityRaw: Double? = null,
    /** Nombre de modèles ayant fourni au moins une valeur exploitable à cette échéance. */
    val modelCount: Int = 0,
    /** Nombre de lignées numériques indépendantes à cette échéance. */
    val familyCount: Int = 0,
    val temperatureModelCount: Int = 0,
    val windModelCount: Int = 0,
    val conditionModelCount: Int = 0,
    /** Vrai uniquement si au moins deux familles indépendantes partagent une même métrique. */
    val hasMultiModelEvidence: Boolean = false,
    /** Score synthétique de convergence, calculé seulement à partir de métriques comparables. */
    val consensusPercent: Int? = null,
    val consensusLevel: ModelConsensusLevel? = null,
    /** Consensus détaillé par variable, source de vérité des insights. */
    val metricConsensus: Map<ForecastMetric, MetricConsensus> = emptyMap(),
    /** Variables qui dépassent les seuils de divergence. */
    val divergenceReasons: Set<DivergenceReason> = emptySet(),
    // Presentation-only diagnostics. Never inputs to the consensus/insight engine.
    val precipitationPeak: DailyPrecipitationPeak? = null,
    val convectivePotential: DailyConvectivePotential? = null,
    val sunshineEstimate: SunshineEstimate? = null,
    val historicalCapeMax: Double? = null,
    val historicalPrecipitationPeakMm: Double? = null,
    val pastForecastLeadDays: Int? = null
) {
    /** Dérivés de la source unique [divergenceReasons], donc jamais incohérents. */
    val isRainDivergent: Boolean
        get() = DivergenceReason.PRECIPITATION in divergenceReasons

    val isDivergent: Boolean
        get() = divergenceReasons.isNotEmpty()

    fun consensusFor(metric: ForecastMetric): MetricConsensus? = metricConsensus[metric]
}

/** The summary must never show a future (or stale) hour as the current felt temperature. */
internal fun currentHourlyApparentTemperature(
    points: List<SimplifiedTimelinePoint>,
    currentHour: Instant
): Double? = points.firstOrNull { it.instant == currentHour }
    ?.apparentTemperatureC?.takeIf(Double::isFinite)

/** Align UV to absolute hour / local forecast day; do not interpolate missing values. */
internal fun List<SimplifiedTimelinePoint>.withUvIndex(uv: UvForecast?): List<SimplifiedTimelinePoint> =
    if (uv == null) this else map { point ->
        point.copy(uvIndex = when {
            point.instant != null -> uv.at(point.instant)
            point.date != null -> uv.maxOn(point.date)
            else -> null
        })
    }

internal fun buildSimplifiedTimeline(
    forecast: CityForecast,
    mode: DisplayMode,
    now: Instant = Instant.now(),
    engineContext: ForecastEngineContext = ForecastEngineContext.DEFAULT,
    hourlyHorizonHours: Int = DEFAULT_HOURLY_TIMELINE_HOURS,
    dailyHorizonDays: Int = DEFAULT_DAILY_TIMELINE_DAYS,
    captureConditionVotes: Boolean = false,
    includeSolarCloudContext: Boolean = false
): List<SimplifiedTimelinePoint> = when (mode) {
    DisplayMode.HOURLY -> buildHourlyTimeline(
        forecast = forecast,
        now = now,
        engineContext = engineContext,
        horizonHours = hourlyHorizonHours,
        captureConditionVotes = captureConditionVotes,
        includeSolarCloudContext = includeSolarCloudContext
    )
    DisplayMode.DAILY -> buildDailyTimeline(
        forecast = forecast,
        now = now,
        engineContext = engineContext,
        horizonDays = dailyHorizonDays,
        captureConditionVotes = captureConditionVotes
    )
}

private fun buildHourlyTimeline(
    forecast: CityForecast,
    now: Instant,
    engineContext: ForecastEngineContext,
    horizonHours: Int,
    captureConditionVotes: Boolean,
    includeSolarCloudContext: Boolean
): List<SimplifiedTimelinePoint> {
    val zone = resolveCityZone(forecast.city.timezone)
    val startHour = HourlySampling.anchor(forecast, now)
    val safeHorizonHours = horizonHours.coerceIn(1, MAX_GRAPHIC_TIMELINE_HOURS)
    val endExclusive = startHour.plusSeconds(safeHorizonHours * 3_600L)
    val indexed = forecast.seriesByModel.map { (model, series) ->
        indexHourlySnapshots(model, series, startHour, endExclusive)
    }
    val timestamps = indexed
        .flatMap { it.keys }
        .distinct()
        .sorted()
        .filter { it >= startHour && it < endExclusive }

    // L'analyse conserve toutes les échéances de la fenêtre. La timeline
    // visuelle applique ensuite une grille régulière indépendante des événements.
    val solarWindows = timestamps.map { it.atZone(zone).toLocalDate() }
        .distinct().associateWith { date -> forecastSolarWindow(forecast, date) }
    val conditionScope = forecast.conditionModelScope
    return timestamps.mapNotNull { timestamp ->
        val snapshots = indexed.mapNotNull { it[timestamp] }
        val point = timelinePoint(
            timestamp = timestamp,
            date = null,
            snapshots = snapshots,
            hourly = true,
            calibrationLeadDay = null,
            engineContext = engineContext,
            eligibleConditionModels = conditionScope.at(timestamp),
            captureConditionVotes = captureConditionVotes
        ) ?: return@mapNotNull null
        val solarWindow = requireNotNull(solarWindows[timestamp.atZone(zone).toLocalDate()])
        val sunshine = estimatedHourlySunshineDetailsFromModels(forecast, timestamp, solarWindow, point.cloudCoverPercent, includeCloudContext = includeSolarCloudContext)
        point.copy(
            conditionDiagnostic = point.conditionDiagnostic?.inZone(zone),
            isNight = nightAt(solarWindow, timestamp),
            solarSlotPhase = com.meteocompare.app.domain.util.solarSlotPhase(solarWindow, timestamp),
            estimatedSunHours = sunshine?.hours,
            sunshineEstimate = sunshine
        )
    }
}

private fun buildDailyTimeline(
    forecast: CityForecast,
    now: Instant,
    engineContext: ForecastEngineContext,
    horizonDays: Int,
    captureConditionVotes: Boolean
): List<SimplifiedTimelinePoint> {
    val zone = resolveCityZone(forecast.city.timezone)
    val today = now.atZone(zone).toLocalDate()
    val calibrationBaseDate = forecast.fetchedAt?.atZone(zone)?.toLocalDate()
    val safeHorizonDays = horizonDays.coerceIn(1, MAX_DAILY_TIMELINE_DAYS)
    // Scoped to this build, not a global cache: no stale results across forecasts.
    val decisions = forecast.seriesByModel.mapValues { (_, series) -> DailyDecisionCache(series, zone) }
    val indexed = forecast.seriesByModel.map { (model, series) ->
        indexDailySnapshots(model, series, zone, decisions.getValue(model))
    }
    val solarWindows = mutableMapOf<LocalDate, ForecastSolarWindow>()
    fun solarWindow(date: LocalDate) = solarWindows.getOrPut(date) { forecastSolarWindow(forecast, date) }
    val dates = indexed
        .flatMap { it.keys }
        .distinct()
        .sorted()
        // Un cache ancien reste accessible dans les tableaux, mais ne doit pas
        // être présenté comme les « prochains jours » dans la synthèse.
        .filterNot { it.isBefore(today) }
        .take(safeHorizonDays)

    val conditionScope = forecast.conditionModelScope
    return dates.mapNotNull { date ->
        val eligible = conditionScope.on(date)
        val snapshots = indexed.mapNotNull { it[date] }
        val solar = solarWindow(date)
        val nextSolar = solarWindow(date.plusDays(1))
        fun periodConsensus(period: DailyConditionPeriod): ConditionDecision {
            val periodEligible = when (period) {
                DailyConditionPeriod.DAY -> solar.sunrise?.let(conditionScope::at) ?: eligible
                DailyConditionPeriod.NIGHT -> solar.sunset?.let(conditionScope::at) ?: eligible
                DailyConditionPeriod.FULL_DAY -> eligible
            }
            return ForecastConditionResolver.consensusFromDecisions(
                decisions.filterKeys { it in periodEligible }.map { (model, cache) -> model to cache.period(date, period, solar, nextSolar) }, zone,
                unavailableModels = periodEligible - decisions.keys,
                captureVotes = captureConditionVotes
            )
        }
        val dayDecision = periodConsensus(DailyConditionPeriod.DAY)
        val nightDecision = periodConsensus(DailyConditionPeriod.NIGHT)
        val dayCondition = dayDecision.condition
        val nightCondition = nightDecision.condition
        val base = timelinePoint(
            timestamp = null,
            date = date,
            snapshots = snapshots,
            hourly = false,
            calibrationLeadDay = calibrationBaseDate
                ?.let { issueDate -> ChronoUnit.DAYS.between(issueDate, date).toInt() }
                ?.takeIf { it in 1..7 },
            engineContext = engineContext
        )
        // Full-day is resolved by exactly the same per-model period engine as
        // Engine Comparison. Numeric clouds may depend on the selected engine;
        // they refine the sky vote but never invent precipitation.
        val fullDayDecision = ForecastConditionResolver.consensusFromDecisions(
            byModel = decisions.filterKeys { it in eligible }.map { (model, cache) -> model to cache.fullDay(date) },
            zone = zone,
            cloudCoverPercent = base?.cloudCoverPercent?.toDouble(),
            cloudCoverFamilyCount = snapshots.filter { it.cloudCover != null }
                .map { ForecastConsensus.groupFor(it.model) }.distinct().size,
            unavailableModels = eligible - decisions.keys,
            captureVotes = captureConditionVotes
        )
        // A daily row with only a valid condition, day or night, remains useful
        // even when the daily numeric axis is absent or incomplete.
        if (base != null || fullDayDecision.status != ConditionStatus.UNAVAILABLE ||
            dayCondition != null || nightCondition != null ||
            dayDecision.status != ConditionStatus.UNAVAILABLE ||
            nightDecision.status != ConditionStatus.UNAVAILABLE) {
            val sunshine = estimatedSunshineDetails(forecast, date)
            (base ?: SimplifiedTimelinePoint(date = date)).copy(
                estimatedSunHours = sunshine?.hours,
                sunshineEstimate = sunshine,
                condition = fullDayDecision.condition,
                conditionDiagnostic = ForecastConditionResolver.withPeriodSky(fullDayDecision, dayDecision, nightDecision).copy(centralPrecipitationMm = base?.precipitationMm,
                    significantEpisodes = forecast.precipitationEpisodes(date, zone),
                    precipitationProbabilityRaw = base?.precipitationProbabilityRaw, centralCloudPercent = base?.cloudCoverPercent?.toDouble()),
                dayCondition = dayCondition,
                dayConditionDiagnostic = dayDecision,
                nightCondition = nightCondition,
                nightConditionDiagnostic = nightDecision
            )
        } else null
    }
}

private data class TimelineSnapshot(
    val model: WeatherModel,
    val temperature: Double?,
    val apparentTemperature: Double? = null,
    val apparentMin: Double? = null,
    val apparentMax: Double? = null,
    val pressure: Double? = null,
    val humidity: Double? = null,
    val dewPoint: Double? = null,
    val tempMin: Double?,
    val tempMax: Double?,
    val precipitation: Double?,
    val precipitationProbability: Int?,
    val cloudCover: Int?,
    val wind: Double?,
    val windGust: Double?,
    val windDirection: Int?,
    val condition: WeatherCondition?,
    val nativeCondition: WeatherCondition? = null,
    val conditionDecision: ConditionDecision? = null
) {
    val hasAnyValue: Boolean
        get() = temperature != null || apparentTemperature?.isFinite() == true || apparentMin != null || apparentMax != null || pressure?.isFinite() == true ||
            humidity?.isFinite() == true || dewPoint?.isFinite() == true || tempMin != null || tempMax != null ||
            precipitation != null || precipitationProbability != null || cloudCover != null ||
            wind != null || windGust != null ||
            (condition != null && condition != WeatherCondition.UNKNOWN) ||
            conditionDecision?.precipitationEvidence == PrecipitationEvidence.WET ||
            conditionDecision?.precipitationEvidence == PrecipitationEvidence.UNCERTAIN
}

private fun indexHourlySnapshots(
    model: WeatherModel,
    series: ForecastSeries,
    startHour: Instant,
    endExclusive: Instant
): Map<Instant, TimelineSnapshot> = buildMap {
    // La vue 24 h n'a pas besoin de parcourir les snapshots des 10 jours.
    series.hourly.forEachTimestampInRange(startHour, endExclusive) { index, timestamp ->
        val temperature = series.hourly.temperature2m.getOrNull(index)
        val apparentTemperature = series.hourly.apparentTemperature.getOrNull(index)
        val pressure = series.hourly.pressureMsl.getOrNull(index)
        val humidity = series.hourly.relativeHumidity2m.getOrNull(index)?.toDouble()
        val dewPoint = series.hourly.dewPoint2m.getOrNull(index)
        val slotPrecipitation = HourlySampling.precipitationForSlot(series.hourly, index)
        val precipitation = slotPrecipitation.amountMm
        val probability = slotPrecipitation.probabilityPercent
        val cloudCover = series.hourly.effectiveCloudCover(index)
        val wind = series.hourly.windSpeed10m.getOrNull(index)
        val windGust = HourlySampling.gustForSlot(series.hourly, index)
        val windDirection = series.hourly.windDirection10m.getOrNull(index)
        val decision = ConditionDecisionEngine.upcomingHour(series.hourly, index)
        val nativeCondition = decision.condition?.takeIf { decision.origin == ConditionOrigin.HOURLY_WMO && decision.status == ConditionStatus.RELIABLE }
        val condition = decision.condition
        val snapshot = TimelineSnapshot(
            model = model,
            temperature = temperature,
            apparentTemperature = apparentTemperature,
            pressure = pressure,
            humidity = humidity,
            dewPoint = dewPoint,
            tempMin = null,
            tempMax = null,
            precipitation = precipitation,
            precipitationProbability = probability,
            cloudCover = cloudCover,
            wind = wind,
            windGust = windGust,
            windDirection = windDirection,
            condition = condition,
            nativeCondition = nativeCondition,
            conditionDecision = decision
        )
        if (snapshot.hasAnyValue) put(timestamp, snapshot)
    }
}

private class DailyDecisionCache(private val series: ForecastSeries, private val zone: java.time.ZoneId) {
    private val hourly = arrayOfNulls<ConditionDecision>(series.hourly.timestamps.size)
    private val fullDays = mutableMapOf<LocalDate, ConditionDecision>()
    private fun hour(index: Int): ConditionDecision = hourly[index] ?: ConditionDecisionEngine.upcomingHour(series.hourly, index)
        .also { hourly[index] = it }

    fun fullDay(date: LocalDate): ConditionDecision = fullDays.getOrPut(date) {
        ConditionDecisionEngine.period(series, date, zone, hourlyDecision = ::hour)
    }

    fun period(date: LocalDate, period: DailyConditionPeriod, solar: ForecastSolarWindow, nextSolar: ForecastSolarWindow): ConditionDecision =
        ConditionDecisionEngine.period(series, date, zone, period, solar, nextSolar, hourlyDecision = ::hour)
}

private fun indexDailySnapshots(
    model: WeatherModel,
    series: ForecastSeries,
    zone: java.time.ZoneId,
    decisions: DailyDecisionCache
): Map<LocalDate, TimelineSnapshot> = buildMap {
    val dates = (series.daily.dates + series.hourly.timestamps.map { it.atZone(zone).toLocalDate() })
        .distinct().sorted()
    dates.forEach { date ->
        val index = series.daily.indexOfDate(date)
        val min = index.takeIf { it >= 0 }?.let { series.daily.tempMin.getOrNull(it) }
        val max = index.takeIf { it >= 0 }?.let { series.daily.tempMax.getOrNull(it) }
        val precipitation = index.takeIf { it >= 0 }?.let { series.daily.precipitationSum.getOrNull(it) }
        val probability = index.takeIf { it >= 0 }?.let { series.daily.precipitationProbabilityMax.getOrNull(it) }
        val cloudCover = series.dailyCloudCoverMean(date, zone)
        val atmospheric = series.dailyAtmosphericMetrics(date, zone)
        val pressure = atmospheric.meanPressureHpa
        val moisture = series.dailyMoisture(date, zone)
        val wind = index.takeIf { it >= 0 }?.let { series.daily.windSpeedMax.getOrNull(it) }
        val windGust = index.takeIf { it >= 0 }?.let { series.daily.windGustsMax.getOrNull(it) }
        val windDirection = index.takeIf { it >= 0 }?.let { series.daily.windDirection10mDominant.getOrNull(it) }
        // Un code daily sévère peut ne représenter qu'une heure. Faire voter
        // la condition corrigée, pas le MAX brut qui recréerait le bug #40
        // dans « Next few days » malgré sa correction dans le tableau.
        val fullDecision = decisions.fullDay(date)
        val resolved = fullDecision.toDailyConditionResolution()
        val nativeCondition = resolved?.takeUnless { it.inferred }?.condition
        val condition = resolved?.condition
        val snapshot = TimelineSnapshot(
            model = model,
            temperature = null,
            apparentMin = atmospheric.apparentMinC,
            apparentMax = atmospheric.apparentMaxC,
            tempMin = min,
            tempMax = max,
            pressure = pressure,
            humidity = moisture.humidityPercent,
            dewPoint = moisture.dewPointC,
            precipitation = precipitation,
            precipitationProbability = probability,
            cloudCover = cloudCover,
            wind = wind,
            windGust = windGust,
            windDirection = windDirection,
            condition = condition,
            nativeCondition = nativeCondition,
            conditionDecision = fullDecision
        )
        if (snapshot.hasAnyValue) put(date, snapshot)
    }
}

private fun timelinePoint(
    timestamp: Instant?,
    date: LocalDate?,
    snapshots: List<TimelineSnapshot>,
    hourly: Boolean,
    calibrationLeadDay: Int?,
    engineContext: ForecastEngineContext,
    eligibleConditionModels: Collection<WeatherModel> = emptyList(),
    captureConditionVotes: Boolean = false
): SimplifiedTimelinePoint? {
    val meaningful = snapshots.filter(TimelineSnapshot::hasAnyValue)
    if (meaningful.isEmpty()) return null

    data class ContinuousPair(
        val agreement: ForecastConsensus.Continuous,
        val forecastValue: ForecastEngineV3.ContinuousResult
    )

    fun continuous(
        extractor: (TimelineSnapshot) -> Double?,
        variable: ForecastEngineVariable,
        tight: Double,
        wide: Double,
        allowCalibration: Boolean,
        min: Double? = null,
        max: Double? = null
    ): ContinuousPair {
        val entries = meaningful.mapNotNull { snap ->
            extractor(snap)?.let { ForecastConsensus.Entry(snap.model, it) }
        }
        val agreement = ForecastConsensus.continuous(entries, tightStdDev = tight, wideStdDev = wide)
        val forecastValue = ForecastEngineV3.continuous(
            entries,
            ForecastEngineV3.ContinuousOptions(
                engine = engineContext.engine,
                calibration = calibrationLeadDay?.let { leadDay ->
                    engineContext.calibration(variable, leadDay, allowCalibration)
                }.orEmpty(),
                localWeights = engineContext.localWeights(variable),
                tight = tight,
                wide = wide,
                min = min,
                max = max
            )
        )
        return ContinuousPair(agreement, forecastValue)
    }

    // Même garde-fou que la version Web : la calibration est strictement liée
    // à l'échéance J+1…J+7. Elle peut corriger Tmax et vent max journalier,
    // mais pas les heures, Tmin,
    // rafales ou nuages dont la sémantique de calibration serait différente.
    val temp = continuous(
        { if (hourly) it.temperature else it.tempMax }, ForecastEngineVariable.TEMPERATURE,
        0.5, 3.0, allowCalibration = !hourly
    )
    // Same forecast engine as temperature, without calibration or new convergence score.
    val apparent = if (hourly) continuous(
        { it.apparentTemperature }, ForecastEngineVariable.TEMPERATURE,
        0.5, 3.0, allowCalibration = false
    ) else null
    val apparentMin = if (!hourly) continuous(
        { it.apparentMin }, ForecastEngineVariable.TEMPERATURE, 0.5, 3.0, allowCalibration = false
    ) else null
    val apparentMax = if (!hourly) continuous(
        { it.apparentMax }, ForecastEngineVariable.TEMPERATURE, 0.5, 3.0, allowCalibration = false
    ) else null
    // Independent family-balanced medians for moisture. They are informative
    // forecasts, not extra inputs to the app's temperature/weather convergence.
    // The same algorithm is used by the current-hour Today Summary tiles.
    val humidity = ForecastConsensus.continuous(
        meaningful.mapNotNull { snapshot ->
            snapshot.humidity?.let { ForecastConsensus.Entry(snapshot.model, it) }
        }, tightStdDev = 5.0, wideStdDev = 25.0
    )
    val dewPoint = ForecastConsensus.continuous(
        meaningful.mapNotNull { snapshot ->
            snapshot.dewPoint?.let { ForecastConsensus.Entry(snapshot.model, it) }
        }, tightStdDev = 0.5, wideStdDev = 3.0
    )
    val pressure = continuous(
        { it.pressure }, ForecastEngineVariable.TEMPERATURE,
        1.5, 8.0, allowCalibration = false, min = 800.0, max = 1100.0
    )
    val tempMin = if (hourly) null else continuous(
        { it.tempMin }, ForecastEngineVariable.TEMPERATURE, 0.5, 3.0, allowCalibration = false
    )
    val wind = continuous(
        { it.wind }, ForecastEngineVariable.WIND, 2.0, 12.0, allowCalibration = !hourly, min = 0.0
    )
    val gust = continuous(
        { it.windGust }, ForecastEngineVariable.WIND, 2.0, 12.0, allowCalibration = false, min = 0.0
    )
    val cloud = continuous(
        { it.cloudCover?.toDouble() }, ForecastEngineVariable.CLOUD, 10.0, 50.0,
        allowCalibration = false, min = 0.0, max = 100.0
    )

    val rainThreshold = if (hourly) HOURLY_RAIN_THRESHOLD_MM else DAILY_RAIN_THRESHOLD_MM
    val precipitationRows = meaningful.map { snap ->
        ForecastConsensus.PrecipitationRow(
            model = snap.model,
            amountMm = snap.precipitation,
            probabilityPercent = snap.precipitationProbability
        )
    }
    val precipitation = ForecastConsensus.precipitation(
        rows = precipitationRows,
        thresholdMm = rainThreshold,
        amountTightStdDev = if (hourly) 0.5 else 1.0,
        amountWideStdDev = if (hourly) 4.0 else 8.0
    )
    val precipitationForecast = ForecastEngineV3.precipitation(
        precipitationRows,
        ForecastEngineV3.PrecipitationOptions(
            engine = engineContext.engine,
            threshold = rainThreshold,
            localWeights = engineContext.localWeights(ForecastEngineVariable.PRECIPITATION),
            calibration = calibrationLeadDay?.let { leadDay ->
                engineContext.calibration(
                    ForecastEngineVariable.PRECIPITATION,
                    leadDay,
                    allowCalibration = !hourly
                )
            }.orEmpty(),
            amountTight = if (hourly) 0.5 else 1.0,
            amountWide = if (hourly) 4.0 else 8.0
        )
    )
    val nativeConditionEntries = meaningful.mapNotNull { snap ->
        snap.nativeCondition?.let { ForecastConsensus.Entry(snap.model, it) }
    }
    // La provenance de la condition doit compter uniquement les modèles qui
    // contribuent réellement à l'un de ses inputs. Un modèle « wind-only »
    // ou « gust-only » reste utile à la chronologie générale, mais ne doit pas
    // gonfler artificiellement le nombre de modèles/familles de la condition.
    val temperatureConditionModels = when {
        hourly -> meaningful.filter { it.temperature?.isFinite() == true }.map { it.model }
        tempMin?.forecastValue?.central != null -> meaningful.filter { it.tempMin?.isFinite() == true }.map { it.model }
        else -> meaningful.filter { it.tempMax?.isFinite() == true }.map { it.model }
    }
    val conditionSupportModels = if (hourly) eligibleConditionModels else buildSet {
        addAll(eligibleConditionModels)
        addAll(nativeConditionEntries.map { it.model })
        addAll(temperatureConditionModels)
        addAll(precipitationRows.filter { row ->
            row.amountMm?.isFinite() == true || row.probabilityPercent?.let { it in 0..100 } == true
        }.map { it.model })
        addAll(meaningful.filter { it.cloudCover?.let { cloud -> cloud in 0..100 } == true }.map { it.model })
    }
    val conditionResolution = WeatherConditionConsensus.resolveAggregate(
        nativeEntries = nativeConditionEntries,
        temperatureCentralC = null,
        precipitationCentralMm = null,
        cloudCoverPercent = cloud.forecastValue.central,
        cloudCoverFamilyCount = meaningful
            .filter { it.cloudCover?.let { cloudValue -> cloudValue in 0..100 } == true }
            .map { ForecastConsensus.groupFor(it.model) }
            .distinct()
            .size,
        supportModels = conditionSupportModels,
        localWeights = engineContext.localWeights(ForecastEngineVariable.PRECIPITATION),
        skyLocalWeights = engineContext.localWeights(ForecastEngineVariable.CLOUD),
        derivedEntries = if (hourly) meaningful.mapNotNull { snapshot ->
            snapshot.condition?.let { ForecastConsensus.Entry(snapshot.model, it) }
        } else emptyList()
    )
    // Un cumul daily de 8 mm peut correspondre à UNE seule heure de pluie.
    // La condition de la chronologie daily ne doit jamais être inférée du
    // cumul total : seul le résumé dominant déjà validé de chaque modèle
    // participe au vote. Le chemin horaire garde son consensus existant.
    val sharedDecision = if (hourly) WeatherConditionConsensus.resolveDecision(
        nativeEntries = nativeConditionEntries,
        derivedEntries = meaningful.mapNotNull { snapshot -> snapshot.condition?.let { ForecastConsensus.Entry(snapshot.model, it) } },
        cloudCoverPercent = cloud.forecastValue.central,
        cloudCoverFamilyCount = meaningful.filter { it.cloudCover != null }.map { ForecastConsensus.groupFor(it.model) }.distinct().size,
        supportModels = conditionSupportModels,
        localWeights = engineContext.localWeights(ForecastEngineVariable.PRECIPITATION),
        skyLocalWeights = engineContext.localWeights(ForecastEngineVariable.CLOUD),
        modelDecisions = meaningful.mapNotNull { snapshot -> snapshot.conditionDecision?.let { snapshot.model to it } },
        precomputed = conditionResolution,
        captureVotes = captureConditionVotes
    ) else null
    val conditionConsensus = if (!hourly) {
        val dailyEntries = meaningful.mapNotNull { snapshot ->
            snapshot.condition?.let { ForecastConsensus.Entry(snapshot.model, it) }
        }
        if (dailyEntries.isEmpty()) {
            conditionResolution.vote.copy(value = null, percent = null, modelCount = 0, familyCount = 0)
        } else {
            WeatherConditionConsensus.resolve(
                entries = dailyEntries,
                cloudCoverPercent = cloud.forecastValue.central.takeIf {
                    meaningful.filter { snap -> snap.cloudCover != null }
                        .map { ForecastConsensus.groupFor(it.model) }.distinct().size >= 2
                },
                localWeights = engineContext.localWeights(ForecastEngineVariable.PRECIPITATION),
                skyLocalWeights = engineContext.localWeights(ForecastEngineVariable.CLOUD)
            )
        }
    } else {
        conditionResolution.vote.copy(value = sharedDecision?.condition,
            percent = conditionResolution.vote.percent.takeUnless { sharedDecision?.condition == null })
    }

    fun metricLevel(score: Int): ModelConsensusLevel = when {
        score >= 75 -> ModelConsensusLevel.HIGH
        score >= 50 -> ModelConsensusLevel.MEDIUM
        else -> ModelConsensusLevel.LOW
    }

    val temperatureScores = listOfNotNull(temp.agreement.convergencePercent, tempMin?.agreement?.convergencePercent)
    val temperaturePercent = if (temperatureScores.isEmpty()) null else temperatureScores.average().roundToInt()
    val metricConsensus = buildMap {
        temperaturePercent?.let { score ->
            put(ForecastMetric.TEMPERATURE, MetricConsensus(
                metric = ForecastMetric.TEMPERATURE, percent = score, modelCount = temp.agreement.modelCount,
                level = metricLevel(score), minimum = temp.agreement.stats?.min, maximum = temp.agreement.stats?.max,
                isDivergent = score < 50
            ))
        }
        precipitation.convergencePercent?.let { score ->
            put(ForecastMetric.PRECIPITATION, MetricConsensus(
                metric = ForecastMetric.PRECIPITATION, percent = score, modelCount = precipitation.modelCount,
                level = metricLevel(score), minimum = precipitation.minMm, maximum = precipitation.maxMm,
                isDivergent = score < 50
            ))
        }
        wind.agreement.convergencePercent?.let { score ->
            put(ForecastMetric.WIND, MetricConsensus(
                metric = ForecastMetric.WIND, percent = score, modelCount = wind.agreement.modelCount,
                level = metricLevel(score), minimum = wind.agreement.stats?.min, maximum = wind.agreement.stats?.max,
                isDivergent = score < 50
            ))
        }
        conditionConsensus.percent?.let { score ->
            put(ForecastMetric.CONDITION, MetricConsensus(
                metric = ForecastMetric.CONDITION, percent = score, modelCount = conditionConsensus.modelCount,
                level = metricLevel(score), isDivergent = score < 50
            ))
        }
    }
    val divergenceReasons = buildSet {
        if (metricConsensus[ForecastMetric.TEMPERATURE]?.isDivergent == true) add(DivergenceReason.TEMPERATURE)
        if (metricConsensus[ForecastMetric.PRECIPITATION]?.isDivergent == true) add(DivergenceReason.PRECIPITATION)
        if (metricConsensus[ForecastMetric.WIND]?.isDivergent == true) add(DivergenceReason.WIND)
        if (metricConsensus[ForecastMetric.CONDITION]?.isDivergent == true) add(DivergenceReason.CONDITION)
    }
    val overall = metricConsensus.values.takeIf { it.isNotEmpty() }
        ?.map { it.percent }?.average()?.roundToInt()?.coerceIn(0, 100)
    val source = when (precipitation.source) {
        ForecastConsensus.PrecipitationSource.PROBABILITY -> PrecipitationSignalSource.MODEL_PROBABILITY
        ForecastConsensus.PrecipitationSource.MIXED -> PrecipitationSignalSource.MIXED
        ForecastConsensus.PrecipitationSource.MODEL_AGREEMENT -> PrecipitationSignalSource.MODEL_AGREEMENT
        null -> null
    }
    val temperatures = meaningful.mapNotNull { (if (hourly) it.temperature else it.tempMax)?.takeIf(Double::isFinite) }
    val apparentTemperatures = if (hourly) meaningful.mapNotNull { it.apparentTemperature?.takeIf(Double::isFinite) } else emptyList()
    val minimumTemperatures = if (hourly) emptyList() else meaningful.mapNotNull { it.tempMin?.takeIf(Double::isFinite) }
    // Compare the already validated daily extrema of each model, not hourly samples
    // across all models or the central daily minimum against the central maximum.
    val apparentMinimums = if (hourly) emptyList() else meaningful.mapNotNull { it.apparentMin?.takeIf(Double::isFinite) }
    val apparentMaximums = if (hourly) emptyList() else meaningful.mapNotNull { it.apparentMax?.takeIf(Double::isFinite) }
    // Preserve only physically valid, finite endpoints; invalid feeds cannot turn into UI ranges.
    val pressureValues = meaningful.mapNotNull { it.pressure?.takeIf { v -> v.isFinite() && v in 800.0..1100.0 } }
    val humidityValues = meaningful.mapNotNull { it.humidity?.takeIf { v -> v.isFinite() && v in 0.0..100.0 } }
    val dewPointValues = meaningful.mapNotNull { it.dewPoint?.takeIf(Double::isFinite) }
    val precipitationValues = meaningful.mapNotNull { it.precipitation?.takeIf { v -> v.isFinite() && v >= 0.0 } }
    val probabilities = meaningful.mapNotNull { it.precipitationProbability?.takeIf { v -> v in 0..100 } }
    val cloudValues = meaningful.mapNotNull { it.cloudCover?.takeIf { v -> v in 0..100 } }
    val windValues = meaningful.mapNotNull { it.wind?.takeIf { v -> v.isFinite() && v >= 0.0 } }
    val gustValues = meaningful.mapNotNull { it.windGust?.takeIf { v -> v.isFinite() && v >= 0.0 } }
    val windDirection = circularMeanDegrees(meaningful.mapNotNull { it.windDirection })
    val familyCount = listOf(
        temp.agreement.familyCount,
        wind.agreement.familyCount,
        precipitation.familyCount,
        conditionConsensus.familyCount
    ).maxOrNull() ?: 0

    return SimplifiedTimelinePoint(
        instant = timestamp,
        date = date,
        temperatureC = if (hourly) temp.forecastValue.central else null,
        apparentTemperatureC = apparent?.forecastValue?.central,
        apparentTemperatureMinAcrossModels = apparentTemperatures.takeIf { it.size >= 2 }?.minOrNull(),
        apparentTemperatureMaxAcrossModels = apparentTemperatures.takeIf { it.size >= 2 }?.maxOrNull(),
        apparentTemperatureModelCount = apparentTemperatures.size,
        apparentMinC = apparentMin?.forecastValue?.central,
        apparentMaxC = apparentMax?.forecastValue?.central,
        apparentMinMinAcrossModels = apparentMinimums.takeIf { it.size >= 2 }?.minOrNull(),
        apparentMinMaxAcrossModels = apparentMinimums.takeIf { it.size >= 2 }?.maxOrNull(),
        apparentMinModelCount = apparentMinimums.size,
        apparentMaxMinAcrossModels = apparentMaximums.takeIf { it.size >= 2 }?.minOrNull(),
        apparentMaxMaxAcrossModels = apparentMaximums.takeIf { it.size >= 2 }?.maxOrNull(),
        apparentMaxModelCount = apparentMaximums.size,
        pressureHpa = pressure.forecastValue.central,
        pressureMinAcrossModels = pressureValues.takeIf { it.size >= 2 }?.minOrNull(),
        pressureMaxAcrossModels = pressureValues.takeIf { it.size >= 2 }?.maxOrNull(),
        pressureModelCount = pressureValues.size,
        humidityPercent = humidity.central?.roundToInt()?.coerceIn(0, 100),
        humidityMinAcrossModels = humidityValues.takeIf { it.size >= 2 }?.minOrNull()?.roundToInt(),
        humidityMaxAcrossModels = humidityValues.takeIf { it.size >= 2 }?.maxOrNull()?.roundToInt(),
        humidityModelCount = humidityValues.size,
        dewPointC = dewPoint.central,
        dewPointMinAcrossModels = dewPointValues.takeIf { it.size >= 2 }?.minOrNull(),
        dewPointMaxAcrossModels = dewPointValues.takeIf { it.size >= 2 }?.maxOrNull(),
        dewPointModelCount = dewPointValues.size,
        tempMinC = tempMin?.forecastValue?.central,
        tempMaxC = if (hourly) null else temp.forecastValue.central,
        temperatureMinAcrossModels = temperatures.minOrNull(),
        temperatureMaxAcrossModels = temperatures.maxOrNull(),
        tempMinMinAcrossModels = minimumTemperatures.takeIf { it.size >= 2 }?.minOrNull(),
        tempMinMaxAcrossModels = minimumTemperatures.takeIf { it.size >= 2 }?.maxOrNull(),
        tempMinModelCount = minimumTemperatures.size,
        precipitationPercent = precipitationForecast.probabilityPercent
            ?: precipitation.probabilityPercent,
        precipitationProbabilityRaw = precipitationForecast.probabilityRaw,
        precipitationSource = source,
        precipitationModelCount = precipitation.modelCount,
        wetModelCount = precipitation.wetModelCount,
        precipitationMm = precipitationForecast.centralAmountMm,
        precipitationConditionalMm = precipitationForecast.conditionalAmountMm,
        precipitationExpectedMm = precipitationForecast.expectedAmountMm,
        precipitationMinAcrossModelsMm = precipitationValues.minOrNull(),
        precipitationMaxAcrossModelsMm = precipitationValues.maxOrNull(),
        precipitationAmountModelCount = precipitationValues.size,
        precipitationProbabilityModelCount = probabilities.size,
        precipitationAmountConvergencePercent = precipitation.amountConvergencePercent,
        precipitationProbabilityMin = probabilities.minOrNull(),
        precipitationProbabilityMax = probabilities.maxOrNull(),
        cloudCoverPercent = cloud.forecastValue.central?.roundToInt()?.coerceIn(0, 100),
        cloudCoverMinAcrossModels = cloudValues.minOrNull(),
        cloudCoverMaxAcrossModels = cloudValues.maxOrNull(),
        cloudCoverModelCount = cloudValues.size,
        windKmh = wind.forecastValue.central,
        windMinAcrossModels = windValues.minOrNull(),
        windMaxAcrossModels = windValues.maxOrNull(),
        windGustKmh = gust.forecastValue.central,
        windGustMinAcrossModels = gustValues.minOrNull(),
        windGustMaxAcrossModels = gustValues.maxOrNull(),
        windGustModelCount = gustValues.size,
        windDirectionDeg = windDirection,
        condition = conditionConsensus.value,
        conditionDiagnostic = sharedDecision?.copy(timeWindow = meaningful.mapNotNull { it.conditionDecision?.timeWindow }.distinct().singleOrNull(),
            centralPrecipitationMm = precipitationForecast.centralAmountMm,
            precipitationProbabilityRaw = precipitationForecast.probabilityRaw, centralCloudPercent = cloud.forecastValue.central)
            ?: timelineConditionDiagnostic(meaningful, conditionConsensus),
        modelCount = meaningful.size,
        familyCount = familyCount,
        temperatureModelCount = temp.agreement.modelCount,
        windModelCount = windValues.size,
        conditionModelCount = conditionConsensus.modelCount,
        hasMultiModelEvidence = metricConsensus.isNotEmpty(),
        consensusPercent = overall,
        consensusLevel = overall?.let(::metricLevel),
        metricConsensus = metricConsensus,
        divergenceReasons = divergenceReasons
    )
}

/** A single diagnostic adapter for both hourly and daily timeline renderers. */
private fun timelineConditionDiagnostic(
    snapshots: List<TimelineSnapshot>,
    vote: ForecastConsensus.Vote<WeatherCondition>
): ConditionDecision {
    val all = snapshots.mapNotNull { it.conditionDecision }
    val winners = all.filter { it.condition != null && it.condition == vote.value }
    val nativeWinner = winners.isNotEmpty() && winners.all {
        it.status == ConditionStatus.RELIABLE &&
            (it.origin == ConditionOrigin.HOURLY_WMO || it.origin == ConditionOrigin.HOURLY_DOMINANT)
    }
    val incomplete = winners.any { it.status == ConditionStatus.INCOMPLETE }
    val choices = (snapshots.mapNotNull { it.condition } + all.flatMap { it.alternatives })
        .filter { it != WeatherCondition.UNKNOWN }.distinct()
    val status = when {
        vote.value == null && choices.isNotEmpty() -> ConditionStatus.AMBIGUOUS
        vote.value == null -> ConditionStatus.UNAVAILABLE
        incomplete -> ConditionStatus.INCOMPLETE
        nativeWinner -> ConditionStatus.RELIABLE
        else -> ConditionStatus.ESTIMATED
    }
    return ConditionDecision(
        condition = vote.value,
        status = status,
        origin = when {
            vote.value == null && choices.isEmpty() -> ConditionOrigin.NONE
            snapshots.size == 1 && winners.size == 1 -> winners[0].origin
            else -> ConditionOrigin.MODEL_CONSENSUS
        },
        coverage = if (snapshots.size == 1 && winners.size == 1)
            winners.single().coverage else snapshots.count { it.condition != null }.toDouble() / snapshots.size,
        agreement = vote.percent?.div(100.0),
        alternatives = choices.filter { it != vote.value },
        reasons = buildSet {
            winners.forEach { addAll(it.reasons) }
            all.forEach { decision -> addAll(decision.reasons.filter {
                it == ConditionReason.WMO_PRECIPITATION_DISAGREEMENT || it == ConditionReason.POSSIBLE_PRECIPITATION
            }) }
            if (status == ConditionStatus.AMBIGUOUS) add(ConditionReason.MODEL_DISAGREEMENT)
            if (status == ConditionStatus.UNAVAILABLE) add(ConditionReason.MISSING_DATA)
        },
        notablePhenomenon = (all.mapNotNull { it.notablePhenomenon } + choices.filter { !it.isSky })
            .maxByOrNull { it.severityRank },
        timeWindow = all.mapNotNull { it.timeWindow }
            .distinctBy { it.start to it.endExclusive }.singleOrNull()
    )
}

private fun circularMeanDegrees(values: List<Int>): Int? {
    val normalized = values.map { ((it % 360) + 360) % 360 }
    if (normalized.isEmpty()) return null
    val x = normalized.sumOf { cos(Math.toRadians(it.toDouble())) }
    val y = normalized.sumOf { sin(Math.toRadians(it.toDouble())) }
    if (kotlin.math.abs(x) < 1e-6 && kotlin.math.abs(y) < 1e-6) return normalized.first()
    val angle = atan2(y, x) * 180.0 / PI
    return ((angle.roundToInt() % 360) + 360) % 360
}

private const val DEFAULT_HOURLY_TIMELINE_HOURS = 24
private const val DEFAULT_DAILY_TIMELINE_DAYS = 7
private const val MAX_GRAPHIC_TIMELINE_HOURS = ForecastDisplayHorizon.GRAPHIC_HOURS

/**
 * Sélectionne une grille temporelle prévisible. En mode horaire, une carte est
 * affichée pour chaque heure de la fenêtre demandée à partir de la première
 * échéance disponible. Les événements ne déplacent pas les cartes : ils sont
 * portés par la réglette dédiée dans [SimplifiedTimelineCard].
 */
internal fun selectRegularTimelinePoints(
    points: List<SimplifiedTimelinePoint>,
    maxPoints: Int = MAX_TIMELINE_POINTS,
    stepHours: Long = REGULAR_TIMELINE_STEP_HOURS
): List<SimplifiedTimelinePoint> {
    if (maxPoints <= 0 || points.isEmpty()) return emptyList()
    val ordered = points.sortedBy(::timelineSortKey)
    if (ordered.first().instant == null) {
        return ordered.take(minOf(maxPoints, MAX_DAILY_TIMELINE_DAYS))
    }

    val hourly = ordered.filter { it.instant != null }
    val firstInstant = hourly.firstOrNull()?.instant ?: return ordered.take(maxPoints)
    val lastInstant = hourly.lastOrNull()?.instant ?: firstInstant
    val stepSeconds = stepHours * 3_600L
    val availableSlots = (((lastInstant.epochSecond - firstInstant.epochSecond) / stepSeconds) + 1L)
        .coerceAtLeast(1L)
        .coerceAtMost(maxPoints.toLong())
        .toInt()
    val byInstant = hourly.associateBy { requireNotNull(it.instant) }
    return List(availableSlots) { slot ->
        val target = firstInstant.plusSeconds(slot * stepSeconds)
        byInstant[target] ?: SimplifiedTimelinePoint(instant = target)
    }
}

internal fun sameTimelinePoint(
    first: SimplifiedTimelinePoint,
    second: SimplifiedTimelinePoint
): Boolean = when {
    first.instant != null || second.instant != null -> first.instant == second.instant
    first.date != null || second.date != null -> first.date == second.date
    else -> first === second
}

internal fun timelinePointKey(point: SimplifiedTimelinePoint): String = when {
    point.instant != null -> "instant:${point.instant.toEpochMilli()}"
    point.date != null -> "date:${point.date}"
    else -> "point:${point.hashCode()}"
}

private fun timelineSortKey(point: SimplifiedTimelinePoint): Long = when {
    point.instant != null -> point.instant.toEpochMilli()
    point.date != null -> point.date.toEpochDay() * MILLIS_PER_DAY
    else -> Long.MAX_VALUE
}

/** Chronologie principale : 24 heures, avec repli sur 10 jours quotidiens. */
internal data class OverviewTimeline(
    val mode: DisplayMode,
    val analysisPoints: List<SimplifiedTimelinePoint>,
    /** Fuseau local utilisé pour distinguer les variations météo du cycle jour/nuit. */
    val timezone: String? = null
)

internal fun buildOverviewTimeline(
    forecast: CityForecast,
    now: Instant = Instant.now(),
    engineContext: ForecastEngineContext = ForecastEngineContext.DEFAULT
): OverviewTimeline {
    val hourly = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now, engineContext)
    return if (hourly.size >= 2) {
        OverviewTimeline(
            mode = DisplayMode.HOURLY,
            analysisPoints = hourly,
            timezone = forecast.city.timezone
        )
    } else {
        val daily = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now, engineContext)
        OverviewTimeline(
            mode = DisplayMode.DAILY,
            analysisPoints = daily,
            timezone = forecast.city.timezone
        )
    }
}

/** Réutilise les points déjà calculés pour les deux plages du détail. */
internal fun overviewFromTimelines(
    hourly: List<SimplifiedTimelinePoint>,
    daily: List<SimplifiedTimelinePoint>,
    timezone: String?
): OverviewTimeline = if (hourly.size >= 2) {
    OverviewTimeline(DisplayMode.HOURLY, hourly, timezone)
} else {
    OverviewTimeline(DisplayMode.DAILY, daily, timezone)
}

private const val MAX_TIMELINE_POINTS = ForecastDisplayHorizon.HOURLY_HOURS
private const val MAX_DAILY_TIMELINE_DAYS = ForecastDisplayHorizon.DAYS
private const val HOURLY_RAIN_THRESHOLD_MM = PrecipitationThresholds.HOURLY_OCCURRENCE_MM
private const val DAILY_RAIN_THRESHOLD_MM = PrecipitationThresholds.DAILY_OCCURRENCE_MM
private const val MILLIS_PER_DAY = 86_400_000L
private const val REGULAR_TIMELINE_STEP_HOURS = 1L

internal val SimplifiedTimelinePoint.displayPrecipitationPercent: Int?
    get() = com.meteocompare.app.domain.util.displayPrecipitationPercent(precipitationPercent, precipitationProbabilityRaw)
internal val SimplifiedTimelinePoint.displayWindGustKmh: Double?
    get() = com.meteocompare.app.domain.util.displayWindGust(windKmh, windGustKmh)

internal val SimplifiedTimelinePoint.displayPrecipitationLabel: String?
    get() = com.meteocompare.app.domain.util.displayPrecipitationLabel(precipitationPercent, precipitationProbabilityRaw)
