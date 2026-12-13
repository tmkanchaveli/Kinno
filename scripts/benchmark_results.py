"""Validate a complete AndroidX Home benchmark before reporting its timings."""

import argparse
import json
import math
import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path


def outputs(junit_dir, metric_dir):
    return sorted(set(junit_dir.rglob("TEST-*.xml")) |
                  set(metric_dir.rglob("*benchmarkData.json")) |
                  set(metric_dir.rglob("additionaltestoutput.benchmark.message_*.txt")))


def signature(path):
    stat = path.stat()
    return [stat.st_size, stat.st_mtime_ns, stat.st_ctime_ns]


def require_complete(expected, observed, origin):
    missing = sorted(expected.difference(observed))
    if missing:
        raise ValueError(f"{origin}: missing " + ", ".join(missing))


def check_junit(files, expected):
    groups = defaultdict(set)
    if not files:
        raise ValueError("No JUnit results from this benchmark")
    for path in files:
        root = ET.parse(path).getroot()
        device = root.find(".//property[@name='device']")
        group = groups[device.get("value") if device is not None else str(path.parent)]
        for case in root.iter("testcase"):
            method = f"{case.get('classname')}#{case.get('name')}"
            if case.find("failure") is not None or case.find("error") is not None:
                raise ValueError(f"{path.name}: failed {method}")
            if method in expected:
                if case.find("skipped") is not None:
                    raise ValueError(f"{path.name}: skipped {method}")
                group.add(method)
    for group, passed in groups.items():
        require_complete(expected, passed, f"JUnit results for {group}")


def number(value, metric, positive=False):
    if isinstance(value, bool) or value is None:
        raise ValueError(f"Missing numeric {metric}")
    value = float(value)
    if not math.isfinite(value) or (positive and value <= 0):
        raise ValueError(f"Invalid {metric}: {value}")
    return value


def is_startup(test):
    return test.split("#")[0].endswith(".NuvioStartupBenchmark")


def json_metrics(path, expected):
    data = json.loads(path.read_text(encoding="utf-8"))
    sdk = data.get("context", {}).get("build", {}).get("version", {}).get("sdk")
    results = {}
    for run in data["benchmarks"]:
        test = f"{run['className']}#{run['name']}"
        if test not in expected:
            continue
        single = run["metrics"]
        if is_startup(test):
            metric = "timeToInitialDisplayMs"
            values = [number(single[metric]["median"], metric, positive=True)]
        else:
            values = [number(single["frameCount"]["median"], "frameCount", positive=True)]
            samples = run["sampledMetrics"]
            for metric in ("frameDurationCpuMs", "frameOverrunMs"):
                if metric == "frameOverrunMs" and metric not in samples and sdk is not None and int(sdk) < 31:
                    values.extend([None, None])  # FrameTimeline is available from API 31.
                    continue
                values.extend(number(samples[metric][q], f"{metric} {q}") for q in ("P50", "P95"))
        results[test] = values
    return results


def text_metrics(path, expected):
    # Older AGP versions export per-method instrumentation messages with links
    # around statistic labels. Match values on the metric's own line.
    stem = path.stem.removeprefix("additionaltestoutput.benchmark.message_")
    method = re.split(r"[.#]", stem)[-1]
    tests = [test for test in expected if test.endswith("#" + method)]
    if not tests:
        return {}
    test, = tests
    lines = path.read_text(encoding="utf-8").splitlines()

    def statistic(metric, label, positive=False):
        line = next((line for line in lines if re.search(rf"\b{metric}\b", line)), "")
        numeric = r"[-+]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?"
        match = re.search(rf"\b{label}\s+({numeric})(?=[\s\])]|,(?!\d)|$)", line)
        return number(match.group(1).replace(",", "") if match else None,
                      f"{method}: {metric} {label}", positive)

    if is_startup(test):
        return {test: [statistic("timeToInitialDisplayMs", "median", True)]}
    values = [statistic("frameCount", "median", True)]
    values.extend(statistic(metric, q) for metric in ("frameDurationCpuMs", "frameOverrunMs")
                  for q in ("P50", "P95"))
    return {test: values}


def read_metrics(files, expected):
    by_device = defaultdict(list)
    for path in files:
        if path.suffix in (".json", ".txt"):
            by_device[path.parent].append(path)
    groups = defaultdict(dict)
    for device, paths in by_device.items():
        json_files = [path for path in paths if path.suffix == ".json"]
        for path in json_files or paths:
            rows = json_metrics(path, expected) if json_files else text_metrics(path, expected)
            if rows:
                groups[device].update(rows)
    if not groups:
        raise ValueError("No numeric measurements from this benchmark")
    for device, rows in groups.items():
        require_complete(expected, rows, f"Metrics in {device}")
    return groups


def write_report(path, groups):
    lines = ["# Performance metrics", ""]
    for device, rows in groups.items():
        if len(groups) > 1:
            lines.extend([f"## {device.name}", ""])
        lines.extend(["| Home test | frames (median) | CPU P50 (ms) | CPU P95 (ms) | overrun P50 (ms) | overrun P95 (ms) |",
                      "|---|---:|---:|---:|---:|---:|"])
        for test, values in sorted(rows.items()):
            method = test.split("#")[1]
            if is_startup(test):
                startup = f"{method}: {values[0]:g} ms"
                continue
            formatted = ["n/a" if value is None else f"{value:g}" for value in values]
            lines.append("| " + " | ".join([method, *formatted]) + " |")
            if method.endswith("WithBaselineProfile"):
                without = rows[test.removesuffix("WithBaselineProfile") + "WithoutCompilation"][1]
                if without > 0 and values[1] >= without * 0.9:
                    print(f"WARNING: {method} CPU P50 is within 10% of, or above, its uncompiled comparison")
        lines.extend(["", f"Median cold startup: {startup}", ""])
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["snapshot", "benchmark", "metrics", "extract-metrics"])
    parser.add_argument("--snapshot", type=Path)
    parser.add_argument("--junit-dir", type=Path, required=True)
    parser.add_argument("--metric-dir", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--tests", nargs="+", required=True)
    args = parser.parse_args()
    expected = set(args.tests)
    files = outputs(args.junit_dir, args.metric_dir)
    if args.mode == "snapshot":
        args.snapshot.write_text(json.dumps({str(p): signature(p) for p in files}), encoding="utf-8")
        return
    if args.snapshot:
        previous = json.loads(args.snapshot.read_text(encoding="utf-8"))
        files = [p for p in files if previous.get(str(p)) != signature(p)]
    if args.mode != "extract-metrics":
        check_junit([p for p in files if p.suffix == ".xml"], expected)
    groups = read_metrics(files, expected)
    if args.mode != "benchmark":
        write_report(args.output, groups)
    print(f"Validated {len(expected)} benchmark methods and their numeric measurements.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, ET.ParseError) as error:
        sys.exit(f"Invalid benchmark results: {error}")
