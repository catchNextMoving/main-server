"""Host Nginx operations belong to deployment, not the application test toolkit."""
from pathlib import Path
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


if __name__ == '__main__':
    unittest.main()
