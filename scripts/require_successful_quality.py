#!/usr/bin/env python3
"""Fail closed unless the exact dispatched branch/commit has a green quality run."""

import argparse
import json
import re
import subprocess
import sys

WORKFLOW = 'quality-checks.yml'
REQUIRED_JOBS = frozenset({
    'Python static-contract and validator tests',
    'JVM tests, lint and androidTest compilation',
    'Run androidTest on API 35 emulator',
    'Run androidTest on API 36 emulator',
    'Consolidated test report (unit, Android and corpus)',
    'Benchmarks available',
    'Quality validation status',
})


def valid_run(run, workflow_id, repo, branch, sha):
    return (run.get('workflow_id') == workflow_id
            and run.get('status') == 'completed'
            and run.get('conclusion') == 'success'
            and run.get('event') in ('push', 'workflow_dispatch')
            and run.get('head_sha') == sha
            and run.get('head_branch') == branch
            and (run.get('head_repository') or {}).get('full_name', '').lower() == repo.lower())


def valid_jobs(jobs):
    # The latest execution of every required job must be present and successful.
    for name in REQUIRED_JOBS:
        matches = [job for job in jobs if job.get('name') == name]
        if len(matches) != 1 or matches[0].get('status') != 'completed' or matches[0].get('conclusion') != 'success':
            return False
    return True


def gh_json(endpoint, *, paginate=False):
    command = ['gh', 'api', endpoint]
    if paginate:
        command += ['--paginate', '--slurp']
    return json.loads(subprocess.check_output(command, text=True, encoding='utf-8'))


def select_quality_run(repo, branch, sha, requested_id='', api=gh_json):
    if not re.fullmatch(r'[0-9a-f]{40}', sha):
        raise ValueError('Invalid commit SHA')
    if requested_id and not re.fullmatch(r'[1-9][0-9]*', requested_id):
        raise ValueError('Invalid quality_run_id')
    prefix = f'repos/{repo}/actions'
    workflow_id = api(f'{prefix}/workflows/{WORKFLOW}')['id']
    if requested_id:
        runs = [api(f'{prefix}/runs/{requested_id}')]
    else:
        # Query by SHA, not by the most recent green run on a branch.
        pages = api(f'{prefix}/workflows/{workflow_id}/runs?head_sha={sha}&status=success&per_page=100', paginate=True)
        runs = [run for page in pages for run in page['workflow_runs']]
    for run in runs:
        if not valid_run(run, workflow_id, repo, branch, sha):
            continue
        run_id = run['id']
        pages = api(f'{prefix}/runs/{run_id}/jobs?filter=latest&per_page=100', paginate=True)
        if valid_jobs([job for page in pages for job in page['jobs']]):
            # Recheck the selected run after reading jobs (a rerun may have started).
            current = api(f'{prefix}/runs/{run_id}')
            if valid_run(current, workflow_id, repo, branch, sha) and current.get('run_attempt') == run.get('run_attempt'):
                return run_id
    raise ValueError('No completed successful Quality checks run with all required jobs for this exact branch and commit. Run Quality checks first.')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', required=True)
    parser.add_argument('--ref', required=True)
    parser.add_argument('--sha', required=True)
    parser.add_argument('--quality-run-id', default='')
    args = parser.parse_args(argv)
    try:
        if not args.ref.startswith('refs/heads/'):
            raise ValueError('Performance must be dispatched on a validated branch, not a tag or pull-request ref')
        run_id = select_quality_run(args.repo, args.ref.removeprefix('refs/heads/'), args.sha, args.quality_run_id)
    except (ValueError, KeyError, TypeError, OSError, subprocess.CalledProcessError) as error:
        print(f'Quality gate rejected: {error}', file=sys.stderr)
        return 1
    print(run_id)
    return 0


if __name__ == '__main__':
    sys.exit(main())
