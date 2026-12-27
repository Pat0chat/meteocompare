package com.meteocompare.app.data.repository

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.meteocompare.app.core.network.NetworkMonitor
import com.meteocompare.app.data.local.ForecastSampleEntity
import com.meteocompare.app.data.local.MeteoCompareDatabase
import com.meteocompare.app.data.local.ObservationSampleEntity
import com.meteocompare.app.data.remote.ClimateArchiveApi
import com.meteocompare.app.data.remote.ElevationApi
import com.meteocompare.app.data.remote.MetarArchiveApi
import com.meteocompare.app.data.remote.dto.ElevationDto
import com.meteocompare.app.data.remote.PreviousRunsApi
import com.meteocompare.app.data.remote.dto.ArchiveDailyDto
import com.meteocompare.app.data.remote.dto.ArchiveHourlyDto
import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.data.remote.dto.PreviousRunsResponseDto
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.usecase.BootstrapBiasHistoryUseCase
import com.meteocompare.app.domain.usecase.FetchBiasObservationsUseCase
import dagger.Lazy
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Actual Room and AtomicFile, deterministic fake API: no internet or app-wide cache changes. */
class HistoricalWeatherRepositoryTest {
    private val today = LocalDate.of(2026, 12, 12)
    private val city = City("history-test", "Paris", country = "France", latitude = 48.85, longitude = 2.35, timezone = "UTC")
    private val clock = Clock.fixed(Instant.parse("2026-12-12T12:00:00Z"), ZoneOffset.UTC)
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var directory: File
    private lateinit var db: MeteoCompareDatabase
    private lateinit var context: Context
    private lateinit var api: FakeArchive
    private lateinit var previous: FakePrevious
    private lateinit var bias: BiasSampleRepositoryImpl
    private lateinit var repository: HistoricalWeatherRepository

    @Before fun setup() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        directory = File(app.cacheDir, "history-test-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        context = object : ContextWrapper(app) {
            override fun getCacheDir(): File = directory
            override fun getSystemService(name: String): Any? = if (name == Context.CONNECTIVITY_SERVICE) null else super.getSystemService(name)
        }
        db = Room.inMemoryDatabaseBuilder(app, MeteoCompareDatabase::class.java).build()
        api = FakeArchive()
        previous = FakePrevious()
        bias = BiasSampleRepositoryImpl(db.biasSampleDao(), Dispatchers.IO, clock)
        repository = newRepository()
    }

    // No station is ever stored for the test city: the METAR and elevation APIs are never reached.
    private val stationTmax = StationTmaxSource(object : MetarArchiveApi {
        override suspend fun hourly(station: String, startYear: Int, startMonth: Int, startDay: Int,
                                    endYear: Int, endMonth: Int, endDay: Int): okhttp3.ResponseBody = error("unused")
    }, clock)
    private fun newRepository() = HistoricalWeatherRepository(context, api, db.biasSampleDao(), db.forecastEvolutionDao(),
        BootstrapBiasHistoryUseCase(previous, bias, Dispatchers.IO, clock),
        CalibrationPointRepository(context, object : ElevationApi {
            override suspend fun getElevation(latitude: Double, longitude: Double): ElevationDto = error("unused")
        }, stationTmax, clock, Dispatchers.IO),
        NetworkMonitor(context), clock, json, Dispatchers.IO)

    @After fun cleanup() { db.close(); directory.deleteRecursively() }

    @Test fun expanding_and_reopening_only_fetches_missing_days() = runTest {
        assertEquals(3, repository.days(city, 3, true).size)
        assertEquals(5, repository.days(city, 5, true).size)
        assertEquals(3, newRepository().days(city, 3, true).size)
        assertEquals(5, newRepository().days(city, 5, true).size)
        assertEquals(listOf("2026-12-09/2026-12-12", "2026-12-07/2026-12-09"), api.calls)
        assertTrue(api.recentCalls.isEmpty())
    }

    @Test fun bound_date_uses_exact_cached_dates_and_never_fetches_a_stale_window() = runTest {
        repository.days(city, 5, true)
        val requests = api.calls.size
        val stale = repository.days(city, 3, true, boundToday = today.minusDays(1))
        assertEquals(listOf("2026-12-08", "2026-12-09", "2026-12-10"), stale.map { it.date })
        val uncached = repository.days(city.copy(id = "stale-window"), 3, true, boundToday = today.minusDays(1))
        assertTrue(uncached.isEmpty())
        assertEquals(requests, api.calls.size)
        assertTrue(api.recentCalls.isEmpty())
    }

    @Test fun maintenance_trims_active_dates_and_removes_orphan_files_without_network() = runTest {
        repository.days(city, 5, true)
        val orphan = city.copy(id = "orphan-history")
        repository.days(orphan, 3, true)
        val requests = api.calls.size
        HistoricalWeatherRepository.pruneCacheFiles(context, json, listOf(city),
            clock.instant().plusSeconds(28L * 86400).toEpochMilli())
        assertEquals(listOf("2026-12-10", "2026-12-11"), repository.days(city, 5, false).map { it.date })
        assertTrue(repository.days(orphan, 3, false).isEmpty())
        assertEquals(requests, api.calls.size)
        HistoricalWeatherRepository.pruneCacheFiles(context, json, listOf(city),
            clock.instant().plusSeconds(32L * 86400).toEpochMilli())
        assertTrue(repository.days(city, 5, false).isEmpty())
    }

    @Test fun overlapping_requests_share_completed_cache_and_cancellation_does_not_poison_it() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        api.beforeArchive = { entered.complete(Unit); release.await() }
        val first = async { repository.days(city, 3, true) }
        entered.await()
        val waiter = async { repository.days(city, 3, true) }
        release.complete(Unit)
        assertEquals(3, first.await().size)
        assertEquals(3, waiter.await().size)
        assertEquals(1, api.calls.size)
        val another = city.copy(id = "cancel-test")
        val started = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        api.beforeArchive = { started.complete(Unit); never.await() }
        val cancelled = async { repository.days(another, 3, true) }
        started.await(); cancelled.cancelAndJoin()
        api.beforeArchive = {}
        assertEquals(3, repository.days(another, 3, true).size)
        assertEquals(3, api.calls.size)
    }

    @Test fun incomplete_archive_only_falls_back_for_missing_days_and_negative_coverage_is_cached() = runTest {
        api.archiveThrough = today.minusDays(2)
        val days = repository.days(city, 3, true)
        assertEquals(3, days.size)
        assertEquals(HistoricalSource.RECENT_MODEL_ESTIMATE, days.last().source)
        assertEquals(listOf("2026-12-11/2026-12-12"), api.recentCalls)
        newRepository().days(city, 3, true)
        assertEquals(1, api.calls.size)
        assertEquals(1, api.recentCalls.size)
    }

    @Test fun manual_reads_reuse_room_and_complete_previous_runs_need_no_network() = runTest {
        val date = today.minusDays(1)
        val day = date.toEpochDay()
        db.biasSampleDao().insertObservations(BiasVariable.entries.map {
            ObservationSampleEntity(city.id, it.name, day, 0.0, clock.millis())
        })
        db.biasSampleDao().insertForecasts((1..7).flatMap { lead -> BiasVariable.entries.map {
            ForecastSampleEntity(city.id, WeatherModel.GFS.name, it.name, day,
                date.minusDays(lead.toLong()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), 1.0, WeatherModel.GFS.apiKey, leadDay = lead)
        } })
        val days = repository.days(city, 3, false)
        assertEquals(0.0, days.single().precipitation)
        assertEquals(HistoricalSource.CALIBRATION_REFERENCE, days.single().source)
        repository.fetchArchived(city, listOf(WeatherModel.GFS), 1)
        assertEquals(0, previous.calls)
        assertTrue(api.calls.isEmpty())
        assertTrue(api.recentCalls.isEmpty())
        val input = repository.prepareReport(city, date, days.single())
        assertEquals(3, repository.report(input, 1).pairs.size)
        assertEquals(3, repository.report(input, 7).pairs.size)
    }

    @Test fun calibration_reuses_archive_but_browsing_does_not_write_calibration() = runTest {
        val date = today.minusDays(1)
        val day = date.toEpochDay()
        db.biasSampleDao().insertForecast(ForecastSampleEntity(city.id, WeatherModel.GFS.name, "TEMPERATURE", day,
            date.minusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), 1.0, WeatherModel.GFS.apiKey))
        repository.days(city, 3, true)
        assertTrue(db.biasSampleDao().historyReferences(city.id, day, day).isEmpty())
        val worker = FetchBiasObservationsUseCase(api, stationTmax, bias, Dispatchers.IO, Lazy { repository }, clock)
        assertEquals(1, worker(city, today))
        assertEquals(3, db.biasSampleDao().historyReferences(city.id, day, day).size)
        assertEquals(1, api.calls.size)
    }

    @Test fun no_verifiable_previous_runs_does_not_download_reference_window() = runTest {
        repository.fetchArchived(city, listOf(WeatherModel.GFS), 7)
        assertEquals(1, previous.calls)
        assertTrue(api.calls.isEmpty())
    }

    private class FakePrevious : PreviousRunsApi {
        var calls = 0
        override suspend fun getPreviousDayOne(latitude: Double, longitude: Double, models: String, hourly: String,
            timezone: String, startDate: String, endDate: String, windSpeedUnit: String, temperatureUnit: String,
            precipitationUnit: String, timeFormat: String): PreviousRunsResponseDto {
            calls++
            return PreviousRunsResponseDto(timezone = timezone)
        }
    }
    private class FakeArchive : ClimateArchiveApi {
        val calls = mutableListOf<String>()
        val recentCalls = mutableListOf<String>()
        var archiveThrough: LocalDate? = null
        var beforeArchive: suspend () -> Unit = {}
        override suspend fun archive(latitude: Double, longitude: Double, startDate: String, endDate: String, daily: String,
            timezone: String, windSpeedUnit: String, precipitationUnit: String, models: String?, hourly: String?): ArchiveResponseDto {
            calls += "$startDate/$endDate"
            beforeArchive()
            return response(startDate, endDate, archiveThrough)
        }
        override suspend fun recentHistory(latitude: Double, longitude: Double, startDate: String, endDate: String,
            daily: String, timezone: String, models: String, hourly: String?): ArchiveResponseDto {
            recentCalls += "$startDate/$endDate"
            return response(startDate, endDate, null)
        }
        private fun response(start: String, end: String, through: LocalDate?): ArchiveResponseDto {
            val dates = generateSequence(LocalDate.parse(start)) { it.plusDays(1) }.takeWhile { it <= LocalDate.parse(end) && (through == null || it <= through) }.toList()
            val size = dates.size
            return ArchiveResponseDto(48.85, 2.35, "UTC", ArchiveDailyDto(dates.map(LocalDate::toString),
                List(size) { 12.0 }, List(size) { 5.0 }, List(size) { 0.0 }, List(size) { 12.0 },
                List(size) { 20.0 }, List(size) { 3600.0 }, List(size) { 1 },
                apparentMax = List(size) { 11.0 }, apparentMin = List(size) { 4.0 },
                cloudCoverMean = List(size) { 40.0 }, humidityMean = List(size) { 70.0 },
                dewPointMean = List(size) { 3.0 }, pressureMean = List(size) { 1013.0 }, windDirection = List(size) { 90.0 }),
                utcOffsetSeconds = 0, hourly = ArchiveHourlyDto(
                    dates.flatMap { date -> (0..23).map { hour -> date.atTime(hour, 0).toString() } },
                    List(size * 24) { 0.0 }))
        }
    }
}
