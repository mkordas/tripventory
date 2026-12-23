#!/usr/bin/env python3
"""Prove prior exact tested product CI once, without reusing skipped or failed jobs."""
import argparse
import json
import re
import subprocess
import sys

LANES = {
    "jvm": (
        "JVM, shared, Compose and profiled backend packages",
        "JVM backend tests (remaining packages)",
        "JVM, shared and backend",
    ),
    "android": ("Android build and instrumentation",),
    "web": (
        "Build web E2E bundle",
        "Web E2E (chromium / explore)",
        "Web E2E (chromium / journeys)",
        "Web E2E (chromium / discovery)",
        "Web E2E (chromium)",
    ),
}


def positive_int(value):
    return type(value) is int and value > 0


def candidate(runs, pr, head, current_run):
    """Use newest completed matching run only; never hide a newer failure."""
    for run in sorted(runs, key=lambda r: (r.get("run_number") if positive_int(r.get("run_number")) else 0,
                                          r.get("id") if positive_int(r.get("id")) else 0), reverse=True):
        if (run.get("id") == current_run or run.get("event") != "pull_request"
                or run.get("head_sha") != head or run.get("status") != "completed"
                or run.get("path") != ".github/workflows/ci.yml"
                or not any(p.get("number") == pr and p.get("head", {}).get("sha") == head
                           for p in run.get("pull_requests") or [])):
            continue
        if (run.get("conclusion") == "success" and positive_int(run.get("id"))
                and positive_int(run.get("run_attempt"))):
            return run
        return None
    return None


def reuse_lanes(jobs, run_id, merge_sha, attempt=None):
    """Only actual successful executions on the same attested merge are reusable."""
    by_name = {}
    duplicates = set()
    for job in jobs:
        name = job.get("name")
        if name in by_name:
            duplicates.add(name)
        by_name[name] = job

    def successful(name):
        job = by_name.get(name, {})
        return (name not in duplicates and job.get("run_id") == run_id
                and job.get("status") == "completed" and job.get("conclusion") == "success"
                and (attempt is None or job.get("run_attempt", attempt) == attempt))

    selector = "Select jobs for this change"
    marker = f"Tested PR merge [sha={merge_sha}]"
    if not successful(selector):
        return {lane: False for lane in LANES}
    markers = [s for s in by_name[selector].get("steps") or [] if s.get("name") == marker]
    if len(markers) != 1 or markers[0].get("conclusion") != "success" or markers[0].get("status") != "completed":
        return {lane: False for lane in LANES}
    lanes = {lane: all(successful(name) for name in names) for lane, names in LANES.items()}
    # The Android check name remains present on reused Ready runs. Require the
    # actual build and device-test steps, not a prior reuse-only success.
    if lanes["android"]:
        steps = by_name[LANES["android"][0]].get("steps") or []
        for name in ("Build Android debug and instrumentation APKs", "Run Android instrumentation tests"):
            matching = [step for step in steps if step.get("name") == name]
            if len(matching) != 1 or matching[0].get("conclusion") != "success" or matching[0].get("status") != "completed":
                lanes["android"] = False
    return lanes


def gh(endpoint):
    # The URL is pinned to the exact workflow, then the exact attempt.
    raw = subprocess.check_output(["gh", "api", "--paginate", "--slurp", endpoint], text=True, timeout=30)
    pages = json.loads(raw)
    if not isinstance(pages, list) or not pages:
        raise ValueError("unexpected API pages")
    return pages


def resolve(repo, pr, head, merge_sha, current_run):
    if not re.fullmatch(r"[a-zA-Z0-9._-]+/[a-zA-Z0-9._-]+", repo):
        raise ValueError("invalid repo")
    if not all(re.fullmatch(r"[0-9a-f]{40}", sha) for sha in (head, merge_sha)):
        raise ValueError("invalid SHA")
    runs = [r for page in gh(f"repos/{repo}/actions/workflows/ci.yml/runs?event=pull_request&status=completed&head_sha={head}&per_page=100")
            for r in page["workflow_runs"]]
    run = candidate(runs, pr, head, current_run)
    if not run:
        return None, {lane: False for lane in LANES}
    rid, attempt = run["id"], run["run_attempt"]
    jobs = [job for page in gh(f"repos/{repo}/actions/runs/{rid}/attempts/{attempt}/jobs?per_page=100") for job in page["jobs"]]
    return (rid, attempt), reuse_lanes(jobs, rid, merge_sha, attempt)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--repo", required=True)
    parser.add_argument("--pr", type=int, required=True)
    parser.add_argument("--head", required=True)
    parser.add_argument("--merge", required=True)
    parser.add_argument("--run", type=int, required=True)
    args = parser.parse_args()
    try:
        evidence, lanes = resolve(args.repo, args.pr, args.head, args.merge, args.run)
    except (OSError, subprocess.SubprocessError, ValueError, TypeError, KeyError, AttributeError) as exc:
        print(f"Exact prior product CI could not be verified; running fresh lanes ({type(exc).__name__}).", file=sys.stderr)
        evidence, lanes = None, {lane: False for lane in LANES}
    if evidence and any(lanes.values()):
        print(f"Exact merge {args.merge}: proven prior run {evidence[0]} attempt {evidence[1]} for {', '.join(k for k, v in lanes.items() if v)}", file=sys.stderr)
    for lane, reusable in lanes.items():
        print(f"{lane}={'true' if reusable else 'false'}")


if __name__ == "__main__":
    main()
