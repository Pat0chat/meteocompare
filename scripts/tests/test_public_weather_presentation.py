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
                self.assertEqual(strings['weather_rain'], strings['weather_liquid_uncertain'])
                self.assertEqual(strings['weather_snow'], strings['weather_frozen_uncertain'])
                self.assertEqual(precipitation, strings['weather_precip_type_uncertain'])
                for key in ('weather_liquid_uncertain', 'weather_frozen_uncertain', 'weather_precip_type_uncertain'):
                    self.assertLessEqual(len(strings[key]), 16)
                self.assertNotEqual(strings['condition_explanation_no_condition'], strings['condition_forecast_unavailable'])
                self.assertIn('%1$d', strings['public_precip_probability'])
                self.assertIn('%1$s', strings['divergence_more'])
                self.assertIn('%2$d', strings['divergence_more'])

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
        self.assertIn('"schemaVersion" to 6', export)
        self.assertIn('"parentConditionAgreement" to value.parentConditionAgreement', export)
        self.assertIn('"strongDivergences" to value.strongDivergences', export)
        dialog = code('ui/components/ConditionExplanationDialog.kt')
        self.assertIn('publicForecastCondition(condition, decision)', dialog)
        self.assertIn('public_precip_probability', dialog)
        self.assertNotIn('DiagnosticProgress(', dialog)
        self.assertNotIn('condition_parent_agreement', dialog)
        self.assertIn('\"publicQualifier\"', export)
        for name in ('ui/citylist/CityListScreen.kt', 'ui/citydetail/CityDetailScreen.kt',
                     'ui/citydetail/confidence/ConfidenceExplanationScreen.kt'):
            self.assertIn('ForecastDivergenceSummary(', code(name))


if __name__ == '__main__':
    unittest.main()
