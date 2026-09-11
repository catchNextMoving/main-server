"""Build a pinned, locally hardened SSE k6; no credentials or production mounts are used."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]
REVISION = '37cc4724690d8486853de0df7ec325d04df92c5e'
PATCHED_SOURCE_SHA256 = '2c4cbc432bb353bc180e9c18243edd5bca28ee94dbd822c745ac19fc034870bb'


def run(*args, cwd=None):
    subprocess.run(args, cwd=cwd, check=True)


def builder_identity():
    # Linux bind mounts retain the runner's UID; the image's default xk6 UID cannot write them.
    # Explicit temporary Go caches also work when the UID has no passwd/home entry in the image.
    if hasattr(os, 'getuid'):
        return ['--user', f'{os.getuid()}:{os.getgid()}',
                '-e', 'GOCACHE=/tmp/weasel-go-cache', '-e', 'GOPATH=/tmp/weasel-go']
    return []


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--os', choices=('windows', 'linux'), required=True)
    args = parser.parse_args()
    directory = ROOT / 'build/loadtest-tools'
    directory.mkdir(parents=True, exist_ok=True)
    extension = directory / 'xk6-sse'
    if not extension.exists():
        run('git', '-c', 'core.autocrlf=false', 'clone', '--no-checkout',
            'https://github.com/phymbert/xk6-sse.git', str(extension))
        run('git', '-c', 'core.autocrlf=false', 'checkout', '--detach', REVISION, cwd=extension)
    actual = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=extension, text=True).strip()
    if actual != REVISION:
        raise RuntimeError(f'Expected SSE source {REVISION}; use a fresh build cache at that revision')
    patch = ROOT / 'tools/loadtest/sse-transport.patch'
    applied = subprocess.run(['git', 'apply', '--recount', '--reverse', '--check', str(patch)], cwd=extension,
                             capture_output=True).returncode == 0
    if not applied:
        run('git', 'apply', '--recount', '--check', str(patch), cwd=extension)
        run('git', 'apply', '--recount', str(patch), cwd=extension)
    changed = subprocess.check_output(['git', 'diff', '--name-only'], cwd=extension, text=True).splitlines()
    source = (extension / 'sse.go').read_bytes().replace(b'\r\n', b'\n')
    if changed != ['sse.go'] or hashlib.sha256(source).hexdigest() != PATCHED_SOURCE_SHA256:
        raise RuntimeError('SSE source differs from the reviewed transport patch')
    output = 'k6-sse.exe' if args.os == 'windows' else 'k6-sse'
    run('docker', 'run', '--rm', *builder_identity(), '-v', f'{directory}:/xk6',
        'grafana/xk6:1.4.12@sha256:905af13917e617ec946c694a3bc8eddfe8c26afa7a6b52470d02259d9dcbdb3a',
        'build', 'v2.2.0', '--os', args.os, '--arch', 'amd64',
        '--with', 'github.com/phymbert/xk6-sse=/xk6/xk6-sse', '--output', f'/xk6/{output}')
    print(directory / output)


if __name__ == '__main__':
    main()
