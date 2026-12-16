#!/usr/bin/env python3
"""Summarize independent Home diagnostic jobs without treating them as release proof."""
import argparse
import json
from pathlib import Path
import re

VARIANTS = ('reference', 'compact', 'no_indicator', 'no_arc', 'fixed_width', 'legacy_arc')


def read(path):
    return path.read_text(encoding='utf-8', errors='replace') if path.is_file() else ''


def result(root):
    verdict = read(root / 'verdict.txt').splitlines()
    if not verdict:
        return 'Missing evidence'
    if (root / 'device-lost').exists() or 'ADB lost' in verdict:
        if re.search(r'raw_exit_status=11\b', read(root / 'host-samples.log') + read(root / 'host-after.log')):
            return 'ADB lost / QEMU SIGSEGV'
        return 'ADB lost'
    if 'Emulator action: skipped' in verdict:
        return 'Not run (setup/runner)'
    if 'VARIANT_NOT_CONFIRMED' in read(root / 'ui/diagnostic.log'):
        return 'Variant not confirmed'
    if 'FOREGROUND_TIMEOUT' in read(root / 'ui/diagnostic.log'):
        return 'Foreground not confirmed'
    if 'UI_DUMP_FAILED' in read(root / 'ui/diagnostic.log'):
        return 'UI snapshot unavailable'
    if 'Emulator action: success' in verdict and 'Script exit: 0' in verdict:
        return 'Passed'
    if not any(line.startswith('Script exit: ') for line in verdict):
        return 'Incomplete (boot/setup/runner)'
    return 'Failed (see logs)'


def comparison(states):
    if any(key in states for key in VARIANTS):
        if {'reference', 'legacy_arc', 'no_arc'} <= states.keys():
            if states['reference'] == 'Passed' and states['legacy_arc'] == 'ADB lost / QEMU SIGSEGV':
                return 'Software bitmap survived while the legacy arc reproduced SIGSEGV. Repeat on comparable runners; validate the official benchmarks.'
            if states['reference'] == 'Passed' and states['legacy_arc'] == 'Passed':
                return 'Both renderers survived; no reproducible legacy failure in this campaign. Validate the official benchmarks.'
        if set(VARIANTS) - states.keys() and set(states) != {'reference', 'legacy_arc', 'no_arc'}:
            return 'Incomplete ablation comparison.'
        if states['reference'] == 'Passed':
            return 'Rebuilt normal Home survived; no reproducible reference failure. Do not attribute causality to a variant.'
        if states['reference'] != 'ADB lost / QEMU SIGSEGV':
            return 'Reference did not reproduce the native crash; inspect its logs before interpreting variants.'
        survivors = [key for key in VARIANTS[1:] if states.get(key) == 'Passed']
        if survivors:
            return 'Native reference crash; surviving variants: ' + ', '.join(survivors) + '. Repeat on comparable runners before attributing causality.'
        return 'No surviving variant; inspect native versus incomplete outcomes and compare old/new APKs.'
    idle, launch = (states.get(k) for k in ('idle', 'launch'))
    inconclusive = ('Missing evidence', 'Incomplete (boot/setup/runner)', 'Not run (setup/runner)', 'Foreground not confirmed')
    if idle in inconclusive or launch in inconclusive:
        return 'Controls inconclusive: repeat the missing or unconfirmed checks before attributing causality.'
    if idle and idle != 'Passed':
        return 'Idle control failed: investigate the emulator without the application first.'
    if idle == 'Passed' and states.get('install') in inconclusive:
        return 'Installed-idle control inconclusive: inspect its setup or foreground evidence.'
    if idle == 'Passed' and states.get('install') not in (None, 'Passed'):
        return 'Installed-idle failed without a fixture launch: investigate installation/background activity and the emulator.'
    if idle == 'Passed' and states.get('detail') in inconclusive:
        return 'Detail control inconclusive: repeat before attributing the failure to Home.'
    if idle == 'Passed' and states.get('detail') not in (None, 'Passed'):
        return 'Detail control also failed: inspect shared fixture initialization, rendering and emulator evidence.'
    if idle == 'Passed' and states.get('install') == 'Passed' and states.get('detail') == 'Passed' and launch and launch != 'Passed':
        return 'Installed-idle and detail survived but Home launch failed: prioritize Home-specific rendering and old/new APK comparison.'
    if idle == 'Passed' and launch and launch != 'Passed':
        return 'Idle survived but Home launch failed without UI snapshots: compare old/new APKs and emulator versions.'
    if idle == launch == 'Passed' and states.get('static') not in (None, 'Passed'):
        return 'Controls survived; examine UiAutomation/snapshot interaction and repeat before attributing causality.'
    if idle == launch == 'Passed' and all(k not in states for k in ('static', 'scroll', 'macro')):
        return 'Both controls passed; compare static, scroll and macro next.'
    static, scroll, macro = (states.get(k) for k in ('static', 'scroll', 'macro'))
    if 'Missing evidence' in (static, scroll, macro) or None in (static, scroll, macro):
        return 'Incomplete comparison; inspect the available evidence.'
    if static == scroll == macro == 'Passed':
        return 'All three scenarios passed on this campaign.'
    if static == scroll == 'Passed' and macro != 'Passed':
        return 'Investigate Macrobenchmark, Perfetto, compilation/setup and emulator interaction.'
    if static == 'Passed' and scroll != 'Passed':
        return 'Investigate scrolling, card rendering, accessibility and gesture behavior.'
    if static != 'Passed':
        return 'Inspect static launch/render and emulator evidence before attributing the failure.'
    return 'Inspect all three logs; outcomes alone do not identify a root cause.'


def summarize(root, matrix, run_id, attempt):
    states = {}
    print('## Home diagnostic comparison (not performance certification)\n')
    print('| Home | Scenario | Result | Completed diagnostic iterations | Host kernel |')
    print('|---|---|---|---:|---|')
    for item in matrix['include']:
        group, scenario = item['group'], item['scenario']
        if group not in ('home25', 'home50') or scenario not in ('idle', 'install', 'launch', 'detail', 'static', 'scroll', 'macro', *VARIANTS):
            raise ValueError('Unexpected diagnostic matrix')
        # download-artifact uses named folders for multiple matches. One match
        # may be extracted flat (e.g. a manually selected single scenario).
        path = root / f'home-diagnostic-{run_id}-{attempt}-{group}-{scenario}'
        if len(matrix['include']) == 1 and (root / 'verdict.txt').is_file():
            path = root
        state = result(path)
        states.setdefault(group, {})[scenario] = state
        iterations = len(re.findall(r'^.* ITERATION \d+ OK$', read(path / 'ui/diagnostic.log'), re.M))
        match = re.search(r'^Linux \S+ (\S+)', read(path / 'environment.log'), re.M)
        kernel = match.group(1) if match else 'Unknown'
        print(f'| {group} | {scenario} | {state} | {iterations}/8 | {kernel} |' if scenario != 'macro'
              else f'| {group} | {scenario} | {state} | See native metrics/traces | {kernel} |')
    print()
    for group, group_states in states.items():
        print(f'- **{group}**: {comparison(group_states)}')
    print('\nIndependent runners and approximate ADB gestures do not establish causality. '
          'Check APK provenance and logs before comparing. No result here replaces the official performance workflow.')
    return 0 if all(value == 'Passed' for group in states.values() for value in group.values()) and states else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('root', type=Path)
    parser.add_argument('--matrix', required=True)
    parser.add_argument('--run-id', required=True)
    parser.add_argument('--attempt', required=True)
    args = parser.parse_args()
    return summarize(args.root, json.loads(args.matrix), args.run_id, args.attempt)


if __name__ == '__main__':
    raise SystemExit(main())
