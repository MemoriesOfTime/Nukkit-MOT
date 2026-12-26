#!/usr/bin/env python3
"""Check NetEase login and HUD with mcpy, or serve a disposable MOT world."""

import argparse
from contextlib import contextmanager
import json
import os
import re
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[4]
JAR = ROOT / 'target/Nukkit-MOT-SNAPSHOT.jar'
HUD = """import mod.client.extraClientApi as api, gui
_result = api.GetLevelId() not in (None, -1, '-1') and gui.get_top_screen() == 'hud_screen'
"""


def configure(directory):
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    (directory / 'server.properties').write_text(f"""server-ip=127.0.0.1
server-port={port}
xbox-auth=false
enable-query=false
language=eng
level-type=flat
view-distance=8
""", encoding='utf-8')
    (directory / 'nukkit-mot.yml').write_text("""netease-settings:
  client-support: true
  only-allow-netease-client: true
network-settings:
  nethernet:
    enabled: false
custom-block-settings:
  auto-download-vanilla-palette: false
world-settings:
  nether: false
  end: false
debug-settings:
  automatic-bug-report: false
  update-notifications: false
  bstats-metrics: false
""", encoding='utf-8')
    return port


def wait_for(server, log, marker):
    deadline = time.monotonic() + 90
    while server.poll() is None:
        if marker in log.read_text(encoding='utf-8', errors='replace'):
            return
        if time.monotonic() >= deadline:
            raise TimeoutError(f'MOT did not report {marker!r}')
        time.sleep(0.25)
    raise RuntimeError(f'MOT exited unexpectedly (exit {server.returncode})')


def shutdown(server):
    try:
        server.stdin.write('stop\n')
        server.stdin.flush()
        if server.wait(timeout=30):
            raise RuntimeError(f'MOT shutdown failed (exit {server.returncode})')
    finally:
        if server.poll() is None:
            server.kill()
            server.wait()


@contextmanager
def mot(directory):
    port = configure(directory)
    log = directory / 'console.log'
    with log.open('w') as output:
        server = subprocess.Popen(['java', '-Dterminal.jline=false', '-jar', JAR],
                                  cwd=directory, stdin=subprocess.PIPE, text=True,
                                  stdout=output, stderr=subprocess.STDOUT)
    try:
        wait_for(server, log, 'For help, type "help"')
        yield server, log, port
        if server.poll() is not None:
            raise RuntimeError(f'MOT exited unexpectedly (exit {server.returncode})')
    finally:
        try:
            if server.poll() is None:
                shutdown(server)
        finally:
            lines = log.read_text(encoding='utf-8', errors='replace').splitlines()
            tail = re.sub(r'\x1b(?:\[[0-9;]*m|\][^\x07]*\x07)', '', '\n'.join(lines[-30:]))
            print(tail.replace(str(directory.resolve()), '<world-dir>'), flush=True)


def mcpy(project, *args):
    command = ['mcpy', '--local', '--project', project, '--non-interactive', *args, '--json']
    result = subprocess.run(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                            env={**os.environ, 'PYTHONIOENCODING': 'utf-8'}, timeout=180)
    data = json.loads(result.stdout)
    if result.returncode:
        data['ok'] = False
    return data


def check(command, data):
    if not data.get('ok'):
        raise RuntimeError(f"mcpy {command}: {data.get('error')} {data.get('hint') or ''}")


def wait_for_hud(project, session):
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        probe = mcpy(project, 'runtime', 'py', '--session', session, '--side', 'client', '--code', HUD)
        if probe.get('state') != 'unavailable':
            check('runtime py', probe)
            if probe['state'] != 'completed':
                raise RuntimeError(f"Unexpected HUD probe state: {probe['state']}")
            if probe['value'] is True:
                return
        time.sleep(1)
    raise TimeoutError(f"Client did not reach the HUD (last probe: {probe.get('state')})")


def smoke(server, log, port):
    # Keep the project available for status/stop if a detached launch loses its reply.
    project = Path(tempfile.mkdtemp(prefix='mot-mcpy-session-'))
    session = None
    try:
        started = mcpy(project, 'connect', '127.0.0.1', '--port', str(port),
                       '--player-name', 'MotProbe', '--background', '--detach')
        session = started.get('session')
        check('connect', started)
        if not session:
            raise RuntimeError('Missing mcpy session ID, check status --list')
        print(f"MotProbe engine={started.get('engine_version')}", flush=True)
        wait_for(server, log, 'MotProbe joined the game')
        wait_for_hud(project, session)
    finally:
        cleanup(project, session)


def cleanup(project, session):
    try:
        if session:
            stopped = mcpy(project, 'stop', '--session', session)
            check('stop', stopped)
            if stopped.get('state') != 'exited':
                raise RuntimeError('mcpy did not confirm exit')
            shutil.rmtree(project)
    finally:
        if project.exists():
            print(f'Check mcpy status --list with --project "{project}"', file=sys.stderr)


def console(server):
    for line in sys.stdin:
        if line.strip() == 'stop':
            return
        server.stdin.write(line)
        server.stdin.flush()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server', action='store_true', help='serve until stop or EOF without starting mcpy')
    args = parser.parse_args()
    if not JAR.is_file():
        parser.error('Build MOT first with mvn package -Pskip-tests')
    if not args.server and not shutil.which('mcpy'):
        parser.error('Install mcpywrap and put mcpy on PATH')
    with tempfile.TemporaryDirectory(prefix='mot-netease-') as tmp, mot(Path(tmp)) as (server, log, port):
        if args.server:
            print(f'MOT ready 127.0.0.1:{port}  log={log}', flush=True)
            console(server)
        else:
            smoke(server, log, port)
    if not args.server:
        print('PASS NetEase join and client HUD')


if __name__ == '__main__':
    main()
