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
import time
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
        frozenset(("explore.build.p50", "explore.viewport.p50", "explore.global.p50",
                    "explore.first.build.p50", "explore.first.viewport.p50", "explore.first.global.p50")),
    ),
}
MARKER = re.compile(r"^TRIPVENTORY_BENCHMARK ([a-z0-9.]+) (\S+)$")
KOTLIN_COMPILE_FAILURE = re.compile(r"^> Task :[\w:.\-]*:compile[\w]*Kotlin[\w]* FAILED$")
ROUNDS = (("base", "pr"), ("pr", "base"), ("pr", "base"), ("base", "pr"))
CONFIRMATION_ROUNDS = (("pr", "base"), ("base", "pr"))
# Tail/median companion metrics are diagnostic; the existing backend p95 and Explore p50 gates remain.
GATED_METRICS = {key: value[3] for key, value in BENCHMARKS.items()}
BENCHMARKS = {
    key: (*value[:3], value[3] | frozenset(
        metric.rsplit(".", 1)[0] + (".p50" if key == "backend" else ".p95")
        for metric in value[3]))
    for key, value in BENCHMARKS.items()
}

# These two isolated domains do not feed ExploreIndex or its synthetic fixture.
# They still trigger backend measurement (the backend consumes shared facts).
WRAPPED_ONLY_PREFIXES = tuple(
    f"shared/src/{source}/kotlin/io/tripventory/shared/domain/{domain}/"
    for source in ("commonMain", "commonTest") for domain in ("wrapped", "motion")
)
NON_BENCHMARK_PREFIXES = ("composeApp/src/", "androidApp/src/", "e2eTest/src/", "docs/", "scripts/screenshot-views/")
# Agent instructions, the standalone ticket dispatcher and the local
# interactive launcher do not feed Gradle or either benchmark. The standalone
# research workflow also validates its own files without changing product. Keep their
# normal workflow/Backlog Doctor checks unchanged.
NON_BENCHMARK_FILES = frozenset({
    "AGENTS.md",
    ".agents/skills/next/SKILL.md",
    # Screenshot capture and its harness are validated outside the paired Gradle suites.
    ".github/workflows/render-pr-screenshots.yml",
    "scripts/tests/test_pr_screenshot_workflow.py",
    ".github/workflows/top-1000-research.yml",
    "scripts/backlog-item.sh",
    "scripts/test-backlog-item.sh",
    # The release graph test reads documentation/status only, not the measured application.
    "scripts/tests/test_release_graph.py",
    # This provenance sidecar is validated by CI/data doctor; canonical runtime pins are separate.
    "scripts/data/coordinate-provenance.json",
    # Local dispatcher/publisher and their regression fixtures are not Gradle benchmark inputs.
    "scripts/check-changed.sh",
    "scripts/test-check-changed.sh",
    "scripts/next-packet.py",
    "scripts/preflight-push.sh",
    "scripts/tests/test_preflight_push.py",
    "scripts/next-local.zsh",
    "scripts/next-workflow.sh",
    "scripts/preflight.py",
    "scripts/tests/test_preflight.py",
    "scripts/tests/test_privacy_scan.py",
    "scripts/test-claim-integration.sh",
    "scripts/tests/test_next_packet.py",
    "scripts/tests/test_next_local.py",
    # The browser launcher and its stubbed tests are not used by paired Gradle benchmarks.
    "scripts/run-web-e2e.sh",
    "scripts/tests/test_run_web_e2e.py",
    # Git merge diagnostics and their fixture are exercised by ordinary JVM CI.
    "scripts/pr-merge-matrix.py",
    "scripts/tests/test_pr_merge_matrix.py",
    # Protected-main admission does not exercise app/runtime code; JVM CI runs its fixture.
    "scripts/preview-main-preflight.sh",
    "scripts/preview-main-admission.sh",
    "scripts/tests/test_preview_main_admission.py",
    # The CI result reader is tested by the regular digest and never runs the measured app.
    "scripts/wait-ci.py",
    "scripts/tests/test_wait_ci.py",
    # These standalone diagnostic/test files cannot change the measured JVM app.
    "scripts/ci-failures.py",
    "scripts/tests/test_ci_failures.py",
    "scripts/tests/test_local_country_fixture_ids.py",
})
# Comparator code and policy fixtures are validated by Python tests and the
# controlled same-revision calibration. They do not change the app measured
# by the ordinary paired baseline/candidate comparison.
COMPARISON_TOOLING = frozenset({
    ".github/workflows/performance.yml",
    "scripts/performance_compare.py",
    "scripts/tests/test_performance_compare.py",
    "scripts/tests/test_performance_workflow_reuse.py",
})
# A workflow edit must still exercise the real calibration harness. Policy
# fixture edits are covered by the workflow's Python tests without running Gradle.
CALIBRATION_INPUTS = frozenset({
    ".github/workflows/performance.yml",
    "scripts/performance_compare.py",
    "shared/src/commonTest/kotlin/io/tripventory/shared/explore/ExploreIndexBenchmarkTest.kt",
})


def select_benchmarks(paths):
    """Conservative product scope: unknown/build/runtime fixture inputs run both suites."""
    selected = set()
    for path in paths:
        # Catalogue narratives/approval notes live beside real art inputs.
        # Exempt Markdown only; SVG, manifests, registries and unknown inputs
        # stay on the conservative path.
        if path in NON_BENCHMARK_FILES or path in COMPARISON_TOOLING or path.startswith(NON_BENCHMARK_PREFIXES) or (
            path.startswith("catalogue-art/") and path.endswith(".md")
        ):
            continue
        if path.startswith(WRAPPED_ONLY_PREFIXES):
            selected.add("backend")
        elif path.startswith("backend/src/"):
            selected.add("backend")
        else:
            return set(BENCHMARKS)
    return selected


def tracked_tree(root):
    # Separate shallow checkouts may not contain the other revision. Compare complete
    # tracked tree entries (including mode/type/blob), not a merge-base approximation.
    output = subprocess.check_output(["git", "ls-tree", "-r", "-z", "HEAD"], cwd=root)
    result = {}
    for entry in output.split(b"\0"):
        if entry:
            metadata, path = entry.split(b"\t", 1)
            result[os.fsdecode(path)] = metadata
    return result


def changed_paths(base, candidate):
    old, new = tracked_tree(base), tracked_tree(candidate)
    return {path for path in old.keys() | new.keys() if old.get(path) != new.get(path)}


def validate_series(base, pr):
    if len(base) != len(pr) or len(base) not in (len(ROUNDS), len(ROUNDS) + len(CONFIRMATION_ROUNDS)):
        raise ValueError("Incomplete paired series")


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
    """Confirm 3/4 initial signals; fail on 5/6 with median change >30%."""
    validate_series(base, pr)
    ratios = [p / b for b, p in zip(base, pr)]
    materially_slower = [ratio > MIN_RATIO and p - b >= MIN_DELTA_MS
                         for ratio, b, p in zip(ratios, base, pr)]
    median_ratio = statistics.median(ratios)
    required = 3 if len(base) == len(ROUNDS) else 5
    if sum(materially_slower) >= required and median_ratio > MIN_RATIO:
        return "REGRESSION", median_ratio
    if any(materially_slower) or (median_ratio > MIN_RATIO):
        return "INCONCLUSIVE", median_ratio
    if median_ratio > WARN_RATIO:
        return "WARNING", median_ratio
    return "OK", median_ratio


def budget_ms(metric):
    if (os.getenv("GITHUB_ACTIONS") == "true"
            and os.getenv("GITHUB_WORKFLOW") == "Continuous performance comparison"
            and metric in {"overview.all.p95", "overview.year.p95", "overview.era.p95"}):
        return 60.0
    return BACKEND_BUDGET_MS


def budget_verdict(base, pr, metric=None):
    """Distinguish a newly broken budget from an existing or noisy breach."""
    validate_series(base, pr)
    limit = budget_ms(metric)
    base_misses = sum(value >= limit for value in base)
    pr_misses = sum(value >= limit for value in pr)
    required = 3 if len(pr) == len(ROUNDS) else 5
    new_misses = sum(b < limit <= p for b, p in zip(base, pr))
    if new_misses >= required:
        return "NEW BUDGET BREACH"
    if base_misses or pr_misses:
        return f"{limit:g} ms misses: base {base_misses}/{len(base)}, PR {pr_misses}/{len(pr)}"
    return "within budget"


def execute(root, destination, selected):
    destination.mkdir(parents=True, exist_ok=True)
    command = ["./gradlew", "-Ptripventory.backendOnly=true", "--no-build-cache",
               "--max-workers=1", "--console=plain", "--stacktrace"]
    tasks = {"shared": ":shared:jvmTest", "backend": ":backend:test"}
    for key in ("shared", "backend"):
        if key in selected:
            command += [tasks[key], "--tests", BENCHMARKS[key][1], "--rerun"]
    # The task-specific --rerun forces fresh test execution, not recompilation of every task.
    for _, _, report_dir, _ in (BENCHMARKS[key] for key in sorted(selected)):
        shutil.rmtree(root / report_dir, ignore_errors=True)
    with (destination / "gradle.log").open("w") as log:
        # Normal CI still asserts the absolute budget; paired runs evaluate it across all pairs.
        env = dict(os.environ, TRIPVENTORY_PAIRED_BENCHMARK="true")
        result = subprocess.run(command, cwd=root, stdout=log, stderr=subprocess.STDOUT,
                                env=env, check=False)
    values = {}
    errors = []
    for _, class_name, report_dir, expected in (BENCHMARKS[key] for key in sorted(selected)):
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


def compare(base, candidate, output, selected=None):
    started = time.monotonic()
    output.mkdir(parents=True, exist_ok=True)
    base_sha, pr_sha = revision(base), revision(candidate)
    selected = set(BENCHMARKS) if selected is None else set(selected)
    if not selected <= BENCHMARKS.keys():
        raise ValueError("Unknown benchmark suite")
    metrics = set().union(*(BENCHMARKS[key][3] for key in selected))
    gated = set().union(*(GATED_METRICS[key] for key in selected))
    backend_metrics = GATED_METRICS["backend"] if "backend" in selected else set()
    # Use one harness on both revisions (also bootstraps the first PR, whose base
    # does not yet emit metrics). Only these two test sources are overlaid.
    # An incompatible base is reported, not silently benchmarked differently.
    changed_harness = []
    for source, _, _, _ in (BENCHMARKS[key] for key in sorted(selected)):
        if not (base / source).is_file() or (base / source).read_bytes() != (candidate / source).read_bytes():
            changed_harness.append(source)
            (base / source).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(candidate / source, base / source)
    roots = {"base": base, "pr": candidate}
    collected = {"base": [], "pr": []}
    failures = {"base": [], "pr": []}

    stopped_on_compile_failure = False

    def run_rounds(rounds, offset=0):
        nonlocal stopped_on_compile_failure
        for number, order in enumerate(rounds, offset + 1):
            for side in order:
                print(f"Benchmark pair {number}: {side}", flush=True)
                values, errors = execute(roots[side], output / f"pair-{number}-{side}", selected)
                collected[side].append(values)
                if errors:
                    failures[side].append(number)
                    print(f"::warning::{side} pair {number} incomplete; see performance-comparison artifact")
                    for error in errors:
                        print(f"  {error}", flush=True)
                    log = output / f"pair-{number}-{side}" / "gradle.log"
                    if log.is_file():
                        log_lines = log.read_text(errors="replace").splitlines()
                        for line in log_lines:
                            if " FAILED" in line or line.startswith("e: "):
                                print(f"  {line[:500]}", flush=True)
                        if side == "pr" and any(KOTLIN_COMPILE_FAILURE.fullmatch(line) for line in log_lines):
                            stopped_on_compile_failure = True
                            return

    def series(metric):
        return ([v[metric] for v in collected["base"]], [v[metric] for v in collected["pr"]])

    initial_flags = {}
    if selected:
        run_rounds(ROUNDS)
        if not any(failures.values()):
            for metric in sorted(gated):
                b, p = series(metric)
                if verdict(b, p)[0] == "REGRESSION" or (
                        metric in backend_metrics and budget_verdict(b, p, metric) == "NEW BUDGET BREACH"):
                    initial_flags[metric] = (verdict(b, p)[0], budget_verdict(b, p, metric) if metric in backend_metrics else "—")
            if initial_flags:
                print("Predeclared confirmation: " + ", ".join(initial_flags), flush=True)
                run_rounds(CONFIRMATION_ROUNDS, len(ROUNDS))

    lines = ["## Continuous performance comparison", "",
             f"Base: `{base_sha}`", f"Proposed merge: `{pr_sha}`", "",
             "Selected suites: " + (", ".join(sorted(selected)) or "none (no affected benchmark inputs)"),
             "Not measured: " + (", ".join(sorted(BENCHMARKS.keys() - selected)) or "none"), "",
             "Same runner; four balanced paired rounds; two additional balanced pairs only "
             "for a 3/4 material regression or new budget breach. All samples are retained. "
             "Median paired percentage change; times are median run-level metrics.", ""]
    if initial_flags:
        lines += ["Initial four-pair hard findings: " + ", ".join(
            f"{metric} ({relative}; {budget})" for metric, (relative, budget) in initial_flags.items()), ""]
    if not selected:
        lines += ["**N/A:** no affected benchmark suite; this is not a measured performance pass.", ""]
    if changed_harness:
        lines += ["Candidate benchmark sources were used on both revisions (harness differs from base). "
                  "Review fixture changes independently; the same harness must run on both revisions.", ""]
    # A missing baseline cannot establish a passing paired comparison.
    hard_failure = bool(failures["pr"] or failures["base"])
    regressions = []
    if stopped_on_compile_failure:
        lines += ["Stopped after the first candidate Kotlin compile failure; later pairs cannot make this check pass.", ""]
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
    if selected and not any(failures.values()):
        lines += ["| Metric | Base (ms) | PR (ms) | Change | Verdict | p95 budget |",
                  "|---|---:|---:|---:|---|---|"]
        for metric in sorted(metrics):
            b, p = series(metric)
            status, ratio = verdict(b, p)
            if metric not in gated:
                status = "DIAGNOSTIC"
            budget = budget_verdict(b, p, metric) if metric in backend_metrics else "—"
            lines.append(f"| {metric} | {statistics.median(b):.3f} | {statistics.median(p):.3f} "
                         f"| {(ratio - 1) * 100:+.1f}% | {status} | {budget} |")
            if budget == "NEW BUDGET BREACH":
                regressions.append(metric)
                print(f"::error::{metric}: new confirmed {budget_ms(metric):g} ms budget breach")
            elif " ms misses:" in budget:
                print(f"::warning::{metric}: {budget}")
            if status == "REGRESSION":
                regressions.append(metric)
                print(f"::error::{metric}: confirmed regression ({(ratio - 1) * 100:+.1f}%)")
            elif status in ("WARNING", "INCONCLUSIVE"):
                print(f"::warning::{metric}: {status} ({(ratio - 1) * 100:+.1f}%)")
    elapsed = time.monotonic() - started
    lines += ["", f"Comparison runtime: {elapsed:.1f} s; pairs: {min(map(len, collected.values()))}.", "",
              "Hard relative regression: >30% and >=1 ms slower in at least five of six pairs, with median change >30%. "
              "A new breach fails when at least five of six pairs cross from below to at or above the metric limit. "
              "Confirmation uses all six pairs; mixed evidence remains visible, never a retry-until-green. "
              "Hosted comparisons temporarily allow Overview and period analytics p95 below 60 ms (#1165). Other budgeted reads retain 50 ms. Local limits stay at 50 ms. "
              "Raw per-pair results, test XML and Gradle logs are in the performance-comparison artifact."]
    report = "\n".join(lines) + "\n"
    (output / "summary.md").write_text(report)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
            summary.write(report)
    print(report)
    (output / "verdict.json").write_text(json.dumps({
        "regressions": sorted(set(regressions)), "failures": failures,
        "pairs": min(map(len, collected.values())), "initial_flags": initial_flags, "elapsed_seconds": elapsed,
    }, indent=2) + "\n")
    return 2 if baseline_blocked else int(hard_failure or bool(regressions))


def write_scope(base, candidate, output):
    paths = changed_paths(base, candidate)
    selected = select_benchmarks(paths) if paths else set(BENCHMARKS)
    output.mkdir(parents=True, exist_ok=True)
    (output / "scope.json").write_text(json.dumps({
        "changed_paths": sorted(paths), "selected": sorted(selected),
        "not_measured": sorted(BENCHMARKS.keys() - selected),
        "calibrate": not CALIBRATION_INPUTS.isdisjoint(paths),
    }, indent=2) + "\n")
    return selected


def calibrate(base, candidate, output):
    """Real A/A and controlled A/B on identical disposable checkouts."""
    if revision(base) != revision(candidate):
        raise ValueError("Calibration requires identical revisions")
    for root in (base, candidate):
        if subprocess.check_output(["git", "status", "--porcelain", "--untracked-files=no"], cwd=root):
            raise ValueError("Calibration requires clean tracked files")
    if output.exists():
        raise ValueError("Use a new calibration output directory")
    aa, ab = output / "aa", output / "ab"
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
            summary.write("\n# Harness calibration (not PR comparison)\n\n")
    if compare(base, candidate, aa, {"shared"}) != 0:
        print("::error::A/A calibration failed")
        return 1
    metric = "explore.global.p50"
    measured = [json.loads(path.read_text())["metrics"][metric]
                for path in sorted(aa.glob("pair-*-base/result.json"))]
    if len(measured) not in (4, 6):
        raise ValueError("Missing A/A calibration samples")
    # This positive control validates end-to-end detection, not the verdict boundary.
    # A delay close to the observed A/A variation can be inconclusive on a hosted
    # runner even though the same revision and product thresholds behave correctly.
    # Apply twice the A/A median (at least 3 ms) to the real disposable query;
    # unit tests cover near-threshold paired samples without runner noise.
    delay_ns = max(3_000_000, round(statistics.median(measured) * 2_000_000))
    path = candidate / "shared/src/commonMain/kotlin/io/tripventory/shared/explore/ExploreIndex.kt"
    original = path.read_text()
    anchor = "fun query(q: ExploreQuery, state: ExploreState): ExploreResult {"
    if original.count(anchor) != 1:
        raise ValueError("Calibration injection anchor changed")
    injected = anchor + f"""
        if (q.bounds == null) {{
            val calibrationStart = kotlin.time.TimeSource.Monotonic.markNow()
            while (calibrationStart.elapsedNow().inWholeNanoseconds < {delay_ns}L) {{ }}
        }}"""
    (output / "injection.txt").write_text(
        f"Disposable candidate only; global query added delay {delay_ns} ns. Same committed SHA.\n")
    try:
        path.write_text(original.replace(anchor, injected, 1))
        status = compare(base, candidate, ab, {"shared"})
        evidence = json.loads((ab / "verdict.json").read_text())
    finally:
        path.write_text(original)
    success = status == 1 and metric in evidence["regressions"] and not any(evidence["failures"].values())
    message = (f"Calibration A/A: PASS; A/B injected {delay_ns / 1e6:.3f} ms into global query; "
               f"expected regression {'detected' if success else 'NOT detected'}; "
               f"A/A pairs={len(measured)}, A/B pairs={evidence['pairs']}.")
    (output / "calibration.txt").write_text(message + "\n")
    print(message)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
            summary.write("\n" + message + "\n")
    return int(not success)


if __name__ == "__main__":
    if len(sys.argv) not in (4, 5) or (len(sys.argv) == 5 and sys.argv[4] not in ("--affected", "--scope-only", "--calibrate")):
        sys.exit("usage: performance_compare.py BASE_DIR CANDIDATE_DIR OUTPUT_DIR [--affected|--scope-only|--calibrate]")
    base, candidate, output = (Path(arg).resolve() for arg in sys.argv[1:4])
    if base == candidate:
        sys.exit("Use separate baseline and candidate checkouts")
    mode = sys.argv[4] if len(sys.argv) == 5 else None
    if mode == "--calibrate":
        sys.exit(calibrate(base, candidate, output))
    selected = write_scope(base, candidate, output) if mode in ("--affected", "--scope-only") else None
    if mode != "--scope-only":
        sys.exit(compare(base, candidate, output, selected))
