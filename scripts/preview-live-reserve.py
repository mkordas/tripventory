#!/usr/bin/env python3
"""Commit one private-preview reservation before any provisioning. No provider I/O."""
import argparse
import base64
import binascii
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

REPO = "mkordas/tripventory"
BRANCH = "automation/pr-coordination"
LEDGER = "preview-live-reservations.json"
SHA = re.compile(r"[0-9a-f]{40}")
RUN_ID = re.compile(r"[1-9][0-9]{0,19}")


class Refused(Exception):
    """Fixed, safe operator-facing failure."""


def github(method, path, body=None):
    command = ["gh", "api", "--hostname", "github.com", "--method", method, f"repos/{REPO}/{path}"]
    if body is not None:
        command += ["--input", "-"]
    result = subprocess.run(
        command, input=None if body is None else json.dumps(body),
        capture_output=True, text=True, timeout=30, check=False,
    )
    if result.returncode:
        # A lost response after a successful write is intentionally not retried.
        raise Refused("GitHub controller-state operation failed; do not provision or retry this run.")
    return json.loads(result.stdout)


def commit_sha(value):
    if not isinstance(value, str) or not SHA.fullmatch(value):
        raise Refused("Controller state did not provide an exact Git object ID.")
    return value


def proposal(raw, run_id):
    script = Path(__file__).with_name("preview-live-budget.py")
    output = subprocess.run(
        [sys.executable, str(script), "--run-id", run_id], input=raw,
        capture_output=True, text=True, timeout=10, check=False,
        # The pure calculator does not need GitHub or deployment credentials.
        env={"LANG": "C.UTF-8"},
    )
    if output.returncode:
        raise Refused("Budget policy refused this run; no reservation was published.")
    return output.stdout


def reserve(run_id, io=github, calculate=proposal, clock=time.time):
    if not RUN_ID.fullmatch(run_id):
        raise Refused("A numeric GitHub run ID is required.")
    ref = f"git/ref/heads/{BRANCH}"
    parent = commit_sha(io("GET", ref)["object"]["sha"])
    base_tree = commit_sha(io("GET", f"git/commits/{parent}")["tree"]["sha"])
    blob = io("GET", f"contents/{LEDGER}?ref={parent}")
    if blob.get("type") != "file" or blob.get("encoding") != "base64" or blob.get("size", 1_000_001) > 1_000_000:
        raise Refused("The initialized controller ledger must be a small regular file.")
    raw = base64.b64decode(blob["content"].replace("\n", ""), validate=True).decode("utf-8")
    old = json.loads(raw)
    if type(old.get("schema")) is not int or old["schema"] != 1 or not isinstance(old.get("reservations"), list):
        raise Refused("Controller ledger has an unexpected schema; do not initialize it in a run.")
    if any(str(row.get("run_id")) == run_id for row in old["reservations"]):
        raise Refused("This run already holds a reservation; do not provision again.")
    # Pass exact committed bytes to the pure budget policy. It validates/prunes
    # historical rows and returns the complete append-only candidate ledger.
    proposed = json.loads(calculate(raw, run_id))
    if type(proposed.get("schema")) is not int or proposed["schema"] != 1:
        raise Refused("Budget policy returned an unexpected ledger schema.")
    before = old["reservations"]
    after = proposed["reservations"]
    if not isinstance(after, list) or set(proposed) != {"schema", "reservations"} or len(after) != len(before) + 1 or after[:-1] != before:
        raise Refused("Budget policy did not append to the exact controller ledger.")
    row = after[-1]
    if set(row) != {"run_id", "reserved_at", "expires_at", "calls"} or row["run_id"] != run_id or type(row["calls"]) is not int or row["calls"] != 2:
        raise Refused("Budget policy did not return one two-call reservation.")
    reserved_at = row["reserved_at"]
    expires_at = row["expires_at"]
    now = int(clock())
    if type(reserved_at) is not int or type(expires_at) is not int or expires_at - reserved_at != 900 or not now - 60 <= reserved_at <= now + 5 or expires_at <= now:
        raise Refused("Budget policy did not return an active 15-minute reservation.")
    candidate_content = json.dumps(proposed, indent=2) + "\n"
    if len(candidate_content.encode("utf-8")) > 1_000_000:
        raise Refused("Controller ledger reached its bounded size; no automatic reset is allowed.")
    candidate_tree = commit_sha(io("POST", "git/trees", {
        "base_tree": base_tree,
        "tree": [{"path": LEDGER, "mode": "100644", "type": "blob", "content": candidate_content}],
    })["sha"])
    candidate_commit = commit_sha(io("POST", "git/commits", {
        "message": f"coordination: reserve private preview run {run_id}",
        "tree": candidate_tree, "parents": [parent],
    })["sha"])
    updated = io("PATCH", f"git/refs/heads/{BRANCH}", {"sha": candidate_commit, "force": False})
    if updated.get("object", {}).get("sha") != candidate_commit or expires_at <= clock():
        raise Refused("Reservation publication could not be confirmed; do not provision or retry this run.")
    return expires_at


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", required=True)
    args = parser.parse_args()
    expected = {
        "GITHUB_REPOSITORY": REPO, "GITHUB_EVENT_NAME": "workflow_dispatch",
        "GITHUB_REF": "refs/heads/main", "GITHUB_REF_PROTECTED": "true",
        "GITHUB_ACTOR": "mkordas", "GITHUB_TRIGGERING_ACTOR": "mkordas",
        "GITHUB_RUN_ID": args.run_id, "GITHUB_RUN_ATTEMPT": "1",
    }
    try:
        if any(os.environ.get(key) != value for key, value in expected.items()):
            raise Refused("Reservation requires the first attempt of the admitted main dispatch.")
        expiry = reserve(args.run_id)
        print(f"run_id={args.run_id}\nexpires_at={expiry}")
    except Refused as error:
        print(str(error), file=sys.stderr)
        return 2
    except (OSError, ValueError, TypeError, KeyError, AttributeError, binascii.Error, subprocess.SubprocessError):
        print("Controller ledger or budget policy could not be validated; do not provision.", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
