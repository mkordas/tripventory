#!/usr/bin/env bash
# Token-efficient, conflict-aware backlog dispatcher.
#   scripts/backlog-item.sh TV-210            print one item spec (~130 tokens)
#   scripts/backlog-item.sh --list            all ids and titles
#   scripts/backlog-item.sh --open            unimplemented items: "TV-xxx - title [STATUS]"
#   scripts/backlog-item.sh --ready [model]   unblocked, unclaimed PLANNED items (model: sonnet|haiku)
#   scripts/backlog-item.sh --next [model]    full spec of top ready item (prefers lane free of open PRs)
#   scripts/backlog-item.sh --wave            parallelizable batch across disjoint conflict lanes
#   scripts/backlog-item.sh --claim TV-xxx [branch]
#                                              CLAIM BEFORE CODING: branch off origin/main, commit status/TV-xxx.md
#                                              (**Status:** IN_PROGRESS), push, open a DRAFT PR. Other sessions then see the
#                                              ticket as taken (open PR + remote branch). Exits 4 if already claimed.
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
  lc="$(printf '%s' "$tid" | tr 'A-Z' 'a-z')"
  title="$(bash "$0" "$tid" | sed -n 's/^### TV-[0-9]* *- *//p' | head -1)"
  [ -n "$title" ] || { echo "backlog-item.sh: unknown ticket $tid" >&2; exit 2; }
  slug="$(printf '%s' "$title" | tr 'A-Z' 'a-z' | tr -c 'a-z0-9\n' '-' | sed 's/--*/-/g; s/^-//; s/-$//' | cut -c1-40 | sed 's/-$//')"
  branch="${3:-$lc-$slug}"
  git fetch -q origin main
  # Race check: any other remote branch tv-xxx-* or open PR titled (TV-xxx) means somebody already claimed it.
  other="$(git ls-remote --heads origin "refs/heads/$lc-*" | sed 's#.*refs/heads/##' | grep -vx "$branch" || true)"
  pr="$(gh api -X GET 'repos/{owner}/{repo}/pulls' -f state=open -F per_page=100 --jq '.[] | select(.head.ref != "'"$branch"'") | .title' | grep -i "($tid)" || true)"
  if [ -n "$other$pr" ]; then
    echo "backlog-item.sh: $tid is already claimed ($other $pr). Pick another: --next" >&2; exit 4
  fi
  if [ "$(git branch --show-current)" != "$branch" ]; then git checkout -q -B "$branch" origin/main; fi
  mkdir -p "$STATUS_DIR"
  printf '# %s status\n\n**Status:** IN_PROGRESS (claimed %s)\n' "$tid" "$(date -u +%Y-%m-%d)" > "$STATUS_DIR/$tid.md"
  git add "$STATUS_DIR/$tid.md"
  git commit -q -m "chore(workflow): claim $tid ($tid)" -m "Claim marker so parallel sessions skip this ticket."
  git push -q -u origin "$branch"
  url="$(gh api -X POST 'repos/{owner}/{repo}/pulls' -f title="chore(workflow): $title ($tid)" -f head="$branch" -f base=main \
    -F draft=true -f body="## What you can try
Work in progress: claim marker only, nothing user-visible yet. The final description replaces this when the ticket is implemented." --jq .html_url)"
  echo "$url"
  echo "Claimed $tid on branch $branch (draft PR open). Now subscribe_pr_activity, implement, then mark ready."
  exit 0
fi

if [ -z "${OPEN_PRS_TEXT+x}" ]; then
  case "${1:-}" in
    --ready|--next|--wave)
      if [ "${SKIP_GH:-0}" != "1" ] && command -v gh >/dev/null 2>&1; then
        # REST (not `gh pr list`): GraphQL is blocked in cloud sessions, and a silent failure here hands out claimed tickets.
        if ! OPEN_PRS_TEXT="$(cd "$root" && gh api -X GET 'repos/{owner}/{repo}/pulls' -f state=open -F per_page=100 \
          --jq '.[] | "#\(.number) \(.title) \(.head.ref)"' 2>&1)"; then
          echo "backlog-item.sh: cannot list open PRs, so claimed tickets cannot be excluded: $OPEN_PRS_TEXT" >&2
          echo "Set SKIP_GH=1 only if you have checked open PRs by hand." >&2
          exit 3
        fi
        # Pushed-but-PR-less claims: remote branches named tv-xxx-* also count.
        OPEN_PRS_TEXT="$OPEN_PRS_TEXT
$(cd "$root" && git ls-remote --heads origin 2>/dev/null | sed 's#.*refs/heads/#branch #' | grep -i '^branch tv-' || true)"
      else
        OPEN_PRS_TEXT=""
      fi ;;
    *) OPEN_PRS_TEXT="" ;;
  esac
fi
export OPEN_PRS_TEXT

python3 -I - "$@" <<'PY'
import os, re, sys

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
            "model": "",
            "size": "",
            "depends": [],
            "touch": "",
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
                if "sonnet" in low:
                    cur["model"] = "sonnet"
                elif "haiku" in low or "flash" in low:
                    cur["model"] = "haiku"
                elif p in ("XS", "S", "M", "L"):
                    cur["size"] = p
                elif low.startswith("depends:"):
                    cur["depends"] = re.findall(r"TV-\d+", p)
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

def infer_lane(it):
    t = it["touch"].lower()
    if "composeapp" in t or "approute" in t or "e2etest" in t:
        if "rarityfilterbar" in t or "collectibleemblems" in t:
            return "compose-leaf"
        return "compose-ui"
    if "deploy/" in t or "workflows/" in t:
        return "ops"
    if "footprint" in t or "overviewstats" in t or "collectionservice" in t or "visitcontroller" in t:
        return "backend-footprint"
    if "airport" in t:
        return "backend-airports"
    if "aircraft" in t or "airline" in t or "manualflight" in t:
        return "backend-aviation"
    if "import" in t or "csv" in t or "ics" in t or "gpx" in t or "proposal" in t:
        return "backend-imports"
    if "place" in t or "unesco" in t or "worldset" in t or "sets/" in t:
        return "backend-places"
    if t.startswith("- **touch:** new `shared/") or ("shared/" in t and "backend" not in t):
        return "shared-domain"
    return "backend-core"

for it in items:
    it["lane"] = infer_lane(it)

claimed_ids = set(re.findall(r"\b(TV-\d+)\b", open_prs_text, flags=re.IGNORECASE))
claimed_ids = {c.upper() for c in claimed_ids}
busy_lanes = {by_id[c]["lane"] for c in claimed_ids if c in by_id}

def matches_model(it, filt):
    if not filt:
        return True
    f = filt.lower()
    if f in ("haiku", "flash", "haiku/flash"):
        return it["model"] == "haiku"
    if f == "sonnet":
        return it["model"] == "sonnet"
    sys.stderr.write(f"Unknown model filter '{filt}' (use sonnet or haiku)\n")
    sys.exit(2)

def ready_items(model_filter=""):
    out = []
    for it in items:
        if it["status"] != "PLANNED":
            continue
        if it["id"] in claimed_ids:
            continue
        if not all(is_implemented(d) for d in it["depends"]):
            continue
        if not matches_model(it, model_filter):
            continue
        out.append(it)
    return out

def print_item(it):
    while it["lines"] and it["lines"][-1] == "":
        it["lines"].pop()
    for ln in it["lines"]:
        print(ln)
    if it.get("status_override"):
        print(f"*(Effective status from status/{it['id']}.md: {it['status_override']})*")

args = sys.argv[1:]
cmd = args[0] if args else "--list"

if cmd in ("", "--list"):
    for it in items:
        print(f"{it['id']} - {it['title']}")
elif cmd == "--open":
    for it in items:
        if not it["status"].startswith("IMPLEMENTED"):
            print(f"{it['id']} - {it['title']} [{it['status']}]")
elif cmd == "--ready":
    mf = args[1] if len(args) > 1 else ""
    for it in ready_items(mf):
        busy = " (lane-busy)" if it["lane"] in busy_lanes else ""
        print(f"{it['id']} - {it['title']} [{it['model'] or 'any'} · {it['size'] or '?'} · lane:{it['lane']}{busy}]")
elif cmd == "--next":
    mf = args[1] if len(args) > 1 else ""
    rdy = ready_items(mf)
    if not rdy:
        sys.stderr.write(f"No ready unclaimed tickets{f' for {mf}' if mf else ''}.\n")
        sys.exit(1)
    # Prefer a ticket whose conflict lane is not currently busy in an open PR.
    pick = next((it for it in rdy if it["lane"] not in busy_lanes), rdy[0])
    print_item(pick)
elif cmd == "--wave":
    used = set(busy_lanes)
    for it in ready_items():
        if it["lane"] in used:
            continue
        used.add(it["lane"])
        print(f"{it['id']} [{it['model'] or 'any'} · {it['size'] or '?'} · lane:{it['lane']}] - {it['title']}")
elif cmd.startswith("TV-"):
    it = by_id.get(cmd)
    if it:
        print_item(it)
else:
    sys.stderr.write("Usage: backlog-item.sh [TV-xxx | --list | --open | --ready [sonnet|haiku] | --next [sonnet|haiku] | --wave]\n")
    sys.exit(2)
PY
