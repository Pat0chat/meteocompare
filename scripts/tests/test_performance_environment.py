import json
from pathlib import Path
import tempfile
import unittest
from scripts.performance_environment import metadata, comparison_note, describe


class PerformanceEnvironmentTest(unittest.TestCase):
    def test_records_host_and_android_context_and_flags_mismatch(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            log = root / 'performance-environment.log'
            def write(cpu):
                log.write_text(f'Commit: abc\nRunner image: ubuntu24 1\nArchitecture: x86_64\nCPU(s): 4\nVendor ID: AMD\nModel name: {cpu}\nopenjdk version "21"\nOpenJDK Runtime Environment build 21\n')
            (root / 'x-benchmarkData.json').write_text(json.dumps({'context': {'build': {'version': {'sdk': 35}, 'fingerprint': 'test'}, 'cpuLocked': False, 'cpuCoreCount': 2}}))
            write('EPYC'); before = metadata(log, root)
            write('Xeon'); after = metadata(log, root)
            self.assertEqual('Xeon', after['host']['cpu_model'])
            self.assertEqual(35, after['android'][0]['sdk'])
            self.assertFalse(after['android'][0]['cpuLocked'])
            self.assertIn('différents', comparison_note(after, before))
            self.assertIn('concordantes', comparison_note(after, after))
            self.assertIn('non vérifiable', comparison_note(after, None))
            self.assertIn('Xeon', '\n'.join(describe(after)))
            self.assertEqual({}, metadata(root / 'missing')['host'])

    def test_android_changes_not_silently_compared(self):
        old = {'host': {}, 'android': [{'sdk': 35}]}
        new = {'host': {}, 'android': [{'sdk': 36}]}
        self.assertIn('android', comparison_note(new, old))
