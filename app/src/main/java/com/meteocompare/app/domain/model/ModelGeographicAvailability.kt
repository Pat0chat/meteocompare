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
