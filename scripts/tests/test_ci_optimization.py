"""Exercise the shared APK pipeline, evidence integrity and reduced CI scope."""
import contextlib
import copy
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

from scripts import ci_artifacts as artifacts, ci_scope, ci_usage, instrumentation_report as instrument
from scripts import quality_proof, report_test_results as report, summarize_android_test_results as android

ROOT = Path(__file__).resolve().parents[2]
REPO = 'owner/meteocompare'
SHA = 'a' * 40
RUN = '42'


def protocol(cases, final=True):
    lines = []
    for i, (cls, method, code) in enumerate(cases, 1):
        for status in (1, code):
            lines += [f'INSTRUMENTATION_STATUS: class={cls}', f'INSTRUMENTATION_STATUS: test={method}',
                      f'INSTRUMENTATION_STATUS: current={i}', f'INSTRUMENTATION_STATUS: numtests={len(cases)}']
            if status < 0:
                lines += ['INSTRUMENTATION_STATUS: stack=java.lang.AssertionError: wrong value', '    at x.y(z:1)']
            lines.append(f'INSTRUMENTATION_STATUS_CODE: {status}')
    if final:
        lines += ['INSTRUMENTATION_RESULT: stream=', 'Time: 1.234', '',
                  f'OK ({len(cases)} {"test" if len(cases) == 1 else "tests"})' if all(c[2] == 0 for c in cases) else 'FAILURES!!!',
                  '', 'INSTRUMENTATION_CODE: -1']
    return '\n'.join(lines) + '\n'


class CIOptimizationTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def bundle(self, name='quality-apks', path=None):
        path = path or self.root / name
        path.mkdir(parents=True, exist_ok=True)
        for file in artifacts.APK_FILES[name]:
            (path / file).write_bytes(file.encode())
        artifacts.seal(path, name, REPO, SHA, RUN)
        return path

    def test_artifact_hashes_and_identity(self):
        path = self.bundle()
        artifacts.verify(path, 'quality-apks', REPO, SHA, RUN)
        for repo, sha, run in [('fork/meteocompare', SHA, RUN), (REPO, 'b'*40, RUN), (REPO, SHA, '43')]:
            with self.assertRaises(ValueError):
                artifacts.verify(path, 'quality-apks', repo, sha, run)
        (path / 'app.apk').write_bytes(b'tampered')
        with self.assertRaises(ValueError):
            artifacts.verify(path, 'quality-apks', REPO, SHA, RUN)

    def test_artifact_rejects_extra_files_and_symlinks(self):
        path = self.bundle()
        (path / 'unexpected.apk').write_bytes(b'extra')
        with self.assertRaises(ValueError):
            artifacts.verify(path, 'quality-apks', REPO, SHA, RUN)
        (path / 'unexpected.apk').unlink()
        (path / 'alias').symlink_to(path / 'app.apk')
        with self.assertRaises(ValueError):
            artifacts.verify(path, 'quality-apks', REPO, SHA, RUN)

    def test_rerun_selects_latest_same_run_never_falls_back_to_old_good_copy(self):
        downloads = self.root / 'downloads'
        self.bundle(path=downloads / 'quality-apks-42-1')
        newest = self.bundle(path=downloads / 'quality-apks-42-12')
        self.bundle(path=downloads / 'quality-apks-99-99')
        dest = self.root / 'selected'
        artifacts.select(downloads, dest, 'quality-apks', REPO, SHA, RUN)
        self.assertEqual((newest / 'manifest.json').read_bytes(), (dest / 'manifest.json').read_bytes())
        (newest / 'test.apk').write_text('corrupt')
        with self.assertRaises(ValueError):
            artifacts.select(downloads, dest, 'quality-apks', REPO, SHA, RUN)

    def test_single_pattern_match_extracted_flat_for_all_sealed_artifacts(self):
        for kind in artifacts.KINDS:
            with self.subTest(kind=kind):
                downloads = self.root / kind / 'downloads'
                if kind in artifacts.APK_FILES:
                    self.bundle(name=kind, path=downloads)
                else:
                    downloads.mkdir(parents=True)
                    (downloads / 'unit').mkdir()
                    (downloads / 'unit/TEST.xml').write_text('<testsuite/>', encoding='utf-8')
                    artifacts.seal(downloads, kind, REPO, SHA, RUN)
                dest = downloads.parent / 'selected'
                artifacts.select(downloads, dest, kind, REPO, SHA, RUN)
                self.assertEqual(artifacts.verify(downloads, kind, REPO, SHA, RUN),
                                 artifacts.verify(dest, kind, REPO, SHA, RUN))
                with self.assertRaises(ValueError):
                    artifacts.select(downloads, dest, kind, REPO, 'b'*40, RUN)
                with self.assertRaises(ValueError):
                    artifacts.select(downloads, dest, kind, REPO, SHA, '43')
                payload = next(p for p in downloads.rglob('*') if p.is_file() and p.name != 'manifest.json')
                payload.write_bytes(b'corrupt')
                with self.assertRaises(ValueError):
                    artifacts.select(downloads, dest, kind, REPO, SHA, RUN)

    def test_mixed_flat_and_named_layout_is_rejected(self):
        downloads = self.root / 'downloads'
        self.bundle(path=downloads)
        self.bundle(path=downloads / 'quality-apks-42-2')
        with self.assertRaisesRegex(ValueError, 'Ambiguous artifact layout'):
            artifacts.select(downloads, self.root / 'selected', 'quality-apks', REPO, SHA, RUN)

    def test_missing_or_unsealed_artifact_never_passes_selection(self):
        downloads = self.root / 'downloads'
        downloads.mkdir()
        (downloads / 'app.apk').write_bytes(b'apk')
        with self.assertRaisesRegex(ValueError, 'No matching'):
            artifacts.select(downloads, self.root / 'selected', 'quality-apks', REPO, SHA, RUN)

    def test_device_reports_download_into_explicit_api_directories(self):
        workflow = (ROOT / '.github/workflows/quality-checks.yml').read_text(encoding='utf-8')
        for api in (35, 36):
            self.assertIn(f'name: androidTest-reports-api{api}\n          path: ci-artifacts/android/androidTest-reports-api{api}', workflow)
        self.assertNotIn('pattern: androidTest-reports-api*', workflow)

    def test_scope_is_narrow_and_fail_closed(self):
        self.assertTrue(ci_scope.docs_only([('M', 'README.md'), ('A', 'docs/readme.md'),
                                          ('M', '.github/release-notes/v1.26.0.md'), ('M', 'fastlane/metadata/android/fr-FR/changelogs/61.txt')]))
        for change in [('M', 'app/src/main/res/values/strings.xml'), ('M', 'scripts/update-sponsors.mjs'),
                       ('M', '.github/workflows/quality-checks.yml'), ('M', 'gradle.properties'),
                       ('D', 'README.md'), ('T', 'docs/readme.md'), ('M', '../README.md')]:
            self.assertFalse(ci_scope.docs_only([('M', 'README.md'), change]), change)
        self.assertFalse(ci_scope.docs_only([]))

    def test_manual_and_fallback_force_full_scope(self):
        output = self.root / 'out'
        for event, force in [('workflow_dispatch', ''), ('push', 'true')]:
            with patch.dict(os.environ, {'BASE_SHA': SHA, 'GITHUB_SHA': 'b'*40, 'GITHUB_EVENT_NAME': event,
                                         'FORCE_FULL': force, 'GITHUB_OUTPUT': str(output)}), patch.object(ci_scope.subprocess, 'check_output') as git:
                ci_scope.main(); git.assert_not_called()
        self.assertEqual(['full=true', 'full=true'], output.read_text(encoding='utf-8').splitlines())

    def test_protocol_requires_real_terminal_count_and_unique_cases(self):
        good = protocol([('a.Test', 'one', 0), ('a.Test', 'two', 0)])
        path = self.root / 'TEST-instrumentation.xml'
        self.assertEqual(0, instrument.write_report(good, path))
        self.assertEqual(2, len(list(ET.parse(path).getroot().iter('testcase'))))
        for raw in [good.replace('OK (2 tests)', 'OK (1 test)'), good.replace('numtests=2', 'numtests=3'),
                    good.replace('test=two', 'test=one'), good.replace('INSTRUMENTATION_CODE: -1', 'INSTRUMENTATION_CODE: 0'),
                    protocol([('a.Test', 'one', 0)], final=False), 'adb: device offline']:
            self.assertEqual(1, instrument.write_report(raw, path))

    def test_failure_is_preserved_in_xml_even_when_adb_succeeds(self):
        path = self.root / 'TEST-instrumentation.xml'
        for code in (-1, -2, -3, -4):
            self.assertEqual(1, instrument.write_report(protocol([('a.Test', 'one', code)]), path))
            case = next(ET.parse(path).getroot().iter('testcase'))
            self.assertTrue(any(c.tag in ('failure', 'error', 'skipped') for c in case))
        self.assertEqual(1, instrument.write_report('INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n', path))

    def test_benchmark_progress_status_is_not_an_extra_test(self):
        raw = protocol([('a.Test', 'one', 0)])
        raw = raw.replace('INSTRUMENTATION_STATUS_CODE: 1', 'INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_STATUS: stream=metrics\nINSTRUMENTATION_STATUS_CODE: 2')
        self.assertEqual(0, instrument.write_report(raw, self.root / 'TEST.xml'))

    def test_runner_minutes_sum_completed_jobs_not_wall_time(self):
        jobs = [{'id': i, 'name': str(i), 'status': 'completed', 'conclusion': 'success',
                 'started_at': '2026-12-10T10:00:00Z', 'completed_at': '2026-12-10T10:10:00Z'} for i in range(2)]
        jobs += [{'id': 3, 'status': 'in_progress'}, {'id': 4, 'status': 'completed', 'conclusion': 'skipped'}]
        self.assertEqual(20, ci_usage.duration(jobs)['runner_minutes'])

    def test_artifact_index_references_raw_group_trace_without_copy(self):
        group = self.root / 'home50'; group.mkdir()
        (group / 'producer-attempt').write_text('2')
        (group / 'a.perfetto-trace').write_bytes(b'trace')
        result = ci_usage.artifact_index(self.root, RUN)['raw_group_artifacts'][0]
        self.assertEqual('perf-ci-42-2-home50', result['artifact'])
        self.assertEqual(artifacts.digest(group / 'a.perfetto-trace'), result['traces'][0]['sha256'])

    def quality_fixture(self):
        proof = self.root / 'proof'; proof.mkdir()
        py = proof / 'python'; py.mkdir(); (py / 'python-test-output.log').write_text('Ran 441 tests in 10.1s\n\nOK\n')
        weather = report.read_corpus_manifest(ROOT / 'app/src/test/resources/weather_regression/v1/manifest.json')
        units = report.read_unit_corpus_manifest(ROOT / 'app/src/test/resources/unit_conversion/v1/manifest.json')
        for variant in ('Debug', 'Release'):
            path = proof / f'unit/test{variant}UnitTest'; path.mkdir(parents=True)
            cases, receipts = set(), []
            for consumers, counts, prefix in [(report.CORPUS_CONSUMERS, weather, 'METEOCOMPARE_CORPUS_V1'),
                                                (report.UNIT_CORPUS_CONSUMERS, units, 'METEOCOMPARE_UNIT_CORPUS_V1')]:
                for file, key in consumers.items():
                    cases.add(key); receipts.append(f'{prefix} file={file} cases={counts[file]} elapsed_ms=1')
            for key, (cls, method, number) in report.CONSOLIDATION_CONSUMERS.items():
                cases.add((cls, method)); receipts.append(f'METEOCOMPARE_CONSOLIDATION_V1 corpus={key} cases={number}')
            cases.update(tuple(m.split('.', 1)) for m in report.ADDITIONAL_CORPUS_METHODS)
            xml = ET.Element('testsuite')
            for cls, method in sorted(cases): ET.SubElement(xml, 'testcase', classname='com.test.'+cls, name=method)
            ET.SubElement(xml, 'system-out').text = '\n'.join(receipts)
            ET.ElementTree(xml).write(path / 'TEST-corpus.xml')
        manifest = self.bundle() / 'manifest.json'
        for api in (35, 36):
            path = proof / f'android/androidTest-reports-api{api}/connected'; path.mkdir(parents=True)
            xml = ET.Element('testsuite')
            for cls, method in sorted(android.V1251_REQUIRED_TESTS): ET.SubElement(xml, 'testcase', classname=cls, name=method)
            ET.ElementTree(xml).write(path / 'TEST-api.xml')
            shutil.copyfile(manifest, path / 'apk-manifest.json')
        return proof

    def test_quality_proof_requires_both_devices_and_corpus_receipts(self):
        proof = self.quality_fixture()
        with contextlib.redirect_stdout(io.StringIO()):
            quality_proof.validate(proof)
            path = proof / 'android/androidTest-reports-api36/connected/TEST-api.xml'
            backup = path.read_bytes(); path.unlink()
            with self.assertRaises(ValueError): quality_proof.validate(proof)
            path.write_bytes(backup)
            unit = proof / 'unit/testReleaseUnitTest/TEST-corpus.xml'
            unit.write_text(unit.read_text(encoding='utf-8').replace('corpus=era5_days cases=91325', 'corpus=era5_days cases=1'))
            with self.assertRaises(ValueError): quality_proof.validate(proof)

    def test_quality_proof_stages_only_needed_files_and_verifies_under_live_ci_env(self):
        source = self.quality_fixture()
        (source / 'unit/testDebugUnitTest/unneeded.bin').write_bytes(b'extra')
        (source / 'android/androidTest-reports-api35/connected/instrumentation.log').write_text('raw', encoding='utf-8')
        dest = self.root / 'staged'
        quality_proof.stage(source, dest)
        self.assertFalse(list(dest.rglob('*.bin')))
        self.assertFalse(list(dest.rglob('instrumentation.log')))
        with contextlib.redirect_stdout(io.StringIO()), patch.dict(os.environ, {'GITHUB_SHA': 'b'*40, 'GITHUB_REPOSITORY': 'other/repo'}):
            quality_proof.validate(dest, expected_sha=SHA, expected_repo=REPO, expected_run=RUN)
            with self.assertRaises(ValueError):
                quality_proof.validate(dest, expected_sha='b'*40)

    def test_quality_proof_rejects_different_apks_between_devices(self):
        proof = self.quality_fixture()
        p = proof / 'android/androidTest-reports-api36/connected/apk-manifest.json'
        meta = json.loads(p.read_text(encoding='utf-8')); meta['files']['app.apk'] = 'b'*64; p.write_text(json.dumps(meta))
        with self.assertRaisesRegex(ValueError, 'different APK pairs'):
            quality_proof.validate(proof)

    def test_release_reuse_requires_master_exact_run_attempt_and_verified_payload(self):
        source = self.quality_fixture()
        artifacts.seal(source, 'quality-proof', REPO, SHA, RUN)
        dest = self.root / 'reuse'
        def download(cmd, check):
            self.assertIn('quality-proof-42-3', cmd)
            shutil.copytree(source, dest, dirs_exist_ok=True)
        with patch.object(quality_proof.require_successful_quality, 'select_quality_run', return_value=42) as gate, \
             patch.object(quality_proof.require_successful_quality, 'gh_json', return_value={'run_attempt': 3}), \
             patch.object(quality_proof.subprocess, 'run', side_effect=download), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(42, quality_proof.reuse(dest, REPO, SHA))
            self.assertEqual((REPO, 'master', SHA, ''), gate.call_args_list[0].args)
            (source / 'python/python-test-output.log').write_text('fake')
            with self.assertRaises(ValueError): quality_proof.reuse(dest, REPO, SHA)

    def test_prebuilt_android_script_runs_real_protocol_without_gradle(self):
        # Fake ADB is a transport fixture only; production always invokes adb.
        repo = self.root / 'repo'; scripts = repo / 'scripts'; scripts.mkdir(parents=True)
        for name in ('run_prebuilt_android_tests.sh', 'ci_artifacts.py', 'instrumentation_report.py'):
            shutil.copyfile(ROOT / 'scripts' / name, scripts / name)
        bin_dir = self.root / 'bin'; bin_dir.mkdir(); adb = bin_dir / 'adb'
        adb.write_text('''#!/usr/bin/env python3
import os, sys
from pathlib import Path
a=sys.argv[1:]
with open(os.environ['ADB_CALLS'],'a') as f: f.write(repr(a)+'\\n')
if a[:1]==['-s']: a=a[2:]
if a==['devices']: print('List of devices attached\\nemulator-5554\\tdevice'); sys.exit(0)
if a[:2]==['shell','getprop']: print('1'); sys.exit(0)
if a[:4]==['shell','pm','list','packages']: sys.exit(0)
if a[:4]==['shell','pm','list','instrumentation']:
 print(os.environ['INSTRUMENTATION']); sys.exit(0)
if a[:2]==['shell','am']:
 # The old override aliases AndroidX's default directory and triggers FileMover.
 if 'additionalTestOutputDir' in a:
  print('FileMover: mv: No such file or directory'); sys.exit(1)
 print(Path(os.environ['PROTOCOL']).read_text(encoding='utf-8')); sys.exit(0)
if a[0]=='pull':
 if a[1]!='/storage/emulated/0/Android/media/com.meteocompare.benchmark/.': sys.exit(1)
 Path(a[-1],'fixture-benchmarkData.json').write_text('{}', encoding='utf-8')
 Path(a[-1],'fixture_iter000.perfetto-trace').write_bytes(b'transport fixture')
 sys.exit(0)
if a[0]=='install' or a[:2]==['shell','mkdir']: sys.exit(0)
raise SystemExit(2)
'''); adb.chmod(0o755)
        log = self.root / 'calls'; stream = self.root / 'protocol'; stream.write_text(protocol([('a.Test', 'one', 0)]))
        for kind, component, target in [('quality', 'com.meteocompare.app.debug.test/com.meteocompare.app.HiltTestRunner', 'com.meteocompare.app.debug'),
                                        ('benchmark', 'com.meteocompare.benchmark/androidx.test.runner.AndroidJUnitRunner', 'com.meteocompare.benchmark')]:
            path = self.bundle(kind+'-apks')
            env = dict(os.environ, PATH=str(bin_dir)+os.pathsep+os.environ['PATH'], ANDROID_SERIAL='emulator-5554',
                       GITHUB_REPOSITORY=REPO, GITHUB_SHA=SHA, GITHUB_RUN_ID=RUN, ADB_CALLS=str(log), PROTOCOL=str(stream),
                       INSTRUMENTATION=f'instrumentation:{component} (target={target})')
            result = subprocess.run(['bash', str(scripts / 'run_prebuilt_android_tests.sh'), kind, str(path), 'a.Test#one'],
                                    env=env, capture_output=True, text=True, timeout=30)
            self.assertEqual(0, result.returncode, result.stdout+result.stderr)
        self.assertIn("'am', 'instrument', '-w', '-r'", log.read_text(encoding='utf-8'))
        self.assertIn("'class', 'a.Test#one'", log.read_text(encoding='utf-8'))
        self.assertTrue((repo / 'benchmark/build/outputs/connected_android_test_additional_output/fixture-benchmarkData.json').is_file())
        self.assertNotIn('gradle', log.read_text(encoding='utf-8'))
        self.assertNotIn('additionalTestOutputDir', log.read_text(encoding='utf-8'))
        self.assertIn("'pull', '/storage/emulated/0/Android/media/com.meteocompare.benchmark/.'", log.read_text(encoding='utf-8'))
        self.assertEqual(b'transport fixture', (repo / 'benchmark/build/outputs/connected_android_test_additional_output/fixture_iter000.perfetto-trace').read_bytes())
        # Even if adb returns zero and partial files can be pulled, a genuine
        # instrumentation failure must remain a failure in the process and XML.
        stream.write_text(protocol([('a.Test', 'one', -2)]), encoding='utf-8')
        log.write_text('', encoding='utf-8')
        result = subprocess.run(['bash', str(scripts / 'run_prebuilt_android_tests.sh'), 'benchmark', str(path), 'a.Test#one'],
                                env=env, capture_output=True, text=True, timeout=30)
        self.assertNotEqual(0, result.returncode)
        self.assertIsNotNone(ET.parse(repo / 'benchmark/build/outputs/androidTest-results/connected/TEST-instrumentation.xml').find('.//failure'))
        self.assertIn("'pull', '/storage/emulated/0/Android/media/com.meteocompare.benchmark/.'", log.read_text(encoding='utf-8'))


if __name__ == '__main__':
    unittest.main()
