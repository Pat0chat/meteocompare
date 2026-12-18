package com.meteocompare.app.data.repository

import android.content.Context
import com.meteocompare.app.core.network.ApiResult
import com.meteocompare.app.core.network.NetworkMonitor
import com.meteocompare.app.data.local.ClimateNormalDao
import com.meteocompare.app.data.local.ClimateNormalEntity
import com.meteocompare.app.data.remote.ClimateArchiveApi
import com.meteocompare.app.data.remote.dto.ArchiveDailyDto
import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.DayNormals
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ClimateNormalsCacheConsolidationTest {
    private val city = City("paris", "Paris", country = "France", latitude = 48.86, longitude = 2.35, timezone = "Europe/Paris")
    private val clock = Clock.fixed(Instant.parse("2026-07-01T00:00:00Z"), ZoneOffset.UTC)
    private val cacheId = ClimateNormalsRepositoryImpl.cacheCityId(city.id)
    private fun row(id: String = cacheId, month: Int = 1, day: Int = 1, high: Double = 20.0, low: Double = 10.0,
        time: Long = clock.millis()) = ClimateNormalEntity(id, month, day, high, low, computedAt = time)

    private class Dao : ClimateNormalDao {
        val rows = mutableMapOf<String, List<ClimateNormalEntity>>()
        var replacements = 0
        override suspend fun storedCityIds(): List<String> = rows.filterValues { it.isNotEmpty() }.keys.toList()
        override suspend fun getForCity(cityId: String) = rows[cityId].orEmpty()
        override suspend fun getOldestComputedAt(cityId: String) = rows[cityId]?.minOfOrNull { it.computedAt }
        override suspend fun replaceForCity(cityId: String, normals: List<ClimateNormalEntity>) {
            replacements++
            rows[cityId] = normals
        }
        override suspend fun deleteForCity(cityId: String) { rows.remove(cityId) }
        override suspend fun insertAll(items: List<ClimateNormalEntity>) {
            for ((id, records) in items.groupBy { it.cityId }) rows[id] = records
        }
    }

    private class Api : ClimateArchiveApi {
        override suspend fun recentHistory(latitude: Double, longitude: Double, startDate: String, endDate: String,
            daily: String, timezone: String, models: String, hourly: String?): ArchiveResponseDto = error("Not used for climate normals")
        var calls = 0
        var complete = false
        override suspend fun archive(latitude: Double, longitude: Double, startDate: String, endDate: String,
            daily: String, timezone: String, windSpeedUnit: String, precipitationUnit: String, models: String?, hourly: String?): ArchiveResponseDto {
            calls++
            assertEquals("era5", models)
            assertEquals("2016-01-01", startDate)
            assertEquals("2025-12-31", endDate)
            val start = LocalDate.parse(startDate)
            val end = LocalDate.parse(endDate)
            val dates = if (complete) generateSequence(start) { it.plusDays(1).takeIf { d -> d <= end } }.toList() else listOf(start)
            return ArchiveResponseDto(latitude, longitude, "Europe/Paris", ArchiveDailyDto(dates.map(LocalDate::toString),
                List(dates.size) { 25.0 }, List(dates.size) { 15.0 }))
        }
    }

    private fun repo(dao: Dao, api: Api, online: Boolean): ClimateNormalsRepositoryImpl {
        val network = mockk<NetworkMonitor> { every { isOnline() } returns online }
        return ClimateNormalsRepositoryImpl(api, dao, network, mockk<Context>(relaxed = true), clock, Dispatchers.Unconfined, Dispatchers.Unconfined)
    }

    @Test fun `stored city ids match distinct persisted rows after removal and empty replacement`() = runBlocking {
        val dao = Dao()
        dao.insertAll(listOf(row(), row(day = 2), row(id = city.id)))
        assertEquals(setOf(cacheId, city.id), dao.storedCityIds().toSet())
        assertEquals(2, dao.storedCityIds().size)
        dao.replaceForCity(cacheId, emptyList())
        assertEquals(listOf(city.id), dao.storedCityIds())
        dao.deleteForCity(city.id)
        assertTrue(dao.storedCityIds().isEmpty())
    }

    @Test fun `fresh valid partial cache stays usable without network call`() = runBlocking {
        val dao = Dao().apply { rows[cacheId] = listOf(row()) }
        val api = Api()
        val result = repo(dao, api, true).getNormalsForCity(city) as ApiResult.Success<List<DayNormals>>
        assertEquals(1, result.data.size)
        assertEquals(0, api.calls)
    }

    @Test fun `invalid cached rows are ignored offline without losing valid rows`() = runBlocking {
        val dao = Dao().apply { rows[cacheId] = listOf(row(), row(day = 2, high = 71.0), row(day = 3, high = 1.0, low = 2.0), row(month = 2, day = 30)) }
        val api = Api()
        val result = repo(dao, api, false).getNormalsForCity(city) as ApiResult.Success<List<DayNormals>>
        assertEquals(1, result.data.size)
        assertEquals(20.0, result.data.single().tempMaxNormal, 0.0)
        assertEquals(0, api.calls)
        assertEquals(0, dao.replacements)
    }

    @Test fun `legacy fallback survives incomplete archive without replacing cache`() = runBlocking {
        val dao = Dao().apply { rows[city.id] = listOf(row(id = city.id)) }
        val api = Api()
        val result = repo(dao, api, true).getNormalsForCity(city) as ApiResult.Success<List<DayNormals>>
        assertEquals(20.0, result.data.single().tempMaxNormal, 0.0)
        assertEquals(1, api.calls)
        assertEquals(0, dao.replacements)
        assertTrue(city.id in dao.rows)
    }

    @Test fun `invalid fresh cache triggers refresh and only accepted archive replaces it`() = runBlocking {
        val dao = Dao().apply { rows[cacheId] = listOf(row(), row(day = 2, low = -101.0)) }
        val api = Api().apply { complete = true }
        val result = repo(dao, api, true).getNormalsForCity(city) as ApiResult.Success<List<DayNormals>>
        assertEquals(366, result.data.size)
        assertEquals(1, api.calls)
        assertEquals(1, dao.replacements)
        assertTrue(dao.rows.getValue(cacheId).all { it.tempMaxNormal == 25.0 && it.tempMinNormal == 15.0 })
    }

    @Test fun `stale cache is preserved when a refresh is incomplete`() = runBlocking {
        val old = row(time = clock.millis() - 181L * 24 * 60 * 60 * 1000)
        val dao = Dao().apply { rows[cacheId] = listOf(old) }
        val api = Api()
        val result = repo(dao, api, true).getNormalsForCity(city) as ApiResult.Success<List<DayNormals>>
        assertEquals(20.0, result.data.single().tempMaxNormal, 0.0)
        assertEquals(1, api.calls)
        assertEquals(0, dao.replacements)
        assertEquals(listOf(old), dao.rows[cacheId])
    }

    @Test fun `offline cache without any valid reference returns an error`() = runBlocking {
        val dao = Dao().apply { rows[cacheId] = listOf(row(high = Double.NaN)) }
        val api = Api()
        assertTrue(repo(dao, api, false).getNormalsForCity(city) is ApiResult.Error)
        assertEquals(0, api.calls)
    }
}
