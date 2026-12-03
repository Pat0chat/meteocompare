"""Static source/resource guards; the actual Compose interactions are tested on device."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / 'app/src/main/java/com/meteocompare/app/ui/citydetail'
RES = ROOT / 'app/src/main/res'


class Issue60QualityContractTest(unittest.TestCase):
    def test_summary_cape_icon_and_divider_share_existing_components(self):
        graphics = (UI / 'AdaptationGraphics.kt').read_text(encoding='utf-8')
        detail = (UI / 'CityDetailScreen.kt').read_text(encoding='utf-8')
        section = graphics.split('internal fun TodayConvectivePotentialGraphic(', 1)[1].split('internal fun signalLabel', 1)[0]
        self.assertIn('Icon(adaptationMetricIcon(AdaptationMetric.CAPE)', section)
        self.assertIn('today_cape_icon', section)
        cloud = detail.index('TodayCloudLayersCard(cloudLayerHours, solarZone, dateLocale)')
        divider = detail.index('SummarySectionDivider(Modifier.testTag("today_cape_section_divider"))')
        cape = detail.index('TodayConvectivePotentialGraphic(convection', cloud)
        self.assertLess(cloud, divider)
        self.assertLess(divider, cape)

    def test_peak_qualifier_visible_in_columns_and_both_timeline_modes(self):
        graphics = (UI / 'AdaptationGraphics.kt').read_text(encoding='utf-8')
        chrono = (UI / 'ChronoTimeline.kt').read_text(encoding='utf-8')
        columns = (UI / 'SimplifiedTimeline.kt').read_text(encoding='utf-8')
        self.assertIn('stringResource(R.string.adaptation_rain_peak_value, reading)', graphics)
        self.assertIn('value = columnReading', graphics)
        self.assertIn('title = stringResource(adaptationMetricTitle(AdaptationMetric.RAIN_PEAK, mode))', chrono)
        self.assertIn('R.string.adaptation_rain_daily else R.string.adaptation_rain_hourly', graphics)
        self.assertNotIn('adaptationScale(', columns)
        self.assertIn('railScale = scale', chrono)

    def test_peak_qualifier_translated_and_formatted_in_all_supported_locales(self):
        tokens = {'values': 'Pic', 'values-en': 'Peak', 'values-de': 'Spitze',
                  'values-es': 'Pico', 'values-it': 'Picco', 'values-ru': 'Пик', 'values-tr': 'Zirve'}
        for locale, token in tokens.items():
            with self.subTest(locale=locale):
                strings = {n.attrib['name']: ''.join(n.itertext())
                           for n in ET.parse(RES / locale / 'strings.xml').getroot().findall('string')}
                label = strings['adaptation_rain_peak_value']
                self.assertEqual(1, label.count('%1$s'))
                self.assertIn(token.casefold(), label.casefold())
                self.assertIn(token.casefold(), strings['adaptation_rain_daily'].casefold())
                self.assertIn(token.casefold(), strings['adaptation_rain_hourly'].casefold())

    def test_coverage_is_opt_in_for_debug_only(self):
        build = (ROOT / 'app/build.gradle.kts').read_text(encoding='utf-8')
        self.assertIn('gradleProperty("meteocompare.coverage").map { it.toBooleanStrict() }.orElse(false)', build)
        debug = build.split('        debug {', 1)[1].split('\n        }', 1)[0]
        for flag in ('enableUnitTestCoverage', 'enableAndroidTestCoverage'):
            self.assertIn(f'{flag} = coverageEnabled.get()', debug)
            self.assertEqual(1, build.count(f'{flag} ='))
