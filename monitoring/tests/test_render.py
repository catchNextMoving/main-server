import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from render import ROOT, render


class RenderTest(unittest.TestCase):
    def test_production_has_no_local_targets_and_preserves_grafana_variables(self):
        config = json.loads((ROOT / "production.example.json").read_text())
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(render(config, tmp, ["grafana", "alerts", "pmm"]), 10)
            for path in Path(tmp).rglob("*.json"):
                data = path.read_text(encoding="utf-8")
                json.loads(data)
                for forbidden in ('localhost', 'weasel-local', 'environment=\\"local\\"', '__ENVIRONMENT__'):
                    self.assertNotIn(forbidden, data, path.name)
            api = (Path(tmp) / "grafana/dashboards/api.json").read_text(encoding="utf-8")
            self.assertIn('${instance}', api)
            self.assertIn('$__rate_interval', api)
            pmm = (Path(tmp) / "pmm/dashboards/postgresql.json").read_text(encoding="utf-8")
            self.assertIn('https://grafana.example.com/d/weasel-prod-logs', pmm)

    def test_missing_settings_fail_before_writing(self):
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaisesRegex(ValueError, 'Missing setting'):
                render({'ENVIRONMENT': 'prod'}, tmp, ['grafana'])
            self.assertEqual(list(Path(tmp).iterdir()), [])

    def test_query_identifiers_cannot_inject_selectors(self):
        with tempfile.TemporaryDirectory() as tmp:
            for key in ('ENVIRONMENT', 'MONITOR_USERNAME', 'SERVICE_NAME'):
                with self.assertRaises(ValueError):
                    render({key: 'prod"} or up{'}, tmp, ['grafana'])

    def test_database_and_username_survive_json_escaping(self):
        config = json.loads((ROOT / "production.example.json").read_text())
        config.update(DATABASE='database "quoted"', USERNAME="user'with\\slash")
        with tempfile.TemporaryDirectory() as tmp:
            render(config, tmp, ['pmm'])
            data = json.loads((Path(tmp) / 'pmm/dashboards/postgresql.json').read_text(encoding='utf-8'))
            variables = {v['name']: v['current']['value'] for v in data['templating']['list']}
            self.assertEqual(variables['database'], config['DATABASE'])
            self.assertEqual(variables['username'], config['USERNAME'])


if __name__ == '__main__':
    unittest.main()
