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
        for path in ('scripts/verify.sh', '.github/workflows/quality-checks.yml',
                     '.github/workflows/release-fdroid.yml'):
            text = (ROOT / path).read_text(encoding='utf-8')
            for script in CORPUS_GENERATORS:
                with self.subTest(path=path, script=script):
                    self.assertIn(f'python3 scripts/{script} --check', text)
            self.assertIn('python3 scripts/test-summary-dialog-copy.py', text)
            self.assertIn('scripts/report_test_results.py --require-corpus both', text)

    def test_documentation_relative_links_exist(self):
        missing = []
        # Only maintained root/docs Markdown files; do not resolve external URLs.
        for path in [*ROOT.glob('*.md'), *(ROOT / 'docs').rglob('*.md')]:
            for target in re.findall(r'(?<!!)\[[^\]\n]+\]\(([^\s)]+)\)', path.read_text(encoding='utf-8')):
                if ':' in target or target.startswith('#'):
                    continue
                relative = unquote(target.split('#', 1)[0])
                if relative and not (path.parent / relative).exists():
                    missing.append(f'{path.relative_to(ROOT)}: {target}')
        self.assertEqual([], missing)
