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

LANES = {
    "jvm": ("JVM, shared, Compose and profiled backend packages",
            "JVM backend tests (remaining packages)"),
    "web": ("Web E2E (chromium / explore)", "Web E2E (chromium / journeys)",
            "Web E2E (chromium / discovery)"),
    "android": ("Android build and instrumentation",),
    "ios": ("iOS Simulator framework and XCUITest",),
}
MARKER = re.compile(r"Tested PR merge \[sha=([a-f0-9]{40})\]")


def gh(endpoint):
    return json.loads(subprocess.check_output(["gh", "api", endpoint], text=True, timeout=30))


def lane_verdict(jobs, names):
    """True: every job passed. False: one failed. None: no verdict in this run."""
    found = {job["name"]: job.get("conclusion") for job in jobs}
    results = [found.get(name) for name in names]
    if any(result in ("failure", "timed_out") for result in results):
        return False
    return True if all(result == "success" for result in results) else None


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
        for lane, names in LANES.items():
            if lane in decided:
                continue
            verdict = lane_verdict(jobs, names)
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
