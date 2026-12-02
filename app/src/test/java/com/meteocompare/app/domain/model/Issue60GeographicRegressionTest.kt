package com.meteocompare.app.domain.model

import com.meteocompare.app.domain.util.dailyPrecipitationPeak
import com.meteocompare.app.domain.util.precipitationIntensityForHour
import com.meteocompare.app.domain.util.dailyThermalAnomalies
import com.meteocompare.app.domain.util.ThermalAnomalyBand
import com.meteocompare.app.domain.util.dailyConvectivePotential
import com.meteocompare.app.domain.util.ConvectiveSignal
import com.meteocompare.app.domain.util.convectiveHours
import com.meteocompare.app.domain.util.capeReadingAt
import com.meteocompare.app.ui.citylist.ScenarioChartMetric
import com.meteocompare.app.ui.citylist.scenarioChartSeries
import java.time.LocalDate
import java.time.ZoneId
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test

/** Offline, deterministic cases; coordinates are representative, not live API probes. */
class Issue60GeographicRegressionTest {
    private data class Fixture(val city: City, val regional: WeatherModel?, val foreign: Boolean = true)
    private fun city(name: String, code: String, lat: Double, lon: Double, tz: String) =
        City(name, name, country = code, countryCode = code, latitude = lat, longitude = lon, timezone = tz)
    private val cases = listOf(
        Fixture(city("Paris", "FR", 48.86, 2.35, "Europe/Paris"), WeatherModel.AROME_FRANCE_HD, false),
        Fixture(city("El Nido", "PH", 11.20, 119.41, "Asia/Manila"), null),
        Fixture(city("Bangkok", "TH", 13.75, 100.50, "Asia/Bangkok"), null),
        Fixture(city("Tromsø", "NO", 69.65, 18.96, "Europe/Oslo"), WeatherModel.METNO_NORDIC),
        Fixture(city("Phoenix", "US", 33.45, -112.07, "America/Phoenix"), WeatherModel.HRRR_CONUS),
        Fixture(city("Sydney", "AU", -33.87, 151.21, "Australia/Sydney"), null),
        Fixture(city("Tokyo", "JP", 35.68, 139.69, "Asia/Tokyo"), null),
        Fixture(city("Mumbai", "IN", 19.08, 72.88, "Asia/Kolkata"), null),
        Fixture(city("Zurich", "CH", 47.38, 8.54, "Europe/Zurich"), WeatherModel.METEOSWISS_ICON_CH2),
        Fixture(city("Prague", "CZ", 50.08, 14.44, "Europe/Prague"), WeatherModel.CHMI_ALADIN_CENTRAL_EUROPE),
        Fixture(city("Auckland", "NZ", -36.85, 174.76, "Pacific/Auckland"), null),
        Fixture(city("Honolulu", "US", 21.31, -157.86, "Pacific/Honolulu"), null),
        Fixture(city("Cayenne", "FR", 4.94, -52.33, "America/Cayenne"), null, false)
    )
    private val day = LocalDate.of(2026, 7, 15)

    @Test fun `scenario intervals preserve local hour across all geographic fixtures and seasons`() {
        for (fixture in cases) for (month in listOf(1, 7)) {
            val zone = ZoneId.of(fixture.city.timezone)
            val start = LocalDate.of(2026, month, 15).atTime(22, 0).atZone(zone).toInstant()
            val model = WeatherModel.GFS
            val hourly = HourlyForecast((0..12).map { start.plusSeconds(it * 3600L) },
                List(13) { 24.0 }, listOf(99.0) + List(12) { if (it in listOf(1, 2, 5)) 0.8 else 0.0 },
                List(13) { 15.0 }, weatherCode = List(13) { if (it in listOf(1, 2, 5)) 61 else 0 })
            val series = ForecastSeries(model, hourly, DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
            val scenario = com.meteocompare.app.domain.util.WeatherScenarioBuilder.next12h(CityForecast(fixture.city, mapOf(model to series)), start).single()
            assertEquals(fixture.city.name, start, scenario.startInstant)
            assertEquals(fixture.city.name, listOf(ScenarioWindow(1, 3), ScenarioWindow(5, 6)), scenario.wetWindows)
            assertEquals(fixture.city.name, 12, scenario.members.single().hours.size)
            val chart = scenarioChartSeries(scenario, ScenarioChartMetric.PRECIPITATION)
            assertEquals(fixture.city.name, 12, chart.slots.size)
            // Rain accumulations are labelled at the end of the future slot, not its start.
            for (offset in 0 until 12) {
                val expected = if (offset in listOf(1, 2, 5)) 0.8 else 0.0
                assertEquals(fixture.city.name + " slot $offset", expected, chart.slots[offset]!!.median, 1e-9)
            }
        }
    }

    @Test fun `all geographic fixtures preserve global models and distinguish missing regional data`() {
        for (fixture in cases) {
            val city = fixture.city
            val errors = WeatherModel.entries.associateWith { "missing" }
            val forecast = CityForecast(city, emptyMap(), errors)
            for (model in WeatherModel.entries.filter { it.coverage == Coverage.GLOBAL }) {
                assertEquals(city.name + model.name, if (model == WeatherModel.BOM_ACCESS) ModelAvailability.DISCONTINUED else ModelAvailability.NO_DATA, forecast.modelAvailability(model))
            }
            fixture.regional?.let { assertEquals(city.name, ModelAvailability.NO_DATA, forecast.modelAvailability(it)) }
            if (fixture.regional == null) {
                for (model in WeatherModel.entries.filter { it.coverage != Coverage.GLOBAL }) {
                    // These fixtures lie well outside the regional model envelopes.
                    assertEquals(city.name + model.name, ModelAvailability.OUTSIDE_ESTIMATED_COVERAGE,
                        forecast.modelAvailability(model))
                }
            }
            assertEquals(city.name, fixture.foreign, !city.isFrenchLocation)
        }
    }

    @Test fun `a real series overrides geography and preferences stay independent of city`() {
        val model = WeatherModel.AROME_FRANCE_HD
        val selection = WeatherModel.MVP_SELECTION.toList()
        val city = cases[1].city
        val series = ForecastSeries(model, HourlyForecast(emptyList(), emptyList(), emptyList(), emptyList()),
            DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
        val missing = CityForecast(city, emptyMap(), mapOf(model to "missing"))
        assertEquals(ModelAvailability.OUTSIDE_ESTIMATED_COVERAGE, missing.modelAvailability(model))
        assertEquals(ModelAvailability.AVAILABLE, missing.copy(seriesByModel = mapOf(model to series)).modelAvailability(model))
        assertEquals(ModelAvailability.NOT_REQUESTED, missing.copy(errors = emptyMap()).modelAvailability(model))
        assertEquals(selection, WeatherModel.MVP_SELECTION)
        assertEquals(ModelAvailability.NO_DATA, missing.copy(city = cases.first().city).modelAvailability(model))
        assertFalse(model.isOutsideEstimatedCoverage(city.copy(latitude = Double.NaN)))
    }

    @Test fun `foreign cities never show official all clear and French ones without data stay unknown`() {
        for (fixture in cases) {
            val start = day.atStartOfDay(ZoneId.of(fixture.city.timezone)).toInstant()
            val actual = officialVigilanceStatus(fixture.city, null, start, start.plusSeconds(3600))
            assertEquals(fixture.city.name, if (fixture.foreign) OfficialVigilanceStatus.UNSUPPORTED_LOCATION
                else OfficialVigilanceStatus.UNAVAILABLE, actual)
        }
    }

    @Test fun `same daily total can have very different peaks across every climate and timezone`() {
        for (fixture in cases) {
            val zone = ZoneId.of(fixture.city.timezone)
            val start = day.atStartOfDay(zone).toInstant()
            val count = Duration.between(start, day.plusDays(1).atStartOfDay(zone).toInstant()).toHours().toInt()
            val times = (1..count).map { start.plusSeconds(it * 3600L) }
            val steady = List(count) { if (it < 12) 2.0 else 0.0 }
            val burst = List(count) { if (it == count - 1) 24.0 else 0.0 }
            assertEquals(steady.sum(), burst.sum(), 0.0)
            val a = HourlyForecast(times, emptyList(), steady, emptyList()).dailyPrecipitationPeak(day, zone)!!
            val b = HourlyForecast(times, emptyList(), burst, emptyList()).dailyPrecipitationPeak(day, zone)!!
            assertEquals(fixture.city.name, 2.0, a.amountMm, 0.0)
            assertEquals(fixture.city.name, 24.0, b.amountMm, 0.0)
            assertTrue(a.complete && b.complete)
            assertEquals(day.plusDays(1).atStartOfDay(zone).toInstant(), b.end)
        }
    }
    @Test fun `thermal anomaly and convective evidence across thirteen climates`() {
        val climateMax = listOf(25.0, 31.0, 33.0, 15.0, 41.0, 17.0, 30.0, 30.0, 24.0, 25.0, 14.0, 30.0, 31.0)
        for ((index, fixture) in cases.withIndex()) {
            val city = fixture.city
            val zone = ZoneId.of(city.timezone)
            val start = day.atStartOfDay(zone).toInstant()
            val end = day.plusDays(1).atStartOfDay(zone).toInstant()
            val normalMax = climateMax[index]
            val normals = mapOf(715 to DayNormals(7, 15, normalMax, normalMax - 8))
            val model = WeatherModel.GFS
            val series = ForecastSeries(model,
                HourlyForecast(listOf(start, start.plusSeconds(3600), end), emptyList(), listOf(0.0, 2.0, 0.0), emptyList(),
                    cape = listOf(1500.0, 0.0, 9000.0)),
                DailyForecast(listOf(day), listOf(normalMax + 1), listOf(normalMax - 7), emptyList(), emptyList()))
            val f = CityForecast(city, mapOf(model to series))
            val anomalies = f.dailyThermalAnomalies(day, normals)!!
            assertEquals(city.name, ThermalAnomalyBand.NEAR_REFERENCE, anomalies.max!!.band)
            assertEquals(city.name, 1.0, anomalies.min!!.deltaC, 0.0)
            val extreme = f.copy(seriesByModel = mapOf(model to series.copy(daily = series.daily.copy(tempMax = listOf(normalMax + 6)))))
            assertEquals(city.name, ThermalAnomalyBand.MUCH_WARMER, extreme.dailyThermalAnomalies(day, normals)!!.max!!.band)
            val currentHours = f.convectiveHours(start, end)
            assertEquals(city.name, 1500.0, currentHours.capeReadingAt(start)!!, 0.0)
            assertEquals(city.name, 0.0, currentHours.capeReadingAt(start.plusSeconds(3600))!!, 0.0)
            assertNull(currentHours.capeReadingAt(end))
            val convection = f.dailyConvectivePotential(day, zone)
            assertEquals(city.name, 1500.0, convection.peakCape!!.capeMedian!!, 0.0)
            assertEquals(city.name, ConvectiveSignal.INSTABILITY_AND_PRECIPITATION, convection.strongestSignal!!.signal)
        }
    }
    /** Cross product of independently specified outcomes with two seasons and all 13 locations.
     * Climate references are synthetic fixtures, not observed climatology. */
    @Test fun `seasonal geographic matrix keeps zeros missing data and convective signals distinct`() {
        data class Scenario(val name: String, val delta: Double, val referenceAvailable: Boolean,
            val cape: Double?, val rain: Double?, val code: Int?, val expectedCape: Double?,
            val expectedRate: Double?, val expectedBand: ThermalAnomalyBand?, val expectedSignal: ConvectiveSignal?)
        val scenarios = listOf(
            Scenario("dry", 0.0, true, 0.0, 0.0, 0, 0.0, 0.0, ThermalAnomalyBand.NEAR_REFERENCE, null),
            Scenario("wet instability", 5.0, true, 2400.0, 15.0, 61, 2400.0, 15.0,
                ThermalAnomalyBand.MUCH_WARMER, ConvectiveSignal.INSTABILITY_AND_PRECIPITATION),
            Scenario("corrupt with thunder code", -5.0, true, 20_001.0, 5_001.0, 95, null, null,
                ThermalAnomalyBand.MUCH_COOLER, ConvectiveSignal.THUNDERSTORM_CODE),
            Scenario("missing rain and reference", 6.0, false, 1500.0, null, null, 1500.0, null,
                null, ConvectiveSignal.INSTABILITY)
        )
        val winterMax = listOf(7.0, 30.0, 32.0, -3.0, 19.0, 27.0, 10.0, 30.0, 4.0, 3.0, 24.0, 27.0, 30.0)
        val summerMax = listOf(25.0, 31.0, 33.0, 15.0, 41.0, 17.0, 30.0, 30.0, 24.0, 25.0, 14.0, 30.0, 31.0)
        var executed = 0
        for ((i, fixture) in cases.withIndex()) {
            val zone = ZoneId.of(fixture.city.timezone)
            for ((date, normalMax) in listOf(LocalDate.of(2026, 1, 15) to winterMax[i], day to summerMax[i])) {
                val start = date.atStartOfDay(zone).toInstant()
                for (scenario in scenarios) {
                    val id = "${fixture.city.name}/$date/${scenario.name}"
                    val model = WeatherModel.GFS
                    val series = ForecastSeries(model,
                        HourlyForecast(listOf(start, start.plusSeconds(3600)), emptyList(), listOf(0.0, scenario.rain), emptyList(),
                            weatherCode = listOf(scenario.code, null), cape = listOf(scenario.cape, null)),
                        DailyForecast(listOf(date), listOf(normalMax + scenario.delta), listOf(normalMax - 10 + scenario.delta),
                            listOf(scenario.rain), emptyList()))
                    val f = CityForecast(fixture.city, mapOf(model to series))
                    val normals = if (scenario.referenceAvailable) mapOf(DayNormals.key(date.monthValue, date.dayOfMonth) to
                        DayNormals(date.monthValue, date.dayOfMonth, normalMax, normalMax - 10)) else null
                    val anomalies = f.dailyThermalAnomalies(date, normals)
                    assertEquals(id, scenario.expectedBand, anomalies?.max?.band)
                    assertEquals(id, scenario.expectedBand, anomalies?.min?.band)
                    val peak = f.dailyPrecipitationPeak(date, zone)
                    assertEquals(id, scenario.expectedRate, peak.maxMm)
                    assertEquals(id, scenario.expectedRate, f.precipitationIntensityForHour(start).maxMm)
                    val convection = f.dailyConvectivePotential(date, zone)
                    assertEquals(id, scenario.expectedCape, convection.peakCape?.capeMedian)
                    assertEquals(id, scenario.expectedSignal, convection.strongestSignal?.signal)
                    assertEquals(id, ModelAvailability.AVAILABLE, f.modelAvailability(model))
                    executed++
                }
            }
        }
        assertEquals(104, executed)
    }
}
