"""Exercise the strict retry/aggregation policy without requiring an Android device."""
import contextlib
import hashlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET

from scripts import performance_shards as shards
from scripts.performance_retry_cleanup import matching_processes
from scripts import report_performance_results as report
from scripts.performance_environment import comparison_note, describe


class PerformanceShardsTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.incoming = self.root / 'incoming'
        self.incoming.mkdir()
        self.digest = hashlib.sha256(b'profile\n').hexdigest()

    def write_attempt(self, group, number=1, complete=True, iterations=8):
        attempt = self.incoming / group / f'attempt-{number}'
        attempt.mkdir(parents=True, exist_ok=True)
        (attempt / 'entered').touch()
        (attempt / 'completed').write_text('0' if complete else '1')
        (attempt / 'results').mkdir()
        (attempt / 'outputs').mkdir()
        root = ET.Element('testsuite')
        if group == 'profile':
            methods = shards.PROFILE_METHODS
            (attempt / 'profile').mkdir()
            (attempt / 'profile/baseline-prof.txt').write_text('profile\n')
            for method in methods:
                ET.SubElement(root, 'testcase', classname=shards.PROFILE_CLASS, name=method)
        else:
            (attempt / 'profile-sha256').write_text(self.digest)
            records = []
            for method in shards.GROUPS[group]:
                cls = report.ALL_METHODS[method]
                ET.SubElement(root, 'testcase', classname=cls, name=method)
                metrics = {'timeToInitialDisplayMs': {'median': 100.0}}
                if method == report.DETAIL_METHOD:
                    metrics = {report.DETAIL_DURATION: {'median': 20, 'runs': [20] * 8},
                               report.DETAIL_COUNT: {'median': 1, 'runs': [1] * 8}}
                records.append({'className': cls, 'name': method, 'repeatIterations': iterations,
                                'metrics': metrics, 'sampledMetrics': {'frameDurationCpuMs': {'P50': 4.0}}})
                for i in range(iterations):
                    (attempt / 'outputs' / f'{cls.rsplit(".", 1)[-1]}_{method}_iter{i:03d}_2026-12-10.perfetto-trace').write_bytes(b'trace')
            (attempt / 'outputs/benchmarkData.json').write_text(json.dumps({'benchmarks': records}))
        ET.ElementTree(root).write(attempt / 'results/TEST.xml')
        return attempt

    def failure(self, attempt, message=None):
        path = attempt / 'results/TEST.xml'
        tree = ET.parse(path)
        failure = ET.SubElement(next(tree.iter('testcase')), 'failure')
        failure.text = message
        tree.write(path)
        (attempt / 'completed').write_text('1')
        (attempt / 'run.log').write_text('Failed to uninstall package com.meteocompare.app. Error Output: adb: device offline\n')

    def adjudicate(self, group, number=1, outcome='success'):
        return shards.adjudicate(group, self.incoming / group, number, outcome)['status']

    def selected(self, group):
        return shards.select(group, self.incoming / group)

    def test_retry_cleanup_matches_only_exact_first_avd_processes(self):
        proc = self.root / 'proc'
        for pid, argv in [(1, b'/sdk/emulator/qemu-system-x86_64\x00-avd\x00mc-home50-1\x00'),
                          (2, b'/sdk/emulator/emulator\x00@mc-home50-1\x00'),
                          (3, b'/sdk/emulator/qemu-system-x86_64\x00-avd\x00mc-home50-2\x00'),
                          (4, b'/usr/bin/python\x00-avd\x00mc-home50-1\x00'),
                          (5, b'/sdk/emulator/qemu-system-x86_64\x00-avd\x00mc-home50-10\x00')]:
            (proc / str(pid)).mkdir(parents=True)
            (proc / str(pid) / 'cmdline').write_bytes(argv)
        self.assertEqual([1, 2], sorted(matching_processes('mc-home50-1', proc)))

    def test_partition_has_all_thirteen_without_duplicates(self):
        methods = [m for group in shards.GROUPS.values() for m in group]
        self.assertEqual(sorted(report.ALL_METHODS), sorted(methods))
        self.assertEqual(13, len(methods))
        self.assertEqual(('heterogeneousHome50',), shards.GROUPS['home50'])
        self.assertEqual(('heterogeneousHome25',), shards.GROUPS['home25'])
        self.assertEqual(report.METHODS, shards.GROUPS['startup'])

    def test_actual_offline_signature_empty_failure_retries(self):
        attempt = self.write_attempt('home50')
        self.failure(attempt)
        self.assertEqual('retryable', self.adjudicate('home50', outcome='failure'))
        self.write_attempt('home50', 2)
        self.assertEqual('success', self.adjudicate('home50', 2))
        self.assertEqual(0, self.selected('home50'))
        self.assertEqual(2, json.loads((self.incoming / 'home50/selected.json').read_text(encoding='utf-8'))['attempt'])
        self.assertTrue((attempt / 'run.log').is_file())

    def test_explicit_assertion_blocks_retry_even_with_adb_offline(self):
        attempt = self.write_attempt('home50')
        self.failure(attempt, 'java.lang.AssertionError: wrong UI')
        self.assertEqual('failed', self.adjudicate('home50', outcome='failure'))
        self.write_attempt('home50', 2)
        self.adjudicate('home50', 2)
        self.assertEqual(1, self.selected('home50'))

    def test_no_retry_for_compile_error_or_crash_or_unknown_failure(self):
        attempt = self.write_attempt('home50', complete=False)
        for log in ('e: compile failed\nadb: device offline', 'FATAL EXCEPTION: main\nadb: device offline', 'Unknown Gradle failure'):
            with self.subTest(log=log):
                (attempt / 'run.log').write_text(log)
                self.assertEqual('failed', shards.classify('home50', attempt, 'failure')['status'])
        (attempt / 'run.log').write_text('adb: device offline')
        (attempt / 'crash.log').write_text('FATAL EXCEPTION: main')
        self.assertEqual('failed', shards.classify('home50', attempt, 'failure')['status'])

    def test_boot_failure_can_retry_but_cancelled_cannot(self):
        attempt = self.incoming / 'home50/attempt-1'
        attempt.mkdir(parents=True)
        self.assertEqual('retryable', shards.classify('home50', attempt, 'failure')['status'])
        self.assertEqual('failed', shards.classify('home50', attempt, 'cancelled')['status'])

    def test_no_green_from_gradle_success_with_missing_proofs(self):
        attempt = self.write_attempt('home50', iterations=7)
        self.assertEqual('failed', shards.classify('home50', attempt, 'success')['status'])
        self.assertTrue(shards.verify('home50', attempt))
        self.assertEqual('failed', shards.classify('home50', attempt, 'failure')['status'])

    def test_missing_duplicate_trace_and_wrong_group_fail(self):
        attempt = self.write_attempt('startup')
        trace = next((attempt / 'outputs').glob('*.perfetto-trace'))
        trace.unlink()
        self.assertTrue(shards.verify('startup', attempt))
        trace.write_bytes(b'trace')
        duplicate = trace.with_name(trace.stem + '_duplicate.perfetto-trace')
        duplicate.write_bytes(b'trace')
        self.assertTrue(shards.verify('startup', attempt))
        duplicate.unlink()
        path = attempt / 'results/TEST.xml'
        tree = ET.parse(path)
        ET.SubElement(tree.getroot(), 'testcase', classname=report.FIXTURE_CLASS, name='heterogeneousHome50')
        tree.write(path)
        self.assertTrue(shards.verify('startup', attempt))

    def test_retry_exhausted_stays_failed(self):
        for number in shards.ATTEMPTS:
            attempt = self.write_attempt('home50', number)
            self.failure(attempt)
            self.assertEqual('retryable', self.adjudicate('home50', number, 'failure'))
        self.assertEqual(1, self.selected('home50'))
        self.assertFalse((self.incoming / 'home50/selected.json').exists())

    def test_third_attempt_after_two_transport_failures(self):
        for number in (1, 2):
            attempt = self.write_attempt('home50', number, complete=False)
            # Reproduce the reported interrupted protocol, without terminal case.
            (attempt / 'results/TEST.xml').write_text('<testsuite tests="0"/>')
            (attempt / 'run.log').write_text('INSTRUMENTATION_STATUS_CODE: 1\nIncomplete tests\nadb: error: device offline\n')
            self.assertEqual('retryable', self.adjudicate('home50', number, 'failure'))
        self.write_attempt('home50', 3)
        self.assertEqual('success', self.adjudicate('home50', 3))
        self.assertEqual(0, self.selected('home50'))
        self.assertEqual(3, json.loads((self.incoming / 'home50/selected.json').read_text(encoding="utf-8"))['attempt'])
        for group in ('profile', *shards.GROUPS):
            if group != 'home50':
                self.write_attempt(group)
                self.adjudicate(group)
                self.selected(group)
        dest = self.root / 'selected'
        self.assertEqual(0, shards.aggregate(self.incoming, dest))
        self.assertEqual(3, json.loads((dest / 'metadata.json').read_text(encoding="utf-8"))['shards']['home50']['attempt'])
        self.assertIn('Tentative 3', (dest / 'shards-report.md').read_text(encoding="utf-8"))
        # A later assertion or a falsified retry verdict invalidates the chain.
        (self.incoming / 'home50/attempt-2/run.log').write_text('AssertionError: wrong UI\nadb: device offline')
        self.assertEqual(1, shards.aggregate(self.incoming, dest))
        self.assertEqual(1, self.selected('home50'))

    def test_second_non_retryable_failure_blocks_third(self):
        first = self.write_attempt('home50')
        self.failure(first)
        self.adjudicate('home50', outcome='failure')
        second = self.write_attempt('home50', 2)
        self.failure(second, 'java.lang.AssertionError: wrong UI')
        self.assertEqual('failed', self.adjudicate('home50', 2, 'failure'))
        self.write_attempt('home50', 3)
        self.adjudicate('home50', 3)
        self.assertEqual(1, self.selected('home50'))

    def test_raw_terminal_failure_blocks_retry_even_without_xml(self):
        attempt = self.write_attempt('home50', complete=False)
        (attempt / 'results/TEST.xml').unlink()
        for code in (-1, -2, -3, -4):
            (attempt / 'run.log').write_text(f'INSTRUMENTATION_STATUS_CODE: {code}\nadb: device offline\n')
            self.assertEqual('failed', shards.classify('home50', attempt, 'failure')['status'])

    def test_selects_first_success_and_never_cherry_picks(self):
        self.write_attempt('home50')
        self.adjudicate('home50')
        self.write_attempt('home50', 2)
        self.adjudicate('home50', 2)
        self.assertEqual(0, self.selected('home50'))
        self.assertEqual(1, json.loads((self.incoming / 'home50/selected.json').read_text(encoding='utf-8'))['attempt'])

    def test_profile_requires_both_tests(self):
        attempt = self.write_attempt('profile')
        self.assertFalse(shards.verify('profile', attempt))
        tree = ET.parse(attempt / 'results/TEST.xml')
        tree.getroot().remove(list(tree.getroot())[0]); tree.write(attempt / 'results/TEST.xml')
        self.assertTrue(shards.verify('profile', attempt))

    def test_aggregate_keeps_only_validated_attempts_and_reports_partial(self):
        for group in ('profile', *shards.GROUPS):
            self.write_attempt(group)
            self.adjudicate(group)
            self.assertEqual(0, self.selected(group))
        dest = self.root / 'selected'
        self.assertEqual(0, shards.aggregate(self.incoming, dest))
        self.assertFalse(report.collect(dest / 'results', dest / 'outputs')[1])
        meta = json.loads((dest / 'metadata.json').read_text(encoding='utf-8'))
        self.assertEqual(set(shards.GROUPS), set(meta['shards']))
        # Invalidate just Home50 and repeat aggregation: stale files must not satisfy the gate.
        (self.incoming / 'home50/selected.json').unlink()
        self.assertEqual(1, shards.aggregate(self.incoming, dest))
        rows, errors = report.collect(dest / 'results', dest / 'outputs')
        self.assertTrue(rows)
        self.assertTrue(all('heterogeneousHome50' in e for e in errors))
        self.assertIn('multi-runners', '\n'.join(describe(meta)))
        self.assertIn('non vérifiable', comparison_note(meta, {'host': {}}))

    def test_aggregate_rejects_mismatched_profile(self):
        for group in ('profile', *shards.GROUPS):
            attempt = self.write_attempt(group)
            if group == 'home50':
                (attempt / 'profile-sha256').write_text('bad')
            self.adjudicate(group)
            self.selected(group)
        dest = self.root / 'selected'
        self.assertEqual(1, shards.aggregate(self.incoming, dest))
        self.assertIn('mismatched Baseline Profile hash', (dest / 'shards-report.md').read_text(encoding='utf-8'))

    def test_aggregate_requires_identical_shared_apks_on_real_ci_commit(self):
        sha = 'a' * 40
        for group in ('profile', *shards.GROUPS):
            attempt = self.write_attempt(group)
            (attempt / 'environment.log').write_text(f'Commit: {sha}\n', encoding='utf-8')
            if group != 'profile':
                manifest = {'schema': 1, 'kind': 'benchmark-apks', 'sha': sha, 'repository': 'owner/meteocompare', 'run_id': '42',
                            'files': {'app.apk': 'a'*64, 'test.apk': 'b'*64, 'baseline-prof.txt': self.digest}}
                (attempt / 'apk-manifest.json').write_text(json.dumps(manifest), encoding='utf-8')
            self.adjudicate(group)
            self.selected(group)
        dest = self.root / 'selected'
        self.assertEqual(0, shards.aggregate(self.incoming, dest, expected_sha=sha))
        path = self.incoming / 'home50/attempt-1/apk-manifest.json'
        changed = json.loads(path.read_text(encoding='utf-8'))
        changed['files']['app.apk'] = 'c'*64
        path.write_text(json.dumps(changed), encoding='utf-8')
        self.assertEqual(1, shards.aggregate(self.incoming, dest, expected_sha=sha))
        self.assertIn('APK hashes differ', (dest / 'shards-report.md').read_text(encoding='utf-8'))
        path.unlink()
        self.assertEqual(1, shards.aggregate(self.incoming, dest, expected_sha=sha))

    def test_organize_reuses_latest_artifact_from_same_workflow_run(self):
        dl = self.root / 'downloads'
        for name in ('perf-ci-123-1-home25', 'perf-ci-123-2-home50', 'perf-ci-123-10-home50', 'perf-ci-999-99-home25'):
            (dl / name).mkdir(parents=True)
            (dl / name / 'proof').write_text(name)
        shards.organize(dl, self.incoming, '123')
        self.assertEqual('perf-ci-123-10-home50', (self.incoming / 'home50/proof').read_text(encoding='utf-8'))
        self.assertEqual('perf-ci-123-1-home25', (self.incoming / 'home25/proof').read_text(encoding='utf-8'))
        self.assertEqual('1', (self.incoming / 'home25/producer-attempt').read_text(encoding='utf-8').strip())

    def test_download_one_profile_keeps_exact_producer_directory(self):
        dl = self.root / 'downloads'
        calls = []
        def api(endpoint, *, paginate):
            self.assertEqual('repos/owner/meteocompare/actions/runs/123/artifacts?per_page=100', endpoint)
            self.assertTrue(paginate)
            return [{'artifacts': [{'name': 'perf-ci-123-1-profile', 'expired': False}]},
                    {'artifacts': [{'name': 'perf-ci-123-12-profile', 'expired': False},
                                   {'name': 'perf-ci-999-99-profile', 'expired': False}]}]
        def download(command, *, check):
            self.assertTrue(check)
            calls.append(command[command.index('--name') + 1])
            (Path(command[-1]) / 'proof').write_text('profile', encoding='utf-8')
        self.assertEqual(0, shards.download_evidence(dl, 'owner/meteocompare', '123', profile_only=True, api=api, runner=download))
        self.assertEqual(['perf-ci-123-12-profile'], calls)
        shards.organize(dl, self.incoming, '123')
        self.assertEqual('12', (self.incoming / 'profile/producer-attempt').read_text(encoding='utf-8').strip())

    def test_download_never_uses_older_profile_if_latest_expired_or_failed(self):
        for expired in (True, False):
            with self.subTest(expired=expired):
                dl = self.root / f'downloads-{expired}'
                calls = []
                def api(endpoint, *, paginate):
                    return [{'artifacts': [{'name': 'perf-ci-123-1-profile', 'expired': False},
                                           {'name': 'perf-ci-123-2-profile', 'expired': expired}]}]
                def download(command, *, check):
                    calls.append(command[command.index('--name') + 1])
                    (Path(command[-1]) / 'partial').write_text('partial', encoding='utf-8')
                    raise subprocess.CalledProcessError(1, command)
                self.assertEqual(1, shards.download_evidence(dl, 'owner/meteocompare', '123', profile_only=True, api=api, runner=download))
                self.assertEqual([] if expired else ['perf-ci-123-2-profile'], calls)
                self.assertEqual([], list(dl.iterdir()))

    def test_partial_group_download_keeps_other_evidence_without_claiming_success(self):
        dl = self.root / 'downloads'
        def api(endpoint, *, paginate):
            return [{'artifacts': [{'name': 'perf-ci-123-1-jvm', 'expired': False},
                                   {'name': 'perf-ci-123-2-home50', 'expired': False}]}]
        def download(command, *, check):
            (Path(command[-1]) / 'proof').write_text('partial', encoding='utf-8')
            if 'perf-ci-123-2-home50' in command:
                raise subprocess.CalledProcessError(1, command)
        self.assertEqual(1, shards.download_evidence(dl, 'owner/meteocompare', '123', api=api, runner=download))
        shards.organize(dl, self.incoming, '123')
        self.assertTrue((self.incoming / 'jvm/proof').is_file())
        self.assertFalse((self.incoming / 'home50').exists())
        self.assertEqual([], list(dl.iterdir()))

    def test_performance_workflow_downloads_profile_and_groups_by_exact_names(self):
        workflow = (Path(__file__).resolve().parents[2] / '.github/workflows/performance-checks.yml').read_text(encoding='utf-8')
        self.assertIn('scripts/performance_shards.py download profile-downloads --profile-only', workflow)
        self.assertIn('scripts/performance_shards.py download performance-downloads', workflow)
        self.assertNotIn('pattern: perf-ci-', workflow)

    def test_unreadable_junit_not_eligible_for_retry(self):
        attempt = self.write_attempt('home50', complete=False)
        (attempt / 'results/TEST.xml').write_text('<broken>')
        (attempt / 'run.log').write_text('adb: device offline')
        self.assertEqual('failed', shards.classify('home50', attempt, 'failure')['status'])

    def test_failed_report_removes_stale_official_json(self):
        snapshot = self.root / 'macro-performance.json'
        snapshot.write_text('{}')
        with contextlib.redirect_stdout(io.StringIO()):
            rc = report.main(['--results', str(self.root / 'missing'), '--outputs', str(self.root / 'missing'), '--json-output', str(snapshot)])
        self.assertEqual(1, rc)
        self.assertFalse(snapshot.exists())


if __name__ == '__main__':
    unittest.main()
