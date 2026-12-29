#!/usr/bin/env python3
"""Run a Cinnabar core smoke test or host a disposable MOT server for client MCP."""

import argparse
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import sys
import tempfile
import time

SCRIPTS = Path(__file__).resolve().parent
ROOT = SCRIPTS.parents[3]
JAR = ROOT / 'target/Nukkit-MOT-SNAPSHOT.jar'


def configure(directory, *, smoke=False):
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    (directory / 'server.properties').write_text(f'''server-ip=127.0.0.1
server-port={port}
xbox-auth=false
enable-query=false
language=eng
level-type=flat
view-distance=8
''')
    # 冒烟测试逐字节对比地面，雷击会在超平坦世界留下火。/ Lightning can change the bytes compared by the smoke test.
    (directory / 'nukkit-mot.yml').write_text(f'''network-settings:
  nethernet:
    enabled: false
custom-block-settings:
  auto-download-vanilla-palette: false
world-settings:
  nether: false
  end: false
  do-not-tick-worlds: {"[world]" if smoke else "[]"}
debug-settings:
  automatic-bug-report: false
  update-notifications: false
  bstats-metrics: false
''')
    return port


def compile_probe(core, directory):
    overlay = directory / 'overlay.json'
    virtual = core / 'proxy/mot_smoke_test.go'
    overlay.write_text(json.dumps({'Replace': {str(virtual): str(SCRIPTS / virtual.name)}}))
    binary = directory / 'mot.test'
    subprocess.run(['go', 'test', '-mod=readonly', '-overlay', overlay, '-c', '-o', binary,
                    './proxy'], cwd=core, env={**os.environ, 'GOWORK': 'off'}, check=True, timeout=300)
    return binary


def wait_ready(server, log):
    deadline = time.monotonic() + 90
    while server.poll() is None:
        if 'For help, type "help"' in log.read_text(errors='replace'):
            return
        if time.monotonic() >= deadline:
            raise TimeoutError('MOT startup timed out')
        time.sleep(0.2)
    raise RuntimeError(f'MOT exited before startup (exit {server.returncode})')


def stop(server):
    try:
        server.stdin.write('stop\n')
        server.stdin.flush()
        if server.wait(timeout=20) != 0:
            raise RuntimeError(f'MOT shutdown failed (exit {server.returncode})')
    finally:
        if server.poll() is None:
            server.kill()
            server.wait()


def console(server):
    for line in sys.stdin:
        if line.strip() == 'stop':
            return
        server.stdin.write(line)
        server.stdin.flush()


def run(directory, binary):
    port = configure(directory, smoke=binary is not None)
    log = directory / 'console.log'
    command = ['java', '-Dterminal.jline=false', '-jar', JAR]
    with log.open('w') as output:
        server = subprocess.Popen(command, cwd=directory, stdin=subprocess.PIPE, text=True,
                                  stdout=output, stderr=subprocess.STDOUT)
    try:
        wait_ready(server, log)
        print(f'MOT ready 127.0.0.1:{port}  log={log}', flush=True)
        if binary is None:
            console(server)
        else:
            subprocess.run([binary, '-test.v', '-test.run=^TestMOTSmoke$', '-test.timeout=30s'],
                           env={**os.environ, 'MOT_PORT': str(port)}, cwd=directory,
                           check=True, timeout=40)
        if server.poll() is not None:
            raise RuntimeError(f'MOT exited unexpectedly (exit {server.returncode})')
    finally:
        try:
            if server.poll() is None:
                stop(server)
        finally:
            text = re.sub(r'\x1b(?:\[[0-9;]*m|\][^\x07]*\x07)', '', log.read_text(errors='replace'))
            print('\n'.join(text.splitlines()[-30:]), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server', action='store_true', help='serve until stop or EOF for MCP')
    args = parser.parse_args()
    if not JAR.is_file():
        parser.error('Build MOT first with mvn package -Pskip-tests')
    cinnabar = Path(os.environ.get('CINNABAR_DIR', ROOT.parent / 'cinnabar')).resolve()
    manifest = cinnabar / 'assets/bedrock-target.json'
    if not manifest.is_file():
        parser.error(f'Missing {manifest}. Clone the official source (PolyForm Noncommercial) outside this repository:\n'
                     f'  git clone --branch v0.3.5 --depth 1 https://github.com/cinnabar-mc/cinnabar.git {ROOT.parent / "cinnabar"}\n'
                     'Set CINNABAR_DIR to use another checkout.')
    target = json.loads(manifest.read_text())
    print(f"Cinnabar {target['game_version']} wire={target['wire_protocol']}  MOT={JAR}", flush=True)
    with tempfile.TemporaryDirectory(prefix='mot-cinnabar-') as tmp:
        directory = Path(tmp)
        binary = None if args.server else compile_probe(cinnabar / 'core', directory)
        run(directory, binary)


if __name__ == '__main__':
    main()
