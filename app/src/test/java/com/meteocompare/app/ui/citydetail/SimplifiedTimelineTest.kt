package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.usecase.SunshineSource
import com.meteocompare.app.domain.usecase.estimatedHourlySunshineDetailsFromModels
import com.meteocompare.app.domain.util.forecastSolarWindow
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.ForecastAggregates
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimplifiedTimelineTest {

    private val now = Instant.parse("2026-07-23T10:00:00Z")
    private val today = LocalDate.of(2026, 7, 23)

    @Test
    fun `hourly ranges use the same instant and interval as the readings and ignore missing models`() {
        val times = listOf(now, now.plusSeconds(3600), now.plusSeconds(7200))
        fun series(model: WeatherModel, high: Boolean) = ForecastSeries(model,
            HourlyForecast(timestamps = times,
                temperature2m = listOf(if (high) 24.0 else 18.0, 30.0, null),
                apparentTemperature = listOf(if (high) 27.0 else 14.0, if (high) Double.NaN else 28.0, null),
                precipitation = listOf(99.0, if (high) 5.0 else 1.0, 0.0),
                precipitationProbability = listOf(99, if (high) 80 else 20, 0),
                windSpeed10m = listOf(if (high) 37.04 else 18.52, 15.0, null),
                windGusts10m = listOf(999.0, if (high) 92.6 else 46.3, null),
                cloudCover = listOf(if (high) 80 else 20, null, null),
                pressureMsl = listOf(if (high) 1030.0 else 1000.0, null, null),
                relativeHumidity2m = listOf(if (high) 70 else 40, null, null),
                dewPoint2m = listOf(if (high) 17.0 else 9.0, null, null)),
            DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
        val a = series(WeatherModel.GFS, false)
        val b = series(WeatherModel.ECMWF, true)
        val invalid = series(WeatherModel.ICON_EU, false).copy(hourly = HourlyForecast(
            timestamps = times, temperature2m = listOf(Double.NaN), apparentTemperature = listOf(Double.POSITIVE_INFINITY),
            precipitation = listOf(null, -5.0), precipitationProbability = listOf(null, 105),
            windSpeed10m = listOf(-10.0), windGusts10m = listOf(null, -20.0),
            pressureMsl = listOf(700.0), cloudCover = listOf(110), relativeHumidity2m = listOf(-1), dewPoint2m = listOf(Double.NaN)))
        val points = buildSimplifiedTimeline(CityForecast(paris.copy(timezone = "UTC"),
            listOf(a, b, invalid).associateBy { it.model }), DisplayMode.HOURLY, now)
        val point = points.first { it.instant == now }
        val units = com.meteocompare.app.core.units.WeatherUnits()
        val expected = mapOf(
            TimelineRangeMetric.HOURLY_TEMPERATURE to "(18–24)",
            TimelineRangeMetric.HOURLY_APPARENT_TEMPERATURE to "(14–27)",
            TimelineRangeMetric.RAIN_AMOUNT to "(1.0–5.0)",
            TimelineRangeMetric.RAIN_PROBABILITY to "(20–80%)",
            TimelineRangeMetric.CLOUD_COVER to "(20–80%)",
            TimelineRangeMetric.PRESSURE to "(1000–1030)",
            TimelineRangeMetric.HUMIDITY to "(40–70%)",
            TimelineRangeMetric.DEW_POINT to "(9–17)",
            TimelineRangeMetric.WIND to "(19–37)",
            TimelineRangeMetric.WIND_GUST to "(46–93)"
        )
        for (metric in TimelineRangeMetric.entries) {
            assertEquals(metric.name, expected[metric], timelineMetricRange(point, metric, units, java.util.Locale.US))
        }
        assertEquals(2, point.apparentTemperatureModelCount)
        val next = points.first { it.instant == now.plusSeconds(3600) }
        assertEquals(1, next.apparentTemperatureModelCount)
        assertEquals(null, timelineMetricRange(next, TimelineRangeMetric.HOURLY_APPARENT_TEMPERATURE, units))
        assertEquals("(30–30)", timelineMetricRange(next, TimelineRangeMetric.HOURLY_TEMPERATURE, units, java.util.Locale.US))
        val single = buildSimplifiedTimeline(CityForecast(paris.copy(timezone = "UTC"), mapOf(a.model to a, invalid.model to invalid)),
            DisplayMode.HOURLY, now).first()
        for (metric in TimelineRangeMetric.entries) assertEquals(null, timelineMetricRange(single, metric, units))
    }

    @Test
    fun `daily timeline recovers hourly-only dates with no daily axis`() {
        val start = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
        val hours = List(24) { start.plusSeconds(it * 3600L) }
        val series = ForecastSeries(
            WeatherModel.GFS,
            HourlyForecast(
                timestamps = hours, temperature2m = List(24) { null },
                precipitation = List(24) { null }, windSpeed10m = List(24) { null },
                weatherCode = List(24) { 0 }
            ),
            DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        )
        val forecast = CityForecast(paris.copy(timezone = "UTC"), mapOf(WeatherModel.GFS to series))
        val points = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, start)
        assertEquals(1, points.size)
        assertEquals(today, points.single().date)
        assertEquals(WeatherCondition.CLEAR, points.single().condition)
    }

    @Test
    fun `daily apparent extrema use valid local hourly data and preserve missing values`() {
        val start = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
        val hours = List(24) { start.plusSeconds(it * 3600L) }
        fun point(count: Int): SimplifiedTimelinePoint {
            val series = ForecastSeries(WeatherModel.GFS,
                HourlyForecast(timestamps = hours, temperature2m = List(24) { 20.0 },
                    apparentTemperature = List(24) { if (it < count) 8.0 + it else null },
                    precipitation = emptyList(), windSpeed10m = emptyList()),
                DailyForecast(dates = listOf(today), tempMax = listOf(20.0),
                    tempMin = listOf(20.0), precipitationSum = listOf(0.0), windSpeedMax = listOf(10.0)))
            return buildSimplifiedTimeline(CityForecast(paris.copy(timezone = "UTC"),
                mapOf(WeatherModel.GFS to series)), DisplayMode.DAILY, start).single()
        }
        val complete = point(24)
        assertEquals(8.0, complete.apparentMinC!!, 0.001)
        assertEquals(31.0, complete.apparentMaxC!!, 0.001)
        assertEquals(null, complete.apparentTemperatureC)
        assertEquals(null, point(11).apparentMinC)
        assertEquals(null, point(11).apparentMaxC)
        assertEquals("8° / 31°", dailyApparentReading(complete,
            com.meteocompare.app.core.units.WeatherUnits()))
        assertEquals("46°F / 88°F", dailyApparentReading(complete,
            com.meteocompare.app.core.units.WeatherUnits(com.meteocompare.app.domain.model.UnitSystem.IMPERIAL)))
        assertEquals("—", dailyApparentReading(point(11), com.meteocompare.app.core.units.WeatherUnits()))
    }

    @Test
    fun `daily apparent ranges compare valid model extrema independently`() {
        val start = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
        val hours = List(24) { start.plusSeconds(it * 3600L) }
        fun series(model: WeatherModel, low: Double, high: Double, count: Int) = ForecastSeries(
            model, HourlyForecast(timestamps = hours, temperature2m = List(24) { 20.0 },
                apparentTemperature = List(24) { index -> when {
                    index >= count -> Double.NaN
                    index == 0 -> low
                    else -> high
                } }, precipitation = emptyList(), windSpeed10m = emptyList()),
            DailyForecast(dates = listOf(today), tempMax = listOf(20.0), tempMin = listOf(10.0),
                precipitationSum = listOf(0.0), windSpeedMax = listOf(10.0)))
        val a = series(WeatherModel.GFS, -5.0, 29.0, 24)
        val b = series(WeatherModel.ICON_EU, 12.0, 40.0, 24)
        val c = series(WeatherModel.ECMWF, -20.0, 50.0, 11)
        fun point(vararg series: ForecastSeries) = buildSimplifiedTimeline(
            CityForecast(paris.copy(timezone = "UTC"), series.associateBy { it.model }),
            DisplayMode.DAILY, start).single()
        val daily = point(a, b, c)
        assertEquals(2, daily.apparentMinModelCount)
        assertEquals(2, daily.apparentMaxModelCount)
        assertEquals(-5.0, daily.apparentMinMinAcrossModels!!, 0.0)
        assertEquals(12.0, daily.apparentMinMaxAcrossModels!!, 0.0)
        assertEquals(29.0, daily.apparentMaxMinAcrossModels!!, 0.0)
        assertEquals(40.0, daily.apparentMaxMaxAcrossModels!!, 0.0)
        val units = com.meteocompare.app.core.units.WeatherUnits()
        assertEquals("(-5–12)", timelineMetricRange(daily, TimelineRangeMetric.LOW_APPARENT_TEMPERATURE, units, java.util.Locale.US))
        assertEquals("(29–40)", timelineMetricRange(daily, TimelineRangeMetric.HIGH_APPARENT_TEMPERATURE, units, java.util.Locale.US))
        val single = point(a, c)
        assertEquals(1, single.apparentMinModelCount)
        assertEquals(1, single.apparentMaxModelCount)
        assertEquals(null, timelineMetricRange(single, TimelineRangeMetric.LOW_APPARENT_TEMPERATURE, units))
        assertEquals(null, timelineMetricRange(single, TimelineRangeMetric.HIGH_APPARENT_TEMPERATURE, units))
    }

    @Test
    fun `daily model ranges keep maximum minimum and rainfall independent`() {
        val values = listOf(
            WeatherModel.GFS to Triple(25.0, 12.0, 2.0),
            WeatherModel.ICON_EU to Triple(34.0, 16.0, 32.0),
            WeatherModel.ECMWF to Triple(32.0, 14.0, 21.0)
        )
        val seriesByModel = values.associate { (model, values) ->
            model to ForecastSeries(model,
                HourlyForecast(timestamps = emptyList(), temperature2m = emptyList(),
                    precipitation = emptyList(), windSpeed10m = emptyList()),
                DailyForecast(dates = listOf(today), tempMax = listOf(values.first),
                    tempMin = listOf(values.second), precipitationSum = listOf(values.third),
                    windSpeedMax = listOf(10.0))
            )
        }
        val forecast = CityForecast(paris.copy(timezone = "UTC"), seriesByModel)
        val point = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now).single()
        assertEquals(25.0, point.temperatureMinAcrossModels!!, 0.0)
        assertEquals(34.0, point.temperatureMaxAcrossModels!!, 0.0)
        assertEquals(12.0, point.tempMinMinAcrossModels!!, 0.0)
        assertEquals(16.0, point.tempMinMaxAcrossModels!!, 0.0)
        assertEquals(2.0, point.precipitationMinAcrossModelsMm!!, 0.0)
        assertEquals(32.0, point.precipitationMaxAcrossModelsMm!!, 0.0)
        assertEquals(3, point.precipitationModelCount)
        assertEquals(3, point.precipitationAmountModelCount)
        assertEquals(3, point.tempMinModelCount)
        assertEquals(3, point.windModelCount)
        assertEquals("(25–34)", timelineMetricRange(point, TimelineRangeMetric.HIGH_TEMPERATURE,
            com.meteocompare.app.core.units.WeatherUnits(), java.util.Locale.US))
        assertEquals("(12–16)", timelineMetricRange(point, TimelineRangeMetric.LOW_TEMPERATURE,
            com.meteocompare.app.core.units.WeatherUnits(), java.util.Locale.US))
    }

    @Test
    fun `daily low temperature range stays unavailable with only one low forecast`() {
        val series = listOf(WeatherModel.GFS, WeatherModel.ICON_EU).mapIndexed { index, model ->
            model to ForecastSeries(model,
                HourlyForecast(timestamps = emptyList(), temperature2m = emptyList(),
                    precipitation = emptyList(), windSpeed10m = emptyList()),
                DailyForecast(dates = listOf(today), tempMax = listOf(24.0 + index),
                    tempMin = listOf(if (index == 0) 12.0 else null),
                    precipitationSum = listOf(0.0), windSpeedMax = listOf(10.0))
            )
        }.toMap()
        val point = buildSimplifiedTimeline(
            CityForecast(paris.copy(timezone = "UTC"), series), DisplayMode.DAILY, now
        ).single()
        assertEquals(null, point.tempMinMinAcrossModels)
        assertEquals(null, point.tempMinMaxAcrossModels)
        assertEquals(1, point.tempMinModelCount)
        assertEquals(null, timelineMetricRange(point, TimelineRangeMetric.LOW_TEMPERATURE,
            com.meteocompare.app.core.units.WeatherUnits()))
    }

    @Test
    fun `daily ranges use representative pressure moisture cloud and independent wind gust models`() {
        val start = today.atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
        val hours = List(24) { start.plusSeconds(it * 3600L) }
        fun series(model: WeatherModel, pressure: Double, humidity: Int,
                   dewPoint: Double, cloud: Int, wind: Double, gust: Double,
                   rainProbability: Int): ForecastSeries = ForecastSeries(
            model,
            HourlyForecast(
                timestamps = hours,
                temperature2m = List(24) { null },
                precipitation = List(24) { 0.0 },
                windSpeed10m = List(24) { null },
                pressureMsl = List(24) { pressure },
                relativeHumidity2m = List(24) { humidity },
                dewPoint2m = List(24) { dewPoint },
                cloudCover = List(24) { cloud }
            ),
            DailyForecast(
                dates = listOf(today), tempMax = listOf(30.0), tempMin = listOf(15.0),
                precipitationSum = listOf(2.0), windSpeedMax = listOf(wind),
                windGustsMax = listOf(gust), precipitationProbabilityMax = listOf(rainProbability)
            )
        )
        val point = buildSimplifiedTimeline(
            CityForecast(paris.copy(timezone = "UTC"), linkedMapOf(
                WeatherModel.GFS to series(WeatherModel.GFS, 1000.0, 40, 9.0, 20, 18.52, 46.3, 20),
                WeatherModel.ECMWF to series(WeatherModel.ECMWF, 1030.0, 70, 17.0, 80, 37.04, 92.6, 90)
            )), DisplayMode.DAILY, now
        ).single()
        val units = com.meteocompare.app.core.units.WeatherUnits()
        val locale = java.util.Locale.US
        assertEquals("(1000–1030)", timelineMetricRange(point, TimelineRangeMetric.PRESSURE, units, locale))
        assertEquals("(40–70%)", timelineMetricRange(point, TimelineRangeMetric.HUMIDITY, units, locale))
        assertEquals("(9–17)", timelineMetricRange(point, TimelineRangeMetric.DEW_POINT, units, locale))
        assertEquals("(20–80%)", timelineMetricRange(point, TimelineRangeMetric.CLOUD_COVER, units, locale))
        assertEquals("(20–90%)", timelineMetricRange(point, TimelineRangeMetric.RAIN_PROBABILITY, units, locale))
        assertEquals("(19–37)", timelineMetricRange(point, TimelineRangeMetric.WIND, units, locale))
        assertEquals("(46–93)", timelineMetricRange(point, TimelineRangeMetric.WIND_GUST, units, locale))
        assertEquals(2, point.pressureModelCount)
        assertEquals(2, point.humidityModelCount)
        assertEquals(2, point.dewPointModelCount)
        assertEquals(2, point.windGustModelCount)
    }

    @Test
    fun `today summary does not mistake next available hour for the present`() {
        val future = SimplifiedTimelinePoint(instant = now.plusSeconds(3600), apparentTemperatureC = 18.0)
        assertEquals(null, currentHourlyApparentTemperature(listOf(future), now))
        val current = SimplifiedTimelinePoint(instant = now, apparentTemperatureC = 15.0)
        assertEquals(15.0, currentHourlyApparentTemperature(listOf(future, current), now)!!, 0.001)
        assertEquals(null, currentHourlyApparentTemperature(
            listOf(SimplifiedTimelinePoint(instant = now, apparentTemperatureC = Double.NaN)), now))
    }

    @Test
    fun `hourly felt temperature alone remains available without fabricating air temperature`() {
        val series = ForecastSeries(
            model = WeatherModel.GFS,
            hourly = HourlyForecast(
                timestamps = listOf(now),
                temperature2m = listOf(null),
                apparentTemperature = listOf(14.0),
                precipitation = listOf(null),
                windSpeed10m = listOf(null)
            ),
            daily = DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        )
        val result = buildSimplifiedTimeline(CityForecast(paris, mapOf(WeatherModel.GFS to series)), DisplayMode.HOURLY, now)
        assertEquals(1, result.size)
        assertEquals(null, result.single().temperatureC)
        assertEquals(14.0, result.single().apparentTemperatureC!!, 0.001)
        assertEquals(null, result.single().consensusPercent)
    }

    @Test
    fun `estimated sunshine appears hourly and daily without counting the night`() {
        val start = Instant.parse("2026-07-23T10:00:00Z")
        val timestamps = List(5) { start.plusSeconds(it * 3_600L) }
        val series = ForecastSeries(
            model = WeatherModel.GFS,
            hourly = HourlyForecast(
                timestamps = timestamps,
                temperature2m = List(5) { 20.0 },
                precipitation = List(5) { 0.0 },
                windSpeed10m = List(5) { 12.0 },
                cloudCover = List(5) { 40 }
            ),
            daily = DailyForecast(
                dates = listOf(today),
                tempMax = listOf(22.0), tempMin = listOf(12.0),
                precipitationSum = listOf(0.0), windSpeedMax = listOf(15.0),
                sunrise = listOf(start.plusSeconds(1_800)),
                sunset = listOf(start.plusSeconds(9_000))
            )
        )
        val forecast = CityForecast(
            paris.copy(timezone = "UTC"), mapOf(WeatherModel.GFS to series)
        )
        val hourly = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, start)
        assertEquals(5, hourly.size)
        assertEquals(0.3, hourly[0].estimatedSunHours!!, 0.0001)
        assertEquals(0.6, hourly[1].estimatedSunHours!!, 0.0001)
        assertEquals(0.3, hourly[2].estimatedSunHours!!, 0.0001)
        assertEquals(0.0, hourly[3].estimatedSunHours!!, 0.0001)
        assertEquals(0.0, hourly[4].estimatedSunHours!!, 0.0001)
        val daily = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, start)
        assertEquals(1.2, daily.single().estimatedSunHours!!, 0.0001)
    }

    @Test
    fun `hourly timeline and home agree on veil inferred without WMO`() {
        val timestamps = listOf(now, now.plusSeconds(3600))
        val series = ForecastSeries(
            WeatherModel.GFS,
            HourlyForecast(
                timestamps = timestamps,
                temperature2m = listOf(20.0, 20.0),
                precipitation = listOf(0.0, 0.0),
                windSpeed10m = listOf(10.0, 10.0),
                cloudCover = listOf(95, 95),
                cloudCoverLow = listOf(5, 5),
                cloudCoverMid = listOf(8, 8),
                cloudCoverHigh = listOf(93, 93),
                sunshineDuration = listOf(null, 2640.0)
            ),
            DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        )
        val forecast = CityForecast(paris.copy(timezone = "UTC"), mapOf(WeatherModel.GFS to series))
        val points = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now)
        assertEquals(WeatherCondition.VEILED, points.first().condition)
        assertEquals(95, points.first().cloudCoverPercent)
        assertEquals(44.0 / 60, points.first().estimatedSunHours!!, 0.001)
        assertEquals(WeatherCondition.OVERCAST, points[1].condition)
        // Missing native sunshine does not forbid an explicitly indirect estimate.
        val next = now.plusSeconds(3600)
        val solar = forecastSolarWindow(forecast, next.atZone(java.time.ZoneOffset.UTC).toLocalDate())
        val estimate = requireNotNull(estimatedHourlySunshineDetailsFromModels(forecast, next, solar))
        assertEquals(setOf(SunshineSource.CLOUD_LAYERS), estimate.sources)
        assertEquals(0.0, estimate.lowerHours, 1e-9)
        assertEquals(1.0, estimate.upperHours, 1e-9)
        assertTrue(estimate.hours in estimate.lowerHours..estimate.upperHours)
        assertEquals(estimate.hours, points[1].estimatedSunHours!!, 1e-9)
        assertEquals(points.first().condition, ForecastAggregates.currentConditionDecision(forecast, now).condition)
        assertEquals(points[1].condition, ForecastAggregates.currentConditionDecision(forecast, next).condition)
    }

    @Test
    fun `next few days does not invent rain from daily rainfall total alone`() {
        val series = ForecastSeries(
            model = WeatherModel.GFS,
            hourly = HourlyForecast(
                timestamps = listOf(now), temperature2m = listOf(20.0),
                precipitation = listOf(null), windSpeed10m = listOf(12.0)
            ),
            daily = DailyForecast(
                dates = listOf(today), tempMax = listOf(24.0),
                tempMin = listOf(14.0), precipitationSum = listOf(8.0),
                windSpeedMax = listOf(15.0)
            )
        )
        val point = buildSimplifiedTimeline(
            CityForecast(paris, mapOf(WeatherModel.GFS to series)),
            DisplayMode.DAILY, now
        ).single()
        assertEquals(null, point.condition)
        assertEquals(null, point.dayCondition)
        assertEquals(null, point.nightCondition)
    }

    @Test
    fun `daily timeline keeps dominant sky and exposes evening to following morning rain`() {
        val d = today
        val timestamps = List(30) {
            Instant.parse("2026-07-23T00:00:00Z").plusSeconds(it * 3_600L)
        }
        val sunrise = Instant.parse("2026-07-23T06:00:00Z")
        val sunset = Instant.parse("2026-07-23T18:00:00Z")
        fun modelSeries(model: WeatherModel): ForecastSeries = ForecastSeries(
            model = model,
            hourly = HourlyForecast(
                timestamps = timestamps,
                temperature2m = List(30) { 20.0 },
                precipitation = List(30) { if (it >= 18) 1.0 else 0.0 },
                windSpeed10m = List(30) { 10.0 },
                weatherCode = List(30) { if (it >= 18) 61 else 0 },
                cloudCover = List(30) { if (it >= 18) 90 else 10 }
            ),
            daily = DailyForecast(
                dates = listOf(d, d.plusDays(1)),
                tempMax = listOf(24.0, 23.0), tempMin = listOf(14.0, 13.0),
                precipitationSum = listOf(6.0, 6.0), windSpeedMax = listOf(15.0, 15.0),
                weatherCode = listOf(61, 61),
                sunrise = listOf(sunrise, sunrise.plusSeconds(86_400L)),
                sunset = listOf(sunset, sunset.plusSeconds(86_400L))
            )
        )
        val forecast = CityForecast(
            paris.copy(timezone = "UTC"),
            mapOf(
                WeatherModel.GFS to modelSeries(WeatherModel.GFS),
                WeatherModel.ICON_EU to modelSeries(WeatherModel.ICON_EU)
            )
        )
        val daily = buildSimplifiedTimeline(
            forecast, DisplayMode.DAILY, Instant.parse("2026-07-23T06:00:00Z")
        )
        val first = daily.first()
        assertTrue(first.condition?.isSky == true) // Pas de pluie dominante dans « Next few days ».
        assertEquals(WeatherCondition.CLEAR, first.dayCondition)
        assertEquals(WeatherCondition.RAIN, first.nightCondition)
        assertEquals(null, first.isNight) // La date entière n'est pas une heure nocturne.
        val hourly = buildSimplifiedTimeline(
            forecast, DisplayMode.HOURLY, Instant.parse("2026-07-23T18:00:00Z")
        )
        assertEquals(WeatherCondition.RAIN, hourly.first().condition)
    }

    @Test
    fun `missing clouds do not fabricate sunshine`() {
        val series = ForecastSeries(
            model = WeatherModel.GFS,
            hourly = HourlyForecast(
                timestamps = listOf(now),
                temperature2m = listOf(19.0),
                precipitation = listOf(0.0), windSpeed10m = listOf(5.0)
            ),
            daily = DailyForecast(
                dates = listOf(today),
                tempMax = listOf(21.0), tempMin = listOf(10.0),
                precipitationSum = listOf(0.0), windSpeedMax = listOf(8.0)
            )
        )
        val forecast = CityForecast(paris, mapOf(WeatherModel.GFS to series))
        assertEquals(null, buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now).single().estimatedSunHours)
        assertEquals(null, buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now).single().estimatedSunHours)
    }

    @Test
    fun `shared overview preserves hourly selection and daily fallback`() {
        for (hourCount in listOf(0, 1, 2, 24)) {
            val series = ForecastSeries(
                model = WeatherModel.GFS,
                hourly = HourlyForecast(
                    timestamps = List(hourCount) { now.plusSeconds(it * 3_600L) },
                    temperature2m = List(hourCount) { 20.0 },
                    precipitation = List(hourCount) { 0.0 },
                    windSpeed10m = List(hourCount) { 12.0 }
                ),
                daily = DailyForecast(
                    dates = List(10) { today.plusDays(it.toLong()) },
                    tempMax = List(10) { 22.0 }, tempMin = List(10) { 12.0 },
                    precipitationSum = List(10) { 0.0 }, windSpeedMax = List(10) { 15.0 }
                )
            )
            val forecast = CityForecast(paris, mapOf(WeatherModel.GFS to series))
            val hourly = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now)
            val daily = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now)
            assertEquals(buildOverviewTimeline(forecast, now), overviewFromTimelines(hourly, daily, paris.timezone))
        }
    }

    @Test
    fun `hourly window excludes outside samples and preserves both repeated DST hours`() {
        val autumnNow = Instant.parse("2026-10-25T00:00:00Z")
        val timestamps = List(27) { autumnNow.plusSeconds((it - 1L) * 3_600L) }
        val series = ForecastSeries(
            model = WeatherModel.GFS,
            hourly = HourlyForecast(
                timestamps = timestamps,
                temperature2m = List(27) { it.toDouble() },
                precipitation = List(27) { 0.0 }, windSpeed10m = List(27) { 12.0 }
            ),
            daily = DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        )
        val forecast = CityForecast(paris.copy(timezone = "Europe/Paris"), mapOf(WeatherModel.GFS to series))
        val points = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, autumnNow)
        assertEquals(timestamps.subList(1, 25), points.map { it.instant })
        assertEquals(24, points.size)
        // 02h CEST puis 02h CET : ce sont bien deux créneaux distincts.
        assertEquals(autumnNow, points[0].instant)
        assertEquals(autumnNow.plusSeconds(3_600L), points[1].instant)
    }

    @Test
    fun `hourly analysis and displayed overview keep every hour of the 24 hour window`() {
        val timestamps = List(24) { index -> now.plusSeconds(index * 3600L) }
        val hourlySeries = ForecastSeries(
            model = WeatherModel.GFS,
            hourly = HourlyForecast(
                timestamps = timestamps,
                temperature2m = List(24) { 18.0 + it / 4.0 },
                precipitation = List(24) { if (it in 9..11) 1.0 else 0.0 },
                windSpeed10m = List(24) { if (it == 16) 45.0 else 12.0 },
                weatherCode = List(24) { if (it in 9..11) 61 else 1 },
                cloudCover = List(24) { if (it in 9..11) 90 else 35 },
                windGusts10m = List(24) { if (it == 16) 72.0 else 25.0 }
            ),
            daily = DailyForecast(
                dates = emptyList(),
                tempMax = emptyList(),
                tempMin = emptyList(),
                precipitationSum = emptyList(),
                windSpeedMax = emptyList()
            )
        )
        val forecast = CityForecast(paris, mapOf(WeatherModel.GFS to hourlySeries))

        val analysis = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now)
        val overview = buildOverviewTimeline(forecast, now)

        assertEquals(24, analysis.size)
        assertEquals(24, overview.analysisPoints.size)
        assertEquals(24, selectRegularTimelinePoints(overview.analysisPoints).size)
        assertEquals(35, analysis.first().cloudCoverPercent)
        assertEquals(25.0, analysis.first().windGustKmh!!, 0.001)
    }

    @Test
    fun `hourly analysis can expose the full ten day shared horizon`() {
        val hours = 24 * 10
        val timestamps = List(hours) { index -> now.plusSeconds(index * 3_600L) }
        val hourlySeries = ForecastSeries(
            model = WeatherModel.GFS,
            hourly = HourlyForecast(
                timestamps = timestamps,
                temperature2m = List(hours) { 12.0 + it / 24.0 },
                precipitation = List(hours) { 0.0 },
                windSpeed10m = List(hours) { 15.0 },
                windDirection10m = List(hours) { 270 }
            ),
            daily = DailyForecast(
                dates = emptyList(),
                tempMax = emptyList(),
                tempMin = emptyList(),
                precipitationSum = emptyList(),
                windSpeedMax = emptyList()
            )
        )
        val forecast = CityForecast(paris, mapOf(WeatherModel.GFS to hourlySeries))

        val defaultTimeline = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now)
        val graphicTimeline = buildSimplifiedTimeline(
            forecast = forecast,
            mode = DisplayMode.HOURLY,
            now = now,
            hourlyHorizonHours = hours
        )

        assertEquals(24, defaultTimeline.size)
        assertEquals(240, graphicTimeline.size)
        assertEquals(270, graphicTimeline.first().windDirectionDeg)
        assertEquals(270, graphicTimeline.last().windDirectionDeg)
    }


    @Test
    fun `hourly timeline uses H plus one for rain and same slot inferred condition`() {
        val model = WeatherModel.GFS
        val hourly = HourlyForecast(
            timestamps = listOf(now, now.plusSeconds(3600)),
            temperature2m = listOf(15.0, 15.0),
            precipitation = listOf(0.0, 2.0),
            precipitationProbability = listOf(0, 90),
            windSpeed10m = listOf(10.0, 10.0),
            cloudCover = listOf(10, 10)
        )
        val forecast = CityForecast(paris, mapOf(
            model to ForecastSeries(model, hourly,
                DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
        ))
        val point = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now).first()
        // An hourly amount identifies wet occurrence, not convective showers.
        assertEquals(WeatherCondition.RAIN, point.condition)
        assertEquals(ConditionStatus.ESTIMATED, point.conditionDiagnostic?.status)
        assertEquals(2.0, point.precipitationMm!!, 0.001)
        assertEquals(90, point.precipitationPercent)
        assertEquals(now, point.conditionDiagnostic?.timeWindow?.start)
        assertEquals(now.plusSeconds(3600), point.conditionDiagnostic?.timeWindow?.endExclusive)
        assertEquals(null, buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now)[1].precipitationMm)
    }

    @Test
    fun `hourly timeline uses following gust not previous gust and leaves last missing`() {
        val hourly = HourlyForecast(
            timestamps = listOf(now, now.plusSeconds(3600)),
            temperature2m = listOf(15.0, 15.0),
            precipitation = listOf(99.0, 0.0),
            windSpeed10m = listOf(12.0, 14.0),
            windGusts10m = listOf(98.0, 24.0),
            weatherCode = listOf(0, 0)
        )
        val model = WeatherModel.GFS
        val forecast = CityForecast(paris, mapOf(model to ForecastSeries(model, hourly,
            DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))))
        val points = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now)
        assertEquals(24.0, points.first().windGustKmh!!, 0.001)
        assertEquals(12.0, points.first().windKmh!!, 0.001)
        assertEquals(null, points.last().windGustKmh)
    }

    @Test
    fun `hourly timeline exposes rain amount convergence separately from occurrence convergence`() {
        fun hourly(model: WeatherModel, amount: Double) = ForecastSeries(
            model = model,
            hourly = HourlyForecast(
                timestamps = listOf(now, now.plusSeconds(3600)),
                temperature2m = listOf(18.0, null),
                precipitation = listOf(100.0, amount),
                precipitationProbability = listOf(0, 80),
                windSpeed10m = listOf(12.0, null),
                cloudCover = listOf(75, null)
            ),
            daily = DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        )
        val forecast = CityForecast(
            city = paris,
            seriesByModel = linkedMapOf(
                WeatherModel.GFS to hourly(WeatherModel.GFS, 0.0),
                WeatherModel.ECMWF to hourly(WeatherModel.ECMWF, 2.0),
                WeatherModel.ICON_GLOBAL to hourly(WeatherModel.ICON_GLOBAL, 5.0)
            )
        )

        val point = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now).first()

        assertEquals(100, point.consensusFor(ForecastMetric.PRECIPITATION)?.percent)
        val amountConvergence = point.precipitationAmountConvergencePercent
        assertTrue(amountConvergence != null)
        assertTrue(requireNotNull(amountConvergence) < 100)
    }

    @Test
    fun `daily timeline uses the shared ten day horizon`() {
        val dates = List(12) { today.plusDays(it.toLong()) }
        val dailySeries = ForecastSeries(
            model = WeatherModel.GFS,
            hourly = emptyHourly(),
            daily = DailyForecast(
                dates = dates,
                tempMax = List(12) { 20.0 + it },
                tempMin = List(12) { 10.0 + it },
                precipitationSum = List(12) { 0.0 },
                windSpeedMax = List(12) { 15.0 },
                weatherCode = List(12) { 1 }
            )
        )
        val forecast = CityForecast(paris, mapOf(WeatherModel.GFS to dailySeries))

        val timeline = buildSimplifiedTimeline(
            forecast = forecast,
            mode = DisplayMode.DAILY,
            now = now,
            dailyHorizonDays = 10
        )

        assertEquals(10, timeline.size)
        assertEquals(dates.take(10), timeline.mapNotNull { it.date })
    }

    @Test
    fun `daily timeline uses V3 robust central values and flags strong disagreement`() {
        val forecast = CityForecast(
            city = paris,
            seriesByModel = linkedMapOf(
                WeatherModel.GFS to series(
                    WeatherModel.GFS, today,
                    min = 10.0, max = 20.0, rain = 0.0,
                    probability = 0, wind = 10.0, weatherCode = 0
                ),
                WeatherModel.ECMWF to series(
                    WeatherModel.ECMWF, today,
                    min = 12.0, max = 22.0, rain = 0.1,
                    probability = 10, wind = 12.0, weatherCode = 1
                ),
                WeatherModel.ICON_GLOBAL to series(
                    WeatherModel.ICON_GLOBAL, today,
                    min = 14.0, max = 24.0, rain = 5.0,
                    probability = 90, wind = 40.0, weatherCode = 61
                )
            )
        )

        val point = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now).single()

        assertEquals(12.0, point.tempMinC!!, 0.001)
        assertEquals(22.0, point.tempMaxC!!, 0.001)
        // Avec V3, la centrale n'est plus la médiane brute historique. Le
        // Huber robuste conserve l'information du scénario à 40 km/h tout en
        // réduisant fortement son poids : 13,1338 km/h pour 10/12/40.
        assertEquals(13.133844407902354, point.windKmh!!, 0.001)
        assertEquals(33, point.precipitationPercent)
        // La PoP Open-Meteo vise strictement > 0,1 mm : le scénario à exactement
        // 0,1 mm reste sous la coupure et seul le scénario à 5 mm contribue à
        // la quantité conditionnelle « s'il pleut ».
        assertEquals(5.0, point.precipitationConditionalMm!!, 0.001)
        assertEquals(PrecipitationSignalSource.MODEL_PROBABILITY, point.precipitationSource)
        assertEquals(3, point.precipitationModelCount)
        // Le consensus hiérarchique consolide d'abord NON_PRECIPITATION :
        // CLEAR + MAINLY_CLEAR (2 familles) l'emportent sur RAIN (1 famille).
        // Without independent cloud evidence, the CLEAR / MAINLY_CLEAR tie
        // must not be decided by severity. Keep both genuine alternatives.
        assertEquals(null, point.condition)
        assertEquals(ConditionStatus.AMBIGUOUS, point.conditionDiagnostic?.status)
        val diagnostic = checkNotNull(point.conditionDiagnostic)
        assertTrue(WeatherCondition.CLEAR in diagnostic.alternatives)
        assertTrue(WeatherCondition.MAINLY_CLEAR in diagnostic.alternatives)
        assertEquals(3, point.modelCount)
        assertTrue(point.isDivergent)
        assertEquals(3, point.consensusFor(ForecastMetric.TEMPERATURE)?.modelCount)
        assertEquals(3, point.consensusFor(ForecastMetric.PRECIPITATION)?.modelCount)
        assertEquals(3, point.consensusFor(ForecastMetric.WIND)?.modelCount)
        assertTrue(point.consensusFor(ForecastMetric.PRECIPITATION)?.isDivergent == true)
    }

    @Test
    fun `daily timeline keeps dry WMO votes when hourly cloud is available`() {
        fun daily(model: WeatherModel, weatherCode: Int, cloud: Int) = ForecastSeries(
            model = model,
            hourly = HourlyForecast(
                timestamps = listOf(now),
                temperature2m = listOf(20.0),
                precipitation = listOf(if (weatherCode >= 50) 2.0 else 0.0),
                windSpeed10m = listOf(12.0),
                cloudCover = listOf(cloud)
            ),
            daily = DailyForecast(
                dates = listOf(today),
                tempMax = listOf(24.0),
                tempMin = listOf(16.0),
                precipitationSum = listOf(if (weatherCode >= 50) 4.0 else 0.0),
                windSpeedMax = listOf(18.0),
                weatherCode = listOf(weatherCode)
            )
        )
        val forecast = CityForecast(
            city = paris,
            seriesByModel = linkedMapOf(
                WeatherModel.GFS to daily(WeatherModel.GFS, 2, 60),
                WeatherModel.ECMWF to daily(WeatherModel.ECMWF, 2, 60),
                WeatherModel.UKMO_GLOBAL to daily(WeatherModel.UKMO_GLOBAL, 2, 60),
                WeatherModel.ARPEGE_EUROPE to daily(WeatherModel.ARPEGE_EUROPE, 61, 95),
                WeatherModel.ICON_EU to daily(WeatherModel.ICON_EU, 61, 95)
            )
        )

        val point = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now).single()

        assertEquals(WeatherCondition.PARTLY_CLOUDY, point.condition)
        assertEquals(5, point.conditionModelCount)
    }

    @Test
    fun `daily timeline does not infer rain from daily sum after correcting sparse native votes`() {
        val hours = (0 until 24).map {
            Instant.parse("2026-07-22T22:00:00Z").plusSeconds(it * 3600L)
        }
        fun seriesFor(model: WeatherModel, withWmo: Boolean) = ForecastSeries(
            model = model,
            hourly = HourlyForecast(
                timestamps = hours,
                temperature2m = List(24) { 18.0 },
                precipitation = List(24) { 0.0 },
                windSpeed10m = List(24) { 10.0 },
                weatherCode = List(24) { if (withWmo) 0 else null },
                cloudCover = List(24) { 10 }
            ),
            daily = DailyForecast(
                dates = listOf(today), tempMax = listOf(24.0), tempMin = listOf(14.0),
                precipitationSum = listOf(8.0), windSpeedMax = listOf(15.0),
                weatherCode = listOf(61)
            )
        )
        val forecast = CityForecast(
            paris,
            mapOf(
                WeatherModel.GFS to seriesFor(WeatherModel.GFS, true),
                WeatherModel.ECMWF to seriesFor(WeatherModel.ECMWF, false)
            )
        )
        val point = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now).single()
        assertTrue(point.condition?.isSky == true)
        assertEquals(2, point.conditionModelCount)
    }

    @Test
    fun `hourly timeline includes independent inferred families without hiding native wet alternatives`() {
        fun hourly(model: WeatherModel, code: Int?, precip: Double, cloud: Int) = ForecastSeries(
            model = model,
            hourly = HourlyForecast(
                timestamps = listOf(now, now.plusSeconds(3600)),
                temperature2m = listOf(18.0, 18.0),
                precipitation = listOf(0.0, precip),
                windSpeed10m = listOf(10.0, 10.0),
                weatherCode = listOf(if (code == null) null else 3, code),
                precipitationProbability = listOf(0, if (precip > 0.1) 80 else 0),
                cloudCover = listOf(cloud, cloud)
            ),
            daily = DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        )
        val forecast = CityForecast(
            city = paris,
            seriesByModel = linkedMapOf(
                WeatherModel.GFS to hourly(WeatherModel.GFS, 61, 2.0, 95),
                WeatherModel.ECMWF to hourly(WeatherModel.ECMWF, 61, 2.0, 95),
                WeatherModel.ICON_GLOBAL to hourly(WeatherModel.ICON_GLOBAL, null, 0.0, 10),
                WeatherModel.UKMO_GLOBAL to hourly(WeatherModel.UKMO_GLOBAL, null, 0.0, 10),
                WeatherModel.GEM_GLOBAL to hourly(WeatherModel.GEM_GLOBAL, null, 0.0, 10)
            )
        )

        val point = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now).first()

        // Two native wet families cannot exclude three independent dry ones.
        assertEquals(WeatherCondition.CLEAR, point.condition)
        assertEquals(5, point.conditionModelCount)
        assertEquals(ConditionStatus.ESTIMATED, point.conditionDiagnostic?.status)
        assertTrue(WeatherCondition.RAIN in point.conditionDiagnostic!!.alternatives)
        assertEquals(point.condition, ForecastAggregates.currentConditionDecision(forecast, now).condition)
    }

    @Test
    fun `condition provenance excludes a model that only contributes wind`() {
        fun hourly(
            model: WeatherModel,
            temperature: Double?,
            precipitation: Double?,
            cloud: Int?,
            wind: Double?
        ) = ForecastSeries(
            model = model,
            hourly = HourlyForecast(
                timestamps = listOf(now),
                temperature2m = listOf(temperature),
                precipitation = listOf(precipitation),
                windSpeed10m = listOf(wind),
                weatherCode = listOf(null),
                cloudCover = listOf(cloud)
            ),
            daily = DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        )
        val forecast = CityForecast(
            city = paris,
            seriesByModel = linkedMapOf(
                WeatherModel.ECMWF to hourly(WeatherModel.ECMWF, 18.0, 0.0, 30, 15.0),
                WeatherModel.UKMO_GLOBAL to hourly(WeatherModel.UKMO_GLOBAL, null, null, null, 42.0)
            )
        )

        val point = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now).single()

        assertEquals(WeatherCondition.MAINLY_CLEAR, point.condition)
        assertEquals(1, point.conditionModelCount)
        assertEquals(2, point.modelCount)
    }

    @Test
    fun `one isolated probability is mixed with deterministic occurrence`() {
        val forecast = CityForecast(
            city = paris,
            seriesByModel = linkedMapOf(
                WeatherModel.GFS to series(
                    WeatherModel.GFS, today,
                    min = 10.0, max = 20.0, rain = 0.0,
                    probability = 90, wind = 10.0, weatherCode = 0
                ),
                WeatherModel.ECMWF to series(
                    WeatherModel.ECMWF, today,
                    min = 11.0, max = 21.0, rain = 0.0,
                    probability = null, wind = 11.0, weatherCode = 0
                ),
                WeatherModel.ICON_GLOBAL to series(
                    WeatherModel.ICON_GLOBAL, today,
                    min = 12.0, max = 22.0, rain = 0.0,
                    probability = null, wind = 12.0, weatherCode = 1
                )
            )
        )

        val point = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now).single()

        assertEquals(PrecipitationSignalSource.MIXED, point.precipitationSource)
        assertEquals(30, point.precipitationPercent)
        assertEquals(0, point.wetModelCount)
        assertEquals(3, point.precipitationModelCount)
    }

    @Test
    fun `sparse probability coverage is explicitly marked mixed`() {
        val models = listOf(
            WeatherModel.GFS,
            WeatherModel.ECMWF,
            WeatherModel.ICON_GLOBAL,
            WeatherModel.ICON_EU,
            WeatherModel.GEM_GLOBAL
        )
        val forecast = CityForecast(
            city = paris,
            seriesByModel = models.mapIndexed { index, model ->
                model to series(
                    model = model,
                    date = today,
                    min = 10.0 + index,
                    max = 20.0 + index,
                    rain = 0.0,
                    probability = when (index) {
                        0 -> 0
                        1 -> 100
                        else -> null
                    },
                    wind = 10.0 + index,
                    weatherCode = 0
                )
            }.toMap()
        )

        val point = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now).single()

        assertEquals(PrecipitationSignalSource.MIXED, point.precipitationSource)
        assertEquals(25, point.precipitationPercent)
        assertTrue(DivergenceReason.PRECIPITATION in point.divergenceReasons)
    }

    @Test
    fun `daily timeline filters dates older than the local day`() {
        val yesterday = today.minusDays(1)
        val forecast = CityForecast(
            city = paris,
            seriesByModel = mapOf(
                WeatherModel.GFS to series(
                    WeatherModel.GFS, yesterday,
                    min = 10.0, max = 20.0, rain = 0.0,
                    probability = 0, wind = 10.0, weatherCode = 0
                )
            )
        )

        assertTrue(buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now).isEmpty())
    }

    @Test
    fun `timeline skips snapshots without any usable value`() {
        val emptySeries = ForecastSeries(
            model = WeatherModel.GFS,
            hourly = emptyHourly(),
            daily = DailyForecast(
                dates = listOf(today),
                tempMax = listOf(null),
                tempMin = listOf(null),
                precipitationSum = listOf(null),
                windSpeedMax = listOf(null),
                weatherCode = listOf(null),
                precipitationProbabilityMax = listOf(null)
            )
        )
        val forecast = CityForecast(paris, mapOf(WeatherModel.GFS to emptySeries))

        assertTrue(buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now).isEmpty())
    }

    private val paris = City(
        id = "paris",
        name = "Paris",
        country = "France",
        latitude = 48.85,
        longitude = 2.35,
        timezone = "Europe/Paris"
    )

    private fun series(
        model: WeatherModel,
        date: LocalDate,
        min: Double,
        max: Double,
        rain: Double,
        probability: Int?,
        wind: Double,
        weatherCode: Int
    ): ForecastSeries = ForecastSeries(
        model = model,
        hourly = emptyHourly(),
        daily = DailyForecast(
            dates = listOf(date),
            tempMax = listOf(max),
            tempMin = listOf(min),
            precipitationSum = listOf(rain),
            windSpeedMax = listOf(wind),
            weatherCode = listOf(weatherCode),
            precipitationProbabilityMax = listOf(probability)
        )
    )

    private fun emptyHourly() = HourlyForecast(
        timestamps = emptyList(),
        temperature2m = emptyList(),
        precipitation = emptyList(),
        windSpeed10m = emptyList()
    )
}
