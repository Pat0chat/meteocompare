package com.meteocompare.app.domain.model

import com.meteocompare.app.core.util.haversineKm

/** Bundled METAR station (NOAA AWC list, see `scripts/generate_metar_stations.py`). */
data class MetarStation(
    val icao: String,
    val latitude: Double,
    val longitude: Double,
    val elevationM: Double
)

/**
 * Where a city's calibration history is measured.
 *
 * With a station, the Previous Runs forecasts and the reanalysis are taken at
 * the station's coordinates and the reference Tmax comes from its METAR
 * reports: forecast and observation describe the same place, as in the test
 * bench (`scripts/backtest`). The bias measured there is then applied to the
 * city. Without a nearby station everything stays at the city, on the
 * reanalysis.
 */
data class CalibrationPoint(
    val latitude: Double,
    val longitude: Double,
    val station: MetarStation?
) {
    /** Identifies the reference: a change means starting again from an empty history. */
    val key: String get() = station?.let { METAR_KEY_PREFIX + it.icao } ?: REANALYSIS_KEY

    /**
     * True when the history built on [storedKey] must be wiped and rebuilt.
     * Without a stored key the history predates this feature, so it is based
     * on the reanalysis.
     */
    fun requiresRebuild(storedKey: String?): Boolean = (storedKey ?: REANALYSIS_KEY) != key

    /** [city] moved to this point: same id and timezone, so the history stays the city's own. */
    fun site(city: City): City = city.copy(latitude = latitude, longitude = longitude)

    companion object {
        const val REANALYSIS_KEY = "reanalysis"
        const val METAR_KEY_PREFIX = "metar:"

        fun reanalysis(city: City) = CalibrationPoint(city.latitude, city.longitude, null)

        fun of(city: City, station: MetarStation?) =
            station?.let { CalibrationPoint(it.latitude, it.longitude, it) } ?: reanalysis(city)
    }
}

/**
 * Calibration station candidates: within [MAX_DISTANCE_KM] and
 * [MAX_ELEVATION_GAP_M] of the city, nearest first. Beyond that a station no
 * longer describes the local climate and the city keeps the reanalysis.
 */
object MetarStationSelector {
    const val MAX_DISTANCE_KM = 25.0
    const val MAX_ELEVATION_GAP_M = 150.0

    fun candidates(
        latitude: Double,
        longitude: Double,
        elevationM: Double,
        stations: List<MetarStation>
    ): List<MetarStation> = stations
        .asSequence()
        .filter { kotlin.math.abs(it.elevationM - elevationM) <= MAX_ELEVATION_GAP_M }
        .map { it to haversineKm(latitude, longitude, it.latitude, it.longitude) }
        .filter { (_, distance) -> distance <= MAX_DISTANCE_KM }
        .sortedWith(compareBy<Pair<MetarStation, Double>> { it.second }.thenBy { it.first.icao })
        .map { it.first }
        .toList()

    fun select(
        latitude: Double,
        longitude: Double,
        elevationM: Double,
        stations: List<MetarStation>
    ): MetarStation? = candidates(latitude, longitude, elevationM, stations).firstOrNull()
}
