package com.meteocompare.app.domain.usecase

import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.core.util.meanWindDirection
import com.meteocompare.app.domain.util.dailyAtmosphericMetrics
import com.meteocompare.app.domain.util.dailyMoisture
import com.meteocompare.app.domain.util.forecastDailyWindDirection
import com.meteocompare.app.domain.model.UvForecast
import com.meteocompare.app.domain.model.validUvIndexOrNull
import com.meteocompare.app.domain.util.forecastSolarWindow
import com.meteocompare.app.domain.util.HourlySampling
import com.meteocompare.app.domain.util.ForecastSolarWindow
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.PrecipitationConfidence
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.pow
import kotlin.math.ln
import kotlin.math.roundToInt

/** A common *calendar date* is evaluated in each locality’s own timezone. */
data class LocalityDayMetrics(
    val date: LocalDate,
    val minC: Double?,
    val maxC: Double?,
    val precipitationMm: Double?,
    /** Consensus-estimated daily chance of rain, not a calibrated observed frequency. */
    val rainProbabilityPercent: Int?,
    /** Median of model daily cloud-cover means, evaluated in the locality timezone. */
    val cloudCoverPercent: Int?,
    val maxWindKmh: Double?,
    /** Cloud-adjusted *estimate* of clear-sky-equivalent hours, NOT measured sunshine. */
    val estimatedSunHours: Double?,
    /** Model convergence (not forecast accuracy or rain probability). */
    val agreementPercent: Int?,
    val modelCount: Int,
    val uvMax: Double? = null,
    val windDirectionDeg: Int? = null,
    val apparentMinC: Double? = null,
    val apparentMaxC: Double? = null,
    val pressureHpa: Double? = null,
    val humidityPercent: Int? = null,
    val dewPointC: Double? = null
)

/**
 * Uses the same robust daily consensus as the detail screen; no averaging of
 * independent model families is performed here for temperature/wind/rain.
 */
fun buildLocalityDayMetrics(
    forecast: CityForecast,
    date: LocalDate,
    calculator: ConfidenceCalculator,
    uv: UvForecast? = null
): LocalityDayMetrics? {
    if (forecast.seriesByModel.values.none { date in it.daily.dates }) return null
    val daily = calculator.dayConfidence(forecast, date)
    val zone = resolveZoneOrUtc(forecast.city.timezone)
    val atmospheric = forecast.seriesByModel.values.map { it.dailyAtmosphericMetrics(date, zone) }
    val apparentMin = medianAvailable(atmospheric.mapNotNull { it.apparentMinC })
    val apparentMax = medianAvailable(atmospheric.mapNotNull { it.apparentMaxC })
    val pressure = medianAvailable(atmospheric.mapNotNull { it.meanPressureHpa })
    val moisture = forecast.seriesByModel.values.map { it.dailyMoisture(date, zone) }
    val humidity = medianAvailable(moisture.mapNotNull { it.humidityPercent })?.roundToInt()
    val dewPoint = medianAvailable(moisture.mapNotNull { it.dewPointC })
    val precipitation = daily.precipitation
    val centralRain = when (precipitation) {
        null -> null
        else -> precipitation.meta.centralAmountMm ?: when (precipitation) {
            is PrecipitationConfidence.NoRain -> 0.0
            is PrecipitationConfidence.Rain -> precipitation.meanMm
            is PrecipitationConfidence.Divided -> precipitation.rainMeanMm
        }
    }?.takeIf { it.isFinite() && it >= 0.0 }
    val count = listOfNotNull(
        daily.tempMin?.modelCount,
        daily.tempMax?.modelCount,
        daily.windMax?.modelCount,
        precipitation?.modelCount
    ).maxOrNull() ?: 0
    return LocalityDayMetrics(
        date = date,
        minC = daily.tempMin?.centralValue?.takeIf(Double::isFinite),
        maxC = daily.tempMax?.centralValue?.takeIf(Double::isFinite),
        precipitationMm = centralRain,
        rainProbabilityPercent = precipitation?.meta?.probabilityPercent?.takeIf { it in 0..100 },
        cloudCoverPercent = localityDailyCloudCoverPercent(forecast, date),
        maxWindKmh = daily.windMax?.centralValue?.takeIf(Double::isFinite),
        estimatedSunHours = estimatedSunshineHours(forecast, date),
        agreementPercent = daily.convergencePercent?.coerceIn(0, 100),
        modelCount = count,
        uvMax = uv?.maxOn(date)?.validUvIndexOrNull(),
        windDirectionDeg = forecastDailyWindDirection(forecast, date),
        apparentMinC = apparentMin,
        apparentMaxC = apparentMax,
        pressureHpa = pressure,
        humidityPercent = humidity,
        dewPointC = dewPoint
    )
}

/**
 * Median of the available per-model daily cloud-cover averages. Require at
 * least half of each locality's calendar day (23/24/25 hours around DST) so
 * a single hourly observation never stands in for a daily percentage.
 * Duplicate/invalid samples and models without this day are ignored.
 */
internal fun localityDailyCloudCoverPercent(forecast: CityForecast, date: LocalDate): Int? {
    val zone = resolveZoneOrUtc(forecast.city.timezone)
    val start = date.atStartOfDay(zone).toInstant()
    val end = date.plusDays(1).atStartOfDay(zone).toInstant()
    val dayHours = (end.epochSecond - start.epochSecond) / 3600.0
    if (dayHours <= 0.0) return null

    val means = forecast.seriesByModel.values.mapNotNull { series ->
        if (date !in series.daily.dates) return@mapNotNull null
        val seen = hashSetOf<Instant>()
        val valid = series.hourly.timestamps.mapIndexedNotNull { index, timestamp ->
            if (timestamp < start || timestamp >= end) return@mapIndexedNotNull null
            val clouds = series.hourly.cloudCover.getOrNull(index)?.takeIf { it in 0..100 }
                ?: return@mapIndexedNotNull null
            clouds.takeIf { seen.add(timestamp) }
        }
        if (valid.size < dayHours / 2.0) null else valid.average()
    }.sorted()
    if (means.isEmpty()) return null
    val middle = means.size / 2
    val median = if (means.size % 2 == 1) means[middle]
    else (means[middle - 1] + means[middle]) / 2.0
    return median.roundToInt().coerceIn(0, 100)
}

/** Median of independent model estimates avoids over-weighting a dense hourly grid. */
fun estimatedSunshineHours(forecast: CityForecast, date: LocalDate): Double? =
    estimatedSunshineDetails(forecast, date)?.hours

/** Methods actually used by the eligible model inputs, not the possible fallbacks. */
enum class SunshineSource { MODEL_DURATION, DIRECT_RADIATION, CLOUD_LAYERS, TOTAL_CLOUD }

/** Instantaneous cloud layers at the start of the hourly interval, never slot averages. */
data class SunshineCloudContext(val total: Int?, val low: Int?, val mid: Int?, val high: Int?)

data class SunshineEstimate(
    val hours: Double,
    val sources: Set<SunshineSource>,
    val extrapolated: Boolean = false,
    /** Evidence envelope, not a calibrated prediction interval. Native input is exact only as a model forecast. */
    val lowerHours: Double = hours,
    val upperHours: Double = hours,
    val familyCoverage: Double = 1.0,
    /** Range of family central estimates, distinct from physical evidence bounds. */
    val familyMinHours: Double? = null,
    val familyMaxHours: Double? = null,
    val dispersionFamilyCount: Int = 0,
    /** Central estimates already computed by the family aggregation, for presentation. */
    val familyHours: Map<ForecastConsensus.Group, Double> = emptyMap(),
    val modelCloudContext: Map<WeatherModel, SunshineCloudContext> = emptyMap()
)

fun estimatedSunshineDetails(forecast: CityForecast, date: LocalDate): SunshineEstimate? {
    val zone = resolveZoneOrUtc(forecast.city.timezone)
    val window = forecastSolarWindow(forecast, date)
    if (!window.isValid) return null
    val rise = requireNotNull(window.sunrise)
    val set = requireNotNull(window.sunset)
    if (set.epochSecond - rise.epochSecond !in 1L..86400L ||
        rise < date.atStartOfDay(zone).toInstant() || set > date.plusDays(1).atStartOfDay(zone).toInstant()) return null
    val geometry by lazy(LazyThreadSafetyMode.NONE) { SolarGeometry(forecast.city.latitude, forecast.city.longitude, date) }
    var hour = date.atStartOfDay(zone).toInstant()
    // Use the same local-clock grid as the hourly timeline, including DST and
    // non-integer UTC offsets. Never extrapolate missing daylight slots.
    while (hour.plusSeconds(3600) <= rise) hour = hour.plusSeconds(3600)
    var central = 0.0; var lower = 0.0; var upper = 0.0
    var coverage = 1.0
    val sources = linkedSetOf<SunshineSource>()
    val modelTotals = mutableMapOf<WeatherModel, Double>()
    val complete = forecast.seriesByModel.keys.toMutableSet()
    var count = 0
    while (hour < set) {
        val inputs = solarModelInputs(forecast, hour, window) { geometry }
        val slot = familySunshineMedian(inputs, forecast.conditionModelScope.solarAt(hour), includeFamilyHours = false) ?: return null
        central += slot.hours; lower += slot.lowerHours; upper += slot.upperHours
        coverage = minOf(coverage, slot.familyCoverage)
        sources += slot.sources
        complete.retainAll(inputs.map { it.first }.toSet())
        for ((model, estimate) in inputs) modelTotals[model] = (modelTotals[model] ?: 0.0) + estimate.hours
        count++
        hour = hour.plusSeconds(3600)
    }
    if (count == 0) return null
    val familyTotals = complete.groupBy(ForecastConsensus::groupFor).mapValues { (_, family) ->
        requireNotNull(medianAvailable(family.mapNotNull(modelTotals::get)))
    }
    return SunshineEstimate(central, sources, lowerHours = lower, upperHours = upper,
        familyCoverage = coverage, familyMinHours = familyTotals.values.takeIf { it.size >= 2 }?.minOrNull(),
        familyMaxHours = familyTotals.values.takeIf { it.size >= 2 }?.maxOrNull(), dispersionFamilyCount = familyTotals.size,
        familyHours = familyTotals)
}

/** A family is one vote, regardless of the number of related regional variants.
 * Require a strict majority of eligible families; missing evidence is not zero.
 */

/**
 * A forecast sunshine fraction (NOT observed irradiance or measured sunshine).
 * Evidence order: Open-Meteo's forecast sunshine_duration (DNI above 120 W/m²),
 * direct-normal radiation, cloud-layer transmissivity, total cloud fraction.
 * Each successive fallback is less physically informative. Missing fields are
 * never interpreted as zero. Cloud and mean radiation are proxies, not observed
 * minutes; no discontinuity based on cloud-cover percentage is applied.
 */
internal fun estimatedSunFraction(
    totalCloud: Int?, lowCloud: Int? = null, midCloud: Int? = null,
    highCloud: Int? = null, sunshineSeconds: Double? = null,
    directNormalWm2: Double? = null
): Double? = sunshineFractionWithSource(totalCloud, lowCloud, midCloud, highCloud,
    sunshineSeconds, directNormalWm2)?.fraction

private data class SunshineFraction(val fraction: Double, val source: SunshineSource,
    val lower: Double = fraction, val upper: Double = fraction)

/** Clear-sky *prior*, not a hard physical bound. NOAA day declination/equation
 * of time, Kasten-Young relative air mass, simple Beer-Lambert attenuation.
 * Atmospheric optical depth 0.18 is deliberately a documented uncalibrated
 * prior; DNI bounds remain independent of it. No network or new weather field. */
internal class SolarGeometry(latitude: Double, private val longitude: Double, date: LocalDate) {
    private val gamma = 2 * PI * (date.dayOfYear - 1) / 365.0
    private val declination = 0.006918 - 0.399912*cos(gamma) + 0.070257*sin(gamma) -
        0.006758*cos(2*gamma) + 0.000907*sin(2*gamma) - 0.002697*cos(3*gamma) + 0.00148*sin(3*gamma)
    private val equation = 229.18*(0.000075+0.001868*cos(gamma)-0.032077*sin(gamma)-0.014615*cos(2*gamma)-0.040849*sin(2*gamma))
    private val valid = latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0
    private val latitudeRad = Math.toRadians(latitude)
    private val a = sin(latitudeRad)*sin(declination)
    private val b = cos(latitudeRad)*cos(declination)
    private val extraterrestrial = 1361.0*(1.0+0.033*cos(gamma))
    private val cache = mutableMapOf<Long, SolarRadiationPrior?>()
    fun prior(instant: Instant): SolarRadiationPrior? {
        // Bounded by hourly midpoints of one day's forecast; shared across families.
        val key = instant.epochSecond
        if (cache.containsKey(key)) return cache[key]
        return compute(instant).also { cache[key] = it }
    }
    fun clearSkyDni(instant: Instant): Double? = prior(instant)?.dni
    private fun compute(instant: Instant): SolarRadiationPrior? {
        if (!valid) return null
        val minute = Math.floorMod(instant.epochSecond, 86400L)/60.0
        val hourAngle = Math.toRadians((minute + 4*longitude + equation)/4 - 180)
        val cosine = (a+b*cos(hourAngle)).coerceIn(-1.0,1.0)
        val zenith = Math.toDegrees(acos(cosine))
        if (zenith >= 90.0) return null
        val airMass = 1.0/(cosine + 0.50572*(96.07995-zenith).pow(-1.6364))
        return SolarRadiationPrior(extraterrestrial*exp(-0.18*airMass), airMass)
    }
}

/** Optical-depth scenarios are deliberately broad and uncalibrated. They are
 * only a central prior; the uncertainty envelope for cloud-only inputs stays
 * the entire daylight interval. No inferred optical depth is treated as data. */
internal class SolarRadiationPrior(val dni: Double, private val airMass: Double) {
    private val cloudSupport by lazy(LazyThreadSafetyMode.NONE) {
        val threshold = ln(dni / 120.0) / airMass
        DoubleArray(8) { mask ->
            // Representative low/middle/high optical depths, with a common
            // log-uniform uncertainty factor 0.1–10. Random overlap is a prior,
            // not a claim about actual cloud geometry or optical thickness.
            val depth = (if (mask and 1 != 0) 8.0 else 0.0) +
                (if (mask and 2 != 0) 4.0 else 0.0) + (if (mask and 4 != 0) 0.8 else 0.0)
            if (mask == 0) 1.0 else if (threshold <= 0.0) 0.0
            else (ln(threshold / (depth * 0.1)) / ln(100.0)).coerceIn(0.0,1.0)
        }
    }
    fun layerFraction(total: Int?, low: Int, mid: Int, high: Int): Double? {
        // Close to the horizon the simplified atmosphere is too uncertain;
        // do not let it veto sunshine in an otherwise valid daylight window.
        if (dni <= 120.0) return null
        val l = low / 100.0; val m = mid / 100.0; val h = high / 100.0
        val clear = (1-l)*(1-m)*(1-h)
        var cloudySupport = 0.0
        for (mask in 1..7) {
            val weight = (if (mask and 1 != 0) l else 1-l) *
                (if (mask and 2 != 0) m else 1-m) * (if (mask and 4 != 0) h else 1-h)
            cloudySupport += weight*cloudSupport[mask]
        }
        val cloud = total?.takeIf { it in 0..100 }?.div(100.0) ?: (1-clear)
        if (1-clear < 1e-12) return 1-cloud
        // The measured/model total cover is authoritative about amount, not opacity.
        return (1-cloud + cloud*cloudySupport/(1-clear)).coerceIn(0.0,1.0)
    }
}

/** A family has one vote; the denominator includes failed or missing families. */
private fun familySunshineMedian(
    inputs: List<Pair<com.meteocompare.app.domain.model.WeatherModel, SunshineEstimate>>,
    eligible: Collection<com.meteocompare.app.domain.model.WeatherModel>, includeFamilyHours: Boolean = true): SunshineEstimate? {
    val groups = inputs.groupBy { ForecastConsensus.groupFor(it.first) }
    val eligibleCount = (eligible + inputs.map { it.first }).map(ForecastConsensus::groupFor).distinct().size
    if (groups.isEmpty() || groups.size * 2 <= eligibleCount) return null
    fun central(group: List<Pair<WeatherModel, SunshineEstimate>>): Double =
        requireNotNull(medianAvailable(group.map { it.second.hours }))
    val familyHours = if (includeFamilyHours) groups.mapValues { (_, group) -> central(group) } else emptyMap()
    val familyValues = if (includeFamilyHours) familyHours.values else groups.values.map(::central)
    val median = medianAvailable(familyValues) ?: return null
    val coverage = groups.size.toDouble()/eligibleCount
    // Envelope of family medians reflects disagreement, not statistical confidence.
    val lower = groups.values.minOf { group -> medianAvailable(group.map { it.second.lowerHours })!! }
    val upper = groups.values.maxOf { group -> medianAvailable(group.map { it.second.upperHours })!! }
    return SunshineEstimate(median, inputs.flatMap { it.second.sources }.toSet(),
        lowerHours = minOf(lower, median), upperHours = maxOf(upper, median), familyCoverage = coverage,
        familyMinHours = familyValues.takeIf { it.size >= 2 }?.minOrNull(),
        familyMaxHours = familyValues.takeIf { it.size >= 2 }?.maxOrNull(), dispersionFamilyCount = familyValues.size,
        familyHours = familyHours)
}

private fun needsSolarPrior(native: Double?, dni: Double?, low: Int?, mid: Int?, high: Int?): Boolean =
    native?.let { it.isFinite() && it in 0.0..3600.0 } != true &&
        (dni?.let { it.isFinite() && it in 0.0..1500.0 } == true ||
            (low != null && low in 0..100 && mid != null && mid in 0..100 && high != null && high in 0..100))

private fun sunshineFractionWithSource(
    totalCloud: Int?, lowCloud: Int?, midCloud: Int?, highCloud: Int?,
    sunshineSeconds: Double?, directNormalWm2: Double?, daylightFraction: Double = 1.0,
    solarPrior: SolarRadiationPrior? = null
): SunshineFraction? {
    val seconds = sunshineSeconds?.takeIf { it.isFinite() && it in 0.0..3600.0 }
    if (seconds != null) return SunshineFraction(seconds / 3600.0, SunshineSource.MODEL_DURATION)

    val low = lowCloud?.takeIf { it in 0..100 }
    val mid = midCloud?.takeIf { it in 0..100 }
    val high = highCloud?.takeIf { it in 0..100 }
    val cloudPrior = if (low != null && mid != null && high != null) {
        // Optical prior, not a measured duration: layer transparency is unknown.
        val prior = solarPrior?.layerFraction(totalCloud, low, mid, high) ?:
            (1 - 0.95 * low / 100.0) * (1 - 0.80 * mid / 100.0) * (1 - 0.40 * high / 100.0)
        SunshineFraction(prior, SunshineSource.CLOUD_LAYERS, 0.0, 1.0)
    } else totalCloud?.takeIf { it in 0..100 }?.let {
        SunshineFraction((100 - it) / 100.0, SunshineSource.TOTAL_CLOUD, 0.0, 1.0)
    }
    val dni = directNormalWm2?.takeIf { it.isFinite() && it in 0.0..1500.0 }
    if (dni != null && daylightFraction > 0.0) {
        // Normalize the hourly mean to daylight. The mean constrains the
        // possible duration above 120 W/m² but does not identify it uniquely.
        val mean = dni / daylightFraction
        if (mean <= 1500.0) {
            val lower = ((mean - 120.0) / 1380.0).coerceIn(0.0, 1.0)
            val upper = (mean / 120.0).coerceIn(0.0, 1.0)
            // The same mean DNI can imply more sunshine when the sun is low.
            // Use geometry as a soft prior only, never as a cutoff or cap on native evidence.
            val relative = solarPrior?.dni?.takeIf { it.isFinite() && it > 120.0 }
                ?.let { (mean / it).coerceIn(0.0, 1.0) }
            val prior = if (relative != null) cloudPrior?.let { (it.fraction + relative)/2 } ?: relative
                else cloudPrior?.fraction ?: (lower + upper) / 2.0
            return SunshineFraction(prior.coerceIn(lower, upper), SunshineSource.DIRECT_RADIATION, lower, upper)
        }
    }
    return cloudPrior
}

/**
 * Cover the daylight interval using one unique hourly value per physical hour.
 * Cloud at timestamp t describes [t,t+1h), but Open-Meteo sunshine_duration
 * and DNI at t+1 describe the PRECEDING hour, so we explicitly align t+1.
 * Require complete daylight coverage: unknown hours are not extrapolated.
 */
fun estimateCloudAdjustedDaylight(
    sunrise: Instant,
    sunset: Instant,
    timestamps: List<Instant>,
    cloudCover: List<Int?>,
    cloudCoverLow: List<Int?> = emptyList(),
    cloudCoverMid: List<Int?> = emptyList(),
    cloudCoverHigh: List<Int?> = emptyList(),
    sunshineDuration: List<Double?> = emptyList(),
    directNormalIrradiance: List<Double?> = emptyList()
): Double? = estimateCloudAdjustedDaylightDetails(sunrise, sunset, timestamps, cloudCover,
    cloudCoverLow, cloudCoverMid, cloudCoverHigh, sunshineDuration, directNormalIrradiance)?.hours

internal fun estimateCloudAdjustedDaylightDetails(
    sunrise: Instant,
    sunset: Instant,
    timestamps: List<Instant>,
    cloudCover: List<Int?>,
    cloudCoverLow: List<Int?> = emptyList(),
    cloudCoverMid: List<Int?> = emptyList(),
    cloudCoverHigh: List<Int?> = emptyList(),
    sunshineDuration: List<Double?> = emptyList(),
    directNormalIrradiance: List<Double?> = emptyList(),
    orderedRandomAccess: Boolean = timestamps is java.util.RandomAccess &&
        (1 until timestamps.size).all { timestamps[it - 1] <= timestamps[it] },
    solarGeometry: SolarGeometry? = null
): SunshineEstimate? {
    if (sunset <= sunrise) return null
    val daylightSeconds = (sunset.epochSecond - sunrise.epochSecond).toDouble()
    if (daylightSeconds <= 0.0 || daylightSeconds > 24.0 * 3600.0) return null
    // Keep epoch-second clipping and first cloud / last exact H+1 semantics.
    val ordered = orderedRandomAccess &&
        (timestamps.isEmpty() || timestamps.last() <= Instant.MAX.minusSeconds(3600))
    fun firstAtSecond(second: Long): Int {
        var low = 0
        var high = timestamps.size
        while (low < high) {
            val mid = low + (high - low) / 2
            if (timestamps[mid].epochSecond < second) low = mid + 1 else high = mid
        }
        return low
    }
    fun lastExact(target: Instant): Int? {
        var low = 0
        var high = timestamps.size
        while (low < high) {
            val mid = low + (high - low) / 2
            if (timestamps[mid] <= target) low = mid + 1 else high = mid
        }
        return (low - 1).takeIf { it >= 0 && timestamps[it] == target }
    }
    val needsNext = sunshineDuration.isNotEmpty() || directNormalIrradiance.isNotEmpty()
    val indices = if (!ordered && needsNext) timestamps.withIndex().associate { it.value to it.index } else null
    val range = if (ordered) firstAtSecond(sunrise.epochSecond - 3599) until firstAtSecond(sunset.epochSecond)
        else timestamps.indices.sortedBy { timestamps[it] }
    var cursor = sunrise.epochSecond
    var coveredSeconds = 0.0
    var sunnySeconds = 0.0
    var lowerSeconds = 0.0
    var upperSeconds = 0.0
    val sources = linkedSetOf<SunshineSource>()
    val seen = if (ordered) null else hashSetOf<Instant>()
    var previous: Instant? = null
    for (i in range) {
        val start = timestamps[i]
        if (ordered) {
            if (previous == start) continue
            previous = start
        } else if (seen?.add(start) == false) continue
        val end = start.plusSeconds(3600)
        val overlap = max(0L, minOf(end.epochSecond, sunset.epochSecond) -
            maxOf(start.epochSecond, sunrise.epochSecond)).toDouble()
        if (overlap <= 0.0) continue
        if (maxOf(start.epochSecond, sunrise.epochSecond) != cursor) return null
        val next = if (!needsNext) null else if (ordered) lastExact(end) else indices?.get(end)
        val native = next?.let { sunshineDuration.getOrNull(it) }
        val dni = next?.let { directNormalIrradiance.getOrNull(it) }
        val low = cloudCoverLow.getOrNull(i)
        val mid = cloudCoverMid.getOrNull(i)
        val high = cloudCoverHigh.getOrNull(i)
        val geometryNeeded = needsSolarPrior(native, dni, low, mid, high)
        val prior = if (geometryNeeded) solarGeometry?.prior(Instant.ofEpochSecond(
            maxOf(start.epochSecond, sunrise.epochSecond) + overlap.toLong()/2)) else null
        val fraction = sunshineFractionWithSource(cloudCover.getOrNull(i), low, mid, high,
            native, dni, overlap / 3600.0, prior) ?: continue
        cursor = minOf(end.epochSecond, sunset.epochSecond)
        coveredSeconds += overlap
        sunnySeconds += sunshineSecondsInDaylight(fraction, overlap)
        if (fraction.source == SunshineSource.MODEL_DURATION) {
            val nativeSeconds = sunshineSecondsInDaylight(fraction, overlap)
            lowerSeconds += nativeSeconds
            upperSeconds += nativeSeconds
        } else {
            lowerSeconds += fraction.lower * overlap
            upperSeconds += fraction.upper * overlap
        }
        sources += fraction.source
    }
    if (coveredSeconds != daylightSeconds) return null
    return SunshineEstimate((sunnySeconds / 3600.0).coerceIn(0.0, daylightSeconds / 3600.0), sources,
        lowerHours = lowerSeconds/3600.0, upperHours = upperSeconds/3600.0)
}

/** Native duration already accounts for darkness. Only a proxy is scaled. */
private fun sunshineSecondsInDaylight(value: SunshineFraction, overlapSeconds: Double): Double =
    if (value.source == SunshineSource.MODEL_DURATION) minOf(value.fraction * 3600.0, overlapSeconds)
    else value.fraction * overlapSeconds

/** One clock-hour segment [instant, instant + 1h), clipped to daylight. */
fun estimateHourlySunshineHours(
    instant: Instant,
    cloudCoverPercent: Int?,
    solarWindow: ForecastSolarWindow,
    lowCloudPercent: Int? = null,
    midCloudPercent: Int? = null,
    highCloudPercent: Int? = null,
    sunshineSeconds: Double? = null,
    directNormalWm2: Double? = null
): Double? {
    return hourlySunshineDetails(instant, cloudCoverPercent, solarWindow, lowCloudPercent, midCloudPercent,
        highCloudPercent, sunshineSeconds, directNormalWm2)?.hours
}

internal fun hourlySunshineDetails(instant: Instant, cloudCoverPercent: Int?, solarWindow: ForecastSolarWindow,
    lowCloudPercent: Int? = null, midCloudPercent: Int? = null, highCloudPercent: Int? = null,
    sunshineSeconds: Double? = null, directNormalWm2: Double? = null, solarGeometry: SolarGeometry? = null): SunshineEstimate? {
    if (!solarWindow.isValid) return null
    val start = maxOf(instant, requireNotNull(solarWindow.sunrise))
    val end = minOf(instant.plusSeconds(3600), requireNotNull(solarWindow.sunset))
    val overlap = maxOf(0L, end.epochSecond - start.epochSecond).toDouble()
    if (overlap == 0.0) return SunshineEstimate(0.0, emptySet())
    val clearSky = if (needsSolarPrior(sunshineSeconds, directNormalWm2, lowCloudPercent, midCloudPercent, highCloudPercent))
        solarGeometry?.prior(start.plusSeconds(overlap.toLong()/2)) else null
    val fraction = sunshineFractionWithSource(cloudCoverPercent, lowCloudPercent, midCloudPercent,
        highCloudPercent, sunshineSeconds, directNormalWm2, overlap / 3600.0, clearSky) ?: return null
    val hours = sunshineSecondsInDaylight(fraction, overlap) / 3600.0
    return if (fraction.source == SunshineSource.MODEL_DURATION) SunshineEstimate(hours, setOf(fraction.source))
        else SunshineEstimate(hours, setOf(fraction.source), lowerHours = fraction.lower * overlap/3600.0,
            upperHours = fraction.upper * overlap/3600.0)
}

/** Same [H,H+1h) window for every model, with the same family vote at all cloud levels. */
fun estimatedHourlySunshineFromModels(
    forecast: CityForecast,
    instant: Instant,
    solarWindow: ForecastSolarWindow,
    cloudCoverFallback: Int? = null
): Double? {
    return estimatedHourlySunshineDetailsFromModels(forecast, instant, solarWindow, cloudCoverFallback)?.hours
}

fun estimatedHourlySunshineDetailsFromModels(forecast: CityForecast, instant: Instant,
    solarWindow: ForecastSolarWindow, cloudCoverFallback: Int? = null,
    includeCloudContext: Boolean = false): SunshineEstimate? {
    if (!solarWindow.isValid) return null
    if (instant >= solarWindow.sunset!! || instant.plusSeconds(3600) <= solarWindow.sunrise!!)
        return SunshineEstimate(0.0, emptySet())
    val geometry by lazy(LazyThreadSafetyMode.NONE) { SolarGeometry(forecast.city.latitude, forecast.city.longitude,
        instant.atZone(resolveZoneOrUtc(forecast.city.timezone)).toLocalDate()) }
    val clouds = if (includeCloudContext && (cloudCoverFallback ?: -1) >= 85)
        mutableMapOf<WeatherModel, SunshineCloudContext>() else null
    val inputs = solarModelInputs(forecast, instant, solarWindow, clouds) { geometry }
    if (forecast.seriesByModel.isEmpty() && forecast.errors.isEmpty()) return hourlySunshineDetails(instant, cloudCoverFallback, solarWindow)
    val estimate = familySunshineMedian(inputs, forecast.conditionModelScope.solarAt(instant))
    return if (estimate != null && !clouds.isNullOrEmpty() && estimate.isUncertain(true, cloudCoverFallback))
        estimate.copy(modelCloudContext = clouds) else estimate
}

private fun solarModelInputs(forecast: CityForecast, instant: Instant, solarWindow: ForecastSolarWindow,
    cloudContext: MutableMap<WeatherModel, SunshineCloudContext>? = null,
    geometry: () -> SolarGeometry): List<Pair<WeatherModel, SunshineEstimate>> = forecast.seriesByModel.mapNotNull { (model, series) ->
    val hourly = series.hourly
    val index = hourly.indexOfTimestamp(instant)
    val next = hourly.indexOfTimestamp(instant.plusSeconds(3600))
    val native = hourly.sunshineDuration.getOrNull(next)
    val dni = hourly.directNormalIrradiance.getOrNull(next)
    if (index < 0 && native == null && dni == null) return@mapNotNull null
    val low = hourly.cloudCoverLow.getOrNull(index)
    val mid = hourly.cloudCoverMid.getOrNull(index)
    val high = hourly.cloudCoverHigh.getOrNull(index)
    val total = hourly.cloudCover.getOrNull(index)
    hourlySunshineDetails(instant, total, solarWindow,
        low, mid, high, native, dni,
        if (needsSolarPrior(native, dni, low, mid, high)) geometry() else null)?.let {
        cloudContext?.put(model, SunshineCloudContext(total, low, mid, high))
        model to it
    }
}

/** Export-only evidence. Native inputs remain authoritative; flags are diagnostic,
 * not grounds for silently replacing a model's forecast. */
internal fun solarModelDiagnostics(forecast: CityForecast, instant: Instant,
    window: ForecastSolarWindow): Map<WeatherModel, Map<String, Any?>> {
    if (!window.isValid || instant >= requireNotNull(window.sunset) || instant.plusSeconds(3600) <= requireNotNull(window.sunrise)) return emptyMap()
    val geometry = SolarGeometry(forecast.city.latitude, forecast.city.longitude,
        instant.atZone(resolveZoneOrUtc(forecast.city.timezone)).toLocalDate())
    val inputs = solarModelInputs(forecast, instant, window) { geometry }
    val estimates = inputs.toMap()
    val eligible = forecast.conditionModelScope.solarAt(instant)
    val central = familySunshineMedian(inputs, eligible, includeFamilyHours = false)?.hours
    val familyHours = inputs.groupBy { ForecastConsensus.groupFor(it.first) }
        .mapValues { (_, rows) -> medianAvailable(rows.map { it.second.hours }) }
    val overlap = (minOf(instant.plusSeconds(3600), requireNotNull(window.sunset)).epochSecond -
        maxOf(instant, requireNotNull(window.sunrise)).epochSecond).toDouble()
    return forecast.seriesByModel.filterKeys { it in eligible || it in estimates }.mapValues { (model, series) ->
        val h = series.hourly
        val i = h.indexOfTimestamp(instant)
        val next = h.indexOfTimestamp(instant.plusSeconds(3600))
        val native = h.sunshineDuration.getOrNull(next)
        val dni = h.directNormalIrradiance.getOrNull(next)
        val estimate = estimates[model]
        val flags = buildList {
            if (estimate == null) add("MISSING_SOLAR_EVIDENCE")
            if (native != null && (!native.isFinite() || native !in 0.0..3600.0)) add("INVALID_NATIVE_DURATION")
            if (native != null && native.isFinite() && native > overlap + 1.0) add("NATIVE_EXCEEDS_DAYLIGHT")
            if (dni != null && (!dni.isFinite() || dni !in 0.0..1500.0)) add("INVALID_DNI")
            if (native != null && native in 0.0..3600.0 && dni != null && dni in 0.0..1500.0) {
                // Mean DNI over the full clock-hour; the non-sunny part can
                // contribute up to 120 W/m². Bounds are conditional on 1500 cap.
                val minSeconds = ((dni - 120.0) / 1380.0 * 3600.0).coerceAtLeast(0.0)
                val maxSeconds = (dni / 120.0 * 3600.0).coerceAtMost(3600.0)
                if (native + 1.0 < minSeconds || native > maxSeconds + 1.0) add("DURATION_DNI_INCONSISTENT")
            }
            // Cloud coverage is instantaneous; DNI and duration describe the
            // slot. Only flag coexistence, never a contradiction or penalty.
            if (native != null && native in 1.0..3600.0 && h.cloudCover.getOrNull(i)?.let { it >= 90 } == true) {
                val low = h.cloudCoverLow.getOrNull(i)?.takeIf { it in 0..100 }
                val mid = h.cloudCoverMid.getOrNull(i)?.takeIf { it in 0..100 }
                val high = h.cloudCoverHigh.getOrNull(i)?.takeIf { it in 0..100 }
                add("SUNSHINE_WITH_HIGH_CLOUD_COVER") // legacy descriptive flag
                when {
                    low != null && low >= 80 -> add("SUNSHINE_WITH_DENSE_LOW_CLOUD")
                    mid != null && mid >= 80 -> add("SUNSHINE_WITH_DENSE_MID_CLOUD")
                    low != null && mid != null && high != null && low <= 20 && mid <= 20 && high >= 80 ->
                        add("SUNSHINE_WITH_PREDOMINANT_HIGH_CLOUD")
                    else -> add("SUNSHINE_WITH_MIXED_OR_UNKNOWN_CLOUD_LAYERS")
                }
            }
        }
        mapOf("estimate" to estimate, "nativeSeconds" to native, "dni" to dni,
            "daylightSeconds" to overlap, "totalCloudPercent" to h.cloudCover.getOrNull(i),
            "lowCloudPercent" to h.cloudCoverLow.getOrNull(i),
            "midCloudPercent" to h.cloudCoverMid.getOrNull(i), "highCloudPercent" to h.cloudCoverHigh.getOrNull(i),
            "familyCentralHours" to familyHours[ForecastConsensus.groupFor(model)],
            "differenceFromConsensusHours" to if (central != null && estimate != null) estimate.hours - central else null,
            "flags" to flags)
    }
}

/** Values for a single **local wall-clock hour**, not an absolute global instant.
 * All cities show the same clock hour on the selected date. DST gaps have no
 * value; at an autumn overlap the earlier occurrence is used consistently.
 */
data class LocalityHourMetrics(
    val instant: Instant,
    val temperatureC: Double?,
    val precipitationMm: Double?,
    val rainProbabilityPercent: Int?,
    val cloudCoverPercent: Int?,
    val windKmh: Double?,
    val estimatedSunHours: Double?,
    /** Temperature-model convergence at the selected exact instant. */
    val agreementPercent: Int?,
    val uvIndex: Double?,
    val modelCount: Int,
    val windDirectionDeg: Int? = null,
    val apparentTemperatureC: Double? = null,
    val pressureHpa: Double? = null,
    val humidityPercent: Int? = null,
    val dewPointC: Double? = null
)

/** No implicit DST gap-shifting: e.g. 02:00 on a spring-forward day is missing. */
fun localityHourInstant(date: LocalDate, hour: Int, zone: ZoneId): Instant? {
    if (hour !in 0..23) return null
    val time = LocalDateTime.of(date.year, date.monthValue, date.dayOfMonth, hour, 0)
    val offsets = zone.rules.getValidOffsets(time)
    return offsets.firstOrNull()?.let(time::toInstant)
}

private fun medianAvailable(values: Collection<Double>): Double? {
    val sorted = values.filter(Double::isFinite).sorted()
    if (sorted.isEmpty()) return null
    val i = sorted.size / 2
    return if (sorted.size % 2 == 0) (sorted[i - 1] + sorted[i]) / 2 else sorted[i]
}

/**
 * Model-median values at the *exact* hourly timestamp. Missing fields do not
 * become zero; UV comes from the same independent Open-Meteo UV product used
 * by Home/Detail/Chart View, not from a fictitious model consensus.
 */
fun buildLocalityHourMetrics(
    forecast: CityForecast,
    date: LocalDate,
    hour: Int,
    calculator: ConfidenceCalculator,
    uv: UvForecast? = null,
    solarWindow: ForecastSolarWindow? = null
): LocalityHourMetrics? {
    val zone = resolveZoneOrUtc(forecast.city.timezone)
    val instant = localityHourInstant(date, hour, zone) ?: return null
    val samples = forecast.seriesByModel.values.mapNotNull { series ->
        val index = series.hourly.indexOfTimestamp(instant)
        if (index < 0) null else series.hourly to index
    }
    if (samples.isEmpty()) return null

    val temperature = medianAvailable(samples.mapNotNull { (data, i) ->
        data.temperature2m.getOrNull(i)?.takeIf(Double::isFinite)
    })
    val apparent = medianAvailable(samples.mapNotNull { (data, i) ->
        data.apparentTemperature.getOrNull(i)?.takeIf(Double::isFinite)
    })
    val pressure = medianAvailable(samples.mapNotNull { (data, i) ->
        data.pressureMsl.getOrNull(i)?.takeIf(Double::isFinite)
    })
    val humidity = medianAvailable(samples.mapNotNull { (data, i) ->
        data.relativeHumidity2m.getOrNull(i)?.takeIf { it in 0..100 }?.toDouble()
    })?.roundToInt()
    val dewPoint = medianAvailable(samples.mapNotNull { (data, i) ->
        data.dewPoint2m.getOrNull(i)?.takeIf(Double::isFinite)
    })
    // Each displayed local hour H represents [H, H+1h). Open-Meteo stamps
    // rainfall and its probability at H+1 because they refer to the previous
    // hour; unlike instantaneous temperature/cloud/UV, these cannot use index i.
    // The lookup stays model-local and exact (including :15/:30 UTC offsets and DST).
    val rain = medianAvailable(samples.mapNotNull { (data, i) ->
        HourlySampling.precipitationForSlot(data, i).amountMm
            ?.takeIf { it.isFinite() && it >= 0.0 }
    })
    val probability = medianAvailable(samples.mapNotNull { (data, i) ->
        HourlySampling.precipitationForSlot(data, i).probabilityPercent
            ?.takeIf { it in 0..100 }?.toDouble()
    })?.roundToInt()
    val clouds = medianAvailable(samples.mapNotNull { (data, i) ->
        data.cloudCover.getOrNull(i)?.takeIf { it in 0..100 }?.toDouble()
    })?.roundToInt()
    val wind = medianAvailable(samples.mapNotNull { (data, i) ->
        data.windSpeed10m.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 }
    })
    val windDirection = meanWindDirection(samples.mapNotNull { (data, i) ->
        if (data.windSpeed10m.getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 } == null) null
        else data.windDirection10m.getOrNull(i)
    })
    val window = solarWindow ?: forecastSolarWindow(forecast, date)
    val sunHours = estimatedHourlySunshineFromModels(forecast, instant, window, clouds)
    return LocalityHourMetrics(
        instant = instant,
        temperatureC = temperature,
        precipitationMm = rain,
        rainProbabilityPercent = probability,
        cloudCoverPercent = clouds,
        windKmh = wind,
        estimatedSunHours = sunHours,
        agreementPercent = calculator.hourlyTemperatureAgreementAt(forecast, instant),
        // An IANA local hour can fall at :15/:30/:45 UTC; do not truncate UTC hours.
        uvIndex = uv?.hourly?.get(instant)?.validUvIndexOrNull(),
        modelCount = samples.size,
        windDirectionDeg = windDirection,
        apparentTemperatureC = apparent,
        pressureHpa = pressure,
        humidityPercent = humidity,
        dewPointC = dewPoint
    )
}
