package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.UnitSystem
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import com.meteocompare.app.domain.util.ThermalAnomaly
import com.meteocompare.app.ui.preview.MeteoComponentPreview
import com.meteocompare.app.ui.preview.MeteoPreviewSurface
import java.time.LocalDate

/** Exercise the real cell and its width calculation with deterministic, offline data. */
@MeteoComponentPreview
@Composable
private fun TimelineThermalCellPreview() {
    MeteoPreviewSurface {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ThermalPreviewRow("Columns · no ranges", true, false, WeatherUnits())
            ThermalPreviewRow("Columns · ranges", true, true, WeatherUnits())
            ThermalPreviewRow("Timeline · no ranges", false, false, WeatherUnits())
            ThermalPreviewRow("Timeline · ranges (°F)", false, true, WeatherUnits(UnitSystem.IMPERIAL))
        }
    }
}

@Composable
private fun ThermalPreviewRow(label: String, columns: Boolean, showRanges: Boolean, units: WeatherUnits) {
    val first = LocalDate.of(2026, 12, 4)
    val second = first.plusDays(1)
    val points = listOf(SimplifiedTimelinePoint(date = first), SimplifiedTimelinePoint(date = second))
    val anomalies = mapOf(
        first to DailyThermalAnomalies(ThermalAnomaly(15.0, 10.0, 3), ThermalAnomaly(3.0, 5.0, 3)),
        second to DailyThermalAnomalies(ThermalAnomaly(10.0, 10.0, 1), null)
    )
    val ranges = mapOf(first to DailyThermalRanges(ThermalDeltaRange(4.0, 6.0), ThermalDeltaRange(-3.0, -1.0)))
    val thermalWidth = rememberTimelineThermalReadingWidth(
        points, anomalies, ranges, units, showRanges, alignWithColumnMetrics = columns
    )
    val fontScale = LocalDensity.current.fontScale
    val width = if (columns) {
        timelineColumnWidth(DisplayMode.DAILY, showRanges, true, fontScale, thermalWidth)
    } else {
        chronoPointWidth(DisplayMode.DAILY, showRanges, true, fontScale, thermalWidth)
    }
    val height = if (columns) timelineThermalHeight(fontScale, showRanges) else chronoThermalHeight(fontScale, showRanges)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            points.forEachIndexed { index, point ->
                Box(Modifier.width(width).height(height), contentAlignment = Alignment.Center) {
                    TimelineThermalCell(
                        anomalies = point.date?.let(anomalies::get), units = units, tag = "preview_thermal_$index",
                        showRanges = showRanges, ranges = point.date?.let(ranges::get), alignWithColumnMetrics = columns
                    )
                }
            }
        }
    }
}
