"""Static wiring checks; geometry itself is covered by Compose instrumentation."""
from pathlib import Path
import unittest

UI = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/meteocompare/app/ui/citydetail'
GRAPHICS = (UI / 'AdaptationGraphics.kt').read_text(encoding='utf-8')
COLUMNS = (UI / 'SimplifiedTimeline.kt').read_text(encoding='utf-8')
CHRONO = (UI / 'ChronoTimeline.kt').read_text(encoding='utf-8')
DETAIL = (UI / 'CityDetailScreen.kt').read_text(encoding='utf-8')

class CompactAdaptationUiTest(unittest.TestCase):
    def test_summary_is_collapsed_and_uses_current_local_hour_not_daily_peak(self):
        section = GRAPHICS.split('internal fun TodayConvectivePotentialGraphic(', 1)[1].split('internal fun signalLabel', 1)[0]
        self.assertIn('mutableStateOf(false)', section)
        self.assertIn('hours.capeReadingAt(currentHour)', section)
        self.assertIn('if (expanded) ConvectivePotentialGraphic(', section)
        self.assertIn('showHeader = false', section)
        self.assertIn('currentHour = computeHourlyHorizon(solarZone.id, now).first', DETAIL)

    def test_thermal_popup_has_absolute_and_divergent_graphs(self):
        self.assertIn('ThermalAnomalyDetailGraph(anomalies, units)', GRAPHICS)
        self.assertIn('reference = anomaly.referenceC', GRAPHICS)
        self.assertIn('reference = 0.0, railHeight = 18.dp', GRAPHICS)
        self.assertIn('thermal_detail_absolute_', GRAPHICS)
        self.assertIn('thermal_detail_delta_', GRAPHICS)

    def test_chronologies_share_icon_and_compact_labels_with_synchronised_heights(self):
        self.assertIn('AdaptationMetric.CAPE -> Icons.Filled.ArrowUpward', GRAPHICS)
        self.assertIn('TimelineMetric(icon = adaptationMetricIcon(metric)', GRAPHICS)
        self.assertIn('DailyRangeLabel(value = reading, range = range', GRAPHICS)
        self.assertEqual(COLUMNS.count('adaptationColumnHeight(showDailyRanges, LocalDensity.current.fontScale)'), 2)
        self.assertEqual(CHRONO.count('adaptationLaneHeight(showDailyRanges, LocalDensity.current.fontScale)'), 2)
        self.assertEqual(CHRONO.count('adaptationLaneHeight(showDailyRanges, fontScale)'), 2)
        self.assertIn('adaptationLaneHeight(showRanges, LocalDensity.current.fontScale)', CHRONO)
        self.assertIn('icon = adaptationMetricIcon(AdaptationMetric.CAPE)', CHRONO)
        self.assertNotIn('adaptation_thunder_short', GRAPHICS)
