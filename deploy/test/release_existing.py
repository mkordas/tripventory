#!/usr/bin/env python3
"""Formal production delivery through the two already-authorized channels."""
import json
import os
import re
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

from revision import REPO, ORIGIN, ancestor, api, green, has_artifacts, select_green, sha

WEB = "https://tripventory.app"
WORKFLOWS = {"web": "hourly.yml", "android": "android-sideload.yml"}
RELEASE_URL = f"https://github.com/{REPO}/releases/download/"
PHONE_TAG = re.compile(r"phone-([1-9][0-9]*)")
POLL_SECONDS = 30
MAX_WAIT = 70 * 60


def check_invocation(env):
    if (env.get("GITHUB_REPOSITORY") != REPO or env.get("GITHUB_REF") != "refs/heads/main"
            or env.get("GITHUB_EVENT_NAME") != "workflow_dispatch"
            or env.get("RELEASE_TARGET") != "production" or env.get("DRY_RUN") != "false"):
        raise ValueError("Production release requires an explicit non-dry-run main dispatch in the canonical repository")
    if env.get("TEST_DEPLOY_ENABLED") != "true" or env.get("PHONE_APK_ENABLED") != "true":
        raise ValueError("Both existing delivery channels must be enabled")


def public(url, head=False):
    args = ["curl", "-fsSL", "--max-time", "30"]
    if head:
        args += ["--head", "--output", "/dev/null", "--write-out", "%{http_code}"]
    else:
        args += ["--max-filesize", "4096"]
    return subprocess.check_output(args + [url], text=True).strip()


def successful_revision(target, get=api):
    target = sha(target)
    runs = get(f"actions/workflows/ci.yml/runs?branch=main&event=push&status=success&head_sha={target}&per_page=100")["workflow_runs"]
    return any(green(run, target) for run in runs)


def web_receipt(target, get=api, fetch=public):
    revisions = [sha(fetch(f"{origin}/revision.txt")) for origin in (WEB, ORIGIN)]
    if revisions[0] != revisions[1] or not ancestor(target, revisions[0], get):
        return None
    if not successful_revision(revisions[0], get) or not ancestor(revisions[0], sha(get("commits/main")["sha"]), get):
        raise ValueError("Live web revision is not a verified green ancestor of main")
    for origin in (WEB, ORIGIN):
        if json.loads(fetch(f"{origin}/actuator/health")).get("status") != "UP":
            raise ValueError("Production health check failed")
    return revisions[0]


def android_receipt(target, get=api, fetch=public):
    releases = get("releases?per_page=100")
    candidates = [(int(m.group(1)), r) for r in releases if not r.get("draft")
                  and (m := PHONE_TAG.fullmatch(r.get("tag_name", "")))]
    if not candidates:
        return None
    number, release = max(candidates, key=lambda x: x[0])
    tag = f"phone-{number}"
    actual = sha(release.get("target_commitish"))
    if not ancestor(target, actual, get):
        return None
    ref = get(f"git/ref/tags/{tag}")["object"]
    if ref.get("type") != "commit" or ref.get("sha") != actual or release.get("prerelease") is not True:
        raise ValueError("Phone release tag/provenance does not match the published commit")
    runs = get(f"actions/workflows/ci.yml/runs?branch=main&event=push&status=success&head_sha={actual}&per_page=100")["workflow_runs"]
    if not any(green(run, actual) and run.get("run_number") == number for run in runs):
        raise ValueError("Phone version is not linked to its successful main CI run")
    if not ancestor(actual, sha(get("commits/main")["sha"]), get):
        raise ValueError("Phone revision no longer belongs to main")
    assets = release.get("assets", [])
    apk = [a for a in assets if a.get("name") == "Tripventory.apk"]
    sums = [a for a in assets if a.get("name") == "SHA256SUMS"]
    if len(apk) != 1 or len(sums) != 1 or any(a.get("state") != "uploaded" or a.get("size", 0) <= 0 for a in [apk[0], sums[0]]):
        raise ValueError("Incomplete public APK release")
    apk_url, sums_url = f"{RELEASE_URL}{tag}/Tripventory.apk", f"{RELEASE_URL}{tag}/SHA256SUMS"
    if apk[0].get("browser_download_url") != apk_url or sums[0].get("browser_download_url") != sums_url:
        raise ValueError("Unexpected public asset URL")
    line = re.fullmatch(r"([0-9a-f]{64})  Tripventory[.]apk", fetch(sums_url))
    if not line or apk[0].get("digest") != "sha256:" + line.group(1) or fetch(apk_url, head=True) != "200":
        raise ValueError("Published APK digest or availability is not verified")
    return number, actual, apk_url


def dispatch(channel):
    workflow = WORKFLOWS[channel]
    response = subprocess.check_output(["gh", "api", "-X", "POST", "-H",
        "X-GitHub-Api-Version: 2026-03-10", f"repos/{REPO}/actions/workflows/{workflow}/dispatches",
        "-f", "ref=main"], text=True)
    number = json.loads(response).get("workflow_run_id")
    if not isinstance(number, int) or number <= 0:
        raise ValueError("Dispatch returned no exact run ID; do not retry blindly")
    print(f"Dispatched {channel}: https://github.com/{REPO}/actions/runs/{number}", flush=True)
    return number


def ongoing(channel, get=api):
    workflow = WORKFLOWS[channel]
    for state in ("in_progress", "queued", "waiting", "pending", "requested"):
        runs = get(f"actions/workflows/{workflow}/runs?branch=main&status={state}&per_page=10")["workflow_runs"]
        for run in runs:
            if (run.get("head_branch") == "main" and run.get("path") == f".github/workflows/{workflow}"
                    and (run.get("head_repository") or {}).get("full_name") == REPO):
                if not isinstance(run.get("id"), int):
                    raise ValueError("Invalid active workflow run ID")
                return run["id"]
    return None


def wait_run(channel, run_id, get=api, sleep=time.sleep, clock=time.monotonic):
    end = clock() + MAX_WAIT
    while clock() < end:
        run = get(f"actions/runs/{run_id}")
        if (run.get("id") != run_id or run.get("head_branch") != "main"
                or run.get("path") != f".github/workflows/{WORKFLOWS[channel]}"
                or (run.get("head_repository") or {}).get("full_name") != REPO):
            raise ValueError("Unexpected delivery workflow identity")
        if run.get("status") == "completed":
            if run.get("conclusion") != "success":
                raise ValueError(f"{channel} delivery run {run_id} concluded {run.get('conclusion')}")
            return
        sleep(POLL_SECONDS)
    raise ValueError(f"{channel} delivery run {run_id} has not completed; no further dispatch")


def plan(env, get=api):
    check_invocation(env)
    selected = select_green(get)
    if selected is None:
        raise ValueError("No qualified green main CI with deployable artifacts")
    target, run_id = selected
    print(f"Selected green main revision {target} from CI {run_id}")
    with Path(env["GITHUB_OUTPUT"]).open("a") as out:
        out.write(f"target_sha={target}\nrun_id={run_id}\n")


def release(env, target, run_id, get=api, fetch=public, send=dispatch, wait=wait_run, local_now=None):
    check_invocation(env)
    target = sha(target)
    if not str(run_id).isdigit() or not green(get(f"actions/runs/{run_id}"), target):
        raise ValueError("The qualified exact main push CI is no longer green")
    if not ancestor(target, sha(get("commits/main")["sha"]), get) or not has_artifacts(int(run_id), get):
        raise ValueError("The qualified revision is not on main or its artifacts are unavailable")
    print(f"Minimum production revision {target} from CI {run_id}", flush=True)
    receipts = {"web": web_receipt, "android": android_receipt}
    before = {channel: check(target, get, fetch) for channel, check in receipts.items()}
    active = {}
    to_dispatch = [channel for channel, receipt in before.items() if receipt is None]
    now = local_now or datetime.now(ZoneInfo("Europe/Warsaw"))
    if "web" in to_dispatch and 2 <= now.hour < 9:
        raise ValueError("Web delivery is outside its existing deployment hours (02:00–09:00 Europe/Warsaw)")
    for channel in to_dispatch:
        existing = ongoing(channel, get)
        active[channel] = (existing, False) if existing else (send(channel), True)
    for channel, (number, dispatched) in active.items():
        wait(channel, number, get)
        # Reuse an already running job first. If it selected an older revision,
        # only one fresh dispatch is allowed; a failed/uncertain run is not retried.
        if not dispatched and receipts[channel](target, get, fetch) is None:
            wait(channel, send(channel), get)
    web = web_receipt(target, get, fetch)
    phone = android_receipt(target, get, fetch)
    if web is None or phone is None:
        raise ValueError("Existing workflows finished without the required live production receipts")
    number, phone_sha, url = phone
    summary = (f"Production web: {web}\n"
               f"Production Android direct distribution: phone-{number}, {phone_sha}\n"
               f"APK: {url}\n"
               "Both channels have qualified green main provenance. iOS and store publication are not part of this release.\n")
    print(summary)
    if env.get("GITHUB_STEP_SUMMARY"):
        with Path(env["GITHUB_STEP_SUMMARY"]).open("a") as out:
            out.write(summary)


if __name__ == "__main__":
    try:
        if sys.argv[1:] == ["plan"]:
            plan(os.environ)
        elif len(sys.argv) == 4 and sys.argv[1] == "release":
            release(os.environ, sys.argv[2], sys.argv[3])
        else:
            raise ValueError("Use plan or release <qualified-sha> <run-id>")
    except (ValueError, KeyError, subprocess.CalledProcessError, json.JSONDecodeError) as error:
        sys.exit(f"Production release stopped: {error}")
