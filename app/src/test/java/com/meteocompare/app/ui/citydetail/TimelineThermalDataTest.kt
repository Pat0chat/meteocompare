package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import com.meteocompare.app.domain.util.ThermalAnomaly
import com.meteocompare.app.domain.util.dailyThermalAnomalies
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class TimelineThermalDataTest {
    private val date = LocalDate.of(2028, 2, 28)
    private val leap = date.plusDays(1)
    private val march = date.plusDays(2)
    private val dates = listOf(date, leap, march)
    private val normals = listOf(DayNormals(2, 28, 20.0, 10.0), DayNormals(2, 29, 21.0, 11.0),
        DayNormals(3, 1, 25.0, 15.0)).associateBy { it.key }

    private fun forecast(zone: String = "Pacific/Kiritimati"): CityForecast {
        fun series(model: WeatherModel, max: List<Double?>, min: List<Double?>) = ForecastSeries(model,
            HourlyForecast(emptyList(), emptyList(), emptyList(), emptyList()),
            DailyForecast(dates, max, min, emptyList(), emptyList()))
        val series = listOf(
            series(WeatherModel.GFS, listOf(24.0, 21.0, 27.0), listOf(7.0, 11.0, null)),
            series(WeatherModel.ECMWF, listOf(26.0, 21.0, null), listOf(9.0, 11.0, null)),
            series(WeatherModel.ICON_EU, listOf(100.0, Double.NaN, 20.0), listOf(null, null, 30.0)))
        return CityForecast(City("x", "Test", country = "Test", latitude = 0.0, longitude = 0.0,
            timezone = zone), series.associateBy { it.model })
    }

    @Test fun matchesExistingAnomalyForEveryDisplayedDate() {
        for (zone in listOf("Pacific/Kiritimati", "America/St_Johns", "Asia/Kathmandu", "Europe/Paris")) {
            val f = forecast(zone)
            val selected = listOf(march, date, leap, leap, march.plusDays(1))
            val result = dailyTimelineThermalAnomalies(selected, f, normals)
            assertEquals(listOf(march, date, leap), result.keys.toList())
            for (day in result.keys) assertEquals(f.dailyThermalAnomalies(day, normals), result[day])
            assertEquals(DailyThermalAnomalies(ThermalAnomaly(25.0, 20.0, 2), ThermalAnomaly(8.0, 10.0, 2)), result[date])
            assertEquals(0.0, result.getValue(leap).max!!.deltaC, 0.0)
            assertEquals(0.0, result.getValue(leap).min!!.deltaC, 0.0)
            assertEquals(2.0, result.getValue(march).max!!.deltaC, 0.0)
            assertNull(result.getValue(march).min)
        }
    }

    @Test fun absentInvalidAndPartialReferencesAreNotInvented() {
        val f = forecast()
        assertTrue(dailyTimelineThermalAnomalies(dates, f, null).isEmpty())
        assertTrue(dailyTimelineThermalAnomalies(dates, f, emptyMap()).isEmpty())
        assertTrue(dailyTimelineThermalAnomalies(emptyList(), f, normals).isEmpty())
        assertTrue(dailyTimelineThermalAnomalies(dates, f.copy(seriesByModel = emptyMap()), normals).isEmpty())
        val invalid = normals.toMutableMap().apply {
            put(228, DayNormals(2, 28, Double.NaN, 10.0))
            put(229, DayNormals(2, 28, 21.0, 11.0)) // wrong date stored under leap-day key
        }
        assertEquals(setOf(march), dailyTimelineThermalAnomalies(dates, f, invalid).keys)
        val partial = mapOf(229 to normals.getValue(229))
        assertEquals(setOf(leap), dailyTimelineThermalAnomalies(dates, f, partial).keys)
    }

    @Test fun refreshesWhenForecastOrReferenceChanges() {
        val f = forecast()
        val first = dailyTimelineThermalAnomalies(dates, f, normals)
        val refreshed = normals + (228 to DayNormals(2, 28, 25.0, 8.0))
        val next = dailyTimelineThermalAnomalies(dates, f, refreshed)
        assertEquals(5.0, first.getValue(date).max!!.deltaC, 0.0)
        assertEquals(0.0, next.getValue(date).max!!.deltaC, 0.0)
        assertEquals(first[leap], next[leap])
        val newer = f.copy(seriesByModel = f.seriesByModel.mapValues { (_, s) ->
            s.copy(daily = s.daily.copy(tempMax = listOf(40.0, 30.0, 29.0)))
        })
        assertEquals(20.0, dailyTimelineThermalAnomalies(dates, newer, normals).getValue(date).max!!.deltaC, 0.0)
    }

    @Test fun modelRangesUseOnlyTheSameValidSamplesAndReferenceAsMedian() {
        val f = forecast()
        val anomalies = dailyTimelineThermalAnomalies(dates, f, normals)
        val ranges = dailyTimelineThermalRanges(f, anomalies)
        assertEquals(DailyThermalRanges(ThermalDeltaRange(4.0, 6.0), ThermalDeltaRange(-3.0, -1.0)), ranges[date])
        assertEquals(DailyThermalRanges(ThermalDeltaRange(0.0, 0.0), ThermalDeltaRange(0.0, 0.0)), ranges[leap])
        assertEquals(DailyThermalRanges(null, null), ranges[march])
        assertTrue(dailyTimelineThermalRanges(f, emptyMap()).isEmpty())
        val changed = normals + (228 to DayNormals(2, 28, 27.0, 7.0))
        assertEquals(DailyThermalRanges(ThermalDeltaRange(-3.0, -1.0), ThermalDeltaRange(0.0, 2.0)),
            dailyTimelineThermalRanges(f, dailyTimelineThermalAnomalies(dates, f, changed))[date])
    }

    @Test fun rangesFormatSignedDeltasWithoutFahrenheitOffset() {
        val metric = WeatherUnits()
        val imperial = WeatherUnits(UnitSystem.IMPERIAL)
        val crossing = ThermalDeltaRange(-2.0, 3.0)
        assertEquals("(−2,0–+3,0)", timelineThermalRangeLabel(crossing, metric, Locale.FRANCE))
        assertEquals("(−3.6–+5.4)", timelineThermalRangeLabel(crossing, imperial, Locale.US))
        assertEquals("(0.0–0.0)", timelineThermalRangeLabel(ThermalDeltaRange(-0.01, 0.01), imperial, Locale.US))
        assertNull(timelineThermalRangeLabel(null, metric, Locale.US))
        assertNull(timelineThermalRangeLabel(ThermalDeltaRange(Double.NaN, 0.0), metric, Locale.US))
        assertNull(timelineThermalRangeLabel(ThermalDeltaRange(3.0, -2.0), metric, Locale.US))
    }

    @Test fun labelsUseSignedDifferencesAndLocalizedUnits() {
        val metric = WeatherUnits()
        val imperial = WeatherUnits(UnitSystem.IMPERIAL)
        val custom = WeatherUnits(UnitSystem.CUSTOM, CustomUnitPreferences(temperature = TemperatureChoice.FAHRENHEIT))
        val mixed = WeatherUnits(UnitSystem.UK_MIXED)
        val warm = ThermalAnomaly(25.0, 20.0, 2)
        val cold = ThermalAnomaly(8.0, 10.0, 2)
        val zero = ThermalAnomaly(20.0, 20.0, 2)
        assertEquals("+5,0 °C", timelineThermalDeltaLabel(warm, metric, Locale.FRANCE))
        assertEquals("−2,0 °C", timelineThermalDeltaLabel(cold, metric, Locale.FRANCE))
        assertEquals("0,0 °C", timelineThermalDeltaLabel(zero, metric, Locale.FRANCE))
        for (units in listOf(imperial, custom)) {
            assertEquals("+9.0 °F", timelineThermalDeltaLabel(warm, units, Locale.US))
            assertEquals("−3.6 °F", timelineThermalDeltaLabel(cold, units, Locale.US))
            assertEquals("0.0 °F", timelineThermalDeltaLabel(zero, units, Locale.US))
            assertEquals("—", timelineThermalDeltaLabel(null, units, Locale.US))
        }
        assertEquals("+5.0 °C", timelineThermalDeltaLabel(warm, mixed, Locale.US))
        assertEquals("0.0 °C", timelineThermalDeltaLabel(ThermalAnomaly(19.99, 20.0, 1), metric, Locale.US))
        assertEquals("—", timelineThermalDeltaLabel(ThermalAnomaly(Double.NaN, 20.0, 1), metric, Locale.US))
    }
    @Test fun historicalExtremesUseSameNormalsWithoutModelSpread() {
        val result = historicalTimelineThermalAnomalies(listOf(
            SimplifiedTimelinePoint(date = date, tempMaxC = 24.0, tempMinC = 8.0),
            SimplifiedTimelinePoint(date = leap, tempMaxC = 21.0),
            SimplifiedTimelinePoint(date = march.plusDays(1), tempMaxC = 30.0)), normals)
        assertEquals(4.0, result.getValue(date).max!!.deltaC, 0.0)
        assertEquals(-2.0, result.getValue(date).min!!.deltaC, 0.0)
        assertEquals(1, result.getValue(date).max!!.modelCount)
        assertNull(result.getValue(leap).min)
        assertFalse(result.containsKey(march.plusDays(1)))
    }
}
