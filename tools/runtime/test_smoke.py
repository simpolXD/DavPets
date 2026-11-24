"""Fixture-only safety tests; no Minecraft server is executed here."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).with_name('smoke.py')

class SmokeSafetyTest(unittest.TestCase):
    def test_plan_never_mutates_source_or_destination(self):
        with tempfile.TemporaryDirectory(dir=Path(__file__).resolve().parents[2] / 'verification') as temp:
            root = Path(temp); source = root / 'source'; source.mkdir()
            (source / 'server.jar').write_bytes(b'test fixture - never executed')
            (source / 'eula.txt').write_text('eula=true\n')
            work = root / 'isolated'
            before = {p.name: p.read_bytes() for p in source.iterdir()}
            result = subprocess.run([sys.executable, str(SCRIPT), '--source-server', str(source),
                                     '--work-dir', str(work), '--plan'], capture_output=True, text=True)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(str(work), json.loads(result.stdout)['work_dir'])
            self.assertFalse(work.exists())
            self.assertEqual(before, {p.name: p.read_bytes() for p in source.iterdir()})

if __name__ == '__main__':
    unittest.main()
