package com.meteocompare.app.notification

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.meteocompare.app.BuildConfig
import com.meteocompare.app.domain.model.City
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

internal object PersistentWeatherScheduler {
    const val PERIODIC = "persistent_weather_periodic"
    const val IMMEDIATE = "persistent_weather_now"
    const val KEY = "favorite_key"
    const val FORCE = "force_refresh"
    const val CACHE_ONLY = "cache_only"
    private const val RENDER = "persistent_weather_render"

    fun reconcile(context: Context, kick: Boolean = false, replace: Boolean = false): Operation? {
        if (BuildConfig.BUILD_TYPE == "benchmark") return null
        val store = PersistentWeatherStore(context)
        store.cancelOrphans()
        val settings = store.read()
        val work = WorkManager.getInstance(context)
        if (settings.activeIds.isEmpty()) {
            work.cancelUniqueWork(PERIODIC)
            work.cancelUniqueWork(IMMEDIATE)
            work.cancelUniqueWork(RENDER)
            return null
        }
        val periodic = work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PersistentWeatherWorker>(15, TimeUnit.MINUTES)
                // Activation, resume and repair have a separate immediate request.
                // Avoid a second normal read on first installation of the periodic work.
                .setInitialDelay(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build())
        return if (kick) refresh(context, replace = replace) ?: periodic else periodic
    }

    fun reconcileOnResume(context: Context): Operation? {
        if (BuildConfig.BUILD_TYPE == "benchmark") return null
        val settings = PersistentWeatherStore(context).read()
        // Opt-out cancellation is handled by the store observer and boot repair.
        if (settings.activeIds.isEmpty() || !PersistentWeatherWorker.needsResumeRefresh(context, settings)) return null
        return reconcile(context, kick = true)
    }

    fun refresh(context: Context, key: String? = null, force: Boolean = false, replace: Boolean = false, cacheOnly: Boolean = false): Operation? {
        if (BuildConfig.BUILD_TYPE == "benchmark") return null
        val ids = PersistentWeatherStore(context).read().activeIds
        if (ids.isEmpty() || (key != null && key !in ids)) return null
        return WorkManager.getInstance(context).enqueueUniqueWork(
            if (cacheOnly && !force) RENDER else if (key == null) IMMEDIATE else "$IMMEDIATE:$key",
            // Replace a stale settings-triggered update, but deduplicate explicit taps.
            if (replace && !force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<PersistentWeatherWorker>()
                .setInputData(workDataOf(KEY to key, FORCE to force, CACHE_ONLY to cacheOnly)).build())
    }

    /** Observe only lightweight preferences; the worker owns all forecast I/O.
     * No immediate kick merely because WorkManager started a new process. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeChanges(context: Context, scope: CoroutineScope) {
        scope.launch {
            val entry by lazy { EntryPointAccessors.fromApplication(context, WeatherNotificationEntryPoint::class.java) }
            val store = PersistentWeatherStore(context)
            var previousSettings: PersistentWeatherSettings? = null
            var previousCities: List<City> = emptyList()
            store.observe().flatMapLatest { settings ->
                // No favorites decoding or repository injection for an unused feature.
                // Paused selections still need pruning when a favorite is removed.
                if (settings.cityIds.isEmpty()) flowOf(Triple(settings, emptyList<City>(), emptySet<String>()))
                else entry.cityRepository().observeFavorites().map { cities ->
                    Triple(settings, cities.filter { persistentCityKey(it.id) in settings.cityIds }.sortedBy { it.id },
                        cities.map { persistentCityKey(it.id) }.toSet())
                }
            }.distinctUntilChanged().collectLatest { (settings, cities, availableKeys) ->
                // Remove only keys known to be missing in this emission, not a selection
                // added concurrently since it was emitted.
                val missingKeys = settings.cityIds - availableKeys
                val retained = store.update { current -> current.copy(cityIds = current.cityIds - missingKeys) }
                val prior = previousSettings
                val currentActive = cities.filter { persistentCityKey(it.id) in retained.activeIds }
                val priorActive = previousCities.filter { persistentCityKey(it.id) in prior?.activeIds.orEmpty() }
                // Removal, pause, or reordering alone cannot justify reloading other cities.
                val networkKick = prior != null && currentActive.any { city -> priorActive.none { it.id == city.id } }
                val renderOnly = prior != null && retained.activeIds.isNotEmpty() && !networkKick &&
                    (prior.presentationOptions() != retained.presentationOptions() || currentActive.any { it !in priorActive })
                previousSettings = retained
                previousCities = cities
                runCatching {
                    // The UI also guarantees the initial kick. KEEP deduplicates these paths;
                    // a later added city still replaces stale all-city work.
                    reconcile(context, networkKick, replace = networkKick && priorActive.isNotEmpty())
                    if (renderOnly) refresh(context, replace = true, cacheOnly = true)
                }.onFailure { Log.w("MeteoCompare/Notif", "Persistent scheduling", it) }
                if (retained.activeIds.isEmpty() || cities.isEmpty() || settings != retained) return@collectLatest
                val p = entry.userPreferencesRepository()
                var previousPreferences: List<Any?>? = null
                combine(listOf(p.observeEnabledModels(), p.observeForecastEngine(), p.observeUnitSystem(),
                    p.observeCustomUnits(), p.observeClockFormatPreference(), p.observeRefreshInterval(), p.observeLanguagePreference())) { it.toList() }
                    .distinctUntilChanged().collect { next ->
                        val previous = previousPreferences
                        if (previous != null) {
                            // Only enabled models and the refresh interval affect network policy.
                            val cacheOnly = previous[0] == next[0] && previous[5] == next[5]
                            runCatching { refresh(context, replace = true, cacheOnly = cacheOnly) }
                                .onFailure { Log.w("MeteoCompare/Notif", "Persistent weather preference refresh", it) }
                        }
                        previousPreferences = next
                    }
            }
        }
    }
}
