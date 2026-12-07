package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.ScenarioWindow
import com.meteocompare.app.domain.model.ScenarioGustChange
import com.meteocompare.app.domain.model.WeatherScenarioKind
import com.meteocompare.app.domain.model.WeatherScenarioTiming
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherScenarioBuilderTest {

    private val now = Instant.parse("2026-08-07T10:00:00Z")

    @Test
    fun `regroupe deux modèles secs et isole un scénario de pluie tardive`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = List(12) { 20.0 + it / 10.0 },
                precipitations = List(12) { 0.0 },
                weatherCodes = List(12) { 1 },
                clouds = List(12) { 20 },
                gusts = List(12) { 28.0 }
            ),
            WeatherModel.ECMWF to hourly(
                temperatures = List(12) { 19.0 + it / 10.0 },
                precipitations = List(12) { 0.0 },
                weatherCodes = List(12) { 0 },
                clouds = List(12) { 15 },
                gusts = List(12) { 32.0 }
            ),
            WeatherModel.ICON_GLOBAL to hourly(
                temperatures = List(12) { 18.0 },
                precipitations = List(8) { 0.0 } + listOf(0.4, 0.8, 0.5, 0.0),
                weatherCodes = List(8) { 2 } + listOf(80, 80, 61, 2),
                clouds = List(12) { 82 },
                gusts = List(12) { 45.0 }
            )
        )

        val scenarios = WeatherScenarioBuilder.next12h(forecast, now)

        assertEquals(2, scenarios.size)
        assertEquals(WeatherScenarioKind.CLEAR, scenarios[0].kind)
        assertEquals(2, scenarios[0].modelCount)
        assertEquals(3, scenarios[0].totalModelCount)
        assertEquals(WeatherScenarioKind.RAIN, scenarios[1].kind)
        assertEquals(WeatherScenarioTiming.LATE, scenarios[1].timing)
        assertEquals(1, scenarios[1].modelCount)
        assertEquals(45.0, scenarios[1].gustMaxKmh ?: error("gust missing"), 0.001)
    }

    @Test
    fun `une echeance voisine ne remplace pas une heure manquante dans un scenario`() {
        val timestamps = (0L..11L)
            .filterNot { it == 4L }
            .map { now.plusSeconds(it * 3_600L) }
        val hourly = HourlyForecast(
            timestamps = timestamps,
            temperature2m = List(timestamps.size) { 15.0 },
            precipitation = List(timestamps.size) { 1.0 },
            windSpeed10m = List(timestamps.size) { 15.0 },
            weatherCode = List(timestamps.size) { 61 },
            precipitationProbability = List(timestamps.size) { 80 },
            cloudCover = List(timestamps.size) { 90 },
            windGusts10m = List(timestamps.size) { 30.0 }
        )
        val forecast = forecastOf(WeatherModel.GFS to hourly)

        val scenario = WeatherScenarioBuilder.next12h(forecast, now).single()

        // Le cumul 12 h reste inconnu : l'heure 04:00 absente n'est pas
        // remplacée silencieusement par 03:00 ou 05:00.
        assertEquals(null, scenario.precipitationMinMm)
        assertEquals(null, scenario.precipitationMaxMm)
    }

    @Test
    fun `un épisode pluvieux réparti sur presque toute la fenêtre est persistant`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = List(12) { 12.0 },
                precipitations = List(12) { if (it in 1..10) 0.4 else 0.0 },
                weatherCodes = List(12) { if (it in 1..10) 61 else 3 },
                clouds = List(12) { 95 },
                gusts = List(12) { 50.0 }
            )
        )

        val scenario = WeatherScenarioBuilder.next12h(forecast, now).single()

        assertEquals(WeatherScenarioKind.RAIN, scenario.kind)
        assertEquals(WeatherScenarioTiming.THROUGHOUT, scenario.timing)
    }

    @Test
    fun `au delà de trois groupes on garde trois vrais scénarios et on compte les variantes masquées`() {
        val forecast = forecastOf(
            WeatherModel.GFS to simpleHourly(code = 0, cloud = 5, precip = 0.0),
            WeatherModel.ECMWF to simpleHourly(code = 3, cloud = 95, precip = 0.0),
            WeatherModel.ICON_GLOBAL to simpleHourly(code = 80, cloud = 80, precip = 0.3),
            WeatherModel.UKMO_GLOBAL to simpleHourly(code = 95, cloud = 90, precip = 0.8)
        )

        val scenarios = WeatherScenarioBuilder.next12h(forecast, now, maxScenarios = 3)

        assertEquals(3, scenarios.size)
        assertTrue(scenarios.none { it.kind == WeatherScenarioKind.OTHER })
        assertTrue(scenarios.all { it.totalModelCount == 4 })
        assertTrue(scenarios.all { it.hiddenVariantCount == 1 })
        assertTrue(scenarios.all { it.hiddenModelCount == 1 })
    }

    @Test
    fun `un ciel sec a 82 pourcent reste variable et non couvert`() {
        val forecast = forecastOf(
            WeatherModel.GFS to simpleHourly(code = 3, cloud = 82, precip = 0.0)
        )

        val scenario = WeatherScenarioBuilder.next12h(forecast, now).single()

        assertEquals(WeatherScenarioKind.VARIABLE_SKY, scenario.kind)
    }

    @Test
    fun `cumul pluie 12h reste absent si une heure de quantite manque`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = List(12) { 15.0 },
                precipitations = List(11) { 1.0 } + listOf(null),
                weatherCodes = List(12) { 61 },
                clouds = List(12) { 90 },
                gusts = List(12) { 30.0 }
            )
        )

        val scenario = WeatherScenarioBuilder.next12h(forecast, now).single()

        assertEquals(WeatherScenarioKind.RAIN, scenario.kind)
        assertEquals(null, scenario.precipitationMinMm)
        assertEquals(null, scenario.precipitationMaxMm)
    }

    @Test
    fun `scenario wind gust maximum belongs to the twelve upcoming intervals`() {
        val source = HourlyForecast(
            timestamps = (0..12).map { now.plusSeconds(it * 3_600L) },
            temperature2m = List(13) { 15.0 },
            precipitation = List(13) { 0.0 },
            windSpeed10m = List(13) { 10.0 },
            // 99 ending at H belongs to the preceding hour, not the next 12.
            windGusts10m = listOf(99.0) + List(11) { 20.0 } + listOf(45.0),
            weatherCode = List(13) { 0 },
            cloudCover = List(13) { 5 }
        )
        val scenario = WeatherScenarioBuilder.next12h(
            forecastOf(WeatherModel.GFS to source), now
        ).single()
        assertEquals(45.0, scenario.gustMaxKmh!!, 0.001)
    }

    @Test
    fun `12h rain total excludes preceding hour and includes ending hour`() {
        val samples = (0..12).map { offset ->
            now.plusSeconds(offset * 3600L)
        }
        val source = HourlyForecast(
            timestamps = samples,
            temperature2m = List(13) { 15.0 },
            precipitation = listOf(100.0) + List(11) { 1.0 } + listOf(3.0),
            windSpeed10m = List(13) { 10.0 },
            weatherCode = List(13) { 61 },
            precipitationProbability = List(13) { 90 }
        )
        val scenario = WeatherScenarioBuilder.next12h(
            forecastOf(WeatherModel.GFS to source), now
        ).single()
        // 100 mm ending at H belongs to H-1..H, not to our next-12h total.
        assertEquals(14.0, scenario.precipitationMinMm ?: error("missing total"), 1e-9)
        assertEquals(14.0, scenario.precipitationMaxMm ?: error("missing total"), 1e-9)
    }

    @Test
    fun `12h scenarios reject corrupt extremes rather than publishing NaN and infinity`() {
        val timestamps = (0..12).map { now.plusSeconds(it * 3_600L) }
        val source = HourlyForecast(
            timestamps = timestamps,
            temperature2m = List(13) { if (it == 5) Double.NaN else 16.0 },
            precipitation = List(13) { if (it == 7) Double.POSITIVE_INFINITY else 0.2 },
            windSpeed10m = List(13) { 10.0 },
            weatherCode = List(13) { 0 },
            cloudCover = List(13) { if (it == 8) 200 else 10 },
            windGusts10m = List(13) { if (it == 9) Double.POSITIVE_INFINITY else 30.0 }
        )
        val scenario = WeatherScenarioBuilder.next12h(
            forecastOf(WeatherModel.GFS to source), now
        ).single()
        // A single corrupt precipitation hour invalidates the twelve-hour sum.
        assertEquals(null, scenario.precipitationMinMm)
        assertEquals(null, scenario.precipitationMaxMm)
        assertEquals(16.0, scenario.temperatureMinC ?: error("missing temperature"), 1e-9)
        assertEquals(16.0, scenario.temperatureMaxC ?: error("missing temperature"), 1e-9)
        assertEquals(30.0, scenario.gustMaxKmh ?: error("missing gust"), 1e-9)
        assertTrue(scenario.cloudCoverMaxPercent in 0..100)
    }

    @Test
    fun `12h incomplete future last interval does not invent a total`() {
        val source = HourlyForecast(
            timestamps = (0L..11L).map { now.plusSeconds(it * 3600L) },
            temperature2m = List(12) { 15.0 },
            precipitation = List(12) { 1.0 },
            windSpeed10m = List(12) { 10.0 },
            weatherCode = List(12) { 61 }
        )
        val scenario = WeatherScenarioBuilder.next12h(
            forecastOf(WeatherModel.GFS to source), now
        ).single()
        assertEquals(null, scenario.precipitationMinMm)
        assertEquals(null, scenario.precipitationMaxMm)
    }

    @Test
    fun `scenario without WMO excludes past rain and uses rain of upcoming slot`() {
        fun source(upcomingRain: Double): HourlyForecast = HourlyForecast(
            timestamps = (0..12).map { now.plusSeconds(it * 3_600L) },
            temperature2m = List(13) { 15.0 },
            // H is the previous hour: it must NOT make the first slot wet.
            precipitation = listOf(8.0, upcomingRain) + List(11) { 0.0 },
            precipitationProbability = listOf(100, if (upcomingRain > 0.1) 90 else 0) + List(11) { 0 },
            weatherCode = List(13) { null },
            cloudCover = List(13) { 10 },
            windSpeed10m = List(13) { 8.0 }
        )
        val dry = WeatherScenarioBuilder.next12h(
            forecastOf(WeatherModel.GFS to source(0.0)), now
        ).single()
        assertEquals(WeatherScenarioKind.CLEAR, dry.kind)
        assertEquals(0.0, dry.precipitationMinMm!!, 0.0)

        val wet = WeatherScenarioBuilder.next12h(
            forecastOf(WeatherModel.GFS to source(0.8)), now
        ).single()
        assertEquals(WeatherScenarioKind.RAIN, wet.kind)
        assertEquals(WeatherScenarioTiming.EARLY, wet.timing)
        assertEquals(0.8, wet.precipitationMinMm!!, 0.0)
    }

    @Test
    fun `exact windows preserve separate episodes and each contributing model`() {
        val first = timedHourly(setOf(0, 1, 4))
        val second = timedHourly(setOf(1, 2, 4))
        val scenario = WeatherScenarioBuilder.next12h(forecastOf(WeatherModel.GFS to first,
            WeatherModel.ECMWF to second), now).single()
        assertEquals(now, scenario.startInstant)
        assertEquals(2, scenario.members.size)
        assertEquals(listOf(ScenarioWindow(0, 3), ScenarioWindow(4, 5)), scenario.wetWindows)
        assertEquals(listOf(ScenarioWindow(0, 2), ScenarioWindow(4, 5)), scenario.members.first { it.model == WeatherModel.GFS }.wetWindows)
        assertEquals(listOf(ScenarioWindow(1, 3), ScenarioWindow(4, 5)), scenario.members.first { it.model == WeatherModel.ECMWF }.wetWindows)
        assertEquals(1.0, scenario.members.first().hours[0].precipitationMm!!, 0.0)
        assertEquals(false, scenario.members.first().hours[3].wet)
    }

    @Test
    fun `each scenario retains only its own models and includes final future slot`() {
        val scenarios = WeatherScenarioBuilder.next12h(forecastOf(
            WeatherModel.GFS to timedHourly(setOf(0, 1, 2)),
            WeatherModel.ECMWF to timedHourly(setOf(9, 10, 11))), now)
        assertEquals(2, scenarios.size)
        assertEquals(listOf(ScenarioWindow(0, 3)), scenarios.first { it.timing == WeatherScenarioTiming.EARLY }.wetWindows)
        val late = scenarios.first { it.timing == WeatherScenarioTiming.LATE }
        assertEquals(listOf(ScenarioWindow(9, 12)), late.wetWindows)
        assertEquals(WeatherModel.ECMWF, late.members.single().model)
        assertEquals(3.0, late.precipitationMaxMm!!, 0.0)
    }

    @Test
    fun `missing precipitation is not dry and unknown gap is never bridged`() {
        val source = timedHourly(setOf(0, 2)).copy(
            precipitation = listOf(99.0, 1.0, null, 1.0) + List(9) { 0.0 })
        val scenario = WeatherScenarioBuilder.next12h(forecastOf(WeatherModel.GFS to source), now).single()
        assertEquals(listOf(ScenarioWindow(0, 1), ScenarioWindow(2, 3)), scenario.wetWindows)
        assertEquals(null, scenario.members.single().hours[1].wet)
        assertEquals(null, scenario.precipitationMaxMm)
    }

    @Test
    fun `gust easing must be sustained and agreed by every model`() {
        val first = timedHourly(emptySet(), List(6) { 50.0 } + List(6) { 25.0 })
        val second = timedHourly(emptySet(), List(7) { 48.0 } + List(5) { 24.0 })
        val forecast = forecastOf(WeatherModel.GFS to first, WeatherModel.ECMWF to second)
        assertEquals(ScenarioGustChange(false, 6, 7), WeatherScenarioBuilder.next12h(forecast, now).single().gustChange)
        val spike = timedHourly(emptySet(), List(12) { if (it == 9) 80.0 else 50.0 })
        assertEquals(null, WeatherScenarioBuilder.next12h(forecastOf(WeatherModel.GFS to first, WeatherModel.ECMWF to spike), now).single().gustChange)
        val rising = timedHourly(emptySet(), List(5) { 20.0 } + List(7) { 45.0 })
        assertEquals(ScenarioGustChange(true, 5, 5), WeatherScenarioBuilder.next12h(forecastOf(WeatherModel.GFS to rising), now).single().gustChange)
        val missing = second.copy(windGusts10m = second.windGusts10m.dropLast(1))
        assertEquals(null, WeatherScenarioBuilder.next12h(forecastOf(WeatherModel.GFS to first, WeatherModel.ECMWF to missing), now).single().gustChange)
    }

    private fun timedHourly(wet: Set<Int>, gusts: List<Double> = List(12) { 20.0 }): HourlyForecast = HourlyForecast(
        timestamps = (0..12).map { now.plusSeconds(it * 3600L) },
        temperature2m = List(13) { 15.0 },
        precipitation = listOf(99.0) + List(12) { if (it in wet) 1.0 else 0.0 },
        windSpeed10m = List(13) { 10.0 },
        weatherCode = List(13) { if (it - 1 in wet) 61 else 0 },
        cloudCover = List(13) { 60 },
        windGusts10m = listOf(99.0) + gusts
    )

    private fun simpleHourly(code: Int, cloud: Int, precip: Double): HourlyForecast = hourly(
        temperatures = List(12) { 15.0 },
        precipitations = List(12) { precip },
        weatherCodes = List(12) { code },
        clouds = List(12) { cloud },
        gusts = List(12) { 30.0 }
    )

    private fun hourly(
        temperatures: List<Double?>,
        precipitations: List<Double?>,
        weatherCodes: List<Int?>,
        clouds: List<Int?>,
        gusts: List<Double?>
    ): HourlyForecast = HourlyForecast(
        timestamps = temperatures.indices.map { now.plusSeconds(it * 3_600L) },
        temperature2m = temperatures,
        precipitation = precipitations,
        windSpeed10m = List(temperatures.size) { 15.0 },
        weatherCode = weatherCodes,
        precipitationProbability = precipitations.map { if ((it ?: 0.0) > 0.0) 70 else 10 },
        cloudCover = clouds,
        windGusts10m = gusts
    )

    private fun forecastOf(
        vararg series: Pair<WeatherModel, HourlyForecast>
    ): CityForecast = CityForecast(
        city = City(
            id = "1",
            name = "Paris",
            country = "France",
            latitude = 48.85,
            longitude = 2.35
        ),
        seriesByModel = series.associate { (model, hourly) ->
            model to ForecastSeries(
                model = model,
                hourly = hourly,
                daily = DailyForecast(
                    dates = emptyList(),
                    tempMax = emptyList(),
                    tempMin = emptyList(),
                    precipitationSum = emptyList(),
                    windSpeedMax = emptyList()
                )
            )
        }
    )
}
