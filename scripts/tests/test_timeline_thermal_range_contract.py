"""Static wiring checks; runtime layout is verified by Android instrumentation."""
from pathlib import Path
import unittest

UI = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/meteocompare/app/ui'


class ThermalRangeContractTest(unittest.TestCase):
    def test_home_uses_observable_locale(self):
        source = (UI / 'citylist/CityListScreen.kt').read_text(encoding='utf-8')
        self.assertNotIn('Locale.getDefault()', source)
        self.assertIn('windValue(windScore, units, locale)', source)
        self.assertIn('val locale = LocalLocale.current.platformLocale', source)

    def test_both_layouts_forward_range_state(self):
        columns = (UI / 'citydetail/SimplifiedTimeline.kt').read_text(encoding='utf-8')
        chrono = (UI / 'citydetail/ChronoTimeline.kt').read_text(encoding='utf-8')
        cell = (UI / 'citydetail/TimelineThermalCell.kt').read_text(encoding='utf-8')
        self.assertIn('"columns_daily_thermal", showDailyRanges, thermalRanges', columns)
        self.assertIn('"timeline_daily_thermal", showDailyRanges, point.date?.let(thermalRanges::get)', chrono)
        self.assertIn('DailyRangeLabel(value = "Δ $shortLabel $compactValue"', cell)
        self.assertIn('timelineThermalHeight(fontScale, showDailyRanges)', chrono)
        self.assertIn('if (showRanges) ranges?.max else null', cell)
        self.assertIn('if (showRanges) ranges?.min else null', cell)
