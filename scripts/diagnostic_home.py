#!/usr/bin/env python3
"""Run the actual benchmark Home fixture without Macrobenchmark or Perfetto.

Use a disposable emulator with the benchmark app APK installed for non-idle modes. No
benchmark result is produced: this is a separate diagnostic, not a CI pass.
"""
import argparse
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = 'com.meteocompare.app'
ACTIVITY = PACKAGE + '/.performance.PerformanceActivity'
CARD = re.compile(r'(?:[^:]+:id/)?city_card_perf(\d+)')
VARIANTS = ('reference', 'compact', 'no_indicator', 'no_arc', 'fixed_width', 'legacy_arc')


class UiDumpUnavailable(RuntimeError):
    """A missing or invalid UI snapshot, distinct from a lost ADB transport."""


def cards(xml):
    return {int(match.group(1)) for node in ET.fromstring(xml).iter('node')
            if (match := CARD.fullmatch(node.get('resource-id', '')))}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--screen', choices=['home', 'home_mixed25', 'home_mixed50', 'detail'], required=True)
    parser.add_argument('--mode', choices=['idle', 'install', 'launch', 'static', 'scroll'], required=True)
    parser.add_argument('--variant', choices=VARIANTS, help='Benchmark-only Home ablation')
    parser.add_argument('--iterations', type=int, default=8)
    parser.add_argument('--hold', type=float, default=15, help='Seconds per iteration in idle, launch and static modes')
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if args.screen == 'detail' and args.mode != 'launch':
        parser.error('Detail is a launch-only control')
    if args.variant and (args.mode != 'launch' or args.screen not in ('home_mixed25', 'home_mixed50')):
        parser.error('Ablation requires a mixed Home launch')
    if args.iterations < 1 or args.hold < 0:
        parser.error('Invalid iterations or hold duration')
    if not re.fullmatch(r'emulator-\d+', args.serial):
        parser.error('Use a disposable Android emulator')
    args.output.mkdir(parents=True, exist_ok=False)
    base = ['adb', '-s', args.serial]
    remote = '/data/local/tmp/mc-home-diagnostic.xml'
    with (args.output / 'diagnostic.log').open('w', encoding='utf-8') as report, \
         (args.output / 'android.log').open('w', encoding='utf-8') as android_log:
        def log(message):
            message = time.strftime('%Y-%m-%d %H:%M:%S') + ' ' + message
            print(message, flush=True)
            print(message, file=report, flush=True)

        def adb(*command, timeout=45):
            log('> ' + ' '.join(command))
            p = subprocess.run(base + list(command), capture_output=True, text=True,
                               encoding='utf-8', errors='replace', timeout=timeout)
            if p.stderr.strip():
                log(p.stderr.strip())
            if p.returncode:
                raise RuntimeError(f'adb exit {p.returncode}: {p.stdout}\n{p.stderr}')
            return p.stdout

        def dump(name):
            # uiautomator can return zero without producing a file. Retry only
            # snapshot acquisition, never an assertion or a transport failure.
            for attempt in range(1, 4):
                adb('shell', 'rm', '-f', remote)
                report_text = adb('shell', 'uiautomator', 'dump', remote)
                log(f'UI_DUMP attempt {attempt}: {report_text.strip()}')
                try:
                    xml = adb('shell', 'cat', remote)
                except RuntimeError as error:
                    if 'No such file or directory' not in str(error):
                        raise
                    xml = ''
                if xml:
                    (args.output / (name + f'-attempt{attempt}.xml')).write_text(xml, encoding='utf-8')
                    try:
                        if ET.fromstring(xml).tag == 'hierarchy':
                            visible = cards(xml)
                            (args.output / (name + '.xml')).write_text(xml, encoding='utf-8')
                            return visible
                    except ET.ParseError:
                        pass
                if adb('get-state').strip() != 'device':
                    raise RuntimeError('Emulator disconnected during UI snapshot')
                log('UI_DUMP_UNAVAILABLE: missing or invalid hierarchy')
                if attempt < 3:
                    time.sleep(1)
            raise UiDumpUnavailable('UI_DUMP_FAILED after 3 attempts with ADB connected')

        def wait_first(iteration):
            deadline = time.monotonic() + 30
            while True:
                visible = dump(f'{iteration:02d}-before')
                if 0 in visible:
                    return
                if time.monotonic() >= deadline:
                    raise AssertionError(f'First card not visible: {sorted(visible)}')
                time.sleep(1)

        def check_foreground(name, attempts):
            # am start -W can return before the activity becomes resumed. Poll
            # only ActivityManager, not the accessibility tree. Preserve every
            # snapshot, and never retry a failed ADB command or relaunch here.
            for attempt in range(1, attempts + 1):
                state = adb('shell', 'dumpsys', 'activity', 'activities', timeout=15)
                (args.output / f'{name}-foreground-{attempt:02d}.txt').write_text(
                    state, encoding='utf-8')
                if any(re.search(r'\b(?:mResumedActivity|topResumedActivity|ResumedActivity)\s*[:=]', line)
                       and re.search(r'(?<![\w.])' + re.escape(PACKAGE) +
                                     r'/(?:\.performance\.PerformanceActivity|' +
                                     re.escape(PACKAGE) + r'\.performance\.PerformanceActivity)(?=\s|}|$)', line)
                       for line in state.splitlines()):
                    log(f'FOREGROUND_READY {name} attempt {attempt}')
                    return
                log(f'FOREGROUND_WAIT {name} attempt {attempt}')
                if attempt < attempts:
                    time.sleep(1)
            raise AssertionError(f'FOREGROUND_TIMEOUT {name}: PerformanceActivity not resumed')

        def check_variant(iteration):
            # Require a fresh marker from the benchmark fixture itself, not just
            # the intent arguments. Do not query UiAutomation or record Perfetto.
            expected = f'variant={args.variant} screen={args.screen} token={iteration:02d}'
            for attempt in range(1, 6):
                evidence = adb('shell', 'logcat', '-d', '-s', 'McHomeDiagnostic:W', timeout=15)
                (args.output / f'{iteration:02d}-variant-{attempt:02d}.txt').write_text(evidence, encoding='utf-8')
                if any(line.rstrip().endswith(expected) for line in evidence.splitlines()):
                    log(f'VARIANT_READY {expected}')
                    return
                if attempt < 5:
                    time.sleep(1)
            raise AssertionError(f'VARIANT_NOT_CONFIRMED {expected}: rebuild the benchmark fixture')

        def check_alive():
            if adb('get-state').strip() != 'device':
                raise RuntimeError('Emulator disconnected')
            if adb('shell', 'getprop', 'sys.boot_completed').strip() != '1':
                raise RuntimeError('Emulator not booted')

        stream = None
        try:
            if adb('get-state').strip() != 'device':
                raise RuntimeError('Emulator not connected')
            if not any(adb('shell', 'getprop', prop).strip() == '1'
                       for prop in ('ro.kernel.qemu', 'ro.boot.qemu')):
                raise RuntimeError('Refusing to run on a physical device')
            if adb('shell', 'getprop', 'sys.boot_completed').strip() != '1':
                raise RuntimeError('Emulator not booted')
            # Keep the Android warnings and crash buffer even if the device dies.
            stream = subprocess.Popen(base + ['logcat', '-b', 'main', '-b', 'system', '-b', 'crash',
                                              '-v', 'threadtime', '*:W'], stdout=android_log,
                                      stderr=subprocess.STDOUT)
            size = adb('shell', 'wm', 'size')
            dimensions = re.findall(r'(?:Physical|Override) size:\s*(\d+)x(\d+)', size)
            if not dimensions:
                raise RuntimeError('Cannot determine display size: ' + size)
            width, height = map(int, dimensions[-1])
            if width >= height:
                raise RuntimeError('Use portrait orientation, as in the CI benchmark')
            if args.mode in ('idle', 'install'):
                adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
            for i in range(1, args.iterations + 1):
                log(f'ITERATION {i} START {args.screen} {args.mode}')
                if args.mode in ('idle', 'install'):
                    time.sleep(args.hold)
                    check_alive()
                    log(f'ITERATION {i} OK')
                    continue
                if args.variant:
                    # Do not race a pending HOME transition; every variant starts cold.
                    adb('shell', 'am', 'force-stop', PACKAGE)
                else:
                    adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
                launch_args = ['shell', 'am', 'start', '-W', '-f', '0x10008000', '-n', ACTIVITY,
                               '--es', 'screen', args.screen]
                if args.variant:
                    launch_args += ['--es', 'home_diagnostic', args.variant,
                                    '--es', 'home_diagnostic_token', f'{i:02d}']
                result = adb(*launch_args)
                log(result.strip())
                if 'Status: ok' not in result:
                    raise RuntimeError('Cannot launch benchmark fixture')
                if args.mode == 'launch':
                    check_foreground(f'{i:02d}-start', attempts=20)
                    if args.variant:
                        check_variant(i)
                    time.sleep(args.hold)
                    check_alive()
                    check_foreground(f'{i:02d}-end', attempts=3)
                    log(f'ITERATION {i} OK')
                    continue
                wait_first(i)
                log('FIRST_CARD_READY')
                if args.mode == 'scroll':
                    # Same screen coordinates and number of gestures as scrollMixedHome.
                    # adb input duration is an approximation, not UiAutomator step timing.
                    for swipe in range(1, 6):
                        log(f'SWIPE {swipe} START')
                        adb('shell', 'input', 'swipe', str(width // 2), str(height * 4 // 5),
                            str(width // 2), str(height // 3), '100')
                        time.sleep(1)
                        log(f'SWIPE {swipe} END')
                else:
                    time.sleep(args.hold)
                visible = dump(f'{i:02d}-after')
                log(f'VISIBLE_CARDS {sorted(visible)}')
                if args.mode == 'scroll' and (not visible or 0 in visible):
                    raise AssertionError('Expected another city and first city no longer visible')
                if args.mode == 'static' and 0 not in visible:
                    raise AssertionError('First city disappeared without scrolling')
                log(f'ITERATION {i} OK')
            log('DIAGNOSTIC OK (not a benchmark result)')
            return 0
        except (RuntimeError, AssertionError, OSError, subprocess.TimeoutExpired, ET.ParseError) as error:
            log(f'DIAGNOSTIC FAILED: {error}')
            return 1
        finally:
            if stream is not None:
                stream.terminate()
                try:
                    stream.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    stream.kill()
                    stream.wait()


if __name__ == '__main__':
    raise SystemExit(main())
