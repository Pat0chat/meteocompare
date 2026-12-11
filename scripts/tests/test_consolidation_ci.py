"""P0/P1 CI gates: absent/skipped/partial proofs must fail closed."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from scripts import report_test_results as report
from scripts import summarize_android_test_results as android

ROOT = Path(__file__).resolve().parents[2]


def write_proof(directory, keys, state='passed', count_offset=0, duplicate=False):
    directory.mkdir(parents=True, exist_ok=True)
    root = ET.Element('testsuite')
    methods = set()
    receipts = []
    for key in keys:
        klass, method, count = report.CONSOLIDATION_CONSUMERS[key]
        if (klass, method) not in methods:
            case = ET.SubElement(root, 'testcase', classname=klass, name=method)
            if state != 'passed':
                ET.SubElement(case, state)
            methods.add((klass, method))
        receipts.append(f'METEOCOMPARE_CONSOLIDATION_V1 corpus={key} cases={count + count_offset}')
    ET.SubElement(root, 'system-out').text = '\n'.join(receipts * (2 if duplicate else 1))
    ET.ElementTree(root).write(directory / 'TEST-consolidation.xml', encoding='utf-8')


class ConsolidationCiTest(unittest.TestCase):
    def test_exact_receipts_and_passed_consumers_required(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            keys = tuple(report.CONSOLIDATION_CONSUMERS)
            for state, offset, duplicate, expected in (
                ('passed', 0, False, 'verified'), ('skipped', 0, False, 'skipped'),
                ('failure', 0, False, 'failed'), ('passed', -1, False, 'unproven'),
                ('passed', 0, True, 'unproven'),
            ):
                with self.subTest(state=state, offset=offset, duplicate=duplicate):
                    write_proof(directory, keys, state, offset, duplicate)
                    status = report.consolidation_status(report.scan_junit(directory))
                    self.assertTrue(all(entry['state'] == expected for entry in status.values()))
                    self.assertTrue(all(entry['validated'] == (entry['expected'] if expected == 'verified' else 0)
                                        for entry in status.values()))

    def test_missing_receipt_and_wrong_consumer_do_not_validate(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            write_proof(directory, ('thermal',))
            path = directory / 'TEST-consolidation.xml'
            tree = ET.parse(path)
            tree.find('testcase').set('name', 'another test')
            tree.write(path, encoding='utf-8')
            suite = report.scan_junit(directory)
            self.assertTrue(suite.warnings)
            self.assertEqual('missing', report.consolidation_status(suite)['thermal']['state'])
            self.assertEqual(0, report.consolidation_status(suite)['thermal']['validated'])

    def test_era5_cli_requires_both_variants_and_both_receipts(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            debug, release = directory / 'debug', directory / 'release'
            cmd = [sys.executable, 'scripts/report_test_results.py', '--debug', str(debug),
                   '--release', str(release), '--require-era5']
            def run():
                return subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True)
            self.assertNotEqual(run().returncode, 0)
            write_proof(debug, report.ERA5_KEYS)
            self.assertNotEqual(run().returncode, 0)
            write_proof(release, ('era5_locations',))
            self.assertNotEqual(run().returncode, 0)
            write_proof(release, report.ERA5_KEYS, 'skipped')
            self.assertNotEqual(run().returncode, 0)
            write_proof(release, report.ERA5_KEYS)
            self.assertEqual(run().returncode, 0)

    def test_main_corpus_gate_requires_new_synthetic_proofs(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            fixtures = (
                (report.CORPUS_CONSUMERS, report.read_corpus_manifest(ROOT / 'app/src/test/resources/weather_regression/v1/manifest.json'), 'METEOCOMPARE_CORPUS_V1'),
                (report.UNIT_CORPUS_CONSUMERS, report.read_unit_corpus_manifest(ROOT / 'app/src/test/resources/unit_conversion/v1/manifest.json'), 'METEOCOMPARE_UNIT_CORPUS_V1'),
            )
            root = ET.Element('testsuite')
            receipts = []
            for consumers, counts, prefix in fixtures:
                for name, (klass, method) in consumers.items():
                    ET.SubElement(root, 'testcase', classname=klass, name=method)
                    receipts.append(f'{prefix} file={name} cases={counts[name]} elapsed_ms=1')
            for full_name in report.ADDITIONAL_CORPUS_METHODS:
                klass, method = full_name.split('.')
                ET.SubElement(root, 'testcase', classname=klass, name=method)
            ET.SubElement(root, 'system-out').text = '\n'.join(receipts)
            ET.ElementTree(root).write(directory / 'TEST-existing.xml', encoding='utf-8')
            cmd = [sys.executable, 'scripts/report_test_results.py', '--debug', str(directory),
                   '--require-corpus', 'debug']
            keys = tuple(key for key in report.CONSOLIDATION_CONSUMERS if key not in report.ERA5_KEYS)
            write_proof(directory, keys[:-1])
            missing = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True)
            self.assertNotEqual(missing.returncode, 0)
            self.assertIn('CONSOLIDATION CORPUS EXECUTION NOT PROVEN', missing.stdout)
            write_proof(directory, keys)
            self.assertEqual(0, subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True).returncode)

    def test_android_report_gate_requires_execution(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            args = ['--results', str(directory), '--api-level', '36', '--require-execution']
            self.assertEqual(1, android.main(args))
            write_proof(directory, ('thermal',), 'skipped')
            self.assertEqual(1, android.main(args))
            write_proof(directory, ('thermal',))
            self.assertEqual(0, android.main(args))

    def test_workflows_require_p0_p1_and_release_dependency(self):
        workflows = ROOT / '.github/workflows'
        for name in ('quality-checks.yml', 'release-fdroid.yml'):
            data = (workflows / name).read_text(encoding='utf-8')
            if name == 'release-fdroid.yml':
                self.assertIn('uses: ./.github/workflows/quality-checks.yml', data)
                self.assertIn('force_full: true', data)
                data += (workflows / 'quality-checks.yml').read_text(encoding='utf-8')
            for required in ('generate_era5_reference_corpus.py --check', "METEOCOMPARE_REQUIRE_ERA5: '1'",
                             '--require-corpus both --require-era5', ':app:lintRelease',
                             'api-level: [35, 36]', 'api-level: ${{ matrix.api-level }}',
                             'gradle/actions/wrapper-validation@v6', '--require-execution'):
                self.assertIn(required, data, name)
        release = (workflows / 'release-fdroid.yml').read_text(encoding='utf-8')
        self.assertIn('needs: [quality-proof-gate, fallback-quality]', release)
        self.assertIn('needs: [test-report]', release)
        self.assertIn("needs.test-report.result == 'success'", release)
        self.assertLess(release.index('--require-corpus both --require-era5'),
                        release.index('Create or update GitHub Release'))
        acquisition = (workflows / 'era5-reference-corpus.yml').read_text(encoding='utf-8')
        for required in ('workflow_dispatch:', 'contents: read', '--download', '--check', '--require-era5',
                         ':app:testDebugUnitTest', ':app:testReleaseUnitTest', 'name: era5-reference-corpus'):
            self.assertIn(required, acquisition)
        self.assertNotIn('git push', acquisition)


if __name__ == '__main__':
    unittest.main()
