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
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

internal object PersistentWeatherScheduler {
    const val PERIODIC = "persistent_weather_periodic"
    const val IMMEDIATE = "persistent_weather_now"
    const val KEY = "favorite_key"
    const val FORCE = "force_refresh"

    fun reconcile(context: Context, kick: Boolean = false, replace: Boolean = false): Operation? {
        if (BuildConfig.BUILD_TYPE == "benchmark") return null
        val store = PersistentWeatherStore(context)
        store.cancelOrphans()
        val settings = store.read()
        val work = WorkManager.getInstance(context)
        if (settings.activeIds.isEmpty()) {
            work.cancelUniqueWork(PERIODIC)
            work.cancelUniqueWork(IMMEDIATE)
            return null
        }
        val periodic = work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PersistentWeatherWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build())
        return if (kick) refresh(context, replace = replace) ?: periodic else periodic
    }

    fun refresh(context: Context, key: String? = null, force: Boolean = false, replace: Boolean = false): Operation? {
        if (BuildConfig.BUILD_TYPE == "benchmark") return null
        val ids = PersistentWeatherStore(context).read().activeIds
        if (ids.isEmpty() || (key != null && key !in ids)) return null
        return WorkManager.getInstance(context).enqueueUniqueWork(
            if (key == null) IMMEDIATE else "$IMMEDIATE:$key",
            // Replace a stale settings-triggered update, but deduplicate explicit taps.
            if (replace && !force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<PersistentWeatherWorker>()
                .setInputData(workDataOf(KEY to key, FORCE to force)).build())
    }

    /** Observe only lightweight preferences; the worker owns all forecast I/O.
     * No immediate kick merely because WorkManager started a new process. */
    fun observeChanges(context: Context, scope: CoroutineScope) {
        scope.launch {
            val entry = EntryPointAccessors.fromApplication(context, WeatherNotificationEntryPoint::class.java)
            val store = PersistentWeatherStore(context)
            var first = true
            combine(store.observe(), entry.cityRepository().observeFavorites()) { settings, cities ->
                settings to cities.filter { persistentCityKey(it.id) in settings.cityIds }
            }.distinctUntilChanged().collectLatest { (settings, cities) ->
                val availableKeys = entry.cityRepository().observeFavorites().first().map { persistentCityKey(it.id) }.toSet()
                val retained = store.update { current ->
                    // A location ID can rotate; only the alias is stored. If the
                    // current location is turned off, remove its notification.
                    current.retainingCities(availableKeys)
                }
                val kick = !first && retained.activeIds.isNotEmpty()
                first = false
                runCatching { reconcile(context, kick, replace = kick) }.onFailure { Log.w("MeteoCompare/Notif", "Persistent scheduling", it) }
                if (retained.activeIds.isEmpty() || cities.isEmpty() || settings != retained) return@collectLatest
                val p = entry.userPreferencesRepository()
                var initial = true
                combine(listOf(p.observeEnabledModels(), p.observeForecastEngine(), p.observeUnitSystem(),
                    p.observeCustomUnits(), p.observeClockFormatPreference(), p.observeRefreshInterval(), p.observeLanguagePreference())) { it.toList() }
                    .distinctUntilChanged().collect {
                        if (!initial) runCatching { refresh(context, replace = true) }.onFailure { Log.w("MeteoCompare/Notif", "Persistent weather preference refresh", it) }
                        initial = false
                    }
            }
        }
    }
}
