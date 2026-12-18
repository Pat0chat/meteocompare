@file:kotlinx.serialization.UseSerializers(com.meteocompare.app.core.util.ArchiveInstantSerializer::class, com.meteocompare.app.core.util.ArchiveDateSerializer::class, com.meteocompare.app.core.util.ArchiveZoneSerializer::class)

package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.SolarSkyInterpretation
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.PrecipitationThresholds
import com.meteocompare.app.domain.model.effectiveCloudCover
import com.meteocompare.app.domain.usecase.WeatherConditionConsensus
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

/**
 * A decision, not a calibrated probability. `agreement` is deliberately separate from
 * confidence: ensemble members can share biases and numeric model lineage.
 * Never convert a lack of observations into a seemingly precise weather icon.
 */
/** Occurrence is independent of the ability to identify a precipitation phase. */
@kotlinx.serialization.Serializable
enum class PrecipitationEvidence { DRY, WET, UNCERTAIN, UNKNOWN }
/** Amount category uses the same strict >0.1 mm event as numeric consensus. */
@kotlinx.serialization.Serializable
enum class PrecipitationAmountEvidence { UNKNOWN, ZERO, TRACE, MEASURABLE, MIXED }

internal fun precipitationAmountEvidence(amount: Double?): PrecipitationAmountEvidence = when {
    amount == null || !amount.isFinite() || amount !in 0.0..1000.0 -> PrecipitationAmountEvidence.UNKNOWN
    amount == 0.0 -> PrecipitationAmountEvidence.ZERO
    amount <= PrecipitationThresholds.HOURLY_OCCURRENCE_MM -> PrecipitationAmountEvidence.TRACE
    else -> PrecipitationAmountEvidence.MEASURABLE
}

/** Weighted evidence shares among contributing model families, not probabilities. */
@kotlinx.serialization.Serializable
data class ConditionAgreementDetails(
    val occurrenceAgreement: Double?,
    val skyAgreement: Double?,
    val phaseAgreement: Double?,
    val nativeSupport: Double?,
    val uncertainShare: Double?,
    val traceShare: Double?,
    val measurableShare: Double?,
    val amountCoverage: Double?,
    val wetShare: Double?,
    val dryShare: Double?,
    val skyCoverage: Double?,
    /** Exact or adjacent sky category support, conditional on independent sky evidence. */
    val hierarchicalSkyAgreement: Double? = null,
    /** Strong support for occurrence, independently of exact condition. */
    val occurrenceCorroborated: Boolean = false,
    val zeroShare: Double? = null,
    val snowWithAmountShare: Double? = null,
    val thunderstormWithAmountShare: Double? = null,
    val freezingWithAmountShare: Double? = null,
    /** Raw family support for the selected parent, among all expected families. */
    val parentConditionAgreement: Double? = null
)

/** Only retained for an explicitly requested diagnostic export. */
@kotlinx.serialization.Serializable
data class ConditionVoteDetail(
    val model: WeatherModel,
    val condition: WeatherCondition?,
    val occurrence: PrecipitationEvidence,
    val amount: PrecipitationAmountEvidence,
    val native: Boolean,
    val eligible: Boolean,
    val rawWeight: Double,
    val occurrenceWeight: Double,
    val skyWeight: Double,
    val skyCondition: WeatherCondition?,
    val independentSkyWeight: Double,
    val amountWeight: Double,
    val temporalCoverage: Double? = null
)

/** How the actual sky-selection branch chose its leaf. Independent evidence is
 * labelled separately and must not be presented as the winning categorical vote. */
@kotlinx.serialization.Serializable
enum class SkySelectionReason { MAJORITY, CLOUD_DEPARTURE, CLOUD_INTERPOLATION, CATEGORY_MODE, INDEPENDENT_EVIDENCE }

@kotlinx.serialization.Serializable
enum class ConditionStatus { RELIABLE, ESTIMATED, INCOMPLETE, AMBIGUOUS, UNAVAILABLE }
@kotlinx.serialization.Serializable
enum class ConditionOrigin { HOURLY_WMO, SAME_MODEL_VARIABLES, HOURLY_DOMINANT, DAILY_WMO_MAXIMUM, MODEL_CONSENSUS, NONE }
@kotlinx.serialization.Serializable
enum class ConditionReason {
    MISSING_DATA, INVALID_WMO, INVALID_PHYSICAL_VALUE, PARTIAL_CLOUD_LAYERS,
    PRECEDING_HOUR_PRECIPITATION, UPCOMING_HOUR_PRECIPITATION, PRECIPITATION_PHASE_UNCERTAIN,
    PARTIAL_PERIOD, IRREVERSIBLE_MAJORITY, REPRESENTATIVE_SAMPLES,
    NO_DOMINANT_CONDITION, MISSING_SOLAR_WINDOW, MISSING_FOLLOWING_SUNRISE,
    MODEL_DISAGREEMENT, DAILY_WMO_IS_MAXIMUM, WMO_PRECIPITATION_DISAGREEMENT, POSSIBLE_PRECIPITATION, POSSIBLE_FOG, SKY_INTERPOLATION, PRECIPITATION_TYPE_DISAGREEMENT
}
/** Temporal meaning of the evidence, not merely a one-hour display slot.
 * HOURLY: upcoming display slot or instantaneous sky/fog at H.
 * HOURLY_PRECEDING: wet WMO / precipitation over [H-1h, H).
 * HOURLY_MIXED: a multi-model vote uses both instantaneous and preceding-hour data.
 * PERIOD: daily or solar aggregation over [start, endExclusive), including DST.
 */
@kotlinx.serialization.Serializable
enum class ConditionWindowKind { HOURLY, HOURLY_PRECEDING, HOURLY_MIXED, PERIOD }
@kotlinx.serialization.Serializable
data class ConditionTimeWindow(
    val start: Instant,
    val endExclusive: Instant,
    val zone: ZoneId? = null,
    val kind: ConditionWindowKind = ConditionWindowKind.PERIOD
) {
    init { require(start < endExclusive) }
}

/** Attach the destination city timezone without altering the UTC evidence window. */
internal fun ConditionDecision.inZone(zone: ZoneId): ConditionDecision =
    copy(timeWindow = timeWindow?.copy(zone = zone))

@kotlinx.serialization.Serializable
data class ConditionDecision(
    val condition: WeatherCondition?,
    val status: ConditionStatus,
    val origin: ConditionOrigin,
    val coverage: Double = 0.0,
    val agreement: Double? = null,
    val alternatives: List<WeatherCondition> = emptyList(),
    val reasons: Set<ConditionReason> = emptySet(),
    /** Most severe *represented* hourly phenomenon; never substitutes the dominant icon. */
    val notablePhenomenon: WeatherCondition? = null,
    val timeWindow: ConditionTimeWindow? = null,
    val precipitationEvidence: PrecipitationEvidence = when {
        ConditionReason.PRECIPITATION_PHASE_UNCERTAIN in reasons && condition == null -> PrecipitationEvidence.WET
        ConditionReason.WMO_PRECIPITATION_DISAGREEMENT in reasons -> PrecipitationEvidence.UNCERTAIN
        condition == null -> PrecipitationEvidence.UNKNOWN
        condition.isSky || condition == WeatherCondition.FOG -> PrecipitationEvidence.DRY
        else -> PrecipitationEvidence.WET
    },
    val amountEvidence: PrecipitationAmountEvidence = PrecipitationAmountEvidence.UNKNOWN,
    val agreementDetails: ConditionAgreementDetails? = null,
    val votes: List<ConditionVoteDetail>? = null,
    /** Independent cloud evidence, even when fog or precipitation is present. */
    val skyCondition: WeatherCondition? = condition?.takeIf { it.isSky },
    /** Consolidated amount for this same slot, not a model-local input. */
    val centralPrecipitationMm: Double? = null,
    val significantEpisodes: List<SignificantPrecipitationEpisode> = emptyList(),
    /** Numeric evidence for the same interval; never rounded for decision thresholds. */
    val precipitationProbabilityRaw: Double? = null,
    val centralCloudPercent: Double? = null,
    /** Effective sky votes conditional on the represented sky categories. */
    val skyVoteShares: Map<WeatherCondition, Double> = emptyMap(),
    val skySelectionReason: SkySelectionReason? = null,
    /** Supported sky categories from the day/night periods; not additional votes. */
    val periodSkyConditions: List<WeatherCondition> = emptyList()
) {
    init {
        require(coverage.isFinite() && coverage in 0.0..1.0)
        require(agreement == null || (agreement.isFinite() && agreement in 0.0..1.0))
        require(condition != WeatherCondition.UNKNOWN)
    }
}

/**
 * One source of truth for model-local hourly and day/night classification.
 * No interpolation across time or between models; precipitation accumulations refer
 * to the *preceding* hour and are weaker evidence than an instantaneous WMO code.
 */
internal object ConditionDecisionEngine {
    private const val HOUR_SECONDS = 3600L
    private const val MIN_COVERAGE = 0.75
    private const val EPS = 1e-9

    fun hourly(hourly: HourlyForecast, index: Int): ConditionDecision {
        if (index !in hourly.timestamps.indices) return missing()
        // Open-Meteo returns local wall-clock hours. In half-hour offset zones
        // (e.g. Asia/Kolkata), their UTC instants are not on a UTC whole hour.
        // Preserve the original timestamp rather than truncating away 30 minutes.
        val start = hourly.timestamps[index]
        val classified = classifyHour(hourly, index)
        val decision = classified.copy(amountEvidence = precipitationAmountEvidence(hourly.precipitation.getOrNull(index)),
            skyCondition = independentSky(hourly, index, classified.condition))
        val precipitationEvidence = ConditionReason.PRECEDING_HOUR_PRECIPITATION in decision.reasons ||
            (decision.origin == ConditionOrigin.HOURLY_WMO && decision.condition?.isWet() == true)
        return decision.copy(timeWindow = if (precipitationEvidence) {
            ConditionTimeWindow(start.minusSeconds(HOUR_SECONDS), start,
                kind = ConditionWindowKind.HOURLY_PRECEDING)
        } else {
            // The end is a metadata sentinel for the hourly slot; the UI displays
            // only H because the WMO/cloud evidence itself is instantaneous.
            ConditionTimeWindow(start, start.plusSeconds(HOUR_SECONDS),
                kind = ConditionWindowKind.HOURLY)
        })
    }

    /**
     * [H,H+1h): Open-Meteo documents wet WMO at H+1 as preceding-hour
     * precipitation; sky/fog codes at H are instantaneous. Do not shift sky
     * codes or carry yesterday's rain into the next interval.
     */
    fun upcomingHour(hourly: HourlyForecast, index: Int): ConditionDecision {
        if (index !in hourly.timestamps.indices) return missing()
        val start = hourly.timestamps[index]
        val nextIndex = HourlySampling.nextHourIndex(hourly, index)
        val classified = classifyHour(hourly, index, nextIndex, ConditionReason.UPCOMING_HOUR_PRECIPITATION)
        return classified.copy(timeWindow = ConditionTimeWindow(start, start.plusSeconds(HOUR_SECONDS), kind = ConditionWindowKind.HOURLY),
            amountEvidence = precipitationAmountEvidence(nextIndex?.let { hourly.precipitation.getOrNull(it) }),
            skyCondition = independentSky(hourly, index, classified.condition))
    }

    private fun independentSky(hourly: HourlyForecast, index: Int, condition: WeatherCondition?): WeatherCondition? {
        if (condition == WeatherCondition.VEILED) return condition
        return hourly.effectiveCloudCover(index)?.let { WeatherCondition.fromCloudCover(it.toDouble()) }
            ?: condition?.takeIf { it.isSky }
    }

    private fun WeatherCondition.isWet(): Boolean = !isSky && this != WeatherCondition.FOG && this != WeatherCondition.UNKNOWN
    private fun nativeAt(hourly: HourlyForecast, index: Int?): WeatherCondition? =
        index?.let { WeatherCondition.fromWmoCode(hourly.weatherCode.getOrNull(it)) }
            ?.takeUnless { it == WeatherCondition.UNKNOWN }

    private fun classifyHour(
        hourly: HourlyForecast,
        index: Int,
        precipitationIndex: Int? = index,
        precipitationReason: ConditionReason = ConditionReason.PRECEDING_HOUR_PRECIPITATION
    ): ConditionDecision {
        val upcoming = precipitationReason == ConditionReason.UPCOMING_HOUR_PRECIPITATION
        val code = hourly.weatherCode.getOrNull(index)
        val atStart = nativeAt(hourly, index)
        val atEnd = if (upcoming) nativeAt(hourly, precipitationIndex) else null
        val precipitation = precipitationIndex?.let { hourly.precipitation.getOrNull(it) }
        val validPrecipitation = precipitation?.takeIf { it.isFinite() && it in 0.0..1000.0 }
        val occurrenceProbability = precipitationIndex?.let { hourly.precipitationProbability.getOrNull(it) }?.takeIf { it in 0..100 }
        // Wet code at end is authoritative for the slot. If absent, a dry
        // start code is usable unless same-model slot rainfall clearly disagrees.
        val wetEvidence = validPrecipitation != null && validPrecipitation > PrecipitationThresholds.HOURLY_OCCURRENCE_MM &&
            (occurrenceProbability == null || occurrenceProbability >= 50)
        val native = if (!upcoming) atStart else when {
            atEnd?.isWet() == true -> atEnd
            atStart?.isWet() == false && !wetEvidence -> atStart
            else -> null
        }
        if (native != null) {
            val cloud = hourly.effectiveCloudCover(index)
            val veil = if (native == WeatherCondition.OVERCAST || native == WeatherCondition.PARTLY_CLOUDY) {
                val next = if (upcoming) precipitationIndex else HourlySampling.nextHourIndex(hourly, index)
                SolarSkyInterpretation.isVeiledSky(cloud, hourly.cloudCoverLow.getOrNull(index),
                    hourly.cloudCoverMid.getOrNull(index), hourly.cloudCoverHigh.getOrNull(index),
                    next?.let { hourly.sunshineDuration.getOrNull(it) }, next?.let { hourly.directNormalIrradiance.getOrNull(it) })
            } else false
            val wetConflict = native.isWet() && validPrecipitation == 0.0 &&
                occurrenceProbability != null && occurrenceProbability <= 10
            val possibleWet = upcoming && !native.isWet() && validPrecipitation != null && validPrecipitation > 0.0
            val resolved = SolarSkyInterpretation.refine(native, veil) ?: native
            val alternatives = when {
                wetConflict -> listOfNotNull(cloud?.let { WeatherCondition.fromCloudCover(it.toDouble()) })
                possibleWet -> if (hourly.temperature2m.getOrNull(index)?.let { it.isFinite() && it > 2.0 } == true)
                    listOf(WeatherCondition.RAIN) else listOf(WeatherCondition.RAIN, WeatherCondition.SNOW)
                else -> emptyList()
            }
            return ConditionDecision(resolved,
                if (wetConflict || veil) ConditionStatus.ESTIMATED else ConditionStatus.RELIABLE,
                ConditionOrigin.HOURLY_WMO, coverage = 1.0, alternatives = alternatives,
                reasons = when {
                    wetConflict -> setOf(ConditionReason.WMO_PRECIPITATION_DISAGREEMENT)
                    possibleWet -> setOf(ConditionReason.POSSIBLE_PRECIPITATION)
                    else -> emptySet()
                })
        }
        val reasons = mutableSetOf<ConditionReason>()
        if (code != null && atStart == null) reasons += ConditionReason.INVALID_WMO
        if (precipitation != null && (!precipitation.isFinite() || precipitation < 0.0 || precipitation > 1000.0)) {
            reasons += ConditionReason.INVALID_PHYSICAL_VALUE
        }
        // An amount exceeding 0.1 mm can represent one possible scenario, not
        // necessarily the dominant outcome when a native P(rain) is below 50%.
        // In that case skip the derived wet icon and use independent sky evidence
        // if available. A native WMO code above always takes precedence.
        val wetScenarioIsDominant = occurrenceProbability == null || occurrenceProbability >= 50
        if (validPrecipitation != null && validPrecipitation > PrecipitationThresholds.HOURLY_OCCURRENCE_MM && wetScenarioIsDominant) {
            // Near freezing, 2m temperature alone cannot establish the precipitation phase.
            // For warm air, a liquid classification is an explicitly marked estimate.
            // At/below +2C return an ambiguous result rather than falsely asserting snow.
            val temperature = hourly.temperature2m.getOrNull(index)?.takeIf(Double::isFinite)
            // Amount alone cannot distinguish drizzle, stratiform rain and showers.
            val estimatedLiquid = WeatherCondition.RAIN
            reasons += precipitationReason
            if (temperature == null || temperature <= 2.0) {
                return ConditionDecision(null, ConditionStatus.AMBIGUOUS,
                    ConditionOrigin.SAME_MODEL_VARIABLES, coverage = 1.0,
                    alternatives = listOf(estimatedLiquid, WeatherCondition.SNOW),
                    reasons = reasons + ConditionReason.PRECIPITATION_PHASE_UNCERTAIN)
            }
            return ConditionDecision(estimatedLiquid, ConditionStatus.ESTIMATED,
                ConditionOrigin.SAME_MODEL_VARIABLES, coverage = 1.0, reasons = reasons)
        }

        val possibleWet = validPrecipitation != null && validPrecipitation > 0.0 &&
            (validPrecipitation <= PrecipitationThresholds.HOURLY_OCCURRENCE_MM || !wetScenarioIsDominant)
        val possibleAlternatives = if (possibleWet) {
            val temperature = hourly.temperature2m.getOrNull(index)?.takeIf(Double::isFinite)
            if (temperature != null && temperature > 2.0) listOf(WeatherCondition.RAIN)
            else listOf(WeatherCondition.RAIN, WeatherCondition.SNOW)
        } else emptyList()
        if (possibleWet) reasons += ConditionReason.POSSIBLE_PRECIPITATION

        // The total is authoritative; if absent, all 3 layers are needed for the
        // legacy estimate. With fewer layers, infer a sky *class* only if every
        // physically admissible total yields exactly the same class.
        val cloud = hourly.effectiveCloudCover(index)
        val sky = if (cloud != null) WeatherCondition.fromCloudCover(cloud.toDouble()) else {
            val layers = listOf(hourly.cloudCoverLow.getOrNull(index),
                hourly.cloudCoverMid.getOrNull(index), hourly.cloudCoverHigh.getOrNull(index))
            val valid = layers.mapNotNull { it?.takeIf { n -> n in 0..100 } }
            if (valid.isNotEmpty()) {
                reasons += ConditionReason.PARTIAL_CLOUD_LAYERS
                val lower = valid.maxOrNull() ?: 0
                // Unknown layers could cover the entire sky; no optimistic fill.
                val upper = if (valid.size < 3) 100 else min(100, valid.sum())
                WeatherCondition.fromCloudCover(lower.toDouble())
                    .takeIf { it == WeatherCondition.fromCloudCover(upper.toDouble()) }
            } else null
        }
        val slotSky = sky ?: atEnd?.takeUnless { it.isWet() }
        if (slotSky != null) {
            val next = hourly.indexOfTimestamp(hourly.timestamps[index].plusSeconds(HOUR_SECONDS))
            val veiled = SolarSkyInterpretation.isVeiledSky(
                cloud, hourly.cloudCoverLow.getOrNull(index), hourly.cloudCoverMid.getOrNull(index),
                hourly.cloudCoverHigh.getOrNull(index), hourly.sunshineDuration.getOrNull(next),
                hourly.directNormalIrradiance.getOrNull(next)
            )
            val fog = possibleFog(hourly, index)
            return ConditionDecision(SolarSkyInterpretation.refine(slotSky, veiled),
                ConditionStatus.ESTIMATED, ConditionOrigin.SAME_MODEL_VARIABLES,
                coverage = 1.0, reasons = reasons + if (fog) setOf(ConditionReason.POSSIBLE_FOG) else emptySet(),
                alternatives = possibleAlternatives + if (fog) listOf(WeatherCondition.FOG) else emptyList())
        }
        val fog = possibleFog(hourly, index)
        if (possibleWet || fog) return ConditionDecision(null, ConditionStatus.AMBIGUOUS,
            ConditionOrigin.SAME_MODEL_VARIABLES, coverage = 1.0,
            alternatives = possibleAlternatives + if (fog) listOf(WeatherCondition.FOG) else emptyList(),
            reasons = reasons + if (fog) setOf(ConditionReason.POSSIBLE_FOG) else emptySet(),
            precipitationEvidence = if (possibleWet) PrecipitationEvidence.UNCERTAIN else PrecipitationEvidence.UNKNOWN)
        return missing(reasons + ConditionReason.MISSING_DATA)
    }

    /** Saturation + weak wind + persistence supports possible fog, not visibility <1 km. */
    private fun possibleFog(hourly: HourlyForecast, index: Int): Boolean {
        fun saturated(i: Int): Boolean {
            val t = hourly.temperature2m.getOrNull(i) ?: return false
            val dew = hourly.dewPoint2m.getOrNull(i) ?: return false
            val rh = hourly.relativeHumidity2m.getOrNull(i) ?: return false
            val wind = hourly.windSpeed10m.getOrNull(i) ?: return false
            return t.isFinite() && dew.isFinite() && t - dew in -0.2..1.0 && rh in 95..100 && wind in 0.0..12.0
        }
        if (!saturated(index)) return false
        val time = hourly.timestamps[index]
        return saturated(hourly.indexOfTimestamp(time.minusSeconds(HOUR_SECONDS))) ||
            saturated(hourly.indexOfTimestamp(time.plusSeconds(HOUR_SECONDS)))
    }

    fun period(
        series: ForecastSeries,
        date: LocalDate,
        zone: ZoneId,
        period: DailyConditionPeriod = DailyConditionPeriod.FULL_DAY,
        solarWindow: ForecastSolarWindow? = null,
        nextSolarWindow: ForecastSolarWindow? = null,
        hourlyDecision: ((Int) -> ConditionDecision)? = null
    ): ConditionDecision {
        val daily = series.daily
        val dailyIndex = daily.indexOfDate(date)
        val window = solarWindow ?: dailyIndex.takeIf { it >= 0 }?.let {
            ForecastSolarWindow(daily.sunrise.getOrNull(it), daily.sunset.getOrNull(it))
        }
        val nextIndex = daily.indexOfDate(date.plusDays(1))
        val following = nextSolarWindow ?: nextIndex.takeIf { it >= 0 }?.let {
            ForecastSolarWindow(daily.sunrise.getOrNull(it), daily.sunset.getOrNull(it))
        }
        val start = when (period) {
            DailyConditionPeriod.FULL_DAY -> date.atStartOfDay(zone).toInstant()
            DailyConditionPeriod.DAY -> window?.takeIf { it.isValid }?.sunrise
            DailyConditionPeriod.NIGHT -> window?.takeIf { it.isValid }?.sunset
        } ?: return missing(setOf(ConditionReason.MISSING_SOLAR_WINDOW))
        val end = when (period) {
            DailyConditionPeriod.FULL_DAY -> date.plusDays(1).atStartOfDay(zone).toInstant()
            DailyConditionPeriod.DAY -> window?.sunset
            DailyConditionPeriod.NIGHT -> following?.takeIf { it.isValid }?.sunrise
        } ?: return missing(setOf(if (period == DailyConditionPeriod.NIGHT)
            ConditionReason.MISSING_FOLLOWING_SUNRISE else ConditionReason.MISSING_SOLAR_WINDOW))
        if (end <= start) return missing(setOf(ConditionReason.MISSING_SOLAR_WINDOW))
        val decision = periodBetween(series, start, end, dailyIndex, period == DailyConditionPeriod.FULL_DAY, hourlyDecision)
        // Daily PoP is a separate event; day/night totals cannot be inferred
        // from the daily amount. Retain the actual full civil-day sum only.
        return decision.copy(amountEvidence = if (period == DailyConditionPeriod.FULL_DAY)
            precipitationAmountEvidence(daily.precipitationSum.getOrNull(dailyIndex)) else PrecipitationAmountEvidence.UNKNOWN).inZone(zone)
    }

    /** For deterministic fixture testing, independent of sunrise/sunset lookup. */
    internal fun periodBetween(
        series: ForecastSeries, start: Instant, end: Instant,
        dailyIndex: Int = -1, allowDailyMaximum: Boolean = false,
        hourlyDecision: ((Int) -> ConditionDecision)? = null
    ): ConditionDecision {
        if (end <= start) return missing()
        return classifyPeriodBetween(series, start, end, dailyIndex, allowDailyMaximum, hourlyDecision)
            .copy(timeWindow = ConditionTimeWindow(start, end))
    }

    private fun classifyPeriodBetween(
        series: ForecastSeries, start: Instant, end: Instant,
        dailyIndex: Int, allowDailyMaximum: Boolean,
        hourlyDecision: ((Int) -> ConditionDecision)?
    ): ConditionDecision {
        val duration = Duration.between(start, end).seconds
        if (duration <= 0) return missing()
        // Wet WMO/accumulation at H describes [H-1h,H); dry sky/fog is
        // instantaneous at H. For period totals use aligned upcoming slots.
        val byInstant = linkedMapOf<Instant, ConditionDecision>()
        // Only timestamps within one hour of the period can contribute either
        // kind of evidence. Keep the exact overlap check and original row order.
        val firstCandidate = start.coerceAtLeast(Instant.MIN.plusSeconds(HOUR_SECONDS)).minusSeconds(HOUR_SECONDS)
        val lastCandidate = end.coerceAtMost(Instant.MAX.minusSeconds(HOUR_SECONDS)).plusSeconds(HOUR_SECONDS)
        fun priority(decision: ConditionDecision): Int = when {
            decision.precipitationEvidence == PrecipitationEvidence.WET && decision.condition == null -> 3
            decision.condition == null -> 0
            decision.origin == ConditionOrigin.HOURLY_WMO && decision.condition.isWet() -> 4
            decision.origin == ConditionOrigin.HOURLY_WMO -> 3
            else -> 2
        }
        fun offer(decision: ConditionDecision) {
            val window = decision.timeWindow ?: return
            if (!window.endExclusive.isAfter(start) || !window.start.isBefore(end)) return
            val previous = byInstant[window.start]
            if (previous == null || priority(decision) > priority(previous)) byInstant[window.start] = decision
        }
        val hourly = series.hourly
        hourly.forEachTimestampInRange(firstCandidate, lastCandidate, includeEnd = true) { index, timestamp ->
            offer(hourlyDecision?.invoke(index) ?: upcomingHour(hourly, index))
            // A sparse cache can still contain wet evidence at the END of a slot
            // even when its start row is missing. Also retain native duplicate rows.
            if ((nativeAt(hourly, index)?.isWet() == true ||
                    hourly.precipitation.getOrNull(index)?.let { it.isFinite() && it > 0.1 } == true) &&
                (hourly.indexOfTimestamp(timestamp.minusSeconds(HOUR_SECONDS)) < 0 ||
                    hourly.indexOfTimestamp(timestamp) != index)) {
                val raw = hourly(hourly, index)
                if (raw.timeWindow?.kind == ConditionWindowKind.HOURLY_PRECEDING) offer(raw)
            }
        }
        val evidence = byInstant.values.filter { (it.condition != null || it.precipitationEvidence == PrecipitationEvidence.WET || it.precipitationEvidence == PrecipitationEvidence.UNCERTAIN) && it.timeWindow != null }
        val boundaries = (listOf(start, end) + evidence.flatMap { decision ->
            val window = requireNotNull(decision.timeWindow)
            listOf(maxOf(start, window.start), minOf(end, window.endExclusive))
        }).filter { !it.isBefore(start) && !it.isAfter(end) }.distinct().sorted()
        val counts = mutableMapOf<WeatherCondition, Long>()
        val reliableNativeCounts = mutableMapOf<WeatherCondition, Long>()
        val skyCounts = mutableMapOf<WeatherCondition, Long>()
        val coveredRanges = mutableListOf<Pair<Instant, Instant>>()
        var hasDerived = false
        val minority = linkedSetOf<WeatherCondition>()
        var hasUncertain = false
        var unknownPhaseSeconds = 0L
        var uncertainOccurrenceSeconds = 0L
        val hourlyReasons = mutableSetOf<ConditionReason>()
        boundaries.zipWithNext().forEach { (sliceStart, sliceEnd) ->
            val seconds = Duration.between(sliceStart, sliceEnd).seconds
            if (seconds <= 0L) return@forEach
            val selected = evidence.asSequence().filter { decision ->
                val window = requireNotNull(decision.timeWindow)
                !window.start.isAfter(sliceStart) && !window.endExclusive.isBefore(sliceEnd)
            }.maxWithOrNull(compareBy<ConditionDecision> {
                if (it.origin == ConditionOrigin.HOURLY_WMO) 2 else 1
            }.thenBy { if (it.status == ConditionStatus.RELIABLE) 1 else 0 }) ?: return@forEach
            val condition = selected.condition
            selected.skyCondition?.let { sky -> skyCounts[sky] = (skyCounts[sky] ?: 0L) + seconds }
            if (selected.precipitationEvidence == PrecipitationEvidence.UNCERTAIN) {
                uncertainOccurrenceSeconds += seconds
                condition?.let { minority += it }
            } else if (condition == null) unknownPhaseSeconds += seconds else {
                counts[condition] = (counts[condition] ?: 0L) + seconds
                if (selected.origin == ConditionOrigin.HOURLY_WMO && selected.status == ConditionStatus.RELIABLE) {
                    reliableNativeCounts[condition] = (reliableNativeCounts[condition] ?: 0L) + seconds
                }
            }
            selected.reasons.forEach { reason ->
                if (reason == ConditionReason.PRECIPITATION_PHASE_UNCERTAIN ||
                    reason == ConditionReason.WMO_PRECIPITATION_DISAGREEMENT || reason == ConditionReason.POSSIBLE_FOG ||
                    reason == ConditionReason.POSSIBLE_PRECIPITATION) hourlyReasons += reason
            }
            coveredRanges += sliceStart to sliceEnd
            if (selected.origin != ConditionOrigin.HOURLY_WMO) hasDerived = true
            if (selected.status != ConditionStatus.RELIABLE) hasUncertain = true
            minority += selected.alternatives
        }
        val covered = (counts.values.sum() + unknownPhaseSeconds + uncertainOccurrenceSeconds).coerceAtMost(duration)
        val coverage = covered.toDouble() / duration
        val independentSky = if (skyCounts.values.sum() >= MIN_COVERAGE * duration)
            WeatherConditionConsensus.resolveDurations(skyCounts) else null
        fun finish(decision: ConditionDecision) = decision.copy(skyCondition = independentSky)
        val risk = counts.keys.filter { !it.isSky }.maxByOrNull { it.severityRank }
        val reasons = hourlyReasons
        if (covered < duration) reasons += ConditionReason.PARTIAL_PERIOD
        val origin = if (hasDerived) ConditionOrigin.SAME_MODEL_VARIABLES else ConditionOrigin.HOURLY_DOMINANT
        // A leaf that occupies >half the complete period wins regardless of *any*
        // unknown hours, gaps or contradictory daily maximum.
        val certain = counts.entries.firstOrNull { it.value.toDouble() > duration / 2.0 + EPS }?.key
        val nativeMajority = certain != null && (reliableNativeCounts[certain] ?: 0L) > duration / 2.0
        if (certain != null) return finish(ConditionDecision(certain,
            when {
                covered < duration -> ConditionStatus.INCOMPLETE
                !nativeMajority && (hasDerived || hasUncertain) -> ConditionStatus.ESTIMATED
                else -> ConditionStatus.RELIABLE
            },
            if (nativeMajority) ConditionOrigin.HOURLY_DOMINANT else origin, coverage, reasons = reasons + ConditionReason.IRREVERSIBLE_MAJORITY,
            alternatives = (counts.keys + minority).filter { it != certain },
            notablePhenomenon = risk))

        // Slices are already visited in ascending boundary order.
        val ranges = coveredRanges
        val maxGapSeconds = (listOf(start to (ranges.firstOrNull()?.first ?: end)) +
            ranges.zipWithNext().map { (a,b) -> a.second to b.first } +
            listOf((ranges.lastOrNull()?.second ?: start) to end))
            .maxOfOrNull { (a,b) -> max(0L, Duration.between(a,b).seconds) } ?: duration
        val edgesRepresented = ranges.firstOrNull()?.first?.let { Duration.between(start, it).seconds <= 7200L } == true &&
            ranges.lastOrNull()?.second?.let { Duration.between(it, end).seconds <= 7200L } == true
        val representative = coverage >= MIN_COVERAGE && edgesRepresented && maxGapSeconds <= 10800L
        if (representative) {
            // Use exact physical seconds at every level of the hierarchy.
            val drySeconds = counts.filterKeys { it.isSky || it == WeatherCondition.FOG }.values.sum()
            val wetSeconds = covered - drySeconds - uncertainOccurrenceSeconds
            if (uncertainOccurrenceSeconds > 0L && kotlin.math.abs(wetSeconds-drySeconds) <= uncertainOccurrenceSeconds) {
                return finish(ConditionDecision(null, ConditionStatus.AMBIGUOUS, origin, coverage,
                    alternatives = (counts.keys + minority).toList(), reasons = reasons + ConditionReason.NO_DOMINANT_CONDITION,
                    notablePhenomenon = risk, precipitationEvidence = PrecipitationEvidence.UNCERTAIN))
            }
            if (unknownPhaseSeconds > 0L && wetSeconds >= drySeconds) {
                val knownWet = counts.entries.firstOrNull { (condition, seconds) ->
                    condition.isWet() && seconds > (wetSeconds + uncertainOccurrenceSeconds) / 2.0
                }?.key?.takeIf { wetSeconds > drySeconds }
                return finish(ConditionDecision(knownWet, if (knownWet == null) ConditionStatus.AMBIGUOUS
                    else if (covered < duration) ConditionStatus.INCOMPLETE else ConditionStatus.ESTIMATED,
                    origin, coverage, alternatives = (counts.keys + minority).filter { it != knownWet },
                    reasons = reasons + if (knownWet == null) ConditionReason.NO_DOMINANT_CONDITION else ConditionReason.REPRESENTATIVE_SAMPLES,
                    notablePhenomenon = risk,
                    precipitationEvidence = if (wetSeconds > drySeconds) PrecipitationEvidence.WET else PrecipitationEvidence.UNCERTAIN))
            }
            if (kotlin.math.abs(drySeconds - wetSeconds) > 0L) {
                val proposed = WeatherConditionConsensus.resolveDurations(counts)
                if (proposed != null) return finish(ConditionDecision(proposed,
                    when {
                        covered < duration -> ConditionStatus.INCOMPLETE
                        hasDerived || hasUncertain -> ConditionStatus.ESTIMATED
                        else -> ConditionStatus.RELIABLE
                    },
                    origin, coverage, reasons = reasons + ConditionReason.REPRESENTATIVE_SAMPLES,
                    alternatives = (counts.keys + minority).filter { it != proposed },
                    notablePhenomenon = risk))
            }
            return finish(ConditionDecision(null, ConditionStatus.AMBIGUOUS, origin, coverage,
                alternatives = (counts.entries.sortedByDescending { it.value }.map { it.key } + minority).distinct().take(3),
                reasons = reasons + ConditionReason.NO_DOMINANT_CONDITION,
                notablePhenomenon = risk,
                precipitationEvidence = when {
                    wetSeconds > drySeconds -> PrecipitationEvidence.WET
                    drySeconds > wetSeconds -> PrecipitationEvidence.DRY
                    else -> PrecipitationEvidence.UNCERTAIN
                }))
        }
        // A dry/wet family may already dominate, but no sub-type is proven.
        // Never replace this by a *daily severe maximum* of the opposite family.
        val drySeconds = counts.filterKeys { it.isSky || it == WeatherCondition.FOG }.values.sum()
        val wetSeconds = covered - drySeconds - uncertainOccurrenceSeconds
        if (max(drySeconds, wetSeconds).toDouble() > duration / 2.0 + EPS) {
            return finish(ConditionDecision(null, ConditionStatus.INCOMPLETE, origin, coverage,
                alternatives = (counts.entries.sortedByDescending { it.value }.map { it.key } + minority).distinct().take(3),
                reasons = reasons + ConditionReason.NO_DOMINANT_CONDITION, notablePhenomenon = risk,
                precipitationEvidence = if (wetSeconds > drySeconds) PrecipitationEvidence.WET else PrecipitationEvidence.DRY))
        }
        if (unknownPhaseSeconds > 0L || uncertainOccurrenceSeconds > 0L) return finish(ConditionDecision(null, ConditionStatus.INCOMPLETE, origin, coverage,
            alternatives = (counts.keys + minority).toList(), reasons = reasons + ConditionReason.PARTIAL_PERIOD,
            notablePhenomenon = risk, precipitationEvidence = PrecipitationEvidence.UNKNOWN))
        val fallback = if (allowDailyMaximum) WeatherCondition.fromWmoCode(
            dailyIndex.takeIf { it >= 0 }?.let { series.daily.weatherCode.getOrNull(it) }
        )?.takeUnless { it == WeatherCondition.UNKNOWN } else null
        if (fallback != null) return finish(ConditionDecision(fallback, ConditionStatus.ESTIMATED,
            ConditionOrigin.DAILY_WMO_MAXIMUM, coverage,
            reasons = reasons + ConditionReason.DAILY_WMO_IS_MAXIMUM,
            notablePhenomenon = risk ?: fallback))
        return finish(ConditionDecision(null,
            if (covered > 0L) ConditionStatus.INCOMPLETE else ConditionStatus.UNAVAILABLE,
            ConditionOrigin.NONE, coverage, reasons = reasons + ConditionReason.MISSING_DATA,
            notablePhenomenon = risk))
    }

    private fun missing(reasons: Set<ConditionReason> = setOf(ConditionReason.MISSING_DATA)) =
        ConditionDecision(null, ConditionStatus.UNAVAILABLE, ConditionOrigin.NONE, reasons = reasons)
}
