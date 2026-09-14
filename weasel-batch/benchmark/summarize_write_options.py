"""Summarize completed write-option experiments from preserved files; no DB access."""
from pathlib import Path
import csv
import json
import re

root = Path(__file__).resolve().parents[2]
evidence = root / "weasel-batch/benchmark/results/2026-09-14"
reference_seconds = 536.4753539
runs = []
for prefix in ("option1-grouped", "option2-skipdelete", "option3-walpglz"):
    result = (evidence / f"{prefix}-result.txt").read_text(encoding="utf-8-sig")
    counts = {key: int(value) for key, value in re.findall(r"(\w+)=(\d+)(?=[,\]])", result)}
    wall = float(re.search(r"wallSeconds=([\d.]+)", result)[1])
    with (evidence / f"{prefix}-timings.csv").open(encoding="utf-8-sig") as stream:
        timings = {row["stage"]: dict(calls=int(row["calls"]), seconds=float(row["inclusiveSeconds"]),
                    exclusive=float(row["exclusiveSeconds"])) for row in csv.DictReader(stream)}
    before = json.loads((evidence / f"{prefix}-db-before.json").read_text())
    after = json.loads((evidence / f"{prefix}-db-after.json").read_text())
    assert before["wal"]["stats_reset"] == after["wal"]["stats_reset"]
    wal = {key: int(after["wal"][key]) - int(before["wal"][key])
           for key in ("wal_bytes", "wal_records", "wal_fpi", "wal_buffers_full")}
    verified = int((evidence / f"{prefix}-all-vector-verification.txt").read_text().strip().split("=")[1])
    assert verified == counts["generatedFeatureCount"] == counts["affectedFeatureCount"]
    assert counts["skippedFeatureCount"] == counts["failedSymbolCount"] == 0
    with (evidence / f"{prefix}-fingerprints.csv").open() as stream:
        assert sum(int(row["rows"]) for row in csv.DictReader(stream)
                   if row["table"].startswith("chart_window_feature")) == verified
    runs.append(dict(variant=prefix, wall_seconds=wall, change_pct=(wall / reference_seconds - 1) * 100,
                     counts=counts, timings=timings, wal=wal, verified_vectors=verified,
                     mean_insert_rows=timings["VectorSql.insert.submittedRows"]["calls"] / timings["VectorSql.insert"]["calls"]))

(evidence / "options123-comparison.json").write_text(json.dumps(runs, indent=2) + "\n", encoding="utf-8")
rows = []
def add(label, values):
    rows.append("| " + label + " | " + " | ".join(str(value) for value in values) + " |")
add("Metric", [run["variant"] for run in runs])
add("---", ["---:"] * len(runs))
add("Elapsed seconds", [f"{run['wall_seconds']:.3f}" for run in runs])
add("Change versus 536.475 s", [f"{run['change_pct']:+.2f}%" for run in runs])
for label, key in (("Source candles", "sourceCandleRowCount"), ("Derived candles", "aggregatedRowCount"),
                   ("Generated vectors", "generatedFeatureCount"), ("Completed symbols", "completedSymbolCount"),
                   ("Waiting symbols", "pendingSymbolCount"), ("Failed symbols", "failedSymbolCount")):
    add(label, [f"{run['counts'][key]:,}" for run in runs])
for label, stage in (("Source readiness", "DailyKlineSourceReadinessService.check"),
                     ("Download", "BinanceZipDownloader.download"), ("Parsing", "BinanceKlineZipParser.parse"),
                     ("Source writes", "BinanceKlineCandleWriter.upsertAll"),
                     ("Source count check", "BinanceKlineCandleWriter.countBySourceFileId"),
                     ("Aggregation", "KlineCandleAggregationService.aggregate"),
                     ("Existing vector keys", "ChartWindowFeatureWriter.containsExactly"),
                     ("Vector calculation", "ChartWindowFeatureCalculator.calculate"),
                     ("Vector DELETE", "VectorSql.delete"), ("Vector INSERT", "VectorSql.insert"),
                     ("Commit stage", "FeatureTransaction.committed")):
    add(label + " seconds", [f"{run['timings'].get(stage, {}).get('seconds', 0):.3f}" for run in runs])
add("JDBC INSERT batch calls", [run["timings"]["VectorSql.insert"]["calls"] for run in runs])
add("Mean rows per JDBC INSERT batch", [f"{run['mean_insert_rows']:.2f}" for run in runs])
add("Vector DELETE calls", [run["timings"].get("VectorSql.delete", {}).get("calls", 0) for run in runs])
add("Actual vector commits", [run["timings"]["FeatureTransaction.committed"]["calls"] for run in runs])
add("Observed server WAL MiB", [f"{run['wal']['wal_bytes'] / 1048576:.2f}" for run in runs])
add("Verified persisted vectors", [run["verified_vectors"] for run in runs])
(root / "build/benchmark/options123-table.md").write_text("\n".join(rows) + "\n", encoding="utf-8")
print("\n".join(rows))
