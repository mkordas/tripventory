"""Paired, same-runner performance comparison; no external service or dependencies."""
import json
import math
import os
from pathlib import Path
import re
import shutil
import statistics
import subprocess
import sys
import xml.etree.ElementTree as ET

BENCHMARKS = {
    "backend": (
        "backend/src/test/kotlin/io/tripventory/performance/QueryBudgetPerformanceTest.kt",
        "io.tripventory.performance.QueryBudgetPerformanceTest",
        "backend/build/test-results/test",
        frozenset(("logbook.first.p95", "logbook.deep.p95", "overview.all.p95",
                   "overview.year.p95", "overview.era.p95", "footprint.projection.p95",
                   "footprint.sources.p95", "sets.list.p95", "sets.members.p95")),
    ),
    "shared": (
        "shared/src/commonTest/kotlin/io/tripventory/shared/explore/ExploreIndexBenchmarkTest.kt",
        "io.tripventory.shared.explore.ExploreIndexBenchmarkTest",
        "shared/build/test-results/jvmTest",
        frozenset(("explore.build.p50", "explore.viewport.p50", "explore.global.p50")),
    ),
}
MARKER = re.compile(r"^TRIPVENTORY_BENCHMARK ([a-z0-9.]+) (\S+)$")
ROUNDS = (("base", "pr"), ("pr", "base"), ("base", "pr"))
MIN_DELTA_MS = 1.0
MIN_RATIO = 1.30
WARN_RATIO = 1.10
BACKEND_BUDGET_MS = 50.0


def parse_report(path, class_name, expected):
    root = ET.parse(path).getroot()
    cases = root.findall("testcase")
    # KMP uses a short suite name with a [jvm] suffix, but the testcase classname remains qualified.
    suite_names = {class_name, class_name.rsplit(".", 1)[-1] + "[jvm]"}
    if (root.tag != "testsuite" or root.get("name") not in suite_names or not cases
            or any(case.get("classname") != class_name or any(
                case.find(tag) is not None for tag in ("failure", "error", "skipped")
            ) for case in cases)):
        raise ValueError(f"Failed, skipped or unexpected test report: {class_name}")
    metrics = {}
    for output in root.iter("system-out"):
        for line in (output.text or "").splitlines():
            if not line.startswith("TRIPVENTORY_BENCHMARK "):
                continue
            match = MARKER.fullmatch(line)
            if not match:
                raise ValueError("Malformed benchmark metric")
            name, raw = match.groups()
            value = float(raw)
            if name in metrics or not math.isfinite(value) or value <= 0:
                raise ValueError(f"Invalid or duplicate metric: {name}")
            metrics[name] = value
    if metrics.keys() != expected:
        raise ValueError(f"Metric mismatch: missing={expected - metrics.keys()}, "
                         f"unexpected={metrics.keys() - expected}")
    return metrics


def verdict(base, pr):
    """Three predeclared paired runs; every pair must corroborate a hard regression."""
    if len(base) != len(ROUNDS) or len(pr) != len(ROUNDS):
        raise ValueError("Incomplete paired series")
    ratios = [p / b for b, p in zip(base, pr)]
    materially_slower = [ratio > MIN_RATIO and p - b >= MIN_DELTA_MS
                         for ratio, b, p in zip(ratios, base, pr)]
    median_ratio = statistics.median(ratios)
    if all(materially_slower):
        return "REGRESSION", median_ratio
    if any(materially_slower) or (median_ratio > MIN_RATIO):
        return "INCONCLUSIVE", median_ratio
    if median_ratio > WARN_RATIO:
        return "WARNING", median_ratio
    return "OK", median_ratio


def budget_verdict(base, pr):
    """Distinguish a newly broken 50 ms budget from an existing or noisy breach."""
    if len(base) != len(ROUNDS) or len(pr) != len(ROUNDS):
        raise ValueError("Incomplete paired series")
    base_misses = sum(value >= BACKEND_BUDGET_MS for value in base)
    pr_misses = sum(value >= BACKEND_BUDGET_MS for value in pr)
    if base_misses == 0 and pr_misses == len(ROUNDS):
        return "NEW BUDGET BREACH"
    if base_misses or pr_misses:
        return f"50 ms misses: base {base_misses}/3, PR {pr_misses}/3"
    return "within budget"


def execute(root, destination):
    destination.mkdir(parents=True, exist_ok=True)
    command = ["./gradlew", "-Ptripventory.backendOnly=true", "--no-build-cache",
               "--max-workers=1", "--console=plain", "--stacktrace",
               ":shared:jvmTest", "--tests", BENCHMARKS["shared"][1], "--rerun",
               ":backend:test", "--tests", BENCHMARKS["backend"][1], "--rerun"]
    # The task-specific --rerun forces fresh test execution, not recompilation of every task.
    for _, _, report_dir, _ in BENCHMARKS.values():
        shutil.rmtree(root / report_dir, ignore_errors=True)
    with (destination / "gradle.log").open("w") as log:
        # Normal CI still asserts the absolute budget; paired runs evaluate it across all pairs.
        env = dict(os.environ, TRIPVENTORY_PAIRED_BENCHMARK="true")
        result = subprocess.run(command, cwd=root, stdout=log, stderr=subprocess.STDOUT,
                                env=env, check=False)
    values = {}
    errors = []
    for _, class_name, report_dir, expected in BENCHMARKS.values():
        filename = f"TEST-{class_name}.xml"
        source = root / report_dir / filename
        if source.is_file():
            shutil.copyfile(source, destination / filename)
        try:
            values.update(parse_report(source, class_name, expected))
        except (ValueError, OSError, ET.ParseError) as error:
            errors.append(str(error))
    if result.returncode:
        errors.append(f"Gradle exit {result.returncode}")
    (destination / "result.json").write_text(json.dumps(
        {"metrics": values, "errors": errors}, indent=2) + "\n")
    return values, errors


def revision(root):
    return subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=root, text=True).strip()


def compare(base, candidate, output):
    output.mkdir(parents=True, exist_ok=True)
    base_sha, pr_sha = revision(base), revision(candidate)
    # Use one harness on both revisions (also bootstraps the first PR, whose base
    # does not yet emit metrics). Only these two test sources are overlaid.
    # An incompatible base is reported, not silently benchmarked differently.
    changed_harness = []
    for source, _, _, _ in BENCHMARKS.values():
        if not (base / source).is_file() or (base / source).read_bytes() != (candidate / source).read_bytes():
            changed_harness.append(source)
            (base / source).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(candidate / source, base / source)
    roots = {"base": base, "pr": candidate}
    collected = {"base": [], "pr": []}
    failures = {"base": [], "pr": []}
    for number, order in enumerate(ROUNDS, 1):
        for side in order:
            print(f"Benchmark pair {number}/{len(ROUNDS)}: {side}", flush=True)
            values, errors = execute(roots[side], output / f"pair-{number}-{side}")
            collected[side].append(values)
            if errors:
                failures[side].append(number)
                print(f"::warning::{side} pair {number} incomplete; see performance-comparison artifact")
                for error in errors:
                    print(f"  {error}", flush=True)
                log = output / f"pair-{number}-{side}" / "gradle.log"
                if log.is_file():
                    for line in log.read_text(errors="replace").splitlines():
                        if " FAILED" in line or line.startswith("e: "):
                            print(f"  {line[:500]}", flush=True)
    lines = ["## Continuous performance comparison", "",
             f"Base: `{base_sha}`", f"Proposed merge: `{pr_sha}`", "",
             "Same runner; fixed 3 paired rounds, alternating order; lower is better. "
             "Median paired percentage change; times are median of three run-level metrics.", ""]
    if changed_harness:
        lines += ["Candidate benchmark sources were used on both revisions (harness differs from base). "
                  "Review fixture changes independently; the same harness must run on both revisions.", ""]
    # A missing baseline cannot establish a passing paired comparison.
    hard_failure = bool(failures["pr"] or failures["base"])
    regressions = []
    if failures["pr"]:
        lines += [f"**ERROR:** candidate benchmark failed or was incomplete in pairs {failures['pr']}.", ""]
    baseline_blocked = bool(changed_harness and failures["base"] and not failures["pr"])
    if baseline_blocked:
        details = (f"The changed harness passed on the candidate, but the baseline did not produce all paired "
                   f"measurements (pairs {failures['base']}). No comparison passed. Check the baseline logs. "
                   "If the harness needs candidate-only API or fixtures, land that API/fixture change with "
                   "the base-compatible harness first; introduce the new harness in a follow-up PR.")
        lines += ["**BLOCKED: BASELINE_NOT_COMPARABLE.** " + details, ""]
        print("::error title=BASELINE_NOT_COMPARABLE::" + details)
    elif failures["base"]:
        lines += [f"**ERROR:** baseline benchmark failed or was incomplete in pairs {failures['base']}. "
                  "No relative pass is claimed; inspect the baseline logs.", ""]
    if not any(failures.values()):
        lines += ["| Metric | Base (ms) | PR (ms) | Change | Verdict | 50 ms budget |",
                  "|---|---:|---:|---:|---|---|"]
        for metric in sorted(set().union(*(v[3] for v in BENCHMARKS.values()))):
            b = [v[metric] for v in collected["base"]]
            p = [v[metric] for v in collected["pr"]]
            status, ratio = verdict(b, p)
            budget = budget_verdict(b, p) if metric in BENCHMARKS["backend"][3] else "—"
            lines.append(f"| {metric} | {statistics.median(b):.3f} | {statistics.median(p):.3f} "
                         f"| {(ratio - 1) * 100:+.1f}% | {status} | {budget} |")
            if budget == "NEW BUDGET BREACH":
                regressions.append(metric)
                print(f"::error::{metric}: new confirmed 50 ms budget breach")
            elif budget.startswith("50 ms misses"):
                print(f"::warning::{metric}: {budget}")
            if status == "REGRESSION":
                regressions.append(metric)
                print(f"::error::{metric}: confirmed regression ({(ratio - 1) * 100:+.1f}%)")
            elif status in ("WARNING", "INCONCLUSIVE"):
                print(f"::warning::{metric}: {status} ({(ratio - 1) * 100:+.1f}%)")
    lines += ["", "Hard relative regression: >30% and >=1 ms slower in every pair. "
              "A new 50 ms breach fails when all base runs meet the budget and all PR runs miss it. "
              "Normal CI still asserts the 50 ms budget on every run. "
              "Raw per-pair results, test XML and Gradle logs are in the performance-comparison artifact."]
    report = "\n".join(lines) + "\n"
    (output / "summary.md").write_text(report)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
            summary.write(report)
    print(report)
    return 2 if baseline_blocked else int(hard_failure or bool(regressions))


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit("usage: performance_compare.py BASE_DIR CANDIDATE_DIR OUTPUT_DIR")
    base, candidate, output = (Path(arg).resolve() for arg in sys.argv[1:])
    if base == candidate:
        sys.exit("Use separate baseline and candidate checkouts")
    sys.exit(compare(base, candidate, output))
