package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cross-view daily consensus contract: timelines and engine comparison call this resolver. */
class ForecastConditionResolverTest {
    private val date = LocalDate.of(2026, 11, 13)
    private val zone = ZoneId.of("Europe/Paris")
    private val hours = generateSequence(date.atStartOfDay(zone).toInstant()) { it.plusSeconds(3600) }
        .takeWhile { it.isBefore(date.plusDays(1).atStartOfDay(zone).toInstant()) }
        .toList()

    private fun cityForecast(vararg rows: Pair<WeatherModel, List<Int?>>): CityForecast = CityForecast(
        city = City(id = "fixture", name = "Gif-sur-Yvette", country = "France",
            latitude = 48.702, longitude = 2.134, timezone = "Europe/Paris"),
        seriesByModel = rows.associate { (model, codes) ->
            model to ForecastSeries(
                model = model,
                hourly = HourlyForecast(
                    timestamps = hours,
                    temperature2m = List(hours.size) { 12.0 },
                    precipitation = List(hours.size) { null },
                    windSpeed10m = List(hours.size) { null },
                    weatherCode = codes
                ),
                // Deliberately no daily entries: hourly-only dates must be resolved.
                daily = DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
            )
        }
    )

    @Test fun `one native model provides a period but no independent corroboration despite missing daily axis`() {
        val result = ForecastConditionResolver.periodConsensus(
            cityForecast(WeatherModel.GFS to List(hours.size) { 0 }), date, zone)
        assertEquals(WeatherCondition.CLEAR, result.condition)
        assertEquals(ConditionStatus.ESTIMATED, result.status)
        assertEquals(date.atStartOfDay(zone).toInstant(), result.timeWindow?.start)
        assertEquals(date.plusDays(1).atStartOfDay(zone).toInstant(), result.timeWindow?.endExclusive)
        assertEquals(zone, result.timeWindow?.zone)
    }

    @Test fun `provable majority with missing hours remains explicitly incomplete`() {
        val result = ForecastConditionResolver.periodConsensus(
            cityForecast(WeatherModel.GFS to List(hours.size) { if (it < 15) 0 else null }), date, zone)
        assertEquals(WeatherCondition.CLEAR, result.condition)
        assertEquals(ConditionStatus.INCOMPLETE, result.status)
        assertTrue(ConditionReason.PARTIAL_PERIOD in result.reasons)
        assertTrue(ConditionReason.IRREVERSIBLE_MAJORITY in result.reasons)
    }

    @Test fun `one partial family does not downgrade two complete native families`() {
        val result = ForecastConditionResolver.periodConsensus(cityForecast(
            WeatherModel.GFS to List(hours.size) { 0 },
            WeatherModel.ECMWF to List(hours.size) { 0 },
            WeatherModel.ICON_GLOBAL to List(hours.size) { if (it < 15) 0 else null }
        ),date,zone)
        assertEquals(WeatherCondition.CLEAR,result.condition)
        assertEquals(ConditionStatus.RELIABLE,result.status)
        assertTrue(ConditionReason.PARTIAL_PERIOD in result.reasons)
        val mostlyPartial = ForecastConditionResolver.periodConsensus(cityForecast(
            WeatherModel.GFS to List(hours.size) { 0 },
            WeatherModel.ECMWF to List(hours.size) { if (it < 15) 0 else null },
            WeatherModel.ICON_GLOBAL to List(hours.size) { if (it < 15) 0 else null }
        ),date,zone)
        assertEquals(ConditionStatus.INCOMPLETE,mostlyPartial.status)
    }

    @Test fun `opposed native model families keep alternatives rather than inventing an icon`() {
        val base = cityForecast(WeatherModel.GFS to List(hours.size) { 0 },
            WeatherModel.ECMWF to List(hours.size) { 61 })
        // Wet WMO is a preceding-hour sample. Supply the final boundary
        // so both competing families cover exactly the same 24-hour day.
        val complete = base.copy(seriesByModel = base.seriesByModel.mapValues { (_, series) ->
            series.copy(hourly = series.hourly.copy(timestamps = hours + hours.last().plusSeconds(3600),
                weatherCode = series.hourly.weatherCode + series.hourly.weatherCode.last()))
        })
        val result = ForecastConditionResolver.periodConsensus(complete, date, zone)
        assertEquals(null, result.condition)
        assertEquals(ConditionStatus.AMBIGUOUS, result.status)
        assertTrue(WeatherCondition.CLEAR in result.alternatives)
        assertTrue(WeatherCondition.RAIN in result.alternatives)
    }

    @Test fun `different model solar bounds use common forecast solar window`() {
        val forecast = cityForecast(
            WeatherModel.GFS to List(hours.size) { 0 },
            WeatherModel.ECMWF to List(hours.size) { 0 }
        )
        val firstSunrise = Instant.parse("2026-11-13T06:30:00Z")
        val sunset = Instant.parse("2026-11-13T16:30:00Z")
        val withDistinctSolarWindows = forecast.copy(seriesByModel = forecast.seriesByModel.mapValues { (model, series) ->
            series.copy(daily = DailyForecast(
                dates = listOf(date),
                tempMax = listOf(null), tempMin = listOf(null),
                precipitationSum = listOf(null), windSpeedMax = listOf(null),
                sunrise = listOf(if (model == WeatherModel.GFS) firstSunrise else firstSunrise.plusSeconds(900)),
                sunset = listOf(sunset)
            ))
        })
        val result = ForecastConditionResolver.periodConsensus(
            withDistinctSolarWindows, date, zone, DailyConditionPeriod.DAY)
        assertEquals(WeatherCondition.CLEAR, result.condition)
        // The shared resolver already uses forecastSolarWindow for every model,
        // not individual inconsistent native windows (also true before this patch).
        assertEquals(forecastSolarWindow(withDistinctSolarWindows, date).sunrise, result.timeWindow?.start)
        assertEquals(forecastSolarWindow(withDistinctSolarWindows, date).sunset, result.timeWindow?.endExclusive)
    }

    @Test fun `genuinely absent conditions stay unavailable`() {
        val result = ForecastConditionResolver.periodConsensus(
            cityForecast(WeatherModel.GFS to List(hours.size) { null }), date, zone)
        assertEquals(null, result.condition)
        assertEquals(ConditionStatus.UNAVAILABLE, result.status)
    }
}
