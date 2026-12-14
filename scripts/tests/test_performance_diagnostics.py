"""Exercise diagnostics without requiring an Android SDK or device."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
HELPER = ROOT / 'scripts/performance_diagnostics.sh'


@unittest.skipUnless(shutil.which('bash') and os.name == 'posix', 'requires POSIX Bash')
class PerformanceDiagnosticsTest(unittest.TestCase):
    def test_emulator_version_resolves_sdk_even_when_not_on_path(self):
        with tempfile.TemporaryDirectory() as temp:
            sdk = Path(temp) / 'sdk with spaces'
            emulator = sdk / 'emulator/emulator'
            emulator.parent.mkdir(parents=True)
            emulator.write_text('#!/bin/sh\nprintf "mock emulator %s\\n" "$1"\n', encoding="utf-8")
            emulator.chmod(0o755)
            for variable in ('ANDROID_SDK_ROOT', 'ANDROID_HOME'):
                with self.subTest(variable=variable):
                    env = dict(os.environ, ANDROID_SDK_ROOT='', ANDROID_HOME='')
                    env[variable] = str(sdk)
                    result = subprocess.run(['bash', '-c', 'source "$1"; mc_perf_emulator_version', 'bash', str(HELPER)],
                                            env=env, capture_output=True, text=True, timeout=20)
                    self.assertEqual(0, result.returncode, result.stderr)
                    self.assertEqual('mock emulator -version', result.stdout.strip())

    def test_sdk_metadata_survives_native_version_failure(self):
        with tempfile.TemporaryDirectory() as temp:
            sdk = Path(temp)
            emulator = sdk / 'emulator/emulator'
            emulator.parent.mkdir()
            emulator.write_text('#!/bin/sh\nexit 127\n', encoding="utf-8")
            emulator.chmod(0o755)
            (emulator.parent / 'source.properties').write_text('Pkg.Revision=37.3.10\n', encoding="utf-8")
            result = subprocess.run(['bash', '-c', 'source "$1"; mc_perf_emulator_version', 'bash', str(HELPER)],
                                    env=dict(os.environ, ANDROID_SDK_ROOT=str(sdk)), capture_output=True, text=True, timeout=20)
            self.assertEqual(127, result.returncode)
            self.assertIn('Pkg.Revision=37.3.10', result.stdout)

    def test_all_performance_attempts_use_same_supported_graphics_and_host_library(self):
        action = (ROOT / '.github/actions/performance-emulator/action.yml').read_text(encoding="utf-8")
        self.assertEqual(3, action.count('-gpu swiftshader -feature -Vulkan -no-snapshot'))
        self.assertEqual(3, action.count('-accel on'))
        self.assertNotIn('swiftshader_indirect', action)
        self.assertLess(action.index('apt-get install -y --no-install-recommends libpulse0'),
                        action.index('uses: reactivecircus/android-emulator-runner@v2'))
        self.assertIn('emulator-host-dependencies.log', action)

    def test_warning_stream_and_host_diagnostics_are_independent_of_validation(self):
        runner = (ROOT / 'scripts/run_performance_attempt.sh').read_text(encoding="utf-8")
        preboot = (ROOT / 'scripts/performance_preboot.sh').read_text(encoding="utf-8")
        helper = HELPER.read_text(encoding="utf-8")
        verdict = (ROOT / 'scripts/performance_shards.py').read_text(encoding="utf-8")
        self.assertIn('mc_perf_emulator_version', preboot)
        self.assertIn('mc_perf_emulator_version', runner)
        self.assertIn('mc_perf_host_sample', runner)
        self.assertIn('mc_perf_crash_inventory > "$out/emulator-crash-inventory.log"', runner)
        self.assertIn('logcat -b main -b system', runner)
        self.assertIn('kill "$warning_pid"', runner)
        self.assertIn('logcat -b crash', runner)
        self.assertIn('memory io cpu', helper)
        self.assertIn('/proc/diskstats', helper)
        self.assertIn('raw_exit_status', helper)
        self.assertIn('memory.events memory.max memory.current', helper)
        self.assertNotIn('android-warnings.log', verdict)
        self.assertNotIn('emulator-crash-inventory.log', verdict)
