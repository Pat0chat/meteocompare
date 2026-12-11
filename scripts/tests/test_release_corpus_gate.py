"""Release and documentation guards independent of Android compilation."""
from pathlib import Path
import re
import unittest
from urllib.parse import unquote

ROOT = Path(__file__).resolve().parents[2]
CORPUS_GENERATORS = (
    'generate_weather_regression_corpus.py',
    'generate_unit_conversion_corpus.py',
    'generate_condition_status_corpus.py',
    'generate_temporal_windows_corpus.py',
    'generate_civil_day_coverage_corpus.py',
)


class ReleaseCorpusGateTest(unittest.TestCase):
    def test_local_and_both_ci_gates_check_all_five_corpora(self):
        release = (ROOT / '.github/workflows/release-fdroid.yml').read_text(encoding='utf-8')
        self.assertIn('uses: ./.github/workflows/quality-checks.yml', release)
        self.assertIn('force_full: true', release)
        for path in ('scripts/verify.sh', '.github/workflows/quality-checks.yml'):
            text = (ROOT / path).read_text(encoding='utf-8')
            for script in CORPUS_GENERATORS:
                with self.subTest(path=path, script=script):
                    self.assertIn(f'python3 scripts/{script} --check', text)
            self.assertIn('python3 scripts/test-summary-dialog-copy.py', text)
            self.assertIn('scripts/report_test_results.py --require-corpus both', text)

