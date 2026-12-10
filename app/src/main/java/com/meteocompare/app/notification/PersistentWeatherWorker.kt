package com.meteocompare.app.notification

import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import com.meteocompare.app.BuildConfig
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ClockFormatPreference
import com.meteocompare.app.domain.model.DayConfidence
import com.meteocompare.app.domain.model.ForecastEngineContext
import com.meteocompare.app.domain.util.HourlySampling
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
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
        calculations.retain(settings.activeIds)
        rendered.retain(settings.activeIds)
        if (settings.activeIds.isEmpty()) return Result.success()
        val notifier = PersistentWeatherNotifier(applicationContext)
        if (!notifier.canPost()) return Result.success()
        val entry = EntryPointAccessors.fromApplication(applicationContext, WidgetEntryPoint::class.java)
        val prefs = entry.userPreferencesRepository()
        val cities = entry.cityRepository().observeFavorites().first()
        val requested = inputData.getString(PersistentWeatherScheduler.KEY)
        val force = inputData.getBoolean(PersistentWeatherScheduler.FORCE, false)
        val cacheOnly = inputData.getBoolean(PersistentWeatherScheduler.CACHE_ONLY, false)
        val models = prefs.observeEnabledModels().first()
        val interval = prefs.observeRefreshInterval().first().maxCacheAgeMs
        val engine = prefs.observeForecastEngine().first()
        val units = WeatherUnits(prefs.observeUnitSystem().first(), prefs.observeCustomUnits().first())
        val clock = prefs.observeClockFormatPreference().first()
        val config = Configuration(applicationContext.resources.configuration)
        val language = prefs.observeLanguagePreference().first()
        // Presentation preferences do not invalidate another city's calculation.
        val options = settings.presentationOptions()
        val active = notifier.activeKeys()
        val started = SystemClock.elapsedRealtime()
        var cacheOnlyReads = 0
        var normalReads = 0
        var reused = 0
        var hourlyCalculations = 0
        var dailyCalculations = 0
        var renderSkipped = 0
        var builds = 0
        var posts = 0
        for (city in cities) {
            val key = persistentCityKey(city.id)
            if (key !in settings.activeIds || (requested != null && requested != key)) continue
            if (store.read() != settings || !notifier.canPost()) break
            // The stable location alias can now denote a different approximate cell.
            if (calculations.get(key)?.forecast?.city?.id?.let { it != city.id } == true) calculations.remove(key)
            val repository = entry.forecastRepository()
            val forecast = if (cacheOnly && !force) {
                // Presentation changes must never bootstrap a network fetch on a cache miss.
                cacheOnlyReads++
                repository.readCachedCityForecast(city, models)
            } else {
                normalReads++
                latestNotificationForecast(repository.getCityForecastStream(
                    city = city, models = models, maxCacheAgeMs = if (force) 0L else interval
                ))
            }
            val sampledAt = Instant.now()
            val prepared = forecast?.let {
                withContext(Dispatchers.Default) {
                    val now = sampledAt
                    // Calibrated engines must still consult the shared provider: samples can change.
                    val ctx = entry.forecastEngineContextProvider().build(it, engine, now)
                    val anchor = HourlySampling.anchor(it, now)
                    val date = now.localDateIn(it.city.timezone)
                    val previous = calculations.get(key)?.takeIf { old ->
                        old.forecast == it && old.context == ctx && old.date == date
                    }
                    if (previous != null && previous.anchor == anchor && previous.hourly == settings.hourly) {
                        reused++
                        return@withContext previous
                    }
                    val calc = entry.confidenceCalculator()
                    hourlyCalculations++
                    val hourly = ForecastAggregates.notificationHours(it, now, ctx, expanded = settings.hourly)
                    val day = previous?.day ?: run {
                        dailyCalculations++
                        calc.dayConfidence(it, date, ctx)
                    }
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
                    ).let { snapshot -> PreparedForecast(it, ctx, date, anchor, settings.hourly, day, snapshot) }
                }
            }
            val snapshot = prepared?.snapshot ?: PersistentWeatherSnapshot(name = city.name)
            // The current-location alias may have moved during I/O; never post the old cell.
            if (entry.cityRepository().observeFavorites().first().none { it.id == city.id }) continue
            if (CurrentLocationStore.isCurrentCity(city.id) && !LocationPermissionOffer.hasAny(applicationContext)) {
                store.update { it.withCity(key, false) }
                continue
            }
            currentCoroutineContext().ensureActive()
            if (isStopped) return Result.success()
            val presentation = Presentation(snapshot, options, units, clock, config, language.toString())
            // Identical content needs neither new bitmaps/RemoteViews nor a SystemUI notify call.
            // A missing notification must be rebuilt (reboot, permission change, system removal).
            val unchanged = key in active && rendered.get(key)?.presentation == presentation
            if (unchanged) {
                renderSkipped++
                store.postIfCurrent(key, settings) {
                    if (prepared == null) calculations.remove(key) else calculations.put(key, prepared)
                    rendered.put(key, Rendered(presentation, SystemClock.elapsedRealtime(), sampledAt))
                }
                continue
            }
            builds++
            val notification = notifier.build(key, snapshot, settings, units, clock)
            store.postIfCurrent(key, settings) {
                if (notifier.post(key, notification)) {
                    posts++
                    if (prepared == null) calculations.remove(key) else calculations.put(key, prepared)
                    rendered.put(key, Rendered(presentation, SystemClock.elapsedRealtime(), sampledAt))
                }
            }
        }
        if (BuildConfig.DEBUG) Log.d("MeteoCompare/Notif",
            "PERSISTENT_WEATHER_UPDATE cache_only_reads=$cacheOnlyReads normal_reads=$normalReads " +
                "memo_hits=$reused hourly_calculations=$hourlyCalculations daily_calculations=$dailyCalculations " +
                "render_skipped=$renderSkipped builds=$builds posts=$posts elapsed_ms=${SystemClock.elapsedRealtime() - started}")
        return Result.success()
    }
    private data class PreparedForecast(
        val forecast: CityForecast, val context: ForecastEngineContext, val date: LocalDate,
        val anchor: Instant, val hourly: Boolean, val day: DayConfidence, val snapshot: PersistentWeatherSnapshot
    )

    private data class Presentation(
        val snapshot: PersistentWeatherSnapshot, val options: PersistentWeatherSettings,
        val units: WeatherUnits, val clock: ClockFormatPreference, val config: Configuration, val language: String
    )

    private data class Rendered(val presentation: Presentation, val checkedAtMs: Long, val checkedAt: Instant)

    companion object {
        private val mutex = Mutex()
        // Four raw snapshots at most; rendered summaries are small and contain no raw forecast arrays.
        private val calculations = PersistentWeatherMemo<PreparedForecast>(4)
        private val rendered = PersistentWeatherMemo<Rendered>(32)

        fun forget(key: String) {
            calculations.remove(key)
            rendered.remove(key)
        }

        /** Resume is a catch-up, not a second periodic clock. Always repair missing notifications,
         * changed system configuration or a new local hour. No disk or network read here. */
        fun needsResumeRefresh(context: Context, settings: PersistentWeatherSettings): Boolean {
            val ids = settings.activeIds
            if (ids.isEmpty()) return false
            if (CurrentLocationStore.WIDGET_CITY_ID in ids && !LocationPermissionOffer.hasAny(context)) return true
            val active = PersistentWeatherNotifier(context).activeKeys()
            val config = context.resources.configuration
            val options = settings.presentationOptions()
            val now = Instant.now()
            val elapsed = SystemClock.elapsedRealtime()
            return ids.any { key ->
                val last = rendered.get(key) ?: return@any true
                val zone = resolveZoneOrUtc(last.presentation.snapshot.zone)
                key !in active || last.presentation.options != options || last.presentation.config != config ||
                    (elapsed - last.checkedAtMs) !in (0L until 15 * 60_000L) ||
                    last.checkedAt.atZone(zone).truncatedTo(ChronoUnit.HOURS) != now.atZone(zone).truncatedTo(ChronoUnit.HOURS)
            }
        }
    }
}
