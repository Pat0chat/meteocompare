#!/usr/bin/env python3
"""Clean up only a leftover previous-attempt emulator on a disposable hosted CI runner."""
import os
from pathlib import Path
import signal
import subprocess
import sys
import time

try:
    from scripts.performance_shards import GROUPS, MAX_ATTEMPTS
except ModuleNotFoundError:
    from performance_shards import GROUPS, MAX_ATTEMPTS


def matching_processes(avd, proc=Path('/proc')):
    found = []
    for path in proc.iterdir():
        if not path.name.isdigit():
            continue
        try:
            argv = (path / 'cmdline').read_bytes().split(b'\0')
            exe = Path(os.fsdecode(argv[0])).name
            if not (exe == 'emulator' or exe.startswith(('emulator64-', 'qemu-system-'))):
                continue
            # Exact AVD name, not a substring or arbitrary process name.
            if any(a == b'-avd' and b == os.fsencode(avd) for a, b in zip(argv, argv[1:])) or os.fsencode('@' + avd) in argv:
                found.append(int(path.name))
        except (OSError, IndexError):
            continue
    return found


def adb(*args, check=True):
    return subprocess.run(['adb', *args], text=True, capture_output=True, timeout=15, check=check)


def main(group, number):
    if not 1 <= number < MAX_ATTEMPTS:
        raise ValueError('Invalid previous attempt')
    if group not in ('profile', *GROUPS) or os.environ.get('GITHUB_ACTIONS') != 'true' or os.environ.get('RUNNER_ENVIRONMENT') != 'github-hosted':
        raise ValueError('Retry cleanup is restricted to this workflow on GitHub-hosted runners')
    listing = adb('devices').stdout
    serials = [line.split()[0] for line in listing.splitlines()[1:] if line.strip()]
    if any(serial != 'emulator-5554' for serial in serials):
        raise ValueError('Unexpected device; refusing cleanup')
    if serials:
        try:
            adb('-s', 'emulator-5554', 'emu', 'kill', check=False)
        except subprocess.TimeoutExpired:
            pass
    avd = f'mc-{group}-{number}'
    for sig in (signal.SIGTERM, signal.SIGKILL):
        for pid in matching_processes(avd):
            try:
                os.kill(pid, sig)
                print(f'Sent {sig.name} to leftover {avd} PID {pid}')
            except ProcessLookupError:
                pass
        if matching_processes(avd):
            time.sleep(3)
    if matching_processes(avd):
        raise RuntimeError('Previous emulator process is still alive')
    adb('kill-server')
    adb('start-server')
    if any(line.strip() for line in adb('devices').stdout.splitlines()[1:]):
        raise RuntimeError('Device still connected after cleanup')
    print('Previous emulator cleaned up; local ADB server restarted')


if __name__ == '__main__':
    main(sys.argv[1], int(sys.argv[2]))
