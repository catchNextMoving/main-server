"""Host Nginx operations belong to deployment, not the application test toolkit."""
from pathlib import Path
import re
import unittest


class ToolOwnershipTest(unittest.TestCase):
    def test_no_local_nginx_operator_or_ci(self):
        root = Path(__file__).resolve().parents[3]
        self.assertFalse((root / 'tools/loadtest/nginx-exemption.py').exists())
        self.assertFalse((root / 'tools/loadtest/tests/test_nginx_exemption.py').exists())
        workflow = (root / '.github/workflows/search-loadtest-tools.yml').read_text(encoding='utf-8')
        self.assertNotIn('RUN_NGINX_DOCKER', workflow)
        self.assertNotIn('Nginx', workflow)
        self.assertIn('fixture_integration.py', workflow)
        self.assertNotIn('build-sse-k6.py', workflow)
        sse_workflow = (root / '.github/workflows/search-sse-tools.yml').read_text(encoding='utf-8')
        self.assertIn('test_search_load.py', sse_workflow)
        self.assertIn('test_sse_builder.py', sse_workflow)
        self.assertNotIn('fixture_integration.py', sse_workflow)

    def test_account_cleanup_workflow_paths_are_tool_owned(self):
        root = Path(__file__).resolve().parents[3]
        workflow = (root / '.github/workflows/search-loadtest-tools.yml').read_text(encoding='utf-8')
        paths = re.findall(r"^      - '([^']+)'$", workflow, re.MULTILINE)
        self.assertEqual(paths, [
            'tools/loadtest/cleanup_threads.py',
            'tools/loadtest/tests/test_cleanup_threads.py',
            'tools/loadtest/tests/fixture_integration.py',
            'tools/loadtest/tests/test_tool_ownership.py',
            'weasel-api/src/loadTest/**',
            'weasel-api/src/test/kotlin/wcwdfu/weasel/loadtest/**',
            '.github/workflows/search-loadtest-tools.yml',
        ])
        sse_workflow = (root / '.github/workflows/search-sse-tools.yml').read_text(encoding='utf-8')
        sse_paths = re.findall(r"^      - '([^']+)'$", sse_workflow, re.MULTILINE)
        self.assertNotIn('tools/loadtest/tests/test_tool_ownership.py', sse_paths)


if __name__ == '__main__':
    unittest.main()
