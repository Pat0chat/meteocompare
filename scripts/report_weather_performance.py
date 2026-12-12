#!/usr/bin/env python3
"""Require all opt-in JVM measurements; compare medians with an optional previous run."""
import argparse
import json
import math
from pathlib import Path
import re
import statistics
import sys
import xml.etree.ElementTree as ET

try:
    from scripts.performance_environment import metadata, comparison_note, describe
except ModuleNotFoundError:  # direct script invocation
    from performance_environment import metadata, comparison_note, describe

CLASS = 'com.meteocompare.app.performance.WeatherPerformanceTest'
BATCHES = {'cape_24h': 20, 'convection_10d': 5, 'thermal_10d': 100, 'era5_10y': 5, 'timeline_10d': 3, 'history_accuracy_30d': 20}
SCHEMA = 'meteocompare-weather-perf-v1'
MARKER = re.compile(r'^METEOCOMPARE_PERF_V1 (\w+) (\d+) (\d+) (\d+) (\d+)$')


def collect(directory):
    paths = list(directory.rglob(f'TEST-{CLASS}.xml'))
    if len(paths) != 1:
        raise ValueError('Expected exactly one JVM performance JUnit report')
    root = ET.parse(paths[0]).getroot()
    cases = list(root.iter('testcase'))
    if len(cases) != 1 or cases[0].get('name') != 'deterministicWorkloads' or any(
            cases[0].find(tag) is not None for tag in ('error', 'failure', 'skipped')):
        raise ValueError('JVM performance test missing, skipped or failed')
    samples = {name: {} for name in BATCHES}
    for node in root.iter('system-out'):
        for line in (node.text or '').splitlines():
            if not line.startswith('METEOCOMPARE_PERF_V1'):
                continue
            match = MARKER.fullmatch(line)
            if not match:
                raise ValueError('Malformed measurement')
            name, *values = match.groups()
            index, batch, ns, allocated = map(int, values)
            if name not in BATCHES or batch != BATCHES[name] or index in samples[name] or ns <= 0:
                raise ValueError(f'Invalid or duplicate measurement: {line}')
            samples[name][index] = {'ns_per_operation': ns / batch, 'bytes_per_operation': allocated / batch}
    result = {}
    for name, entries in samples.items():
        if set(entries) != set(range(12)):
            raise ValueError(f'{name}: expected 12 distinct samples')
        ordered = [entries[i] for i in range(12)]
        result[name] = {key: statistics.median(row[key] for row in ordered) for key in ordered[0]}
        result[name]['samples'] = ordered
    return {'schema': SCHEMA, 'workloads': result}


def compare(current, previous):
    if previous.get('schema') != SCHEMA or set(previous.get('workloads', {})) not in (set(BATCHES), set(BATCHES) - {'history_accuracy_30d'}):
        raise ValueError('Incompatible baseline workload schema')
    rows = []
    for name in BATCHES:
        if name not in previous['workloads']:
            continue  # historical v1.25/1.26 baseline has no history workload
        for key in ('ns_per_operation', 'bytes_per_operation'):
            old = previous['workloads'][name][key]
            new = current['workloads'][name][key]
            if type(old) not in (int, float) or not math.isfinite(old) or old < 0:
                raise ValueError('Invalid baseline metric')
            rows.append((name, key, old, new, None if old == 0 else (new / old - 1) * 100))
    return rows


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--results', type=Path, default=Path('app/build/test-results/testReleaseUnitTest'))
    parser.add_argument('--output', type=Path, default=Path('weather-performance.json'))
    parser.add_argument('--summary', type=Path)
    parser.add_argument('--baseline', type=Path)
    parser.add_argument('--environment', type=Path, default=Path('performance-environment.log'))
    args = parser.parse_args(argv)
    lines = ['## JVM — calculs météo synthétiques hors ligne', '',
             'Médianes de 12 lots après échauffement. Allocations du thread JVM, pas mémoire Android.', '']
    status = 0
    try:
        current = collect(args.results)
        current["metadata"] = metadata(args.environment)
        args.output.write_text(json.dumps(current, indent=2, allow_nan=False) + '\n', encoding='utf-8')
        lines += ['| Calcul | ns/op | octets alloués/op |', '|---|---:|---:|']
        for name, row in current['workloads'].items():
            lines.append(f'| {name} | {row["ns_per_operation"]:.1f} | {row["bytes_per_operation"]:.1f} |')
        lines += [''] + describe(current["metadata"])
        if args.baseline:
            previous = json.loads(args.baseline.read_text(encoding='utf-8'))
            lines += ['', comparison_note(current['metadata'], previous.get('metadata')), '', '### Comparaison indicative (même environnement recommandé)', '',
                      '| Calcul | Métrique | Avant | Après | Variation |', '|---|---|---:|---:|---:|']
            for name, key, old, new, delta in compare(current, previous):
                change = 'n/a' if delta is None else f'{delta:+.1f}%'
                lines.append(f'| {name} | {key} | {old:.1f} | {new:.1f} | {change} |')
    except (OSError, ValueError, ET.ParseError, KeyError, TypeError) as exc:
        lines += [f'Validation échouée : {exc}']
        status = 1
    text = '\n'.join(lines) + '\n'
    print(text)
    if args.summary:
        with args.summary.open('a', encoding='utf-8') as dest:
            dest.write(text)
    return status


if __name__ == '__main__':
    sys.exit(main())
