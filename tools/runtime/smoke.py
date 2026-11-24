#!/usr/bin/env python3
"""Copy an exact installed Paper runtime into a marked, loopback-only test workspace.

Never reads production worlds/configuration/plugins, except the explicitly supplied
new plugin/PAPI artifacts and the existing EULA acceptance for this same server.
All console commands and output are retained. No RCON credentials are required.
"""
import argparse
import fcntl
import hashlib
import json
from pathlib import Path
import queue
import shutil
import socket
import subprocess
import threading
import time


def paths(source, work):
    source, work = source.resolve(), work.resolve()
    if source == work or source in work.parents or work in source.parents:
        raise ValueError('Test workspace and source server must not overlap')
    if not (source / 'server.jar').is_file():
        raise ValueError('Source server.jar is missing')
    accepted = ''
    for line in (source / 'eula.txt').read_text().splitlines():
        if line.strip().startswith('eula='):
            accepted = line.strip().split('=', 1)[1].lower()
    if accepted != 'true':
        raise ValueError('The existing user must accept the exact server EULA first')
    if work.exists() and not (work / '.pets-smoke-owned').is_file():
        raise ValueError('Refusing to modify an unmarked existing directory')
    return source, work


def run(args):
    source, work = paths(args.source_server, args.work_dir)
    if args.plan:
        print(json.dumps({'source_server': str(source), 'work_dir': str(work),
                          'copy': ['server.jar', 'libraries', 'versions', 'cache'],
                          'bind': '127.0.0.1', 'production_writes': False}))
        return
    work.mkdir(parents=True, exist_ok=True)
    with (work / '.pets-smoke.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        (work / '.pets-smoke-owned').write_text('AbyssalDominionPets isolated smoke workspace\n')
        if not (work / 'server.jar').exists():
            shutil.copy2(source / 'server.jar', work / 'server.jar')
            for name in ('libraries', 'versions', 'cache'):
                if (source / name).is_dir():
                    shutil.copytree(source / name, work / name, dirs_exist_ok=True)
        (work / 'eula.txt').write_text('eula=true\n')
        if args.prepare_only:
            print(json.dumps({'prepared': str(work)})); return
        if not args.plugin_jar or not args.plugin_jar.is_file():
            raise ValueError('--plugin-jar must name the newly built artifact')
        plugins = work / 'plugins'; plugins.mkdir(exist_ok=True)
        shutil.copy2(args.plugin_jar, plugins / 'AbyssalDominionPets-2.0.0.jar')
        papi = plugins / 'PlaceholderAPI.jar'
        if args.papi_jar:
            shutil.copy2(args.papi_jar, papi)
        elif papi.exists():
            papi.unlink()  # Only this script's explicitly named optional test artifact.
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0)); port = sock.getsockname()[1]
        (work / 'server.properties').write_text('\n'.join([
            'server-ip=127.0.0.1', f'server-port={port}', 'online-mode=true',
            'enable-rcon=false', 'enable-query=false', 'enable-status=true',
            'enable-management-server=false', 'max-players=2', 'view-distance=2',
            'simulation-distance=2', 'spawn-protection=0', 'level-name=smoke-world',
            'level-type=minecraft:flat', 'generate-structures=false',
            'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:plains"}',
            'motd=AbyssalDominionPets isolated verification', 'pause-when-empty-seconds=-1',
        ]) + '\n')
        log = work / ('console-papi.log' if args.papi_jar else 'console-base.log')
        command = [str(args.java), '-Xms256M', '-Xmx1536M', '--enable-native-access=ALL-UNNAMED',
                   '-jar', 'server.jar', '--nogui']
        proc = subprocess.Popen(command, cwd=work, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, text=True, bufsize=1)
        lines, events = [], queue.Queue()
        def reader():
            for line in proc.stdout:
                events.put(line)
        threading.Thread(target=reader, daemon=True).start()
        ready, commands_sent, stop_sent = False, False, False
        start, command_at = time.monotonic(), None
        commands = ['abyssalpets version', 'abyssalpets validate', 'abyssalpets list',
                    'abyssalpets reload', 'apets version', 'adpets version', 'pets']
        timed_out = False
        with log.open('w') as output:
            while proc.poll() is None or not events.empty():
                try:
                    line = events.get(timeout=.2); lines.append(line); output.write(line); output.flush()
                    if 'Done (' in line and 'For help' in line:
                        ready = True
                except queue.Empty:
                    pass
                if ready and not commands_sent:
                    proc.stdin.write('\n'.join(commands) + '\n'); proc.stdin.flush()
                    commands_sent, command_at = True, time.monotonic()
                if commands_sent and not stop_sent and time.monotonic() - command_at > 8:
                    proc.stdin.write('stop\n'); proc.stdin.flush(); stop_sent = True
                if time.monotonic() - start > args.timeout:
                    timed_out = True
                    if proc.poll() is None:
                        proc.stdin.write('stop\n'); proc.stdin.flush()
                        try: proc.wait(timeout=30)
                        except subprocess.TimeoutExpired: proc.terminate()
                    break
        try: exit_code = proc.wait(timeout=30)
        except subprocess.TimeoutExpired:
            proc.kill(); exit_code = proc.wait()  # Exact owned disposable process, never a production PID.
        text = ''.join(lines)
        enabled = 'enabled with 10 pets; transactional schema 2' in text
        failure = 'Pets startup rejected' in text or 'Error occurred while enabling AbyssalDominionPets' in text
        report = {'ready': ready, 'plugin_enabled': enabled, 'startup_rejected': failure,
                  'exit_code': exit_code, 'timed_out': timed_out, 'console_commands_sent': commands if commands_sent else [],
                  'log': str(log), 'papi_present': bool(args.papi_jar), 'bound_port': port,
                  'plugin_sha256': hashlib.sha256(args.plugin_jar.read_bytes()).hexdigest(),
                  'server_sha256': hashlib.sha256((work / 'server.jar').read_bytes()).hexdigest(),
                  'real_player_gameplay_tested': False}
        report_file = log.with_suffix('.json'); report_file.write_text(json.dumps(report, indent=2) + '\n')
        print(json.dumps(report, indent=2))
        if not ready or not enabled or failure or timed_out or exit_code != 0:
            raise SystemExit(1)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source-server', type=Path, required=True)
    parser.add_argument('--work-dir', type=Path, required=True)
    parser.add_argument('--plugin-jar', type=Path)
    parser.add_argument('--papi-jar', type=Path)
    parser.add_argument('--java', type=Path, default=Path(shutil.which('java') or 'java'))
    parser.add_argument('--timeout', type=int, default=240)
    parser.add_argument('--plan', action='store_true')
    parser.add_argument('--prepare-only', action='store_true')
    try:
        run(parser.parse_args())
    except (ValueError, OSError) as error:
        parser.exit(2, f'{error}\n')
