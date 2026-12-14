#!/usr/bin/env python3
"""Strict attempt selection for independent Android performance shards.

Retries are infrastructure recovery, never a way to select the fastest sample.
All reports of an unsuccessful attempt are retained, but never pooled with a retry.
"""
import argparse
import json
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET

try:
    from scripts import report_performance_results as report
    from scripts.performance_environment import metadata
    from scripts.require_successful_quality import gh_json
except ModuleNotFoundError:
    import report_performance_results as report
    from performance_environment import metadata
    from require_successful_quality import gh_json

MAX_ATTEMPTS = 3
ATTEMPTS = tuple(range(1, MAX_ATTEMPTS + 1))

GROUPS = {
    'startup': report.METHODS,
    'history': ('openHistoricalDay',),
    'home25': ('heterogeneousHome25',),
    'home50': ('heterogeneousHome50',),
    'detail': ('populatedHomeScroll', 'openCityDetail', 'switchHourlyDaily', 'navigateTenDays'),
    'events': ('switchHourlyDailyWithEvents', 'navigateTenDaysWithEvents', 'switchChronoAndRanges', 'realDetailSwitchRange'),
}
assert sorted(m for ms in GROUPS.values() for m in ms) == sorted(report.ALL_METHODS)
PROFILE_CLASS = 'com.meteocompare.baselineprofile.BaselineProfileGenerator'
PROFILE_METHODS = ('startup', 'homeScrolling')
TRANSPORT = re.compile(r'(?:adb:\s*(?:error:\s*)?(?:device offline|device not found|no devices/emulators found|closed)|device offline|device [\'\"]?emulator-\d+[\'\"]? not found|adb[^\n]*transport error|emulator process (?:has )?(?:exited|terminated))', re.I)
# An explicit application crash must never be treated as an infrastructure retry.
APP_FAILURE = re.compile(r'FATAL EXCEPTION|INSTRUMENTATION_RESULT: shortMsg=(?!.*(?:device offline|transport))|Process crashed\.|ANR in com\.meteocompare\.|OutOfMemoryError|AssertionError|(?:^|\n)\s*java\.lang\.(?:IllegalStateException|RuntimeException)', re.I)


def text(path):
    return path.read_text(encoding='utf-8', errors='replace') if path.is_file() else ''


def junit_cases(root):
    cases = []
    for path in sorted(root.rglob('*.xml')):
        cases.extend(ET.parse(path).getroot().iter('testcase'))
    return cases


def verify(group, attempt):
    if group == 'profile':
        expected = sorted((PROFILE_CLASS, m) for m in PROFILE_METHODS)
        try:
            cases = junit_cases(attempt / 'results')
        except (OSError, ET.ParseError) as exc:
            return [f'Invalid profile JUnit: {exc}']
        actual = sorted((c.get('classname', ''), c.get('name', '')) for c in cases
                        if not any(ch.tag in ('failure', 'error', 'skipped') for ch in c))
        errors = [] if actual == expected and len(cases) == len(expected) else ['Expected both successful Baseline Profile tests exactly once']
        if not (attempt / 'profile/baseline-prof.txt').is_file() or not text(attempt / 'profile/baseline-prof.txt').strip():
            errors.append('Missing generated Baseline Profile')
        return errors
    errors = report.collect(attempt / 'results', attempt / 'outputs', methods=GROUPS[group])[1]
    for method in GROUPS[group]:
        pattern = re.compile(r'^' + re.escape(report.ALL_METHODS[method].rsplit('.', 1)[-1] + '_' + method) + r'_iter(\d+)_.*\.perfetto-trace$')
        indices = []
        for path in (attempt / 'outputs').rglob('*.perfetto-trace'):
            match = pattern.fullmatch(path.name)
            if match and path.stat().st_size > 0:
                indices.append(int(match.group(1)))
        if sorted(indices) != list(range(report.ITERATIONS)):
            errors.append(f'{method}: expected 8 distinct nonempty Perfetto traces, got {sorted(indices)}')
    return errors


def classify(group, attempt, outcome):
    errors = verify(group, attempt)
    if outcome == 'success' and (attempt / 'entered').is_file() and text(attempt / 'completed').strip() == '0' and not (attempt / 'device-lost').exists() and not errors:
        return {'status': 'success', 'reason': 'Complete validated execution', 'errors': []}
    # Missing proof is never a success, even if Gradle/emulator action returned zero.
    if outcome != 'failure':
        return {'status': 'failed', 'reason': f'Action outcome {outcome}; incomplete or invalid proof', 'errors': errors}
    if not (attempt / 'entered').exists():
        # Emulator action failed before launching the script: no app test was run.
        return {'status': 'retryable', 'reason': 'Emulator setup/boot failed before test script', 'errors': errors}
    try:
        for c in junit_cases(attempt / 'results'):
            for ch in c:
                if ch.tag in ('failure', 'error', 'skipped'):
                    detail = ' '.join([ch.get('message', ''), ch.get('type', ''), ''.join(ch.itertext())]).strip()
                    if ch.tag == 'skipped' or (detail and not (TRANSPORT.fullmatch(detail) and not APP_FAILURE.search(detail))):
                        return {'status': 'failed', 'reason': 'Explicit JUnit failure/skip; no automatic retry', 'errors': errors}
    except (OSError, ET.ParseError):
        return {'status': 'failed', 'reason': 'Unreadable JUnit; cannot exclude an application failure', 'errors': errors}
    logs = '\n'.join(text(attempt / f) for f in ('run.log', 'adb-before.log', 'adb-after.log'))
    crash = text(attempt / 'crash.log')
    # A terminal test failure in the raw protocol is conclusive even if XML is incomplete.
    if re.search(r'^INSTRUMENTATION_STATUS_CODE: -(?:1|2|3|4)\s*$', logs, re.M):
        return {'status': 'failed', 'reason': 'Explicit instrumentation failure/skip; no automatic retry', 'errors': errors}
    if APP_FAILURE.search(logs) or APP_FAILURE.search(crash) or re.search(
            r'^e: |Compilation error|Could not resolve all|Execution failed for task .*:(?:compile|package|minify|assemble)', logs, re.M):
        return {'status': 'failed', 'reason': 'Crash/assertion/OOM signature; no automatic retry', 'errors': errors}
    if TRANSPORT.search(logs) or text(attempt / 'device-lost').strip() == '1':
        return {'status': 'retryable', 'reason': 'ADB transport/availability failure without explicit test failure', 'errors': errors}
    return {'status': 'failed', 'reason': 'No proven infrastructure incident; no automatic retry', 'errors': errors}


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2, allow_nan=False) + '\n', encoding='utf-8')


def adjudicate(group, root, attempt_number, outcome):
    attempt = root / f'attempt-{attempt_number}'
    attempt.mkdir(parents=True, exist_ok=True)
    result = classify(group, attempt, outcome)
    write_json(attempt / 'verdict.json', result)
    print(f'{group} attempt {attempt_number}: {result["status"]} — {result["reason"]}')
    return result


def validated_attempt(group, root):
    """The first complete success, reached only through retryable incidents."""
    for number in ATTEMPTS:
        attempt = root / f'attempt-{number}'
        verdict = json.loads((attempt / 'verdict.json').read_text(encoding='utf-8'))
        if verdict['status'] == 'retryable':
            # Recheck the raw incident as well as the recorded classification.
            if classify(group, attempt, 'failure')['status'] != 'retryable':
                return None
            continue
        if verdict['status'] == 'success' and classify(group, attempt, 'success')['status'] == 'success':
            return number
        return None
    return None


def select(group, root):
    (root / 'selected.json').unlink(missing_ok=True)
    try:
        chosen = validated_attempt(group, root)
    except (OSError, ValueError, TypeError, KeyError):
        chosen = None
    if chosen is None:
        print(f'{group}: no validated attempt', file=sys.stderr)
        return 1
    write_json(root / 'selected.json', {'group': group, 'attempt': chosen})
    return 0


def aggregate(incoming, dest, expected_sha=None, expected_repo=None, expected_run=None):
    """Copy only the selected evidence into the strict global gate; retain all raw attempts."""
    errors = []
    shard_meta = {}
    profile_digest = None
    shared_apk_identity = None
    for sub in ('results', 'outputs'):
        shutil.rmtree(dest / sub, ignore_errors=True)
    lines = ['## Exécution par groupe', '',
             '| Groupe | ' + ' | '.join(f'Tentative {n}' for n in ATTEMPTS) + ' | Retenue |',
             '|' + '---|' * (len(ATTEMPTS) + 2)]
    for group in ('profile', *GROUPS):
        root = incoming / group
        statuses = []
        for n in ATTEMPTS:
            p = root / f'attempt-{n}/verdict.json'
            if p.is_file():
                try:
                    v = json.loads(p.read_text(encoding='utf-8'))
                    statuses.append(report.cell(v['status'] + ': ' + v['reason']))
                except (OSError, ValueError, TypeError, KeyError):
                    statuses.append('Invalide')
            else:
                statuses.append('Absente')
        selected = root / 'selected.json'
        chosen = None
        try:
            if selected.is_file():
                entry = json.loads(selected.read_text(encoding='utf-8'))
                n = entry.get('attempt')
                if entry.get('group') == group and type(n) is int and n in ATTEMPTS:
                    # Revalidate selection policy as well as raw evidence.
                    attempt = root / f'attempt-{n}'
                    if validated_attempt(group, root) == n:
                        if expected_sha and metadata(attempt / 'environment.log')['host'].get('commit') != expected_sha:
                            raise ValueError('Commit SHA does not match the workflow')
                        chosen = n
                        if group == 'profile':
                            profile_digest = hashlib.sha256((attempt / 'profile/baseline-prof.txt').read_bytes()).hexdigest()
                        elif profile_digest is None or text(attempt / 'profile-sha256').strip() != profile_digest:
                            chosen = None
                            errors.append(f'{group}: missing or mismatched Baseline Profile hash')
                        if group != 'profile' and chosen is not None:
                            manifest_path = attempt / 'apk-manifest.json'
                            if expected_sha:
                                manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
                                files = manifest.get('files', {})
                                if manifest.get('schema') != 1 or manifest.get('kind') != 'benchmark-apks' or manifest.get('sha') != expected_sha or set(files) != {'app.apk', 'test.apk', 'baseline-prof.txt'} or files.get('baseline-prof.txt') != profile_digest or any(not re.fullmatch(r'[0-9a-f]{64}', value) for value in files.values()):
                                    raise ValueError('Invalid shared APK provenance')
                                if expected_repo and manifest.get('repository') != expected_repo.lower():
                                    raise ValueError('Shared APK repository mismatch')
                                if expected_run and manifest.get('run_id') != str(expected_run):
                                    raise ValueError('Shared APK workflow run mismatch')
                                if shared_apk_identity is None:
                                    shared_apk_identity = manifest
                                elif shared_apk_identity != manifest:
                                    raise ValueError('APK hashes differ between macrobenchmark groups')
                            for sub, pattern in [('results', '*.xml'), ('outputs', '*benchmarkData.json')]:
                                for source in (attempt / sub).rglob(pattern):
                                    target = dest / sub / group / source.relative_to(attempt / sub)
                                    target.parent.mkdir(parents=True, exist_ok=True)
                                    shutil.copy2(source, target)
                            shard_meta[group] = metadata(attempt / 'environment.log', attempt / 'outputs')
                            shard_meta[group]['methods'] = list(GROUPS[group])
                            shard_meta[group]['attempt'] = n
                            shard_meta[group]['profile_sha256'] = profile_digest
                            shard_meta[group]['producer_attempt'] = text(root / 'producer-attempt').strip() or 'unknown'
        except (OSError, ValueError, TypeError, KeyError, AttributeError) as exc:
            chosen = None
            errors.append(f'{group}: invalid selected evidence: {exc}')
            # Never keep partial copies from an invalid group.
            for sub in ('results', 'outputs'):
                shutil.rmtree(dest / sub / group, ignore_errors=True)
            shard_meta.pop(group, None)
        if chosen is None:
            errors.append(f'{group}: no validated attempt')
        lines.append(f'| {group} | ' + ' | '.join(statuses) + f' | {chosen or "—"} |')
    lines += ['', 'Les mesures brutes de toutes les tentatives, y compris les résultats individuels incomplets, sont conservées dans les artefacts. Seules les tentatives validées alimentent les métriques officielles.', '']
    dest.mkdir(parents=True, exist_ok=True)
    (dest / 'shards-report.md').write_text('\n'.join(lines + [f'- {e}' for e in errors]) + '\n', encoding='utf-8')
    write_json(dest / 'metadata.json', {'host': {}, 'shards': shard_meta})
    return int(bool(errors))


def download_evidence(downloads, repo, run_id, *, profile_only=False, api=gh_json, runner=subprocess.run):
    """Download each newest named group into its own directory, even for one match.

    Resolve names from this run only. Never fall back to an older artifact when
    the newest is expired or cannot be downloaded. Keep available partial evidence
    from other groups so a failed campaign can still be diagnosed.
    """
    if not re.fullmatch(r'[1-9][0-9]*', run_id):
        raise ValueError('Invalid workflow run ID')
    if not re.fullmatch(r'[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+', repo):
        raise ValueError('Invalid repository')
    downloads.mkdir(parents=True, exist_ok=True)
    if any(downloads.iterdir()):
        raise ValueError('Evidence download directory must be empty')
    groups = ('profile',) if profile_only else ('jvm', 'profile', *GROUPS)
    pattern = re.compile(r'perf-ci-' + re.escape(run_id) + r'-([1-9][0-9]*)-(' + '|'.join(groups) + r')')
    pages = api(f'repos/{repo}/actions/runs/{run_id}/artifacts?per_page=100', paginate=True)
    latest = {}
    seen = set()
    for page in pages:
        for artifact in page['artifacts']:
            name = artifact['name']
            match = pattern.fullmatch(name)
            if not match:
                continue
            if name in seen:
                raise ValueError(f'Duplicate artifact name: {name}')
            seen.add(name)
            attempt, group = int(match.group(1)), match.group(2)
            if group not in latest or attempt > latest[group][0]:
                latest[group] = (attempt, artifact)
    errors = []
    for group in groups:
        if group not in latest:
            errors.append(f'{group}: no artifact in run {run_id}')
            continue
        artifact = latest[group][1]
        name = artifact['name']
        staging = downloads / ('.' + name + '.partial')
        try:
            if artifact.get('expired') is not False:
                raise ValueError('Newest artifact is expired or expiration unknown')
            staging.mkdir()
            runner(['gh', 'run', 'download', run_id, '--repo', repo, '--name', name, '--dir', str(staging)], check=True)
            if not any(p.is_file() for p in staging.rglob('*')):
                raise ValueError('Downloaded artifact is empty')
            staging.rename(downloads / name)
        except (OSError, ValueError, subprocess.CalledProcessError) as exc:
            errors.append(f'{name}: {exc}')
        finally:
            shutil.rmtree(staging, ignore_errors=True)
    for error in errors:
        print(error, file=sys.stderr)
    return int(bool(errors))


def organize(downloads, dest, run_id):
    """Use the newest artifact of each producer within the same workflow run.

    GitHub's Re-run failed jobs keeps successful producer jobs from earlier attempts.
    Never use a previous workflow run or combine fragments of different attempts.
    The workflow separately requires all producer job results to be successful.
    """
    dest.mkdir(parents=True, exist_ok=True)
    for group in ('jvm', 'profile', *GROUPS):
        candidates = []
        for path in downloads.glob(f'perf-ci-{run_id}-*-{group}'):
            match = re.fullmatch(r'perf-ci-' + re.escape(run_id) + r'-(\d+)-' + re.escape(group), path.name)
            if match and path.is_dir():
                candidates.append((int(match.group(1)), path))
        if candidates:
            number, source = max(candidates)
            target = dest / group
            if target.exists():
                raise ValueError(f'Unexpected pre-existing artifact destination {target}')
            shutil.move(str(source), target)
            (target / 'producer-attempt').write_text(str(number) + '\n', encoding='utf-8')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    p = sub.add_parser('filter'); p.add_argument('group', choices=GROUPS)
    p = sub.add_parser('adjudicate'); p.add_argument('group', choices=('profile', *GROUPS)); p.add_argument('root', type=Path); p.add_argument('attempt', type=int, choices=ATTEMPTS); p.add_argument('outcome'); p.add_argument('--github-output', type=Path)
    p = sub.add_parser('select'); p.add_argument('group', choices=('profile', *GROUPS)); p.add_argument('root', type=Path)
    p = sub.add_parser('download'); p.add_argument('downloads', type=Path); p.add_argument('--profile-only', action='store_true')
    p = sub.add_parser('organize'); p.add_argument('downloads', type=Path); p.add_argument('dest', type=Path); p.add_argument('run_id')
    p = sub.add_parser('aggregate'); p.add_argument('incoming', type=Path); p.add_argument('dest', type=Path); p.add_argument('--sha')
    a = parser.parse_args()
    if a.command == 'filter':
        print(','.join(f'{report.ALL_METHODS[m]}#{m}' for m in GROUPS[a.group])); return 0
    if a.command == 'adjudicate':
        v = adjudicate(a.group, a.root, a.attempt, a.outcome)
        if a.github_output:
            with a.github_output.open('a') as f:
                f.write(f'retry={str(v["status"] == "retryable" and a.attempt < MAX_ATTEMPTS).lower()}\n')
        return 0
    if a.command == 'select':
        return select(a.group, a.root)
    if a.command == 'download':
        try:
            return download_evidence(a.downloads, os.environ['GITHUB_REPOSITORY'], os.environ['GITHUB_RUN_ID'], profile_only=a.profile_only)
        except (OSError, ValueError, KeyError, TypeError, subprocess.CalledProcessError) as exc:
            print(f'Evidence download rejected: {exc}', file=sys.stderr); return 1
    if a.command == 'organize':
        organize(a.downloads, a.dest, a.run_id); return 0
    return aggregate(a.incoming, a.dest, a.sha, os.getenv('GITHUB_REPOSITORY'), os.getenv('GITHUB_RUN_ID'))


if __name__ == '__main__':
    sys.exit(main())
