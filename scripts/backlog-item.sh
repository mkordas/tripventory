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

if [ "${1:-}" = "--claim" ]; then
  tid="${2:-}"
  case "$tid" in TV-[0-9]*) ;; *) echo "Usage: backlog-item.sh --claim TV-xxx [branch]" >&2; exit 2 ;; esac
  cd "$root"
  git fetch -q origin main
  # The checkout may still contain the last feature's status. Check the actual claim base.
  base_docs="$(mktemp -d)"
  trap 'rm -rf "$base_docs"' EXIT
  git archive -o "$base_docs/base.tar" origin/main docs/implementation/NEXT_BACKLOG.md docs/implementation/status
  tar -xf "$base_docs/base.tar" -C "$base_docs"
  read_base() {
    env -u OPEN_PRS_TEXT SKIP_GH=0 BACKLOG_FILE="$base_docs/docs/implementation/NEXT_BACKLOG.md" \
      STATUS_DIR="$base_docs/docs/implementation/status" bash "$0" "$@"
  }
  read_base --claimable "$tid"
  lc="$(printf '%s' "$tid" | tr 'A-Z' 'a-z')"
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
  if [ "$(git branch --show-current)" != "$branch" ]; then git checkout -q -B "$branch" origin/main; fi
  mkdir -p "$STATUS_DIR"
  # Resumed work may already have qualification evidence. Keep it when claiming.
  if [ -f "$STATUS_DIR/$tid.md" ]; then
    python3 -I - "$STATUS_DIR/$tid.md" "$(date -u +%Y-%m-%d)" <<'PY_STATUS'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
old = p.read_text(encoding="utf-8")
new, n = re.subn(r"^\*\*Status:\*\*.*$", lambda m: "**Status:** IN_PROGRESS (claimed " + sys.argv[2] + ")\n\nPrevious status: " + m.group(0)[len("**Status:**"):].strip(), old, count=1, flags=re.MULTILINE)
if n != 1:
    raise SystemExit("Cannot preserve existing status evidence: status marker missing")
p.write_text(new, encoding="utf-8")
PY_STATUS
  else
  printf '# %s status\n\n**Status:** IN_PROGRESS (claimed %s)\n' "$tid" "$(date -u +%Y-%m-%d)" > "$STATUS_DIR/$tid.md"
  fi
  git add "$STATUS_DIR/$tid.md"
  git commit -q -m "chore(workflow): claim $tid ($tid)" -m "Claim marker so parallel sessions skip this ticket."
  git push -q -u origin "$branch"
  url="$(gh api -X POST 'repos/{owner}/{repo}/pulls' -f title="chore(workflow): $title ($tid)" -f head="$branch" -f base=main \
    -F draft=true -f body="## What you can try
Work in progress: claim marker only, nothing user-visible yet. The final description replaces this when the ticket is implemented." --jq .html_url)"
  # Two agents can pass the preflight before either draft exists. The first open PR wins.
  number="${url##*/}"
  if read_base --claimable "$tid" "$number"; then
    echo "$url"
  else
    rc=$?
    if [ "$rc" = 4 ]; then
      gh api -X PATCH "repos/{owner}/{repo}/pulls/$number" -f state=closed --silent
      # Withdraw our one-file marker only if the remote still points at our commit.
      git push -q --force-with-lease="refs/heads/$branch:$(git rev-parse HEAD)" origin ":refs/heads/$branch"
    else
      echo "Claim verification unavailable; inspect $url before starting work." >&2
    fi
    exit "$rc"
  fi
  echo "Claimed $tid on branch $branch (draft PR open). Continue with the shared next workflow."
  exit 0
fi

if [ -z "${OPEN_PRS_TEXT+x}" ]; then
  case "${1:-}" in
    --ready|--next|--wave|--bundle|--claimable|--doctor)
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
      elif [ "${SKIP_GH:-0}" != "1" ] || [ "${1:-}" = "--claimable" ]; then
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
if cmd == "--claimable" and len(args) == 3:
    own_number = int(args[2])
    numbered = [(int(m[1]), line) for line in open_prs_text.splitlines()
                if (m := re.match(r"^#(\d+) ", line))]
    if not any(n == own_number and args[1] in ticket_ids(line) for n, line in numbered):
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
    return (priority, downstream, -siblings, order)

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
    bundles = {}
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
    print_item(it)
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
elif cmd == "--next":
    tier = args[1] if len(args) > 1 else "med"
    rdy = [it for it in ready_items(tier) if lanes_available(it["lanes"], busy_lanes)]
    if not rdy:
        sys.stderr.write(f"No ready unclaimed tickets{f' for {tier}' if tier else ''}.\n")
        sys.exit(1)
    print_dispatch(min(rdy, key=lambda it: dispatch_key(it, rdy)))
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
    sys.stderr.write("Usage: backlog-item.sh [TV-xxx | --list | --open | --ready [low|med|high|high+|expert|ultra] | --next [low|med|high|high+|expert|ultra] | --wave [low|med|high|high+|expert|ultra] | --bundle TV-xxx | --doctor | --release-ready TV-xxx]\n")
    sys.exit(2)
PY
