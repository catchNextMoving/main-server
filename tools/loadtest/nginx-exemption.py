#!/usr/bin/env python3
"""Temporary, exact private-IP exemption; run by the operator with sudo on the server."""
import argparse
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
from contextlib import contextmanager

TARGET = Path('/etc/nginx/conf.d/catchnexttrading.conf')
STATE = Path('/var/lib/catchnext-loadtest-nginx')
UNIT = 'catchnext-loadtest-nginx-restore'
RUNTIME = Path('/run/catchnext-loadtest-nginx')
ORIGINAL = 'limit_req_zone $binary_remote_addr zone=catchnext_api_per_ip:10m rate=10r/s;'


def runtime_rule(client_ip):
    address = ipaddress.ip_address(client_ip)
    networks = ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16')
    if address.version != 4 or not any(address in ipaddress.ip_network(network) for network in networks):
        raise ValueError('An exact private LAN IPv4 address is required')
    # Only set a variable in the server rewrite phase; never rewrite or proxy a request.
    return f'if ($remote_addr = {address}) {{ set $catchnext_loadtest_client 1; }}\n'


def transform(source, client_ip):
    runtime_rule(client_ip)
    if source.count(ORIGINAL) != 1 or 'catchnext_loadtest' in source:
        raise ValueError('Unexpected Nginx baseline; refusing to modify')
    block = ORIGINAL + f'''\n# Temporary load-test exemption; restored by a systemd timer.
map $catchnext_loadtest_client $catchnext_loadtest_key {{
    default $binary_remote_addr;
    1 "";
}}
limit_req_zone $catchnext_loadtest_key zone=catchnext_loadtest_api_per_ip:10m rate=10r/s;'''
    result = source.replace(ORIGINAL, block)
    rule = 'limit_req zone=catchnext_api_per_ip '
    if rule not in result:
        raise ValueError('Expected API limiting directive is absent')
    # Use a distinct shared-memory zone: changing an existing zone's key prevents reload.
    result = result.replace(rule, 'limit_req zone=catchnext_loadtest_api_per_ip ')
    marker = 'add_header Referrer-Policy strict-origin-when-cross-origin always;'
    if marker not in result:
        raise ValueError('Expected server header anchor is absent')
    # Core server-context include supports optional globs on production Nginx 1.28.
    # geo/map's special include does not. Missing /run rules (including reboot)
    # must leave the flag at zero without preventing Nginx startup or reload.
    return result.replace(marker, marker + '''
    set $catchnext_loadtest_client 0;
    include /run/catchnext-loadtest-nginx/*.conf;
    add_header X-Catchnext-Loadtest-Exempt $catchnext_loadtest_client always;''')


def run(*args):
    subprocess.run(args, check=True)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def write_atomic(path, data):
    mode = path.stat().st_mode & 0o777 if path.exists() else 0o600
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as temporary:
        temp_path = Path(temporary.name)
        try:
            temporary.write(data)
            temporary.flush()
            os.fsync(temporary.fileno())
            os.chmod(temp_path, mode)
        except BaseException:
            temp_path.unlink(missing_ok=True)
            raise
    try:
        os.replace(temp_path, path)
    finally:
        temp_path.unlink(missing_ok=True)


@contextmanager
def exclusive_state():
    import fcntl  # Linux operator tool; pure configuration tests also run on Windows.
    STATE.mkdir(mode=0o700, exist_ok=True)
    if STATE.is_symlink() or STATE.stat().st_uid != 0:
        raise RuntimeError('State directory must be root-owned and not a symlink')
    os.chmod(STATE, 0o700)
    with (STATE / 'lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        yield


def restore():
    metadata = json.loads((STATE / 'active.json').read_text())
    original = (STATE / 'original.conf').read_bytes()
    # Remove the exception even if unrelated configuration changes prevent snapshot restoration.
    (RUNTIME / 'client.conf').unlink(missing_ok=True)
    current = digest(TARGET.read_bytes())
    if digest(original) != metadata['original'] or current not in (metadata['modified'], metadata['original']):
        run('/usr/sbin/nginx', '-t')
        run('/usr/bin/systemctl', 'reload', 'nginx')
        raise RuntimeError('Configuration changed since enable; manual reconciliation required, not overwritten')
    write_atomic(TARGET, original)
    run('/usr/sbin/nginx', '-t')
    run('/usr/bin/systemctl', 'reload', 'nginx')
    (STATE / 'active.json').unlink()
    subprocess.run(['/usr/bin/systemctl', 'stop', UNIT + '.timer'], check=False)
    print('Restored the original rate limit. Original snapshot retained in root-only state directory.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['enable', 'disable'])
    parser.add_argument('--ip')
    parser.add_argument('--minutes', type=int, default=30)
    args = parser.parse_args()
    if os.geteuid() != 0:
        parser.error('Run with sudo; do not provide passwords to the agent')
    with exclusive_state():
        apply(args, parser)


def apply(args, parser):
    if args.action == 'disable':
        restore()
        return
    if not args.ip or not 1 <= args.minutes <= 60:
        parser.error('--ip and a duration of 1-60 minutes are required')
    if (STATE / 'active.json').exists():
        parser.error('An exemption is already active; disable it before starting another')
    original = TARGET.read_bytes()
    modified = transform(original.decode(), args.ip).encode()
    RUNTIME.mkdir(mode=0o700, exist_ok=True)
    if RUNTIME.is_symlink() or RUNTIME.stat().st_uid != 0:
        raise RuntimeError('Runtime directory must be root-owned and not a symlink')
    os.chmod(RUNTIME, 0o700)
    if list(RUNTIME.glob('*.conf')):
        parser.error('Unexpected runtime rules exist; refusing to broaden an exemption')
    write_atomic(STATE / 'original.conf', original)
    restore_script = STATE / 'restore.py'
    shutil.copyfile(Path(__file__).resolve(), restore_script)
    os.chmod(restore_script, 0o600)
    write_atomic(STATE / 'active.json', json.dumps({'original': digest(original), 'modified': digest(modified)}).encode())
    try:
        # Schedule first: an interrupted enable still has a bounded lifetime.
        run('/usr/bin/systemd-run', '--collect', '--unit=' + UNIT, '--on-active=' + str(args.minutes) + 'm',
            '/usr/bin/python3', str(restore_script), 'disable')
        write_atomic(RUNTIME / 'client.conf', runtime_rule(args.ip).encode())
        write_atomic(TARGET, modified)
        run('/usr/sbin/nginx', '-t')
        run('/usr/bin/systemctl', 'reload', 'nginx')
    except BaseException:
        (RUNTIME / 'client.conf').unlink(missing_ok=True)
        write_atomic(TARGET, original)
        run('/usr/sbin/nginx', '-t')
        run('/usr/bin/systemctl', 'reload', 'nginx')
        (STATE / 'active.json').unlink(missing_ok=True)
        subprocess.run(['/usr/bin/systemctl', 'stop', UNIT + '.timer'], check=False)
        raise
    print(f'Enabled for exact LAN IP {args.ip} for {args.minutes} minutes. OAuth limit is unchanged.')
    print('Verify X-Catchnext-Loadtest-Exempt: 1 from the development PC before generating load.')
    print('Do not deploy or edit Nginx while this temporary configuration is active.')


if __name__ == '__main__':
    main()
