"""Public forecast labels are short in every shipped language; technical data stays separate."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
MAIN = ROOT / 'app/src/main/java/com/meteocompare/app'
RES = ROOT / 'app/src/main/res'
LANGUAGES = ('values', 'values-en', 'values-de', 'values-es', 'values-it', 'values-ru', 'values-tr')


def code(name):
    return (MAIN / name).read_text(encoding='utf-8')


class PublicWeatherPresentationTest(unittest.TestCase):
    def test_generic_labels_are_short_and_identical_to_rain_and_snow_in_all_locales(self):
        expected = ['Précipitations', 'Precipitation', 'Niederschlag', 'Precipitación',
                    'Precipitazioni', 'Осадки', 'Yağış']
        for locale, precipitation in zip(LANGUAGES, expected):
            with self.subTest(locale=locale):
                strings = {n.attrib['name']: n.text for n in ET.parse(RES / locale / 'strings.xml').findall('string')}
                self.assertNotIn('weather_liquid_uncertain', strings)
                self.assertNotIn('weather_frozen_uncertain', strings)
                self.assertEqual(precipitation, strings['weather_precip_type_uncertain'])
                for key in ('weather_rain', 'weather_snow', 'weather_precip_type_uncertain'):
                    self.assertLessEqual(len(strings[key]), 16)
                self.assertNotEqual(strings['condition_explanation_no_condition'], strings['condition_forecast_unavailable'])
                for key in ('public_precip_probability', 'public_precip_amount', 'condition_episode_summary'):
                    self.assertTrue(strings[key].strip())
                    self.assertNotIn('%1$', strings[key])
                self.assertIn('%1$s', strings['condition_secondary_possible'])
                self.assertNotIn('divergence_more', strings)

    def test_shared_public_labels_used_by_all_main_surfaces(self):
        for name in ('ui/citylist/CityListScreen.kt', 'ui/citydetail/CityDetailScreen.kt',
                     'ui/components/ConditionStatusIcon.kt', 'ui/graphicview/GraphicForecastScreen.kt',
                     'ui/enginecomparison/EngineComparisonScreen.kt', 'ui/accessibility/A11yFormatter.kt',
                     'widget/MeteoWidget.kt', 'widget/MeteoValueWidgets.kt', 'notification/WeatherNotifier.kt'):
            with self.subTest(name=name):
                self.assertIn('forecastConditionLabelRes(', code(name))
        for name in ('widget/MeteoWidget.kt', 'widget/MeteoValueWidgets.kt', 'notification/WeatherNotifier.kt'):
            self.assertNotIn('statusLabelRes(', code(name))
        self.assertIn('WeatherCondition.entries', (ROOT / 'app/src/debug/java/com/meteocompare/app/ui/components/AnimatedWeatherIconPreview.kt').read_text(encoding='utf-8'))

    def test_generic_diagnostics_and_divergences_are_exported(self):
        export = code('ui/citylist/ForecastDiagnosticExport.kt')
        self.assertIn('"schemaVersion" to 7', export)
        self.assertIn('"parentConditionAgreement" to value.parentConditionAgreement', export)
        self.assertIn('"strongDivergences" to value.strongDivergences', export)
        dialog = code('ui/components/ConditionExplanationDialog.kt')
        self.assertIn('publicForecastCondition(condition, decision)', dialog)
        self.assertIn('public_precip_probability', dialog)
        self.assertNotIn('DiagnosticProgress(', dialog)
        self.assertNotIn('condition_parent_agreement', dialog)
        self.assertIn('\"publicQualifier\"', export)
        self.assertNotIn('ForecastDivergenceSummary(', code('ui/citylist/CityListScreen.kt'))
        for name in ('ui/citydetail/CityDetailScreen.kt',
                     'ui/citydetail/confidence/ConfidenceExplanationScreen.kt'):
            self.assertIn('ForecastDivergenceSummary(', code(name))

    def test_public_dialog_highlights_weather_values_without_new_diagnostics(self):
        dialog = code('ui/components/ConditionExplanationDialog.kt')
        for token in ('condition_headline_panel', 'condition_public_explanation_panel', 'condition_weather_values',
                      'condition_precip_probability_value', 'condition_precip_amount_value',
                      'MaterialTheme.typography.headlineSmall', 'BoxWithConstraints', 'LocalWeatherUnits.current'):
            self.assertIn(token, dialog)
        self.assertIn('if (probability != null || amount != null)', dialog)
        self.assertNotIn('DiagnosticProgress(', dialog)

    def test_calculation_panel_uses_actual_origin_and_hourly_family_support(self):
        dialog = code('ui/components/ConditionExplanationDialog.kt')
        for origin in ('MODEL_CONSENSUS', 'HOURLY_WMO', 'SAME_MODEL_VARIABLES',
                       'HOURLY_DOMINANT', 'DAILY_WMO_MAXIMUM', 'NONE'):
            self.assertIn(f'ConditionOrigin.{origin}', dialog)
        self.assertIn('status != ConditionStatus.UNAVAILABLE && decision.origin != ConditionOrigin.NONE', dialog)
        self.assertIn('detail?.dryShare', dialog)
        self.assertIn('detail?.wetShare', dialog)
        self.assertIn('dry + wet <= 1.0 + 1e-9', dialog)
        self.assertIn('decision.timeWindow?.kind == ConditionWindowKind.HOURLY', dialog)
        self.assertIn('val unresolved = (1.0 - dry - wet).coerceAtLeast(0.0)', dialog)
        self.assertIn('ConditionSkyIllustration(decision, public, isNight)', dialog)
        self.assertIn('ConditionAmountIllustration(zero, trace, measurable)', dialog)
        self.assertNotIn('condition_calculation_sky_title', dialog)
        self.assertIn('decision.skySelectionReason', dialog)
        for locale in LANGUAGES:
            with self.subTest(locale=locale):
                entries = {n.attrib['name']: n.text for n in ET.parse(RES / locale / 'strings.xml').findall('string')}
                for key in ('title', 'source_title', 'consensus', 'period_consensus', 'native',
                            'variables', 'hourly', 'daily_maximum', 'sky_votes', 'votes_title', 'zero', 'trace', 'measurable', 'sky_departure', 'sky_majority', 'sky_interpolation', 'sky_mode', 'sky_independent', 'sky_note', 'amount_note', 'cloud_value',
                            'dry', 'wet', 'unresolved', 'votes_note', 'reason_title', 'probable_reason'):
                    self.assertTrue(entries['condition_calculation_' + key].strip())

    def test_condition_dialog_scroll_is_clipped_and_separated_from_footer(self):
        frame = code('ui/components/ConditionInfoDialog.kt')
        scroll = frame.split('modifier = Modifier.fillMaxWidth().weight(1f, fill = false)', 1)[1]
        self.assertLess(scroll.index('.padding(bottom = 16.dp)'), scroll.index('.clipToBounds()'))
        self.assertLess(scroll.index('.clipToBounds()'), scroll.index('.verticalScroll('))
        self.assertLess(scroll.index('.verticalScroll('), scroll.index('HorizontalDivider('))
        self.assertLess(scroll.index('HorizontalDivider('), scroll.index('testTag("condition_dialog_footer")'))
        self.assertIn('testTag("condition_dialog_footer_close")', frame)

    def test_secondary_event_is_separate_and_accessible(self):
        icon = code('ui/components/ConditionStatusIcon.kt')
        self.assertIn('SecondaryConditionBadge(', icon)
        self.assertIn('condition_dominant_icon', icon)
        self.assertIn('condition_secondary_badge', icon)
        self.assertIn('condition_secondary_possible', icon)
        daily = code('ui/citydetail/DayNightConditionIcons.kt')
        self.assertIn('daily_secondary_event', daily)
        self.assertIn('size = 28.dp', daily)
        self.assertNotIn('align(Alignment.TopEnd)', daily)
        widget = code('widget/WidgetWeatherIconRenderer.kt')
        self.assertIn('val diameter = sizePx * 0.62f', widget)
        self.assertIn('drawCondition(canvas, glyphSize / 48f, secondary, isNight)', widget)


if __name__ == '__main__':
    unittest.main()
