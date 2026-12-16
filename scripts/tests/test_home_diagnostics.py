"""Exercise the independent Home diagnostics without an Android device."""
from contextlib import redirect_stdout
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import textwrap
import unittest
from unittest.mock import patch, Mock

from scripts import diagnostic_home as ui
from scripts import summarize_home_diagnostics as summary

ROOT = Path(__file__).resolve().parents[2]
FIRST = '<hierarchy><node resource-id="city_card_perf0"/></hierarchy>'
OTHER = '<hierarchy><node resource-id="com.meteocompare.app:id/city_card_perf7"/></hierarchy>'


class HomeDiagnosticTest(unittest.TestCase):
    def run_ui(self, mode, after, disconnected=False, missing=0, foreground_delay=0, foreground_lost=False, screen='home_mixed25',
               variant=None, variant_marker=True):
        with tempfile.TemporaryDirectory() as temp:
            out = Path(temp) / 'ui'
            args = ['diagnostic_home.py', '--serial', 'emulator-5554', '--screen', screen,
                    '--mode', mode, '--iterations', '2', '--output', str(out)]
            if variant:
                args += ['--variant', variant]
            commands = []
            dumps = 0
            last_token = None

            def adb(command, **kwargs):
                nonlocal dumps, missing, foreground_delay, last_token
                self.assertEqual(['adb', '-s', 'emulator-5554'], command[:3])
                cmd = command[3:]
                commands.append(cmd)
                value = ''
                if cmd == ['get-state']:
                    value = 'device\n'
                elif cmd[:2] == ['shell', 'getprop']:
                    value = '1\n'
                elif cmd == ['shell', 'wm', 'size']:
                    value = 'Physical size: 1080x2340\n'
                elif cmd[:3] == ['shell', 'am', 'start']:
                    value = 'Status: ok\n'
                    if variant:
                        last_token = cmd[cmd.index('home_diagnostic_token') + 1]
                elif cmd[:3] == ['shell', 'logcat', '-d']:
                    if variant_marker:
                        value = f'W/McHomeDiagnostic: variant={variant} screen={screen} token={last_token}\n'
                elif cmd[:3] == ['shell', 'dumpsys', 'activity']:
                    if foreground_lost:
                        return subprocess.CompletedProcess(command, 1, '', 'device offline')
                    if foreground_delay:
                        foreground_delay -= 1
                        value = 'topResumedActivity=ActivityRecord{abc u0 other/.Launcher t1}\n'
                    else:
                        value = 'topResumedActivity=ActivityRecord{abc u0 ' + ui.ACTIVITY + ' t1}\n'
                elif cmd[:2] == ['shell', 'cat']:
                    if missing:
                        missing -= 1
                        return subprocess.CompletedProcess(command, 1, '', 'No such file or directory')
                    value = FIRST if dumps % 2 == 0 else after
                    dumps += 1
                elif cmd[:3] == ['shell', 'input', 'swipe'] and disconnected:
                    return subprocess.CompletedProcess(command, 1, '', 'device offline')
                return subprocess.CompletedProcess(command, 0, value, '')

            stream = Mock()
            with patch('sys.argv', args), patch.object(ui.subprocess, 'run', side_effect=adb), \
                    patch.object(ui.subprocess, 'Popen', return_value=stream), \
                    patch.object(ui.time, 'sleep'), redirect_stdout(io.StringIO()):
                rc = ui.main()
            stream.terminate.assert_called_once()
            return rc, commands, (out / 'diagnostic.log').read_text(encoding='utf-8')

    def test_static_does_not_scroll_or_instrument(self):
        rc, commands, log = self.run_ui('static', FIRST)
        self.assertEqual(0, rc)
        self.assertIn('ITERATION 2 OK', log)
        self.assertFalse(any(c[:3] == ['shell', 'input', 'swipe'] for c in commands))
        self.assertFalse(any('instrument' in c for c in commands))

    def test_scroll_executes_five_gestures_per_iteration(self):
        rc, commands, log = self.run_ui('scroll', OTHER)
        self.assertEqual(0, rc)
        self.assertEqual(10, sum(c[:3] == ['shell', 'input', 'swipe'] for c in commands))
        self.assertIn('VISIBLE_CARDS [7]', log)

    def test_still_first_card_and_lost_adb_are_failures(self):
        for disconnected, text in [(False, 'Expected another city'), (True, 'device offline')]:
            with self.subTest(disconnected=disconnected):
                rc, _, log = self.run_ui('scroll', FIRST, disconnected)
                self.assertEqual(1, rc)
                self.assertIn(text, log)
                self.assertNotIn('DIAGNOSTIC OK', log)

    def test_idle_control_never_launches_or_queries_ui(self):
        rc, commands, log = self.run_ui('idle', FIRST)
        self.assertEqual(0, rc)
        self.assertIn('ITERATION 2 OK', log)
        self.assertFalse(any('start' in c or 'uiautomator' in c or 'instrument' in c for c in commands))

    def test_launch_control_checks_foreground_without_ui_dump(self):
        rc, commands, log = self.run_ui('launch', FIRST)
        self.assertEqual(0, rc)
        self.assertIn('ITERATION 2 OK', log)
        self.assertEqual(2, sum(c[:3] == ['shell', 'am', 'start'] for c in commands))
        self.assertEqual(4, sum(c[:3] == ['shell', 'dumpsys', 'activity'] for c in commands))
        self.assertFalse(any('uiautomator' in c or 'instrument' in c for c in commands))

    def test_foreground_delay_does_not_relaunch_activity(self):
        rc, commands, log = self.run_ui('launch', FIRST, foreground_delay=2)
        self.assertEqual(0, rc)
        self.assertIn('FOREGROUND_READY 01-start attempt 3', log)
        self.assertEqual(2, sum(c[:3] == ['shell', 'am', 'start'] for c in commands))

    def test_foreground_timeout_and_transport_failure_are_not_success(self):
        for kwargs, expected in [({'foreground_delay': 30}, 'FOREGROUND_TIMEOUT'),
                                 ({'foreground_lost': True}, 'device offline')]:
            with self.subTest(kwargs=kwargs):
                rc, commands, log = self.run_ui('launch', FIRST, **kwargs)
                self.assertEqual(1, rc)
                self.assertIn(expected, log)
                self.assertNotIn('DIAGNOSTIC OK', log)
                self.assertEqual(1, sum(c[:3] == ['shell', 'am', 'start'] for c in commands))

    def test_installed_idle_and_detail_are_separate_controls(self):
        rc, commands, log = self.run_ui('install', FIRST)
        self.assertEqual(0, rc)
        self.assertFalse(any('start' in c or 'uiautomator' in c for c in commands))
        rc, commands, log = self.run_ui('launch', FIRST, screen='detail')
        self.assertEqual(0, rc)
        self.assertTrue(all(c[-1] == 'detail' for c in commands if c[:3] == ['shell', 'am', 'start']))
        self.assertFalse(any('uiautomator' in c for c in commands))

    def test_summary_classifies_skipped_and_foreground_unconfirmed(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / 'verdict.txt').write_text('Emulator action: skipped\n', encoding='utf-8')
            self.assertEqual('Not run (setup/runner)', summary.result(root))
            (root / 'verdict.txt').write_text('Emulator action: failure\nScript exit: 1\n', encoding='utf-8')
            (root / 'ui').mkdir()
            (root / 'ui/diagnostic.log').write_text('FOREGROUND_TIMEOUT', encoding='utf-8')
            self.assertEqual('Foreground not confirmed', summary.result(root))
            self.assertIn('inconclusive', summary.comparison({'idle': 'Passed', 'launch': 'Foreground not confirmed'}))

    def test_missing_ui_snapshot_retries_without_restarting_activity(self):
        rc, commands, log = self.run_ui('scroll', OTHER, missing=1)
        self.assertEqual(0, rc)
        self.assertIn('UI_DUMP_UNAVAILABLE', log)
        self.assertEqual(2, sum(c[:3] == ['shell', 'am', 'start'] for c in commands))
        self.assertEqual(10, sum(c[:3] == ['shell', 'input', 'swipe'] for c in commands))

    def test_persistent_missing_ui_snapshot_is_not_success(self):
        rc, commands, log = self.run_ui('scroll', OTHER, missing=3)
        self.assertEqual(1, rc)
        self.assertIn('UI_DUMP_FAILED', log)
        self.assertNotIn('ITERATION 1 OK', log)
        self.assertFalse(any('swipe' in c for c in commands))

    def test_ui_parser_handles_prefixed_tags_and_rejects_non_cards(self):
        self.assertEqual({7}, ui.cards(OTHER))
        self.assertEqual(set(), ui.cards('<hierarchy><node resource-id="city_card_perf7_header"/></hierarchy>'))

    def test_summary_does_not_treat_missing_or_offline_as_success(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            self.assertEqual('Missing evidence', summary.result(root))
            path = root / 'verdict.txt'
            path.write_text('Emulator action: success\n', encoding='utf-8')
            self.assertIn('Incomplete', summary.result(root))
            path.write_text('Emulator action: success\nScript exit: 0\n', encoding='utf-8')
            self.assertEqual('Passed', summary.result(root))
            (root / 'device-lost').touch()
            self.assertEqual('ADB lost', summary.result(root))

    def test_summary_distinguishes_native_exit_and_ui_snapshot_failure(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / 'verdict.txt').write_text('Emulator action: failure\nScript exit: 1\n', encoding='utf-8')
            (root / 'ui').mkdir()
            (root / 'ui/diagnostic.log').write_text('UI_DUMP_FAILED', encoding='utf-8')
            self.assertEqual('UI snapshot unavailable', summary.result(root))
            (root / 'device-lost').touch()
            (root / 'host-samples.log').write_text('QEMU pid=123 state=I raw_exit_status=11', encoding='utf-8')
            self.assertEqual('ADB lost / QEMU SIGSEGV', summary.result(root))

    def test_summary_handles_single_flat_and_missing_matrix_jobs(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / 'verdict.txt').write_text('Emulator action: success\nScript exit: 0\n', encoding='utf-8')
            matrix = {'include': [{'group': 'home25', 'scenario': 'static'}]}
            with redirect_stdout(io.StringIO()) as output:
                self.assertEqual(0, summary.summarize(root, matrix, '123', '1'))
            self.assertIn('| home25 | static | Passed |', output.getvalue())
            matrix['include'].append({'group': 'home25', 'scenario': 'macro'})
            with redirect_stdout(io.StringIO()) as output:
                self.assertEqual(1, summary.summarize(root, matrix, '123', '1'))
            self.assertIn('Missing evidence', output.getvalue())

    def test_ablation_requires_a_fresh_variant_marker_for_each_launch(self):
        for variant in ui.VARIANTS:
            with self.subTest(variant=variant):
                rc, commands, log = self.run_ui('launch', FIRST, variant=variant)
                self.assertEqual(0, rc)
                self.assertIn(f'VARIANT_READY variant={variant} screen=home_mixed25 token=02', log)
                self.assertEqual(2, sum('home_diagnostic_token' in c for c in commands))
                self.assertEqual(2, commands.count(['shell', 'am', 'force-stop', ui.PACKAGE]))
                self.assertFalse(any('uiautomator' in c or 'instrument' in c for c in commands))
        rc, _, log = self.run_ui('launch', FIRST, variant='no_arc', variant_marker=False)
        self.assertEqual(1, rc)
        self.assertIn('VARIANT_NOT_CONFIRMED', log)
        self.assertNotIn('ITERATION 1 OK', log)

    def test_ablation_matrix_requires_a_rebuilt_fixture(self):
        workflow = (ROOT / '.github/workflows/home-diagnostics.yml').read_text(encoding='utf-8')
        source = textwrap.dedent(workflow.split("python3 - <<'PY'\n", 1)[1].split('\n          PY', 1)[0])
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'matrix'
            for group, scenario, count in [('home50', 'ablation', 6), ('all', 'ablation', 12), ('home50', 'ring_compare', 3),
                                            ('home50', 'isolation', 4), ('all', 'all', 14)]:
                env = dict(os.environ, GROUP=group, SCENARIO=scenario, SOURCE_RUN='', GITHUB_OUTPUT=str(output))
                output.write_text('', encoding='utf-8')
                result = subprocess.run(['python3', '-c', source], env=env, capture_output=True, text=True, encoding='utf-8')
                self.assertEqual(0, result.returncode, result.stderr)
                matrix = json.loads(output.read_text(encoding='utf-8').split('=', 1)[1])
                self.assertEqual(count, len(matrix['include']))
                if scenario == 'ablation':
                    self.assertEqual(set(ui.VARIANTS), {entry['scenario'] for entry in matrix['include']})
            env.update(GROUP='home50', SCENARIO='ablation', SOURCE_RUN='49499231123')
            result = subprocess.run(['python3', '-c', source], env=env, capture_output=True, text=True, encoding='utf-8')
            self.assertNotEqual(0, result.returncode)
            self.assertIn('leave benchmark_run_id empty', result.stderr)

    def test_ablation_summary_requires_a_reproduced_native_reference_crash(self):
        states = dict.fromkeys(ui.VARIANTS, 'Passed')
        self.assertIn('Both renderers survived', summary.comparison(states))
        states['reference'] = 'ADB lost / QEMU SIGSEGV'
        states['compact'] = 'Variant not confirmed'
        self.assertIn('surviving variants: no_indicator, no_arc, fixed_width, legacy_arc', summary.comparison(states))
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / 'verdict.txt').write_text('Emulator action: failure\nScript exit: 1\n', encoding='utf-8')
            (root / 'ui').mkdir()
            (root / 'ui/diagnostic.log').write_text('VARIANT_NOT_CONFIRMED', encoding='utf-8')
            self.assertEqual('Variant not confirmed', summary.result(root))

    def test_ablation_is_scoped_to_the_benchmark_fixture(self):
        app = ROOT / 'app/src'
        ring = (app / 'main/java/com/meteocompare/app/ui/components/ConvergenceRing.kt').read_text(encoding='utf-8')
        fixture = (app / 'benchmark/java/com/meteocompare/app/performance/PerformanceActivity.kt').read_text(encoding='utf-8')
        self.assertIn('staticCompositionLocalOf { HomeDiagnosticConvergence.NORMAL }', ring)
        self.assertIn('null, "reference", "compact" -> HomeDiagnosticConvergence.NORMAL', fixture)
        self.assertIn('LocalHomeDiagnosticConvergence provides diagnosticConvergence', fixture)
        self.assertIn('Log.w("McHomeDiagnostic"', fixture)
        for variant in ('HIDDEN', 'NO_ARC', 'FIXED_WIDTH', 'LEGACY_ARC'):
            self.assertIn(f'HomeDiagnosticConvergence.{variant}', ring)

    def test_software_renderer_and_legacy_comparison(self):
        ring = (ROOT / 'app/src/main/java/com/meteocompare/app/ui/components/ConvergenceRing.kt').read_text(encoding='utf-8')
        self.assertIn('Bitmap.createBitmap(renderSize, renderSize, Bitmap.Config.ARGB_8888)', ring)
        self.assertIn('android.graphics.Canvas(bitmap)', ring)
        self.assertIn('bitmap = image, contentDescription = null', ring)
        self.assertIn('remember(sizePx, insetPx, strokePx, trackArgb, toneArgb, score)', ring)
        states = {'reference': 'Passed', 'legacy_arc': 'ADB lost / QEMU SIGSEGV', 'no_arc': 'Passed'}
        self.assertIn('Software bitmap survived', summary.comparison(states))
        states['reference'] = 'ADB lost / QEMU SIGSEGV'
        self.assertIn('surviving variants: no_arc', summary.comparison(states))

    def test_ring_rasterization_matches_layout_without_gpu_upscaling(self):
        ring = (ROOT / 'app/src/main/java/com/meteocompare/app/ui/components/ConvergenceRing.kt').read_text(encoding='utf-8')
        self.assertIn('minOf(constraints.maxWidth, constraints.maxHeight)', ring)
        self.assertIn('val supersampling = 2', ring)
        self.assertIn('canvas.scale(supersampling.toFloat(), supersampling.toFloat())', ring)
        self.assertIn('Bitmap.createScaledBitmap(bitmap, sizePx, sizePx, true)', ring)
        self.assertIn('Paint(Paint.ANTI_ALIAS_FLAG)', ring)
        self.assertIn('contentScale = ContentScale.Inside', ring)
        self.assertIn('bitmap.recycle()', ring)
        self.assertIn('Text(\n            text = LocalWeatherUnits.current.format', ring)

    def test_workflow_is_independent_and_keeps_real_macro_gate(self):
        workflow = (ROOT / '.github/workflows/home-diagnostics.yml').read_text(encoding='utf-8')
        script = (ROOT / 'scripts/run_home_diagnostic.sh').read_text(encoding='utf-8')
        for value in ('workflow_dispatch:', 'fail-fast: false', 'force-avd-creation: true',
                      'benchmark_run_id:', 'scripts/ci_artifacts.py select benchmark-apks',
                      'if: always()', 'home-diagnostic-${{ github.run_id }}-${{ github.run_attempt }}',
                      'scripts/summarize_home_diagnostics.py'):
            self.assertIn(value, workflow)
        self.assertNotIn('  push:', workflow)
        self.assertNotIn('  pull_request:', workflow)
        self.assertIn('sha256sum -c SHA256SUMS', script)
        self.assertIn('scripts/performance_shards.py filter', script)
        self.assertIn('errors = verify(', script)
        self.assertIn('am instrument', script)
        self.assertIn('"$mode" != macro', script)
        self.assertIn('--iterations 8', script)


if __name__ == '__main__':
    unittest.main()
