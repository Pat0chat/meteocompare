package com.meteocompare.app.domain.model

/** A missing series is not by itself proof of missing geographic coverage. */
internal enum class ModelAvailability { AVAILABLE, OUTSIDE_ESTIMATED_COVERAGE, DISCONTINUED, NO_DATA, NOT_REQUESTED }

/**
 * Deliberately generous geographic envelopes, NOT the native grid polygons.
 * See https://open-meteo.com/en/docs and https://github.com/open-meteo/open-data.
 * Only use these to explain missing data, never to exclude a request or valid
 * series. Regional grids extend across borders and may change over time.
 */
internal fun WeatherModel.isOutsideEstimatedCoverage(city: City): Boolean {
    val lat = city.latitude
    val lon = city.longitude
    if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
    fun outside(south: Double, north: Double, west: Double, east: Double) =
        lat !in south..north || lon !in west..east
    return when (this) {
        WeatherModel.AROME_FRANCE, WeatherModel.AROME_FRANCE_HD -> outside(35.0, 58.0, -20.0, 25.0)
        WeatherModel.ARPEGE_EUROPE, WeatherModel.ICON_EU -> outside(20.0, 85.0, -45.0, 80.0)
        WeatherModel.ICON_D2 -> outside(40.0, 60.0, -10.0, 30.0)
        WeatherModel.HRRR_CONUS -> outside(15.0, 65.0, -150.0, -45.0)
        WeatherModel.METNO_NORDIC -> outside(45.0, 85.0, -35.0, 60.0)
        WeatherModel.KNMI_HARMONIE_EU, WeatherModel.DMI_HARMONIE_EU -> outside(30.0, 80.0, -40.0, 60.0)
        WeatherModel.METEOSWISS_ICON_CH2 -> outside(35.0, 60.0, -15.0, 35.0)
        WeatherModel.CHMI_ALADIN_CENTRAL_EUROPE -> outside(35.0, 65.0, -10.0, 45.0)
        else -> false // global (and future unclassified models)
    }
}

internal fun CityForecast.modelAvailability(model: WeatherModel): ModelAvailability = when {
    model in seriesByModel -> ModelAvailability.AVAILABLE
    model !in errors -> ModelAvailability.NOT_REQUESTED
    model == WeatherModel.BOM_ACCESS -> ModelAvailability.DISCONTINUED
    model.isOutsideEstimatedCoverage(city) -> ModelAvailability.OUTSIDE_ESTIMATED_COVERAGE
    else -> ModelAvailability.NO_DATA
}


/** Scope of requested families. The API pads returned columns with nulls to the
 * requested horizon. A valid row, not a calendar label or sunrise, proves an
 * actual forecast horizon. Holes before the last valid row remain missing.
 * Entirely absent/failed series retain the nominal expectation. A trailing
 * provider outage cannot be distinguished from an early run end by this API. */
internal class ConditionModelScope(forecast: CityForecast) {
    private val zone = com.meteocompare.app.core.util.resolveZoneOrUtc(forecast.city.timezone)
    private val issueDate = forecast.fetchedAt?.atZone(zone)?.toLocalDate()
    private val candidates = buildSet {
        addAll(forecast.seriesByModel.keys)
        addAll(forecast.errors.keys.filter { forecast.modelAvailability(it) == ModelAvailability.NO_DATA })
    }
    private fun nominal(model: WeatherModel) = issueDate?.plusDays(model.maxForecastDays.toLong())
        ?.atStartOfDay(zone)?.toInstant()
    // PoP alone may outlive the deterministic run (e.g. UKMO); it does not
    // establish a condition or solar horizon. Numeric rain engines are unchanged.
    // Instantaneous variables support [H,H+1); accumulated variables at H
    // support [H-1,H). Ignore non-finite and out-of-range values.
    private fun hourlyEnd(hourly: HourlyForecast): java.time.Instant? {
        fun List<Double?>.valid(i: Int, range: ClosedFloatingPointRange<Double>) =
            getOrNull(i)?.let { it.isFinite() && it in range } == true
        fun List<Int?>.valid(i: Int) = getOrNull(i)?.let { it in 0..100 } == true
        var end: java.time.Instant? = null
        for (i in hourly.timestamps.indices.reversed()) {
            val t = hourly.timestamps[i]
            val condition = WeatherCondition.fromWmoCode(hourly.weatherCode.getOrNull(i))
            val sky = condition != null && condition != WeatherCondition.UNKNOWN && (condition.isSky || condition == WeatherCondition.FOG)
            val instant = sky || hourly.temperature2m.valid(i, -100.0..70.0) ||
                hourly.windSpeed10m.valid(i, 0.0..500.0) || hourly.cloudCover.valid(i) ||
                hourly.cloudCoverLow.valid(i) || hourly.cloudCoverMid.valid(i) || hourly.cloudCoverHigh.valid(i) ||
                ForecastPhysicalLimits.pressure(hourly.pressureMsl.getOrNull(i)) != null || hourly.relativeHumidity2m.valid(i) ||
                hourly.dewPoint2m.valid(i, -100.0..70.0) || hourly.apparentTemperature.valid(i, -150.0..100.0) ||
                ForecastPhysicalLimits.cape(hourly.cape.getOrNull(i)) != null ||
                ForecastPhysicalLimits.direction(hourly.windDirection10m.getOrNull(i)) != null
            val preceding = (condition != null && condition != WeatherCondition.UNKNOWN && !sky) ||
                ForecastPhysicalLimits.precipitation(hourly.precipitation.getOrNull(i)) != null ||
                hourly.sunshineDuration.valid(i, 0.0..3600.0) || hourly.directNormalIrradiance.valid(i, 0.0..1500.0) ||
                ForecastPhysicalLimits.gust(hourly.windGusts10m.getOrNull(i)) != null
            val candidate = if (instant) t.plusSeconds(3600) else if (preceding) t else null
            if (candidate != null && (end == null || candidate > end)) end = candidate
            // Earlier rows can extend at most one hour beyond their timestamp.
            if (hourly.orderedRandomAccess && end != null && t < end.minusSeconds(3600)) break
        }
        return end
    }
    private fun dailyEnd(daily: DailyForecast): java.time.Instant? = daily.dates.indices
        .filter { i ->
            ForecastPhysicalLimits.temperature(daily.tempMax.getOrNull(i)) != null ||
                ForecastPhysicalLimits.temperature(daily.tempMin.getOrNull(i)) != null ||
                ForecastPhysicalLimits.precipitation(daily.precipitationSum.getOrNull(i)) != null ||
                ForecastPhysicalLimits.wind(daily.windSpeedMax.getOrNull(i)) != null ||
                ForecastPhysicalLimits.gust(daily.windGustsMax.getOrNull(i)) != null ||
                ForecastPhysicalLimits.direction(daily.windDirection10mDominant.getOrNull(i)) != null ||
                WeatherCondition.fromWmoCode(daily.weatherCode.getOrNull(i))?.let { it != WeatherCondition.UNKNOWN } == true
        }.maxOfOrNull { daily.dates[it] }?.plusDays(1)?.atStartOfDay(zone)?.toInstant()

    internal val hourlyEndByModel = candidates.associateWith { model ->
        forecast.seriesByModel[model]?.hourly?.let(::hourlyEnd)
    }
    internal val dailyEndByModel = candidates.associateWith { model ->
        forecast.seriesByModel[model]?.daily?.let(::dailyEnd)
    }
    private fun hourlyLimit(model: WeatherModel) = hourlyEndByModel[model] ?: dailyEndByModel[model] ?: nominal(model)
    private fun dailyLimit(model: WeatherModel): java.time.Instant? =
        listOfNotNull(hourlyEndByModel[model], dailyEndByModel[model]).maxOrNull() ?: nominal(model)
    fun at(instant: java.time.Instant): Set<WeatherModel> = candidates.filterTo(linkedSetOf()) { model ->
        hourlyLimit(model)?.let { instant < it } ?: true
    }
    fun on(date: java.time.LocalDate): Set<WeatherModel> = candidates.filterTo(linkedSetOf()) { model ->
        dailyLimit(model)?.let { date.atStartOfDay(zone).toInstant() < it } ?: true
    }
    // Solar uses the same physical hourly horizon, not the longer daily/PoP
    // horizon. Daily-only/failed series remain expected until their known limit.
    fun solarAt(instant: java.time.Instant): Set<WeatherModel> = candidates.filterTo(linkedSetOf()) { model ->
        hourlyLimit(model)?.let { instant < it } ?: true
    }
}
