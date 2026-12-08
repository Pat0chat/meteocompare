"""CI summary tests must never treat missing/failed jobs as passing."""
import importlib.util
import json
import re
from pathlib import Path
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'report_test_results.py'
spec = importlib.util.spec_from_file_location('ci_test_report', SCRIPT)
report = importlib.util.module_from_spec(spec)
import sys
sys.modules[spec.name] = report
spec.loader.exec_module(report)


def junit(directory, name, clazz, state='passed', receipt=None):
    directory.mkdir(parents=True, exist_ok=True)
    node = '' if state == 'passed' else ('<skipped/>' if state == 'skipped'
                                        else '<failure message="test failed">stack trace</failure>')
    path = directory / f'TEST-{clazz}.xml'
    output = f'<system-out>{receipt}</system-out>' if receipt is not None else ''
    path.write_text(f'<testsuite name="{clazz}"><testcase classname="com.test.{clazz}" '
                    f'name="{name}">{node}</testcase>{output}</testsuite>', encoding='utf-8')


class GitHubTestSummaryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.counts = report.read_corpus_manifest(
            Path(__file__).resolve().parents[2] /
            'app/src/test/resources/weather_regression/v1/manifest.json')

    def tearDown(self):
        self.tmp.cleanup()

    def test_unit_corpus_requires_exact_jvm_receipts_for_every_reference(self):
        unit_counts = report.read_unit_corpus_manifest(
            Path(__file__).resolve().parents[2] /
            'app/src/test/resources/unit_conversion/v1/manifest.json')
        clazz = 'UnitConversionCorpusTest'
        methods = ''.join(
            f'<testcase classname="com.test.{klass}" name="{method}" />'
            for klass, method in report.UNIT_CORPUS_CONSUMERS.values())
        receipts = ''.join(
            f'METEOCOMPARE_UNIT_CORPUS_V1 file={file} cases={unit_counts[file]} elapsed_ms=1\n'
            for file in report.UNIT_CORPUS_CONSUMERS)
        (self.root / 'TEST-units.xml').write_text(
            f'<testsuite name="units">{methods}<system-out>{receipts}</system-out></testsuite>',
            encoding='utf-8')
        suite = report.scan_junit(self.root)
        status = report.corpus_status(suite, unit_counts, report.UNIT_CORPUS_CONSUMERS)
        self.assertEqual(status['validated'], 656179)
        self.assertEqual(status['not_verified'], 0)
        self.assertEqual(suite.passed, 4)
        report_text = report.render(
            {'debug': suite, 'release': suite, 'android': suite},
            {'debug': report.corpus_status(suite, self.counts),
             'release': report.corpus_status(suite, self.counts)},
            None, self.counts, {'debug': status, 'release': status}, unit_counts)
        self.assertIn('Corpus de conversions', report_text)
        self.assertIn('656 179', report_text)

    def test_unit_corpus_missing_wrong_or_duplicate_receipt_never_passes(self):
        counts = report.read_unit_corpus_manifest(
            Path(__file__).resolve().parents[2] /
            'app/src/test/resources/unit_conversion/v1/manifest.json')
        clazz, method = report.UNIT_CORPUS_CONSUMERS['display.tsv']
        good = f'METEOCOMPARE_UNIT_CORPUS_V1 file=display.tsv cases={counts["display.tsv"]} elapsed_ms=3'
        for receipt in (None, good.replace(str(counts['display.tsv']), '1'), good + '\n' + good):
            with self.subTest(receipt=receipt):
                junit(self.root, method, clazz, receipt=receipt)
                result = report.scan_junit(self.root)
                status = report.corpus_status(result, counts, report.UNIT_CORPUS_CONSUMERS)
                self.assertEqual(status['validated'], 0)
        junit(self.root, 'otherMethod', 'OtherTest', receipt=good)
        (self.root / f'TEST-{clazz}.xml').unlink()
        result = report.scan_junit(self.root)
        self.assertTrue(result.warnings)
        self.assertEqual(report.corpus_status(result, counts, report.UNIT_CORPUS_CONSUMERS)['validated'], 0)

    def test_missing_xml_never_claims_the_corpus_or_tests_passed(self):
        suite = report.scan_junit(self.root / 'missing')
        self.assertEqual(suite.total, 0)
        self.assertEqual(report.corpus_status(suite, self.counts)['validated'], 0)
        self.assertEqual(report.corpus_status(suite, self.counts)['not_verified'], 74537)
        output = report.render({'debug':suite, 'release':suite, 'android':suite},
                               {'debug': report.corpus_status(suite,self.counts),
                                'release': report.corpus_status(suite,self.counts)}, None)
        self.assertIn('Non exécuté', output)

    def test_passed_scenario_method_counts_fixture_rows_not_single_junit_test(self):
        clazz, method = report.CORPUS_CONSUMERS['clouds.tsv']
        junit(self.root, method, clazz, receipt=(
            f'METEOCOMPARE_CORPUS_V1 file=clouds.tsv cases={self.counts["clouds.tsv"]} elapsed_ms=123'))
        suite = report.scan_junit(self.root)
        self.assertEqual((suite.total,suite.passed), (1,1))
        corpus = report.corpus_status(suite, self.counts)
        self.assertEqual(corpus['validated'], self.counts['clouds.tsv'])
        self.assertEqual(corpus['not_verified'], 74537 - self.counts['clouds.tsv'])

    def test_failed_corpus_suite_is_not_misreported_as_passed(self):
        clazz, method = report.CORPUS_CONSUMERS['sunshine_consensus.tsv']
        junit(self.root, method, clazz, 'failed')
        suite = report.scan_junit(self.root)
        counts = report.corpus_status(suite, self.counts)
        self.assertEqual(counts['validated'], 0)
        self.assertEqual(counts['affected_by_failing_test'], 5120)
        self.assertEqual(len(suite.failures), 1)

    def test_other_unit_test_failure_not_counted_as_corpus(self):
        junit(self.root, 'ordinaryTest', 'OtherTest', 'failed')
        suite = report.scan_junit(self.root)
        self.assertEqual((suite.failed, suite.total), (1, 1))
        self.assertEqual(report.corpus_status(suite, self.counts)['validated'], 0)

    def test_skips_and_malformed_xml_are_not_success(self):
        junit(self.root, 'ordinaryTest', 'OtherTest', 'skipped')
        (self.root / 'TEST-invalid.xml').write_text('<broken>', encoding='utf-8')
        suite = report.scan_junit(self.root)
        self.assertEqual(suite.skipped, 1)
        self.assertEqual(suite.passed, 0)
        self.assertEqual(len(suite.warnings), 1)

    def test_python_log_distinguishes_success_failure_and_absence(self):
        self.assertIsNone(report.python_status(self.root / 'absent'))
        path = self.root / 'python.txt'
        path.write_text('Ran 195 tests in 1.23s\n\nOK (skipped=2)\n')
        self.assertEqual(report.python_status(path)['passed'], 193)
        path.write_text('Ran 195 tests in 1.23s\n\nFAILED (failures=2, errors=1, skipped=3)\n')
        self.assertEqual(report.python_status(path)['failed'], 3)

    def test_all_nine_successful_corpus_consumers_validate_all_scenarios(self):
        rows = ''.join(
            f'<testcase classname="com.test.{klass}" name="{method}" />'
            for klass, method in report.CORPUS_CONSUMERS.values()
        )
        receipts = ''.join(
            f'METEOCOMPARE_CORPUS_V1 file={file} cases={self.counts[file]} elapsed_ms=1\n'
            for file in report.CORPUS_CONSUMERS
        )
        (self.root / 'TEST-corpus.xml').write_text(
            f'<testsuite name="corpus">{rows}<system-out>{receipts}</system-out></testsuite>',
            encoding='utf-8')
        result = report.scan_junit(self.root)
        self.assertEqual((result.total, result.passed), (9, 9))
        corpus = report.corpus_status(result, self.counts)
        self.assertEqual(corpus['validated'], 74537)
        self.assertEqual(corpus['not_verified'], 0)

    def test_passing_junit_without_execution_receipt_proves_zero_scenarios(self):
        clazz, method = report.CORPUS_CONSUMERS['clouds.tsv']
        junit(self.root, method, clazz)
        suite = report.scan_junit(self.root)
        self.assertEqual(suite.passed, 1)
        self.assertEqual(report.corpus_status(suite, self.counts)['validated'], 0)

    def test_mismatched_or_duplicate_receipts_cannot_prove_corpus(self):
        clazz, method = report.CORPUS_CONSUMERS['clouds.tsv']
        good = f'METEOCOMPARE_CORPUS_V1 file=clouds.tsv cases={self.counts["clouds.tsv"]} elapsed_ms=7'
        for receipts in (good.replace('cases=40411', 'cases=40410'), good + '\n' + good):
            with self.subTest(receipts=receipts):
                junit(self.root, method, clazz, receipt=receipts)
                suite = report.scan_junit(self.root)
                self.assertEqual(report.corpus_status(suite, self.counts)['validated'], 0)

    def test_wrong_class_receipt_is_rejected(self):
        good = f'METEOCOMPARE_CORPUS_V1 file=clouds.tsv cases={self.counts["clouds.tsv"]} elapsed_ms=7'
        junit(self.root, 'other', 'OtherTest', receipt=good)
        suite = report.scan_junit(self.root)
        self.assertEqual(suite.receipts, {})
        self.assertTrue(suite.warnings)

    def test_required_proof_cli_fails_if_junit_output_is_missing(self):
        import subprocess
        repo = Path(__file__).resolve().parents[2]
        cmd = [sys.executable, 'scripts/report_test_results.py', '--debug',
               str(self.root / 'missing'), '--require-corpus', 'debug']
        result = subprocess.run(cmd, cwd=repo, text=True, capture_output=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('CORPUS EXECUTION NOT PROVEN', result.stdout)

    def test_additional_corpus_gate_requires_passed_methods_not_only_files(self):
        for method in report.ADDITIONAL_CORPUS_METHODS:
            clazz, name = method.split('.')
            junit(self.root, name, clazz)
        self.assertEqual([], report.unverified_additional_corpora(report.scan_junit(self.root)))
        for state in ('skipped', 'failed'):
            clazz, name = report.ADDITIONAL_CORPUS_METHODS[0].split('.')
            junit(self.root, name, clazz, state=state)
            self.assertEqual([report.ADDITIONAL_CORPUS_METHODS[0]],
                             report.unverified_additional_corpora(report.scan_junit(self.root)))
        (self.root / f'TEST-{clazz}.xml').unlink()
        self.assertEqual([report.ADDITIONAL_CORPUS_METHODS[0]],
                         report.unverified_additional_corpora(report.scan_junit(self.root)))

    def test_v1251_equivalence_proofs_are_required_and_exact(self):
        keys = {'solar_v1251': 600, 'archive_v1251': 150, 'timeline_v1251': 128, 'events_v1251': 300}
        for key, count in keys.items():
            clazz, method, expected = report.CONSOLIDATION_CONSUMERS[key]
            self.assertEqual(count, expected)
            receipt = f'METEOCOMPARE_CONSOLIDATION_V1 corpus={key} cases={count}'
            for state, proof, verified in (('passed', receipt, count), ('skipped', receipt, 0),
                                           ('passed', None, 0), ('passed', receipt + '\n' + receipt, 0)):
                junit(self.root, method, clazz, state=state, receipt=proof)
                self.assertEqual(verified, report.consolidation_status(report.scan_junit(self.root))[key]['validated'])

    def test_consolidation_mapping_matches_kotlin_test_declarations(self):
        # Do not generate method names from the report itself: a Kotlin rename
        # must fail here before the Gradle XML reporting gate runs.
        kotlin_root = Path(__file__).resolve().parents[2] / 'app/src/test/java'
        for key, (clazz, method, _) in report.CONSOLIDATION_CONSUMERS.items():
            with self.subTest(corpus=key):
                paths = list(kotlin_root.rglob(f'{clazz}.kt'))
                self.assertEqual(len(paths), 1)
                source = paths[0].read_text(encoding='utf-8')
                name = re.escape(method)
                self.assertRegex(source, rf'@Test\s+fun\s+(?:`{name}`|{name})\s*\(')
                self.assertIn(f'METEOCOMPARE_CONSOLIDATION_V1 corpus={key} cases=', source)

    def test_renamed_weather_consumers_accept_only_actual_method_and_exact_proof(self):
        # Fixed names from the Kotlin tests and the CI regression, deliberately
        # independent of CONSOLIDATION_CONSUMERS.
        consumers = (
            ('solar_v1251', 'SolarWindowEquivalenceTest',
             'sixHundredSolarWindowsMatchIndependentPhysicalReference',
             'sixHundredSolarWindowsMatchV1250', 600),
            ('timeline_v1251', 'TimelineNumericEquivalenceTest',
             'allFourEnginesPreserveNumericForecastsFromV1251',
             'allFourEnginesMatchFrozenV1250', 128),
        )
        for variant in ('debug', 'release'):
            for key, clazz, method, old_method, count in consumers:
                proof = f'METEOCOMPARE_CONSOLIDATION_V1 corpus={key} cases={count}'
                for name, state, receipt, verified, warned in (
                    (method, 'passed', proof, count, False),
                    (old_method, 'passed', proof, 0, True),
                    (method, 'failed', proof, 0, False),
                    (method, 'skipped', proof, 0, False),
                    (method, 'passed', None, 0, False),
                    (method, 'passed', proof.replace(f'cases={count}', f'cases={count - 1}'), 0, False),
                    (method, 'passed', proof + '\n' + proof, 0, False),
                ):
                    with self.subTest(variant=variant, corpus=key, name=name, state=state, receipt=receipt):
                        directory = self.root / variant
                        junit(directory, name, clazz, state=state, receipt=receipt)
                        suite = report.scan_junit(directory)
                        self.assertEqual(verified, report.consolidation_status(suite)[key]['validated'])
                        self.assertEqual(warned, bool(suite.warnings))

    def test_full_ci_gate_accepts_renamed_consumers_in_both_variants(self):
        import subprocess
        from collections import defaultdict
        repo = Path(__file__).resolve().parents[2]
        unit_counts = report.read_unit_corpus_manifest(
            repo / 'app/src/test/resources/unit_conversion/v1/manifest.json')
        methods, receipts = defaultdict(set), defaultdict(list)
        for consumers, counts, prefix in (
            (report.CORPUS_CONSUMERS, self.counts, 'METEOCOMPARE_CORPUS_V1'),
            (report.UNIT_CORPUS_CONSUMERS, unit_counts, 'METEOCOMPARE_UNIT_CORPUS_V1'),
        ):
            for file, (clazz, method) in consumers.items():
                methods[clazz].add(method)
                receipts[clazz].append(f'{prefix} file={file} cases={counts[file]} elapsed_ms=1')
        for qualified in report.ADDITIONAL_CORPUS_METHODS:
            clazz, method = qualified.split('.')
            methods[clazz].add(method)
        actual_consumers = dict(report.CONSOLIDATION_CONSUMERS)
        actual_consumers.update({
            'solar_v1251': ('SolarWindowEquivalenceTest',
                            'sixHundredSolarWindowsMatchIndependentPhysicalReference', 600),
            'timeline_v1251': ('TimelineNumericEquivalenceTest',
                               'allFourEnginesPreserveNumericForecastsFromV1251', 128),
        })
        for key, (clazz, method, count) in actual_consumers.items():
            methods[clazz].add(method)
            receipts[clazz].append(f'METEOCOMPARE_CONSOLIDATION_V1 corpus={key} cases={count}')
        for variant in ('debug', 'release'):
            directory = self.root / variant
            directory.mkdir()
            for clazz, names in methods.items():
                cases = ''.join(f'<testcase classname="com.test.{clazz}" name="{name}" />'
                                for name in sorted(names))
                stdout = '\n'.join(receipts[clazz])
                (directory / f'TEST-{clazz}.xml').write_text(
                    f'<testsuite name="{clazz}">{cases}<system-out>{stdout}</system-out></testsuite>',
                    encoding='utf-8')
        summary = self.root / 'summary.md'
        cmd = [sys.executable, str(SCRIPT), '--debug', str(self.root / 'debug'),
               '--release', str(self.root / 'release'), '--android', str(self.root / 'missing'),
               '--require-corpus', 'both', '--require-era5', '--summary', str(summary)]
        result = subprocess.run(cmd, cwd=repo, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        text = summary.read_text(encoding='utf-8')
        self.assertIn('| Ensoleillement v1.25.1 | 600 | 600 (verified) | 600 (verified) |', text)
        self.assertIn('| Chronologies quatre moteurs | 128 | 128 (verified) | 128 (verified) |', text)
        self.assertNotIn('XML illisibles', text)
        path = self.root / 'release/TEST-TimelineNumericEquivalenceTest.xml'
        path.write_text(path.read_text(encoding='utf-8').replace(
            'METEOCOMPARE_CONSOLIDATION_V1 corpus=timeline_v1251 cases=128', ''), encoding='utf-8')
        result = subprocess.run(cmd, cwd=repo, text=True, capture_output=True)
        self.assertEqual(result.returncode, 1)
        self.assertIn("CONSOLIDATION CORPUS EXECUTION NOT PROVEN: release: ['timeline_v1251']", result.stdout)

    def test_instrumented_test_counts_are_read_from_xml(self):
        rows = ('<testcase classname="x.TodaySummaryCardTest" name="cloudTest" />'
                '<testcase classname="x.TodaySummaryCardTest" name="failedTest">'
                '<failure message="Missing view" /></testcase>'
                '<testcase classname="x.TodaySummaryCardTest" name="skippedTest">'
                '<skipped/></testcase>')
        (self.root / 'TEST-android.xml').write_text(
            f'<testsuite name="Android">{rows}</testsuite>', encoding='utf-8')
        result = report.scan_junit(self.root)
        self.assertEqual((result.total, result.passed, result.failed, result.skipped),
                         (3, 1, 1, 1))

    def test_both_workflows_keep_reporting_after_test_failures(self):
        repo = Path(__file__).resolve().parents[2]
        for workflow in ('quality-checks.yml', 'release-fdroid.yml'):
            with self.subTest(workflow=workflow):
                data = (repo / '.github/workflows' / workflow).read_text(encoding='utf-8')
                title = ('name: Consolidated test report' if workflow == 'quality-checks.yml'
                         else 'name: Release validation — consolidated test report')
                self.assertIn(title, data)
                self.assertIn('if: always()', data)
                self.assertIn('scripts/report_test_results.py', data)
                self.assertIn('actions/download-artifact@v7', data)

    def test_manifest_is_complete_and_consumer_mapping_is_one_to_one(self):
        self.assertEqual(sum(self.counts.values()), 74537)
        self.assertEqual(len(set(report.CORPUS_CONSUMERS.values())), len(self.counts))


if __name__ == '__main__':
    unittest.main()
