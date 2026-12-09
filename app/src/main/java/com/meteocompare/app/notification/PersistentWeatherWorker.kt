package com.meteocompare.app.notification

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.data.repository.CurrentLocationStore
import com.meteocompare.app.data.repository.LocationPermissionOffer
import com.meteocompare.app.core.util.localDateIn
import com.meteocompare.app.core.util.runSuspendCatching
import com.meteocompare.app.domain.util.ForecastAggregates
import com.meteocompare.app.domain.util.forecastNightFlags
import com.meteocompare.app.widget.WidgetEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Uses the shared repository, never a second cache or background GPS request. */
internal class PersistentWeatherWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = runSuspendCatching { mutex.withLock { update() } }
        .getOrElse { Log.w("MeteoCompare/Notif", "Persistent weather update failed", it); Result.retry() }

    private suspend fun update(): Result {
        val store = PersistentWeatherStore(applicationContext)
        // Revocation is an opt-out for location notifications, not a reason to reuse a cell.
        if (CurrentLocationStore.WIDGET_CITY_ID in store.read().cityIds && !LocationPermissionOffer.hasAny(applicationContext)) {
            store.update { it.withCity(CurrentLocationStore.WIDGET_CITY_ID, false) }
        }
        val settings = store.read()
        if (settings.activeIds.isEmpty()) return Result.success()
        val notifier = PersistentWeatherNotifier(applicationContext)
        if (!notifier.canPost()) return Result.success()
        val entry = EntryPointAccessors.fromApplication(applicationContext, WidgetEntryPoint::class.java)
        val prefs = entry.userPreferencesRepository()
        val cities = entry.cityRepository().observeFavorites().first()
        val requested = inputData.getString(PersistentWeatherScheduler.KEY)
        val force = inputData.getBoolean(PersistentWeatherScheduler.FORCE, false)
        val models = prefs.observeEnabledModels().first()
        val interval = prefs.observeRefreshInterval().first().maxCacheAgeMs
        val engine = prefs.observeForecastEngine().first()
        val units = WeatherUnits(prefs.observeUnitSystem().first(), prefs.observeCustomUnits().first())
        val clock = prefs.observeClockFormatPreference().first()
        for (city in cities) {
            val key = persistentCityKey(city.id)
            if (key !in settings.activeIds || (requested != null && requested != key)) continue
            if (store.read() != settings || !notifier.canPost()) break
            val forecast = latestNotificationForecast(entry.forecastRepository().getCityForecastStream(
                city = city, models = models, maxCacheAgeMs = if (force) 0L else interval
            ))
            val snapshot = forecast?.let {
                withContext(Dispatchers.Default) {
                    val now = java.time.Instant.now()
                    val ctx = entry.forecastEngineContextProvider().build(it, engine, now)
                    val calc = entry.confidenceCalculator()
                    val hourly = ForecastAggregates.notificationHours(it, now, ctx, expanded = settings.hourly)
                    val day = calc.dayConfidence(it, now.localDateIn(it.city.timezone), ctx)
                    val nightFlags = forecastNightFlags(it, hourly.temperatures.indices.map { index -> hourly.startInstant.plusSeconds(index * 3600L) })
                    PersistentWeatherSnapshot(
                        name = city.name, zone = it.city.timezone, fetchedAt = it.fetchedAt,
                        temperature = hourly.temperatures.firstOrNull(), apparent = calc.currentApparentTemperature(it, now, ctx),
                        current = hourly.conditionDiagnostics.firstOrNull(),
                        probability = hourly.precipitationProbabilities.firstOrNull(),
                        min = day.tempMin?.meanValue, max = day.tempMax?.meanValue,
                        wind = calc.currentWindSpeed(it, now, ctx), convergence = day.comprehensiveConvergencePercent,
                        hours = if (!settings.hourly) emptyList() else hourly.temperatures.indices.map { index ->
                            val start = hourly.startInstant.plusSeconds(index * 3600L)
                            PersistentWeatherHour(start, hourly.temperatures.getOrNull(index),
                                hourly.conditionDiagnostics.getOrNull(index), hourly.precipitationProbabilities.getOrNull(index),
                                nightFlags.getOrNull(index) == true)
                        }, isNight = nightFlags.firstOrNull() == true
                    )
                }
            } ?: PersistentWeatherSnapshot(name = city.name)
            // The current-location alias may have moved during I/O; never post the old cell.
            if (entry.cityRepository().observeFavorites().first().none { it.id == city.id }) continue
            if (CurrentLocationStore.isCurrentCity(city.id) && !LocationPermissionOffer.hasAny(applicationContext)) {
                store.update { it.withCity(key, false) }
                continue
            }
            currentCoroutineContext().ensureActive()
            if (isStopped) return Result.success()
            val notification = notifier.build(key, snapshot, settings, units, clock)
            store.postIfCurrent(key, settings) { notifier.post(key, notification) }
        }
        return Result.success()
    }
    companion object { private val mutex = Mutex() }
}
