"""Exercise the generators against Windows-style checkouts without editing goldens."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from zoneinfo import ZoneInfoNotFoundError

from scripts.corpus_support import corpus_zone

ROOT = Path(__file__).resolve().parents[2]
FIXTURES = Path('app/src/test/resources/weather_regression')
GENERATORS = {
    'generate_weather_regression_corpus.py': ('v1', 'wmo.tsv'),
    'generate_condition_status_corpus.py': ('v2', 'day_status.tsv'),
    'generate_temporal_windows_corpus.py': ('v3', 'temporal_windows.tsv'),
    'generate_civil_day_coverage_corpus.py': ('v3', 'civil_day_coverage.tsv'),
}


class CorpusPortabilityTest(unittest.TestCase):
    def run_check(self, root, script, *, args=(), env=None):
        return subprocess.run(
            [sys.executable, *args, str(root / 'scripts' / script), '--check'],
            cwd=root, env=env, capture_output=True, text=True, encoding='utf-8',
            errors='replace',
        )

    def test_windows_line_endings_are_read_only_and_real_edits_fail(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / 'scripts').mkdir()
            for name in (*GENERATORS, 'corpus_support.py'):
                shutil.copyfile(ROOT / 'scripts' / name, root / 'scripts' / name)
            shutil.copytree(ROOT / FIXTURES, root / FIXTURES)
            files = [p for p in (root / FIXTURES).rglob('*') if p.is_file()]
            for path in files:
                path.write_bytes(path.read_bytes().replace(b'\r\n', b'\n').replace(b'\n', b'\r\n'))
            original = {p: p.read_bytes() for p in files}
            for script, (version, filename) in GENERATORS.items():
                with self.subTest(script=script):
                    result = self.run_check(root, script)
                    self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                    self.assertEqual(original, {p: p.read_bytes() for p in files})
                    path = root / FIXTURES / version / filename
                    modified = original[path] + b'altered\r\n'
                    path.write_bytes(modified)
                    result = self.run_check(root, script)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn('OUT OF DATE:', result.stderr)
                    self.assertEqual(path.read_bytes(), modified)
                    path.write_bytes(original[path])

    def test_missing_timezone_has_actionable_diagnostic(self):
        with patch('scripts.corpus_support.ZoneInfo', side_effect=ZoneInfoNotFoundError('UTC')):
            with self.assertRaisesRegex(SystemExit, 'pip install -r requirements-test.txt'):
                corpus_zone('UTC')

    def test_missing_timezone_database_fails_without_modifying_goldens(self):
        # Disable system TZPATH and site-packages, modelling Windows without tzdata.
        env = dict(os.environ, PYTHONTZPATH='')
        env.pop('PYTHONPATH', None)
        for script in GENERATORS:
            with self.subTest(script=script):
                result = self.run_check(ROOT, script, args=('-S',), env=env)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn('pip install -r requirements-test.txt', result.stderr)

    def test_thermal_negative_control_imports_dp_extension(self):
        source = (ROOT / 'app/src/androidTest/java/com/meteocompare/app/ui/citydetail/TimelineThermalRenderTest.kt').read_text(encoding='utf-8')
        self.assertIn('import androidx.compose.ui.unit.dp\n', source)
        self.assertIn('Modifier.width(24.dp)', source)
