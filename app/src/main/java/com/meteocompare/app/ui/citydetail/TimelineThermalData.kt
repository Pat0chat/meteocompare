package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DayNormals
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import com.meteocompare.app.domain.util.ThermalAnomaly
import com.meteocompare.app.domain.util.dailyThermalAnomalies
import java.time.LocalDate
import java.util.Locale

/** Climate diagnostics are keyed by the actual local forecast date, not by the
 * displayed (possibly weighted) temperature or by the device's timezone.
 * Keep these readings outside timeline points, consensus and event detection. */
internal fun dailyTimelineThermalAnomalies(
    dates: List<LocalDate>, forecast: CityForecast, normals: Map<Int, DayNormals>?
): Map<LocalDate, DailyThermalAnomalies> {
    if (normals.isNullOrEmpty()) return emptyMap()
    return buildMap {
        for (date in dates.distinct()) {
            forecast.dailyThermalAnomalies(date, normals)?.let { put(date, it) }
        }
    }
}

/** A temperature difference never receives the Fahrenheit +32 offset. */
internal fun timelineThermalDeltaLabel(anomaly: ThermalAnomaly?, units: WeatherUnits, locale: Locale): String =
    units.signedDelta(anomaly?.deltaC, WeatherUnit.TEMPERATURE, 1, locale)
