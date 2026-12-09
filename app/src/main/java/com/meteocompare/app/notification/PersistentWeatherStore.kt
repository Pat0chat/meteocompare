package com.meteocompare.app.notification

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.meteocompare.app.data.repository.CurrentLocationStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal fun persistentCityKey(id: String): String =
    if (CurrentLocationStore.isCurrentCity(id)) CurrentLocationStore.WIDGET_CITY_ID else id

/** Device-local opt-in, excluded by the existing backup allowlist. */
internal class PersistentWeatherStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("persistent_weather", Context.MODE_PRIVATE)

    fun read(): PersistentWeatherSettings = synchronized(lock) {
        PersistentWeatherSettings(
            enabled = prefs.getBoolean("enabled", false),
            cityIds = prefs.getStringSet("cities", emptySet()).orEmpty().filterNot(CurrentLocationStore::isCurrentCity).toSet(),
            temperatureIcon = prefs.getBoolean("temperature_icon", true),
            hourly = prefs.getBoolean("hourly", true),
            convergence = prefs.getBoolean("convergence", true)
        )
    }

    fun observe() = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.map { read() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun update(transform: (PersistentWeatherSettings) -> PersistentWeatherSettings): PersistentWeatherSettings = synchronized(lock) {
        val previous = read()
        val requested = transform(previous)
        val next = requested.copy(cityIds = requested.cityIds.map(::persistentCityKey).toSet())
        if (next != previous) {
            prefs.edit {
                putBoolean("enabled", next.enabled)
                putStringSet("cities", next.cityIds)
                putBoolean("temperature_icon", next.temperatureIcon)
                putBoolean("hourly", next.hourly)
                putBoolean("convergence", next.convergence)
            }
            (previous.activeIds - next.activeIds).forEach { key ->
                cancel(key)
                PersistentWeatherWorker.forget(key)
                runCatching { androidx.work.WorkManager.getInstance(app).cancelUniqueWork("${PersistentWeatherScheduler.IMMEDIATE}:$key") }
            }
        }
        next
    }

    /** Serialize post and opt-out so an in-flight fetch cannot resurrect a dismissed notification. */
    fun postIfCurrent(key: String, expected: PersistentWeatherSettings, post: () -> Unit) = synchronized(lock) {
        val current = read()
        if (key in current.activeIds && current == expected) post()
    }

    fun cancelOrphans() = synchronized(lock) {
        val expected = read().activeIds.map(::tag).toSet()
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.id == NOTIFICATION_ID && it.tag?.startsWith("persistent_weather:") == true && it.tag !in expected }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    private fun cancel(key: String) {
        app.getSystemService(NotificationManager::class.java).cancel(tag(key), NOTIFICATION_ID)
    }

    companion object {
        private val lock = Any()
        const val NOTIFICATION_ID = 69
        fun tag(key: String) = "persistent_weather:$key"
    }
}
