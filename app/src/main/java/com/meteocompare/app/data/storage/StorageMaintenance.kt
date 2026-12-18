package com.meteocompare.app.data.storage

import android.content.Context
import android.os.StatFs
import android.util.Log
import androidx.core.content.edit as editSharedPreferences
import androidx.room.withTransaction
import com.meteocompare.app.BuildConfig
import com.meteocompare.app.data.local.MeteoCompareDatabase
import com.meteocompare.app.data.repository.ClimateNormalsRepositoryImpl
import com.meteocompare.app.data.repository.CurrentLocationStore
import com.meteocompare.app.data.repository.HistoricalWeatherRepository
import com.meteocompare.app.data.repository.isVigilanceDepartmentStillUsed
import com.meteocompare.app.data.repository.locationKey
import com.meteocompare.app.data.repository.marineDataStore
import com.meteocompare.app.data.repository.readStorageCities
import com.meteocompare.app.data.repository.vigilanceDataStore
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.storageWrites
import com.meteocompare.app.notification.NotificationDedupStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@Singleton
internal class StorageMaintenance @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val database: MeteoCompareDatabase,
    private val json: Json,
    private val clock: Clock
) {
    /** No network, no fallback roster. A failed preference read aborts destructive cleanup. */
    suspend fun prune() = withContext(Dispatchers.IO) {
        storageWrites.exclusive {
            val cities = readStorageCities(context, json)
            val active = cities.mapTo(mutableSetOf(), City::id)
            reconcile(active)
            val now = clock.millis()
            var failure: Exception? = null
            suspend fun stage(name: String, block: suspend () -> Unit) {
                try { block() } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w("MeteoCompare/Storage", "Maintenance stage failed: $name", error)
                    if (failure == null) failure = error
                }
            }
            stage("database") { if (context.getDatabasePath(DB_NAME).isFile) pruneDatabase(database, active, now) }
            stage("history") { HistoricalWeatherRepository.pruneCacheFiles(context, json, cities, now) }
            stage("daily-consensus") { com.meteocompare.app.ui.citydetail.PastForecastStore.prune(context, cities, java.time.Instant.ofEpochMilli(now)) }
            stage("preferences") { prunePreferences(cities, now) }
            stage("notifications") { NotificationDedupStore(context).pruneExpired(clock.instant()) }
            if (BuildConfig.DEBUG && context.getDatabasePath(DB_NAME).isFile) stage("diagnostics") { logDatabaseStats() }
            failure?.let { throw it }
        }
    }

    private suspend fun prunePreferences(cities: List<City>, now: Long) {
        val ids = cities.mapTo(mutableSetOf(), City::id)
        // UV keys are coordinates; two favorites may share exactly the same grid.
        val uvKeys = cities.filterNot { CurrentLocationStore.isCurrentCity(it.id) }.mapTo(mutableSetOf(), ::locationKey)
        val uv = context.getSharedPreferences("uv_forecast_cache_v1", Context.MODE_PRIVATE)
        val values = uv.all.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()
        val evict = cacheEvictions(values, json, "fetchedAtMs", now, StorageRetention.UV_DAYS,
            StorageRetention.LOCATION_CACHE_COUNT, maintenance = true) { it in uvKeys }
        if (evict.isNotEmpty()) uv.editSharedPreferences { evict.forEach { remove(it) } }
        context.marineDataStore.edit { prefs ->
            prefs.pruneCache("marine_", json, "fetchedAtEpochMs", now, StorageRetention.MARINE_DAYS,
                StorageRetention.LOCATION_CACHE_COUNT, maintenance = true) { it.removePrefix("marine_") in ids }
        }
        context.vigilanceDataStore.edit { prefs ->
            prefs.pruneCache("vigilance_", json, "fetchedAtEpochMs", now, StorageRetention.VIGILANCE_DAYS,
                StorageRetention.VIGILANCE_CACHE_COUNT, maintenance = true) {
                val department = it.removePrefix("vigilance_").substringBeforeLast('_')
                isVigilanceDepartmentStillUsed(department, cities)
            }
        }
    }

    /** Weekly, charging + device-idle only. Never invoke VACUUM from a transaction. */
    suspend fun compactIfWorthwhile() = withContext(Dispatchers.IO) {
        storageWrites.exclusive {
            val power = context.getSystemService(android.os.PowerManager::class.java)
            if (power?.isInteractive != false) return@exclusive
            val path = context.getDatabasePath(DB_NAME)
            if (!path.isFile) return@exclusive
            val db = database.openHelper.writableDatabase
            fun pragma(name: String): Long = db.query("PRAGMA $name").use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            }
            val pageCount = pragma("page_count")
            val pageSize = pragma("page_size")
            val free = pragma("freelist_count")
            val available = StatFs(path.parentFile!!.absolutePath).availableBytes
            val compact = StorageRetention.shouldCompact(pageCount, free, pageSize, available)
            val largeWal = java.io.File(path.path + "-wal").length() >= StorageRetention.COMPACT_MIN_BYTES
            if (!compact && !largeWal) return@exclusive
            // Avoid a long checkpoint wait when readers are still active. The weekly worker
            // can try again on a different idle window. VACUUM reuses the same DB connection.
            val ready = db.query("PRAGMA wal_checkpoint(PASSIVE)").use { cursor ->
                cursor.moveToFirst() && cursor.getInt(0) == 0 && cursor.getInt(1) == cursor.getInt(2)
            }
            if (!ready) return@exclusive
            if (compact) db.execSQL("VACUUM")
            db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            if (BuildConfig.DEBUG) logDatabaseStats()
        }
    }

    private fun logDatabaseStats() {
        val path = context.getDatabasePath(DB_NAME)
        val db = database.openHelper.readableDatabase
        fun pragma(name: String): Long = db.query("PRAGMA $name").use { if (it.moveToFirst()) it.getLong(0) else 0L }
        val counts = TABLES.joinToString { table ->
            val count = db.query("SELECT COUNT(*) FROM $table").use { if (it.moveToFirst()) it.getLong(0) else 0L }
            "$table=$count"
        }
        Log.d("MeteoCompare/Storage", "dbBytes=${path.length()} walBytes=${java.io.File(path.path + "-wal").length()} " +
            "pages=${pragma("page_count")} pageSize=${pragma("page_size")} freePages=${pragma("freelist_count")} $counts")
    }

    companion object {
        private const val DB_NAME = "meteocompare.db"
        private val TABLES = listOf("forecast_cache", "forecast_samples", "observation_samples", "forecast_evolution_samples", "climate_normals")

        /** Also callable by real Room tests; all age and orphan deletes are atomic. */
        internal suspend fun pruneDatabase(database: MeteoCompareDatabase, active: Set<String>, now: Long) = database.withTransaction {
            val forecast = database.forecastCacheDao()
            val bias = database.biasSampleDao()
            val evolution = database.forecastEvolutionDao()
            val climate = database.climateNormalDao()
            forecast.deleteOlderThan(StorageRetention.cutoff(now, StorageRetention.FORECAST_DAYS))
            bias.purgeForecastsBefore(StorageRetention.biasCutoff(now))
            bias.purgeObservationsBefore(StorageRetention.biasCutoff(now))
            evolution.purgeCapturedBefore(StorageRetention.cutoff(now, StorageRetention.EVOLUTION_DAYS))
            forecast.storedCityIds().filterNot { it in active }.forEach { forecast.deleteForCity(it) }
            bias.storedCityIds().filterNot { it in active && !CurrentLocationStore.isCurrentCity(it) }.forEach {
                bias.deleteForecastsForCity(it)
                bias.deleteObservationsForCity(it)
            }
            evolution.storedCityIds().filterNot { it in active && !CurrentLocationStore.isCurrentCity(it) }.forEach { evolution.deleteForCity(it) }
            val climateIds = active.filterNot { CurrentLocationStore.isCurrentCity(it) }.flatMap {
                listOf(it, ClimateNormalsRepositoryImpl.cacheCityId(it))
            }.toSet()
            climate.storedCityIds().filterNot { it in climateIds }.forEach { climate.deleteForCity(it) }
        }
    }
}
