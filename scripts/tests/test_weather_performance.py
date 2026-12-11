import json
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

from scripts import report_weather_performance as report


class WeatherPerformanceReportTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.path = self.root / f'TEST-{report.CLASS}.xml'

    def write(self, *, skip=False, missing=False, duplicate=False):
        root = ET.Element('testsuite')
        case = ET.SubElement(root, 'testcase', name='deterministicWorkloads', classname=report.CLASS)
        if skip:
            ET.SubElement(case, 'skipped')
        lines = [f'METEOCOMPARE_PERF_V1 {name} {i} {batch} {batch * 100} {batch * 20}'
                 for name, batch in report.BATCHES.items() for i in range(12)]
        if missing:
            lines.pop()
        if duplicate:
            lines.append(lines[0])
        ET.SubElement(root, 'system-out').text = '\n'.join(lines)
        ET.ElementTree(root).write(self.path, encoding='utf-8')

    def test_complete_samples_and_comparison(self):
        self.write()
        current = report.collect(self.root)
        self.assertEqual(set(report.BATCHES), set(current['workloads']))
        self.assertEqual(72, sum(len(row['samples']) for row in current['workloads'].values()))
        self.assertTrue(all(row[-1] == 0 for row in report.compare(current, current)))
        output = self.root / 'out.json'
        self.assertEqual(0, report.main(['--results', str(self.root), '--output', str(output)]))
        written = json.loads(output.read_text(encoding='utf-8'))
        self.assertIn('host', written.pop('metadata'))
        self.assertEqual(current, written)

    def test_incomplete_duplicate_and_skipped_rejected(self):
        with self.assertRaises(ValueError):
            report.collect(self.root)
        for args in ({'skip': True}, {'missing': True}, {'duplicate': True}):
            with self.subTest(args=args):
                self.write(**args)
                with self.assertRaises(ValueError):
                    report.collect(self.root)

    def test_incompatible_baseline_rejected(self):
        self.write()
        current = report.collect(self.root)
        with self.assertRaises(ValueError):
            report.compare(current, {'schema': 'other'})


if __name__ == '__main__':
    unittest.main()
