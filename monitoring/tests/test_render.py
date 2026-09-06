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

    def test_grafana_legends_and_api_log_ownership(self):
        config = json.loads((ROOT / "production.example.json").read_text())
        with tempfile.TemporaryDirectory() as tmp:
            render(config, tmp, ['grafana'])
            dashboards = {}
            names = ('alerts', 'api', 'jvm', 'logs', 'overview', 'postgres', 'redis', 'search-engine')
            for name in names:
                path = Path(tmp) / f'grafana/dashboards/{name}.json'
                dashboard = json.loads(path.read_text(encoding='utf-8'))
                dashboards[name] = {panel['title']: panel for panel in dashboard['panels']}

                for panel in dashboard['panels']:
                    legend = panel.get('options', {}).get('legend', {})
                    if panel['type'] == 'timeseries' and legend.get('placement') == 'bottom' \
                            and legend.get('showLegend') is not False:
                        self.assertEqual(legend.get('limit'), 6, f'{name}: {panel["title"]}')
                        if 'maxHeight' in legend:
                            self.assertEqual(legend['maxHeight'], '60%', f'{name}: {panel["title"]}')

                for index, panel in enumerate(dashboard['panels']):
                    left = panel['gridPos']
                    for other in dashboard['panels'][index + 1:]:
                        right = other['gridPos']
                        overlaps = left['x'] < right['x'] + right['w'] \
                            and right['x'] < left['x'] + left['w'] \
                            and left['y'] < right['y'] + right['h'] \
                            and right['y'] < left['y'] + left['h']
                        self.assertFalse(overlaps, f'{name}: {panel["title"]} / {other["title"]}')

            self.assertNotIn('최근 API 경고·오류 로그', dashboards['api'])
            self.assertIn('애플리케이션 로그', dashboards['api'])
            endpoint_calls = dashboards['api']['엔드포인트별 호출 수 · 선택 기간']
            self.assertEqual(endpoint_calls['type'], 'bargauge')
            self.assertEqual(endpoint_calls['gridPos']['h'], 7)
            self.assertEqual(endpoint_calls['options']['orientation'], 'horizontal')
            self.assertEqual(endpoint_calls['options']['displayMode'], 'lcd')
            self.assertEqual(endpoint_calls['options']['namePlacement'], 'left')
            self.assertEqual(endpoint_calls['options']['sizing'], 'manual')
            self.assertEqual(endpoint_calls['options']['minVizHeight'], 18)
            self.assertEqual(endpoint_calls['options']['maxVizHeight'], 22)
            self.assertEqual(endpoint_calls['options']['text']['titleSize'], 12)
            self.assertEqual(endpoint_calls['options']['text']['valueSize'], 12)
            self.assertEqual(dashboards['search-engine']['엔드포인트별 호출 수 · 선택 기간']['type'], 'stat')
            api_log_levels = dashboards['api']['로그 수준별 발생 / 분']
            self.assertEqual(api_log_levels['gridPos']['x'], 0)
            self.assertEqual(api_log_levels['gridPos']['w'], 12)
            self.assertEqual(dashboards['overview']['최근 경고·오류 로그']['gridPos']['h'], 13)
            self.assertEqual(set(dashboards['logs']), {
                '로그 검색',
                '서비스 로그',
                'PostgreSQL 슬로쿼리 · 500ms 이상',
                'PostgreSQL 경고·오류',
            })


if __name__ == '__main__':
    unittest.main()
