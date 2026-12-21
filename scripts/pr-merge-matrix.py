#!/usr/bin/env python3
"""Check exact PR head merges without fetching, checking out, or moving refs."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from itertools import combinations
import json
import os
import re
import subprocess
import sys


def git(*args):
    return subprocess.run(
        ("git", *args), capture_output=True, timeout=8,
        env={**os.environ, "GIT_NO_LAZY_FETCH": "1", "GIT_TERMINAL_PROMPT": "0", "LC_ALL": "C"},
    )


def changes(row):
    number, head, base = row
    try:
        result = git("diff", "--no-ext-diff", "--no-renames", "--name-only", "-z", f"{base}...{head}", "--")
        if result.returncode == 0:
            return number, set(result.stdout.split(b"\0")) - {b""}
    except subprocess.TimeoutExpired:
        pass
    return number, None


def check(pair):
    (n, left, _), (m, right, _) = pair
    result = {"left": n, "right": m, "left_sha": left, "right_sha": right}
    try:
        merge = git("merge-tree", "--write-tree", "--name-only", "-z", left, right)
    except subprocess.TimeoutExpired:
        return {**result, "status": "pending", "reason": "timeout"}
    if merge.returncode == 0:
        return {**result, "status": "clean"}
    if merge.returncode == 1 and merge.stdout:
        paths = merge.stdout.split(b"\0")[1:]
        paths = paths[:paths.index(b"")] if b"" in paths else paths
        return {**result, "status": "conflict", "paths": [os.fsdecode(p) for p in paths]}
    if b"refusing to merge unrelated histories" in merge.stderr:
        return {**result, "status": "pending", "reason": "missing-merge-base"}
    missing = b"promisor remote" in merge.stderr
    return {**result, "status": "pending", "reason": "missing-object" if missing else "git-error"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=argparse.FileType("r"),
                        help="TSV: PR number, exact head SHA, exact base tip SHA; one PR per line")
    parser.add_argument("--focus-pr", type=int, help="check only this PR against its base and possible peers")
    parser.add_argument("--roster-json", action="store_true",
                        help="read the JSON emitted by pr-head-age.py --roster-only instead of TSV")
    args = parser.parse_args()
    rows = []
    if args.roster_json:
        try:
            snapshot = json.load(args.snapshot)
            records = snapshot["prs"]
            if not isinstance(records, list) or type(snapshot["total"]) is not int or snapshot["total"] != len(records):
                raise ValueError("roster total does not match rows")
            for record in records:
                number, head, base = record["number"], record["head"], record["base_sha"]
                if type(number) is not int or number < 1 or any(
                    not isinstance(sha, str) or not re.fullmatch(r"[0-9a-f]{40}", sha) for sha in (head, base)
                ):
                    raise ValueError("invalid PR number or SHA")
                rows.append((number, head, base))
        except (ValueError, KeyError, TypeError):
            parser.error("invalid roster JSON; expected pr-head-age.py --roster-only output")
    else:
        for line in args.snapshot:
            fields = line.rstrip("\n").split("\t")
            if len(fields) != 3 or not re.fullmatch(r"[1-9][0-9]*", fields[0]) or any(
                not re.fullmatch(r"[0-9a-f]{40}", sha) for sha in fields[1:]
            ):
                parser.error("expected a PR number and two full lowercase Git SHAs per row")
            rows.append((int(fields[0]), fields[1], fields[2]))
    if len({r[0] for r in rows}) != len(rows):
        parser.error("duplicate PR number")
    rows.sort()
    if args.focus_pr is None:
        subjects = rows
        peers = rows
        candidates = combinations(rows, 2)
        total_pairs = len(rows) * (len(rows)-1) // 2
    else:
        focus = next((row for row in rows if row[0] == args.focus_pr), None)
        if focus is None:
            parser.error("--focus-pr must identify a PR in the snapshot")
        subjects = [focus]
        peers = [row for row in rows if row[2] == focus[2]]
        candidates = (tuple(sorted((focus, row))) for row in peers if row != focus)
        total_pairs = len(rows) - 1
    with ThreadPoolExecutor(max_workers=4) as pool:
        changed = dict(pool.map(changes, peers))
        to_base = [((0, base, base), (n, head, base)) for n, head, base in subjects]
        pairs = [(a, b) for a, b in candidates if a[2] == b[2] and
                 changed[a[0]] is not None and changed[b[0]] is not None and changed[a[0]] & changed[b[0]]]
        report = {"base_checks": list(pool.map(check, to_base)),
                  "overlap_checks": list(pool.map(check, pairs)),
                  "unavailable_path_lists": [n for n, paths in changed.items() if paths is None],
                  "omitted_pairs": total_pairs - len(pairs)}
    json.dump(report, sys.stdout, indent=2)
    print()


if __name__ == "__main__":
    main()
