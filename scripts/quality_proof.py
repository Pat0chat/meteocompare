#!/usr/bin/env python3
"""Validate complete raw Quality evidence; reuse only a trusted same-SHA run."""
import argparse
import os
import json
import re
from pathlib import Path
import shutil
import subprocess
import sys

try:
    from scripts import ci_artifacts, report_test_results, summarize_android_test_results, require_successful_quality
except ModuleNotFoundError:
    import ci_artifacts, report_test_results, summarize_android_test_results, require_successful_quality


def validate(root, *, expected_sha=None, expected_repo=None, expected_run=None):
    python_log = root / 'python/python-test-output.log'
    python = report_test_results.python_status(python_log)
    if not python or python['total'] <= 0 or python['failed'] or python['skipped']:
        raise ValueError('Missing or unsuccessful Python evidence')
    for variant in ('Debug', 'Release'):
        suite = report_test_results.scan_junit(root / f'unit/test{variant}UnitTest')
        if not suite.total or suite.failed or suite.skipped or suite.warnings:
            raise ValueError(f'Incomplete JVM {variant} evidence')
    apk_manifests = []
    for api in (35, 36):
        path = root / f'android/androidTest-reports-api{api}'
        tests, failures, skipped, reports, warnings = summarize_android_test_results.read_results(path)
        if not tests or failures or skipped or warnings or summarize_android_test_results.required_test_errors(reports):
            raise ValueError(f'Incomplete Android API {api} evidence')
        # Reject duplicate cases within a device suite; do not merge partial retries.
        import xml.etree.ElementTree as ET
        keys = [(c.get('classname'), c.get('name')) for p in reports for c in ET.parse(p).getroot().iter('testcase')]
        if len(set(keys)) != len(keys):
            raise ValueError(f'Duplicate Android API {api} tests')
        manifests = list(path.rglob('apk-manifest.json'))
        if len(manifests) != 1:
            raise ValueError(f'Missing exact APK provenance for API {api}')
        manifest = json.loads(manifests[0].read_text(encoding='utf-8'))
        if manifest.get('schema') != 1 or manifest.get('kind') != 'quality-apks' or set(manifest.get('files', {})) != {'app.apk', 'test.apk'} or any(not re.fullmatch(r'[0-9a-f]{64}', value) for value in manifest['files'].values()):
            raise ValueError(f'Invalid APK provenance for API {api}')
        if expected_sha and manifest.get('sha') != expected_sha:
            raise ValueError('APK commit mismatch')
        if expected_repo and manifest.get('repository') != expected_repo.lower():
            raise ValueError('APK repository mismatch')
        if expected_run and manifest.get('run_id') != str(expected_run):
            raise ValueError('APK workflow run mismatch')
        apk_manifests.append(manifest)
    if apk_manifests[0] != apk_manifests[1]:
        raise ValueError('Android device suites used different APK pairs')
    if report_test_results.main(['--debug', str(root / 'unit/testDebugUnitTest'), '--release', str(root / 'unit/testReleaseUnitTest'),
                                 '--android', str(root / 'android'), '--python-log', str(python_log), '--require-corpus', 'both', '--require-era5']):
        raise ValueError('Missing mandatory corpus receipts')


def stage(source, dest):
    if dest.exists():
        shutil.rmtree(dest)
    for file in sorted(source.rglob('*')):
        if not file.is_file():
            continue
        rel = file.relative_to(source)
        if not (rel.parts[0] in ('unit', 'android') and (file.suffix == '.xml' or file.name == 'apk-manifest.json') or
                rel.as_posix() == 'python/python-test-output.log'):
            continue
        target = dest / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(file, target)


def reuse(root, repo, sha, requested_id=''):
    # Only the main branch is trusted for publication. Same-repo PR runs and
    # lightweight docs runs cannot qualify via the existing required-job gate.
    run_id = require_successful_quality.select_quality_run(repo, 'master', sha, requested_id)
    endpoint = f'repos/{repo}/actions/runs/{run_id}'
    run = require_successful_quality.gh_json(endpoint)
    attempt = run['run_attempt']
    if type(attempt) is not int or attempt < 1:
        raise ValueError('Invalid Quality attempt')
    if root.exists():
        shutil.rmtree(root)
    root.mkdir(parents=True)
    subprocess.run(['gh', 'run', 'download', str(run_id), '--repo', repo, '--name', f'quality-proof-{run_id}-{attempt}', '--dir', str(root)], check=True)
    ci_artifacts.verify(root, 'quality-proof', repo, sha, str(run_id))
    validate(root, expected_sha=sha, expected_repo=repo, expected_run=run_id)
    # Fail closed on races: the run may have been restarted while downloading.
    if require_successful_quality.select_quality_run(repo, 'master', sha, str(run_id)) != run_id or require_successful_quality.gh_json(endpoint)['run_attempt'] != attempt:
        raise ValueError('Quality run changed while validating proof')
    return run_id


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=('validate', 'reuse', 'stage'))
    parser.add_argument('root', type=Path)
    parser.add_argument('--quality-run-id', default='')
    parser.add_argument('--dest', type=Path)
    args = parser.parse_args()
    try:
        if args.action == 'stage':
            if args.dest is None:
                raise ValueError('Missing proof destination')
            stage(args.root, args.dest)
        elif args.action == 'validate':
            manifest = args.root / 'manifest.json'
            run_id = json.loads(manifest.read_text(encoding='utf-8'))['run_id'] if manifest.is_file() else os.getenv('GITHUB_RUN_ID')
            validate(args.root, expected_sha=os.getenv('GITHUB_SHA'), expected_repo=os.getenv('GITHUB_REPOSITORY'), expected_run=run_id)
        else:
            run_id = reuse(args.root, os.environ['GITHUB_REPOSITORY'], os.environ['GITHUB_SHA'], args.quality_run_id)
            with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as out:
                out.write(f'reuse=true\nquality_run_id={run_id}\n')
    except (OSError, ValueError, TypeError, KeyError, subprocess.CalledProcessError) as e:
        print(f'Quality proof rejected: {e}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
