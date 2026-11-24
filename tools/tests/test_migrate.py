"""Generated fixtures only; these tests never modify a real server."""
from pathlib import Path
import json
import sqlite3
import subprocess
import sys
import tempfile
import unittest
import uuid
import zipfile
import yaml

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / 'tools/migrate.py'

class MigrationTest(unittest.TestCase):
    def test_dry_run_preserves_inputs_and_apply_is_resumable_and_idempotent(self):
        with tempfile.TemporaryDirectory(dir=ROOT / 'verification') as folder:
            base = Path(folder); data = base / 'AbyssalDominionPets'
            (data / 'pets').mkdir(parents=True); (data / 'playerdata').mkdir()
            legacy = ROOT / 'src/main/resources/legacy-definitions'
            jar = base / 'legacy-fixture.jar'
            with zipfile.ZipFile(jar, 'w') as z:
                z.writestr('plugin.yml', "name: AbyssalDominionPets\nversion: '1.2.0'\n")
                for definition in legacy.glob('*.yml'):
                    z.write(definition, 'pets/' + definition.name)
            (data / 'config.yml').write_text('config-version: 3\npet-slots:\n  default: 2\n  max: 5\n')
            for species in ('wolf', 'fox'):
                (data / 'pets' / (species + '.yml')).write_bytes((legacy / (species + '.yml')).read_bytes())
            owner = str(uuid.uuid4())
            profile = {'name': 'Fixture', 'hidden': True, 'active': ['wolf', 'fox'],
                       'pets': {'wolf': {'level': 12, 'xp': 10}, 'fox': {'level': 19, 'xp': 0}}}
            (data / 'playerdata' / (owner + '.yml')).write_text(yaml.safe_dump(profile))
            before = {str(p.relative_to(data)): p.read_bytes() for p in data.rglob('*') if p.is_file()}
            command = [sys.executable, str(SCRIPT), '--data-dir', str(data), '--old-jar', str(jar)]
            result = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual(0, result.returncode, result.stderr)
            plan = json.loads(result.stdout)
            self.assertEqual(20, plan['legacy_alias_count'])
            self.assertEqual(1, plan['profile_count'])
            self.assertEqual(before, {str(p.relative_to(data)): p.read_bytes() for p in data.rglob('*') if p.is_file()})
            staged = subprocess.run(command + ['--apply', '--stage-only', '--stopped-server-confirmed'], capture_output=True, text=True)
            self.assertEqual(0, staged.returncode, staged.stderr)
            self.assertFalse((data / 'pets.db').exists())
            applied = subprocess.run(command + ['--apply', '--stopped-server-confirmed'], capture_output=True, text=True)
            self.assertEqual(0, applied.returncode, applied.stderr)
            db = sqlite3.connect(data / 'pets.db')
            revision, raw = db.execute('SELECT revision,data FROM profiles WHERE uuid=?', (owner,)).fetchone()
            migrated = yaml.safe_load(raw)
            self.assertEqual(19, migrated['pets']['fenrir']['tier'])
            self.assertEqual(['fenrir'], migrated['active'])
            self.assertTrue(migrated['hidden'])
            self.assertEqual(1, len(migrated['pets']))
            self.assertIn('tier:19', migrated['pets']['fenrir']['claims'])
            self.assertTrue((data / 'legacy-definitions/wolf.yml').exists())
            self.assertFalse((data / 'pets/wolf.yml').exists())
            db.execute('UPDATE profiles SET revision=99,data=? WHERE uuid=?', ('runtime transaction sentinel', owner)); db.commit(); db.close()
            again = subprocess.run(command + ['--apply', '--stopped-server-confirmed'], capture_output=True, text=True)
            self.assertEqual(0, again.returncode, again.stderr)
            with sqlite3.connect(data / 'pets.db') as db:
                self.assertEqual((99, 'runtime transaction sentinel'), db.execute('SELECT revision,data FROM profiles WHERE uuid=?', (owner,)).fetchone())

if __name__ == '__main__':
    unittest.main()
