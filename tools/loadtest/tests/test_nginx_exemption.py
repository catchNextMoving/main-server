import importlib.util
from pathlib import Path
import unittest
import os
import subprocess
import tempfile
from unittest.mock import patch
import json

spec = importlib.util.spec_from_file_location('exemption', Path(__file__).parents[1] / 'nginx-exemption.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class ExemptionTest(unittest.TestCase):
    source = module.ORIGINAL + '\nlimit_req_zone $oauth zone=oauth:10m rate=10r/m;\nserver {\n' \
        'add_header Referrer-Policy strict-origin-when-cross-origin always;\n' \
        'location /api/ { limit_req zone=catchnext_api_per_ip burst=20 nodelay; }\n}'

    def test_exact_address_and_oauth_preservation(self):
        result = module.transform(self.source, '172.30.1.9')
        self.assertEqual(module.runtime_rule('172.30.1.9'), '172.30.1.9/32 1;\n')
        self.assertIn('include /run/catchnext-loadtest-nginx/*.conf;', result)
        self.assertNotIn('172.30.1.9/32', result)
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
            for enabled in (True, False):
                rule = rules / 'client.conf'
                if enabled:
                    rule.write_text(module.runtime_rule('172.30.1.9'))
                else:
                    rule.unlink()
                result = subprocess.run(['docker', 'run', '--rm', '--network', 'none',
                                         '--mount', f'type=bind,source={config},target=/tmp/test.conf,readonly',
                                         '--mount', f'type=bind,source={rules},target=/run/catchnext-loadtest-nginx,readonly',
                                         'nginx:stable-alpine', 'nginx', '-t', '-c', '/tmp/test.conf'],
                                        capture_output=True, text=True)
                self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == '__main__':
    unittest.main()
