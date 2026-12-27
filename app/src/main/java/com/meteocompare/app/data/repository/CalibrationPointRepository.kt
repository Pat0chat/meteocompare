package com.meteocompare.app.data.repository

import android.content.Context
import com.meteocompare.app.core.util.localDateIn
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.core.util.runSuspendCatching
import com.meteocompare.app.data.remote.ElevationApi
import com.meteocompare.app.di.IoDispatcher
import com.meteocompare.app.domain.model.CalibrationPoint
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.MetarStation
import com.meteocompare.app.domain.model.MetarStationSelector
import com.meteocompare.app.domain.model.ModelBias
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Picks each city's calibration point and remembers the one its bias history
 * was built on.
 *
 * The station list is bundled (`assets/metar_stations.tsv`): the choice is made
 * on the device. Only the city's elevation is requested once from Open-Meteo,
 * and a candidate station's recent reports once a month from the METAR archive.
 */
@Singleton
class CalibrationPointRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val elevationApi: ElevationApi,
    private val stationTmax: StationTmaxSource,
    private val clock: Clock,
    @param:IoDispatcher private val io: CoroutineDispatcher
) {
    /**
     * @property changed true when the stored history was built on another
     *   reference: it must be wiped and rebuilt in full, otherwise the 30-day
     *   window would mix two references.
     */
    data class Resolution(val point: CalibrationPoint, val changed: Boolean)

    private val stations: List<MetarStation> by lazy { loadStations() }
    private val prefs by lazy { context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }

    /** The point the city's history is built on, or is being rebuilt on. No network. */
    suspend fun stored(city: City): CalibrationPoint = withContext(io) {
        pointOf(city, prefs.getString(pointKey(city), null))
    }

    suspend fun resolve(city: City): Resolution = withContext(io) {
        val storedKey = prefs.getString(pointKey(city), null)
        val station = runSuspendCatching { reportingStation(city) }.getOrElse {
            // Elevation or METAR archive unreachable: keep the current reference, decide at the next cycle.
            return@withContext Resolution(pointOf(city, storedKey), changed = false)
        }
        val point = CalibrationPoint.of(city, station)
        Resolution(point, changed = point.requiresRebuild(storedKey))
    }

    /** Call right after wiping the history: from now on every writer uses [point]. */
    suspend fun begin(city: City, point: CalibrationPoint) = withContext(io) {
        prefs.edit().putString(pointKey(city), PENDING_PREFIX + point.key).apply()
    }

    /** Call once the history is rebuilt on [point]. Until then every cycle rebuilds it again. */
    suspend fun commit(city: City, point: CalibrationPoint) = withContext(io) {
        prefs.edit().putString(pointKey(city), point.key).apply()
    }

    private fun pointOf(city: City, storedKey: String?): CalibrationPoint {
        val icao = storedKey?.removePrefix(PENDING_PREFIX)
            ?.takeIf { it.startsWith(CalibrationPoint.METAR_KEY_PREFIX) }
            ?.removePrefix(CalibrationPoint.METAR_KEY_PREFIX)
        return CalibrationPoint.of(city, icao?.let { id -> stations.firstOrNull { it.icao == id } })
    }

    private suspend fun reportingStation(city: City): MetarStation? {
        val elevation = elevationOf(city) ?: return null
        return MetarStationSelector.candidates(city.latitude, city.longitude, elevation, stations)
            .take(MAX_CANDIDATES)
            .firstOrNull { reports(it, city) }
    }

    /**
     * A part-time or silent station never yields a complete day: picking it
     * would leave the city without any Tmax reference. The verdict is kept
     * [VERDICT_DAYS] days, so a station that stops reporting is dropped.
     */
    private suspend fun reports(station: MetarStation, city: City): Boolean {
        val today = clock.instant().localDateIn(city.timezone)
        val key = "reports:" + station.icao
        prefs.getString(key, null)?.split(':')?.let { cells ->
            val age = today.toEpochDay() - (cells.getOrNull(0)?.toLongOrNull() ?: return@let)
            if (age in 0 until VERDICT_DAYS) return cells.getOrNull(1) == "1"
        }
        val days = stationTmax.dailyTmax(
            station.icao, today.minusDays(PROBE_DAYS), today.minusDays(1), resolveZoneOrUtc(city.timezone)
        ) ?: throw IOException("METAR archive unreachable for " + station.icao)
        val verdict = days.size >= ModelBias.MIN_SAMPLES_FOR_BIAS
        prefs.edit().putString(key, "" + today.toEpochDay() + ":" + (if (verdict) 1 else 0)).apply()
        return verdict
    }

    private suspend fun elevationOf(city: City): Double? {
        val cacheKey = "elevation:%.4f,%.4f".format(java.util.Locale.ROOT, city.latitude, city.longitude)
        prefs.getString(cacheKey, null)?.toDoubleOrNull()?.let { return it }
        val elevation = elevationApi.getElevation(city.latitude, city.longitude)
            .elevation.firstOrNull()?.takeIf(Double::isFinite) ?: return null
        prefs.edit().putString(cacheKey, elevation.toString()).apply()
        return elevation
    }

    private fun loadStations(): List<MetarStation> =
        context.assets.open(STATIONS_ASSET).bufferedReader().useLines { lines ->
            lines.filterNot { it.isBlank() || it.startsWith("#") }
                .mapNotNull { line ->
                    val cells = line.split('\t')
                    MetarStation(
                        icao = cells.getOrNull(0) ?: return@mapNotNull null,
                        latitude = cells.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null,
                        longitude = cells.getOrNull(2)?.toDoubleOrNull() ?: return@mapNotNull null,
                        elevationM = cells.getOrNull(3)?.toDoubleOrNull() ?: return@mapNotNull null
                    )
                }
                .toList()
        }

    private fun pointKey(city: City) = "point:" + city.id

    private companion object {
        const val PREFERENCES = "bias_calibration_points_v1"
        const val STATIONS_ASSET = "metar_stations.tsv"
        const val PENDING_PREFIX = "pending:"
        const val MAX_CANDIDATES = 3
        const val PROBE_DAYS = 21L
        const val VERDICT_DAYS = 30L
    }
}
