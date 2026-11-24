#!/usr/bin/env python3
"""Stopped-server, dry-run-first 1.2.0 -> 2.0.0 migration. Requires PyYAML.

No JAR is executed. Apply requires an explicit stopped-server acknowledgement,
a compatible POSIX runtime lock, a complete matching backup, and staged output.
Repeated completion never reimports profiles over subsequent runtime transactions.
"""
import argparse
import ast
import copy
import fcntl
import hashlib
import json
import math
import os
from pathlib import Path
import re
import shutil
import sqlite3
import sys
import time
import uuid
import zipfile
import yaml

ROOT = Path(__file__).resolve().parents[1]
ID = re.compile(r'[a-z0-9_]{1,64}\Z')
UUID = re.compile(r'[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\Z')
JOURNAL = '.pets-migration.json'
LIMIT = 9_000_000_000_000_000
LEGACY = {'cat','phantom','blaze','axolotl','soul_wisp','iron_golem','turtle','abyss_leviathan',
          'ender_dragon','wolf','fox','guardian','rabbit','frost_fox','dolphin','enderman','wither_skeleton','owl','panda','bee'}
SUPPORTED_EFFECTS = {'damage_multiplier','arrow_damage_multiplier','damage_reduction','fall_damage_reduction',
    'fire_resistance','dodge_chance','movement_speed','knockback_resistance','armor','safe_fall','attack_speed',
    'mining_speed','night_vision','self_heal','pet_xp_multiplier'}


class StrictLoader(yaml.SafeLoader):
    pass


def mapping(loader, node, deep=False):
    values = {}
    for key_node, value_node in node.value:
        key = loader.construct_object(key_node, deep=deep)
        if not isinstance(key, (str, int)) or key in values:
            raise ValueError('Duplicate or invalid YAML mapping key')
        values[key] = loader.construct_object(value_node, deep=deep)
    return values


StrictLoader.add_constructor(yaml.resolver.BaseResolver.DEFAULT_MAPPING_TAG, mapping)


def load(raw):
    if isinstance(raw, bytes): raw = raw.decode('utf-8')
    if len(raw) > 4_000_000: raise ValueError('Oversized YAML document')
    depth = 0
    for event in yaml.parse(raw):
        if isinstance(event, yaml.AliasEvent): raise ValueError('YAML aliases are not accepted by the offline migrator')
        if isinstance(event, (yaml.SequenceStartEvent, yaml.MappingStartEvent)): depth += 1
        if isinstance(event, (yaml.SequenceEndEvent, yaml.MappingEndEvent)): depth -= 1
        if depth > 32: raise ValueError('YAML nesting limit exceeded')
    # StrictLoader inherits SafeLoader: custom Python/object constructors are never enabled.
    value = yaml.load(raw, Loader=StrictLoader)
    if value is None: return {}
    if not isinstance(value, dict): raise ValueError('Expected YAML mapping')
    return value


def number(value, minimum=0, maximum=LIMIT):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value) or not minimum <= value <= maximum:
        raise ValueError('Invalid or nonfinite numeric progression value')
    return value


def boolean(value):
    if not isinstance(value, bool): raise ValueError('Expected an actual boolean')
    return value


def species(value):
    if not isinstance(value, str) or not ID.fullmatch(value): raise ValueError('Unsafe species/file ID')
    return value


def formula(text, tier):
    if not isinstance(text, str) or not 1 <= len(text) <= 256: raise ValueError('Invalid curve expression length')
    tree = ast.parse(text.replace('%level%', 'tier').replace('%tier%', 'tier').replace('^', '**'), mode='eval')
    if sum(1 for _ in ast.walk(tree)) > 128: raise ValueError('Curve expression too complex')
    functions = {'min': min, 'max': max, 'abs': abs, 'sqrt': math.sqrt, 'floor': math.floor,
                 'ceil': math.ceil, 'round': lambda x: math.floor(x + .5)}
    def evaluate(node, depth=0):
        if depth > 24: raise ValueError('Curve nesting limit exceeded')
        if isinstance(node, ast.Expression): return evaluate(node.body, depth+1)
        if isinstance(node, ast.Constant): return number(node.value, -LIMIT)
        if isinstance(node, ast.Name) and node.id == 'tier': return tier
        if isinstance(node, ast.UnaryOp) and isinstance(node.op, (ast.UAdd, ast.USub)):
            result = evaluate(node.operand, depth+1) * (-1 if isinstance(node.op, ast.USub) else 1)
        elif isinstance(node, ast.BinOp):
            a, b = evaluate(node.left, depth+1), evaluate(node.right, depth+1)
            if isinstance(node.op, ast.Add): result = a+b
            elif isinstance(node.op, ast.Sub): result = a-b
            elif isinstance(node.op, ast.Mult): result = a*b
            elif isinstance(node.op, ast.Div): result = a/b
            elif isinstance(node.op, ast.Pow) and abs(b) <= 16: result = a**b
            else: raise ValueError('Unsupported curve operator/exponent')
        elif isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id in functions and not node.keywords and len(node.args) <= 8:
            result = functions[node.func.id](*(evaluate(arg, depth+1) for arg in node.args))
        else: raise ValueError('Unsafe/unknown curve expression')
        return number(result, -LIMIT)
    return evaluate(tree)


def curve(definition, tier, legacy=False):
    requirements = definition.get('tier-xp-requirements', definition.get('level-xp-requirements', []))
    maximum = int(number(definition.get('max-tier', definition.get('max-level',
                len(requirements) if legacy and requirements else len(requirements)+1 if requirements else 60)), 1, 1000))
    if legacy and requirements: maximum = len(requirements)
    if tier >= maximum: return 0
    if requirements:
        if len(requirements) < maximum-1: raise ValueError('Incomplete XP requirement list')
        value = number(requirements[tier-1], 1)
    else:
        value = formula(definition.get('tier-xp-formula', definition.get('xp-formula', '50 * %tier% ^ 1.6')), tier)
    return int(number(math.floor(value+.5), 1))


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024*1024), b''): h.update(chunk)
    return h.hexdigest()


def atomic(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_name(path.name + '.tmp')
    with temp.open('wb') as stream:
        stream.write(content if isinstance(content, bytes) else content.encode('utf-8')); stream.flush(); os.fsync(stream.fileno())
    os.replace(temp, path)
    fd = os.open(path.parent, os.O_RDONLY)
    try: os.fsync(fd)
    finally: os.close(fd)


def write_yaml(path, value):
    atomic(path, yaml.safe_dump(value, sort_keys=False, allow_unicode=True))


def merge(defaults, overrides):
    result = copy.deepcopy(defaults)
    for key, value in overrides.items():
        result[key] = merge(result[key], value) if isinstance(result.get(key), dict) and isinstance(value, dict) else copy.deepcopy(value)
    return result


def canonical_keys(value, aliases, warnings):
    """Rename known schema keys and only schema-defined expressions/conditions."""
    renamed = {'max-level':'max-tier','level-placeholders':'tier-placeholders','level-up':'tier-up',
        'level-up-effects':'tier-up-effects','level-up-messages':'tier-up-messages','level-gui':'tier-gui',
        'level-xp-requirements':'tier-xp-requirements','xp-formula':'tier-xp-formula',
        'withdraw-cost-levels':'withdraw-cost-tiers','max-level-lore':'max-tier-lore','level-as-amount':'tier-as-amount'}
    if isinstance(value, list): return [canonical_keys(x, aliases, warnings) for x in value]
    if not isinstance(value, dict): return value
    output = {}
    for key, child in value.items():
        target = renamed.get(key, key)
        if target != key and target in value:
            warnings.append(f'{target} wins over deprecated {key}'); continue
        child = canonical_keys(child, aliases, warnings)
        if target in ('tier-xp-formula',) and isinstance(child, str): child = child.replace('%level%', '%tier%')
        if target == 'tier-placeholders' and isinstance(child, list):
            for entry in child:
                if isinstance(entry, dict) and isinstance(entry.get('value'), str): entry['value'] = entry['value'].replace('%level%', '%tier%')
        if target in ('conditions','activate-conditions') and isinstance(child, list):
            rules = []
            for rule in child:
                if not isinstance(rule, str): raise ValueError('Condition must be a string')
                parts = rule.split(':'); negate = parts[0].startswith('!'); kind = parts[0].lstrip('!')
                kind = {'min-level':'min-tier','max-level':'max-tier','min-pet-level':'min-pet-tier','max-pet-level':'max-pet-tier'}.get(kind, kind)
                if len(parts) >= 2 and kind in ('min-tier','max-tier','min-pet-tier','max-pet-tier','has-pet','missing-pet'):
                    parts[1] = aliases.get(parts[1], parts[1])
                parts[0] = ('!' if negate else '') + kind; rules.append(':'.join(parts))
            child = rules
        output[target] = child
    return output


def process_guard(data):
    """The legacy plugin has no migration lock; also inspect Linux server processes."""
    proc = Path('/proc')
    if not proc.is_dir(): return
    for folder in proc.iterdir():
        if not folder.name.isdigit(): continue
        try:
            command = (folder / 'cmdline').read_bytes().split(b'\0')
            if not command or Path(os.fsdecode(command[0])).name != 'java': continue
            cwd = (folder / 'cwd').resolve(strict=True)
            if cwd == data or cwd in data.parents:
                raise ValueError(f'Java process {folder.name} owns a parent server directory; stop it first')
        except (FileNotFoundError, PermissionError, ProcessLookupError):
            continue


def make_plan(source, jar, defaults, aliases_path=None, slots_path=None):
    warnings = []
    aliases = load((aliases_path or defaults / 'aliases.yml').read_text())['aliases']
    if not LEGACY.issubset(aliases): raise ValueError('Alias table must include all twenty original IDs')
    for old, new in aliases.items(): species(old); species(new)
    config = canonical_keys(load((source / 'config.yml').read_text()), aliases, warnings)
    config = merge(load((defaults / 'config.yml').read_text()), config); config['config-version'] = 4
    slot_limits = load(slots_path.read_text()) if slots_path else {}
    definitions, paths_by_id = {}, {}
    for path in sorted((source / 'pets').rglob('*.yml')) if (source / 'pets').exists() else []:
        if any(part.startswith('_') for part in path.relative_to(source / 'pets').parts): continue
        if path.is_symlink(): raise ValueError('Pet definition symlinks are not migrated')
        key = species(path.stem)
        if key in definitions: raise ValueError('Duplicate species definition: ' + key)
        definitions[key] = load(path.read_text()); paths_by_id[key] = path.relative_to(source)
    with zipfile.ZipFile(jar) as original:
        for key in LEGACY:
            if key not in definitions:
                definitions[key] = load(original.read('pets/' + key + '.yml'))
    new_definitions = {p.stem: load(p.read_text()) for p in (defaults / 'pets').glob('*.yml') if not p.name.startswith('_')}
    for key in definitions.keys() - LEGACY:
        if key in new_definitions: raise ValueError('Custom pet collides with a new default: ' + key)
        custom = canonical_keys(definitions[key], aliases, warnings)
        unsupported = [e.get('id') for e in custom.get('effects', []) if e.get('id') not in SUPPORTED_EFFECTS]
        if unsupported: raise ValueError(f'Custom pet {key} needs an explicit effect rewrite, preserved without mutation: {unsupported}')
        new_definitions[key] = custom
    for key in aliases.values():
        if key not in new_definitions: raise ValueError('Alias target does not exist: ' + key)
    for key, definition in new_definitions.items():
        maximum = int(definition.get('max-tier', 60))
        for tier in range(1, maximum): curve(definition, tier)
    profiles, audit = {}, []
    files = sorted((source / 'playerdata').glob('*.yml')) if (source / 'playerdata').exists() else []
    for path in files:
        if path.is_symlink() or not UUID.fullmatch(path.stem): raise ValueError('Invalid profile filename')
        owner = str(uuid.UUID(path.stem)); original = load(path.read_text()); selected = {}; origins = {}
        for old_id, state in original.get('pets', {}).items():
            species(old_id)
            if not isinstance(state, dict): raise ValueError('Malformed pet record')
            canonical = aliases.get(old_id, old_id)
            if old_id not in definitions or canonical not in new_definitions: raise ValueError('Missing definition/mapping for owned pet ' + old_id)
            raw_tier = number(state.get('tier', state.get('level', 1)), 1, 1000)
            if raw_tier != int(raw_tier): raise ValueError('Fractional Tier')
            tier = int(raw_tier); xp = number(state.get('xp', 0)); required = curve(definitions[old_id], tier, legacy=True)
            if (required == 0 and xp != 0) or (required > 0 and xp >= required): raise ValueError(f'XP outside original curve: {owner}/{old_id}; raw input retained')
            if tier > int(new_definitions[canonical].get('max-tier', 60)): raise ValueError('Tier would be clamped; raise and rebalance new definition explicitly: ' + canonical)
            fraction = xp / required if required else 0.0
            rank = (tier, fraction, old_id)
            origins.setdefault(canonical, []).append({'source_id':old_id,'tier':tier,'raw_xp':xp,'normalized_progress':fraction})
            if canonical not in selected or rank > selected[canonical][0]: selected[canonical] = (rank, state)
        pets = {}
        for canonical, (rank, state) in selected.items():
            tier, fraction, old_id = rank; required = curve(new_definitions[canonical], tier)
            pets[canonical] = {'tier':tier, 'xp':0.0 if required == 0 else min(math.nextafter(float(required), 0), fraction * required),
                'instance-id':str(uuid.uuid5(uuid.NAMESPACE_URL, f'AbyssalDominionPets:migration:{owner}:{canonical}')),
                'rescue-until':int(number(state.get('rescue-until', 0))), 'cooldowns':{},
                'claims':sorted(set(state.get('claims', [])) | {f'tier:{n}' for n in range(1,tier+1)})}
            for origin in origins[canonical]:
                old = original['pets'][origin['source_id']]
                for key, deadline in old.get('cooldowns', {}).items():
                    first, separator, tail = key.partition('/'); key = aliases.get(first, first) + separator + tail
                    pets[canonical]['cooldowns'][key] = max(pets[canonical]['cooldowns'].get(key, 0), int(number(deadline, 0, 2**63-1)))
                pets[canonical]['rescue-until'] = max(pets[canonical]['rescue-until'], int(number(old.get('rescue-until',0),0,2**63-1)))
        limit = int(number(slot_limits.get(owner, config['pet-slots']['default']), 0, config['pet-slots']['max']))
        active = []
        for old in original.get('active', []):
            canonical = aliases.get(old, old)
            if canonical in pets and canonical not in active and len(active) < limit: active.append(canonical)
        tiering = original.get('tiering', {})
        preference = boolean(tiering.get('preference', config['tiering']['default-player-enabled']))
        state = {'schema-version':2,'name':original.get('name','Unknown'),'hidden':boolean(original.get('hidden',False)),
                 'tiering':{'preference':preference},'session-open':False,'owner-rescue-until':int(number(original.get('owner-rescue-until',0),0,2**63-1)),
                 'cooldowns':original.get('cooldowns', {}),'active':active,'pets':pets}
        if 'admin-override' in tiering and tiering['admin-override'] is not None: state['tiering']['admin-override'] = boolean(tiering['admin-override'])
        profiles[owner] = state; audit.append({'uuid':owner,'selection':origins,'active':active,'slot_limit_applied':limit})
    if not slots_path: warnings.append('Offline permissions are unavailable: active list conservatively uses configured default slots. Supply --slot-limits for a UUID->limit snapshot; runtime rechecks permissions on join.')
    return {'config':config,'aliases':aliases,'definitions':new_definitions,'old_definitions':{k:definitions[k] for k in LEGACY},
            'old_paths':{k:str(v) for k,v in paths_by_id.items() if k in LEGACY},'profiles':profiles,'audit':audit,'warnings':warnings}


def metadata(db, key):
    try:
        row = db.execute('SELECT value FROM meta WHERE key=?', (key,)).fetchone(); return row[0] if row else None
    except sqlite3.DatabaseError: return None


def completed(data, journal):
    if not (data / 'pets.db').exists(): raise ValueError('Completed journal has no matching database; restore/reconcile the backup')
    with sqlite3.connect('file:' + str(data / 'pets.db') + '?mode=ro', uri=True) as db:
        if metadata(db, 'migration-id') != journal['id']: raise ValueError('Database/journal migration identity mismatch')
    return {'status':'already-complete','migration_id':journal['id'],'reimported':False,'backup':journal['backup']}


def execute(args):
    data = args.data_dir.resolve(strict=True); jar = args.old_jar.resolve(strict=True); defaults = args.defaults_dir.resolve(strict=True)
    if not data.is_dir() or data == defaults or data in defaults.parents or defaults in data.parents:
        raise ValueError('Data/default resources must be separate directories')
    journal_path = data / JOURNAL
    journal = json.loads(journal_path.read_text()) if journal_path.exists() else None
    if journal and journal['state'] == 'complete': return completed(data, journal)
    process_guard(data)
    resource_hash = hashlib.sha256(''.join(str(p.relative_to(defaults))+digest(p) for p in sorted(defaults.rglob('*')) if p.is_file()).encode()).hexdigest()
    if journal:
        if journal['resources_sha256'] != resource_hash or journal['old_jar_sha256'] != digest(jar): raise ValueError('Resume requires matching original JAR and release defaults')
        backup = Path(journal['backup']); source = backup / 'data'
        if not (backup / 'manifest.json').is_file(): raise ValueError('Incomplete backup; no migration mutation is permitted')
    else:
        source = data; backup = None
        if (data / 'pets.db').exists(): raise ValueError('Existing authoritative database has no matching migration journal; import refused')
    plan = make_plan(source, jar, defaults, args.aliases, args.slot_limits)
    summary = {'status':'dry-run','profile_count':len(plan['profiles']),'legacy_alias_count':len(LEGACY),
               'canonical_pet_count':len(plan['definitions']),'warnings':plan['warnings'],'profiles':plan['audit']}
    if not args.apply: return summary
    if not args.stopped_server_confirmed: raise ValueError('--apply requires --stopped-server-confirmed; the legacy runtime has no migration lock')
    with (data / '.pets-runtime.lock').open('a+b') as runtime_lock:
        fcntl.lockf(runtime_lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        if journal is None:
            files = [p for p in sorted(data.rglob('*')) if p.is_file() and p.name != '.pets-runtime.lock']
            if any(p.is_symlink() for p in data.rglob('*')): raise ValueError('Symlinked source data requires manual backup/review')
            hashes = {str(p.relative_to(data)):digest(p) for p in files}
            token = hashlib.sha256(json.dumps([hashes,digest(jar),resource_hash,plan['aliases']],sort_keys=True).encode()).hexdigest()
            backup = (args.backup_dir or data.parent / (data.name+'-backup-'+token[:12])).resolve()
            if backup == data or data in backup.parents: raise ValueError('Backup must be outside the data directory')
            if backup.exists(): raise ValueError('Backup destination already exists without journal; inspect it instead of overwriting')
            backup.mkdir(parents=True, mode=0o700)
            shutil.copytree(data, backup / 'data', ignore=shutil.ignore_patterns('.pets-runtime.lock'))
            shutil.copy2(jar, backup / 'AbyssalDominionPets-legacy.jar')
            for relative, expected in hashes.items():
                if digest(backup / 'data' / relative) != expected: raise ValueError('Backup verification failed')
            atomic(backup / 'manifest.json', json.dumps({'files':hashes,'old_jar_sha256':digest(jar),'resources_sha256':resource_hash},indent=2))
            journal = {'id':token,'state':'backed-up','backup':str(backup),'old_jar_sha256':digest(jar),'resources_sha256':resource_hash}
            atomic(journal_path,json.dumps(journal,indent=2))
        stage = data / ('.migration-stage-' + journal['id'][:12]); stage.mkdir(exist_ok=True)
        write_yaml(stage / 'config.yml', plan['config']); write_yaml(stage / 'aliases.yml', {'schema-version':2,'aliases':plan['aliases']})
        old_messages = load((source / 'messages.yml').read_text()) if (source / 'messages.yml').exists() else {}
        messages = merge(old_messages,load((defaults / 'messages.yml').read_text()))
        write_yaml(stage / 'messages.yml', messages)
        for key, value in plan['definitions'].items(): write_yaml(stage / 'pets' / (key+'.yml'), value)
        for key, value in plan['old_definitions'].items(): write_yaml(stage / 'legacy-definitions' / (key+'.yml'), value)
        atomic(stage / 'migration-report.json', json.dumps(summary,indent=2))
        staged_db = stage / 'pets.db'
        if staged_db.exists(): staged_db.unlink()  # Only the deterministic uninstalled staging DB.
        with sqlite3.connect(staged_db) as db:
            db.executescript('PRAGMA synchronous=FULL; CREATE TABLE profiles(uuid TEXT PRIMARY KEY,revision INTEGER NOT NULL,data TEXT NOT NULL); CREATE TABLE eggs(serial TEXT PRIMARY KEY,payload TEXT NOT NULL,state TEXT NOT NULL,owner_uuid TEXT,created INTEGER NOT NULL); CREATE TABLE meta(key TEXT PRIMARY KEY,value TEXT NOT NULL); CREATE TABLE reward_claims(instance TEXT NOT NULL,claim TEXT NOT NULL,owner_uuid TEXT NOT NULL,PRIMARY KEY(instance,claim)); PRAGMA user_version=2;')
            db.executemany('INSERT INTO profiles(uuid,revision,data) VALUES(?,1,?)', [(owner,yaml.safe_dump(value,sort_keys=False)) for owner,value in plan['profiles'].items()])
            db.execute('INSERT INTO meta(key,value) VALUES(?,?)',('migration-id',journal['id'])); db.commit()
        journal['state'] = 'staged'; atomic(journal_path,json.dumps(journal,indent=2))
        if args.stage_only: return {**summary,'status':'staged','backup':str(backup),'migration_id':journal['id']}
        for old, relative in plan['old_paths'].items():
            target = data / relative
            if target.exists():
                archive = data / 'legacy-definitions' / 'original-paths' / relative; archive.parent.mkdir(parents=True,exist_ok=True); os.replace(target,archive)
        for path in sorted(stage.rglob('*')):
            if not path.is_file() or path.name == 'pets.db': continue
            target = data / path.relative_to(stage); target.parent.mkdir(parents=True,exist_ok=True); os.replace(path,target)
        if (data / 'pets.db').exists():
            with sqlite3.connect('file:'+str(data / 'pets.db')+'?mode=ro',uri=True) as db:
                if metadata(db,'migration-id') != journal['id']: raise ValueError('Refusing to replace an unrelated database')
        else: os.replace(staged_db,data / 'pets.db')
        journal['state'] = 'complete'; atomic(journal_path,json.dumps(journal,indent=2))
        return {**summary,'status':'complete','backup':str(backup),'migration_id':journal['id'],'rollback_requires_matching_snapshot':True}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data-dir',type=Path,required=True); parser.add_argument('--old-jar',type=Path,required=True)
    parser.add_argument('--defaults-dir',type=Path,default=ROOT/'src/main/resources')
    parser.add_argument('--aliases',type=Path); parser.add_argument('--slot-limits',type=Path); parser.add_argument('--backup-dir',type=Path)
    modes=parser.add_mutually_exclusive_group(); modes.add_argument('--apply',action='store_true'); modes.add_argument('--dry-run',action='store_true')
    parser.add_argument('--stopped-server-confirmed',action='store_true'); parser.add_argument('--stage-only',action='store_true')
    parser.add_argument('--report',type=Path)
    args = parser.parse_args()
    try:
        result=execute(args); output=json.dumps(result,indent=2)
        if args.report:
            if args.data_dir.resolve() == args.report.resolve() or args.data_dir.resolve() in args.report.resolve().parents:
                raise ValueError('Explicit report path must be outside the data directory')
            atomic(args.report,output+'\n')
        print(output)
    except (ValueError,OSError,KeyError,TypeError,sqlite3.DatabaseError,yaml.YAMLError,zipfile.BadZipFile,OverflowError,ZeroDivisionError) as error:
        parser.exit(2,f'Migration refused without silent data normalization: {error}\n')

if __name__ == '__main__': main()
