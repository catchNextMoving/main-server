"""Run an explicitly requested, committing daily benchmark on the existing local DB.

No database copy, reset, or deletion is performed. Each run requires an unprocessed
UTC day; changing days also changes the workload, so report that limitation.
"""
import argparse
import datetime
import os
from pathlib import Path
import re
import subprocess
from urllib.parse import parse_qsl, urlencode, urlparse


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--day", required=True, type=datetime.date.fromisoformat)
    parser.add_argument("--label", required=True)
    parser.add_argument("--workers", type=int, default=8)
    parser.add_argument("--feature-write-concurrency", type=int, default=8)
    parser.add_argument("--transaction-scope", choices=("range", "symbol", "bulk"), default="symbol",
                        help="Measurement label/commit observer; does not change production transaction behavior")
    parser.add_argument("--rewrite-batched-inserts", action="store_true")
    parser.add_argument("--verify-baseline-only", action="store_true")
    parser.add_argument("--write-experiment", choices=("none", "grouped", "skip-empty-delete", "wal-compression"), default="none")
    args = parser.parse_args()
    if not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,60}", args.label):
        parser.error("label must contain only lowercase letters, digits and hyphens")
    if not 1 <= args.workers <= 64:
        parser.error("workers must be between 1 and 64")
    if not 1 <= args.feature_write_concurrency <= 64:
        parser.error("feature-write-concurrency must be between 1 and 64")
    root = Path(__file__).resolve().parents[2]
    values = {}
    for line in (root / ".env").read_text(encoding="utf-8-sig").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip().strip('\"').strip("'")
    uri = urlparse(values["DB_LOCAL_URL"].removeprefix("jdbc:"))
    if uri.hostname not in ("localhost", "127.0.0.1", "::1"):
        parser.error("only a loopback development database is supported")
    output = root / "build" / "benchmark" / args.label
    if output.exists():
        parser.error("output label already exists; choose a new label to preserve evidence")
    output.mkdir(parents=True)
    env = dict(os.environ)
    for name in ("URL", "USERNAME", "PASSWORD"):
        env[f"DB_LOCAL_{name}"] = values[f"DB_LOCAL_{name}"]
        env[f"TEST_DB_{name}"] = values[f"DB_LOCAL_{name}"]
    env.update(BENCHMARK_DAY=str(args.day), BENCHMARK_DATABASE=uri.path.lstrip("/"),
               BENCHMARK_WORKERS=str(args.workers), BENCHMARK_OUTPUT=str(output), BENCHMARK_VARIANT=args.label,
               BENCHMARK_TRANSACTION_SCOPE=args.transaction_scope,
               BINANCE_FEATURE_WRITE_CONCURRENCY=str(args.feature_write_concurrency),
               BINANCE_JDBC_REWRITE_BATCHED_INSERTS=str(args.rewrite_batched_inserts).lower())
    env["BINANCE_FEATURE_GROUPED_INSERTS"] = str(args.write_experiment == "grouped").lower()
    env["BINANCE_FEATURE_SKIP_EMPTY_DELETES"] = str(args.write_experiment == "skip-empty-delete").lower()
    query = dict(parse_qsl(uri.query))
    compression = "pglz" if args.write_experiment == "wal-compression" else "off"
    query["options"] = (query.get("options", "") + " -c wal_compression=" + compression).strip()
    connection_url = "jdbc:" + uri._replace(query=urlencode(query)).geturl()
    env["DB_LOCAL_URL"] = connection_url
    env["TEST_DB_URL"] = connection_url
    if args.write_experiment == "grouped":
        env["BENCHMARK_TRANSACTION_SCOPE"] = "bulk"
    if args.verify_baseline_only:
        env["WEASEL_VERIFY_BASELINE"] = "true"
        test = "*ChartWindowFeatureBaselineVerificationTest"
    else:
        env["WEASEL_DAILY_BENCHMARK"] = "true"
        test = "*DailyPipelineBenchmarkTest"
    command = [str(root / ("gradlew.bat" if os.name == "nt" else "gradlew")),
               ":weasel-batch:largeTest", "--tests", test, "--rerun-tasks", "--console=plain"]
    with (output / "execution.log").open("w", encoding="utf-8") as log:
        result = subprocess.run(command, cwd=root, env=env, stdout=log, stderr=subprocess.STDOUT)
    print(f"exit={result.returncode}; report={output}")
    return result.returncode


if __name__ == "__main__":
    raise SystemExit(main())
