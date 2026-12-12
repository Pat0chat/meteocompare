#!/usr/bin/env python3
"""Conservative docs-only optimization: unknown, deleted, renamed or new branch => full."""
import os
from pathlib import PurePosixPath
import re
import subprocess


def docs_only(changes):
    if not changes:
        return False
    for status, name in changes:
        p = PurePosixPath(name)
        if status not in ('A', 'M') or '..' in p.parts:
            return False
        if not (name in ('README.md', 'CHANGELOG.md') or
                (p.parts[0] in ('docs',) and p.suffix == '.md') or
                (p.parts[0] == 'badges' and p.suffix in ('.svg', '.json')) or
                bool(re.fullmatch(r'\.github/release-notes/v\d+\.\d+\.\d+\.md', name)) or
                bool(re.fullmatch(r'fastlane/metadata/android/[a-z]{2}-[A-Z]{2}/changelogs/\d+\.txt', name))):
            return False
    return True


def main():
    base, head = os.getenv('BASE_SHA', ''), os.getenv('GITHUB_SHA', '')
    light = False
    if os.getenv('FORCE_FULL', '').lower() != 'true' and os.getenv('GITHUB_EVENT_NAME') in ('push', 'pull_request') and all(re.fullmatch(r'[0-9a-f]{40}', v) and int(v, 16) for v in (base, head)):
        try:
            diff = subprocess.check_output(['git', 'diff', '--name-status', '-z', '--no-renames', base, head, '--']).decode().split('\0')
            if diff[-1] == '' and len(diff[:-1]) % 2 == 0:
                light = docs_only(list(zip(diff[:-1:2], diff[1:-1:2])))
        except (OSError, UnicodeError, subprocess.CalledProcessError):
            pass
    with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as f:
        f.write(f'full={str(not light).lower()}\n')
    print('Documentation-only (not a release proof)' if light else 'Full Quality required')


if __name__ == '__main__':
    main()
