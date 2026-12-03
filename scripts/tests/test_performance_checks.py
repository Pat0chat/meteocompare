"""Regression tests for the independent performance workflow and its report gate."""

import json
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

from scripts import report_performance_results as report

ROOT = Path(__file__).resolve().parents[2]


class PerformanceChecksTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.results = self.root / 'results'
        self.outputs = self.root / 'outputs'
        self.results.mkdir()
        self.outputs.mkdir()

    def write_reports(self, skip=False, missing=False, iterations=8, median=100.0):
        root = ET.Element('testsuite')
        records = []
        for method in report.METHODS[:1] if missing else report.ALL_METHODS:
            case = ET.SubElement(root, 'testcase', classname=report.ALL_METHODS[method], name=method)
            if skip:
                ET.SubElement(case, 'skipped')
            records.append({'className': report.ALL_METHODS[method], 'name': method, 'repeatIterations': iterations,
                            'metrics': {'timeToInitialDisplayMs': {'median': median}},
                            'sampledMetrics': {'frameDurationCpuMs': {'P50': 5.2, 'P95': 14.5}}})
        ET.ElementTree(root).write(self.results / 'TEST.xml', encoding='utf-8')
        (self.outputs / 'app-benchmarkData.json').write_text(json.dumps({'benchmarks': records}), encoding='utf-8')

    def test_complete_measurements_report_both_modes(self):
        self.write_reports()
        rows, errors = report.collect(self.results, self.outputs)
        self.assertFalse(errors)
        self.assertEqual(12, len(rows))
        self.assertIn('P95: 14.500', str(rows))
        self.assertEqual(0, report.main(['--results', str(self.results), '--outputs', str(self.outputs),
                                         '--output', str(self.root / 'report.md')]))
        self.assertTrue((self.root / 'report.md').is_file())

    def test_absent_skipped_partial_and_invalid_measurements_fail(self):
        self.assertTrue(report.collect(self.results, self.outputs)[1])
        for args in ({'skip': True}, {'missing': True}, {'iterations': 1}, {'median': float('nan')}, {'median': 0}):
            with self.subTest(args=args):
                self.write_reports(**args)
                self.assertTrue(report.collect(self.results, self.outputs)[1])

    def test_corrupt_or_duplicate_reports_fail(self):
        self.write_reports()
        path = self.outputs / 'app-benchmarkData.json'
        (self.outputs / 'duplicate-benchmarkData.json').write_bytes(path.read_bytes())
        self.assertTrue(report.collect(self.results, self.outputs)[1])
        path.write_text('{broken', encoding='utf-8')
        self.assertTrue(report.collect(self.results, self.outputs)[1])
        (self.results / 'TEST.xml').write_text('<broken', encoding='utf-8')
        self.assertTrue(report.collect(self.results, self.outputs)[1])

    def test_fixture_missing_frame_metrics_rejected(self):
        self.write_reports()
        path = self.outputs / 'app-benchmarkData.json'
        data = json.loads(path.read_text(encoding='utf-8'))
        data['benchmarks'][-1]['sampledMetrics'] = {}
        path.write_text(json.dumps(data), encoding='utf-8')
        self.assertTrue(report.collect(self.results, self.outputs)[1])

    def test_macro_comparison_with_prior_run(self):
        self.write_reports()
        baseline = self.root / 'baseline.json'
        output = self.root / 'report.md'
        args = ['--results', str(self.results), '--outputs', str(self.outputs), '--output', str(output)]
        self.assertEqual(0, report.main(args + ['--json-output', str(baseline)]))
        self.assertEqual(0, report.main(args + ['--baseline', str(baseline)]))
        self.assertIn('Comparaison indicative', output.read_text(encoding='utf-8'))
        baseline.write_text('{"schema":"invalid"}', encoding='utf-8')
        self.assertEqual(1, report.main(args + ['--baseline', str(baseline)]))

    def test_macrobenchmark_self_instruments_and_preserves_app_shrinking(self):
        benchmark = (ROOT / 'benchmark/build.gradle.kts').read_text(encoding='utf-8')
        app = (ROOT / 'app/build.gradle.kts').read_text(encoding='utf-8')
        self.assertIn('experimentalProperties["android.experimental.self-instrumenting"] = true', benchmark)
        self.assertIn('tasks.matching { it.name == "checkTestedAppObfuscationBenchmark" }', benchmark)
        self.assertIn('enabled = false', benchmark.split('tasks.matching {', 1)[1])
        self.assertIn('isMinifyEnabled = true', app)
        self.assertIn('isShrinkResources = true', app)
        self.assertIn('initWith(getByName("release"))', app)
        self.assertIn('isDebuggable = false', app)
        self.assertNotIn('checkTestedAppObfuscation', app)

    def test_workflow_uses_real_benchmarks_and_is_independent(self):
        workflows = ROOT / '.github/workflows'
        data = (workflows / 'performance-checks.yml').read_text(encoding='utf-8')
        script = (ROOT / 'scripts/run_performance_checks.sh').read_text(encoding='utf-8')
        for required in ('workflow_dispatch:', 'contents: read', 'wrapper-validation@v6',
                         'api-level: 35', 'run_performance_checks.sh', 'report_performance_results.py',
                         'if: always()', 'benchmark/build/outputs/', 'retention-days: 30'):
            self.assertIn(required, data)
        self.assertLess(script.index(':app:generateReleaseBaselineProfile'),
                        script.index(':benchmark:connectedBenchmarkAndroidTest'))
        self.assertIn('suppressErrors=EMULATOR', script)
        self.assertIn('set -euo pipefail', script)
        self.assertNotIn('dryRunMode.enable=true', script)
        self.assertNotIn('skipOnEmulator=true', script)
        for name in ('quality-checks.yml', 'release-fdroid.yml'):
            self.assertNotIn('performance-checks.yml', (workflows / name).read_text(encoding='utf-8'))


if __name__ == '__main__':
    unittest.main()
