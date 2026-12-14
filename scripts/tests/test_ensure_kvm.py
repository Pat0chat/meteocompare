"""KVM preflight must repair recoverable setup errors and reject unusable hosts."""
import contextlib
import errno
import io
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import MagicMock, Mock, patch

from scripts import ensure_kvm as kvm

ROOT = Path(__file__).resolve().parents[2]


class KvmPreflightTest(unittest.TestCase):
    def simulate(self, states, module='kvm_intel'):
        output = io.StringIO()
        device = MagicMock()
        device.exists.return_value = True
        device.stat.return_value.st_mode = stat.S_IFCHR | 0o600
        device.__str__ = Mock(return_value='/dev/kvm')
        with patch.object(kvm, 'DEVICE', device), \
                patch.object(kvm.platform, 'system', return_value='Linux'), \
                patch.object(kvm.platform, 'machine', return_value='x86_64'), \
                patch.object(kvm, 'probe', side_effect=[(s, s) for s in states]), \
                patch.object(kvm, 'cpu_module', return_value=module), \
                patch.object(kvm, 'command') as cmd, \
                patch.object(kvm.time, 'sleep') as sleep, \
                contextlib.redirect_stdout(output):
            result = kvm.ensure()
        return result, [c.args for c in cmd.call_args_list], sleep.call_count, output.getvalue()

    def test_ready_runner_needs_no_privileged_commands_or_delay(self):
        ok, calls, sleeps, _ = self.simulate(['ready'])
        self.assertTrue(ok)
        self.assertEqual([('id',)], calls)
        self.assertEqual(0, sleeps)

    def test_udev_delay_is_rechecked_before_permission_change(self):
        ok, calls, sleeps, _ = self.simulate(['denied', 'ready'])
        self.assertTrue(ok)
        self.assertIn(('sudo', '-n', 'udevadm', 'settle', '--timeout=5'), calls)
        self.assertFalse(any('chmod' in c for c in calls))
        self.assertEqual(0, sleeps)

    def test_permission_repair_is_synchronous_and_bounded(self):
        ok, calls, sleeps, _ = self.simulate(['denied', 'denied', 'ready'])
        self.assertTrue(ok)
        self.assertEqual(1, calls.count(('sudo', '-n', 'chmod', 'a+rw', '/dev/kvm')))
        self.assertEqual(1, sleeps)

    def test_missing_node_loads_only_matching_kernel_module(self):
        for module in ('kvm_intel', 'kvm_amd'):
            with self.subTest(module=module):
                ok, calls, _, _ = self.simulate(['missing', 'missing', 'denied', 'ready'], module)
                self.assertTrue(ok)
                self.assertIn(('sudo', '-n', 'modprobe', 'kvm'), calls)
                self.assertIn(('sudo', '-n', 'modprobe', module), calls)
                self.assertFalse(any('mknod' in c or 'rmmod' in c for c in calls))

    def test_persistent_missing_denied_or_unusable_host_fails(self):
        for state in ('missing', 'denied', 'unusable'):
            with self.subTest(state=state):
                ok, calls, sleeps, output = self.simulate([state] * 7)
                self.assertFalse(ok)
                self.assertEqual(5, sleeps)
                self.assertIn('KVM unavailable', output)
                self.assertIn(('sudo', '-n', 'dmesg', '-T'), calls)
                self.assertLessEqual(sum('chmod' in c for c in calls), 1)

    def test_regular_file_never_counts_as_kvm(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / 'kvm'
            self.assertEqual('missing', kvm.probe(path)[0])
            path.touch()
            self.assertEqual('invalid', kvm.probe(path)[0])

    def test_probe_requires_real_vm_creation_and_closes_descriptors(self):
        device = MagicMock()
        device.stat.return_value.st_mode = stat.S_IFCHR | 0o666
        ioctl = Mock(side_effect=[12, 8])
        with patch.dict('sys.modules', {'fcntl': Mock(ioctl=ioctl)}), \
                patch.object(kvm.os, 'open', return_value=7), \
                patch.object(kvm.os, 'close') as close, \
                patch.object(kvm.os, 'O_CLOEXEC', 0, create=True), \
                patch.object(kvm.os, 'getuid', return_value=1001, create=True):
            self.assertEqual('ready', kvm.probe(device)[0])
            self.assertEqual([7, 7], [c.args[0] for c in ioctl.call_args_list])
            self.assertEqual([kvm.KVM_GET_API_VERSION, kvm.KVM_CREATE_VM], [c.args[1] for c in ioctl.call_args_list])
            self.assertEqual([8, 7], [c.args[0] for c in close.call_args_list])
            ioctl.side_effect = [12, OSError(errno.ENODEV, 'nested virtualization unavailable')]
            close.reset_mock()
            self.assertEqual('unusable', kvm.probe(device)[0])
            close.assert_called_once_with(7)

    def test_all_emulator_jobs_gate_early_and_keep_logs(self):
        perf = (ROOT / '.github/workflows/performance-checks.yml').read_text(encoding='utf-8')
        quality = (ROOT / '.github/workflows/quality-checks.yml').read_text(encoding='utf-8')
        action = (ROOT / '.github/actions/performance-emulator/action.yml').read_text(encoding='utf-8')
        for job, end, folder in [('profile:', 'prepare-benchmark-apks:', 'profile'), ('macrobenchmark:', 'performance-report:', '${{ matrix.group }}')]:
            section = perf.split('\n  ' + job, 1)[1].split('\n  ' + end, 1)[0]
            self.assertLess(section.index('ensure_kvm.py'), section.index('setup-java@'))
            self.assertIn(f'performance-ci/{folder}/kvm.log', section)
            self.assertIn(f'path: performance-ci/{folder}/', section)
            self.assertIn('if: always()', section)
            self.assertIn('set -euo pipefail', section)
        device = quality.split('\n  android-device:', 1)[1].split('\n  test-report:', 1)[0]
        self.assertLess(device.index('ensure_kvm.py'), device.index('download-artifact@'))
        self.assertIn('androidTest-results/connected/kvm.log', device)
        self.assertIn('androidTest-results/', device)
        self.assertIn('disable-linux-hw-accel: false', device)
        self.assertIn('-accel on', device)
        # All three isolated attempts must explicitly require hardware acceleration.
        attempts = action.split('uses: reactivecircus/android-emulator-runner@v2')[1:]
        self.assertEqual(3, len(attempts))
        for number, attempt in enumerate(attempts, start=1):
            with self.subTest(attempt=number):
                settings = attempt.split('\n    - name:', 1)[0]
                self.assertIn(f'avd-name: mc-${{{{ inputs.group }}}}-{number}', settings)
                self.assertIn('disable-linux-hw-accel: false', settings)
                self.assertIn('-accel on', settings)
        self.assertNotIn('-accel off', action + device)


if __name__ == '__main__':
    unittest.main()
