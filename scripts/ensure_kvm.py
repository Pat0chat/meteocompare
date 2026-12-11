#!/usr/bin/env python3
"""Prepare hardware acceleration on disposable Linux CI runners; fail closed.

Do not infer usability from permissions alone: open KVM as the actual runner
user and create a VM. Never create a device node or fall back to software.
"""
import errno
import os
from pathlib import Path
import platform
import stat
import subprocess
import time

DEVICE = Path('/dev/kvm')
KVM_GET_API_VERSION = 0xAE00
KVM_CREATE_VM = 0xAE01


def probe(device=DEVICE):
    """Return (status, detail); do not use sudo for the actual probe."""
    try:
        if not stat.S_ISCHR(device.stat().st_mode):
            return 'invalid', f'{device} is not a character device'
        import fcntl
        fd = os.open(device, os.O_RDWR | os.O_CLOEXEC)
        try:
            version = fcntl.ioctl(fd, KVM_GET_API_VERSION, 0)
            if version != 12:
                return 'invalid', f'Unexpected KVM API version {version}'
            vm = fcntl.ioctl(fd, KVM_CREATE_VM, 0)
            os.close(vm)
        finally:
            os.close(fd)
        return 'ready', f'KVM API {version}; VM creation succeeded as uid {os.getuid()}'
    except OSError as exc:
        if exc.errno == errno.ENOENT:
            status = 'missing'
        elif exc.errno in (errno.EACCES, errno.EPERM):
            status = 'denied'
        else:
            status = 'unusable'
        return status, f'{device}: {exc}'


def command(*args):
    print('$ ' + ' '.join(args), flush=True)
    try:
        result = subprocess.run(args, timeout=15, check=False)
        print(f'exit={result.returncode}', flush=True)
    except (OSError, subprocess.TimeoutExpired) as exc:
        print(f'Command unavailable or timed out: {exc}', flush=True)


def cpu_module():
    try:
        cpu = Path('/proc/cpuinfo').read_text(encoding='utf-8', errors='replace')
    except OSError:
        return None
    if 'GenuineIntel' in cpu:
        return 'kvm_intel'
    if 'AuthenticAMD' in cpu:
        return 'kvm_amd'
    return None


def ensure():
    if platform.system() != 'Linux' or platform.machine() not in ('x86_64', 'amd64'):
        print('Unsupported CI host for x86_64 KVM', flush=True)
        return False
    print(f'Runner image: {os.environ.get("ImageOS", "unknown")} {os.environ.get("ImageVersion", "unknown")}', flush=True)
    command('id')
    status, detail = probe()
    print(f'Initial KVM probe: {status}: {detail}', flush=True)
    if status == 'ready':
        return True
    command('uname', '-a')
    command('lscpu')
    command('ls', '-l', str(DEVICE))
    command('lsmod')
    if status == 'missing':
        # Never unload/reload a hypervisor or fabricate /dev/kvm. Let the kernel
        # expose its real device, if nested virtualization is available.
        command('sudo', '-n', 'modprobe', 'kvm')
        module = cpu_module()
        if module:
            command('sudo', '-n', 'modprobe', module)
    if status in ('missing', 'denied'):
        command('sudo', '-n', 'udevadm', 'settle', '--timeout=5')
    repaired = False
    for attempt in range(1, 7):
        status, detail = probe()
        print(f'KVM probe {attempt}/6: {status}: {detail}', flush=True)
        if status == 'ready':
            return True
        if status == 'denied' and not repaired:
            # Same device-specific permission policy as the former udev rule,
            # but synchronous and restricted to a verified character device.
            try:
                is_device = stat.S_ISCHR(DEVICE.stat().st_mode)
            except OSError as exc:
                print(f'KVM device changed during repair: {exc}', flush=True)
                is_device = False
            if is_device:
                command('sudo', '-n', 'chmod', 'a+rw', str(DEVICE))
                repaired = True
        if status == 'invalid':
            break
        if attempt < 6:
            time.sleep(1)
    command('ls', '-l', str(DEVICE))
    command('sudo', '-n', 'dmesg', '-T')
    print('::error title=KVM unavailable::Hardware acceleration could not be verified on this runner. No Android tests or performance measurements will be accepted. See kvm.log and rerun failed jobs on a fresh runner.', flush=True)
    return False


if __name__ == '__main__':
    raise SystemExit(0 if ensure() else 1)
