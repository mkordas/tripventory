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
# The focused WebKit recovery check is part of the same required Web lane.
# A previous Chromium-only success or a failed recovery must never skip it.
_WEB_SHARDS["Web E2E (webkit / recovery)"] = ("Run PostGIS-backed web E2E",)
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
    """True: all real tests passed. False: unsafe evidence. None: unselected or cancelled."""
    results = []
    for name, steps in required.items():
        matching = [job for job in jobs if job["name"] == name]
        if len(matching) > 1:
            return False
        if not matching:
            results.append(None)
            continue
        job = matching[0]
        conclusion = job.get("conclusion")
        if conclusion not in ("success", "skipped", "cancelled"):
            # A newer failure, pending result or unknown conclusion must not
            # be hidden by an earlier green run.
            return False
        actual = job.get("steps") or []
        for test_name in steps:
            matches = [step for step in actual if step["name"] == test_name]
            if len(matches) > 1:
                return False
            if matches and matches[0].get("conclusion") in (
                    "failure", "timed_out", "action_required", "startup_failure", "stale"):
                return False
            if conclusion == "success" and (
                    len(matches) != 1 or matches[0].get("conclusion") != "success"):
                return False
        results.append(conclusion)
    return True if all(result == "success" for result in results) else None


def tested_merge(jobs):
    selectors = [job for job in jobs if job["name"] == "Select jobs for this change"]
    if len(selectors) != 1 or selectors[0].get("conclusion") != "success":
        return None
    markers = [(match.group(1), step.get("conclusion"))
               for step in selectors[0].get("steps") or []
               for match in [MARKER.fullmatch(step["name"])] if match]
    return markers[0][0] if len(markers) == 1 and markers[0][1] == "success" else None


def find(api, repo, number, head, base_ref, current_run, revision=None):
    runs = api(f"repos/{repo}/actions/workflows/ci.yml/runs?event=pull_request"
               f"&head_sha={head}&per_page=30")["workflow_runs"]
    runs = sorted(
        (run for run in runs
         if run["id"] != current_run and run.get("head_sha") == head
         and any(link.get("number") == number and link["head"]["sha"] == head
                 and link["base"]["ref"] == base_ref for link in run.get("pull_requests") or [])),
        key=lambda run: (run["created_at"], run["id"]), reverse=True)
    decided, reused = set(), {}
    for index, run in enumerate(runs[:10]):
        payload = api(f"repos/{repo}/actions/runs/{run['id']}/jobs?filter=latest&per_page=100")
        jobs = payload["jobs"]
        if payload["total_count"] != len(jobs):
            break
        merge = tested_merge(jobs)
        # A build is not test evidence. Only offer the latest exact merge to
        # the Ready build, which still runs every selected browser shard.
        if (index == 0 and revision and merge == revision and run.get("run_attempt") == 1
                and lane_verdict(jobs, {"Build web E2E bundle": LANES["web"]["Build web E2E bundle"]})):
            reused["backend_run"] = str(run["id"])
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
                      os.environ["HEAD_SHA"], os.environ["BASE_REF"], int(os.environ["GITHUB_RUN_ID"]),
                      os.environ["GITHUB_SHA"])
    except (OSError, KeyError, TypeError, ValueError, subprocess.SubprocessError) as error:
        print(f"::warning::Cannot verify earlier CI evidence; running every selected job ({type(error).__name__}).",
              file=sys.stderr)
    print(f"backend_run={reused.get('backend_run', '')}")
    for lane in LANES:
        print(f"reuse_{lane}={'true' if lane in reused else 'false'}")
        print(f"reuse_{lane}_from={reused.get(lane, '')}")


if __name__ == "__main__":
    main()
