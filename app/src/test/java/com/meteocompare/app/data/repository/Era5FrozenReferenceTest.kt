package com.meteocompare.app.data.repository

import com.meteocompare.app.data.remote.dto.ArchiveDailyDto
import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.dailyThermalAnomalies
import com.meteocompare.app.domain.util.ThermalAnomalyBand
import kotlin.math.abs
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in network acquisition, entirely offline execution after committing the fixtures. */
class Era5FrozenReferenceTest {
    private val cities = "paris el-nido bangkok tromso phoenix sydney tokyo mumbai zurich prague auckland honolulu cayenne yakutsk oymyakon kuwait la-paz lhasa singapore cape-town dakar kathmandu kiritimati lord-howe st-johns".split(' ')
    private fun resource(name: String) = javaClass.getResourceAsStream("/era5_reference/$name")
    private fun rows(name: String): List<List<String>> = requireNotNull(resource(name)) { "Missing ERA5 fixture $name" }
        .bufferedReader().useLines { lines -> lines.drop(1).map { it.split('\t') }.toList() }

    @Test fun `frozen ERA5 archive agrees with independent decimal means for 25 locations`() {
        val available = resource("manifest.json")?.use { true } ?: false
        if (System.getenv("METEOCOMPARE_REQUIRE_ERA5") == "1") assertTrue("Frozen ERA5 corpus is required", available)
        assumeTrue("ERA5 corpus not downloaded; see TESTING.md", available)
        var checkedCities = 0
        var checkedDays = 0
        for (city in cities) {
            val daily = rows("$city.daily.tsv")
            assertEquals("$city archive days", 3653, daily.size)
            val response = ArchiveResponseDto(0.0, 0.0, "UTC", ArchiveDailyDto(
                daily.map { it[0] }, daily.map { it[1].toDoubleOrNull() }, daily.map { it[2].toDoubleOrNull() }))
            val expected = rows("$city.normals.tsv").associate { row ->
                val (month, day) = row[0].split('-').map(String::toInt)
                DayNormals.key(month, day) to (row[1].toDouble() to row[2].toDouble())
            }
            val actualNormals = requireNotNull(ClimateArchiveAggregation.completeNormals(response, LocalDate.of(2016, 1, 1), LocalDate.of(2025, 12, 31)))
            // Exact source-order arithmetic against v1.25.0, in addition to the independent Decimal oracle.
            assertEquals("$city v1.25.0 archive equivalence", ReferenceArchiveAggregation.completeNormals(
                response, LocalDate.of(2016, 1, 1), LocalDate.of(2025, 12, 31)), actualNormals)
            val actual = actualNormals.associateBy { it.key }
            assertEquals(city, expected.keys, actual.keys)
            for ((key, pair) in expected) {
                assertEquals("$city/$key Tmax", pair.first, actual.getValue(key).tempMaxNormal, 1e-10)
                assertEquals("$city/$key Tmin", pair.second, actual.getValue(key).tempMinNormal, 1e-10)
            }
            // Reuse a real archived year as a deterministic stand-in for forecast extremes.
            // The forecast algorithm and the independent decimal oracle share no aggregation code.
            val dates = daily.map { LocalDate.parse(it[0]) }
            val model = WeatherModel.GFS
            val series = ForecastSeries(model, HourlyForecast(emptyList(), emptyList(), emptyList(), emptyList()),
                DailyForecast(dates, response.daily.tempMax, response.daily.tempMin!!, emptyList(), emptyList()))
            val location = City(city, city, country = "Fixture", latitude = 0.0, longitude = 0.0, timezone = "UTC")
            val forecast = CityForecast(location, mapOf(model to series))
            for (i in dates.indices.filter { dates[it].year == 2025 }) {
                val date = dates[i]
                val high = response.daily.tempMax[i] ?: continue
                val low = response.daily.tempMin[i] ?: continue
                if (high !in -100.0..70.0 || low !in -100.0..high) continue
                val reference = expected[DayNormals.key(date.monthValue, date.dayOfMonth)] ?: continue
                val anomaly = requireNotNull(forecast.dailyThermalAnomalies(date, actual))
                for ((computed, delta) in listOf(anomaly.max!! to (high - reference.first), anomaly.min!! to (low - reference.second))) {
                    assertEquals("$city/$date delta", delta, computed.deltaC, 1e-10)
                    // Near floating-point thresholds, compare exact numerical deltas only;
                    // the synthetic boundary matrix independently tests all exact bands.
                    if (listOf(-5.0, -3.0, 3.0, 5.0).all { abs(delta - it) > 1e-10 }) {
                        val band = when {
                            delta <= -5.0 -> ThermalAnomalyBand.MUCH_COOLER
                            delta <= -3.0 -> ThermalAnomalyBand.COOLER
                            delta >= 5.0 -> ThermalAnomalyBand.MUCH_WARMER
                            delta >= 3.0 -> ThermalAnomalyBand.WARMER
                            else -> ThermalAnomalyBand.NEAR_REFERENCE
                        }
                        assertEquals("$city/$date band", band, computed.band)
                    }
                }
            }
            checkedCities++
            checkedDays += daily.size
        }
        assertEquals(25, checkedCities)
        assertEquals(91325, checkedDays)
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=era5_locations cases=$checkedCities")
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=era5_days cases=$checkedDays")
    }
}
