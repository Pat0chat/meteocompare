"""Wiring and frozen-fixture checks; runtime assertions are in Kotlin/Android tests."""
import csv
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / 'app/src/main/java/com/meteocompare/app'
RES = ROOT / 'app/src/main/res'


def code(path):
    return (SOURCE / path).read_text(encoding='utf-8')


class SunshineConnectivityContractTest(unittest.TestCase):
    def test_network_callbacks_use_supplied_capabilities_and_shared_grace(self):
        monitor = code('core/network/NetworkMonitor.kt')
        callbacks = monitor.split('val callback = object', 1)[1].split('val registered', 1)[0]
        self.assertIn('networkCapabilities.availability()', callbacks)
        self.assertNotIn('snapshot()', callbacks)
        self.assertNotIn('getNetworkCapabilities', callbacks)
        self.assertEqual(1, monitor.count('registerDefaultNetworkCallback(callback)'))
        self.assertIn('SharingStarted.WhileSubscribed', monitor)
        self.assertIn('unregisterNetworkCallback(callback)', monitor)
        self.assertIn('networkMonitor.recheck()', code('MainActivity.kt'))
        self.assertIn('OFFLINE_GRACE_MS = 2_500L', code('core/network/NetworkAvailability.kt'))
        self.assertIn('delay(OFFLINE_GRACE_MS)', code('core/network/NetworkAvailability.kt'))
        self.assertIn('error_connection_unreachable', code('core/network/ApiResult.kt'))

    def test_sunshine_details_are_reused_without_changing_central_values(self):
        builder = code('ui/citydetail/SimplifiedTimelineBuilder.kt')
        self.assertEqual(2, builder.count('estimatedSunHours = sunshine?.hours'))
        self.assertEqual(2, builder.count('sunshineEstimate = sunshine'))
        self.assertIn('SunshineDetailsTrigger(point', code('ui/citydetail/SimplifiedTimeline.kt'))
        self.assertIn('SunshineDetailsTrigger(point', code('ui/citydetail/ChronoTimeline.kt'))
        self.assertIn('sunshineTimelinePoint = baseDailyTimeline.firstOrNull', code('ui/citydetail/CityDetailScreen.kt'))
        self.assertIn('next24hSunshineHours = hourlySunshine.map { it?.hours }', code('ui/citylist/CityListViewModel.kt'))
        self.assertIn('next24hSunshineUncertain', code('ui/citylist/CityListScreen.kt'))
        self.assertIn('sunshineUncertain', code('widget/MeteoWidget.kt'))
        popup = code('ui/citydetail/SunshineDetails.kt')
        self.assertIn('estimate.familyHours', popup)
        self.assertIn('estimate.modelCloudContext', popup)
        self.assertNotIn('Repository', popup)

    def test_today_summary_uses_shared_sunshine_popup(self):
        solar = code('ui/citydetail/DetailSolarCard.kt')
        today = code('ui/citydetail/CityDetailScreen.kt')
        self.assertIn('SunshineDetailsDialog(estimate, hourly = false', solar)
        self.assertIn('onClick = { showDetails = true }', solar)
        self.assertNotIn('SunshineExplanation(', solar)
        self.assertNotIn('sunshineExplanationExpanded', today)
        self.assertIn('if (sunshineEstimate != null)', today)

    def test_global_convergence_ring_is_shared_by_the_three_surfaces(self):
        home = code('ui/citylist/CityListScreen.kt')
        today = code('ui/citydetail/CityDetailScreen.kt')
        explanation = code('ui/citydetail/confidence/ConfidenceExplanationScreen.kt')
        self.assertIn('CompactConvergenceIndicator(', home)
        self.assertIn('CompactConvergenceIndicator(', today)
        self.assertIn('ConvergenceRing(overall)', explanation)
        self.assertIn('agreementPercent = today.comprehensiveConvergencePercent', home)
        self.assertIn('today.comprehensiveConvergencePercent?.let', today)
        self.assertIn('val overall = state.dayConfidence.comprehensiveConvergencePercent', explanation)
        ring = code('ui/components/ConvergenceRing.kt')
        self.assertIn('ConvergenceRing(percent, compact = true)', ring)
        self.assertIn('score * 3.6f', ring)
        self.assertIn('confidenceColor(it)', ring)
        self.assertIn('score != null && score > 0', ring)

    def test_summary_ring_and_condition_share_top_alignment_and_visual_size(self):
        home = code('ui/citylist/CityListScreen.kt').split('private fun CurrentWeatherHero(', 1)[1].split('private const val HOME_TEMPERATURE_TREND', 1)[0]
        today = code('ui/citydetail/CityDetailScreen.kt').split('internal fun TodaySummaryCard(', 1)[1].split('ForecastDivergenceSummary(today)', 1)[0]
        for section in (home, today):
            self.assertIn('verticalAlignment = Alignment.Top', section)
            self.assertIn('.size(CompactWeatherVisualSize)', section)
            self.assertIn('.heightIn(min = CompactWeatherVisualSize)', section)
            self.assertIn('CompactConvergenceIndicator(', section)
        shared = code('ui/components/ConvergenceRing.kt')
        self.assertIn('if (compact) CompactWeatherVisualSize else', shared)
        indicator = shared.split('internal fun CompactConvergenceIndicator(', 1)[1]
        self.assertNotIn('Surface(', indicator)
        self.assertNotIn('.clip(', indicator)
        displayed_label = indicator.split('ConvergenceRing(percent, compact = true)', 1)[1]
        self.assertNotIn('maxLines', displayed_label)
        self.assertIn('softWrap = true', displayed_label)
        self.assertIn('Modifier.fillMaxWidth()', displayed_label)
        self.assertIn('measurer.measure(label', indicator)
        self.assertIn('density.fontScale.coerceIn', indicator)
        self.assertIn('TextAlign.Center', indicator)
        self.assertIn('R.string.home_agreement_label', indicator)
        self.assertIn('.clickable(role = Role.Button, onClick = onClick)', indicator)

    def test_sunshine_information_marker_is_shared_across_surfaces(self):
        helper = code('ui/components/SunshineDuration.kt')
        self.assertIn('ⓘ', helper)
        for path in ('ui/citydetail/SunshineDetails.kt', 'ui/citydetail/CityDetailScreen.kt',
                     'ui/citylist/MiniForecastStrip.kt', 'widget/MeteoWidget.kt'):
            self.assertIn('sunshineInfoLabel(', code(path), path)
        self.assertIn('Modifier.clickable { expanded = true }', code('ui/citydetail/SunshineDetails.kt'))

    def test_widget_sunshine_uses_explicit_hourly_and_daily_thresholds(self):
        builder = code('widget/WidgetData.kt').split('internal fun buildForecasts(', 1)[1]
        hourly = builder.split('ForecastMode.HOURLY -> {', 1)[1].split('ForecastMode.DAILY -> {', 1)[0]
        daily = builder.split('ForecastMode.DAILY -> {', 1)[1].split('ForecastMode.CONFIDENCE_ALL', 1)[0]
        self.assertIn('isUncertain(\n                            hourly = true,', hourly)
        self.assertIn('isUncertain(\n                            hourly = false,', daily)
        self.assertNotIn('isUncertain(point.instant != null', hourly + daily)

    def test_new_strings_are_localized_in_all_seven_languages(self):
        expected = {'sunshine_uncertain', 'sunshine_cloud_contrast', 'sunshine_wide_dispersion', 'error_connection_unreachable'}
        files = sorted(RES.glob('values*/strings_sunshine_connectivity.xml'))
        self.assertEqual(7, len(files))
        for path in files:
            self.assertEqual(expected, {node.attrib['name'] for node in ET.parse(path).getroot()})

    def test_gif_actual_export_has_frozen_solar_evidence(self):
        base = ROOT / 'app/src/test/resources/weather_regression/solar_real/gif_sur_yvette_2026_12_12_v7'
        self.assertRegex((base / 'README.md').read_text(encoding='utf-8'), r'[a-f0-9]{64}')
        with (base / 'sunshine.tsv').open(encoding='utf-8', newline='') as stream:
            rows = list(csv.DictReader(stream, delimiter='\t'))
        self.assertEqual(250, len(rows))
        for key in ('2026-12-12T09:00:00Z', '2026-12-12T10:00:00Z'):
            row = next(row for row in rows if row['key'] == key)
            self.assertEqual(57, round(float(row['hours']) * 60))
            self.assertEqual(0, float(row['familyMinHours']))
            self.assertEqual(1, float(row['familyMaxHours']))
        with (base / 'engine_sunshine.tsv').open(encoding='utf-8', newline='') as stream:
            self.assertEqual(1000, len(list(csv.DictReader(stream, delimiter='\t'))))


if __name__ == '__main__':
    unittest.main()
