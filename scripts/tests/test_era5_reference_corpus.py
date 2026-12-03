"""Exercise the acquisition tool offline, without pretending synthetic data is ERA5."""
import datetime as dt
import json
import unittest
from scripts import generate_era5_reference_corpus as corpus


class Era5ReferenceCorpusTest(unittest.TestCase):
    def payload(self):
        days = [corpus.START + dt.timedelta(days=i) for i in range((corpus.END - corpus.START).days + 1)]
        return {
            'timezone': 'Europe/Paris',
            'daily_units': {'temperature_2m_max': '°C', 'temperature_2m_min': '°C'},
            'daily': {'time': [str(d) for d in days],
                      'temperature_2m_max': [20.1] * len(days),
                      'temperature_2m_min': [10.2] * len(days)},
        }

    def test_calendar_means_include_leap_day_and_exact_decimal_values(self):
        payload = self.payload()
        rows, means, zone = corpus.derive(json.dumps(payload).encode())
        self.assertEqual('Europe/Paris', zone)
        self.assertEqual(len(payload['daily']['time']) + 1, len(rows.splitlines()))
        self.assertEqual(367, len(means.splitlines()))
        self.assertIn(b'02-29\t20.1\t10.2\t3\n', means)
        self.assertIn(b'01-01\t20.1\t10.2\t10\n', means)

    def test_rejects_duplicate_or_incomplete_calendar_and_wrong_units(self):
        payload = self.payload()
        payload['daily']['time'][1] = payload['daily']['time'][0]
        with self.assertRaises(ValueError):
            corpus.derive(json.dumps(payload).encode())
        payload = self.payload()
        payload['daily_units']['temperature_2m_min'] = '°F'
        with self.assertRaises(ValueError):
            corpus.derive(json.dumps(payload).encode())

    def test_invalid_pairs_are_not_used_and_insufficient_coverage_fails(self):
        payload = self.payload()
        payload['daily']['temperature_2m_max'][0] = 71
        payload['daily']['temperature_2m_min'][1] = 30
        _, means, _ = corpus.derive(json.dumps(payload).encode())
        self.assertIn(b'01-01\t20.1\t10.2\t9\n', means)
        self.assertIn(b'01-02\t20.1\t10.2\t9\n', means)
        payload['daily']['temperature_2m_max'][:300] = [None] * 300
        with self.assertRaises(ValueError):
            corpus.derive(json.dumps(payload).encode())

    def test_manifest_target_cities_and_request_are_fixed(self):
        self.assertEqual(25, len(corpus.CITIES))
        request = corpus.url(corpus.CITIES['paris'])
        for part in ('models=era5', 'start_date=2016-01-01', 'end_date=2025-12-31', 'timezone=auto', 'temperature_unit=celsius'):
            self.assertIn(part, request)


if __name__ == '__main__':
    unittest.main()
