package com.meteocompare.app.domain.usecase

import com.meteocompare.app.data.remote.ClimateArchiveApi
import com.meteocompare.app.data.remote.MetarArchiveApi
import com.meteocompare.app.data.repository.HistoricalWeatherRepository
import com.meteocompare.app.data.repository.StationTmaxSource
import dagger.Lazy
import com.meteocompare.app.data.remote.dto.ArchiveDailyDto
import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.domain.model.BiasVariable
import com.meteocompare.app.domain.model.CalibrationPoint
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.MetarStation
import com.meteocompare.app.domain.repository.BiasSampleRepository
import com.meteocompare.app.domain.repository.ObservationBiasRecord
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class FetchBiasObservationsUseCaseTest {

    private lateinit var api: ClimateArchiveApi
    private lateinit var metarApi: MetarArchiveApi
    private lateinit var repository: BiasSampleRepository
    private lateinit var history: HistoricalWeatherRepository
    private lateinit var useCase: FetchBiasObservationsUseCase

    private val city = City(
        id = "1",
        name = "Paris",
        country = "France",
        latitude = 48.85,
        longitude = 2.35,
        timezone = "Europe/Paris"
    )
    private val today = LocalDate.of(2026, 7, 15)

    @Before
    fun setUp() {
        api = mockk()
        metarApi = mockk()
        repository = mockk(relaxed = true)
        history = mockk()
        coEvery { history.cachedCalibrationReferences(any(), any(), any()) } returns emptyList()
        coEvery { repository.recordObservations(any()) } coAnswers {
            firstArg<List<ObservationBiasRecord>>().forEach { record ->
                repository.recordObservation(
                    record.cityId, record.variable, record.targetDate, record.value
                )
            }
        }
        useCase = FetchBiasObservationsUseCase(
            archiveApi = api,
            stationTmaxSource = StationTmaxSource(metarApi, java.time.Clock.systemUTC()),
            biasRepository = repository,
            io = Dispatchers.Unconfined,
            history = Lazy { history }
        )
        coEvery {
            repository.earliestMissingReferenceDate(any(), any())
        } returns today.minusDays(30)
    }

    @Test
    fun `cached historical reference completes calibration without archive HTTP`() = runTest {
        val date = today.minusDays(1)
        coEvery { repository.earliestMissingReferenceDate(city.id, date) } returnsMany listOf(date, null)
        val record = ObservationBiasRecord(city.id, BiasVariable.TEMPERATURE, date, 15.0, java.time.Instant.EPOCH)
        coEvery { history.cachedCalibrationReferences(city, date, date) } returns listOf(record)
        assertEquals(1, useCase(city, today))
        coVerify(exactly = 1) { repository.recordObservations(listOf(record)) }
        coVerify(exactly = 0) { api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `aucune prévision capturée ne déclenche aucun appel archive`() = runTest {
        coEvery {
            repository.earliestMissingReferenceDate(city.id, today.minusDays(1))
        } returns null

        assertEquals(0, useCase(city, today))

        coVerify(exactly = 0) {
            api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `une série optionnelle absente ne bloque pas les autres observations`() = runTest {
        coEvery {
            api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns ArchiveResponseDto(
            latitude = city.latitude,
            longitude = city.longitude,
            timezone = "Europe/Paris",
            daily = ArchiveDailyDto(
                time = listOf("2026-07-13", "2026-07-14"),
                tempMax = listOf(25.0, 26.0),
                tempMin = listOf(15.0, 16.0),
                precipSum = null,
                windSpeedMax = listOf(20.0, 22.0)
            )
        )

        val recordedDays = useCase(city, today)

        assertEquals(2, recordedDays)
        coVerify(exactly = 2) {
            repository.recordObservation(city.id, BiasVariable.TEMPERATURE, any(), any())
        }
        coVerify(exactly = 0) {
            repository.recordObservation(city.id, BiasVariable.PRECIPITATION, any(), any())
        }
        coVerify(exactly = 2) {
            repository.recordObservation(city.id, BiasVariable.WIND_SPEED, any(), any())
        }
    }

    @Test
    fun `listes partielles sont traitées indépendamment`() = runTest {
        coEvery {
            api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns ArchiveResponseDto(
            latitude = city.latitude,
            longitude = city.longitude,
            timezone = "Europe/Paris",
            daily = ArchiveDailyDto(
                time = listOf("2026-07-12", "2026-07-13", "2026-07-14"),
                tempMax = listOf(24.0),
                tempMin = emptyList(),
                precipSum = listOf(0.0, 1.0, 2.0),
                windSpeedMax = listOf(18.0, 19.0)
            )
        )

        val recordedDays = useCase(city, today)

        assertEquals(3, recordedDays)
        coVerify(exactly = 1) {
            repository.recordObservation(city.id, BiasVariable.TEMPERATURE, any(), any())
        }
        coVerify(exactly = 3) {
            repository.recordObservation(city.id, BiasVariable.PRECIPITATION, any(), any())
        }
        coVerify(exactly = 2) {
            repository.recordObservation(city.id, BiasVariable.WIND_SPEED, any(), any())
        }
    }

    @Test
    fun `references physiques invalides ne sont pas persistees`() = runTest {
        coEvery {
            api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns ArchiveResponseDto(
            latitude = city.latitude,
            longitude = city.longitude,
            timezone = "Europe/Paris",
            daily = ArchiveDailyDto(
                time = listOf("2026-07-14"),
                tempMax = listOf(Double.NaN),
                tempMin = listOf(15.0),
                precipSum = listOf(-1.0),
                windSpeedMax = listOf(-5.0)
            )
        )

        assertEquals(0, useCase(city, today))
        coVerify(exactly = 0) { repository.recordObservation(any(), any(), any(), any()) }
    }

    @Test
    fun `la première référence manquante pilote le début du delta`() = runTest {
        coEvery {
            repository.earliestMissingReferenceDate(city.id, today.minusDays(1))
        } returns LocalDate.of(2026, 7, 11)
        coEvery {
            api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns emptyArchive()

        useCase(city, today)

        coVerify(exactly = 1) {
            api.archive(
                latitude = city.latitude,
                longitude = city.longitude,
                startDate = "2026-07-11",
                endDate = "2026-07-14",
                daily = ClimateArchiveApi.BIAS_DAILY_VARS,
                timezone = "Europe/Paris",
                windSpeedUnit = any(),
                precipitationUnit = any()
            )
        }
    }

    @Test
    fun `une référence ancienne manquante est bornée à trente jours`() = runTest {
        coEvery {
            repository.earliestMissingReferenceDate(city.id, today.minusDays(1))
        } returns today.minusDays(60)
        coEvery {
            api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns emptyArchive()

        useCase(city, today)

        coVerify(exactly = 1) {
            api.archive(
                latitude = city.latitude,
                longitude = city.longitude,
                startDate = "2026-06-15",
                endDate = "2026-07-14",
                daily = ClimateArchiveApi.BIAS_DAILY_VARS,
                timezone = "Europe/Paris",
                windSpeedUnit = any(),
                precipitationUnit = any()
            )
        }
    }

    @Test
    fun `toutes les références complètes évitent l'appel archive`() = runTest {
        coEvery {
            repository.earliestMissingReferenceDate(city.id, today.minusDays(1))
        } returns null

        assertEquals(0, useCase(city, today))

        coVerify(exactly = 0) {
            api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    private val orly = MetarStation("LFPO", 48.717, 2.384, 88.0)
    private val orlySite = CalibrationPoint.of(city, orly).site(city)

    @Test
    fun `with a station Tmax comes from METAR and the rest from the reanalysis at the same point`() = runTest {
        coEvery {
            repository.earliestMissingReferenceDate(city.id, today.minusDays(1))
        } returns LocalDate.of(2026, 7, 13)
        coEvery {
            api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns stationArchive()
        coEvery {
            metarApi.hourly("LFPO", 2026, 7, 12, 2026, 7, 16)
        } returns metarFixture().toResponseBody()

        assertEquals(2, useCase(orlySite, today, orly))

        coVerify(exactly = 1) {
            api.archive(
                latitude = orly.latitude,
                longitude = orly.longitude,
                startDate = "2026-07-13",
                endDate = "2026-07-14",
                daily = any(),
                timezone = any(),
                windSpeedUnit = any(),
                precipitationUnit = any()
            )
        }
        // The fixture only has enough hours on the 13th: the 14th stays without Tmax, with no fallback.
        coVerify(exactly = 1) {
            repository.recordObservation(city.id, BiasVariable.TEMPERATURE, LocalDate.of(2026, 7, 13), 29.5)
        }
        coVerify(exactly = 1) { repository.recordObservation(city.id, BiasVariable.TEMPERATURE, any(), any()) }
        coVerify(exactly = 2) { repository.recordObservation(city.id, BiasVariable.PRECIPITATION, any(), any()) }
        coVerify(exactly = 2) { repository.recordObservation(city.id, BiasVariable.WIND_SPEED, any(), any()) }
        // The popup's cached archive is the reanalysis at the city: never copied into a station history.
        coVerify(exactly = 0) { history.cachedCalibrationReferences(any(), any(), any()) }
    }

    @Test
    fun `a METAR outage leaves Tmax empty without falling back to the reanalysis`() = runTest {
        coEvery {
            repository.earliestMissingReferenceDate(city.id, today.minusDays(1))
        } returns LocalDate.of(2026, 7, 13)
        coEvery {
            api.archive(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns stationArchive()
        coEvery { metarApi.hourly(any(), any(), any(), any(), any(), any(), any()) } throws
            java.io.IOException("HTTP 429")

        assertEquals(2, useCase(orlySite, today, orly))

        coVerify(exactly = 0) { repository.recordObservation(city.id, BiasVariable.TEMPERATURE, any(), any()) }
        coVerify(exactly = 2) { repository.recordObservation(city.id, BiasVariable.PRECIPITATION, any(), any()) }
    }

    private fun metarFixture(): String =
        requireNotNull(javaClass.classLoader?.getResource("metar/lfpo_hourly.csv")).readText()

    private fun stationArchive() = ArchiveResponseDto(
        latitude = 48.717,
        longitude = 2.384,
        timezone = "Europe/Paris",
        daily = ArchiveDailyDto(
            time = listOf("2026-07-13", "2026-07-14"),
            tempMax = listOf(10.0, 10.0),
            tempMin = listOf(5.0, 5.0),
            precipSum = listOf(0.0, 3.0),
            windSpeedMax = listOf(12.0, 14.0)
        )
    )

    private fun emptyArchive() = ArchiveResponseDto(
        latitude = city.latitude,
        longitude = city.longitude,
        timezone = "Europe/Paris",
        daily = ArchiveDailyDto(
            time = emptyList(),
            tempMax = emptyList(),
            tempMin = emptyList(),
            precipSum = emptyList(),
            windSpeedMax = emptyList()
        )
    )
}
