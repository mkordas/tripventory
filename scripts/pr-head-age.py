#!/usr/bin/env python3
"""Report open PR commit age, not time since push or HEAD inactivity.

REST pagination is best effort, not an atomic snapshot of open PRs.
"""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from urllib.parse import quote

ROOT = Path(__file__).resolve().parents[1]
SHA = re.compile(r"[0-9a-f]{40}")
REPO = re.compile(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")


class GitHubUnavailable(Exception):
    """Stop remote lookups after an authentication or rate-limit failure."""


def parse_time(value):
    if not isinstance(value, str):
        raise ValueError("invalid timestamp type")
    stamp = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if stamp.tzinfo is None:
        raise ValueError("timezone missing")
    return stamp


def decode_pages(output):
    # Older gh versions do not support --slurp. Decode each adjacent REST page
    # without assuming line breaks or changing the requested page size.
    decoder = json.JSONDecoder()
    pages = []
    position = 0
    while position < len(output):
        while position < len(output) and output[position].isspace():
            position += 1
        if position < len(output):
            value, position = decoder.raw_decode(output, position)
            pages.append(value)
    return pages


def gh(endpoint, *, paginated=False, timeout=30):
    args = ["gh", "api", "--hostname", "github.com"]
    if paginated:
        args.append("--paginate")
    try:
        proc = subprocess.run([*args, endpoint], capture_output=True, text=True, timeout=timeout, cwd=ROOT)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise GitHubUnavailable("GitHub CLI unavailable") from exc
    if proc.returncode:
        reason = proc.stderr.lower()
        if any(s in reason for s in ("rate limit", "http 429", "http 401", "gh auth login", "http 500", "http 502", "http 503", "http 504",
                                     "connection refused", "no such host", "network is unreachable", "tls handshake", "certificate verify",
                                     "temporary failure in name resolution", "resource not accessible by integration")):
            raise GitHubUnavailable
        raise ValueError("GitHub read failed")
    return decode_pages(proc.stdout) if paginated else json.loads(proc.stdout)


def commit_clock(repo, sha, *, allow_remote=True, deadline=None):
    def remaining(limit):
        if deadline is None:
            return limit
        budget = deadline - time.monotonic()
        if budget <= 0:
            raise GitHubUnavailable("report time budget exhausted")
        return min(limit, budget)

    # A Git object is content-addressed. Prefer its committer time without a
    # network fetch, even in a partial clone; do not honor local replacements.
    env = {**os.environ, "GIT_NO_LAZY_FETCH": "1", "GIT_NO_REPLACE_OBJECTS": "1"}
    try:
        result = subprocess.run(["git", "show", "-s", "--format=%ct", sha], cwd=ROOT, env=env,
                                capture_output=True, text=True, timeout=remaining(5))
        stamp = result.stdout.strip()
        if result.returncode == 0 and stamp.isascii() and stamp.isdigit():
            return datetime.fromtimestamp(int(stamp), timezone.utc)
    except (OSError, subprocess.SubprocessError, OverflowError, ValueError):
        pass  # Local Git is an optimization, not a prerequisite.
    if not allow_remote:
        return None
    data = (gh(f"repos/{repo}/commits/{sha}") if deadline is None else
            gh(f"repos/{repo}/commits/{sha}", timeout=remaining(30)))
    if data["sha"] != sha:
        raise ValueError("commit response does not match the listed head")
    return parse_time(data["commit"]["committer"]["date"])


def pull_rows(pages):
    if not isinstance(pages, list) or not pages or not all(isinstance(page, list) for page in pages):
        raise ValueError("unexpected pull request pages")
    rows = {}
    for page in pages:
        for pr in page:
            number = pr["number"]
            if type(number) is not int or number < 1:
                raise ValueError("invalid PR number")
            row = (pr["head"]["sha"], pr["base"]["ref"], pr["draft"])
            if not isinstance(row[1], str) or not row[1].strip() or type(row[2]) is not bool:
                raise ValueError("invalid PR base or draft metadata")
            if number in rows and rows[number] != row:
                raise ValueError("pull request changed during enumeration")
            rows[number] = row
    return rows


def base_tip(repo, branch, *, timeout):
    value = gh(f"repos/{repo}/git/ref/heads/{quote(branch, safe='/')}", timeout=timeout)
    if value["ref"] != "refs/heads/" + branch or value["object"]["type"] != "commit":
        raise ValueError("unmatched target branch")
    sha = value["object"]["sha"]
    if not isinstance(sha, str) or not SHA.fullmatch(sha):
        raise ValueError("invalid target branch SHA")
    return sha


def roster(pages, lookup_base):
    rows = pull_rows(pages)
    if any(not isinstance(head, str) or not SHA.fullmatch(head) for head, _, _ in rows.values()):
        raise ValueError("invalid PR head SHA")
    tips = {branch: lookup_base(branch) for branch in sorted({row[1] for row in rows.values()})}
    return {"total": len(rows), "prs": [
        dict(number=n, head=head, base=base, draft=draft, base_sha=tips[base])
        for n, (head, base, draft) in sorted(rows.items())
    ]}


def inventory(pages, now, minutes, lookup):
    rows = pull_rows(pages)
    known = {}
    overdue, unknown = [], []
    remote_unavailable = False
    for number, (head, base, draft) in rows.items():
        result = dict(number=number, head=head, base=base, draft=draft)
        if not isinstance(head, str) or not SHA.fullmatch(head):
            unknown.append({**result, "reason": "invalid head"})
            continue
        if head not in known:
            try:
                # The lookup can still use local Git after remote exhaustion.
                known[head] = lookup(head, not remote_unavailable)
            except GitHubUnavailable:
                remote_unavailable = True
                known[head] = None
            except (KeyError, TypeError, ValueError, OverflowError, OSError, subprocess.SubprocessError):
                known[head] = None
        stamp = known[head]
        if stamp is None:
            unknown.append({**result, "reason": "committer time unavailable"})
            continue
        if not isinstance(stamp, datetime) or stamp.utcoffset() is None:
            unknown.append({**result, "reason": "invalid committer time"})
            continue
        age = (now - stamp).total_seconds()
        if age < 0:
            unknown.append({**result, "reason": "committer time is in the future"})
        elif age >= minutes * 60:
            overdue.append({**result, "age_minutes": int(age // 60), "committed_at": stamp.isoformat()})
    return dict(total=len(rows), minimum_age_minutes=minutes,
                overdue=sorted(overdue, key=lambda x: (parse_time(x["committed_at"]), x["number"])),
                unknown=sorted(unknown, key=lambda x: x["number"]))


def utc_now():
    return datetime.now(timezone.utc)


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--repo", default="mkordas/tripventory", help="explicit GitHub owner/repository")
    cli.add_argument("--minutes", type=int, default=40, help="include commits at least this old (not time since push)")
    cli.add_argument("--timeout", type=int, default=120, help="total subprocess time budget in seconds")
    cli.add_argument("--roster-only", action="store_true", help="list exact HEAD/base pairs and drafts without commit lookups")
    args = cli.parse_args(argv)
    if not REPO.fullmatch(args.repo) or args.minutes < 0 or args.timeout <= 0 or {".", ".."}.intersection(args.repo.split("/")):
        cli.error("expected a GitHub owner/repository, nonnegative threshold and positive timeout")
    try:
        deadline = time.monotonic() + args.timeout
        pages = gh(f"repos/{args.repo}/pulls?state=open&per_page=100", paginated=True,
                   timeout=min(30, args.timeout))
        if args.roster_only:
            def resolve_base(branch):
                budget = deadline - time.monotonic()
                if budget <= 0:
                    raise GitHubUnavailable("report time budget exhausted")
                return base_tip(args.repo, branch, timeout=min(30, budget))
            result = roster(pages, resolve_base)
        else:
            now = utc_now()
            result = inventory(pages, now, args.minutes,
                               lambda sha, allow_remote: commit_clock(args.repo, sha, allow_remote=allow_remote, deadline=deadline))
    except (GitHubUnavailable, KeyError, TypeError, ValueError, OSError, subprocess.SubprocessError):
        print("PR head-age inventory unavailable; do not treat this as an empty queue.", file=sys.stderr)
        return 2
    print(json.dumps(result, separators=(",", ":"), ensure_ascii=False))
    return 2 if result.get("unknown") else 0


if __name__ == "__main__":
    sys.exit(main())
