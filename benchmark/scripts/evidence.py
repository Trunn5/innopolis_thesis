#!/usr/bin/env python3
"""Validate and aggregate benchmark evidence using only the Python standard library."""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import random
import statistics
import sys
from datetime import datetime, timezone
from pathlib import Path


MODELS = ["platform", "virtual", "scala-future", "zio", "kotlin"]
MATRIX_SCENARIOS = ["cpu", "io-below", "io-nonblocking", "io-pool-bound", "io-stub-bound"]
EDGE_SCENARIOS = ["fanout", "cancel"]
SCHEMA = [
    "model", "scenario", "pool_size", "in_flight", "external_limit", "external_delay_ms",
    "external_calls", "fan_out", "timeout_ms", "wait_mode", "duration_sec", "completed",
    "failed", "timed_out", "slots_after_cancel", "throughput_rps", "p50_ms", "p95_ms",
    "p99_ms", "avg_ms", "avg_platform_threads", "max_platform_threads", "avg_occupied_slots",
    "max_occupied_slots", "avg_external_wait_ms", "run_id", "repeat_id", "jdk_version",
    "git_commit", "host", "cpu_count", "command", "manifest",
]
NUMERIC = {
    "pool_size", "in_flight", "external_limit", "external_delay_ms", "external_calls",
    "timeout_ms", "duration_sec", "completed", "failed", "timed_out", "slots_after_cancel",
    "throughput_rps", "p50_ms", "p95_ms", "p99_ms", "avg_ms", "avg_platform_threads",
    "max_platform_threads", "avg_occupied_slots", "max_occupied_slots", "avg_external_wait_ms",
    "repeat_id", "cpu_count",
}
METRICS = [
    "throughput_rps", "p50_ms", "p95_ms", "p99_ms", "avg_ms", "avg_platform_threads",
    "max_platform_threads", "avg_occupied_slots", "max_occupied_slots", "avg_external_wait_ms",
    "completed", "failed", "timed_out", "slots_after_cancel",
]


def fail(message: str) -> None:
    raise SystemExit(f"evidence error: {message}")


def dataset_cells(dataset: str) -> tuple[list[str], list[str]]:
    if dataset == "matrix":
        return MODELS, MATRIX_SCENARIOS
    if dataset == "edge":
        return MODELS, EDGE_SCENARIOS
    fail(f"unknown dataset {dataset!r}; use matrix or edge")


def canonical_model(value: str) -> str:
    return {
        "platform-threads": "platform",
        "virtual-threads": "virtual",
        "kotlin-coroutines": "kotlin",
    }.get(value, value)


def load_csv(path: Path) -> list[dict[str, str]]:
    if not path.is_file():
        fail(f"raw CSV does not exist: {path}")
    with path.open(newline="", encoding="utf-8") as handle:
        reader = csv.DictReader(handle)
        if reader.fieldnames != SCHEMA:
            fail(f"schema mismatch in {path}: expected {SCHEMA}, got {reader.fieldnames}")
        rows = []
        for line_no, row in enumerate(reader, start=2):
            if None in row or any(value is None for value in row.values()):
                fail(f"malformed row at {path}:{line_no}")
            rows.append(row)
    if not rows:
        fail(f"CSV has no data rows: {path}")
    return rows


def validate_rows(path: Path, dataset: str, repeats: int) -> list[dict[str, str]]:
    models, scenarios = dataset_cells(dataset)
    if repeats < 1:
        fail("repeats must be positive")
    rows = load_csv(path)
    run_ids = {row["run_id"] for row in rows}
    if len(run_ids) != 1 or "" in run_ids:
        fail(f"expected exactly one non-empty run_id, got {sorted(run_ids)}")
    manifests = {row["manifest"] for row in rows}
    if len(manifests) != 1 or "" in manifests or "unknown" in manifests:
        fail(f"expected exactly one manifest path, got {sorted(manifests)}")
    manifest = Path(next(iter(manifests)))
    if not manifest.is_absolute():
        manifest = path.parent / manifest
    if not manifest.is_file():
        fail(f"manifest referenced by CSV does not exist: {manifest}")
    try:
        manifest_data = json.loads(manifest.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        fail(f"cannot read manifest {manifest}: {exc}")
    run_id = next(iter(run_ids))
    if manifest_data.get("run_id") != run_id or manifest_data.get("dataset") != dataset:
        fail(f"manifest identity does not match CSV: {manifest_data}")
    if manifest_data.get("repeats") != repeats or manifest_data.get("schema") != SCHEMA:
        fail("manifest repeats/schema do not match validator contract")
    provenance_fields = ("jdk_version", "git_commit", "host", "cpu_count", "manifest")
    reference_provenance = tuple(rows[0][field] for field in provenance_fields)
    if any(tuple(row[field] for field in provenance_fields) != reference_provenance for row in rows[1:]):
        fail("provenance differs between rows in one evidence run")

    seen: set[tuple[str, int, str, str]] = set()
    expected = {(repeat, model, scenario) for repeat in range(1, repeats + 1)
                for model in models for scenario in scenarios}
    actual = set()
    for row in rows:
        for field in ("run_id", "repeat_id", "jdk_version", "git_commit", "host", "cpu_count", "command"):
            if row[field] in ("", "unknown", "0"):
                fail(f"missing provenance field {field!r} in row {row}")
        try:
            repeat = int(row["repeat_id"])
            if repeat < 1 or repeat > repeats:
                fail(f"repeat_id {repeat} is outside 1..{repeats}")
            for field in NUMERIC:
                float(row[field])
            cpu_count = int(row["cpu_count"])
            if cpu_count < 1:
                fail("cpu_count must be positive")
        except ValueError as exc:
            fail(f"non-numeric value in row {row}: {exc}")
        model = canonical_model(row["model"])
        if model not in models or row["scenario"] not in scenarios:
            fail(f"unexpected model/scenario cell: {row['model']}/{row['scenario']}")
        key = (row["run_id"], repeat, model, row["scenario"])
        cell = (repeat, model, row["scenario"])
        if key in seen:
            fail(f"duplicate cell: {key}")
        seen.add(key)
        actual.add(cell)
    if actual != expected:
        fail(f"missing or unexpected cells: missing={sorted(expected - actual)} extra={sorted(actual - expected)}")
    return rows


def write_rows(path: Path, rows: list[dict[str, str]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=SCHEMA, lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def percentile(values: list[float], fraction: float) -> float:
    ordered = sorted(values)
    if not ordered:
        return float("nan")
    if len(ordered) == 1:
        return ordered[0]
    position = (len(ordered) - 1) * fraction
    low = int(position)
    high = min(low + 1, len(ordered) - 1)
    return ordered[low] + (ordered[high] - ordered[low]) * (position - low)


def bootstrap_median(values: list[float], seed_key: str, iterations: int) -> tuple[float, float]:
    if len(values) == 1:
        return values[0], values[0]
    seed = int.from_bytes(hashlib.sha256(seed_key.encode()).digest()[:8], "big")
    rng = random.Random(seed)
    medians = []
    for _ in range(iterations):
        sample = [values[rng.randrange(len(values))] for _ in values]
        medians.append(statistics.median(sample))
    return percentile(medians, 0.025), percentile(medians, 0.975)


def aggregate(path: Path, output: Path, dataset: str, repeats: int, iterations: int) -> None:
    rows = validate_rows(path, dataset, repeats)
    groups: dict[tuple[str, str], list[dict[str, str]]] = {}
    for row in rows:
        groups.setdefault((canonical_model(row["model"]), row["scenario"]), []).append(row)
    fieldnames = ["model", "scenario", "n", "run_id", "manifest", "jdk_version", "git_commit", "host", "cpu_count"]
    for metric in METRICS:
        fieldnames.extend([f"{metric}_median", f"{metric}_iqr", f"{metric}_ci95_low", f"{metric}_ci95_high"])
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=fieldnames, lineterminator="\n")
        writer.writeheader()
        for (model, scenario), group in sorted(groups.items()):
            result = {
                "model": model, "scenario": scenario, "n": str(len(group)),
                "run_id": group[0]["run_id"], "manifest": group[0]["manifest"],
                "jdk_version": group[0]["jdk_version"], "git_commit": group[0]["git_commit"],
                "host": group[0]["host"], "cpu_count": group[0]["cpu_count"],
            }
            for metric in METRICS:
                values = [float(row[metric]) for row in group]
                median = statistics.median(values)
                iqr = percentile(values, 0.75) - percentile(values, 0.25)
                low, high = bootstrap_median(values, f"{group[0]['run_id']}:{model}:{scenario}:{metric}", iterations)
                result.update({
                    f"{metric}_median": f"{median:.6f}",
                    f"{metric}_iqr": f"{iqr:.6f}",
                    f"{metric}_ci95_low": f"{low:.6f}",
                    f"{metric}_ci95_high": f"{high:.6f}",
                })
            writer.writerow(result)


def write_manifest(args: argparse.Namespace) -> None:
    payload = {
        "schema": SCHEMA,
        "dataset": args.dataset,
        "run_id": args.run_id,
        "repeats": args.repeats,
        "models": args.models.split(","),
        "scenarios": args.scenarios.split(","),
        "jdk_version": args.jdk_version,
        "git_commit": args.git_commit,
        "host": args.host,
        "cpu_count": args.cpu_count,
        "command": args.command,
        "generated_at_utc": datetime.now(timezone.utc).isoformat(),
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="action", required=True)
    for action in ("validate", "aggregate"):
        command = sub.add_parser(action)
        command.add_argument("--input", type=Path, required=True)
        command.add_argument("--dataset", choices=("matrix", "edge"), required=True)
        command.add_argument("--repeats", type=int, required=True)
    validate = sub.choices["validate"]
    validate.add_argument("--output", type=Path, required=True)
    aggregate_parser = sub.choices["aggregate"]
    aggregate_parser.add_argument("--output", type=Path, required=True)
    aggregate_parser.add_argument("--bootstrap", type=int, default=2000)
    manifest = sub.add_parser("manifest")
    manifest.add_argument("--output", type=Path, required=True)
    manifest.add_argument("--dataset", choices=("matrix", "edge"), required=True)
    manifest.add_argument("--run-id", required=True)
    manifest.add_argument("--repeats", type=int, required=True)
    manifest.add_argument("--models", required=True)
    manifest.add_argument("--scenarios", required=True)
    manifest.add_argument("--jdk-version", required=True)
    manifest.add_argument("--git-commit", required=True)
    manifest.add_argument("--host", required=True)
    manifest.add_argument("--cpu-count", type=int, required=True)
    manifest.add_argument("--command", required=True)
    args = parser.parse_args()
    if args.action == "validate":
        write_rows(args.output, validate_rows(args.input, args.dataset, args.repeats))
        print(f"Validated {args.input} -> {args.output}")
    elif args.action == "aggregate":
        aggregate(args.input, args.output, args.dataset, args.repeats, args.bootstrap)
        print(f"Aggregated {args.input} -> {args.output}")
    else:
        write_manifest(args)
        print(f"Manifest written to {args.output}")


if __name__ == "__main__":
    try:
        main()
    except BrokenPipeError:
        sys.exit(1)
