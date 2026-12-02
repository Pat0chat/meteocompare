package com.meteocompare.app.data.mapper

import com.meteocompare.app.data.remote.dto.DailyDto
import com.meteocompare.app.data.remote.dto.ForecastResponseDto
import com.meteocompare.app.data.remote.dto.HourlyDto
import com.meteocompare.app.domain.model.WeatherModel
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ForecastMapperTest {

    private lateinit var mapper: ForecastMapper

    @Before
    fun setUp() {
        mapper = ForecastMapper()
    }

    @Test
    fun `CAPE aligns to valid timestamps and rejects corrupt values without dropping model`() {
        val dto = ForecastResponseDto(timezone = "UTC", hourly = HourlyDto(
            time = listOf("2026-07-23T12:00", "invalid", "2026-07-23T14:00", "2026-07-23T15:00", "2026-07-23T16:00"),
            temperature2m = listOf(25.0, 26.0, 27.0, 28.0, 29.0),
            cape = listOf(0.0, 1000.0, 2000.0, -1.0, Double.NaN)
        ))
        val hourly = mapper.toSeries(WeatherModel.GFS, dto).hourly
        assertEquals(listOf(25.0, 27.0, 28.0, 29.0), hourly.temperature2m)
        assertEquals(listOf(0.0, 2000.0, null, null), hourly.cape)
        assertEquals(List<Double?>(4) { null }, mapper.toSeries(WeatherModel.GFS,
            dto.copy(hourly = dto.hourly!!.copy(cape = null))).hourly.cape)
    }

    @Test
    fun `apparent temperature is aligned and invalid values are rejected`() {
        val dto = ForecastResponseDto(
            timezone = "UTC",
            hourly = HourlyDto(
                time = listOf("2026-07-23T12:00", "bad-timestamp", "2026-07-23T14:00"),
                temperature2m = listOf(25.0, 26.0, 27.0),
                apparentTemperature = listOf(21.5, 99.0, Double.NaN)
            )
        )
        val result = mapper.toSeries(WeatherModel.GFS, dto)
        assertEquals(2, result.hourly.timestamps.size)
        assertEquals(listOf(21.5, null), result.hourly.apparentTemperature)
    }

    @Test
    fun `humidity and dew point are aligned and physically sanitized`() {
        val dto = ForecastResponseDto(
            timezone = "UTC",
            hourly = HourlyDto(
                time = listOf("2026-07-23T12:00", "invalid", "2026-07-23T14:00"),
                temperature2m = listOf(24.0, 25.0, 26.0),
                relativeHumidity2m = listOf(67, 60, 110),
                dewPoint2m = listOf(16.5, 17.0, Double.NaN)
            )
        )
        val hourly = mapper.toSeries(WeatherModel.GFS, dto).hourly
        assertEquals(2, hourly.timestamps.size)
        assertEquals(listOf(67, null), hourly.relativeHumidity2m)
        assertEquals(listOf(16.5, null), hourly.dewPoint2m)
    }

    @Test
    fun `cloud layers keep UTC timestamp alignment and reject invalid percentages`() {
        val dto = ForecastResponseDto(
            timezone = "UTC",
            hourly = HourlyDto(
                time = listOf("2026-10-29T10:00", "invalid-time", "2026-10-29T12:00"),
                temperature2m = listOf(16.0, 17.0, 18.0),
                cloudCoverLow = listOf(15, 20, 150),
                cloudCoverMid = listOf(65, null, 20),
                cloudCoverHigh = listOf(90, 5, 40)
            )
        )
        val hourly = mapper.toSeries(WeatherModel.GFS, dto).hourly
        assertEquals(2, hourly.timestamps.size)
        assertEquals(listOf(15, null), hourly.cloudCoverLow)
        assertEquals(listOf(65, 20), hourly.cloudCoverMid)
        assertEquals(listOf(90, 40), hourly.cloudCoverHigh)
    }

    @Test
    fun `missing cloud layer fields remain nullable for old caches`() {
        val dto = ForecastResponseDto(
            timezone = "UTC",
            hourly = HourlyDto(
                time = listOf("2026-10-29T10:00"),
                temperature2m = listOf(16.0),
                cloudCover = listOf(70)
            )
        )
        val hourly = mapper.toSeries(WeatherModel.GFS, dto).hourly
        assertEquals(listOf(70), hourly.cloudCover)
        assertEquals(listOf<Int?>(null), hourly.cloudCoverLow)
        assertEquals(listOf<Int?>(null), hourly.cloudCoverMid)
        assertEquals(listOf<Int?>(null), hourly.cloudCoverHigh)
    }

    @Test
    fun `maps hourly temperatures preserving order`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            hourly = HourlyDto(
                time = listOf("2026-06-23T00:00", "2026-06-23T01:00", "2026-06-23T02:00"),
                temperature2m = listOf(18.0, 17.5, 17.0),
                precipitation = listOf(0.0, 0.1, 0.0),
                windSpeed10m = listOf(10.0, 12.0, 11.0)
            )
        )

        val series = mapper.toSeries(WeatherModel.GFS, dto)

        assertEquals(3, series.hourly.timestamps.size)
        assertEquals(listOf(18.0, 17.5, 17.0), series.hourly.temperature2m)
        assertEquals(WeatherModel.GFS, series.model)
    }

    @Test
    fun `handles missing variables by filling nulls of correct length`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            hourly = HourlyDto(
                time = listOf("2026-06-23T00:00", "2026-06-23T01:00"),
                temperature2m = listOf(18.0, 17.5),
                precipitation = null, // modèle qui ne fournit pas la pluie
                windSpeed10m = listOf(10.0, 12.0)
            )
        )

        val series = mapper.toSeries(WeatherModel.GFS, dto)

        assertEquals(2, series.hourly.precipitation.size)
        assertTrue(series.hourly.precipitation.all { it == null })
    }

    @Test
    fun `inline null values keep their timestamp position`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            hourly = HourlyDto(
                time = listOf(
                    "2026-06-23T00:00",
                    "2026-06-23T01:00",
                    "2026-06-23T02:00"
                ),
                temperature2m = listOf(18.0, null, 17.0),
                weatherCode = listOf(1, null, 3)
            )
        )

        val series = mapper.toSeries(WeatherModel.GFS, dto)

        assertEquals(3, series.hourly.timestamps.size)
        assertEquals(listOf(18.0, null, 17.0), series.hourly.temperature2m)
        assertEquals(listOf(1, null, 3), series.hourly.weatherCode)
    }

    @Test
    fun `invalid timestamp removes the same position from every variable`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            hourly = HourlyDto(
                time = listOf(
                    "2026-06-23T00:00",
                    "invalid",
                    "2026-06-23T02:00"
                ),
                temperature2m = listOf(18.0, 99.0, null),
                precipitation = listOf(0.0, 42.0, 1.5)
            )
        )

        val series = mapper.toSeries(WeatherModel.GFS, dto)

        assertEquals(2, series.hourly.timestamps.size)
        assertEquals(listOf(18.0, null), series.hourly.temperature2m)
        assertEquals(listOf(0.0, 1.5), series.hourly.precipitation)
    }

    @Test
    fun `shared valid row mapping preserves short and missing columns in both horizons`() {
        val dto = ForecastResponseDto(
            timezone = "UTC",
            hourly = HourlyDto(
                time = listOf("2026-07-23T12:00", "invalid", "2026-07-23T14:00"),
                temperature2m = listOf(12.0, 99.0),
                weatherCode = listOf(0, 3, 61),
                sunshineDuration = listOf(600.0, 1200.0, 4000.0)
            ),
            daily = DailyDto(
                time = listOf("2026-07-23", "invalid", "2026-07-25"),
                temperature2mMax = listOf(20.0, 35.0, 23.0),
                temperature2mMin = listOf(10.0, 15.0),
                precipitationSum = listOf(0.0, 1.0, 3.5),
                sunrise = listOf("2026-07-23T06:00", "invalid", "2026-07-25T06:02")
            )
        )
        val series = mapper.toSeries(WeatherModel.GFS, dto)
        assertEquals(listOf(12.0, null), series.hourly.temperature2m)
        assertEquals(listOf(0, 61), series.hourly.weatherCode)
        assertEquals(listOf(null, null), series.hourly.windSpeed10m)
        assertEquals(listOf(600.0, null), series.hourly.sunshineDuration)
        assertEquals(listOf(20.0, 23.0), series.daily.tempMax)
        assertEquals(listOf(10.0, null), series.daily.tempMin)
        assertEquals(listOf(0.0, 3.5), series.daily.precipitationSum)
        assertEquals(listOf(Instant.parse("2026-07-23T06:00:00Z"),
            Instant.parse("2026-07-25T06:02:00Z")), series.daily.sunrise)
        assertEquals(listOf(null, null), series.daily.sunset)
    }

    @Test
    fun `mapper preserve les deux occurrences de 02h au passage hiver`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            hourly = HourlyDto(
                time = listOf(
                    "2026-10-25T01:00",
                    "2026-10-25T02:00",
                    "2026-10-25T02:00",
                    "2026-10-25T03:00"
                ),
                temperature2m = listOf(10.0, 11.0, 12.0, 13.0)
            )
        )

        val series = mapper.toSeries(WeatherModel.GFS, dto)

        assertEquals(4, series.hourly.timestamps.distinct().size)
        assertEquals(Instant.parse("2026-10-25T00:00:00Z"), series.hourly.timestamps[1])
        assertEquals(Instant.parse("2026-10-25T01:00:00Z"), series.hourly.timestamps[2])
        assertEquals(listOf(10.0, 11.0, 12.0, 13.0), series.hourly.temperature2m)
    }

    @Test
    fun `returns empty forecast when hourly is absent`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            hourly = null,
            daily = DailyDto(
                time = listOf("2026-06-23"),
                temperature2mMax = listOf(25.0),
                temperature2mMin = listOf(15.0)
            )
        )

        val series = mapper.toSeries(WeatherModel.AROME_FRANCE_HD, dto)

        assertEquals(0, series.hourly.size)
        assertEquals(1, series.daily.size)
        assertEquals(listOf(25.0), series.daily.tempMax)
    }

    @Test
    fun `maps wind gusts and astronomical sun times`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            hourly = HourlyDto(
                time = listOf("2026-07-23T12:00"),
                temperature2m = listOf(25.0),
                windGusts10m = listOf(48.0)
            ),
            daily = DailyDto(
                time = listOf("2026-07-23"),
                temperature2mMax = listOf(28.0),
                windGusts10mMax = listOf(61.0),
                sunrise = listOf("2026-07-23T06:12"),
                sunset = listOf("2026-07-23T21:39")
            )
        )

        val series = mapper.toSeries(WeatherModel.GFS, dto)

        assertEquals(listOf(48.0), series.hourly.windGusts10m)
        assertEquals(listOf(61.0), series.daily.windGustsMax)
        assertEquals(Instant.parse("2026-07-23T04:12:00Z"), series.daily.sunrise.single())
        assertEquals(Instant.parse("2026-07-23T19:39:00Z"), series.daily.sunset.single())
    }

    @Test
    fun `rejects physically impossible finite values and invalid WMO codes`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            hourly = HourlyDto(
                time = listOf("2026-07-23T12:00"),
                temperature2m = listOf(500.0),
                precipitation = listOf(100_000.0),
                windSpeed10m = listOf(5_000.0),
                weatherCode = listOf(4),
                windGusts10m = listOf(5_000.0)
            ),
            daily = DailyDto(
                time = listOf("2026-07-23"),
                temperature2mMax = listOf(200.0),
                temperature2mMin = listOf(-200.0),
                precipitationSum = listOf(100_000.0),
                windSpeed10mMax = listOf(5_000.0),
                weatherCode = listOf(-4),
                windGusts10mMax = listOf(5_000.0)
            )
        )

        val series = mapper.toSeries(WeatherModel.GFS, dto)

        assertNull(series.hourly.temperature2m.single())
        assertNull(series.hourly.precipitation.single())
        assertNull(series.hourly.windSpeed10m.single())
        assertNull(series.hourly.weatherCode.single())
        assertNull(series.hourly.windGusts10m.single())
        assertNull(series.daily.tempMax.single())
        assertNull(series.daily.tempMin.single())
        assertNull(series.daily.precipitationSum.single())
        assertNull(series.daily.windSpeedMax.single())
        assertNull(series.daily.weatherCode.single())
        assertNull(series.daily.windGustsMax.single())
    }

    @Test
    fun `rejects both daily temperatures when max is below min`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            daily = DailyDto(
                time = listOf("2026-07-23"),
                temperature2mMax = listOf(12.0),
                temperature2mMin = listOf(18.0)
            )
        )

        val series = mapper.toSeries(WeatherModel.GFS, dto)

        assertNull(series.daily.tempMax.single())
        assertNull(series.daily.tempMin.single())
    }

    @Test
    fun `rejects impossible percentages directions and negative wind or rain`() {
        val dto = ForecastResponseDto(
            latitude = 48.85,
            longitude = 2.35,
            timezone = "Europe/Paris",
            hourly = HourlyDto(
                time = listOf("2026-07-23T12:00"),
                temperature2m = listOf(Double.NaN),
                precipitation = listOf(-1.0),
                windSpeed10m = listOf(-3.0),
                windDirection10m = listOf(361),
                precipitationProbability = listOf(101),
                cloudCover = listOf(-1),
                windGusts10m = listOf(-10.0)
            ),
            daily = DailyDto(
                time = listOf("2026-07-23"),
                temperature2mMax = listOf(Double.POSITIVE_INFINITY),
                temperature2mMin = listOf(Double.NaN),
                precipitationSum = listOf(-2.0),
                windSpeed10mMax = listOf(-1.0),
                windDirection10mDominant = listOf(-1),
                precipitationProbabilityMax = listOf(150),
                windGusts10mMax = listOf(-5.0)
            )
        )

        val series = mapper.toSeries(WeatherModel.GFS, dto)

        assertNull(series.hourly.temperature2m.single())
        assertNull(series.hourly.precipitation.single())
        assertNull(series.hourly.windSpeed10m.single())
        assertNull(series.hourly.windDirection10m.single())
        assertNull(series.hourly.precipitationProbability.single())
        assertNull(series.hourly.cloudCover.single())
        assertNull(series.hourly.windGusts10m.single())
        assertNull(series.daily.tempMax.single())
        assertNull(series.daily.tempMin.single())
        assertNull(series.daily.precipitationSum.single())
        assertNull(series.daily.windSpeedMax.single())
        assertNull(series.daily.windDirection10mDominant.single())
        assertNull(series.daily.precipitationProbabilityMax.single())
        assertNull(series.daily.windGustsMax.single())
    }


    @Test
    fun `pressure_msl aligns to timestamps and rejects physically impossible readings`() {
        val dto = ForecastResponseDto(
            timezone = "UTC",
            hourly = HourlyDto(
                time = listOf("2026-07-23T12:00", "invalid", "2026-07-23T14:00", "2026-07-23T15:00"),
                pressureMsl = listOf(1014.5, 1012.0, 1200.0, 998.0)
            )
        )
        val mapped = mapper.toSeries(WeatherModel.GFS, dto)
        assertEquals(listOf(1014.5, null, 998.0), mapped.hourly.pressureMsl)
        val legacy = mapper.toSeries(WeatherModel.GFS,
            ForecastResponseDto(timezone = "UTC", hourly = HourlyDto(time = listOf("2026-07-23T12:00"))))
        assertEquals(listOf<Double?>(null), legacy.hourly.pressureMsl)
    }

}
