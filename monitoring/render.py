"""Render versioned dashboard/rule sources without contacting any service (Python 3.10+)."""
import argparse
import json
from pathlib import Path
import re
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parent
TOKEN = re.compile(r"__[A-Z_]+__")
IDENTIFIERS = {"ENVIRONMENT", "DASHBOARD_PREFIX", "MONITOR_USERNAME", "METRICS_UID",
               "APP_METRICS_UID", "CLICKHOUSE_UID", "SERVICE_NAME"}


def validate(config):
    for key, value in config.items():
        if not isinstance(value, str) or not value or any(ord(c) < 32 for c in value):
            raise ValueError(f"{key}: expected a nonempty single-line string")
        if TOKEN.search(value):
            raise ValueError(f"{key}: placeholder values are not allowed")
        if key in IDENTIFIERS and not re.fullmatch(r"[A-Za-z0-9_-]+", value):
            raise ValueError(f"{key}: use letters, digits, underscores or hyphens")
        if key == "DASHBOARD_PREFIX" and len(value) > 31:
            raise ValueError("DASHBOARD_PREFIX: at most 31 characters including room for panel suffixes")
        if key == "ALERT_PREFIX" and not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*", value):
            raise ValueError("ALERT_PREFIX: invalid alert name prefix")
        if key.endswith("_URL"):
            url = urlsplit(value)
            if url.scheme not in ("http", "https") or not url.hostname or url.username or url.password or url.query or url.fragment:
                raise ValueError(f"{key}: expected an HTTP(S) base URL without credentials/query/fragment")


def substitute(value, config):
    if isinstance(value, dict):
        return {k: substitute(v, config) for k, v in value.items()}
    if isinstance(value, list):
        return [substitute(v, config) for v in value]
    if isinstance(value, str):
        def replace(match):
            key = match[0][2:-2]
            if key not in config:
                raise ValueError(f"Missing setting: {key}")
            return config[key].rstrip("/") if key.endswith("_URL") else config[key]
        return TOKEN.sub(replace, value)
    return value


def render(config, output, components):
    validate(config)
    output = Path(output).resolve()
    # Validate the complete input before writing any output.
    rendered = {}
    for component in components:
        if component == "alerts":
            rendered[Path("prometheus/alerts.yml")] = substitute((ROOT / "prometheus/alerts.yml").read_text(encoding="utf-8"), config)
        else:
            for source in sorted((ROOT / component / "dashboards").glob("*.json")):
                dashboard = substitute(json.loads(source.read_text(encoding="utf-8-sig")), config)
                rendered[Path(component) / "dashboards" / source.name] = json.dumps(dashboard, ensure_ascii=False, indent=2) + "\n"
    for relative, content in rendered.items():
        target = output / relative
        if target.resolve() == (ROOT / relative).resolve():
            raise ValueError("Output must not overwrite versioned sources")
    for relative, content in rendered.items():
        target = output / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content, encoding="utf-8", newline="\n")
    return len(rendered)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--components", nargs="+", choices=("grafana", "alerts", "pmm"), default=["grafana", "alerts"])
    args = parser.parse_args()
    config = json.loads(args.config.read_text(encoding="utf-8-sig"))
    print(f"Rendered {render(config, args.output, args.components)} files.")
