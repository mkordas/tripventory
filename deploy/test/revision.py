#!/usr/bin/env python3
"""Choose the newest deployable green main revision, independently of pending newer pushes."""
import json
import os
import re
import subprocess
import sys
from pathlib import Path

REPO = "mkordas/tripventory"
ORIGIN = "https://tripventory-test-424715901681.europe-west3.run.app"
REQUIRED = {"web-e2e-revision", "web-e2e-backend-jar", "web-e2e-wasm-dist"}
CATALOGUE_MARKER = "deploy/test/catalogue-identity-cutover.txt"
CATALOGUE_BLOB = "22762341e595faac1494aeddfe9346aa28533f99"
CUTOVER_WORKFLOW = f"{REPO}/.github/workflows/hourly.yml@refs/heads/main"


def sha(value):
    if not isinstance(value, str) or not re.fullmatch(r"[a-f0-9]{40}", value):
        raise ValueError("Invalid full commit SHA")
    return value


def api(path):
    return json.loads(subprocess.check_output(["gh", "api", f"repos/{REPO}/{path}"], text=True))


def green(run, target=None):
    return (
        isinstance(run.get("id"), int)
        and run.get("path") == ".github/workflows/ci.yml"
        and run.get("head_branch") == "main"
        and run.get("event") == "push"
        and run.get("status") == "completed"
        and run.get("conclusion") == "success"
        and (run.get("head_repository") or {}).get("full_name") == REPO
        and (target is None or run.get("head_sha") == target)
    )


def has_artifacts(run_id, get=api):
    artifacts = get(f"actions/runs/{run_id}/artifacts?per_page=100")["artifacts"]
    # Ambiguous duplicates are not accepted; package.sh verifies the revision again.
    return all(
        sum(a.get("name") == name and a.get("expired") is False
            and a.get("size_in_bytes", 0) > 0 for a in artifacts) == 1
        for name in REQUIRED
    )


def select_green(get=api):
    tip = sha(get("commits/main")["sha"])
    history = get(f"commits?sha={tip}&per_page=100")
    runs = get("actions/workflows/ci.yml/runs?branch=main&event=push&status=success&per_page=100")["workflow_runs"]
    by_sha = {}
    for run in runs:
        if green(run):
            target = sha(run["head_sha"])
            by_sha.setdefault(target, []).append(run)
    # The current main commit history, not workflow completion order, decides recency.
    for commit in history:
        target = sha(commit["sha"])
        for run in by_sha.get(target, []):
            if has_artifacts(run["id"], get):
                return target, run["id"]
    return None


def ancestor(older, newer, get=api):
    older, newer = sha(older), sha(newer)
    if older == newer:
        return True
    result = get(f"compare/{older}...{newer}")
    return result.get("status") == "ahead" and result.get("merge_base_commit", {}).get("sha") == older


def live_revision():
    # The check job is intentionally outside the protected deployment environment.
    # This read is pinned to the existing public service and needs no environment variable.
    value = subprocess.check_output(
        ["curl", "-fsS", "--max-time", "30", f"{ORIGIN}/revision.txt"], text=True
    ).strip()
    return sha(value)


def validate(target, run_id, deployed, get=api):
    target, deployed = sha(target), sha(deployed)
    if not str(run_id).isdigit():
        raise ValueError("Invalid CI run ID")
    run = get(f"actions/runs/{run_id}")
    if not green(run, target):
        raise ValueError("Selected exact main push CI is not green")
    current = sha(get("commits/main")["sha"])
    if not ancestor(target, current, get):
        raise ValueError("Selected target is no longer an ancestor of main")
    if not ancestor(deployed, target, get):
        raise ValueError("Refusing to roll production back or cross divergent history")


def catalogue_aware(target, get=api):
    """Exact revision-owned marker, not a moving branch or guessed commit date."""
    target = sha(target)
    directory = get(f"contents/deploy/test?ref={target}")
    if not isinstance(directory, list):
        raise ValueError("Unexpected deployment marker listing")
    matches = [item for item in directory if item.get("name") == CATALOGUE_MARKER.rsplit("/", 1)[-1]]
    if not matches:
        return False
    if (len(matches) != 1 or matches[0].get("type") != "file" or matches[0].get("path") != CATALOGUE_MARKER
            or matches[0].get("sha") != CATALOGUE_BLOB):
        raise ValueError("Unexpected catalogue compatibility marker")
    return True


def live_catalogue_receipt():
    try:
        raw = subprocess.check_output(
            ["curl", "-fsS", "--max-time", "15", "--max-filesize", "1024",
             f"{ORIGIN}/actuator/health/catalogueIdentitySteady"], text=True
        )
        return json.loads(raw) == {"status": "UP"}
    except (subprocess.CalledProcessError, ValueError):
        return False


def ordinary_catalogue_allowed(target, deployed, get=api, receipt=live_catalogue_receipt, live=live_revision):
    """Once the cutover lands on main, even old green fallback images are held.

    The protected one-shot workflow, not the hourly selector, crosses the first
    irreversible boundary. A missing receipt never authorizes old binaries.
    """
    main = sha(get("commits/main")["sha"])
    target_aware = catalogue_aware(target, get)
    deployed_aware = catalogue_aware(deployed, get)
    main_aware = catalogue_aware(main, get)
    if not (target_aware or deployed_aware or main_aware):
        return True  # pre-cutover historic behavior
    return main_aware and target_aware and deployed_aware and receipt() and live() == deployed


def require_cutover_invocation(env):
    if (env.get("GITHUB_REPOSITORY") != REPO or env.get("GITHUB_REF") != "refs/heads/main"
            or env.get("GITHUB_EVENT_NAME") != "workflow_dispatch" or env.get("GITHUB_WORKFLOW_REF") != CUTOVER_WORKFLOW
            or env.get("CUTOVER") not in ("check", "activate") or env.get("URL") != ORIGIN):
        raise ValueError("Explicit protected catalogue cutover invocation required")


def validate_cutover(target, run_id, deployed, get=api):
    # Ordinary green CI and monotonic ancestry still apply; only the exact
    # compatible main workflow can cross the initial receipt boundary.
    validate(target, run_id, deployed, get)
    if not has_artifacts(int(run_id), get):
        raise ValueError("Exact cutover CI artifacts unavailable")
    if not catalogue_aware(target, get):
        raise ValueError("Cutover target lacks exact compatibility marker")


def main():
    if os.environ.get("GITHUB_REPOSITORY") != REPO:
        raise ValueError("Unexpected deployment repository")
    if sys.argv[1:] == ["select-cutover"]:
        require_cutover_invocation(os.environ)
        result = select_green()
        if result is None:
            raise ValueError("No recent deployable green main CI found")
        target, run_id = result
        live = live_revision()
        if live_catalogue_receipt():
            raise ValueError("The cutover is already complete")
        validate_cutover(target, run_id, live)
        with Path(os.environ["GITHUB_OUTPUT"]).open("a") as out:
            out.write(f"run_id={run_id}\ntarget_sha={target}\n")
        print(f"Selected green main revision {target} from CI {run_id} for the cutover")
        return
    if sys.argv[1:] == ["select"]:
        result = select_green()
        if result is None:
            print("No recent deployable green main CI found")
            return
        target, run_id = result
        live = live_revision()
        if not ordinary_catalogue_allowed(target, live):
            print("Catalogue cutover pending or unverified; ordinary deployment held")
            return
        if live == target:
            print(f"{target} already deployed")
            return
        validate(target, run_id, live)
        with Path(os.environ["GITHUB_OUTPUT"]).open("a") as out:
            out.write(f"run_id={run_id}\ntarget_sha={target}\n")
        print(f"Selected green main revision {target} from CI {run_id}")
    elif len(sys.argv) == 4 and sys.argv[1] == "validate":
        if os.environ.get("URL") != ORIGIN:
            raise ValueError("Unexpected deployment origin")
        deployed = live_revision()
        validate(sys.argv[2], sys.argv[3], deployed)
        if not ordinary_catalogue_allowed(sys.argv[2], deployed):
            raise ValueError("Catalogue receipt is not verified; ordinary deployment refused")
    elif len(sys.argv) == 4 and sys.argv[1] == "validate-cutover":
        require_cutover_invocation(os.environ)
        validate_cutover(sys.argv[2], sys.argv[3], live_revision())
    else:
        raise ValueError("use select, select-cutover, validate <sha> <run-id>, or protected validate-cutover <sha> <run-id>")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, subprocess.CalledProcessError) as error:
        sys.exit(f"Deployment refused: {error}")
