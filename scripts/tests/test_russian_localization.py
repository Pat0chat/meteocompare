"""Resource and wiring regression tests; Android rendering is tested separately."""
from collections import Counter
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / 'app/src/main/res'
FORMAT = re.compile(r'%(?:\d+\$)?(?:0?\d+)?(?:\.\d+)?[dfs%]')


def resources(locale):
    result = {}
    for path in sorted((RES / locale).glob('strings*.xml')):
        for node in ET.parse(path).getroot():
            key = (node.tag, node.attrib['name'])
            if key in result:
                raise AssertionError(f'Duplicate: {locale}/{key}')
            result[key] = node
    return result


def signature(node):
    return Counter(FORMAT.findall(''.join(node.itertext())))


class RussianLocalizationTest(unittest.TestCase):
    def test_all_translatable_default_resources_present(self):
        default = {k: v for k, v in resources('values').items()
                   if v.get('translatable') != 'false'}
        russian = resources('values-ru')
        self.assertEqual(default.keys(), russian.keys())
        for key, node in russian.items():
            with self.subTest(key=key):
                self.assertTrue(''.join(node.itertext()).strip())

    def test_english_format_arguments_and_escapes_preserved(self):
        english, russian = resources('values-en'), resources('values-ru')
        for key, source in english.items():
            target = russian[key]
            with self.subTest(key=key):
                self.assertEqual(source.get('formatted'), target.get('formatted'))
                if key[0] == 'string':
                    self.assertEqual(signature(source), signature(target))
                    self.assertEqual((source.text or '').count(r'\n'), (target.text or '').count(r'\n'))
                else:
                    forms = {e.get('quantity'): e for e in target}
                    self.assertEqual({'one', 'few', 'many', 'other'}, forms.keys())
                    expected = signature(source.find("item[@quantity='other']"))
                    for form in forms.values():
                        self.assertTrue(form.text.strip())
                        self.assertEqual(expected, signature(form))

    def test_russian_text_is_not_an_english_copy(self):
        english, russian = resources('values-en'), resources('values-ru')
        for key, source in english.items():
            if key[0] != 'string':
                continue
            text = russian[key].text or ''
            # Names, abbreviations, mathematical expressions and pure format
            # patterns intentionally retain their international spelling.
            if re.search(r'[A-Za-z]{4,}\s+[A-Za-z]{4,}', source.text or ''):
                with self.subTest(key=key):
                    self.assertRegex(text, r'[А-Яа-яЁё]')

    def test_language_registered_and_labels_available_everywhere(self):
        main = ROOT / 'app/src/main/java/com/meteocompare/app'
        model = (main / 'domain/model/LanguagePreference.kt').read_text(encoding='utf-8')
        settings = (main / 'ui/settings/SettingsScreen.kt').read_text(encoding='utf-8')
        self.assertIn('RUSSIAN("ru")', model)
        self.assertIn('"ru" -> RUSSIAN', model)
        self.assertIn('LanguagePreference.entries', settings)
        self.assertIn('LanguagePreference.RUSSIAN -> R.string.language_russian_short', settings)
        for locale in ('values', 'values-en', 'values-de', 'values-es', 'values-it', 'values-tr', 'values-ru'):
            entries = resources(locale)
            self.assertEqual('RU', entries['string', 'language_russian_short'].text)
            self.assertTrue(entries['string', 'language_russian'].text)


if __name__ == '__main__':
    unittest.main()
