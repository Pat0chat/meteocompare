#!/usr/bin/env python3
"""Build/verify immutable CI bundles. API provenance is checked separately by the caller."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import sys

KINDS = ('quality-apks', 'benchmark-apks', 'quality-proof')
APK_FILES = {'quality-apks': {'app.apk', 'test.apk'},
             'benchmark-apks': {'app.apk', 'test.apk', 'baseline-prof.txt'}}


def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def inventory(root):
    if not root.is_dir():
        raise ValueError('Missing artifact directory')
    result = {}
    for p in sorted(root.rglob('*')):
        if p.is_symlink():
            raise ValueError('Symlink in artifact')
        if p.is_file() and p != root / 'manifest.json':
            result[p.relative_to(root).as_posix()] = digest(p)
    if not result:
        raise ValueError('Empty artifact')
    return result


def identity(kind, repo, sha, run_id):
    if kind not in KINDS or not re.fullmatch(r'[0-9a-f]{40}', sha) or not re.fullmatch(r'[1-9][0-9]*', str(run_id)):
        raise ValueError('Invalid CI identity')
    return {'schema': 1, 'kind': kind, 'repository': repo.lower(), 'sha': sha, 'run_id': str(run_id)}


def seal(root, kind, repo, sha, run_id):
    meta = identity(kind, repo, sha, run_id)
    meta['files'] = inventory(root)
    if kind in APK_FILES and set(meta['files']) != APK_FILES[kind]:
        raise ValueError('Unexpected APK payload')
    (root / 'manifest.json').write_text(json.dumps(meta, indent=2) + '\n', encoding='utf-8')
    return meta


def verify(root, kind, repo, sha, run_id):
    if (root / 'manifest.json').is_symlink():
        raise ValueError('Symlink manifest')
    meta = json.loads((root / 'manifest.json').read_text(encoding='utf-8'))
    expected = identity(kind, repo, sha, run_id)
    if any(meta.get(k) != v for k, v in expected.items()):
        raise ValueError('Artifact provenance mismatch')
    actual = inventory(root)
    if actual != meta.get('files') or (kind in APK_FILES and set(actual) != APK_FILES[kind]):
        raise ValueError('Artifact file inventory/hash mismatch')
    return meta


def select(downloads, dest, kind, repo, sha, run_id):
    # Re-run failed jobs may use an earlier successful producer of this same run.
    pattern = re.compile(re.escape(f'{kind}-{run_id}-') + r'([1-9][0-9]*)$')
    candidates = [(int(m.group(1)), p) for p in downloads.iterdir() if p.is_dir() and (m := pattern.fullmatch(p.name))]
    # download-artifact extracts a single match directly into the requested path,
    # even with a pattern and merge-multiple=false. Multiple matches are named.
    flat_manifest = downloads / 'manifest.json'
    if flat_manifest.exists() or flat_manifest.is_symlink():
        if candidates:
            raise ValueError('Ambiguous artifact layout: flat and named bundles')
        source = downloads
    elif candidates:
        _, source = max(candidates)
    else:
        raise ValueError(f'No matching {kind} artifact for run {run_id} in {downloads}')
    if source.is_symlink():
        raise ValueError('Symlink artifact directory')
    verify(source, kind, repo, sha, run_id)
    if dest.exists():
        shutil.rmtree(dest)
    shutil.copytree(source, dest)
    return verify(dest, kind, repo, sha, run_id)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=('seal', 'verify', 'select'))
    parser.add_argument('kind', choices=KINDS)
    parser.add_argument('root', type=Path)
    parser.add_argument('--dest', type=Path)
    parser.add_argument('--repo', default=os.getenv('GITHUB_REPOSITORY', ''))
    parser.add_argument('--sha', default=os.getenv('GITHUB_SHA', ''))
    parser.add_argument('--run-id', default=os.getenv('GITHUB_RUN_ID', ''))
    args = parser.parse_args()
    try:
        if args.action == 'select':
            if args.dest is None:
                raise ValueError('Missing destination')
            select(args.root, args.dest, args.kind, args.repo, args.sha, args.run_id)
        else:
            (seal if args.action == 'seal' else verify)(args.root, args.kind, args.repo, args.sha, args.run_id)
    except (OSError, ValueError, TypeError, KeyError) as e:
        print(f'Artifact rejected: {e}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
