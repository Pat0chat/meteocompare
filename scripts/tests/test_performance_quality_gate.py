"""Exercise the post-quality manual dispatch gate with API fixtures."""

import copy
from pathlib import Path
import unittest
from unittest.mock import patch

from scripts import require_successful_quality as gate

ROOT = Path(__file__).resolve().parents[2]
REPO = 'owner/meteocompare'
BRANCH = 'master'
SHA = 'a' * 40


class PerformanceQualityGateTest(unittest.TestCase):
    def setUp(self):
        self.run = {'id': 42, 'workflow_id': 9, 'status': 'completed', 'conclusion': 'success',
                    'event': 'push', 'head_sha': SHA, 'head_branch': BRANCH,
                    'head_repository': {'full_name': REPO}, 'run_attempt': 1}
        self.jobs = [{'name': name, 'status': 'completed', 'conclusion': 'success'}
                     for name in sorted(gate.REQUIRED_JOBS)]
        self.calls = []

    def api(self, endpoint, *, paginate=False):
        self.calls.append(endpoint)
        if endpoint.endswith('/workflows/quality-checks.yml'):
            return {'id': 9}
        if '/workflows/9/runs?' in endpoint and paginate:
            return [{'workflow_runs': []}, {'workflow_runs': [copy.deepcopy(self.run)]}]
        if '/runs/42/jobs?' in endpoint and paginate:
            return [{'jobs': self.jobs[:2]}, {'jobs': self.jobs[2:]}]
        if endpoint.endswith('/runs/42'):
            return copy.deepcopy(self.run)
        raise AssertionError(endpoint)

    def select(self, requested_id=''):
        return gate.select_quality_run(REPO, BRANCH, SHA, requested_id, api=self.api)

    def test_auto_and_explicit_run_selection_and_pagination(self):
        self.assertEqual(42, self.select())
        self.assertTrue(any(f'head_sha={SHA}' in call for call in self.calls))
        self.calls.clear()
        self.assertEqual(42, self.select('42'))
        self.assertFalse(any('/workflows/9/runs?' in call for call in self.calls))

    def test_wrong_commit_branch_workflow_fork_or_event_rejected(self):
        for field, value in [('head_sha', 'b' * 40), ('head_branch', 'other'), ('workflow_id', 10),
                             ('head_repository', {'full_name': 'fork/meteocompare'}), ('event', 'pull_request'),
                             ('status', 'in_progress'), ('conclusion', 'failure'), ('conclusion', 'cancelled')]:
            with self.subTest(field=field, value=value):
                original = self.run[field]
                self.run[field] = value
                with self.assertRaises(ValueError):
                    self.select('42')
                self.run[field] = original

    def test_every_required_job_must_be_present_once_and_green(self):
        original = copy.deepcopy(self.jobs)
        for name in gate.REQUIRED_JOBS:
            for result in ('missing', 'duplicate', 'skipped', 'failure', 'cancelled', 'in_progress'):
                with self.subTest(job=name, result=result):
                    self.jobs = copy.deepcopy(original)
                    job = next(item for item in self.jobs if item['name'] == name)
                    if result == 'missing':
                        self.jobs.remove(job)
                    elif result == 'duplicate':
                        self.jobs.append(job.copy())
                    elif result == 'in_progress':
                        job['status'] = result
                    else:
                        job['conclusion'] = result
                    with self.assertRaises(ValueError):
                        self.select()
        self.jobs = original

    def test_rerun_started_during_gate_is_rejected(self):
        def api(endpoint, *, paginate=False):
            result = self.api(endpoint, paginate=paginate)
            if endpoint.endswith('/runs/42'):
                result['run_attempt'] = 2
            return result
        with self.assertRaises(ValueError):
            gate.select_quality_run(REPO, BRANCH, SHA, api=api)

    def test_invalid_inputs_and_api_failure_are_not_success(self):
        with self.assertRaises(ValueError):
            self.select('42; echo bad')
        with patch.object(gate, 'select_quality_run', side_effect=OSError('offline')):
            self.assertEqual(1, gate.main(['--repo', REPO, '--ref', 'refs/heads/master', '--sha', SHA]))
        self.assertEqual(1, gate.main(['--repo', REPO, '--ref', 'refs/tags/v1.25.1', '--sha', SHA]))

    def test_workflows_require_gate_but_never_start_benchmarks_automatically(self):
        quality = (ROOT / '.github/workflows/quality-checks.yml').read_text(encoding='utf-8')
        perf = (ROOT / '.github/workflows/performance-checks.yml').read_text(encoding='utf-8')
        self.assertIn('needs: [python, android-jvm, android-device, test-report]', quality)
        self.assertIn("success() && github.ref_type == 'branch'", quality)
        self.assertIn('Publish manual benchmark launch link', quality)
        self.assertIn('prepare-benchmark-apks:\n    needs: [quality-gate, profile]', perf)
        self.assertIn('macrobenchmark:\n    needs: [quality-gate, profile, prepare-benchmark-apks]', perf)
        self.assertIn('profile:\n    needs: quality-gate', perf)
        self.assertIn('jvm:\n    needs: quality-gate', perf)
        self.assertIn('workflow_dispatch:', perf)
        self.assertIn('actions: read', perf)
        self.assertNotIn('actions: write', perf)
        self.assertNotIn('workflow_run:', perf)
        self.assertNotIn('gh workflow run', quality)
        self.assertIn('scripts/require_successful_quality.py', perf)


if __name__ == '__main__':
    unittest.main()
