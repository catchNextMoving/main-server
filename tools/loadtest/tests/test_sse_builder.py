import importlib.util
from pathlib import Path
from unittest import TestCase
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('sse_builder', Path(__file__).parents[1] / 'build-sse-k6.py')
builder = importlib.util.module_from_spec(spec)
spec.loader.exec_module(builder)


class BuilderIdentityTest(TestCase):
    def test_linux_uses_runner_identity_and_writable_caches(self):
        with patch.object(builder.os, 'getuid', return_value=1001, create=True), \
                patch.object(builder.os, 'getgid', return_value=1002, create=True):
            self.assertEqual(builder.builder_identity(), ['--user', '1001:1002',
                             '-e', 'GOCACHE=/tmp/weasel-go-cache', '-e', 'GOPATH=/tmp/weasel-go'])
