#!/usr/bin/env python3
"""On ready_for_review, find CI lanes that already passed for the unchanged PR HEAD.

Prints reuse_<lane>= and reuse_<lane>_from= lines for $GITHUB_OUTPUT. The newest
earlier run with a success or failure verdict for a lane decides it; skipped and
cancelled jobs carry no verdict. Missing or unreadable evidence means "run it".
AGENTS.md "Merge eligibility": a newer base or synthetic merge SHA alone does not
invalidate green CI for the same HEAD and target branch. The merge SHA that was
actually tested is reported, never replaced by the current one.
"""
import json
import os
import re
import subprocess
import sys

# Per lane: the jobs that must pass, each with the steps that prove tests really ran.
_JVM_TESTS = {"JVM, shared, Compose and profiled backend packages": ("Run JVM verification",),
              "JVM backend tests (remaining packages)": ("Run remaining backend tests",)}
_WEB_SHARDS = {f"Web E2E (chromium / {shard})": ("Run PostGIS-backed web E2E",)
               for shard in ("explore", "journeys", "discovery")}
LANES = {
    "jvm": _JVM_TESTS,
    "web": {"Build web E2E bundle": ("Build backend JAR and production Compose Wasm distribution",),
            **_WEB_SHARDS},
    "android": {"Android build and instrumentation": (
        "Build Android debug and instrumentation APKs", "Run Android instrumentation tests")},
    "ios": {"iOS Simulator framework and XCUITest": ("Build framework, Xcode app, and run XCUITest",)},
}
MARKER = re.compile(r"Tested PR merge \[sha=([a-f0-9]{40})\]")


def gh(endpoint):
    return json.loads(subprocess.check_output(["gh", "api", endpoint], text=True, timeout=30))


def lane_verdict(jobs, required):
    """True: every job passed its test steps. False: one failed. None: no usable verdict."""
    results, proven = [], True
    for name, steps in required.items():
        matching = [job for job in jobs if job["name"] == name]
        if len(matching) != 1:
            results.append(None)
            continue
        results.append(matching[0].get("conclusion"))
        passed = [step["name"] for step in matching[0].get("steps") or [] if step.get("conclusion") == "success"]
        proven = proven and all(passed.count(step) == 1 for step in steps)
    if any(result in ("failure", "timed_out") for result in results):
        return False
    return True if proven and all(result == "success" for result in results) else None


def tested_merge(jobs):
    shas = {match.group(1) for job in jobs for step in job.get("steps") or []
            if step.get("conclusion") == "success"
            for match in [MARKER.fullmatch(step["name"])] if match}
    return shas.pop() if len(shas) == 1 else None


def find(api, repo, number, head, base_ref, current_run):
    runs = api(f"repos/{repo}/actions/workflows/ci.yml/runs?event=pull_request"
               f"&head_sha={head}&per_page=30")["workflow_runs"]
    runs = sorted(
        (run for run in runs
         if run["id"] != current_run and run.get("head_sha") == head
         and any(link.get("number") == number and link["head"]["sha"] == head
                 and link["base"]["ref"] == base_ref for link in run.get("pull_requests") or [])),
        key=lambda run: (run["created_at"], run["id"]), reverse=True)
    decided, reused = set(), {}
    for run in runs[:10]:
        payload = api(f"repos/{repo}/actions/runs/{run['id']}/jobs?filter=latest&per_page=100")
        jobs = payload["jobs"]
        if payload["total_count"] != len(jobs):
            break
        merge = tested_merge(jobs)
        for lane, required in LANES.items():
            if lane in decided:
                continue
            verdict = lane_verdict(jobs, required)
            if verdict is None:
                continue
            decided.add(lane)
            if verdict and merge:
                reused[lane] = f"run={run['id']} merge={merge}"
    return reused


def main():
    reused = {}
    try:
        reused = find(gh, os.environ["GITHUB_REPOSITORY"], int(os.environ["PR"]),
                      os.environ["HEAD_SHA"], os.environ["BASE_REF"], int(os.environ["GITHUB_RUN_ID"]))
    except (OSError, KeyError, TypeError, ValueError, subprocess.SubprocessError) as error:
        print(f"::warning::Cannot verify earlier CI evidence; running every selected job ({type(error).__name__}).",
              file=sys.stderr)
    for lane in LANES:
        print(f"reuse_{lane}={'true' if lane in reused else 'false'}")
        print(f"reuse_{lane}_from={reused.get(lane, '')}")


if __name__ == "__main__":
    main()
