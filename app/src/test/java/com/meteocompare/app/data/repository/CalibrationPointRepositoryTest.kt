package com.meteocompare.app.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.content.res.AssetManager
import com.meteocompare.app.data.remote.ElevationApi
import com.meteocompare.app.data.remote.MetarArchiveApi
import com.meteocompare.app.data.remote.dto.ElevationDto
import com.meteocompare.app.domain.model.City
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationPointRepositoryTest {

    private val city = City(id = "1", name = "Paris", country = "France", latitude = 48.857, longitude = 2.352, timezone = "UTC")
    private val clock = Clock.fixed(Instant.parse("2026-07-22T12:00:00Z"), ZoneOffset.UTC)
    private val stored = mutableMapOf<String, String>()
    private val editor = mockk<SharedPreferences.Editor>().also { editor ->
        every { editor.putString(any(), any()) } answers { stored[firstArg()] = secondArg(); editor }
        every { editor.apply() } returns Unit
    }
    private val prefs = mockk<SharedPreferences> {
        every { getString(any(), any()) } answers { stored[firstArg()] }
        every { edit() } returns editor
    }
    // Le Bourget is ~13 km from central Paris, Orly ~19 km.
    private val context = mockk<Context> {
        every { getSharedPreferences(any(), any()) } returns prefs
        every { assets } returns mockk<AssetManager> {
            every { open(any()) } answers { "LFPO\t48.717\t2.384\t88\nLFPB\t48.969\t2.441\t66\n".byteInputStream() }
        }
    }
    private val elevationApi = mockk<ElevationApi> {
        coEvery { getElevation(any(), any()) } returns ElevationDto(elevation = listOf(35.0))
    }
    private val metarApi = mockk<MetarArchiveApi>()
    // Shares the test scheduler, so the pause between two METAR requests is virtual.
    private val scheduler = TestCoroutineScheduler()
    private val repository = CalibrationPointRepository(
        context, elevationApi, StationTmaxSource(metarApi, clock), clock, UnconfinedTestDispatcher(scheduler)
    )

    /** One report per hour over [days] full UTC days ending yesterday. */
    private fun reports(days: Int) = buildString {
        append("station,valid,tmpc\n")
        for (day in 1..days) for (hour in 0..23) {
            append("X,2026-07-%02d %02d:00,20.0\n".format(22 - day, hour))
        }
    }.toResponseBody()

    private fun stationReports(icao: String, days: Int) {
        coEvery { metarApi.hourly(icao, any(), any(), any(), any(), any(), any()) } answers { reports(days) }
    }

    @Test
    fun `the nearest station that reports enough becomes the reference`() = runTest(scheduler) {
        stationReports("LFPB", 20)

        val resolution = repository.resolve(city)

        assertEquals("LFPB", resolution.point.station?.icao)
        assertTrue(resolution.changed)
    }

    @Test
    fun `a station with too few complete days is skipped for the next one`() = runTest(scheduler) {
        stationReports("LFPB", 5)
        stationReports("LFPO", 20)

        assertEquals("LFPO", repository.resolve(city).point.station?.icao)

        // Both verdicts are remembered: the next cycle asks the archive nothing.
        assertEquals("LFPO", repository.resolve(city).point.station?.icao)
        coVerify(exactly = 2) { metarApi.hourly(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `without any reporting station the city keeps the reanalysis`() = runTest(scheduler) {
        stationReports("LFPB", 0)
        stationReports("LFPO", 0)

        val resolution = repository.resolve(city)

        assertNull(resolution.point.station)
        assertFalse(resolution.changed)
    }

    @Test
    fun `an unreachable archive keeps the current reference instead of dropping the station`() = runTest(scheduler) {
        stored["point:1"] = "metar:LFPO"
        coEvery { metarApi.hourly(any(), any(), any(), any(), any(), any(), any()) } throws java.io.IOException("down")

        val resolution = repository.resolve(city)

        assertEquals("LFPO", resolution.point.station?.icao)
        assertFalse(resolution.changed)
    }

    @Test
    fun `a rebuild stays pending until it is committed`() = runTest(scheduler) {
        stationReports("LFPB", 20)
        val point = repository.resolve(city).point

        repository.begin(city, point)
        // Every writer already uses the new point, and the next cycle still rebuilds.
        assertEquals("LFPB", repository.stored(city).station?.icao)
        assertTrue(repository.resolve(city).changed)

        repository.commit(city, point)
        assertFalse(repository.resolve(city).changed)
    }
}
