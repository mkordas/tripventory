#!/usr/bin/env bash
# Token-efficient, conflict-aware backlog dispatcher.
#   scripts/backlog-item.sh TV-210            print one item spec (~130 tokens)
#   scripts/backlog-item.sh --list            all ids and titles
#   scripts/backlog-item.sh --open            unimplemented items: "TV-xxx - title [STATUS]"
#   scripts/backlog-item.sh --ready [tier]   unblocked, unclaimed PLANNED items (tier: low|med|high|high+|expert|ultra)
#   scripts/backlog-item.sh --next [tier]    top ready item, default med (requires all write lanes free)
#   Legacy arguments: standard -> med, advanced -> high; medium -> med. No cross-tier fallback.
#   scripts/backlog-item.sh --wave [tier]     parallelizable batch across disjoint conflict lanes
#   scripts/backlog-item.sh --doctor          graph integrity, readiness and reservation diagnostics
#   scripts/backlog-item.sh --claim TV-xxx [branch]
#                                              CLAIM BEFORE CODING: branch off origin/main, commit status/TV-xxx.md
#                                              (**Status:** IN_PROGRESS), push, open a DRAFT PR. Other sessions then see the
#                                              ticket as taken (open PR + remote branch). Exits 4 if already claimed.
# Optional "· Lanes: lane-a, lane-b" on the status line reserves overlapping write surfaces.
# Per-ticket docs/implementation/status/TV-xxx.md (**Status:** ...) overrides NEXT_BACKLOG.md so feature PRs
# never need to edit NEXT_BACKLOG.md. Set SKIP_GH=1 (or OPEN_PRS_TEXT) to skip live `gh pr list`.
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
export BACKLOG_FILE="${BACKLOG_FILE:-$root/docs/implementation/NEXT_BACKLOG.md}"
export STATUS_DIR="${STATUS_DIR:-$root/docs/implementation/status}"

if [ "${1:-}" = "--claim" ] || [ "${1:-}" = "--claim-group" ]; then
  mode="$1"
  tid="${2:-}"
  [[ "$tid" =~ ^TV-[0-9]+$ ]] || { echo "Usage: backlog-item.sh --claim|--claim-group TV-xxx [branch]" >&2; exit 2; }
  cd "$root"
  git fetch -q origin main
  base_sha="$(git rev-parse origin/main)"
  [ -z "$(git status --porcelain)" ] || { echo "Claim requires a clean worktree" >&2; exit 2; }
  # The checkout may still contain the last feature's status. Check the actual claim base.
  base_docs="$(mktemp -d)"
  trap 'rm -rf "$base_docs"' EXIT
  git archive -o "$base_docs/base.tar" "$base_sha" docs/implementation/NEXT_BACKLOG.md docs/implementation/status
  tar -xf "$base_docs/base.tar" -C "$base_docs"
  read_base() {
    env -u OPEN_PRS_TEXT SKIP_GH=0 BACKLOG_FILE="$base_docs/docs/implementation/NEXT_BACKLOG.md" \
      STATUS_DIR="$base_docs/docs/implementation/status" bash "$0" "$@"
  }
  if [ "$mode" = "--claim-group" ]; then
    members="$(read_base --group-plan "$tid")"
  else
    read_base --claimable "$tid"
    members="$tid"
  fi
  # The ordered group IDs are present in both branch and PR title, including before draft creation.
  lc="$(printf '%s' "$members" | tr 'A-Z ' 'a-z-')"
  [[ "$lc" =~ ^tv-[0-9]+(-tv-[0-9]+)*$ ]] || { echo "Invalid claim plan" >&2; exit 2; }
  labels="$(printf '%s' "$members" | sed 's/ /, /g')"
  title="$(read_base "$tid" | sed -n 's/^### TV-[0-9]* *- *//p' | head -1)"
  slug="$(printf '%s' "$title" | tr 'A-Z' 'a-z' | tr -c 'a-z0-9\n' '-' | sed 's/--*/-/g; s/^-//; s/-$//' | cut -c1-40 | sed 's/-$//')"
  branch="${3:-$lc-$slug}"
  case "$branch" in
    "$lc"-*) ;;
    *) branch="$lc-$branch" ;;
  esac
  git check-ref-format --branch "$branch" >/dev/null
  if git ls-remote --exit-code --heads origin "refs/heads/$branch" >/dev/null; then
    echo "backlog-item.sh: branch $branch already exists on origin" >&2
    exit 4
  else
    rc=$?
    [ "$rc" = 2 ] || exit "$rc"
  fi
  # Never reset an existing local branch or claim from a different base.
  git checkout -q -b "$branch" "$base_sha"
  mkdir -p "$STATUS_DIR"
  for member in $members; do
  # Resumed work may already have qualification evidence. Keep it when claiming.
  if [ -f "$STATUS_DIR/$member.md" ]; then
    python3 -I - "$STATUS_DIR/$member.md" "$(date -u +%Y-%m-%d)" <<'PY_STATUS'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
old = p.read_text(encoding="utf-8")
new, n = re.subn(r"^\*\*Status:\*\*.*$", lambda m: "**Status:** IN_PROGRESS (claimed " + sys.argv[2] + ")\n\nPrevious status: " + m.group(0)[len("**Status:**"):].strip(), old, count=1, flags=re.MULTILINE)
if n != 1:
    raise SystemExit("Cannot preserve existing status evidence: status marker missing")
p.write_text(new, encoding="utf-8")
PY_STATUS
  else
  printf '# %s status\n\n**Status:** IN_PROGRESS (claimed %s)\n' "$member" "$(date -u +%Y-%m-%d)" > "$STATUS_DIR/$member.md"
  fi
  git add "$STATUS_DIR/$member.md"
  done
  git commit -q -m "chore(workflow): claim ($labels)" -m "Claim all planned ticket IDs before coding."
  git push -q -u origin "$branch"
  if [ "$mode" = "--claim-group" ]; then
    pr_title="chore(workflow): claim atomic group ($labels)"
  else
    pr_title="chore(workflow): $title ($tid)"
  fi
  url="$(gh api -X POST 'repos/{owner}/{repo}/pulls' -f title="$pr_title" -f head="$branch" -f base=main \
    -F draft=true -f body="## What you can try
Work in progress: claim marker only, nothing user-visible yet. The final description replaces this when the ticket is implemented." --jq .html_url)"
  # Two agents can pass the preflight before either draft exists. The first open PR wins.
  number="${url##*/}"
  rc=0
  if [ "$mode" = "--claim-group" ]; then
    verified="$(read_base --group-plan "$tid" "$number")" || rc=$?
    if [ "$rc" = 0 ] && [ "$verified" != "$members" ]; then rc=3; fi
  else
    read_base --claimable "$tid" "$number" || rc=$?
  fi
  if [ "$rc" = 0 ]; then
    echo "$url"
  else
    if [ "$rc" = 4 ]; then
      gh api -X PATCH "repos/{owner}/{repo}/pulls/$number" -f state=closed --silent
      # Withdraw our one-file marker only if the remote still points at our commit.
      git push -q --force-with-lease="refs/heads/$branch:$(git rev-parse HEAD)" origin ":refs/heads/$branch"
    else
      echo "Claim verification unavailable; inspect $url before starting work." >&2
    fi
    exit "$rc"
  fi
  echo "Claimed $members on branch $branch (draft PR open). Continue with the shared next workflow."
  exit 0
fi

if [ -z "${OPEN_PRS_TEXT+x}" ]; then
  case "${1:-}" in
    --ready|--next|--wave|--bundle|--claimable|--group-plan|--doctor)
      if [ "${SKIP_GH:-0}" != "1" ] && command -v gh >/dev/null 2>&1; then
        # REST (not `gh pr list`): GraphQL is blocked in cloud sessions, and a silent failure here hands out claimed tickets.
        if ! OPEN_PRS_TEXT="$(cd "$root" && gh api --paginate -X GET 'repos/{owner}/{repo}/pulls' -f state=open -F per_page=100 \
          --jq '.[] | "#\(.number) \(.title) \(.head.ref)"' 2>&1)"; then
          echo "backlog-item.sh: cannot list open PRs, so claimed tickets cannot be excluded: $OPEN_PRS_TEXT" >&2
          echo "Set SKIP_GH=1 only if you have checked open PRs by hand." >&2
          exit 3
        fi
        # Pushed-but-PR-less claims: remote branches named tv-xxx-* also count.
        heads="$(cd "$root" && git ls-remote --heads origin)" || exit 3
        OPEN_PRS_TEXT="$OPEN_PRS_TEXT
$(printf '%s\n' "$heads" | sed -n 's#.*refs/heads/\(tv-[0-9][0-9]*-.*\)#branch \1#p')"
      elif [ "${SKIP_GH:-0}" != "1" ] || [ "${1:-}" = "--claimable" ] || [ "${1:-}" = "--group-plan" ]; then
        echo "backlog-item.sh: live dispatch requires gh and open PR visibility" >&2
        exit 3
      else
        OPEN_PRS_TEXT=""
      fi ;;
    *) OPEN_PRS_TEXT="" ;;
  esac
fi
export OPEN_PRS_TEXT

python3 -I - "$@" <<'PY'
import os, re, sys

TIERS = ("low", "med", "high", "high+", "expert", "ultra")
TIER_ALIASES = {"medium": "med", "standard": "med", "advanced": "high", "high-plus": "high+", "minus-ultra": "expert", "-ultra": "expert", "ultra-low": "expert", "ultra-": "expert"}

def canonical_tier(value):
    value = value.lower()
    return TIER_ALIASES.get(value, value)

backlog_path = os.environ["BACKLOG_FILE"]
status_dir = os.environ["STATUS_DIR"]
open_prs_text = os.environ.get("OPEN_PRS_TEXT", "")

with open(backlog_path, encoding="utf-8") as fh:
    lines = fh.read().splitlines()

items = []
cur = None
for line in lines:
    m = re.match(r"^### (TV-\d+)\s*-\s*(.+)$", line)
    if m:
        if cur:
            items.append(cur)
        cur = {
            "id": m.group(1),
            "title": m.group(2).strip(),
            "status": "NO STATUS",
            "tier": "",
            "bundle": "",
            "atomic": "",
            "route_tier": "",
            "route_gates": [],
            "size": "",
            "depends": [],
            "integrates": [],
            "release": [],
            "priority": 1,
            "touch": "",
            "lanes": [],
            "lines": [line],
        }
        continue
    if line.startswith("## ") and cur:
        items.append(cur)
        cur = None
        continue
    if cur is not None:
        cur["lines"].append(line)
        if cur["status"] == "NO STATUS" and re.match(r"^\*\*[A-Z]", line):
            parts = [p.strip() for p in line.split("·")]
            s = re.sub(r"^\*\*", "", parts[0])
            s = re.sub(r"\*\*.*", "", s).strip()
            cur["status"] = s
            for p in parts[1:]:
                low = p.lower()
                if canonical_tier(low) in TIERS:
                    cur["tier"] = canonical_tier(low)
                    if low not in TIERS:
                        cur["legacy_tier"] = low
                elif p in ("XS", "S", "M", "L"):
                    cur["size"] = p
                elif low.startswith("bundle:"):
                    cur["bundle"] = low[7:].strip()
                elif low.startswith("atomic:"):
                    cur["atomic"] = low[7:].strip()
                elif low.startswith("routeif:"):
                    match = re.fullmatch(r"routeif:\s*(low|med|high|high\+|expert|ultra)\s+after\s+(TV-\d+(?:,\s*TV-\d+)*)", p, flags=re.IGNORECASE)
                    if match:
                        cur["route_tier"] = match[1].lower()
                        cur["route_gates"] = re.findall(r"TV-\d+", match[2].upper())
                    else:
                        cur["route_invalid"] = True
                elif low.startswith("lanes:"):
                    cur["lanes"] = [name.strip() for name in low[6:].split(",") if name.strip()]
                elif low in ("p0", "p1", "p2"):
                    cur["priority"] = int(low[1])
                elif low.startswith("depends:"):
                    cur["depends"] = re.findall(r"TV-\d+", p)
                elif low.startswith("integrateswith:"):
                    cur["integrates"] = re.findall(r"TV-\d+", p)
                elif low.startswith("releaserequires:"):
                    cur["release"] = re.findall(r"TV-\d+", p)
        elif line.lstrip().startswith("- **Touch:**"):
            cur["touch"] = line

if cur:
    items.append(cur)

def status_from_file(tid):
    p = os.path.join(status_dir, f"{tid}.md")
    if not os.path.isfile(p):
        return None
    with open(p, encoding="utf-8") as f:
        for ln in f:
            m = re.match(r"^\*\*Status:\*\*\s*(.+)$", ln.strip())
            if m:
                raw = m.group(1).strip()
                head = re.split(r"\s*\(", raw, maxsplit=1)[0].strip()
                return head or raw
    return None

for it in items:
    override = status_from_file(it["id"])
    if override:
        it["status"] = override
        it["status_override"] = override

by_id = {it["id"]: it for it in items}

def is_implemented(tid):
    it = by_id.get(tid)
    if it:
        return it["status"].startswith("IMPLEMENTED")
    ov = status_from_file(tid)
    return bool(ov and ov.startswith("IMPLEMENTED"))

# EXPERT is not a reasoning ladder step. Only explicitly allowed reductions.
CHEAPER = {"med": {"low"}, "high": {"med"}, "high+": {"high"}, "ultra": {"high+"}}

def routing_evidence(gate, tid, tier):
    if not is_implemented(gate):
        return False
    path = os.path.join(status_dir, gate + ".md")
    if not os.path.isfile(path):
        return False
    with open(path, encoding="utf-8") as fh:
        pattern = rf"^\*\*Routing-ready {re.escape(tid)}:\*\*\s*{re.escape(tier)}\s*\|\s*(\S.*)$"
        # Exactly one explicit marker, never infer from a passing build or vague status text.
        matches = [line for line in fh if re.fullmatch(pattern, line.strip(), re.IGNORECASE)]
        return len(matches) == 1

for it in items:
    it["base_tier"] = it["tier"]
    if (it["route_tier"] in CHEAPER.get(it["tier"], set())
        and it["route_gates"] and set(it["route_gates"]) <= set(it["depends"])
        and not it["atomic"] and not it["bundle"] and not it.get("route_invalid")
        and all(routing_evidence(g, it["id"], it["route_tier"]) for g in it["route_gates"])):
        it["tier"] = it["route_tier"]

def infer_lanes(it):
    # Legacy fallback only. Multi-module writes reserve every identifiable surface.
    t = it["touch"].lower()
    lanes = []
    ui = "composeapp" in t or "approute" in t or "e2etest" in t
    if ui:
        lanes.append("compose-leaf" if "rarityfilterbar" in t or "collectibleemblems" in t else "compose-ui")
    if "deploy/" in t or "workflows/" in t:
        lanes.append("ops")
    if "shared/" in t:
        lanes.append("shared-domain")
    if "backend" in t or not lanes:
        backend_lanes = []
        rules = [
            ("backend-footprint", ("footprint", "overviewstats", "collectionservice", "visitcontroller")),
            ("backend-airports", ("airport",)),
            ("backend-aviation", ("aircraft", "airline", "manualflight")),
            ("backend-imports", ("import", "csv", "ics", "gpx", "proposal")),
            ("backend-places", ("place", "unesco", "worldset", "sets/")),
        ]
        for lane, words in rules:
            if any(word in t for word in words):
                backend_lanes.append(lane)
        lanes.extend(backend_lanes or ["backend-core"])
    return lanes

for it in items:
    it["explicit_lanes"] = bool(it["lanes"])
    it["lanes"] = it["lanes"] or infer_lanes(it)
    it["lane"] = ",".join(it["lanes"])

def ticket_ids(line):
    return {match.upper() for match in re.findall(r"\bTV-\d+\b", line, flags=re.IGNORECASE)}

args = sys.argv[1:]
cmd = args[0] if args else "--list"
def atomic_members(anchor):
    return [x for x in items if anchor and anchor["atomic"] and x["atomic"] == anchor["atomic"]]

if cmd in ("--claimable", "--group-plan") and len(args) == 3:
    own_number = int(args[2])
    numbered = [(int(m[1]), line) for line in open_prs_text.splitlines()
                if (m := re.match(r"^#(\d+) ", line))]
    expected = {args[1]} if cmd == "--claimable" else {x["id"] for x in atomic_members(by_id.get(args[1]))}
    if not expected or not any(n == own_number and expected <= ticket_ids(line) for n, line in numbered):
        sys.stderr.write("Cannot verify the newly opened claim.\n")
        sys.exit(3)
    # Pushed-only contenders must make the same check once their draft exists.
    open_prs_text = "\n".join(line for n, line in numbered if n < own_number)

claimed_ids = set()
busy_lanes = set()
stale_branches = set()
branch_only = set()
pr_claims = set()
untracked_prs = []
for line in open_prs_text.splitlines():
    ids = ticket_ids(line)
    if line.startswith("#") and not ids & by_id.keys():
        untracked_prs.append(line.split(" ", 1)[0])
    for tid in ids & by_id.keys():
        # Only runnable/actively claimed tickets reserve a branch-only lane. An open PR still owns it.
        if line.startswith("branch ") and by_id[tid]["status"] not in ("PLANNED", "IN_PROGRESS"):
            stale_branches.add(tid)
            continue
        claimed_ids.add(tid)
        if line.startswith("branch "):
            branch_only.add(tid)
        else:
            pr_claims.add(tid)
        busy_lanes.update(by_id[tid]["lanes"])

def lanes_available(requested, occupied):
    # A parent lane (e.g. compose-ui) conflicts with each named destination below it.
    return not any(a == b or a.startswith(b + "/") or b.startswith(a + "/")
                   for a in requested for b in occupied)

def ready_items(tier=""):
    tier = canonical_tier(tier)
    if tier and tier not in TIERS:
        sys.stderr.write(f"Unknown tier '{tier}' (use low, med, high, high+, expert or ultra)\n")
        sys.exit(2)
    out = []
    for it in items:
        if it["status"] != "PLANNED":
            continue
        if it["id"] in claimed_ids:
            continue
        if not all(is_implemented(d) for d in it["depends"]):
            continue
        if tier and it["tier"] != tier:
            continue
        out.append(it)
    return out

def group_plan(anchor):
    members = atomic_members(anchor)
    if len(members) != 2 or any(x["status"] != "PLANNED" or x["id"] in claimed_ids
                               or not x["explicit_lanes"] or x["release"] or x["bundle"] or x["route_tier"]
                               or x["size"] not in ("XS", "S", "M") for x in members):
        return []
    if len({x["tier"] for x in members}) != 1:
        return []
    ids = {x["id"] for x in members}
    if not lanes_available([lane for x in members for lane in x["lanes"]], busy_lanes):
        return []
    if any(not is_implemented(d) for x in members for d in x["depends"] if d not in ids):
        return []
    ordered = []
    remaining = list(members)
    while remaining:
        done = {x["id"] for x in ordered}
        ready = next((x for x in remaining if all(d not in ids or d in done for d in x["depends"])), None)
        if ready is None:
            return []
        ordered.append(ready)
        remaining.remove(ready)
    return ordered

def descendants(tid):
    seen = set()
    todo = [tid]
    while todo:
        current = todo.pop()
        for item in items:
            if current in item["depends"] and item["id"] not in seen and not is_implemented(item["id"]):
                seen.add(item["id"])
                todo.append(item["id"])
    return seen

def priority_key(it):
    return (it["priority"], -len(descendants(it["id"])), items.index(it))

def dispatch_key(it, candidates):
    # Reuse context only as a tie-break; never delay a higher-priority or
    # more-unblocking ticket, and never count claimed/blocked/conflicting work.
    priority, downstream, order = priority_key(it)
    siblings = sum(
        other is not it and bool(it["bundle"]) and other["bundle"] == it["bundle"]
        and other["tier"] == it["tier"]
        and lanes_available(other["lanes"], it["lanes"])
        for other in candidates
    )
    return (priority, downstream, -bool(group_plan(it)), -siblings, order)

def wave_items(tier=""):
    candidates = [it for it in ready_items(tier) if lanes_available(it["lanes"], busy_lanes)]
    def conflicts(it):
        return sum(not lanes_available(it["lanes"], other["lanes"]) for other in candidates if other is not it)
    # Try multiple deterministic orderings; keep the widest, breaking ties by priority.
    orders = [candidates, sorted(candidates, key=priority_key),
              sorted(candidates, key=lambda it: (conflicts(it), priority_key(it))),
              sorted(candidates, key=lambda it: (len(it["lanes"]), conflicts(it), priority_key(it)))]
    waves = []
    for order in orders:
        selected, used = [], set(busy_lanes)
        for it in order:
            if lanes_available(it["lanes"], used):
                selected.append(it)
                used.update(it["lanes"])
        waves.append(selected)
    return min(waves, key=lambda w: (-len(w), sum(it["priority"] for it in w),
                                     -sum(len(descendants(it["id"])) for it in w)))

def doctor():
    errors = []
    if len(by_id) != len(items):
        errors.append("duplicate ticket IDs")
    for it in items:
        if it["status"] == "NO STATUS" or it["tier"] not in TIERS:
            errors.append(f'{it["id"]}: missing status or tier')
        for d in it["depends"] + it["integrates"] + it["release"]:
            if d not in by_id and not is_implemented(d):
                errors.append(f'{it["id"]}: missing reference {d}')
    bundles, groups = {}, {}
    for it in items:
        if it.get("route_invalid") or (it["route_tier"] and (
            it["route_tier"] not in CHEAPER.get(it["base_tier"], set())
            or not it["route_gates"] or not set(it["route_gates"]) <= set(it["depends"])
            or it["bundle"] or it["atomic"])):
            errors.append(f"{it['id']}: invalid conditional route")
        if it["atomic"]:
            groups.setdefault(it["atomic"], []).append(it)
            if (not it["explicit_lanes"] or it["release"] or it["bundle"] or it["route_tier"]
                or it["size"] not in ("XS", "S", "M")):
                errors.append(f"{it['id']}: invalid atomic member")
    for name, members in groups.items():
        if not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", name) or len(members) != 2 or len({x["base_tier"] for x in members}) != 1:
            errors.append(f"atomic {name}: requires two same-tier bounded members")
    for it in items:
        if it["bundle"]:
            bundles.setdefault(it["bundle"], []).append(it)
    for name, members in bundles.items():
        if not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", name):
            errors.append(f"invalid bundle name: {name}")
        if len(members) < 2 or len({it["tier"] for it in members}) != 1:
            errors.append(f"bundle {name}: requires at least two members of one tier")
    visiting, visited = set(), set()
    def visit(tid):
        if tid in visiting:
            errors.append(f"dependency cycle at {tid}")
            return
        if tid in visited or tid not in by_id:
            return
        visiting.add(tid)
        for dep in by_id[tid]["depends"]:
            visit(dep)
        visiting.remove(tid)
        visited.add(tid)
    for tid in by_id:
        visit(tid)
    if errors:
        print("\n".join(sorted(set(errors))), file=sys.stderr)
        return 2
    from functools import lru_cache
    @lru_cache(None)
    def depth(tid):
        if is_implemented(tid) or tid not in by_id:
            return 0
        return 1 + max((depth(dep) for dep in by_id[tid]["depends"]), default=0)
    def ancestors(tid):
        result, todo = set(), list(by_id.get(tid, {}).get("depends", []))
        while todo:
            dep = todo.pop()
            if dep not in result:
                result.add(dep)
                todo.extend(by_id.get(dep, {}).get("depends", []))
        return result
    planned = [it for it in items if it["status"] == "PLANNED"]
    print(f"Tickets: {len(items)}; planned: {len(planned)}; hard critical depth: {max((depth(it['id']) for it in planned), default=0)}")
    for tier in TIERS:
        rdy = ready_items(tier)
        available = [it for it in rdy if lanes_available(it["lanes"], busy_lanes)]
        print(f"{tier}: planned={sum(it['tier'] == tier for it in planned)} ready={len(rdy)} claimable={len(available)} wave={len(wave_items(tier))}")
    print(f"bundles: {len(bundles)}; planned bundled tickets: {sum(bool(it['bundle']) for it in planned)}")
    print(f"atomic groups: {len(groups)}; currently claimable: {sum(bool(group_plan(m[0])) for m in groups.values())}; conditional routes: {sum(bool(it['route_tier']) for it in planned)}")
    for name, members in bundles.items():
        if not any(a is not b and a["id"] not in ancestors(b["id"]) and b["id"] not in ancestors(a["id"])
                   and lanes_available(a["lanes"], b["lanes"]) for a in members for b in members):
            print(f"warning bundle {name}: no independent reusable pair")
    print(f"mixed wave={len(wave_items())}; stale branch reservations ignored={','.join(sorted(stale_branches)) or 'none'}")
    if branch_only - pr_claims:
        print("warning branch-only claims (inspect; never expire automatically): " + ",".join(sorted(branch_only - pr_claims)))
    if untracked_prs:
        print("warning open PRs without known ticket lanes (inspect changed paths): " + ",".join(untracked_prs))
    for it in sorted(planned, key=lambda it: -len(descendants(it["id"])))[:10]:
        print(f"blocker {it['id']}: {len(descendants(it['id']))} downstream")
    for it in items:
        if it.get("legacy_tier"):
            print(f"warning {it['id']}: legacy tier {it['legacy_tier']}; use {it['tier']}")
    for it in planned:
        redundant = [d for d in it["depends"] if any(d in ancestors(e) for e in it["depends"] if e != d)]
        if redundant:
            print(f"warning {it['id']}: redundant hard edges {','.join(redundant)}")
        if not it["explicit_lanes"]:
            print(f"warning {it['id']}: inferred legacy lanes; declare explicit write surfaces")
        if any(lane in ("compose-ui", "shared-domain", "backend-core", "backend-places") for lane in it["lanes"]):
            print(f"warning {it['id']}: broad write lane {it['lane']}")
        blocked_release = [d for d in it["release"] if not is_implemented(d)]
        if blocked_release:
            print(f"release gate {it['id']}: {','.join(blocked_release)}")
    return 0

def print_item(it):
    while it["lines"] and it["lines"][-1] == "":
        it["lines"].pop()
    for ln in it["lines"]:
        print(ln)
    if it.get("status_override"):
        print(f"*(Effective status from status/{it['id']}.md: {it['status_override']})*")

def print_dispatch(it):
    group = group_plan(it)
    if group:
        for member in group:
            print_item(member)
            print()
        print(f"Atomic plan (one PR): {', '.join(x['id'] for x in group)}. Claim together with --claim-group {group[0]['id']}; keep all acceptance and status records.")
        return
    print_item(it)
    if it["tier"] != it["base_tier"]:
        print(f"Effective tier: {it['tier']} (base {it['base_tier']}; routing evidence in named prerequisite status files; verify before coding).")
    elif it["route_tier"]:
        print(f"Conditional route {it['route_tier']} not evidenced; use base {it['base_tier']}.")
    if it["bundle"]:
        siblings = [x["id"] for x in ready_items(it["tier"]) if x["bundle"] == it["bundle"] and x is not it and lanes_available(x["lanes"], busy_lanes) and lanes_available(x["lanes"], it["lanes"])]
        if siblings:
            print(f"Currently independent ready siblings in {it['bundle']}: {', '.join(siblings)}. Re-check with --bundle {it['id']}; do not pre-claim.")

if cmd in ("", "--list"):
    for it in items:
        print(f"{it['id']} - {it['title']}")
elif cmd == "--open":
    for it in items:
        if not it["status"].startswith("IMPLEMENTED"):
            print(f"{it['id']} - {it['title']} [{it['status']}]")
elif cmd == "--ready":
    tier = args[1] if len(args) > 1 else ""
    for it in ready_items(tier):
        busy = " (lane-busy)" if not lanes_available(it["lanes"], busy_lanes) else ""
        print(f"{it['id']} - {it['title']} [{it['tier'] or 'any'} · {it['size'] or '?'} · lane:{it['lane']}{busy}]")
elif cmd == "--claimable":
    tid = args[1] if len(args) > 1 else ""
    if not any(it["id"] == tid and lanes_available(it["lanes"], busy_lanes) for it in ready_items()):
        sys.stderr.write(f"{tid} is unavailable (status, dependency, claim or busy write lane).\n")
        sys.exit(4)
elif cmd == "--group-plan":
    anchor = by_id.get(args[1]) if len(args) in (2, 3) else None
    plan = group_plan(anchor)
    if not plan:
        sys.stderr.write("Atomic group unavailable; check dependencies, claims, lanes and group metadata. No partial group claimed.\n")
        sys.exit(4)
    print(" ".join(x["id"] for x in plan))
elif cmd == "--next":
    tier = args[1] if len(args) > 1 else "med"
    auto = tier.lower() == "auto"
    rdy = [it for it in ready_items("" if auto else tier) if lanes_available(it["lanes"], busy_lanes)]
    if not rdy:
        sys.stderr.write(f"No ready unclaimed tickets{f' for {tier}' if tier else ''}.\n")
        sys.exit(1)
    selected = min(rdy, key=lambda it: dispatch_key(it, rdy))
    print_dispatch(selected)
    if auto:
        print(f"Recommendation only: use tier {selected['tier']}; no model launched or claim made. Confirm the available model/effort before claiming.")
elif cmd == "--bundle":
    anchor = by_id.get(args[1]) if len(args) == 2 else None
    if not anchor or not anchor["bundle"]:
        sys.stderr.write("Expected a bundled TV-xxx ticket.\n")
        sys.exit(2)
    rdy = [it for it in ready_items(anchor["tier"]) if it["bundle"] == anchor["bundle"] and it is not anchor and lanes_available(it["lanes"], busy_lanes)]
    if not rdy:
        sys.stderr.write(f"No ready unclaimed sibling for {anchor['bundle']}.\n")
        sys.exit(1)
    print_dispatch(min(rdy, key=priority_key))
elif cmd == "--wave":
    for it in wave_items(args[1] if len(args) > 1 else ""):
        print(f"{it['id']} [{it['tier'] or 'any'} · {it['size'] or '?'} · lane:{it['lane']}] - {it['title']}")
elif cmd == "--release-ready":
    tid = args[1] if len(args) > 1 else ""
    if tid not in by_id:
        sys.stderr.write(f"Unknown ticket {tid}\n")
        sys.exit(2)
    gates = [d for d in by_id[tid]["release"] if not is_implemented(d)]
    if gates:
        sys.stderr.write(f"{tid} release blocked by: {', '.join(gates)}\n")
        sys.exit(4)
    print(f"{tid} declared release prerequisites satisfied (not a substitute for verification)")
elif cmd == "--doctor":
    sys.exit(doctor())
elif cmd.startswith("TV-"):
    it = by_id.get(cmd)
    if it:
        print_item(it)
else:
    sys.stderr.write("Usage: backlog-item.sh [TV-xxx | --list | --open | --ready [low|med|high|high+|expert|ultra] | --next [auto|low|med|high|high+|expert|ultra] | --group-plan TV-xxx | --claim-group TV-xxx [branch] | --wave [low|med|high|high+|expert|ultra] | --bundle TV-xxx | --doctor | --release-ready TV-xxx]\n")
    sys.exit(2)
PY
