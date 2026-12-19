#!/usr/bin/env python3
"""Report first-pass success and estimated cost per merged PR for each recommended model.

Read-only. It uses only data that claims already publish: the "## Claim metadata" block in each
PR body (model, tier, reasoning effort), the PR's commits and their CI check runs, and the price
table in docs/agent/MODEL_GUIDE.md. Costs are estimates from fixed per-tier token budgets.

  scripts/model-outcomes.py [--days 90] [--repo owner/name] [--json]
"""
import argparse
from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import re
import statistics
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
GUIDE = ROOT / "docs" / "agent" / "MODEL_GUIDE.md"
BACKLOG = ROOT / "docs" / "implementation" / "NEXT_BACKLOG.md"
FIELDS = ("agent", "model", "tier", "reasoning_effort", "session_id")
CLAIM_SUBJECT = re.compile(r"chore\(workflow\): claim (TV-[0-9]+) \(\1\)")
TICKET = re.compile(r"\((TV-[0-9]+)\)\s*$")
OK = {"success", "neutral", "skipped"}
# Estimate only: input and output tokens per attempt, by tier. Each extra push adds half an attempt.
BUDGET = {"low": (800_000, 30_000), "med": (1_500_000, 60_000), "high": (3_000_000, 120_000)}


def parse_claim(body):
    """The five claim fields, or None when the body has no well-formed Claim metadata block."""
    lines = (body or "").replace("\r\n", "\n").split("\n")
    try:
        start = [line.strip() for line in lines].index("## Claim metadata")
    except ValueError:
        return None
    claim = {}
    for field, line in zip(FIELDS, lines[start + 1:start + 1 + len(FIELDS)]):
        match = re.fullmatch(rf"- {field}: `([A-Za-z0-9][A-Za-z0-9._:/+-]{{0,127}})`", line.strip())
        if not match:
            return None
        claim[field] = match[1]
    return claim if len(claim) == len(FIELDS) else None


def prices(text):
    """Claim ID -> (USD per million input tokens, per million output tokens) from the model table."""
    table = text.split("<!-- models:start -->", 1)[1].split("<!-- models:end -->", 1)[0]
    found = {}
    for row in re.findall(r"(?m)^\|[^|]*\| `([^`]+)` \|[^|]*\|[^|]*\| ([0-9.]+) / ([0-9.]+) \|", table):
        found[row[0]] = (float(row[1]), float(row[2]))
    return found


def profiles(text):
    """Ticket -> Run profile from the backlog, so results group by the recommendation they test."""
    found, current = {}, None
    for line in text.splitlines():
        heading = re.match(r"### (TV-[0-9]+)\b", line)
        if heading:
            current = heading[1]
        run = re.match(r"- \*\*Run:\*\* ([a-z-]+)", line)
        if run and current and current not in found:
            found[current] = run[1]
    return found


def pushes(commits, checks):
    """(first pushed head green, number of later fix pushes) after the claim commit.

    Only the head of each push gets check runs, so a commit with check runs marks one push.
    Merges of main are not fixes and are skipped. `checks(sha)` returns that commit's check runs.
    """
    after_claim = False
    heads = []
    for commit in commits:
        subject = commit["commit"]["message"].split("\n", 1)[0]
        if CLAIM_SUBJECT.fullmatch(subject):
            after_claim = True
            continue
        if not after_claim or len(commit.get("parents", [])) > 1:
            continue
        runs = checks(commit["sha"])
        if runs:
            heads.append(all(r.get("status") == "completed" and r.get("conclusion") in OK for r in runs))
    if not heads:
        return None, 0
    return heads[0], len(heads) - 1


def estimate(price, tier, extra_pushes):
    tokens_in, tokens_out = BUDGET.get(tier, BUDGET["med"])
    if price is None:
        return None
    return (price[0] * tokens_in + price[1] * tokens_out) / 1e6 * (1 + 0.5 * extra_pushes)


def outcome(pr, claim, first_green, extra, price):
    created = datetime.fromisoformat(pr["created_at"].replace("Z", "+00:00"))
    merged_at = pr.get("merged_at")
    merged = merged_at is not None
    hours = None
    if merged:
        hours = (datetime.fromisoformat(merged_at.replace("Z", "+00:00")) - created).total_seconds() / 3600
    return {
        "pr": pr["number"], "ticket": (TICKET.search(pr["title"]) or [None, None])[1],
        "model": claim["model"], "effort": claim["reasoning_effort"], "tier": claim["tier"],
        "merged": merged, "first_pass": bool(merged and first_green and extra == 0),
        "extra_pushes": extra, "hours_to_merge": hours, "cost": estimate(price, claim["tier"], extra),
    }


def aggregate(rows, profile_of):
    groups = {}
    for row in rows:
        key = (profile_of.get(row["ticket"], "none"), row["model"], row["effort"])
        groups.setdefault(key, []).append(row)
    report = []
    for (profile, model, effort), items in sorted(groups.items()):
        merged = [r for r in items if r["merged"]]
        costs = [r["cost"] for r in items if r["cost"] is not None]
        report.append({
            "profile": profile, "model": model, "effort": effort, "attempts": len(items), "merged": len(merged),
            "first_pass_rate": round(sum(r["first_pass"] for r in items) / len(items), 2),
            "median_extra_pushes": statistics.median(r["extra_pushes"] for r in items),
            "median_hours_to_merge": round(statistics.median(r["hours_to_merge"] for r in merged), 1) if merged else None,
            # Abandoned attempts stay in the numerator: their cost is part of what each merge cost.
            "est_usd_per_merged_pr": round(sum(costs) / len(merged), 2) if merged and costs else None,
        })
    return report


def gh(path):
    return json.loads(subprocess.check_output(["gh", "api", path], text=True))


def default_repo():
    url = subprocess.check_output(["git", "-C", str(ROOT), "config", "--get", "remote.origin.url"], text=True).strip()
    match = re.search(r"github\.com[:/]([^/]+/[^/.]+)", url)
    if not match:
        raise SystemExit("pass --repo owner/name")
    return match[1]


def collect(repo, since, price_of):
    rows = []
    for page in range(1, 51):
        batch = gh(f"repos/{repo}/pulls?state=closed&sort=updated&direction=desc&per_page=100&page={page}")
        for pr in batch:
            claim = parse_claim(pr.get("body"))
            if claim is None or datetime.fromisoformat(pr["created_at"].replace("Z", "+00:00")) < since:
                continue
            commits = gh(f"repos/{repo}/pulls/{pr['number']}/commits?per_page=100")
            first_green, extra = pushes(
                commits, lambda sha: gh(f"repos/{repo}/commits/{sha}/check-runs?per_page=100")["check_runs"])
            rows.append(outcome(pr, claim, first_green, extra, price_of.get(claim["model"])))
        if len(batch) < 100 or datetime.fromisoformat(batch[-1]["updated_at"].replace("Z", "+00:00")) < since:
            break
    return rows


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--days", type=int, default=90)
    parser.add_argument("--repo")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)
    since = datetime.now(timezone.utc) - timedelta(days=args.days)
    rows = collect(args.repo or default_repo(), since, prices(GUIDE.read_text(encoding="utf-8")))
    report = aggregate(rows, profiles(BACKLOG.read_text(encoding="utf-8")))
    if args.json:
        print(json.dumps(report, indent=2))
        return 0
    columns = list(report[0]) if report else []
    print("\t".join(columns))
    for item in report:
        print("\t".join("-" if item[c] is None else str(item[c]) for c in columns))
    print(f"# {len(rows)} claimed PRs since {since.date()}; cost is an estimate at list price "
          f"(tokens per attempt {BUDGET}); flat-rate plans cost less.", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
