#!/usr/bin/env python3
"""Measure a real E2E command without altering its exit status; summarize test evidence."""
import argparse
import json
from pathlib import Path
import subprocess
import sys
import time


def host_memory_used_bytes():
    """Linux runner-wide used memory, including Docker; not per-process RSS."""
    try:
        values = {}
        for line in Path("/proc/meminfo").read_text().splitlines():
            key, _, value = line.partition(":")
            if key in ("MemTotal", "MemAvailable"):
                values[key] = int(value.split()[0]) * 1024
        return max(0, values["MemTotal"] - values["MemAvailable"])
    except (OSError, KeyError, ValueError, IndexError):
        return None


def measure(command, output):
    started = time.monotonic()
    peak = None
    samples = 0
    with subprocess.Popen(command) as process:
        while True:
            used = host_memory_used_bytes()
            if used is not None:
                peak = used if peak is None else max(peak, used)
                samples += 1
            try:
                status = process.wait(timeout=1)
                break
            except subprocess.TimeoutExpired:
                continue
    metrics = {
        "elapsed_seconds": time.monotonic() - started,
        "exit_code": status if status >= 0 else 128 - status,
        "peak_sampled_host_used_bytes": peak,
        "memory_samples": samples,
    }
    try:
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(metrics, indent=2) + "\n")
    except OSError as error:
        print(f"E2E metrics unavailable: {error}", file=sys.stderr)
    return metrics["exit_code"]


def read_rows(paths, numeric_start, width):
    rows = []
    for path in sorted(paths):
        try:
            for line in path.read_text().splitlines():
                cells = line.split("\t")
                if len(cells) != width:
                    raise ValueError(f"expected {width} fields")
                numbers = [int(value) for value in cells[numeric_start:]]
                if any(value < 0 for value in numbers):
                    raise ValueError("negative elapsed time")
                rows.append(cells[:numeric_start] + numbers)
        except (OSError, ValueError) as error:
            print(f"Skipping malformed E2E metric {path}: {error}", file=sys.stderr)
    return rows


def summary(artifacts):
    lines = ["## E2E execution timings", ""]
    try:
        run = json.loads((artifacts / "run-metrics.json").read_text())
        lines.append(f"Launcher wall time: {run['elapsed_seconds']:.1f}s (exit {run['exit_code']}).")
        peak = run["peak_sampled_host_used_bytes"]
        if peak is not None:
            lines.append(f"Peak sampled runner-wide used memory: {peak / 1024**2:.0f} MiB "
                         f"({run['memory_samples']} samples, includes other runner processes and Docker; not RSS).")
        else:
            lines.append("Runner-wide memory unavailable on this host.")
    except (OSError, ValueError, KeyError, TypeError):
        lines.append("Launcher wall time and memory unavailable.")
    launches = read_rows(artifacts.glob("browser-launches/browser-launch-*.tsv"), 2, 3)
    if launches:
        lines.append(f"Browser session launches: {len(launches)}, {sum(r[2] for r in launches)/1000:.1f}s "
                     "(included in measured test setup where applicable).")
        lines.extend(["", "| Session | Outcome | Launch (ms) |", "|---|---|---:|"])
        for label, outcome, elapsed in launches:
            lines.append(f"| {label} | {outcome} | {elapsed} |")
    timings = read_rows(artifacts.rglob("timing.tsv"), 2, 7)
    lines.append("")
    if timings:
        totals = [sum(row[i] for row in timings) / 1000 for i in range(2, 7)]
        lines.append(f"Tests measured: {len(timings)}; reset: {totals[0]:.1f}s (included in setup); "
                     f"setup: {totals[1]:.1f}s; body: {totals[2]:.1f}s; "
                     f"teardown: {totals[3]:.1f}s; summed lifecycles: {totals[4]:.1f}s (may overlap).")
        classes = {}
        for label, outcome, _, _, _, _, total in timings:
            class_name, separator, method = label.partition(".")
            if not (separator and method and class_name.isidentifier()):
                continue
            count, failures, elapsed = classes.get(class_name, (0, 0, 0))
            classes[class_name] = (count + 1, failures + (outcome == "failed"), elapsed + total)
        if classes:
            lines.extend(["", "Largest test classes by summed lifecycle (not wall time):",
                          "", "| Class | Tests | Failed | Sum (ms) |", "|---|---:|---:|---:|"])
            ranked = sorted(classes.items(), key=lambda item: (-item[1][2], item[0]))
            for name, (count, failures, elapsed) in ranked[:5]:
                lines.append(f"| {name} | {count} | {failures} | {elapsed} |")
        lines.extend(["", "| Test | Outcome | Reset | Setup | Body | Teardown | Total (ms) |",
                      "|---|---|---:|---:|---:|---:|---:|"])
        for row in sorted(timings, key=lambda row: row[6], reverse=True)[:10]:
            lines.append("| " + " | ".join(str(cell).replace("|", "/") for cell in row) + " |")
    else:
        lines.append("No per-test timings were produced.")
    size = sum(path.stat().st_size for path in artifacts.rglob("*") if path.is_file())
    lines.extend(["", f"Uncompressed evidence size: {size / 1024**2:.2f} MiB.", ""])
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="action", required=True)
    run = sub.add_parser("run")
    run.add_argument("--output", type=Path, required=True)
    run.add_argument("command", nargs=argparse.REMAINDER)
    report = sub.add_parser("summary")
    report.add_argument("--artifacts", type=Path, required=True)
    report.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.action == "run":
        command = args.command[1:] if args.command[:1] == ["--"] else args.command
        if not command:
            parser.error("run requires a command")
        return measure(command, args.output)
    with args.output.open("a") as output:
        output.write(summary(args.artifacts) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
