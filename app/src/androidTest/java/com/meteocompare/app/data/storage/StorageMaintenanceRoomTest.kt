package com.meteocompare.app.data.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.meteocompare.app.data.local.*
import com.meteocompare.app.data.repository.ClimateNormalsRepositoryImpl
import com.meteocompare.app.data.repository.CurrentLocationStore
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class StorageMaintenanceRoomTest {
    @Test fun actualRoomPurgesAgedAndOrphanRowsButKeepsActiveClimateFallbacks() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MeteoCompareDatabase::class.java).build()
        try {
            val now = Instant.parse("2026-12-12T12:00:00Z").toEpochMilli()
            val current = CurrentLocationStore.idFor(100, 200)
            val keep = "keep"
            val orphan = "orphan"
            val active = setOf(keep, current)
            val forecast = db.forecastCacheDao()
            val bias = db.biasSampleDao()
            val evolution = db.forecastEvolutionDao()
            val climate = db.climateNormalDao()
            val forecastCutoff = StorageRetention.cutoff(now, StorageRetention.FORECAST_DAYS)
            val evolutionCutoff = StorageRetention.cutoff(now, StorageRetention.EVOLUTION_DAYS)
            val biasCutoff = StorageRetention.biasCutoff(now)
            forecast.upsertAll(listOf(
                ForecastCacheEntity(keep, "fresh", forecastCutoff, "{}"),
                ForecastCacheEntity(keep, "expired", forecastCutoff - 1, "{}"),
                ForecastCacheEntity(orphan, "fresh", now, "{}"),
                ForecastCacheEntity(current, "fresh", now, "{}")
            ))
            for (id in listOf(keep, orphan, current)) {
                for (date in listOf(biasCutoff - 1, biasCutoff)) {
                    bias.insertForecast(ForecastSampleEntity(id, "GFS", "TEMPERATURE", date, now, 1.0))
                    bias.insertObservation(ObservationSampleEntity(id, "TEMPERATURE", date, 1.0, now))
                }
                evolution.insertAll(listOf(
                    ForecastEvolutionEntity(id, "GFS", "TEMPERATURE", biasCutoff, 1, evolutionCutoff - 1, 1.0),
                    ForecastEvolutionEntity(id, "ENGINE:ADAPTIVE", "TEMPERATURE", biasCutoff, 2, evolutionCutoff, 2.0)
                ))
                for (cacheId in listOf(id, ClimateNormalsRepositoryImpl.cacheCityId(id))) {
                    climate.insertAll(listOf(ClimateNormalEntity(cacheId, 1, 1, 10.0, 2.0, computedAt = 1L)))
                }
            }
            repeat(2) { StorageMaintenance.pruneDatabase(db, active, now) }
            assertEquals(setOf(keep, current), forecast.storedCityIds().toSet())
            assertEquals(listOf("fresh"), forecast.getForCity(keep).map { it.modelKey })
            assertEquals(listOf(keep), bias.storedCityIds())
            assertEquals(1, bias.historyForecastsAllLeads(keep, biasCutoff - 1, biasCutoff).size)
            assertEquals(1, bias.historyReferences(keep, biasCutoff - 1, biasCutoff).size)
            assertEquals(listOf(keep), evolution.storedCityIds())
            assertEquals(listOf("ENGINE:ADAPTIVE"), evolution.verificationSnapshots(keep, biasCutoff, now + 1).map { it.modelKey })
            assertEquals(setOf(keep, ClimateNormalsRepositoryImpl.cacheCityId(keep)), climate.storedCityIds().toSet())
            StorageMaintenance.pruneDatabase(db, emptySet(), now)
            assertTrue(forecast.storedCityIds().isEmpty())
            assertTrue(bias.storedCityIds().isEmpty())
            assertTrue(evolution.storedCityIds().isEmpty())
            assertTrue(climate.storedCityIds().isEmpty())
        } finally { db.close() }
    }
}
