#!/usr/bin/env python3
"""Fail closed before using the one-runner opening-claim fast path.

The Actions-level hint is intentionally based only on event metadata; the
one remaining PR-check runner must validate the actual commit and exact file.
Never use this classifier for synchronize, reopen, Ready or main pushes.
"""
import datetime
import json
import re
import subprocess
import sys
from pathlib import Path


MARKER = "Work in progress: claim marker only, nothing user-visible yet. The final description replaces this when the ticket is implemented."
PREFIX = "## What you can try\n" + MARKER + "\n\n"
SHA = re.compile(r"[0-9a-f]{40}")
METADATA = re.compile(
    r"## Claim metadata\n"
    r"- agent: `[a-zA-Z0-9._-]+`\n"
    r"- model: `[a-zA-Z0-9._-]+`\n"
    r"- tier: `(low|med|high)`\n"
    r"- reasoning_effort: `[a-zA-Z0-9._-]+`\n"
    r"- session_id: `tv-claim-[a-f0-9]{32}`"
)


def candidate(event, repository):
    p = event.get("pull_request") or {}
    head = p.get("head") or {}
    base = p.get("base") or {}
    return (
        event.get("action") == "opened"
        and p.get("draft") is True
        and type(p.get("commits")) is int and p["commits"] == 1
        and type(p.get("changed_files")) is int and p["changed_files"] == 1
        and base.get("ref") == "main"
        and (head.get("repo") or {}).get("full_name", "").casefold() == repository.casefold()
        and str(head.get("ref", "")).startswith("tv-")
        and str(p.get("title", "")).startswith("chore(workflow): ")
        and MARKER in str(p.get("body", ""))
    )


def git(*args):
    return subprocess.check_output(["git", *args], stderr=subprocess.DEVNULL)


def verify(event, repository, tested_base, tested_merge):
    if not candidate(event, repository):
        raise ValueError("event is not an initial claim candidate")
    p = event["pull_request"]
    base, head = p["base"]["sha"], p["head"]["sha"]
    if not all(SHA.fullmatch(value) for value in (base, head, tested_base, tested_merge)):
        raise ValueError("expected full commit IDs")
    if git("rev-list", "--parents", "-n", "1", tested_merge).decode().split() != [tested_merge, tested_base, head]:
        raise ValueError("tested merge does not match the event head and base")
    if git("merge-base", base, tested_base).decode().strip() != base:
        raise ValueError("tested base is not the event base or its descendant")
    branch = p["head"]["ref"]
    ticket = re.match(r"^tv-([0-9]+)-", branch)
    if not ticket:
        raise ValueError("branch does not identify a ticket")
    ticket = "TV-" + ticket[1]
    path = f"docs/implementation/status/{ticket}.md"
    if not p["title"].endswith(f" ({ticket})"):
        raise ValueError("title does not identify the claimed ticket")
    body = p["body"].rstrip("\n")
    if not body.startswith(PREFIX):
        raise ValueError("body is not the exact claim placeholder")
    metadata = body[len(PREFIX):]
    if not METADATA.fullmatch(metadata):
        raise ValueError("body has extra or malformed claim metadata")

    ancestor = git("merge-base", tested_base, head).decode().strip()
    parents = git("rev-list", "--parents", "-n", "1", head).decode().split()
    if parents != [head, ancestor]:
        raise ValueError("claim must be exactly one ordinary commit on the base ancestry")
    backlog = git("show", f"{ancestor}:docs/implementation/NEXT_BACKLOG.md").decode("utf-8").splitlines()
    headings = [(i, m[1].strip()) for i, line in enumerate(backlog)
                if (m := re.fullmatch(rf"### {ticket}\s*-\s*(.+)", line))]
    if len(headings) != 1 or p["title"] != f"chore(workflow): {headings[0][1]} ({ticket})":
        raise ValueError("claim ticket/title does not match the ancestor backlog")
    tier_aliases = {"low": "low", "med": "med", "high": "high", "medium": "med", "standard": "med", "advanced": "high"}
    tier_fields = []
    for line in backlog[headings[0][0] + 1:]:
        if line.startswith("## ") or line.startswith("### "):
            break
        if re.match(r"^\*\*[A-Z]", line):
            tier_fields = [tier_aliases[field.strip().lower()] for field in line.split("·")[1:] if field.strip().lower() in tier_aliases]
            break
    if len(tier_fields) != 1 or f"- tier: `{tier_fields[0]}`" not in metadata.splitlines():
        raise ValueError("claim metadata tier does not match the ancestor backlog")
    subject = git("show", "-s", "--format=%s", head).decode().rstrip("\n")
    if subject != f"chore(workflow): claim {ticket} ({ticket})":
        raise ValueError("unexpected claim commit subject")
    changed = git("diff", "--name-status", "--no-renames", "-z", ancestor, head).split(b"\0")
    if changed not in ([b"A", path.encode(), b""], [b"M", path.encode(), b""]):
        raise ValueError("claim must change only the ticket status file")

    merged = git("diff", "--name-status", "--no-renames", "-z", tested_base, tested_merge).split(b"\0")
    if merged not in ([b"A", path.encode(), b""], [b"M", path.encode(), b""]):
        raise ValueError("tested merge must change only the ticket status file")
    if not git("ls-tree", head, "--", path).startswith(b"100644 blob "):
        raise ValueError("claim marker must be an ordinary Markdown blob")
    status_bytes = git("show", f"{head}:{path}")
    if git("show", f"{tested_merge}:{path}") != status_bytes:
        raise ValueError("tested claim status differs from the original marker")
    status = status_bytes.decode("utf-8")
    match = re.match(rf"^# {ticket} status\n\n\*\*Status:\*\* IN_PROGRESS \(claimed (\d{{4}}-\d{{2}}-\d{{2}})\)\n\n", status)
    if not match:
        raise ValueError("status is not the initial IN_PROGRESS marker")
    datetime.date.fromisoformat(match[1])
    expected = match[0]
    if changed[0] == b"M":
        expected += (f"Previous status and evidence: [status at claim base]"
                     f"(https://github.com/{repository}/blob/{ancestor}/{path}).\n\n")
    if status != expected + metadata + "\n":
        raise ValueError("initial status contains non-claim content or differs from body")
    # The existing check-pr-body.sh still validates original claim provenance,
    # canonical public model/tier/effort and session metadata, on this same job.


def main():
    try:
        event = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
        verify(event, sys.argv[2], sys.argv[3], sys.argv[4])
    except (ValueError, KeyError, IndexError, TypeError, AttributeError, OSError, subprocess.CalledProcessError) as exc:
        print(f"Claim-only fast path refused: {exc}. Use normal CI for implementation changes.", file=sys.stderr)
        return 2
    print("Verified exact initial claim-only commit; full product verification is not claimed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
