import importlib.util
from pathlib import Path
import unittest
import os
import subprocess
import tempfile
from unittest.mock import patch
import json
import time

NGINX_IMAGE = 'nginx:1.28.3-alpine@sha256:a8b39bd9cf0f83869a2162827a0caf6137ddf759d50a171451b335cecc87d236'
spec = importlib.util.spec_from_file_location('exemption', Path(__file__).parents[1] / 'nginx-exemption.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class ExemptionTest(unittest.TestCase):
    source = module.ORIGINAL + '\nlimit_req_zone $oauth zone=oauth:10m rate=10r/m;\nserver {\n' \
        'add_header Referrer-Policy strict-origin-when-cross-origin always;\n' \
        'location /api/ { limit_req zone=catchnext_api_per_ip burst=20 nodelay; }\n}'

    def test_exact_address_and_oauth_preservation(self):
        result = module.transform(self.source, '172.30.1.9')
        self.assertEqual(module.runtime_rule('172.30.1.9'),
                         'if ($remote_addr = 172.30.1.9) { set $catchnext_loadtest_client 1; }\n')
        self.assertIn('include /run/catchnext-loadtest-nginx/*.conf;', result)
        self.assertNotIn('172.30.1.9', result)
        self.assertNotIn('geo $catchnext_loadtest_client', result)
        self.assertIn('set $catchnext_loadtest_client 0;', result)
        self.assertIn('default $binary_remote_addr;', result)
        self.assertIn('limit_req_zone $oauth zone=oauth:10m rate=10r/m;', result)
        self.assertIn('X-Catchnext-Loadtest-Exempt', result)
        self.assertIn(module.ORIGINAL, result)
        self.assertIn('limit_req zone=catchnext_loadtest_api_per_ip burst=20 nodelay;', result)

    def test_rejects_public_loopback_network_and_injection(self):
        for address in ['8.8.8.8', '127.0.0.1', '0.0.0.0', '192.0.2.1', '172.30.1.0/24', '172.30.1.9; default 1;']:
            with self.subTest(address=address), self.assertRaises(ValueError):
                module.transform(self.source, address)

    def test_rejects_unknown_or_already_modified_configuration(self):
        with self.assertRaises(ValueError):
            module.transform('unrelated config', '172.30.1.9')
        with self.assertRaises(ValueError):
            module.transform(module.transform(self.source, '172.30.1.9'), '172.30.1.9')

    def test_failed_restore_reload_can_be_retried(self):
        with tempfile.TemporaryDirectory() as directory:
            state = Path(directory)
            target = state / 'target.conf'
            original = self.source.encode()
            modified = module.transform(self.source, '172.30.1.9').encode()
            target.write_bytes(modified)
            (state / 'original.conf').write_bytes(original)
            (state / 'client.conf').write_text(module.runtime_rule('172.30.1.9'))
            (state / 'active.json').write_text(json.dumps({
                'original': module.digest(original), 'modified': module.digest(modified)}))
            with patch.object(module, 'STATE', state), patch.object(module, 'RUNTIME', state), \
                 patch.object(module, 'TARGET', target), patch.object(module.subprocess, 'run'), \
                 patch.object(module, 'run', side_effect=[None, RuntimeError('reload failed')]):
                with self.assertRaises(RuntimeError):
                    module.restore()
            self.assertEqual(target.read_bytes(), original)
            self.assertTrue((state / 'active.json').exists())
            self.assertFalse((state / 'client.conf').exists())
            with patch.object(module, 'STATE', state), patch.object(module, 'RUNTIME', state), \
                 patch.object(module, 'TARGET', target), patch.object(module.subprocess, 'run'), patch.object(module, 'run'):
                module.restore()
            self.assertFalse((state / 'active.json').exists())

    def test_restore_never_overwrites_an_unrelated_configuration_change(self):
        with tempfile.TemporaryDirectory() as directory:
            state = Path(directory)
            target = state / 'target.conf'
            target.write_bytes(b'unrelated configuration')
            (state / 'original.conf').write_bytes(b'original')
            (state / 'client.conf').write_text(module.runtime_rule('172.30.1.9'))
            (state / 'active.json').write_text(json.dumps({
                'original': module.digest(b'original'), 'modified': module.digest(b'modified')}))
            with patch.object(module, 'STATE', state), patch.object(module, 'RUNTIME', state), \
                 patch.object(module, 'TARGET', target), patch.object(module, 'run') as run:
                with self.assertRaisesRegex(RuntimeError, 'manual reconciliation'):
                    module.restore()
                self.assertEqual(run.call_count, 2)
            self.assertFalse((state / 'client.conf').exists())
            self.assertEqual(target.read_bytes(), b'unrelated configuration')

    @unittest.skipUnless(os.environ.get('RUN_NGINX_DOCKER') == 'yes', 'opt-in Docker syntax check')
    def test_nginx_accepts_the_generated_configuration(self):
        with tempfile.TemporaryDirectory(prefix='nginx-loadtest-check-') as directory:
            config = Path(directory) / 'nginx.conf'
            source = self.source.replace('limit_req_zone $oauth zone=oauth:10m rate=10r/m;',
                                         'limit_req_zone $binary_remote_addr zone=oauth:10m rate=10r/m;')
            config.write_text('events {}\nhttp {\n' + module.transform(source, '172.30.1.9') + '\n}\n')
            rules = Path(directory) / 'rules'
            rules.mkdir()
            for mode in ('enabled', 'removed', 'reboot'):
                rule = rules / 'client.conf'
                if mode == 'enabled':
                    rule.write_text(module.runtime_rule('172.30.1.9'))
                else:
                    rule.unlink(missing_ok=True)
                command = ['docker', 'run', '--rm', '--network', 'none',
                           '--mount', f'type=bind,source={config},target=/tmp/test.conf,readonly']
                if mode != 'reboot':
                    command += ['--mount', f'type=bind,source={rules},target=/run/catchnext-loadtest-nginx,readonly']
                result = subprocess.run(command + [NGINX_IMAGE, 'nginx', '-t', '-c', '/tmp/test.conf'],
                                        capture_output=True, text=True, timeout=60)
                self.assertEqual(result.returncode, 0, f'{mode}: {result.stderr}')

    @unittest.skipUnless(os.environ.get('RUN_NGINX_DOCKER') == 'yes', 'opt-in Docker HTTP check')
    def test_real_requests_and_restore_after_unrelated_edit(self):
        # Isolated Nginx only: no production config, published ports, or real API traffic.
        with tempfile.TemporaryDirectory(prefix='nginx-loadtest-http-') as directory:
            state = Path(directory)
            rules = state / 'rules'
            rules.mkdir()
            state.chmod(0o755)
            rules.chmod(0o755)
            config = state / 'nginx.conf'
            (state / 'ok.txt').write_text('ok')
            (state / 'ok.txt').chmod(0o644)
            source = module.ORIGINAL + '''
limit_req_zone $binary_remote_addr zone=oauth:10m rate=1r/s;
server {
    listen 8080;
    add_header Referrer-Policy strict-origin-when-cross-origin always;
    limit_req_status 429;
    location /api/ { limit_req zone=catchnext_api_per_ip burst=2 nodelay; alias /test/; }
    location /oauth/ { limit_req zone=oauth burst=2 nodelay; alias /test/; }
}'''
            original = 'events {}\nhttp {\n' + source + '\n}\n'
            modified = module.transform(original, '172.30.1.9')
            # Lower only the fixture's API rate so small bursts deterministically hit the limit.
            modified = modified.replace('rate=10r/s;', 'rate=1r/s;')
            config.write_text(modified)
            container = subprocess.check_output([
                'docker', 'run', '-d', '--entrypoint', 'nginx',
                '--mount', f'type=bind,source={state},target=/test,readonly',
                '--mount', f'type=bind,source={rules},target=/run/catchnext-loadtest-nginx,readonly',
                NGINX_IMAGE, '-c', '/test/nginx.conf', '-g', 'daemon off;'], text=True).strip()
            self.assertRegex(container, r'^[0-9a-f]{64}$')
            try:
                address = subprocess.check_output(['docker', 'inspect', '--format',
                    '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}', container], text=True).strip()
                (rules / 'client.conf').write_text(module.runtime_rule(address))

                def nginx(*args):
                    subprocess.run(['docker', 'exec', container, 'nginx', '-c', '/test/nginx.conf', *args],
                                   check=True, capture_output=True, text=True, timeout=15)

                def request(host, path='api'):
                    # BusyBox wget hides response headers on 429; read the raw HTTP response.
                    response = subprocess.run(['docker', 'exec', '-i', container, 'busybox', 'nc',
                        '-w', '3', host, '8080'], input=f'GET /{path}/ok.txt HTTP/1.0\r\nHost: fixture\r\n\r\n'.encode(),
                        capture_output=True, timeout=10, check=True)
                    return (response.stdout + response.stderr).decode()

                def await_header(value):
                    for _ in range(30):
                        response = request(address)
                        if f'X-Catchnext-Loadtest-Exempt: {value}' in response:
                            return
                        time.sleep(0.1)
                    self.fail(f'Expected exemption header {value}: {response}')

                nginx('-t')
                nginx('-s', 'reload')
                await_header(1)
                for _ in range(6):
                    self.assertIn('200 OK', request(address))
                limited = [request('127.0.0.1') for _ in range(6)]
                self.assertTrue(any('429' in response for response in limited), limited)
                self.assertTrue(all('X-Catchnext-Loadtest-Exempt: 0' in response for response in limited), limited)
                oauth = [request(address, 'oauth') for _ in range(6)]
                self.assertTrue(any('429' in response for response in oauth), oauth)

                (state / 'original.conf').write_text(original)
                (state / 'active.json').write_text(json.dumps({
                    'original': module.digest((state / 'original.conf').read_bytes()),
                    'modified': module.digest(config.read_bytes())}))
                unrelated = config.read_bytes() + b'\n# unrelated operator edit\n'
                config.write_bytes(unrelated)

                def real_nginx_run(*args):
                    if args == ('/usr/sbin/nginx', '-t'):
                        nginx('-t')
                    elif args == ('/usr/bin/systemctl', 'reload', 'nginx'):
                        nginx('-s', 'reload')
                    else:
                        self.fail(f'Unexpected operating command: {args}')

                with patch.object(module, 'STATE', state), patch.object(module, 'RUNTIME', rules), \
                     patch.object(module, 'TARGET', config), patch.object(module, 'run', side_effect=real_nginx_run):
                    with self.assertRaisesRegex(RuntimeError, 'manual reconciliation'):
                        module.restore()
                self.assertEqual(config.read_bytes(), unrelated)
                self.assertFalse((rules / 'client.conf').exists())
                await_header(0)
                limited = [request(address) for _ in range(6)]
                self.assertTrue(any('429' in response for response in limited), limited)

                # A fresh Nginx process also starts with the volatile rule absent.
                subprocess.run(['docker', 'restart', container], check=True, capture_output=True, timeout=30)
                await_header(0)

                # Once the operator reconciles the unrelated edit, normal snapshot restore
                # must reload the baseline and remove metadata. Only systemd is simulated.
                config.write_text(modified)
                real_subprocess_run = subprocess.run

                def isolated_run(command, *args, **kwargs):
                    if command == ['/usr/bin/systemctl', 'stop', module.UNIT + '.timer']:
                        return subprocess.CompletedProcess(command, 0)
                    return real_subprocess_run(command, *args, **kwargs)

                with patch.object(module, 'STATE', state), patch.object(module, 'RUNTIME', rules), \
                     patch.object(module, 'TARGET', config), patch.object(module, 'run', side_effect=real_nginx_run), \
                     patch.object(module.subprocess, 'run', side_effect=isolated_run):
                    module.restore()
                self.assertEqual(config.read_bytes(), (state / 'original.conf').read_bytes())
                self.assertFalse((state / 'active.json').exists())
                for _ in range(30):
                    response = request(address)
                    if 'X-Catchnext-Loadtest-Exempt' not in response and 'HTTP/1.1' in response:
                        break
                    time.sleep(0.1)
                else:
                    self.fail(f'Baseline header still present after restore: {response}')
            finally:
                subprocess.run(['docker', 'rm', '-f', container], check=True, capture_output=True, timeout=30)


if __name__ == '__main__':
    unittest.main()
