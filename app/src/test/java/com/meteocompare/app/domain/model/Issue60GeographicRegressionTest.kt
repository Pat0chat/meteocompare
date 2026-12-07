package com.meteocompare.app.domain.model

import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.ui.citydetail.dailyTimelineThermalAnomalies
import com.meteocompare.app.ui.citydetail.dailyTimelineThermalRanges
import com.meteocompare.app.ui.citydetail.timelineThermalDeltaLabel
import java.util.Locale
import kotlin.math.abs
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
                // Both wet WMO and precipitation are stamped at the END of the slot.
                List(13) { 15.0 }, weatherCode = List(13) { if (it - 1 in listOf(1, 2, 5)) 61 else 0 })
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
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=geographic cases=$executed")
    }

    // Additional thermal fixtures; original geographic/model availability tests stay unchanged.
    private val extraThermalCities = listOf(
        city("Iakoutsk", "RU", 62.03, 129.73, "Asia/Yakutsk"),
        city("Oïmiakon", "RU", 63.46, 142.77, "Asia/Yakutsk"),
        city("Koweït", "KW", 29.38, 47.99, "Asia/Kuwait"),
        city("La Paz", "BO", -16.50, -68.15, "America/La_Paz"),
        city("Lhassa", "CN", 29.65, 91.12, "Asia/Shanghai"),
        city("Singapour", "SG", 1.35, 103.82, "Asia/Singapore"),
        city("Le Cap", "ZA", -33.92, 18.42, "Africa/Johannesburg"),
        city("Dakar", "SN", 14.72, -17.47, "Africa/Dakar"),
        city("Katmandou", "NP", 27.72, 85.32, "Asia/Kathmandu"),
        city("Kiritimati", "KI", 1.87, -157.43, "Pacific/Kiritimati"),
        city("Lord Howe", "AU", -31.55, 159.08, "Australia/Lord_Howe"),
        city("Saint-Jean de Terre-Neuve", "CA", 47.56, -52.71, "America/St_Johns")
    )

    @Test fun `25 locations four seasons and thirteen thermal boundaries with model medians`() {
        // Synthetic January, April, July, October maxima and diurnal ranges, not observations.
        val climates = listOf(
            listOf(7, 16, 25, 16, 7), listOf(30, 33, 31, 31, 5),
            listOf(32, 36, 33, 32, 8), listOf(-3, 4, 15, 5, 6),
            listOf(19, 30, 41, 32, 16), listOf(27, 23, 17, 22, 8),
            listOf(10, 19, 30, 22, 9), listOf(30, 34, 30, 33, 7),
            listOf(4, 14, 24, 15, 9), listOf(3, 15, 25, 14, 10),
            listOf(24, 20, 14, 18, 7), listOf(27, 28, 30, 29, 6),
            listOf(30, 31, 31, 32, 5), listOf(-38, 2, 26, -8, 15),
            listOf(-46, -3, 23, -12, 20), listOf(19, 34, 48, 36, 15),
            listOf(15, 16, 14, 17, 17), listOf(7, 15, 23, 17, 19),
            listOf(31, 32, 32, 31, 3), listOf(27, 23, 17, 22, 9),
            listOf(25, 25, 30, 31, 5), listOf(18, 28, 28, 26, 13),
            listOf(30, 31, 30, 30, 3), listOf(25, 23, 18, 21, 4),
            listOf(0, 7, 21, 12, 8)
        )
        val boundaries = listOf(
            -5.01 to ThermalAnomalyBand.MUCH_COOLER, -5.0 to ThermalAnomalyBand.MUCH_COOLER,
            -4.99 to ThermalAnomalyBand.COOLER, -3.01 to ThermalAnomalyBand.COOLER,
            -3.0 to ThermalAnomalyBand.COOLER, -2.99 to ThermalAnomalyBand.NEAR_REFERENCE,
            0.0 to ThermalAnomalyBand.NEAR_REFERENCE, 2.99 to ThermalAnomalyBand.NEAR_REFERENCE,
            3.0 to ThermalAnomalyBand.WARMER, 3.01 to ThermalAnomalyBand.WARMER,
            4.99 to ThermalAnomalyBand.WARMER, 5.0 to ThermalAnomalyBand.MUCH_WARMER,
            5.01 to ThermalAnomalyBand.MUCH_WARMER
        )
        val locations = cases.map { it.city } + extraThermalCities
        assertEquals(25, locations.size)
        assertEquals(locations.size, climates.size)
        var executed = 0
        for ((i, location) in locations.withIndex()) for ((season, month) in listOf(1, 4, 7, 10).withIndex()) {
            val date = LocalDate.of(2028, month, 15)
            val high = climates[i][season].toDouble()
            val low = high - climates[i][4]
            val normal = DayNormals(month, 15, high, low)
            for ((delta, band) in boundaries) {
                val id = "${location.name}/$date/$delta"
                val series = listOf(WeatherModel.GFS, WeatherModel.ECMWF, WeatherModel.ICON_GLOBAL).mapIndexed { n, model ->
                    val offset = (n - 1).toDouble()
                    ForecastSeries(model, HourlyForecast(emptyList(), emptyList(), emptyList(), emptyList()),
                        DailyForecast(listOf(date), listOf(high + delta + offset),
                            listOf(low + delta + offset), emptyList(), emptyList()))
                }
                val forecast = CityForecast(location, series.associateBy { it.model })
                val actual = forecast.dailyThermalAnomalies(date, mapOf(normal.key to normal))!!
                assertEquals(id, band, actual.max!!.band)
                assertEquals(id, band, actual.min!!.band)
                assertEquals(id, delta, actual.max.deltaC, 1e-10)
                assertEquals(id, delta, actual.min.deltaC, 1e-10)
                assertEquals(id, 3, actual.max.modelCount)
                // Both daily layouts consume this display-only map and formatter.
                // The independent oracle uses the fixture delta (not the displayed consensus).
                val displayed = dailyTimelineThermalAnomalies(listOf(date), forecast, mapOf(normal.key to normal)).getValue(date)
                assertEquals(id, actual, displayed)
                val ranges = dailyTimelineThermalRanges(forecast, mapOf(date to displayed)).getValue(date)
                for (range in listOf(ranges.max!!, ranges.min!!)) {
                    assertEquals(id, delta - 1.0, range.lowC, 1e-10)
                    assertEquals(id, delta + 1.0, range.highC, 1e-10)
                }
                val sign = if (delta < 0.0) "−" else if (delta > 0.0) "+" else ""
                val celsius = sign + String.format(Locale.FRANCE, "%.1f", abs(delta)) + " °C"
                val fahrenheit = sign + String.format(Locale.US, "%.1f", abs(delta) * 1.8) + " °F"
                for (reading in listOf(displayed.max, displayed.min)) {
                    assertEquals(id, celsius, timelineThermalDeltaLabel(reading, WeatherUnits(), Locale.FRANCE))
                    assertEquals(id, fahrenheit, timelineThermalDeltaLabel(reading, WeatherUnits(UnitSystem.IMPERIAL), Locale.US))
                }
                assertEquals(id, actual, forecast.copy(seriesByModel = series.reversed().associateBy { it.model })
                    .dailyThermalAnomalies(date, mapOf(normal.key to normal)))
                executed++
            }
        }
        assertEquals(1300, executed)
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=thermal cases=$executed")
    }

    @Test fun `calendar boundaries and half hour transitions keep exact local days`() {
        var executed = 0
        val locations = cases.map { it.city } + extraThermalCities
        for (location in locations) for (date in listOf(LocalDate.of(2028, 2, 29),
            LocalDate.of(2027, 12, 31), LocalDate.of(2028, 1, 1), LocalDate.of(2026, 4, 5), LocalDate.of(2026, 10, 4))) {
            val zone = ZoneId.of(location.timezone)
            val start = date.atStartOfDay(zone).toInstant()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant()
            val times = listOf(start.minusSeconds(1), start, end.minusSeconds(1), end)
            val model = WeatherModel.GFS
            val series = ForecastSeries(model, HourlyForecast(times, emptyList(), emptyList(), emptyList(),
                cape = listOf(9000.0, 1500.0, 1500.0, 10000.0)),
                DailyForecast(listOf(date.minusDays(1), date, date.plusDays(1)), listOf(0.0, 25.0, 40.0),
                    listOf(-5.0, 15.0, 30.0), emptyList(), emptyList()))
            val forecast = CityForecast(location, mapOf(model to series))
            val id = "${location.name}/$date"
            assertEquals(id, listOf(start, end.minusSeconds(1)), forecast.convectiveHours(start, end).map { it.instant })
            assertEquals(id, start, forecast.dailyConvectivePotential(date, zone).peakCape!!.instant)
            val normal = DayNormals(date.monthValue, date.dayOfMonth, 20.0, 15.0)
            val anomaly = forecast.dailyThermalAnomalies(date, mapOf(normal.key to normal))!!
            assertEquals(id, ThermalAnomalyBand.MUCH_WARMER, anomaly.max!!.band)
            assertEquals(id, ThermalAnomalyBand.NEAR_REFERENCE, anomaly.min!!.band)
            executed++
        }
        val lordHowe = ZoneId.of("Australia/Lord_Howe")
        for ((date, minutes) in listOf(LocalDate.of(2026, 4, 5) to 1470L, LocalDate.of(2026, 10, 4) to 1410L)) {
            assertEquals(minutes, Duration.between(date.atStartOfDay(lordHowe), date.plusDays(1).atStartOfDay(lordHowe)).toMinutes())
        }
        assertEquals(125, executed)
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=calendar cases=$executed")
    }

}
