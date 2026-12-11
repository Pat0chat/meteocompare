#!/usr/bin/env python3
"""Publish Android instrumented-test failures in the GitHub Actions job summary.

Reads the XML produced by Gradle's connectedAndroidTest task. By default it
reports missing results; --require-execution makes missing/all-skipped or
failed reports block CI.
"""

import argparse
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def _local(tag):
    return tag.rsplit('}', 1)[-1]


def _sanitize(value, limit=280):
    value = re.sub(r'\x1b\[[0-9;]*m', '', value or '')
    value = ' '.join(value.split())
    return (value[: limit - 1] + '…') if len(value) > limit else value


def _cell(value):
    return _sanitize(value).replace('\\', '\\\\').replace('|', '\\|').replace('`', "'")


def read_results(directory):
    """Return (test count, failures, skipped, report files, XML warnings)."""
    failures = []
    tests = skipped = 0
    reports = []
    warnings = []
    if not directory.exists():
        return tests, failures, skipped, reports, warnings

    for path in sorted(directory.rglob('*.xml')):
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError) as exc:
            warnings.append(f'{path}: {exc}')
            continue
        cases = [node for node in root.iter() if _local(node.tag) == 'testcase']
        if not cases:
            continue
        reports.append(path)
        for case in cases:
            tests += 1
            if any(_local(child.tag) == 'skipped' for child in case):
                skipped += 1
            for child in case:
                if _local(child.tag) not in {'failure', 'error'}:
                    continue
                full_text = child.attrib.get('message') or child.text or ''
                detail = child.text or ''
                failures.append((
                    case.attrib.get('classname', ''),
                    case.attrib.get('name', 'unknown'),
                    _sanitize(full_text or detail),
                    _sanitize(detail, limit=550),
                ))
    return tests, failures, skipped, reports, warnings


def format_summary(directory, result, limit=30, api_level=None):
    tests, failures, skipped, reports, warnings = result
    lines = ['## Tests Android instrumentés' + (f' — API {api_level}' if api_level else ''), '']
    if not reports:
        lines += [
            'Aucun rapport XML JUnit n’a été trouvé.',
            '',
            f'Répertoire attendu : `{directory.as_posix()}`',
            '',
            'Vérifier le journal de compilation et télécharger l’artefact de rapports.',
        ]
    else:
        lines += [
            f'**{tests} tests trouvés ; {len(failures)} échecs/erreurs ; {skipped} ignorés.**',
            '',
        ]
        if failures:
            lines += ['| Classe | Test | Cause |', '|---|---|---|']
            for classname, name, message, _ in failures[:limit]:
                lines.append(f'| {_cell(classname)} | {_cell(name)} | {_cell(message)} |')
            if len(failures) > limit:
                lines += ['', f'… et {len(failures) - limit} autres échecs.']
            lines.append('')
            for classname, name, message, detail in failures[:min(limit, 10)]:
                lines += [f'<details><summary>{_sanitize(classname + "." + name, 200)}</summary>',
                          '', '```text', (detail or message).replace('```', "'''"),
                          '```', '</details>', '']
        else:
            lines += ['Aucun échec présent dans les fichiers XML analysés.', '']
    if warnings:
        lines += ['### Fichiers XML illisibles', '']
        lines += [f'- `{_sanitize(warning, 350)}`' for warning in warnings[:10]]
        lines.append('')
    lines += [
        'Rapports XML et journal brut (HTML si Gradle les produit) : artefact du workflow '
        '**`androidTest-reports-apiXX`** (y compris lors du fallback de release).',
        '',
    ]
    return '\n'.join(lines)


def annotation_escape(value):
    """GitHub workflow command escaping to avoid command injection/newlines."""
    return _sanitize(value, 350).replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A')


V1251_REQUIRED_TESTS = frozenset({
    ('com.meteocompare.app.ui.citydetail.SimplifiedTimelineCardTest',
     'eventAssignmentsRefreshAfterDataAndLayoutChanges'),
    ('com.meteocompare.app.ui.citylist.CityCardTest',
     'accessibilityDescriptionRefreshesWithForecastAndUnits'),
    ('com.meteocompare.app.ui.citydetail.TimelineThermalRenderTest',
     'dailyAnomaliesRefreshInBothLayoutsWithUnitsAndRanges'),
    ('com.meteocompare.app.ui.citydetail.TimelineThermalRenderTest',
     'absentReferencesAndHourlyModeNeverDisplayThermalAnomalies'),
    ('com.meteocompare.app.ui.citydetail.TimelineThermalRenderTest',
     'missingDayKeepsAlignedPlaceholdersInBothLayouts'),
    ('com.meteocompare.app.ui.citydetail.TimelineThermalRenderTest',
     'largeFontAndExtremeValuesKeepBothReadingsVisible'),
    ('com.meteocompare.app.ui.citydetail.TimelineThermalRenderTest',
     'constrainedThermalReadingStillReportsRealTruncation'),
    ('com.meteocompare.app.ui.citydetail.CityDetailContentTest',
     'dailyTimelineReceivesClimateNormalsAfterLoading'),
})


def required_test_errors(reports):
    """Require all v1.25.1 UI regressions to run exactly once and succeed."""
    found = {name: [] for name in V1251_REQUIRED_TESTS}
    for path in reports:
        for case in ET.parse(path).getroot().iter():
            if _local(case.tag) != 'testcase':
                continue
            key = (case.get('classname'), case.get('name'))
            if key in found:
                found[key].append(not any(_local(child.tag) in {'skipped', 'failure', 'error'}
                                          for child in case))
    return [f'{cls}.{method}: expected exactly one successful test, found {found[(cls, method)]}'
            for cls, method in sorted(found) if found[(cls, method)] != [True]]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--results', type=Path, default=Path('app/build/outputs/androidTest-results/connected'))
    parser.add_argument('--summary', type=Path, help='GitHub job summary Markdown output')
    parser.add_argument('--api-level', type=int)
    parser.add_argument('--require-execution', action='store_true')
    parser.add_argument('--require-v1251', action='store_true', help='Require all v1.25.1 UI regression tests')
    args = parser.parse_args(argv)

    result = read_results(args.results)
    summary = format_summary(args.results, result, api_level=args.api_level)
    required_errors = required_test_errors(result[3]) if args.require_v1251 else []
    if args.require_v1251:
        summary += '\n### Régressions UI v1.25.1 obligatoires\n\n'
        summary += ('\n'.join(f'- {error}' for error in required_errors) if required_errors
                    else 'Les deux tests ciblés ont réussi exactement une fois.') + '\n'
    print(summary)
    if args.summary:
        args.summary.parent.mkdir(parents=True, exist_ok=True)
        with args.summary.open('a', encoding='utf-8') as dest:
            dest.write(summary + '\n')
    for classname, name, message, _ in result[1][:30]:
        print(f'::error title=AndroidTest {annotation_escape(name)}::{annotation_escape(classname + "." + name + ": " + message)}')
    if required_errors or (args.require_execution and (result[0] <= result[2] or result[1] or result[4])):
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
