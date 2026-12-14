"""Regression tests for the independent performance workflow and its report gate."""

import json
import os
from pathlib import Path
import shutil
import subprocess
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
            if method == report.DETAIL_METHOD:
                records[-1]['metrics'] = {
                    report.DETAIL_DURATION: {'median': 25.0, 'runs': [25.0] * 8},
                    report.DETAIL_COUNT: {'median': 1.0, 'runs': [1.0] * 8},
                }
                records[-1]['sampledMetrics'] = {}
        ET.ElementTree(root).write(self.results / 'TEST.xml', encoding='utf-8')
        (self.outputs / 'app-benchmarkData.json').write_text(json.dumps({'benchmarks': records}), encoding='utf-8')

    def test_complete_measurements_report_both_modes(self):
        self.write_reports()
        rows, errors = report.collect(self.results, self.outputs)
        self.assertFalse(errors)
        self.assertEqual(2 * len(report.ALL_METHODS), len(rows))
        self.assertIn('P95: 14.500', str(rows))
        self.assertEqual(13, len(report.ALL_METHODS))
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

    def test_archived_v1250_baseline_compares_only_historical_metrics(self):
        self.write_reports()
        baseline = ROOT / 'scripts/performance-baselines/v1.25.0/macro-performance.json'
        output = self.root / 'report.md'
        self.assertEqual(0, report.main(['--results', str(self.results), '--outputs', str(self.outputs),
                                        '--output', str(output), '--baseline', str(baseline)]))
        text = output.read_text(encoding='utf-8')
        comparison = text.split('### Comparaison indicative', 1)[1].split('Scénarios avec des métriques', 1)[0]
        self.assertNotIn('heterogeneousHome50/', comparison)
        self.assertIn('startupAndHomeScroll_withBaselineProfile/', comparison)

    def test_fixture_controls_and_trace_capture_are_explicit(self):
        activity = (ROOT / 'app/src/benchmark/java/com/meteocompare/app/performance/PerformanceActivity.kt').read_text(encoding='utf-8')
        fixture = (ROOT / 'benchmark/src/main/java/com/meteocompare/benchmark/FixtureMacrobenchmark.kt').read_text(encoding='utf-8')
        self.assertIn('safeDrawingPadding()', activity)
        self.assertIn('contentDescription = "perf_day10:${dates.last()}"', activity)
        self.assertIn('By.desc(Pattern.compile("perf_day10:', fixture)
        self.assertIn('val targetTag = "timeline_point_date:$targetDate"', fixture)
        self.assertIn('device.findObject(By.res(targetTag)) == null', fixture)
        self.assertLess(fixture.index('button.click()'), fixture.index('awaitTag(targetTag)'))
        detail = fixture.split('@Test fun openCityDetail()', 1)[1].split('@Test fun', 1)[0]
        self.assertLess(detail.index('awaitTag("detail_loaded")'), detail.index('awaitTag("perf_detail_drawn")'))
        self.assertIn('TraceSectionMetric("mcDetailOpenToDraw", mode = TraceSectionMetric.Mode.Sum)', detail)
        self.assertNotIn('FrameTimingMetric()', detail)
        self.assertNotIn('SystemClock.sleep', detail)
        self.assertIn('metrics: List<Metric> = listOf(FrameTimingMetric())', fixture)
        self.assertIn('Trace.beginAsyncSection(SECTION, 1)', activity)
        self.assertIn('Trace.endAsyncSection(SECTION, 1)', activity)
        self.assertIn('const val SECTION = "mcDetailOpenToDraw"', activity)
        self.assertLess(activity.index('detailTrace.begin()'), activity.index('screen = "detail"'))
        self.assertLess(activity.index('drawContent()'), activity.index('detailTrace.finish()'))

    def test_detail_requires_one_positive_trace_per_iteration(self):
        self.write_reports()
        path = self.outputs / 'app-benchmarkData.json'
        original = json.loads(path.read_text(encoding='utf-8'))
        for name, invalid_runs in ((report.DETAIL_DURATION, None),
                                   (report.DETAIL_DURATION, [20.0] * 7),
                                   (report.DETAIL_DURATION, [20.0] * 7 + [0]),
                                   (report.DETAIL_DURATION, [20.0] * 7 + [float('nan')]),
                                   (report.DETAIL_COUNT, [1] * 7 + [0]),
                                   (report.DETAIL_COUNT, [1] * 7 + [2])):
            with self.subTest(name=name, runs=invalid_runs):
                data = json.loads(json.dumps(original))
                detail = next(record for record in data['benchmarks'] if record['name'] == report.DETAIL_METHOD)
                if invalid_runs is None:
                    del detail['metrics'][name]
                else:
                    detail['metrics'][name]['runs'] = invalid_runs
                # A legacy frame metric must not satisfy the new contract.
                detail['sampledMetrics']['frameDurationCpuMs'] = {'P50': 5.2}
                path.write_text(json.dumps(data), encoding='utf-8')
                self.assertTrue(report.collect(self.results, self.outputs)[1])

    def test_macrobenchmark_self_instruments_and_preserves_app_shrinking(self):
        benchmark = (ROOT / 'benchmark/build.gradle.kts').read_text(encoding='utf-8')
        app = (ROOT / 'app/build.gradle.kts').read_text(encoding='utf-8')
        self.assertIn('experimentalProperties["android.experimental.self-instrumenting"] = true', benchmark)
        self.assertIn('tasks.matching { it.name == "checkTestedAppObfuscationBenchmark" }', benchmark)
        self.assertIn('enabled = false', benchmark.split('tasks.matching {', 1)[1])
        self.assertIn('signingConfig = signingConfigs.getByName("debug")', benchmark)
        self.assertIn('isMinifyEnabled = true', app)
        self.assertIn('isShrinkResources = true', app)
        self.assertIn('initWith(getByName("release"))', app)
        self.assertIn('isDebuggable = false', app)
        self.assertNotIn('checkTestedAppObfuscation', app)

    def test_cold_start_isolation_is_benchmark_only(self):
        app = (ROOT / 'app/src/main/java/com/meteocompare/app/MeteoCompareApplication.kt').read_text(encoding='utf-8')
        guard = 'if (BuildConfig.BUILD_TYPE == "benchmark") return'
        self.assertIn(guard, app)
        self.assertLess(app.index('initializePersistedLocaleCache(this)'), app.index(guard))
        for scheduler in ('applicationScope.launch {', 'BiasRefreshScheduler.schedule(',
                          'WeatherNotificationScheduler.ensureScheduled(', 'WidgetRefreshScheduler.schedule('):
            self.assertLess(app.index(guard), app.index(scheduler))
        android = '{http://schemas.android.com/apk/res/android}'
        tools = '{http://schemas.android.com/tools}'
        name = '.widget.WidgetRefreshRepairReceiver'
        for variant, enabled in (('main', 'true'), ('benchmark', 'false')):
            manifest = ET.parse(ROOT / f'app/src/{variant}/AndroidManifest.xml')
            receiver, = [r for r in manifest.findall('./application/receiver')
                         if r.get(android + 'name') == name]
            self.assertEqual(enabled, receiver.get(android + 'enabled'))
            if variant == 'benchmark':
                self.assertEqual('android:enabled', receiver.get(tools + 'replace'))
        macro = (ROOT / 'benchmark/src/main/java/com/meteocompare/benchmark/AppMacrobenchmark.kt').read_text(encoding='utf-8')
        for contract in ('StartupMode.COLD', 'iterations = 8', 'CompilationMode.None()',
                         'BaselineProfileMode.Require', 'StartupTimingMetric()', 'FrameTimingMetric()'):
            self.assertIn(contract, macro)

    @unittest.skipUnless(shutil.which('bash') and os.name == 'posix', 'requires POSIX Bash')
    def test_apk_signature_and_isolation_preflight_blocks_instrumentation(self):
        # Exercise the actual shell script with fake build/SDK commands; no Android needed.
        for invalid in ('none', 'already-absent', 'app-benchmark.apk', 'benchmark-benchmark.apk',
                        'missing', 'uninstall-fails', 'retained', 'list-fails', 'physical'):
            with self.subTest(invalid=invalid), tempfile.TemporaryDirectory() as temp:
                root = Path(temp)
                scripts = root / 'scripts'
                scripts.mkdir()
                shutil.copyfile(ROOT / 'scripts/run_performance_checks.sh', scripts / 'run.sh')
                sdk = root / 'sdk'
                tools = sdk / 'build-tools/36.0.0'
                tools.mkdir(parents=True)
                commands = {
                    root / 'gradlew': """#!/usr/bin/env bash
set -eu
printf '%s\\n' "$*" >> calls.log
case "$*" in
  *generateReleaseBaselineProfile*)
    mkdir -p app/src/release/generated/baselineProfiles
    echo profile > app/src/release/generated/baselineProfiles/baseline-prof.txt
    if [[ "$INVALID_APK" != already-absent ]]; then touch installed; fi ;;
  *assembleBenchmark*)
    mkdir -p app/build/outputs/apk/benchmark benchmark/build/outputs/apk/benchmark
    echo apk > app/build/outputs/apk/benchmark/app-benchmark.apk
    if [[ "$INVALID_APK" != missing ]]; then
      echo apk > benchmark/build/outputs/apk/benchmark/benchmark-benchmark.apk
    fi ;;
esac
""",
                    tools / 'adb': """#!/usr/bin/env bash
set -eu
printf 'adb %s\\n' "$*" >> calls.log
case "$*" in
  'shell getprop')
    if [[ "$INVALID_APK" == physical ]]; then echo '[ro.boot.qemu]: [0]'
    else echo '[ro.kernel.qemu]: [1]'; fi ;;
  'shell pm list packages com.meteocompare.app')
    [[ "$INVALID_APK" != list-fails ]] || exit 1
    # A similarly named package must never trigger uninstall.
    echo 'package:com.meteocompare.app.debug'
    if [[ -f installed ]]; then printf 'package:com.meteocompare.app\\r\\n'; fi ;;
  'uninstall com.meteocompare.app')
    [[ "$INVALID_APK" != uninstall-fails ]] || exit 1
    if [[ "$INVALID_APK" != retained ]]; then rm installed; fi
    echo Success ;;
  *) exit 2 ;;
esac
""",
                    tools / 'apksigner': """#!/usr/bin/env bash
set -eu
printf '%s\\n' "$*" >> signatures.log
[[ "$*" == verify* ]]
[[ "${4##*/}" != "$INVALID_APK" ]]
""",
                }
                for path, content in commands.items():
                    path.write_text(content, encoding='utf-8')
                    path.chmod(0o755)
                env = dict(os.environ, ANDROID_SDK_ROOT=str(sdk), INVALID_APK=invalid,
                           PATH=str(tools) + os.pathsep + os.environ['PATH'])
                result = subprocess.run(['bash', str(scripts / 'run.sh')], cwd=root, env=env,
                                        capture_output=True, text=True, timeout=30)
                calls = (root / 'calls.log').read_text(encoding='utf-8')
                if invalid == 'physical':
                    self.assertNotEqual(0, result.returncode)
                    self.assertNotIn('generateReleaseBaselineProfile', calls)
                    self.assertNotIn('uninstall', calls)
                    continue
                signatures = (root / 'signatures.log').read_text(encoding='utf-8')
                self.assertIn(':app:assembleBenchmark :benchmark:assembleBenchmark', calls)
                self.assertIn('verify --verbose --print-certs', signatures)
                self.assertTrue((root / 'performance-signatures.log').is_file())
                if invalid in ('none', 'already-absent'):
                    self.assertEqual(0, result.returncode, result.stdout + result.stderr)
                    self.assertIn(':benchmark:connectedBenchmarkAndroidTest', calls)
                    self.assertEqual(2, len(signatures.splitlines()))
                    self.assertFalse((root / 'installed').exists())
                    self.assertEqual('profile', (root / 'app/src/benchmark/baselineProfiles/ci-baseline-prof.txt').read_text(encoding='utf-8').strip())
                    self.assertEqual(2, calls.count('adb shell pm list packages com.meteocompare.app'))
                    self.assertIn('clean installation required', (root / 'performance-isolation.log').read_text(encoding='utf-8'))
                    if invalid == 'none':
                        self.assertEqual(1, calls.count('adb uninstall com.meteocompare.app'))
                        self.assertLess(calls.index(':app:assembleBenchmark'), calls.index('adb uninstall'))
                        self.assertLess(calls.index('adb uninstall'), calls.index(':benchmark:connectedBenchmarkAndroidTest'))
                    else:
                        self.assertNotIn('adb uninstall', calls)
                else:
                    self.assertNotEqual(0, result.returncode)
                    self.assertNotIn(':benchmark:connectedBenchmarkAndroidTest', calls)
                    if invalid in ('app-benchmark.apk', 'benchmark-benchmark.apk', 'missing'):
                        self.assertNotIn('adb uninstall', calls)
                    else:
                        self.assertTrue((root / 'performance-isolation.log').is_file())

    def test_workflow_uses_real_benchmarks_and_is_independent(self):
        workflows = ROOT / '.github/workflows'
        data = (workflows / 'performance-checks.yml').read_text(encoding='utf-8')
        script = (ROOT / 'scripts/run_performance_checks.sh').read_text(encoding='utf-8')
        for required in ('workflow_dispatch:', 'contents: read', 'wrapper-validation@v6',
                         'run_performance_checks.sh assemble', 'report_performance_results.py',
                         'if: always()', 'retention-days: 30', 'fail-fast: false',
                         'needs: [quality-gate, profile]', 'performance_shards.py aggregate'):
            self.assertIn(required, data)
        action = (ROOT / '.github/actions/performance-emulator/action.yml').read_text(encoding='utf-8')
        attempt = (ROOT / 'scripts/run_performance_attempt.sh').read_text(encoding='utf-8')
        self.assertEqual(3, action.count('api-level: 35'))
        self.assertIn('steps.classify_second.outputs.retry', action)
        self.assertIn('steps.classify.outputs.retry', action)
        self.assertIn('run_prebuilt_android_tests.sh benchmark benchmark-apks', attempt)
        self.assertIn('run_performance_checks.sh macro', attempt)
        self.assertIn('android.testInstrumentationRunnerArguments.class=$filter', attempt)
        self.assertLess(script.index(':app:generateReleaseBaselineProfile'),
                        script.index(':benchmark:connectedBenchmarkAndroidTest'))
        self.assertIn('suppressErrors=EMULATOR', script)
        self.assertIn('set -euo pipefail', script)
        self.assertNotIn('dryRunMode.enable=true', script)
        self.assertNotIn('skipOnEmulator=true', script)
        self.assertNotIn('performance-checks.yml', (workflows / 'release-fdroid.yml').read_text(encoding='utf-8'))
        quality = (workflows / 'quality-checks.yml').read_text(encoding='utf-8')
        self.assertIn('/actions/workflows/performance-checks.yml', quality)
        self.assertNotIn('gh workflow run', quality)
        self.assertNotIn('uses: ./.github/workflows/performance-checks.yml', quality)


if __name__ == '__main__':
    unittest.main()
