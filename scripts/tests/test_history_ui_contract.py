"""Static integration guards for history UI; geometry is tested on Android."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / 'app/src/main/java/com/meteocompare/app/ui/citydetail'
HISTORY = (UI / 'HistoricalWeatherUi.kt').read_text(encoding="utf-8")
COLUMNS = (UI / 'SimplifiedTimeline.kt').read_text(encoding="utf-8")
CHRONO = (UI / 'ChronoTimeline.kt').read_text(encoding="utf-8")


class HistoricalUiContract(unittest.TestCase):
    def test_past_uses_shared_column_and_unified_chrono_grid(self):
        adapter = COLUMNS.split('internal fun HistoricalDayColumn(', 1)[1].split('private fun TimelinePointColumn(', 1)[0]
        self.assertIn('TimelinePointColumn(point = point', adapter)
        self.assertIn('points = chronoPoints', COLUMNS)
        self.assertIn('pastCount = pastDates.size', COLUMNS)
        self.assertIn('if (pastCount > 0 && index == pastCount) started = false', CHRONO)
        self.assertNotIn('chronoHistoryVisible', COLUMNS)

    def test_missing_data_has_no_manufactured_probabilities(self):
        adapter = COLUMNS.split('internal fun historicalTimelinePoint(', 1)[1].split('@Composable', 1)[0]
        for unexpected in ('consensusPercent', 'dayCondition', 'nightCondition', 'precipitationProbability', '?: 0'):
            self.assertNotIn(unexpected, adapter)
        self.assertIn('precipitationMm = day?.precipitation', adapter)

    def test_history_load_remains_visibility_gated(self):
        self.assertIn('chronoScrollState.value < chronoPastOffset', COLUMNS)
        self.assertIn('if (visible) history?.onVisible?.invoke()', COLUMNS)
        self.assertIn('rememberScrollState(initial = chronoPastOffset)', COLUMNS)
        self.assertIn('rememberLazyListState(initialFirstVisibleItemIndex = pastDates.size)', COLUMNS)
        self.assertIn('history_show_past', HISTORY)
        self.assertIn('history_show_today', HISTORY)

    def test_visual_popup_and_no_export(self):
        for expected in ('HistoryErrorRail', 'HistoryMagnitudeRail', 'HistoryEvolutionPlot', 'history_tab_', 'history_lead_menu', 'history_statistics_menu', 'history_coverage'):
            self.assertIn(expected, HISTORY)
        for forbidden in ('CreateDocument', 'rememberLauncherForActivityResult', 'history_export', 'allowExport', 'openOutputStream'):
            self.assertNotIn(forbidden, HISTORY)
        self.assertIn('if (error != null && error.isFinite())', HISTORY)
        self.assertIn('if (error == 0.0)', HISTORY)

    def test_past_header_spacing_is_shared(self):
        self.assertIn('val contextTopInset = if (mode == DisplayMode.DAILY) 4.dp else 0.dp', COLUMNS)
        self.assertIn('Modifier.height(contextHeight + contextTopInset).padding(top = contextTopInset)', COLUMNS)
        self.assertIn('21.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)', COLUMNS)
        self.assertIn('history_past_label', COLUMNS)

    def test_past_forecast_headers_use_the_target_day_age_not_the_capture_lead(self):
        adapter = COLUMNS.split('internal fun HistoricalDayColumn(', 1)[1].split('private fun TimelinePointColumn(', 1)[0]
        self.assertIn('pastForecastDayLabel(date, today)', adapter)
        chrono_header = CHRONO.split('private fun ChronoDateLane(', 1)[1].split('private fun ChronoTemperaturePlot(', 1)[0]
        self.assertIn('pastForecastDayLabel(pastDate, today)', chrono_header)
        for header in (adapter, chrono_header):
            self.assertNotIn('pastForecastLeadDays?.let', header)
            self.assertNotIn('history_snapshot_lead_short', header)
        self.assertIn('ChronoUnit.DAYS.between(date, today)', (UI / 'DisplayMode.kt').read_text(encoding="utf-8"))
        self.assertIn('R.string.history_day_offset_short', HISTORY)
        self.assertIn('R.string.history_snapshot_lead, snapshot.leadDays(zone)', HISTORY)
        self.assertIn('R.string.history_snapshot_missing_short', CHRONO.split('private fun ChronoAgreementLane(', 1)[1])

    def test_daily_axis_distinguishes_periods_without_replacing_event_markers(self):
        ruler = COLUMNS.split('private fun TimelineEventRulerSegment(', 1)[1].split('private fun eventMarkerLabel(', 1)[0]
        self.assertIn('PathEffect.dashPathEffect', ruler)
        self.assertIn('dailyPhase == DailyColumnPhase.PAST || historyBoundary', ruler)
        self.assertIn('if (!showEndCap) half(end, dailyPhase == DailyColumnPhase.PAST)', ruler)
        self.assertIn('style = Stroke(1.5.dp.toPx())', ruler)
        self.assertIn('if (events.isEmpty())', ruler)
        self.assertIn('if (dailyPhase == null) HorizontalDivider', ruler)
        self.assertIn('eventMarkerColor(event)', ruler)
        self.assertIn('TAG_TIMELINE_EVENT_MARKER', ruler)
        self.assertIn('if (mode == DisplayMode.DAILY) point.date == today else index == 0', COLUMNS)

    def test_daily_period_surfaces_and_review_keep_shared_geometry(self):
        self.assertIn('endsHistory = index == pastDates.lastIndex', COLUMNS)
        self.assertIn('isFirst = isFirst || historyBoundary', COLUMNS)
        self.assertIn('isLast = isLast || endsHistory', COLUMNS)
        self.assertIn('if (dailyPhase == null && !isLast)', COLUMNS)
        self.assertIn('columns_today_label', COLUMNS)
        self.assertIn('columns_forecast_label', COLUMNS)
        column = COLUMNS.split('private fun TimelinePointColumn(', 1)[1].split(
            'private fun TemperatureHeatmapBand(', 1)[0]
        # Both history modes open the selected day's popup, with an appropriate
        # accessibility action label. Only real archived forecasts show consensus.
        self.assertIn('onClickLabel = stringResource(if (pastForecastMode) '
                      'R.string.history_mode_forecast else R.string.history_verification)', column)
        self.assertIn('onClick = requireNotNull(onHistoricalClick)', column)
        review, consensus = column.rsplit('if (historical && point.pastForecastLeadDays == null)', 1)[1].split(
            '} else TimelineConsensus(point, onConvergenceClick)', 1)
        self.assertIn('history_review_pill', review)
        self.assertIn('Modifier.height(26.dp)', review)
        self.assertIn('if (pastForecastMode) R.string.history_snapshot_missing_short '
                      'else R.string.history_review_short', review)
        self.assertNotIn('history_review_pill', consensus)
        self.assertIn('Modifier.height(26.dp)', COLUMNS.split('private fun TimelineConsensus(', 1)[1])
        # Screen-level routing preserves the historical verification dialog
        # while opening the dedicated archive popup for Past forecasts.
        screen = (UI / 'CityDetailScreen.kt').read_text(encoding="utf-8")
        self.assertIn('if (past.mode == HistoryMode.PAST_FORECASTS) PastForecastDialog(', screen)
        self.assertIn('else HistoricalVerificationDialog(', screen)

    def test_popup_uses_one_contextual_menu_per_tab_and_all_metrics(self):
        for obsolete in ('history_variable_', 'history_window_', 'mutableIntStateOf(0) }\n    var variable'):
            self.assertNotIn(obsolete, HISTORY)
        self.assertEqual(HISTORY.count('HistoryMenu('), 4)  # declaration + one call per tab
        for tag in ('history_lead_menu', 'history_series_menu', 'history_statistics_menu', 'history_model_details_', 'history_model_values_', 'history_model_bias_'):
            self.assertIn(tag, HISTORY)
        self.assertIn('listOf(7, 30).flatMap', HISTORY)
        self.assertIn('if (lead != state.lead) onLead(lead)', HISTORY)
        self.assertIn('HistoryMetricSpec.entries.forEach', HISTORY)
        self.assertIn('if (names.size > 1)', HISTORY)
        self.assertIn('errorScales.getValue(metric)', HISTORY)
        self.assertIn('scales.getValue(metric)', HISTORY)

    def test_expanded_statistics_use_shared_heading_and_aligned_signed_values(self):
        stats = HISTORY.split('val stats = remember(report, window)', 1)[1].split('private fun HistoryMetricSpec.tagSuffix()', 1)[0]
        summary, details = stats.split('HorizontalDivider(Modifier.testTag("history_model_bias_$model"))', 1)
        self.assertIn('R.string.history_coverage, stat.count, window', summary)
        self.assertIn('clearAndSetSemantics { contentDescription = coverage }', summary)
        self.assertEqual(details.count('R.string.history_bias'), 1)
        self.assertNotIn('R.string.history_coverage', details)
        self.assertNotIn('HistoryValue(', details)
        self.assertIn('Row(Modifier.fillMaxWidth()', details)
        self.assertEqual(details.count('Modifier.weight(1f).alignByBaseline()'), 2)
        self.assertIn('textAlign = TextAlign.End', details)
        self.assertIn('Text(signed(metric, stat?.bias)', details)
        self.assertIn('HistoryMetricSpec.entries.forEach', details)
        self.assertNotIn('if (stat != null)', details)

    def test_all_seven_locales_share_resources(self):
        files = list((ROOT / 'app/src/main/res').glob('values*/strings_history.xml'))
        self.assertEqual(len(files), 7)
        sets = [{node.attrib['name'] for node in ET.parse(path).getroot()} for path in files]
        self.assertTrue(all(keys == sets[0] for keys in sets))
        self.assertNotIn('history_export', sets[0])


if __name__ == '__main__':
    unittest.main()
