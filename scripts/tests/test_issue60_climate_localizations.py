"""Keep climate/CAPE resource keys and positional placeholders aligned."""
from collections import Counter
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
PREFIXES = ("local_thermal_", "convective_", "timeline_thermal_")
LOCALES = ("values", "values-en", "values-de", "values-es", "values-it", "values-ru", "values-tr")


class Issue60ClimateLocalizationTest(unittest.TestCase):
    def load(self, folder):
        nodes = ET.parse(ROOT / "app" / "src" / "main" / "res" / folder / "strings.xml").getroot().findall("string")
        strings = [(node.attrib["name"], "".join(node.itertext()).strip())
                   for node in nodes if node.attrib["name"].startswith(PREFIXES)]
        self.assertEqual(len(strings), len(dict(strings)), folder)
        self.assertTrue(all(value for _, value in strings), folder)
        return dict(strings)

    def test_climate_and_cape_translations_match_and_formats_are_compatible(self):
        reference = self.load("values")
        self.assertGreaterEqual(len(reference), 23)
        self.assertIn("timeline_thermal_short", reference)
        for locale in LOCALES:
            with self.subTest(locale=locale):
                strings = self.load(locale)
                self.assertEqual(set(reference), set(strings))
                for key, source in reference.items():
                    self.assertEqual(Counter(re.findall(r"%\d+\$[sd]", source)),
                                     Counter(re.findall(r"%\d+\$[sd]", strings[key])), key)

    def test_coverage_placeholders_remain_explicit(self):
        strings = self.load("values")
        self.assertEqual(Counter(re.findall(r"%\d+\$d", strings["convective_cape_coverage"])),
                         Counter(["%1$d", "%2$d", "%3$d"]))
        self.assertEqual(Counter(re.findall(r"%\d+\$d", strings["convective_signal_counts"])),
                         Counter(f"%{index}$d" for index in range(1, 7)))
