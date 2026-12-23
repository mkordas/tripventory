#!/usr/bin/env python3
"""Commit one private-preview reservation before any provisioning. No provider I/O."""
import argparse
import base64
import binascii
import hashlib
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
LABEL = "preview-live"
CONTROLLER_RULESET = 30244559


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


def ledger_json(raw):
    def unique_object(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                raise Refused("Controller ledger contains duplicate JSON keys.")
            result[key] = value
        return result

    return json.loads(raw, object_pairs_hook=unique_object)


def reserve(run_id, io=github, calculate=proposal, clock=time.time):
    if not RUN_ID.fullmatch(run_id):
        raise Refused("A numeric GitHub run ID is required.")
    ref = f"git/ref/heads/{BRANCH}"
    parent = commit_sha(io("GET", ref)["object"]["sha"])
    base_tree = commit_sha(io("GET", f"git/commits/{parent}")["tree"]["sha"])
    root_tree = io("GET", f"git/trees/{base_tree}")
    if root_tree.get("sha") != base_tree or root_tree.get("truncated") is not False:
        raise Refused("Controller root tree was not returned completely.")
    entries = [entry for entry in root_tree["tree"] if entry.get("path") == LEDGER]
    if len(entries) != 1 or entries[0].get("mode") != "100644" or entries[0].get("type") != "blob":
        raise Refused("The controller ledger must be explicitly initialized as a regular Git file.")
    ledger_sha = commit_sha(entries[0].get("sha"))
    blob = io("GET", f"git/blobs/{ledger_sha}")
    size = blob.get("size")
    if blob.get("sha") != ledger_sha or blob.get("encoding") != "base64" or type(size) is not int or not 1 <= size <= 1_000_000:
        raise Refused("Controller ledger did not resolve to the pinned small Git blob.")
    data = base64.b64decode(blob["content"].replace("\n", ""), validate=True)
    # This is Git object identity verification, not authentication.
    obj = b"blob " + str(len(data)).encode("ascii") + b"\0" + data
    if len(data) != size or hashlib.sha1(obj, usedforsecurity=False).hexdigest() != ledger_sha:
        raise Refused("Controller ledger bytes do not match the pinned Git object.")
    raw = data.decode("utf-8")
    old = ledger_json(raw)
    if not isinstance(old, dict) or set(old) != {"schema", "reservations"} or type(old.get("schema")) is not int or old["schema"] != 1 or not isinstance(old.get("reservations"), list):
        raise Refused("Controller ledger has an unexpected schema; do not initialize it in a run.")
    if any(str(row.get("run_id")) == run_id for row in old["reservations"]):
        raise Refused("This run already holds a reservation; do not provision again.")
    # Pass exact committed bytes to the pure budget policy. It validates/prunes
    # historical rows and returns the complete append-only candidate ledger.
    proposed = ledger_json(calculate(raw, run_id))
    if type(proposed.get("schema")) is not int or proposed["schema"] != 1:
        raise Refused("Budget policy returned an unexpected ledger schema.")
    before = old["reservations"]
    after = proposed["reservations"]
    if not isinstance(after, list) or set(proposed) != {"schema", "reservations"} or len(after) != len(before) + 1 or after[:-1] != before:
        raise Refused("Budget policy did not append to the exact controller ledger.")
    row = after[-1]
    if set(row) != {"run_id", "reserved_at", "expires_at", "calls"} or row["run_id"] != run_id or type(row["calls"]) is not int or row["calls"] != 1:
        raise Refused("Budget policy did not return one single-call reservation.")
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


def require_pr(pr, number, head_sha):
    if (type(pr.get("number")) is not int or pr["number"] != number
            or pr.get("state") != "open"
            or pr.get("base", {}).get("ref") != "main"
            or pr.get("base", {}).get("repo", {}).get("full_name") != REPO
            or pr.get("head", {}).get("repo", {}).get("full_name") != REPO
            or pr.get("head", {}).get("sha") != head_sha):
        raise Refused("The open same-repository PR and exact admitted head are required.")
    if LABEL not in {label.get("name") for label in pr.get("labels", [])}:
        raise Refused("The live preview label is required on the exact PR.")


def require_controller_rules(io=github):
    rules = io("GET", "rules/branches/automation%2Fpr-coordination")
    applicable = {rule.get("type") for rule in rules
                  if rule.get("ruleset_id") == CONTROLLER_RULESET
                  and rule.get("ruleset_source_type") == "Repository"
                  and rule.get("ruleset_source") == REPO}
    if not {"deletion", "non_fast_forward"}.issubset(applicable):
        raise Refused("Controller branch must retain its deployed no-delete and no-force protections.")


def admit(run_id, number, head_sha, env=os.environ, io=github, read_event=None):
    if not RUN_ID.fullmatch(run_id) or not 1 <= number <= 2_147_483_647:
        raise Refused("A numeric GitHub run ID and PR number are required.")
    commit_sha(head_sha)
    expected = {
        "GITHUB_REPOSITORY": REPO, "GITHUB_EVENT_NAME": "pull_request_target",
        "GITHUB_REF": "refs/heads/main", "GITHUB_REF_PROTECTED": "true",
        "GITHUB_ACTOR": "mkordas", "GITHUB_TRIGGERING_ACTOR": "mkordas",
        "GITHUB_RUN_ID": run_id, "GITHUB_RUN_ATTEMPT": "1",
    }
    if any(env.get(key) != value for key, value in expected.items()):
        raise Refused("Reservation requires the first protected-main attempt of an owner label event.")
    if read_event is None:
        read_event = lambda path: Path(path).read_text(encoding="utf-8")
    event = json.loads(read_event(env["GITHUB_EVENT_PATH"]))
    if (event.get("action") != "labeled"
            or event.get("sender", {}).get("login") != "mkordas"
            or event.get("repository", {}).get("full_name") != REPO
            or event.get("label", {}).get("name") != LABEL):
        raise Refused("An owner-applied preview-live label on the canonical repository is required.")
    require_pr(event["pull_request"], number, head_sha)
    # The event payload is an historical snapshot. Do not spend quota if the
    # owner removed the label, closed the PR or moved its head before admission.
    require_pr(io("GET", f"pulls/{number}"), number, head_sha)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--pr-number", required=True, type=int)
    parser.add_argument("--head-sha", required=True)
    args = parser.parse_args()
    try:
        admit(args.run_id, args.pr_number, args.head_sha)
        require_controller_rules()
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
