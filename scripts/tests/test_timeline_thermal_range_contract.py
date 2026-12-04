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
        self.assertIn('DailyRangeLabel(value = thermalReadingText(shortLabel, value, units)', cell)
        self.assertIn('chronoThermalHeight(fontScale, showDailyRanges)', chrono)
        self.assertIn('if (showRanges) ranges?.max else null', cell)
        self.assertIn('if (showRanges) ranges?.min else null', cell)

    def test_stacked_thermal_geometry_and_focus_share_the_measured_width(self):
        columns = (UI / 'citydetail/SimplifiedTimeline.kt').read_text(encoding='utf-8')
        chrono = (UI / 'citydetail/ChronoTimeline.kt').read_text(encoding='utf-8')
        cell = (UI / 'citydetail/TimelineThermalCell.kt').read_text(encoding='utf-8')
        self.assertIn('stacked = true', cell)
        self.assertIn('(if (showRanges) 64.dp else 40.dp)', cell)
        self.assertIn('height(timelineThermalHeight(LocalDensity.current.fontScale, showRanges))', cell)
        self.assertIn('maxOf(valueWidth, spread?.let', cell)
        self.assertIn('height(chronoThermalHeight(LocalDensity.current.fontScale, showDailyRanges))', chrono)
        self.assertIn('height = chronoThermalHeight(LocalDensity.current.fontScale, showDailyRanges)', chrono)
        self.assertIn('rememberTimelineThermalReadingWidth(', columns)
        self.assertIn('thermalReadingWidth = thermalWidth', columns)
        self.assertIn('pointWidthPx = chronoWidth.roundToPx()', columns)
        self.assertIn('columnWidth = columnWidth', columns)
        self.assertIn('maxOf(base * fontScale.coerceAtLeast(1f), thermalReadingWidth)', columns)
        self.assertIn('maxOf(148.dp * fontScale.coerceAtLeast(1f), thermalReadingWidth)', chrono)

    def test_thermal_ranges_use_explicit_stacked_layout_without_an_intro_note(self):
        columns = (UI / 'citydetail/SimplifiedTimeline.kt').read_text(encoding='utf-8')
        chrono = (UI / 'citydetail/ChronoTimeline.kt').read_text(encoding='utf-8')
        cell = (UI / 'citydetail/TimelineThermalCell.kt').read_text(encoding='utf-8')
        range_label = (UI / 'citydetail/DailyRangeLabel.kt').read_text(encoding='utf-8')
        self.assertNotIn('TimelineThermalExplanation', columns + cell)
        stacked = range_label.split('if (stacked) {', 1)[1].split('if (singleLine)', 1)[0]
        self.assertIn('Column(', stacked)
        self.assertLess(stacked.index('AnnotatedString(value)'), stacked.index('AnnotatedString(range)'))
        self.assertLess(range_label.index('if (stacked)'), range_label.index('if (range.isNullOrBlank())'))
        self.assertIn('if (!range.isNullOrBlank())', stacked)
        heading = chrono.split('if (showThermal) ChronoRowLabel(', 1)[1].split('ChronoRowLabel(', 1)[0]
        self.assertNotIn('compact = true', heading)
        self.assertNotIn('tight =', heading)
        self.assertIn('verticalPadding = 3.dp', heading)

    def test_columns_thermal_ranges_share_metric_reading_rail(self):
        columns = (UI / 'citydetail/SimplifiedTimeline.kt').read_text(encoding='utf-8')
        chrono = (UI / 'citydetail/ChronoTimeline.kt').read_text(encoding='utf-8')
        cell = (UI / 'citydetail/TimelineThermalCell.kt').read_text(encoding='utf-8')
        self.assertIn('alignWithColumnMetrics = layout == TimelineLayout.COLUMNS', columns)
        self.assertIn('"columns_daily_thermal", showDailyRanges, thermalRanges,\n                alignWithColumnMetrics = true', columns)
        self.assertNotIn('alignWithColumnMetrics = true', chrono)
        self.assertIn('val alignStart = showRanges && alignWithColumnMetrics', cell)
        self.assertIn('if (alignStart) Modifier.timelineMetricReadingInset()', cell)
        self.assertIn('timelineMetricReadingStart + timelineMetricReadingEnd else 6.dp', cell)
        self.assertIn('widest.toDp() } + readingInset + 2.dp', cell)
        self.assertIn('stacked = true, horizontalAlignment = horizontalAlignment', cell)

    def test_thermal_measurement_and_render_use_the_same_text_layout(self):
        cell = (UI / 'citydetail/TimelineThermalCell.kt').read_text(encoding='utf-8')
        label = (UI / 'citydetail/DailyRangeLabel.kt').read_text(encoding='utf-8')
        stacked = label.split('if (stacked) {', 1)[1].split('if (range.isNullOrBlank())', 1)[0]
        self.assertIn('AnnotatedString(value)', stacked)
        self.assertIn('AnnotatedString(range)', stacked)
        self.assertEqual(stacked.count('softWrap = false'), 2)
        self.assertEqual(cell.count('softWrap = false, overflow = TextOverflow.Ellipsis, maxLines = 1'), 2)
        render = (UI.parents[5] / 'androidTest/java/com/meteocompare/app/ui/citydetail/TimelineThermalRenderTest.kt').read_text(encoding='utf-8')
        self.assertIn('!result.hasVisualOverflow', render)
        self.assertIn('!result.isLineEllipsized(0)', render)
        self.assertIn('fun constrainedThermalReadingStillReportsRealTruncation()', render)
        gate = (UI.parents[7] / 'scripts/summarize_android_test_results.py').read_text(encoding='utf-8')
        self.assertIn("'constrainedThermalReadingStillReportsRealTruncation'", gate)

    def test_chrono_thermal_heading_keeps_room_without_ranges(self):
        cell = (UI / 'citydetail/TimelineThermalCell.kt').read_text(encoding='utf-8')
        self.assertIn('maxOf(64.dp * fontScale.coerceAtLeast(1f), timelineThermalHeight(fontScale, showRanges))', cell)
        self.assertIn('(if (showRanges) 64.dp else 40.dp)', cell)
        render = (UI.parents[5] / 'androidTest/java/com/meteocompare/app/ui/citydetail/TimelineThermalRenderTest.kt').read_text(encoding='utf-8')
        self.assertEqual(render.count('assertHeadingReadable()'), 3)  # definition + both modes
        self.assertIn('!result.isLineEllipsized(line)', render)
        self.assertIn('result.getLineEnd(result.lineCount - 1)', render)

    def test_chrono_thermal_heading_uses_actual_full_width_text_layout(self):
        chrono = (UI / 'citydetail/ChronoTimeline.kt').read_text(encoding='utf-8')
        heading = chrono.split('if (showThermal) ChronoRowLabel(', 1)[1].split('ChronoRowLabel(', 1)[0]
        self.assertIn('fillTitleWidth = true', heading)
        self.assertEqual(chrono.count('fillTitleWidth = true'), 1)
        self.assertIn('fillTitleWidth: Boolean = false', chrono)
        full = chrono.split('if (fillTitleWidth) {', 1)[1].split('} else {', 1)[0]
        self.assertIn('text = remember(title) { AnnotatedString(title) }', full)
        self.assertIn('modifier = Modifier.fillMaxWidth()', full)
        self.assertIn('style = titleStyle', full)
        self.assertIn('softWrap = true', full)
        self.assertIn('maxLines = 2', full)
        self.assertIn('overflow = TextOverflow.Ellipsis', full)
        render = (UI.parents[5] / 'androidTest/java/com/meteocompare/app/ui/citydetail/TimelineThermalRenderTest.kt').read_text(encoding='utf-8')
        self.assertIn('result.layoutInput.constraints.maxWidth, result.size.width', render)
        self.assertIn('!result.hasVisualOverflow', render)

    def test_jvm_benchmark_uses_current_thread_allocation_counter(self):
        benchmark = (UI.parents[5] / 'test/java/com/meteocompare/app/performance/WeatherPerformanceTest.kt')
        source = benchmark.read_text(encoding='utf-8')
        self.assertNotIn('Thread.currentThread().id', source)
        self.assertNotIn('getThreadAllocatedBytes(', source)
        self.assertEqual(2, source.count('bean.getCurrentThreadAllocatedBytes()'))
