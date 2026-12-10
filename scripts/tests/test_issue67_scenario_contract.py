from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / 'app/src/main/java/com/meteocompare/app'
RES = ROOT / 'app/src/main/res'


class Issue67ScenarioContract(unittest.TestCase):
    def test_scenario_resources_match_all_supported_locales(self):
        keys = ('details', 'wet_windows', 'gust_rising', 'gust_easing', 'support_explain',
                'by_model', 'window_guide', 'wet', 'dry', 'unknown', 'hourly_ranges', 'hourly_guide',
                'timing_early', 'timing_middle', 'timing_late', 'timing_throughout', 'fog_windows', 'trace_windows')
        formats = {}
        for lang in ('', '-en', '-de', '-es', '-it', '-ru', '-tr'):
            entries = ET.parse(RES / f'values{lang}' / 'strings.xml').getroot().findall('string')
            for key in keys:
                name = 'home_scenario_' + key
                nodes = [node for node in entries if node.attrib.get('name') == name]
                self.assertEqual(len(nodes), 1, (lang, name))
                value = nodes[0].text
                self.assertTrue(value and value.strip(), (lang, name))
                placeholders = sorted(re.findall(r'%\d+\$[ds]', value))
                if not lang:
                    formats[name] = placeholders
                self.assertEqual(formats[name], placeholders, (lang, name))

    def test_home_uses_city_zone_and_own_model_details(self):
        screen = (APP / 'ui/citylist/CityListScreen.kt').read_text(encoding="utf-8")
        details = (APP / 'ui/citylist/HomeScenarioDetails.kt').read_text(encoding="utf-8")
        self.assertIn('timezone = zone', screen)
        self.assertIn('onClick = { selectedScenario = scenario }', screen)
        self.assertIn('HomeScenarioDetailDialog(scenario, timezone', screen)
        self.assertIn('scenario.members.forEach', details)
        self.assertIn('member.hours.firstOrNull { it.offset == offset }', details)
        self.assertIn('scenarioChartSeries(scenario, metric.metric)', details)
        self.assertNotIn('Icons.Filled.Info', screen)
        self.assertIn('onClickLabel = detailsLabel', screen)
