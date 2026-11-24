#!/usr/bin/env python3
"""Generate registry-free validation symbols from the exact compile API.

Usage: python3 tools/update-sound-symbols.py /path/to/paper-api.jar
The Java interface is inspected by javap, never initialized or executed.
"""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('paper_api', type=Path)
    args = parser.parse_args()
    jar = args.paper_api.resolve(strict=True)
    result = subprocess.run(['javap', '-classpath', str(jar), '-p', 'org.bukkit.Sound'],
                            capture_output=True, text=True, check=True)
    symbols = sorted(set(re.findall(r'public static final org\.bukkit\.Sound ([A-Z0-9_]+);', result.stdout)))
    if not symbols:
        raise SystemExit('No Sound symbols: check exact target API and javap toolchain')
    target = Path(__file__).resolve().parents[1] / 'src/main/resources/sound-symbols.txt'
    target.write_text('# Generated from ' + jar.name + '\n# API SHA-256: ' +
                      hashlib.sha256(jar.read_bytes()).hexdigest() + '\n' +
                      '\n'.join(symbols) + '\n', encoding='utf-8')
    print(f'{len(symbols)} API symbols written to {target}')


if __name__ == '__main__':
    main()
