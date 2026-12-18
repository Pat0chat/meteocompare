package com.meteocompare.app.ui.citydetail

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.storageWrites
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PastForecastStoreTest {
    @Test fun archiveSurvivesReopenIsLocationSpecificAndIsPruned() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(app.cacheDir, "past-forecast-test-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(app) { override fun getNoBackupFilesDir(): File = dir }
        val city = City("past-forecast-test-${System.nanoTime()}", "Test", country = "FR", latitude = 48.0, longitude = 2.0, timezone = "UTC")
        val issue = LocalDate.of(2026, 12, 16)
        val target = issue.plusDays(1)
        val capture = Instant.parse("2026-12-16T12:00:00Z")
        val clock = Clock.fixed(capture, ZoneOffset.UTC)
        val point = SimplifiedTimelinePoint(date = target, tempMaxC = 12.0, precipitationMm = 0.0, consensusPercent = 88)
        storageWrites.exclusive { include(city.id) }
        try {
            PastForecastStore.record(context, city, capture.minusSeconds(60), capture, listOf(point), emptyMap(), emptyMap(), clock)
            val result = PastForecastStore.days(context, city, target.plusDays(1), 5)
            assertEquals(point, result.single().point)
            assertTrue(PastForecastStore.days(context, city.copy(latitude = 49.0), target.plusDays(1), 5).isEmpty())
            assertTrue(PastForecastStore.days(context, city.copy(timezone = "Europe/Paris"), target.plusDays(1), 5).isEmpty())
            val file = File(dir, "daily-consensus-v1").listFiles()!!.single()
            assertTrue(file.length() <= PastForecastPolicy.MAX_CITY_BYTES)
            val originalBytes = file.readBytes()
            PastForecastStore.record(context, city, capture.minusSeconds(60), capture, listOf(point), emptyMap(), emptyMap(), clock)
            assertArrayEquals(originalBytes, file.readBytes())
            file.writeText("invalid JSON")
            assertTrue(runCatching { PastForecastStore.days(context, city, target.plusDays(1), 5) }.exceptionOrNull() is java.io.IOException)
            file.writeBytes(originalBytes)
            storageWrites.exclusive { PastForecastStore.prune(context, listOf(city), capture.plusSeconds(86400L * 10)) }
            assertTrue(PastForecastStore.days(context, city, target.plusDays(10), 5).isEmpty())
            assertFalse(file.exists())
        } finally {
            storageWrites.exclusive { exclude(city.id); PastForecastStore.clearCity(context, city.id) }
            dir.deleteRecursively()
        }
    }
    @Test fun globalArchiveBudgetEvictsOldCityFiles() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(app.cacheDir, "past-budget-test-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(app) { override fun getNoBackupFilesDir(): File = dir }
        val cities = (0..PastForecastPolicy.MAX_CITIES).map { index ->
            City("past-budget-${dir.name}-$index", "Test", country = "FR", latitude = 48.0, longitude = 2.0, timezone = "UTC")
        }
        val capture = Instant.parse("2026-12-16T12:00:00Z")
        val clock = Clock.fixed(capture, ZoneOffset.UTC)
        val point = SimplifiedTimelinePoint(date = LocalDate.of(2026, 12, 17), tempMaxC = 12.0)
        storageWrites.exclusive { cities.forEach { include(it.id) } }
        try {
            cities.forEach { city ->
                PastForecastStore.record(context, city, capture.minusSeconds(60), capture, listOf(point), emptyMap(), emptyMap(), clock)
            }
            val files = File(dir, "daily-consensus-v1").listFiles().orEmpty()
            assertEquals(PastForecastPolicy.MAX_CITIES, files.size)
            assertTrue(files.all { it.length() <= PastForecastPolicy.MAX_CITY_BYTES })
            assertTrue(files.sumOf { it.length() } <= PastForecastPolicy.MAX_CITY_BYTES.toLong() * PastForecastPolicy.MAX_CITIES)
        } finally {
            storageWrites.exclusive { cities.forEach { exclude(it.id); PastForecastStore.clearCity(context, it.id) } }
            dir.deleteRecursively()
        }
    }
}
