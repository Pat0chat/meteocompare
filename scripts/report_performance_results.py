#!/usr/bin/env python3
"""Validate Macrobenchmark journeys and publish diagnostic metrics.

No latency threshold: shared CI emulators are not representative physical devices.
"""

import argparse
import json
import math
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

try:
    from scripts.performance_environment import metadata, comparison_note, describe
except ModuleNotFoundError:  # direct script invocation
    from performance_environment import metadata, comparison_note, describe

CLASS = 'com.meteocompare.benchmark.AppMacrobenchmark'
METHODS = ('startupAndHomeScroll_withBaselineProfile', 'startupAndHomeScroll_withoutCompilation')
FIXTURE_CLASS = 'com.meteocompare.benchmark.FixtureMacrobenchmark'
FIXTURE_METHODS = ('populatedHomeScroll', 'openCityDetail', 'switchHourlyDaily', 'navigateTenDays',
                   'heterogeneousHome25', 'heterogeneousHome50', 'switchHourlyDailyWithEvents',
                   'navigateTenDaysWithEvents', 'switchChronoAndRanges', 'realDetailSwitchRange', 'openHistoricalDay')
ITERATIONS = 8
DETAIL_METHOD = 'openCityDetail'
DETAIL_DURATION = 'mcDetailOpenToDrawSumMs'
DETAIL_COUNT = 'mcDetailOpenToDrawCount'
ALL_METHODS = {**{method: CLASS for method in METHODS}, **{method: FIXTURE_CLASS for method in FIXTURE_METHODS}}


def number(value):
    return type(value) in (float, int) and math.isfinite(value)


def cell(value):
    return str(value).replace('|', '\\|').replace('\n', ' ').replace('\r', ' ')


def collect(results, outputs, snapshot=None, methods=None):
    errors = []
    expected = ALL_METHODS if methods is None else {m: ALL_METHODS[m] for m in methods}
    cases = {method: [] for method in expected}
    for path in sorted(results.rglob('*.xml')):
        try:
            root = ET.parse(path).getroot()
            for case in root.iter('testcase'):
                method = case.get('name')
                if method in cases and case.get('classname') == ALL_METHODS[method]:
                    cases[method].append(not any(child.tag in ('failure', 'error', 'skipped') for child in case))
                elif methods is not None:
                    errors.append(f'Unexpected JUnit test {case.get("classname")}#{method}')
        except (OSError, ET.ParseError) as exc:
            errors.append(f'Invalid JUnit XML {path}: {exc}')
    for method, statuses in cases.items():
        if statuses != [True]:
            errors.append(f'{method}: expected exactly one successful JUnit test, got {statuses}')

    records = {method: [] for method in expected}
    for path in sorted(outputs.rglob('*benchmarkData.json')):
        try:
            data = json.loads(path.read_text(encoding='utf-8'))
            benchmarks = data['benchmarks']
            if not isinstance(benchmarks, list):
                raise ValueError('benchmarks must be a list')
            for benchmark in benchmarks:
                if not isinstance(benchmark, dict):
                    raise ValueError('benchmark must be an object')
                method = benchmark.get('name')
                if method in records and benchmark.get('className') == ALL_METHODS[method]:
                    records[method].append(benchmark)
                elif methods is not None:
                    errors.append(f'Unexpected benchmark {benchmark.get("className")}#{method}')
        except (OSError, ValueError, KeyError, TypeError) as exc:
            errors.append(f'Invalid benchmark JSON {path}: {exc}')

    rows = []
    if snapshot is not None:
        snapshot["schema"] = "meteocompare-macro-perf-v1"
        snapshot["metrics"] = {}
    for method, entries in records.items():
        if len(entries) != 1:
            errors.append(f'{method}: expected exactly one measurement, got {len(entries)}')
            continue
        entry = entries[0]
        if entry.get('repeatIterations') != ITERATIONS:
            errors.append(f'{method}: expected {ITERATIONS} measured iterations')
        metrics = entry.get('metrics', {})
        sampled = entry.get('sampledMetrics', {})
        if not isinstance(metrics, dict) or not isinstance(sampled, dict):
            errors.append(f'{method}: invalid metrics')
            continue
        startup = metrics.get('timeToInitialDisplayMs')
        if method in METHODS and (not isinstance(startup, dict) or not number(startup.get('median')) or startup['median'] <= 0):
            errors.append(f'{method}: missing/invalid initial-display timing')
        if method == DETAIL_METHOD:
            # Mode.Sum emits a duration and count for every iteration. Reject a
            # missing/zero slice, duplicate transitions, or a partial series.
            for name in (DETAIL_DURATION, DETAIL_COUNT):
                metric = metrics.get(name)
                runs = metric.get('runs') if isinstance(metric, dict) else None
                median = metric.get('median') if isinstance(metric, dict) else None
                valid_value = (lambda value: number(value) and value == 1) if name == DETAIL_COUNT else (lambda value: number(value) and value > 0)
                if (not isinstance(runs, list) or len(runs) != ITERATIONS
                        or not all(valid_value(value) for value in runs) or not valid_value(median)):
                    errors.append(f'{method}: missing/invalid {name} (expected {ITERATIONS} valid runs)')
        elif method in FIXTURE_METHODS:
            frame = sampled.get('frameDurationCpuMs', metrics.get('frameDurationCpuMs', {}))
            if not isinstance(frame, dict) or not any(number(frame.get(key)) and frame[key] > 0
                                                      for key in ('P50', 'median', 'P90', 'P95', 'P99')):
                errors.append(f'{method}: missing/invalid frame timing')
        for name, metric in sorted({**metrics, **sampled}.items()):
            if not isinstance(metric, dict):
                continue
            values = ', '.join(f'{key}: {value:.3f}' for key, value in metric.items()
                               if number(value))
            if values:
                rows.append((method, name, values))
                if snapshot is not None:
                    for key, value in metric.items():
                        if number(value):
                            snapshot['metrics'][f'{method}/{name}/{key}'] = value
    return rows, errors


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--results', type=Path, default=Path('benchmark/build/outputs/androidTest-results/connected'))
    parser.add_argument('--outputs', type=Path, default=Path('benchmark/build/outputs/connected_android_test_additional_output'))
    parser.add_argument('--summary', type=Path)
    parser.add_argument('--output', type=Path)
    parser.add_argument('--json-output', type=Path)
    parser.add_argument('--baseline', type=Path)
    parser.add_argument('--shard-metadata', type=Path)
    parser.add_argument('--environment', type=Path, default=Path('performance-environment.log'))
    args = parser.parse_args(argv)
    snapshot = {}
    rows, errors = collect(args.results, args.outputs, snapshot)
    comparison = []
    snapshot["metadata"] = metadata(args.environment, args.outputs)
    if args.shard_metadata:
        snapshot['metadata'] = json.loads(args.shard_metadata.read_text(encoding='utf-8'))
    if args.json_output:
        args.json_output.unlink(missing_ok=True)
    if not errors and args.json_output:
        args.json_output.write_text(json.dumps(snapshot, indent=2, allow_nan=False) + '\n', encoding='utf-8')
    if not errors and args.baseline:
        try:
            baseline = json.loads(args.baseline.read_text(encoding='utf-8'))
            if baseline.get('schema') != snapshot['schema'] or not isinstance(baseline.get('metrics'), dict):
                raise ValueError('incompatible baseline schema')
            for key, value in sorted(snapshot['metrics'].items()):
                if key not in baseline['metrics']:
                    continue
                old = baseline['metrics'][key]
                if not number(old):
                    raise ValueError(f'invalid baseline metric {key}')
                if key.endswith(('/median', '/P50', '/P90', '/P95', '/P99')):
                    comparison.append((key, old, value, value - old))
            if not comparison:
                raise ValueError('no comparable metrics')
        except (OSError, ValueError, TypeError, KeyError) as exc:
            errors.append(f'Baseline comparison: {exc}')
    lines = ['## Android Macrobenchmark — émulateur', '',
             'Mesures indicatives, sans seuil de latence bloquant.',
             'Les six parcours historiques sont conservés. Les nouveaux scénarios couvrent les cartes hétérogènes (25/50), les événements, les deux dispositions et le vrai détail sur fixture hors ligne.',
             'Ouverture du détail : durée du clic traité par l’application au premier dessin Compose (pas une durée de frame ni une présentation GPU).', '',
             f'Validation de l’exécution : **{"ÉCHEC" if errors else "OK"}**', '',
             '| Scénario | Métrique | Statistiques (unité dans le nom) |', '|---|---|---|']
    lines.extend('| ' + ' | '.join(map(cell, row)) + ' |' for row in rows)
    lines.extend([''] + describe(snapshot['metadata']))
    if comparison:
        lines.extend(['', comparison_note(snapshot['metadata'], baseline.get('metadata')), ''])
        lines.extend(['', '### Comparaison indicative avec un run précédent (même environnement recommandé)', '', '| Métrique | Avant | Après | Delta |', '|---|---:|---:|---:|'])
        lines.extend(f'| {cell(key)} | {old:.3f} | {new:.3f} | {delta:+.3f} |' for key, old, new, delta in comparison)
    if args.baseline and not errors:
        new_methods = sorted({key.split('/')[0] for key in snapshot['metrics'] if key not in baseline['metrics']})
        if new_methods:
            lines.extend(['', 'Scénarios avec des métriques sans référence antérieure : ' + ', '.join(new_methods)])
    if errors:
        lines.extend(['', '### Anomalies de validation', ''] + [f'- {cell(error)}' for error in errors])
    lines.extend(['', 'Les JSON bruts, traces Perfetto et rapports JUnit sont conservés dans l’artefact.', ''])
    text = '\n'.join(lines)
    print(text)
    if args.output:
        args.output.write_text(text, encoding='utf-8')
    if args.summary:
        with args.summary.open('a', encoding='utf-8') as dest:
            dest.write(text + '\n')
    return int(bool(errors))


if __name__ == '__main__':
    sys.exit(main())
