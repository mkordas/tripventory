#!/usr/bin/env python3
"""Find the exact expired private preview to remove after its workflow completed."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

NAME = re.compile(r"preview-live-bundle-([a-f0-9]{40})")
CONTROL = "refs/heads/automation/pr-coordination"


def origin(run, repo, owner, run_id):
    return (
        run["id"] == run_id and run["event"] == "pull_request_target"
        and run["path"].split("@", 1)[0] == ".github/workflows/preview-live.yml"
        and run["repository"]["full_name"] == repo
        and run["actor"]["login"] == owner and run["triggering_actor"]["login"] == owner
        and run["run_attempt"] == 1 and run["status"] == "completed"
    )


def cleanup_target(run_id, ledger, artifacts, now):
    if (type(run_id) is not int or run_id < 1 or type(now) is not int
            or type(ledger["schema"]) is not int or ledger["schema"] != 1
            or not isinstance(ledger["reservations"], list)):
        raise ValueError("Invalid trusted preview cleanup inputs.")
    entries = [item for item in ledger["reservations"] if item.get("run_id") == str(run_id)]
    if not entries:
        return None  # Most label builds are unarmed or stop before reserving.
    if len(entries) != 1:
        raise ValueError("Nonunique durable live session reservation.")
    entry = entries[0]
    start, end = entry["reserved_at"], entry["expires_at"]
    if (type(start) is not int or type(end) is not int or not 0 < start <= now
            or end != start + 900 or type(entry["calls"]) is not int or entry["calls"] != 1):
        raise ValueError("Invalid durable live session expiry.")
    found = [m.group(1) for row in artifacts if not row.get("expired")
             if (m := NAME.fullmatch(row["name"]))]
    if len(found) != 1:
        raise ValueError("No unique exact bundle name for expired live session.")
    return found[0], end


def gh(path, *, paginate=False):
    args = ["gh", "api"]
    if paginate:
        args += ["--paginate", "--slurp"]
    return json.loads(subprocess.check_output([*args, path]))


def main():
    try:
        owner = os.environ["GITHUB_REPOSITORY_OWNER"]
        repo = os.environ["GITHUB_REPOSITORY"]
        if (os.environ["GITHUB_EVENT_NAME"] != "workflow_run" or os.environ["GITHUB_REF"] != "refs/heads/main"
                or os.environ["GITHUB_REF_PROTECTED"] != "true"):
            raise ValueError("Cleanup requires protected default control.")
        event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
        run_id = event["workflow_run"]["id"]
        run = gh(f"repos/{repo}/actions/runs/{int(run_id)}")
        if not origin(run, repo, owner, run_id):
            raise ValueError("Could not verify completed owner live preview workflow.")
        branch = gh(f"repos/{repo}/git/ref/heads/automation/pr-coordination")["object"]["sha"]
        args = ["gh", "api", "-H", "Accept: application/vnd.github.raw+json",
                f"repos/{repo}/contents/preview-live-reservations.json?ref={branch}"]
        ledger = json.loads(subprocess.check_output(args))
        if (type(ledger.get("schema")) is not int or ledger["schema"] != 1
                or not isinstance(ledger.get("reservations"), list)
                or any(not isinstance(row, dict) for row in ledger["reservations"])):
            raise ValueError("Invalid trusted preview cleanup inputs.")
        if not any(row.get("run_id") == str(run_id) for row in ledger["reservations"]):
            return  # No target, no ruleset/artifact inspection and no lifecycle PAT.
        rule = gh(f"repos/{repo}/rulesets/30244559")
        if (rule["enforcement"] != "active" or rule["target"] != "branch"
                or rule["bypass_actors"] != [] or rule["conditions"]["ref_name"] != {"include":[CONTROL],"exclude":[]}
                or sorted(x["type"] for x in rule["rules"]) != ["deletion", "non_fast_forward"]):
            raise ValueError("Could not verify active no-bypass ledger branch rules.")
        pages = gh(f"repos/{repo}/actions/runs/{run_id}/artifacts?per_page=100", paginate=True)
        target = cleanup_target(run_id, ledger, [row for page in pages for row in page["artifacts"]], int(time.time()))
        if target is not None:
            head, end = target
            with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as out:
                out.write(f"run_id={run_id}\nhead_sha={head}\nexpires_at={end}\n")
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as exc:
        sys.exit(str(exc) if type(exc) is ValueError else "Could not verify the exact expired live preview.")


if __name__ == "__main__":
    main()
