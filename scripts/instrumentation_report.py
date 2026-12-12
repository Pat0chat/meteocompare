#!/usr/bin/env python3
"""Convert the real `am instrument -w -r` status protocol to JUnit XML.

Never infer success from the adb exit code or a missing report. Preserve completed
cases even on interrupted transport; absence of a terminal result is a failure.
"""
import argparse
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET


def parse(raw):
    fields, result, cases, started, expected, errors = {}, {}, {}, set(), set(), []
    terminal = []
    last = None
    for line in raw.splitlines():
        match = re.match(r'^INSTRUMENTATION_(STATUS|RESULT): ([^=]+)=(.*)$', line)
        if match:
            target = fields if match[1] == 'STATUS' else result
            target[match[2]] = match[3]
            last = (target, match[2])
            continue
        match = re.fullmatch(r'INSTRUMENTATION_STATUS_CODE: (-?\d+)\s*', line)
        if match:
            code = int(match[1]); last = None
            if 'numtests' in fields:
                try:
                    expected.add(int(fields['numtests']))
                except ValueError:
                    errors.append('Invalid numtests')
            key = (fields.get('class'), fields.get('test'))
            if code == 1:
                if not all(key) or key in started or key in cases:
                    errors.append('Invalid/duplicate test start')
                else:
                    started.add(key)
            elif code in (0, -1, -2, -3, -4):
                if not all(key) or key in cases or (key not in started and code != -3):
                    errors.append('Invalid/duplicate terminal test status')
                else:
                    cases[key] = (code, fields.get('stack', fields.get('stream', '')))
                    started.discard(key)
            elif code < 0:
                errors.append(f'Unexpected failure status {code}')
            # Positive in-progress metric bundles (e.g. Benchmark status 2) are not tests.
            fields = {}
            continue
        match = re.fullmatch(r'INSTRUMENTATION_CODE: (-?\d+)\s*', line)
        if match:
            terminal.append(int(match[1])); last = None
        elif line.startswith(('INSTRUMENTATION_FAILED', 'INSTRUMENTATION_ABORTED')):
            errors.append(line); last = None
        elif last:
            target, key = last
            target[key] += '\n' + line
    if started:
        errors.append('Incomplete tests: ' + ', '.join('.'.join(k) for k in sorted(started)))
    if expected != {len(cases)} or not cases:
        errors.append(f'Expected counts {sorted(expected)} do not match {len(cases)} completed tests')
    if terminal != [-1] or result.get('shortMsg') or result.get('longMsg'):
        errors.append('Missing/failed instrumentation completion')
    ok = re.search(r'(?m)^OK \((\d+) tests?\)\s*$', result.get('stream', ''))
    if not ok or int(ok[1]) != len(cases):
        errors.append('Final AndroidJUnitRunner success count missing or inconsistent')
    return cases, errors


def write_report(raw, path):
    cases, errors = parse(raw)
    root = ET.Element('testsuite', name='AndroidJUnitRunner (ADB)', tests=str(len(cases)),
                      failures=str(sum(code in (-1, -2) for code, _ in cases.values())),
                      skipped=str(sum(code in (-3, -4) for code, _ in cases.values())))
    for (cls, method), (code, detail) in cases.items():
        case = ET.SubElement(root, 'testcase', classname=cls, name=method)
        if code in (-1, -2):
            ET.SubElement(case, 'failure' if code == -2 else 'error', message=detail.strip()[:500]).text = detail
        elif code in (-3, -4):
            ET.SubElement(case, 'skipped').text = detail
    # The full unmodified protocol lives next to the XML, not duplicated in it.
    ET.SubElement(root, 'system-out').text = '\n'.join(errors)
    path.parent.mkdir(parents=True, exist_ok=True)
    ET.ElementTree(root).write(path, encoding='utf-8', xml_declaration=True)
    for error in errors:
        print(error, file=sys.stderr)
    return int(bool(errors) or any(code != 0 for code, _ in cases.values()))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('log', type=Path)
    parser.add_argument('xml', type=Path)
    args = parser.parse_args()
    # XML 1.0 disallows control characters; raw log remains untouched as evidence.
    raw = re.sub(r'[\x00-\x08\x0b\x0c\x0e-\x1f]', '', args.log.read_text(encoding='utf-8', errors='replace'))
    return write_report(raw, args.xml)


if __name__ == '__main__':
    sys.exit(main())
