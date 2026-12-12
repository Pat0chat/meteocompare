#!/usr/bin/env python3
"""Runner elapsed time (not GitHub billing) and raw artifact traceability."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import subprocess


def duration(jobs):
    records = []
    for job in jobs:
        if job.get('status') != 'completed' or not job.get('started_at') or not job.get('completed_at') or job.get('conclusion') == 'skipped':
            continue
        start, end = (datetime.fromisoformat(job[k].replace('Z', '+00:00')) for k in ('started_at', 'completed_at'))
        seconds = (end - start).total_seconds()
        if seconds < 0:
            raise ValueError('Invalid job timestamps')
        records.append({'name': job['name'], 'conclusion': job.get('conclusion'), 'seconds': seconds, 'id': job['id']})
    return {'completed_jobs': records, 'runner_minutes': round(sum(r['seconds'] for r in records) / 60, 2)}


def artifact_index(root, run_id):
    entries = []
    for group in sorted(root.iterdir()) if root.is_dir() else []:
        if not group.is_dir():
            continue
        producer = group / 'producer-attempt'
        attempt = producer.read_text(encoding='utf-8').strip() if producer.is_file() else ''
        if not attempt.isdigit():
            continue
        traces = []
        for p in sorted(group.rglob('*.perfetto-trace')):
            with p.open('rb') as f:
                traces.append({'path': p.relative_to(group).as_posix(), 'sha256': hashlib.file_digest(f, 'sha256').hexdigest()})
        entries.append({'artifact': f'perf-ci-{run_id}-{attempt}-{group.name}', 'traces': traces})
    return {'run_id': run_id, 'raw_group_artifacts': entries}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    sub = p.add_subparsers(dest='mode', required=True)
    index = sub.add_parser('artifact-index'); index.add_argument('root', type=Path)
    minutes = sub.add_parser('minutes'); minutes.add_argument('--summary', type=Path, required=True); minutes.add_argument('--output', type=Path, required=True)
    a = p.parse_args()
    run = os.environ['GITHUB_RUN_ID']
    if a.mode == 'artifact-index':
        print(json.dumps(artifact_index(a.root, run), indent=2)); return
    repo = os.environ['GITHUB_REPOSITORY']
    pages = json.loads(subprocess.check_output(['gh', 'api', f'repos/{repo}/actions/runs/{run}/jobs?filter=all&per_page=100', '--paginate', '--slurp'], text=True))
    # API can return repeated records across pages; use the immutable job ID.
    jobs = {j['id']: j for page in pages for j in page['jobs']}
    data = duration(jobs.values())
    now = datetime.now(timezone.utc)
    running = []
    for job in jobs.values():
        if job.get('status') == 'in_progress' and job.get('started_at'):
            start = datetime.fromisoformat(job['started_at'].replace('Z', '+00:00'))
            running.append({'name': job['name'], 'id': job['id'], 'seconds': max(0, (now - start).total_seconds())})
    data['in_progress_jobs'] = running
    data['elapsed_in_progress_minutes'] = round(sum(j['seconds'] for j in running) / 60, 2)
    data['total_observed_minutes'] = round(data['runner_minutes'] + data['elapsed_in_progress_minutes'], 2)
    a.output.write_text(json.dumps(data, indent=2)+'\n', encoding='utf-8')
    with a.summary.open('a', encoding='utf-8') as f:
        f.write('\n## Utilisation des runners (jobs terminés)\n\n| Job | Minutes | Résultat |\n|---|---:|---|\n')
        for row in data['completed_jobs']:
            f.write(f"| {row['name'].replace('|', '/')} | {row['seconds']/60:.2f} | {row['conclusion']} |\n")
        f.write(f"\nJobs terminés : **{data['runner_minutes']:.2f} min**. En cours : {data['elapsed_in_progress_minutes']:.2f} min écoulées. Total provisoire : **{data['total_observed_minutes']:.2f} min**. Temps cumulé, pas facturation.\n")


if __name__ == '__main__':
    main()
