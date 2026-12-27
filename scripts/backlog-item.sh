#!/usr/bin/env bash
# Token-efficient, conflict-aware backlog dispatcher.
#   scripts/backlog-item.sh TV-210            print one item spec (~130 tokens)
#   scripts/backlog-item.sh --list            all ids and titles
#   scripts/backlog-item.sh --open            unimplemented items: "TV-xxx - title [STATUS]"
#   scripts/backlog-item.sh --verification [tier]  review outstanding evidence without claiming
#   scripts/backlog-item.sh --ready [tier]   unblocked, unclaimed PLANNED items (tier: low|med|high)
#   scripts/backlog-item.sh --next [tier]    top ready item, default med (requires all write lanes free)
#   scripts/backlog-item.sh --explain-tier [tier]  all unfinished tickets and exact dispatch requirements
#   scripts/backlog-item.sh --recover-closed TV-xxx BRANCH SHA --writer-stopped
#                                              Owner-only: retire an exact closed unmerged reservation (PLANNED only).
#   Legacy arguments: standard -> med, advanced -> high; medium -> med. No cross-tier fallback.
#   scripts/backlog-item.sh --wave [tier]     parallelizable batch across disjoint conflict lanes
#   scripts/backlog-item.sh --doctor          graph integrity, readiness and reservation diagnostics
#   scripts/backlog-item.sh --claim TV-xxx [branch]
#                                              CLAIM BEFORE CODING: branch off origin/main, commit status/TV-xxx.md
#                                              (**Status:** IN_PROGRESS), push, open a DRAFT PR. Other sessions then see the
#                                              ticket as taken (open PR + remote branch). Exit 4 means unavailable: status,
#                                              dependency, existing claim/branch, or busy write lane.
#   scripts/backlog-item.sh --claim-direct TV-xxx [branch]
#                                              Same claim, for clients without a pinned launcher. A ticket
#                                              with a Run: line refuses (exit 4) a missing or unrecommended
#                                              model, effort or capability; legacy tickets record unsupported
#                                              provenance as unknown.
#   scripts/backlog-item.sh --claim-metadata TV-xxx [--direct]   render provenance without claiming.
# Claim metadata: TRIPVENTORY_CLAIM_{AGENT,MODEL,TIER,REASONING_EFFORT}.
# Public labels are allowlisted; the claim generates a separate opaque correlation ID.
# Optional "· Lanes: lane-a, lane-b" on the status line reserves overlapping write surfaces.
#   scripts/backlog-item.sh --run-model TV-xxx    "<claim id> <effort>": first Run: slot TRIPVENTORY_MODELS can launch.
#   scripts/backlog-item.sh --run-route TV-xxx   base, visual or research; same slot requirements as --run-model.
#   scripts/backlog-item.sh --check-env      reject a malformed TRIPVENTORY_CAPS or TRIPVENTORY_MODELS (exit 2).
# "- **Run:** <profile> · Needs: cap, ... · Why: ..." names the execution profile from docs/agent/MODEL_GUIDE.md;
# automatic --next/--wave skip PLANNED tickets without one. TRIPVENTORY_CAPS=web,vision,... hides tickets whose
# needs (ticket Needs plus profile requirements) the agent cannot satisfy (unset = no filtering; none = no
# extra capabilities). TRIPVENTORY_MODELS=<claim id>,... keeps only tickets that recommend one of them as
# an eligible fresh choice. Malformed declarations exit 2. Several sprint markers form one union.
# Per-ticket docs/implementation/status/TV-xxx.md (**Status:** ...) overrides NEXT_BACKLOG.md so feature PRs
# never need to edit NEXT_BACKLOG.md. Set SKIP_GH=1 (or OPEN_PRS_TEXT) to skip live `gh pr list`.
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
export BACKLOG_FILE="${BACKLOG_FILE:-$root/docs/implementation/NEXT_BACKLOG.md}"
export STATUS_DIR="${STATUS_DIR:-$root/docs/implementation/status}"
export MODEL_GUIDE_FILE="${MODEL_GUIDE_FILE:-$root/docs/agent/MODEL_GUIDE.md}"
export TRIPVENTORY_BACKLOG_SCRIPT_ROOT="$root"

# Use only the canonical GitHub API. Never repeat a failed mutation on another transport.
queue_rest() { python3 -I "$root/scripts/next-github.py" "$@"; }
queue_open() {
  if command -v gh >/dev/null 2>&1; then
    gh api --paginate -X GET 'repos/{owner}/{repo}/pulls' -f state=open -F per_page=100 \
      --jq '.[] | "#\(.number) \(.title) \(.head.ref)"'
  else
    queue_rest open
  fi
}
queue_verify() {
  if command -v gh >/dev/null 2>&1; then
    gh api --paginate -X GET 'repos/{owner}/{repo}/pulls' -f state=open -F per_page=100 \
      --jq '.[] | [.number, .head.ref, .head.sha, .base.ref, .draft, (.head.repo.id != null and .head.repo.id == .base.repo.id), .title] | @tsv'
  else
    queue_rest verify
  fi
}

if [ "${1:-}" = "--recover-closed" ]; then
  # The operator explicitly confirms the writer has stopped. Never call this
  # from automatic selection, or infer abandonment from age or a closed PR.
  if [[ "$#" != 5 || ! "$2" =~ ^TV-[0-9]+$ || ! "$3" =~ ^tv-[0-9]+-[a-zA-Z0-9._/-]+$ ||
        ! "$4" =~ ^[0-9a-f]{40}$ || "$5" != --writer-stopped ]]; then
    echo "Usage: --recover-closed TV-xxx BRANCH FULL_SHA --writer-stopped" >&2
    exit 2
  fi
  cd "$root"
  python3 "$root/scripts/next-packet.py" --validate-claim-origin
  export GH_HOST=github.com GH_REPO=github.com/mkordas/tripventory GITHUB_REPOSITORY=mkordas/tripventory
  [[ "$(gh api user --jq .login)" == mkordas ]] || exit 3
  python3 "$root/scripts/next-packet.py" --safe-claim-transport fetch -q origin main
  claim_base="$(git rev-parse --verify 'FETCH_HEAD^{commit}')"
  base_docs="$(mktemp -d)"
  trap 'rm -rf "$base_docs"' EXIT
  git archive -o "$base_docs/base.tar" "$claim_base" docs/implementation/NEXT_BACKLOG.md docs/implementation/status docs/agent/MODEL_GUIDE.md
  tar -xf "$base_docs/base.tar" -C "$base_docs"
  env -u OPEN_PRS_TEXT SKIP_GH=0 BACKLOG_FILE="$base_docs/docs/implementation/NEXT_BACKLOG.md" \
    STATUS_DIR="$base_docs/docs/implementation/status" MODEL_GUIDE_FILE="$base_docs/docs/agent/MODEL_GUIDE.md" \
    bash "$0" --closed-recovery-check "$2" "$3" "$4"
  # Recheck open PRs immediately before changing the ref. A lease protects
  # the SHA, not a simultaneous PR reopen; stopped-writer confirmation is required.
  open_now="$(gh api --paginate -X GET 'repos/{owner}/{repo}/pulls' -f state=open -F per_page=100 --jq '.[] | [.title, .head.ref] | @tsv')" || exit 3
  if printf '%s\n' "$open_now" | grep -Eiq "(^|[^[:alnum:]])$2([^[:digit:]]|$)"; then
    echo "$2: an open PR appeared; recovery refused." >&2
    exit 4
  fi
  # A newer remote commit makes this atomic deletion fail; never retry.
  # The unmerged PR remains an immutable source of the previous work.
  python3 "$root/scripts/next-packet.py" --safe-claim-transport push -q \
    --force-with-lease="refs/heads/$3:$4" origin ":refs/heads/$3"
  echo "Retired closed reservation for $2. Run /next again; no claim or model was started."
  exit 0
fi

if [ "${1:-}" = "--claim" ] || [ "${1:-}" = "--claim-direct" ]; then
  # The pinned launcher consumes only the verified number on stdout.
  if [ "${TRIPVENTORY_CLAIM_PR_NUMBER_ONLY:-0}" = 1 ]; then
    exec 3>&1 1>&2
  fi
  tid="${2:-}"
  case "$tid" in TV-[0-9]*) ;; *) echo "Usage: backlog-item.sh $1 TV-xxx [branch]" >&2; exit 2 ;; esac
  # Direct and pinned claims alike: a malformed capability or model declaration stops before any Git work.
  OPEN_PRS_TEXT='' bash "$0" --check-env
  # The packet's child environment does not survive in a later shell. Recheck
  # effective fetch AND push destinations before any claim network or Git write.
  python3 "$root/scripts/next-packet.py" --validate-claim-origin
  export GH_HOST=github.com GH_REPO=github.com/mkordas/tripventory GITHUB_REPOSITORY=mkordas/tripventory
  claim_transport() { python3 "$root/scripts/next-packet.py" --safe-claim-transport "$@"; }
  cd "$root"
  if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
    echo "Claim requires a clean tracked worktree and index." >&2
    exit 2
  fi
  # Claim needs the worktree and refs, not opportunistic repo-wide maintenance.
  claim_transport -c maintenance.auto=false -c gc.auto=0 fetch -q origin main
  claim_base="$(git rev-parse --verify 'FETCH_HEAD^{commit}')"
  # Native OAuth proof must describe the exact authoritative claim revision.
  export TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION="$claim_base"
  # The checkout may still contain the last feature's status. Check the actual claim base.
  base_docs="$(mktemp -d)"
  trap 'rm -rf "$base_docs"' EXIT
  git archive -o "$base_docs/base.tar" "$claim_base" docs/implementation/NEXT_BACKLOG.md docs/implementation/status
  tar -xf "$base_docs/base.tar" -C "$base_docs"
  # The execution profile and claimed ticket must come from the same commit.
  if git cat-file -e "$claim_base:docs/agent/MODEL_GUIDE.md" 2>/dev/null; then
    git show "$claim_base:docs/agent/MODEL_GUIDE.md" >"$base_docs/model-guide.md"
  fi
  read_base() {
    env -u OPEN_PRS_TEXT SKIP_GH=0 BACKLOG_FILE="$base_docs/docs/implementation/NEXT_BACKLOG.md" \
      STATUS_DIR="$base_docs/docs/implementation/status" MODEL_GUIDE_FILE="$base_docs/model-guide.md" bash "$0" "$@"
  }
  read_base --claimable "$tid"
  if [ "$1" = "--claim-direct" ]; then
    metadata="$(read_base --claim-metadata "$tid" --direct)"
  else
    metadata="$(read_base --claim-metadata "$tid")"
  fi
  lc="$(printf '%s' "$tid" | tr 'A-Z' 'a-z')"
  ticket_spec="$(read_base "$tid")"
  title="$(printf '%s\n' "$ticket_spec" | sed -n 's/^### TV-[0-9]* *- *//p' | head -1)"
  slug="$(printf '%s' "$title" | tr 'A-Z' 'a-z' | tr -c 'a-z0-9\n' '-' | sed 's/--*/-/g; s/^-//; s/-$//' | cut -c1-40 | sed 's/-$//')"
  branch="${3:-$lc-$slug}"
  case "$branch" in
    "$lc"-*) ;;
    *) branch="$lc-$branch" ;;
  esac
  # Only an admitted continuation may use a new name. Never move or delete
  # an earlier worktree. Remote ownership is still checked before and after push.
  if [ "$#" = 2 ] && [ -f "$base_docs/docs/implementation/status/$tid.md" ]; then
    stem="$branch-resume-${claim_base:0:8}"
    branch="$stem"
    index=1
    while git show-ref --verify --quiet "refs/heads/$branch"; do
      index=$((index + 1))
      branch="$stem-$index"
    done
  fi
  git check-ref-format --branch "$branch" >/dev/null
  if claim_transport ls-remote --exit-code --heads origin "refs/heads/$branch"; then
    echo "backlog-item.sh: branch $branch already exists on origin" >&2
    exit 4
  else
    rc=$?
    [ "$rc" = 2 ] || exit "$rc"
  fi
  if [ "$(git branch --show-current)" = "$branch" ]; then
    if [ "$(git rev-parse HEAD)" != "$claim_base" ]; then
      echo "Local claim branch already has a different base; keeping it unchanged." >&2
      exit 2
    fi
  else
    if git show-ref --verify --quiet "refs/heads/$branch"; then
      echo "Local branch $branch exists; preserving the existing worktree." >&2
      exit 4
    fi
    git switch --quiet -c "$branch" "$claim_base"
  fi
  mkdir -p "$STATUS_DIR"
  printf '# %s status\n\n**Status:** IN_PROGRESS (claimed %s)\n' "$tid" "$(date -u +%Y-%m-%d)" > "$STATUS_DIR/$tid.md"
  if [ -f "$base_docs/docs/implementation/status/$tid.md" ]; then
    printf '\nPrevious status and evidence: [status at claim base](https://github.com/mkordas/tripventory/blob/%s/docs/implementation/status/%s.md).\n' "$claim_base" "$tid" >> "$STATUS_DIR/$tid.md"
  fi
  printf '\n%s\n' "$metadata" >> "$STATUS_DIR/$tid.md"
  git add "$STATUS_DIR/$tid.md"
  git -c maintenance.auto=false -c gc.auto=0 commit -q -m "chore(workflow): claim $tid ($tid)" -m "Claim marker so parallel sessions skip this ticket." -m "$metadata"
  claim_head="$(git rev-parse HEAD)"
  # The exact remote ref is known. Do not write upstream config in the common Git directory.
  if ! claim_transport -c maintenance.auto=false -c gc.auto=0 push -q origin "HEAD:refs/heads/$branch"; then
    echo "Claim push result unverified for $tid ($branch at $claim_head). Inspect the remote branch; do not retry either claim command." >&2
    exit 3
  fi
  create_draft() {
    local body="## What you can try
Work in progress: claim marker only, nothing user-visible yet. The final description replaces this when the ticket is implemented.

$metadata"
    if command -v gh >/dev/null 2>&1; then
      gh api -X POST 'repos/{owner}/{repo}/pulls' -f title="chore(workflow): $title ($tid)" -f head="$branch" -f base=main \
        -F draft=true -f body="$body" --jq .html_url
    else
      printf '%s' "$body" | queue_rest draft "$branch" "chore(workflow): $title ($tid)"
    fi
  }
  if ! url="$(create_draft)"; then
    echo "Draft creation result unverified for $tid ($branch at $claim_head). Inspect the existing branch and open PRs; do not retry either claim command." >&2
    exit 3
  fi
  # Both contenders may have passed preflight. Use one GitHub REST snapshot
  # for our draft identity and earlier PRs. Pushed-only contenders are checked
  # before creation and must arbitrate when their own draft exists.
  number="${url##*/}"
  case "$number" in
    ""|*[!0-9]*) echo "Claim created but its PR number could not be verified; do not retry --claim." >&2; exit 3 ;;
  esac
  verify_draft() {
    local rows
    if ! rows="$(queue_verify)"; then
      return 3
    fi
    OPEN_PRS_TEXT="$rows" BACKLOG_FILE="$base_docs/docs/implementation/NEXT_BACKLOG.md" \
      STATUS_DIR="$base_docs/docs/implementation/status" MODEL_GUIDE_FILE="$base_docs/model-guide.md" \
      bash "$0" --claimable "$tid" "$number" "$branch" "$claim_head"
  }
  rc=0
  verify_draft || rc=$?
  if [ "$rc" = 3 ]; then
    # One bounded, read-only recheck. Never re-run commit/push/POST.
    rc=0
    verify_draft || rc=$?
  fi
  if [ "$rc" != 0 ]; then
    if [ "$rc" = 4 ]; then
      if command -v gh >/dev/null 2>&1; then
        gh api -X PATCH "repos/{owner}/{repo}/pulls/$number" -f state=closed --silent
      else
        queue_rest withdraw "$number"
      fi
      # Withdraw our one-file marker only if the remote still points at our commit.
      claim_transport -c maintenance.auto=false -c gc.auto=0 push -q --force-with-lease="refs/heads/$branch:$claim_head" origin ":refs/heads/$branch"
    else
      echo "Claim verification unavailable for $tid; inspect $url before starting work. Do not retry --claim." >&2
    fi
    exit "$rc"
  fi
  printf 'Draft created for %s: %s\n' "$tid" "$url"
  echo "Claimed $tid on branch $branch (draft PR open). Continue with the shared next workflow."
  printf 'Publish the implementation: git push origin HEAD:refs/heads/%s\n' "$branch"
  if [ "${TRIPVENTORY_CLAIM_PR_NUMBER_ONLY:-0}" = 1 ]; then
    printf '%s\n' "$number" >&3
  fi
  exit 0
fi

if [ -z "${OPEN_PRS_TEXT+x}" ]; then
  case "${1:-}" in
    --ready|--verification|--next|--explain-tier|--wave|--claimable|--doctor|--closed-recovery-check)
      if [ "${SKIP_GH:-0}" != "1" ]; then
        if ! OPEN_PRS_TEXT="$(cd "$root" && queue_open 2>/dev/null)"; then
          echo "Cannot verify open PRs. Live dispatch needs authenticated gh or GH_TOKEN/GITHUB_TOKEN and Git access. Use plan --ticket TV-N for read-only inspection." >&2
          exit 3
        fi
        # Pushed-but-PR-less claims: remote branches named tv-xxx-* also count.
        # Git transport errors can include authenticated remote URLs. Fail closed
        # without forwarding the raw diagnostic to agent logs.
        if ! heads="$(cd "$root" && git ls-remote --heads origin 2>/dev/null)"; then
          echo "backlog-item.sh: cannot list origin branches; live dispatch blocked." >&2
          exit 3
        fi
        OPEN_PRS_TEXT="$OPEN_PRS_TEXT
$(printf '%s\n' "$heads" | sed -n 's#^\([0-9a-f]*\)[[:space:]]refs/heads/\(tv-[0-9][0-9]*-.*\)#branch \2 \1#p')"
      elif [ "${1:-}" = "--claimable" ]; then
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
import os, re, subprocess, sys, time

TIERS = ("low", "med", "high")
TIER_ALIASES = {"medium": "med", "standard": "med", "advanced": "high"}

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
            "size": "",
            "depends": [],
            "integrates": [],
            "release": [],
            "priority": 1,
            "touch": "",
            "run_lines": [],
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
        elif line.lstrip().startswith("- **Run:**"):
            cur["run_lines"].append(line.lstrip()[len("- **Run:**"):].strip())

if cur:
    items.append(cur)

NEEDS = ("web", "web-research", "vision", "render", "docker", "device", "owner")
# Needs the model itself must satisfy; a client cannot add them to a text-only model.
MODEL_NEEDS = ("vision",)
GLM_FORBIDDEN_NEEDS = {"vision", "web", "web-research"}
RETIRED_MODELS = {"gemini-4-carbon"}
EFFORTS = ("default", "none", "minimal", "low", "medium", "high", "xhigh", "max", "fixed")
# Public claim labels. Every Claim ID in the model guide must appear here (the doctor checks it).
CLAIM_AGENTS = {"codex", "claude-code", "opencode", "antigravity", "gemini-cli", "cursor", "pi", "grok-build", "chatgpt"}
CLAIM_MODELS = {"glm-5.3", "gpt-6.2", "gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.3-astra", "gpt-6",
                "gpt-6-luna", "gpt-5.6", "grok-4.7", "gemini-4-hydrogen", "gemini-4-neon",
                "gemini-4-carbon", "claude-opus-5-6", "claude-opus-5-5", "claude-sonnet", "claude-sonnet-5-5", "claude-haiku-5-5",
                "claude-fable-5-2", "claude-sonnet-4-6", "claude-opus-4-6", "claude-haiku-4-5",
                "gpt-6-sol", "gpt-6.1-sol", "gpt-6.1-terra", "gpt-6-astra", "gemini-helium",
                "gemini-3.8-flash", "gemini-4-argon", "grok-4.5", "grok-4.6", "composer-2.5",
                "muse-ember-1.1", "muse-wonder-1.0"}
CLAIM_EFFORTS = {"none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra", "fixed"}
CLAIM_ALIASES = {
    "agent": {"codex-cli": "codex", "open-code": "opencode", "cursor-agent": "cursor", "gemini": "gemini-cli", "grok": "grok-build"},
    "model": {"claude-sonnet-4.6": "claude-sonnet-4-6",
              "claude-opus-4.6": "claude-opus-4-6", "claude-haiku-4.5": "claude-haiku-4-5",
              "claude-opus-5.6": "claude-opus-5-6", "claude-opus-5.5": "claude-opus-5-5", "claude-sonnet-5.5": "claude-sonnet-5-5",
              "claude-haiku-5.5": "claude-haiku-5-5", "claude-fable-5.2": "claude-fable-5-2",
              "gemini-hydrogen": "gemini-4-hydrogen", "gemini-neon": "gemini-4-neon",
              "gemini-carbon": "gemini-4-carbon", "gemini-4-helium": "gemini-helium",
              "muse-wonder": "muse-wonder-1.0", "gemini-argon": "gemini-4-argon", "gemini-4.0-hydrogen": "gemini-4-hydrogen",
              "gemini-4.0-neon": "gemini-4-neon", "gemini-4.0-carbon": "gemini-4-carbon"},
    "reasoning_effort": {"med": "medium", "x-high": "xhigh", "extra-high": "xhigh", "extrahigh": "xhigh"},
}

def claim_label(key, raw):
    # None means the value is not a well-formed label; it is never echoed.
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9 ._-]{0,127}", raw):
        return None
    value = re.sub(r"[ _]+", "-", raw.strip().lower())
    if key == "model" and re.fullmatch(r"claude-sonnet-5[.-][56]", value) and "claude-sonnet" in (models or {}):
        return "claude-sonnet"
    return CLAIM_ALIASES[key].get(value, value)

def table_rows(guide, name, width):
    blocks = re.findall(rf"<!-- {name}:start -->\n(.*?)<!-- {name}:end -->", guide, re.S)
    if len(blocks) != 1:
        return None
    rows = []
    for row in blocks[0].splitlines():
        if not row.strip():
            continue
        cells = [c.strip() for c in row.strip().strip("|").split("|")]
        if cells[0] in ("Profile", "Model") or all(re.fullmatch(r":?-{3,}:?", c) for c in cells):
            continue
        rows.append(cells if len(cells) == width and all(cells) else None)
    return rows

def load_guide(path):
    # Models and profiles live in two tables, so price or model changes never require ticket edits.
    try:
        with open(path, encoding="utf-8") as fh:
            guide = fh.read()
    except (OSError, UnicodeError):
        return None, None, []
    model_rows, profile_rows = table_rows(guide, "models", 6), table_rows(guide, "profiles", 7)
    if profile_rows is None:
        return None, None, ["model guide needs exactly one well-formed profiles table"]
    errors, models = [], {}
    if model_rows is None:
        errors.append("model guide needs exactly one well-formed models table")
        model_rows = []
    for cells in model_rows:
        if cells is None:
            errors.append("model guide: models row needs 6 non-empty cells")
            continue
        name, claim_id, vision, efforts = cells[0], cells[1].strip("`"), cells[2].lower(), cells[3]
        model = {"name": name, "id": claim_id, "vision": vision.startswith("yes"),
                 "efforts": {e.strip().lower() for e in efforts.split(",") if e.strip()}}
        if not vision.startswith(("yes", "no")):
            errors.append(f"model guide: {name} vision must start with yes or no")
        if (not model["efforts"] or not model["efforts"] <= set(EFFORTS)
                or ("fixed" in model["efforts"] and model["efforts"] != {"fixed"})):
            errors.append(f"model guide: {name} has unknown efforts {efforts}")
        if claim_id in RETIRED_MODELS:
            errors.append(f"model guide: {claim_id} is retired")
        if claim_id not in CLAIM_MODELS:
            errors.append(f"model guide: claim ID {claim_id} is missing from the claim allowlist")
        if name.lower() in models or claim_id in models:
            errors.append(f"model guide: duplicate model {name}")
        models[name.lower()] = models[claim_id] = model
    profiles = {}
    for cells in profile_rows:
        if cells is None:
            errors.append("model guide: profiles row needs 7 non-empty cells")
            continue
        name = cells[0].lower()
        if not re.fullmatch(r"[a-z][a-z0-9-]*", name) or name in profiles:
            errors.append(f"model guide: invalid or duplicate profile {cells[0]}")
            continue
        requires = set() if cells[2] in ("—", "-", "none") else {r.strip().lower() for r in cells[2].split(",")}
        if not requires <= set(NEEDS):
            errors.append(f"profile {name}: unknown requirement {cells[2]}")
        slots = []
        # Multiple economical choices keep the primary preference and escalation policy intact.
        alternatives = cells[5].split(";")
        if len(alternatives) > 1 and any(not a.strip() or a.strip().startswith("(") for a in alternatives):
            errors.append(f"profile {name}: invalid economical alternatives")
        recommendations = [("primary", f"{cells[3]} · {cells[4]}"),
                           *(("economical", a.strip()) for a in alternatives), ("fallback", cells[6])]
        for role, text in recommendations:
            if role == "economical" and text.startswith("("):
                continue  # Deliberately no slot, for example no economising on security work.
            if role == "fallback" and text == "—":
                continue
            model_name, _, effort = text.rpartition(" · ")
            model = models.get(model_name.lower())
            if model is None:
                errors.append(f"profile {name}: unknown {role} model {model_name or text}")
                continue
            if effort.lower() not in model["efforts"]:
                errors.append(f"profile {name}: {model['name']} does not support effort {effort}")
            for need in sorted(requires & set(MODEL_NEEDS)):
                if not model.get(need):
                    errors.append(f"profile {name}: {role} {model['name']} lacks {need}")
            if any(previous["id"] == model["id"] for _, previous, _ in slots):
                errors.append(f"profile {name}: duplicate recommendation for {model['name']}")
            slots.append((role, model, effort.lower()))
        profiles[name] = {"requires": requires, "slots": slots, "primary": f"{cells[3]} · {cells[4]}",
                          "economical": cells[5], "fallback": cells[6]}
    if errors or not profiles:
        # Fail closed: an invalid guide blocks automatic dispatch and claims until it is fixed.
        return None, None, errors or ["model guide has no profiles"]
    return profiles, models, errors

profiles, models, guide_errors = load_guide(os.environ.get("MODEL_GUIDE_FILE", ""))

# Rating authoring/review is an editorial decision, not a cheap mechanical task.
# Require the explicit profile for known rating lanes; guard all overrides and even legacy claims.
PLACE_RATING_MODELS = {
    "claude-sonnet", "gpt-6.2-sol", "gemini-4-neon",
    "claude-opus-5-6", "claude-opus-5-5", "gpt-6.3-astra", "claude-fable-5-2",
    "gemini-4-argon", "gemini-3.8-flash",
}

def place_rating_lane(it):
    return any(lane.startswith(("data/ratings/attractions-", "data/ratings/airports-",
                                "data/sight-scores/reseed-")) for lane in it["lanes"])

def place_rating(it):
    return it["profile"] == "place-rating" or place_rating_lane(it)

local_model_policy = os.environ.get("TRIPVENTORY_LOCAL_MODEL_POLICY")
if local_model_policy not in (None, "astra"):
    sys.stderr.write("Invalid TRIPVENTORY_LOCAL_MODEL_POLICY.\n")
    sys.exit(2)

# Shared MED Astra eligibility applies to portable and local clients.
# Existing explicit model floors and security recommendations remain binding.
ASTRA_MED = {
    "mech": "low", "code-low": "low", "code": "low", "ops": "low",
    "ui-lite": "medium", "ui": "medium", "research": "medium", "source-research": "medium",
}
LOCAL_ASTRA_HIGH = {"code", "ops", "ui-lite", "ui", "research", "source-research", "art"}


# Owner decision for the explicitly enumerated follow-up wave; not a new
# global rating floor, and not an exception to status/ownership or capability checks.
def rating_wave(it):
    return re.fullmatch(r"TV-12(?:7[1-9]|8[0-7])", it["id"]) is not None


def rating_wave_run(model, effort):
    return model == "gpt-6.3-astra" and effort == "medium"


def astra_rating_medium(it, model_id, effort):
    return ((it["tier"] == "med" or rating_wave(it)) and rating_wave_run(model_id, effort))


def model_slots(it):
    # Escalation order. A per-ticket Model: override replaces the profile's primary for that ticket only.
    p = (profiles or {}).get(it["profile"])
    if rating_wave(it):
        # Both MED and HIGH follow-up tickets use this exact fresh-claim slot.
        model = (models or {}).get("gpt-6.3-astra")
        return [("primary", model, "medium")] if p and model and "medium" in model["efforts"] else []
    slots = list(p["slots"]) if p else []
    if it.get("override"):
        override_model, override_effort = it["override"]
        slots = [("override", override_model, override_effort)] + [
            s for s in slots if s[0] != "primary" and (s[0] == "fallback" or s[1]["id"] != override_model["id"])]
    if p and it["tier"] == "high":
        # Both current Opus releases can start HIGH work, including profiles
        # where Opus was previously reserved for escalation.
        for opus in ("claude-opus-5-6", "claude-opus-5-5"):
            if opus not in models:
                continue
            for index, (role, model, effort) in enumerate(slots):
                if model["id"] == opus:
                    # HIGH keeps the effort the profile recommends, so Opus at Medium is allowed for HIGH work.
                    slots[index] = ("economical" if role == "fallback" else role, model, effort)
                    break
            else:
                slots.append(("economical", models[opus], "high"))
    model_id, effort = None, None
    if it["tier"] == "med" and it["profile"] in ASTRA_MED:
        model_id, effort = "gpt-6.3-astra", ASTRA_MED[it["profile"]]
    elif local_model_policy == "astra" and it["tier"] == "high" and it["profile"] in LOCAL_ASTRA_HIGH:
        model_id, effort = "gpt-6-astra", "high"
    if model_id and models and model_id in models and not any(m["id"] == model_id for _, m, _ in slots):
        slots.append(("economical", models[model_id], effort))
    if it["tier"] == "med" and it["profile"] not in {"secure", "secure-pinned"} and not place_rating(it):
        # A visual requirement or a stronger cross-client recommendation is
        # a Medium complexity signal; an explicit Astra High remains High.
        medium = (bool(set(effective_needs(it)) & {"vision", "render", "web-research"})
                  or it["profile"] in {"ui-lite", "ui", "art", "design", "review"}
                  or (it["profile"] in ASTRA_MED and it.get("override")
                      and it["override"][0]["id"] != "gpt-6.3-astra"
                      and it["override"][1] in {"high", "xhigh", "max"}))
        if medium:
            slots = [(role, model, "medium" if model["id"] == "gpt-6.3-astra"
                      and not effort_at_least(effort, "medium") else effort)
                     for role, model, effort in slots]
    if place_rating(it):
        # Michał explicitly approved the Astra 6.3 Medium floor only for
        # MED ratings; stronger explicit effort remains binding.
        slots = [(role, model, "medium" if role != "override" and
                  astra_rating_medium(it, model["id"], "medium") else effort)
                 for role, model, effort in slots]
        slots = [slot for slot in slots if slot[1]["id"] in PLACE_RATING_MODELS and
                 (slot[2] in ("high", "xhigh", "max") or
                  astra_rating_medium(it, slot[1]["id"], slot[2]))]
    return [(role, model, helium_effort_floor(it, model["id"], effort))
            for role, model, effort in slots]

EFFORT_RANK = {e: i for i, e in enumerate(("none", "minimal", "low", "medium", "high", "xhigh", "max"))}

def effort_at_least(actual, floor):
    # Fixed internal reasoning is not equivalent to a selectable reasoning budget.
    if "fixed" in (actual, floor):
        return actual == floor
    return actual in EFFORT_RANK and floor in EFFORT_RANK and EFFORT_RANK[actual] >= EFFORT_RANK[floor]

# Research-only profiles retain the economical Medium default. Merely requiring
# web/vision is not research-only: implementation against sources is still development.
HELIUM_RESEARCH_PROFILES = {"research", "verify", "source-research"}


def helium_effort_floor(it, model_id, floor):
    if model_id != "gemini-helium":
        return floor
    minimum = "medium" if it["profile"] in HELIUM_RESEARCH_PROFILES else "high"
    return minimum if effort_at_least(minimum, floor) else floor


# LOW cost preferences affect ranking and warnings only.
LOW_ECONOMICAL_MAX_EFFORT = {
    "glm-5.3": "medium", "gemini-helium": "medium", "gemini-4-hydrogen": "medium",
    "claude-haiku-5-5": "high", "claude-haiku-4-5": "high",
    "gpt-6-luna": "high", "muse-ember-1.1": "high", "gemini-3.8-flash": "high",
    "gpt-6.1-terra": "high", "composer-2.5": "fixed",
}


def economical_low(model_id, effort, it):
    if model_id == "grok-4.7":
        return it["profile"] in {"mech", "code-low", "verify", "ui-lite"} and effort == "medium"
    if model_id == "claude-sonnet" and it["profile"] in {"mech", "code-low", "verify", "ui-lite"}:
        return effort in {"low", "medium"}
    ceiling = LOW_ECONOMICAL_MAX_EFFORT.get(model_id)
    if model_id == "gemini-helium" and it["profile"] not in HELIUM_RESEARCH_PROFILES:
        ceiling = "high"
    return ceiling is not None and effort_at_least(ceiling, effort)


CLAUDE_OPUS = {"claude-opus-5-6", "claude-opus-5-5"}
CLAUDE_HAIKU = {"claude-haiku-5-5", "claude-haiku-4-5"}


def excess_cost(it, mid, effort):
    if it["tier"] == "low":
        return not economical_low(mid, effort, it)
    return it["tier"] == "med" and mid in CLAUDE_OPUS | {
        "gpt-6.3-astra", "gpt-6.2-astra", "gpt-6-astra", "claude-fable-5-2", "gemini-4-argon", "muse-wonder-1.0"
    }


def warn_cost(it, mid, effort):
    if excess_cost(it, mid, effort):
        print(f"COST_WARNING {it['id']} ({it['tier'].upper()}): {mid} {effort} exceeds the economical "
              "recommendation. A cheaper model may suffice. Continuing.", file=sys.stderr)


# Equal first choices alongside the primary, restricted to eligible slots.
PEERS = {
    "mech": {"gpt-6-luna", "claude-haiku-5-5"},
    "code-low": {"gpt-6-luna", "claude-haiku-5-5"},
    "code": {"gpt-6-luna", "claude-sonnet", "grok-4.7"},
    "ops": {"gpt-6-luna", "grok-4.7"},
    "ui": {"grok-4.7"},
    "art": {"gemini-helium"},
    "design": CLAUDE_OPUS | {"gpt-6.3-astra"},
    "arch": CLAUDE_OPUS | {"gpt-6.3-astra"},
    "secure": CLAUDE_OPUS,
}


def recommended(it, role, mid):
    if it.get("override"):
        return role == "override"
    if it["tier"] == "high" and it["profile"] in {"ui", "art"}:
        return mid in CLAUDE_OPUS | {"gpt-6.3-astra"}
    return role == "primary" or mid in PEERS.get(it["profile"], ())


def fit(it, slot):
    role, model, effort = slot
    mid = model["id"]
    return (not recommended(it, role, mid), excess_cost(it, mid, effort))


def fresh_model_allowed(it, model_id):
    if rating_wave(it) and model_id != "gpt-6.3-astra":
        return False
    if model_id in RETIRED_MODELS:
        return False
    # Claude Haiku is an economical model for LOW work only.
    if model_id in CLAUDE_HAIKU and it["tier"] != "low":
        return False
    if model_id == "glm-5.3" and set(effective_needs(it)) & GLM_FORBIDDEN_NEEDS:
        return False
    # Keep bounded fact gathering separate from HIGH work.
    if it["tier"] == "high" and model_id in {"gemini-helium", "gpt-6-luna"}:
        return False
    return True


def fresh_model_slots(it, *, for_agent=False):
    slots = []
    candidates = model_slots(it)
    if (it["tier"] in {"low", "med"} and it["profile"] in ASTRA_MED.keys() | {"art", "verify"}
            and not place_rating(it) and not rating_wave(it)):
        listed = {model["id"] for _, model, _ in candidates}
        for mid in ("claude-opus-5-6", "claude-opus-5-5", "gpt-6.3-astra"):
            if mid in (models or {}) and mid not in listed and "medium" in models[mid]["efforts"]:
                candidates.append(("premium", models[mid], "medium"))
    for role, model, effort in candidates:
        mid = model["id"]
        if not fresh_model_allowed(it, mid):
            continue
        # Keep specialist escalation slots protected. Ordinary work may use
        # a capable fallback after the preferred options are exhausted.
        if role == "fallback":
            if place_rating(it) or it["profile"] in {"secure", "secure-pinned"}:
                continue
            if mid not in CLAUDE_OPUS | {"claude-sonnet", "gpt-6.3-astra"}:
                continue
            if it.get("override") and (mid not in CLAUDE_OPUS or mid == it["override"][0]["id"]):
                continue
        if mid in CLAUDE_OPUS and not effort_at_least(effort, "medium"):
            effort = "medium"
        if mid == "grok-4.7" and it["tier"] == "high" and not effort_at_least(effort, "high"):
            effort = "high"
        slots.append((role, model, effort))
    # The same UI and art profiles serve bounded MED implementation and
    # HIGH art direction. Preserve explicit overrides and stable table order.
    if it["tier"] == "high" and it["profile"] in {"ui", "art", "design"}:
        slots.sort(key=lambda slot: slot[0] != "override" and slot[1]["id"] not in CLAUDE_OPUS)

    def preference(slot):
        role, model, floor = slot
        actual = fixed_effort_for(model["id"], it, floor) if for_agent else None
        rank = fit(it, (role, model, actual or floor)) if for_agent else ()
        # Luna has lower input and output prices than GLM on the shared Go route.
        prefer_luna = for_agent and model["id"] == "glm-5.3" and "gpt-6-luna" in (agent_models or {})
        return (rank, role != "override" and excess_cost(it, model["id"], actual or floor),
                role == "fallback", prefer_luna)

    return sorted(slots, key=preference)


def effective_needs(it):
    p = (profiles or {}).get(it["profile"])
    return sorted(set(it["needs"]) | (p["requires"] if p else set()) |
                  ({"web-research", "vision"} if place_rating(it) else set()) |
                  ({"web-research"} if rating_wave(it) else set()))

def parse_run(it):
    it["profile"], it["needs"], it["model"], it["why"], it["run_errors"] = "", [], "", "", []
    it["override"] = None
    if not it["run_lines"]:
        if rating_wave(it):
            it["run_errors"].append("rating follow-up requires its approved Run: profile")
        if place_rating_lane(it):
            it["run_errors"].append("editorial place rating requires place-rating profile")
        return
    if len(it["run_lines"]) > 1:
        it["run_errors"].append("more than one Run: line")
    parts = [p.strip() for p in it["run_lines"][0].split("·")]
    it["profile"] = parts[0].lower()
    if place_rating_lane(it) and it["profile"] != "place-rating":
        it["run_errors"].append("editorial place rating requires place-rating profile")
    if rating_wave(it):
        expected_profile = "source-research" if it["id"] == "TV-1286" else "place-rating"
        expected_tier = "high" if it["id"] in {"TV-1285", "TV-1287"} else "med"
        if it["profile"] != expected_profile or it["tier"] != expected_tier:
            it["run_errors"].append("rating follow-up requires its approved profile and tier")
    if it["profile"] == "place-rating" and it["tier"] == "low":
        it["run_errors"].append("place-rating requires MED or HIGH tier")
    if it["profile"] == "secure-pinned" and it["tier"] != "med":
        it["run_errors"].append("secure-pinned requires MED tier")
    if it["profile"] == "secure" and it["tier"] == "low":
        it["run_errors"].append("secure requires MED or HIGH tier; do not lower security model to fit LOW")
    if not re.fullmatch(r"[a-z][a-z0-9-]*", it["profile"]):
        it["run_errors"].append("Run: must start with a profile name")
    elif profiles is not None and it["profile"] not in profiles:
        it["run_errors"].append(f"unknown run profile {it['profile']}")
    seen = set()
    for part in parts[1:]:
        key, _, value = part.partition(":")
        key, value = key.strip().lower(), value.strip()
        if key in seen:
            it["run_errors"].append(f"duplicate Run: clause {key or part}")
            continue
        seen.add(key)
        if key == "needs":
            names = [n.strip().lower() for n in value.split(",")]
            if names == ["none"]:
                names = []
            elif not all(names) or len(names) != len(set(names)):
                it["run_errors"].append("Needs: specify each capability once, or none")
                continue
            unknown = [n for n in names if n not in NEEDS]
            if unknown:
                it["run_errors"].append("unknown need " + ",".join(unknown))
            it["needs"] = [n for n in names if n in NEEDS]
        elif key == "model":
            name, _, effort = value.rpartition(" ")
            it["model"] = value
            if not name or effort.lower() not in EFFORTS:
                it["run_errors"].append("Model: needs '<name> <effort>'")
            elif models is not None:
                model = models.get(name.lower())
                if model is None:
                    it["run_errors"].append(f"Model: {name} is not in the model guide")
                elif effort.lower() not in model["efforts"]:
                    it["run_errors"].append(f"Model: {model['name']} does not support effort {effort}")
                else:
                    it["override"] = (model, effort.lower())
        elif key == "why":
            it["why"] = value
        else:
            it["run_errors"].append(f"unknown Run: clause {key or part}")
    if rating_wave(it) and it["override"] and not rating_wave_run(it["override"][0]["id"], it["override"][1]):
        it["run_errors"].append("rating follow-up requires GPT-6.3 Astra Medium")
    if place_rating(it) and it["override"]:
        model_id, effort = it["override"][0]["id"], it["override"][1]
        astra_medium = astra_rating_medium(it, model_id, effort)
        if model_id not in PLACE_RATING_MODELS or (effort not in ("high", "xhigh", "max") and not astra_medium):
            it["run_errors"].append("place-rating override requires an approved strong model at its rating floor")
    if it["override"] and it["profile"] in {"secure", "secure-pinned"}:
        # A per-ticket preference may strengthen an approved security slot, never
        # bypass the model or effort floor of this risk profile.
        model, effort = it["override"]
        if not any(m["id"] == model["id"] and effort_at_least(effort, floor)
                   for _, m, floor in (profiles or {}).get(it["profile"], {}).get("slots", [])):
            it["run_errors"].append("security override requires an approved model at its profile effort floor")
    if it["override"] and not fresh_model_allowed(it, it["override"][0]["id"]):
        it["run_errors"].append("Model: override is forbidden for this tier or effective Needs")
    if not it["why"]:
        it["run_errors"].append("Run: needs a Why: clause")
    # Every recommended model must be able to do the work: a text-only model never gets vision work.
    for need in sorted(set(effective_needs(it)) & set(MODEL_NEEDS)):
        for role, model, _ in model_slots(it):
            if not model.get(need):
                it["run_errors"].append(f"needs {need}, but {role} {model['name']} lacks it")

for it in items:
    parse_run(it)

def parse_caps(raw):
    # Unset means no filtering. A declaration that is present must be exact; never guess what it meant.
    if raw is None:
        return None
    if raw.strip().lower() in ("", "none"):
        return set()
    names = [c.strip().lower() for c in raw.split(",")]
    bad = [n or "(empty)" for n in names if n not in NEEDS]
    if bad or len(set(names)) != len(names):
        problem = f"unknown {', '.join(bad)}" if bad else "duplicate entries"
        sys.stderr.write(f"Invalid TRIPVENTORY_CAPS ({problem}); use none or a comma list of {', '.join(NEEDS)}.\n")
        sys.exit(2)
    result = set(names)
    if "web-research" in result:
        result.add("web")
    return result

agent_caps = parse_caps(os.environ.get("TRIPVENTORY_CAPS"))
def parse_models(raw):
    # The models this agent can launch, as Claim IDs. Unset means no filtering.
    if raw is None:
        return None
    labels = [claim_label("model", m.strip()) if m.strip() else None for m in raw.split(",")]
    found = [(models or {}).get(label) if label else None for label in labels]
    if not labels or any(m is None or m["id"] != label for m, label in zip(found, labels)) or len(set(labels)) != len(labels):
        sys.stderr.write("Invalid TRIPVENTORY_MODELS; use a comma list of distinct Claim IDs from docs/agent/MODEL_GUIDE.md.\n")
        sys.exit(2)
    for need in sorted((agent_caps or set()) & set(MODEL_NEEDS)):
        if not any(m.get(need) for m in found):
            sys.stderr.write(f"Invalid TRIPVENTORY_CAPS: no model in TRIPVENTORY_MODELS can provide {need}.\n")
            sys.exit(2)
    return {m["id"]: m for m in found}

agent_models = parse_models(os.environ.get("TRIPVENTORY_MODELS"))
# A per-invocation exclusion can only reduce the authorized pool. Do not
# mutate route declarations or treat an exhausted pool as unfiltered.
unavailable = set()
if "TRIPVENTORY_UNAVAILABLE_MODELS" in os.environ:
    for label in os.environ["TRIPVENTORY_UNAVAILABLE_MODELS"].split(","):
        mid = claim_label("model", label.strip())
        if mid not in (models or {}):
            print("Invalid TRIPVENTORY_UNAVAILABLE_MODELS entry.", file=sys.stderr)
            sys.exit(2)
        unavailable.add(mid)

# Only an explicitly verified mapping may associate a client quota with
# executors. A quota observation can remove options, never authorize new ones.
codex_pool = os.environ.get("TRIPVENTORY_CODEX_POOL")
if codex_pool is not None:
    pool_ids = {claim_label("model", label.strip()) for label in codex_pool.split(",")}
    if not all(mid in (models or {}) and mid.startswith("gpt-") for mid in pool_ids):
        print("Invalid TRIPVENTORY_CODEX_POOL.", file=sys.stderr)
        sys.exit(2)
    operation = sys.argv[1] if len(sys.argv) > 1 else ""
    if (operation in {"--next", "--run-model", "--claim-metadata", "--wave"}
            or (operation == "--claimable" and len(sys.argv) == 3)):
        probe = os.path.join(os.environ["TRIPVENTORY_BACKLOG_SCRIPT_ROOT"], "scripts/next-quota.py")
        try:
            quota = subprocess.run([sys.executable, "-I", probe], capture_output=True, text=True,
                                   timeout=12, check=True).stdout.strip()
        except (OSError, subprocess.SubprocessError):
            quota = "unknown"
        if quota == "exhausted":
            unavailable.update(pool_ids)
            print("Codex pool exhausted. Excluding its declared executors.", file=sys.stderr)
        elif quota != "remaining":
            print("Codex quota unknown. Verify availability in the native client.", file=sys.stderr)

def configured_model(key):
    raw = os.environ.get(key)
    return None if raw is None else claim_label("model", raw) or ""

route_base = configured_model("TRIPVENTORY_ROUTE_BASE_MODEL")
route_visual = configured_model("TRIPVENTORY_ROUTE_VISUAL_MODEL")
route_light = configured_model("TRIPVENTORY_ROUTE_LIGHT_MODEL")
route_research = configured_model("TRIPVENTORY_ROUTE_RESEARCH_MODEL")
raw_base_caps = os.environ.get("TRIPVENTORY_ROUTE_BASE_CAPS")
route_enabled = any(v is not None for v in (route_base, route_visual, route_light, route_research, raw_base_caps))
base_caps = parse_caps(raw_base_caps) if route_enabled else agent_caps
visual_caps = {"vision", "render", "web"}
research_caps = visual_caps | {"web-research"}
route_ids = {r for r in (route_base, route_visual, route_light, route_research) if r is not None}
if route_enabled and (
        not route_base or not route_visual or not agent_models or set(agent_models) != route_ids or
        base_caps is None or agent_caps is None or
        (route_base == route_visual and "web-research" in base_caps) or
        not agent_models[route_visual].get("vision") or
        (route_light is not None and (route_light != "gemini-helium" or
                                      not agent_models[route_light].get("vision"))) or
        (route_research is not None and (route_research not in {"gemini-helium", "gemini-4-neon"} or
                                        not agent_models[route_research].get("vision"))) or
        not (base_caps | (research_caps if route_research else visual_caps)) <= agent_caps or
        ("vision" in base_caps and not agent_models[route_base].get("vision"))):
    sys.stderr.write("Invalid local model routing configuration.\n")
    sys.exit(2)

def slot_caps(model, route):
    caps = research_caps if route == "research" else visual_caps if route == "visual" else base_caps
    # HIGH uses one actual model; preserve its explicitly declared extra capabilities.
    return caps | base_caps if model == route_base == route_visual else caps


native_exa_route = (local_model_policy == "astra"
                    and os.environ.get("TRIPVENTORY_NATIVE_EXA_ROUTE") == "oauth")


def routed_slot(it):
    """Return (model ID, capability route), even when one model serves multiple routes."""
    if not route_enabled:
        return None, "research" if native_exa_route and "web-research" in effective_needs(it) else "base"
    needs = set(effective_needs(it))
    eligible = {model["id"] for _, model, _ in fresh_model_slots(it)} - unavailable
    # Respect an eligible, actually launchable ticket override first. Reuse the
    # same route/capability checks for text, known URLs and discovery; no queries
    # or additional model call are needed to select the model.
    if it.get("override"):
        chosen = it["override"][0]["id"]
        preferred = None
        if chosen in eligible and chosen in agent_models:
            if "web-research" in needs and route_research and (
                    chosen == route_research or chosen == route_visual == "gemini-4-neon"):
                preferred = (chosen, "research")
            elif chosen == route_base:
                preferred = (chosen, "visual" if route_base == route_visual else "base")
            elif chosen in {route_visual, route_light}:
                preferred = (chosen, "visual")
        if preferred and needs <= slot_caps(*preferred):
            return preferred
    if "web-research" in needs:
        if route_research:
            # Rating and security judgement are not bulk fact collection.
            if (place_rating(it) or it["profile"] in {"secure", "secure-pinned", "art", "design", "ui", "review"}
                    or it["tier"] == "high"):
                if route_visual == "gemini-4-neon" and route_visual in eligible:
                    return route_visual, "research"
            elif route_research in eligible:
                return route_research, "research"
            if route_visual == "gemini-4-neon" and route_visual in eligible:
                return route_visual, "research"
        return route_base, "base"
    if "web" in needs:
        if it["tier"] == "high" or it["profile"] in {"secure", "secure-pinned", "place-rating"}:
            return route_visual, "visual"
        if it["profile"] in {"art", "design", "ui", "review"} and route_visual == "gemini-4-neon" and route_visual in eligible:
            return route_visual, "visual"
        light = route_light or route_visual
        return light if light in eligible else route_visual, "visual"
    if "vision" in needs or ("render" in needs and "render" not in base_caps):
        light = route_light or route_visual
        if it["profile"] == "ui-lite" or "vision" not in needs:
            if light in eligible:
                return light, "visual"
        return route_visual, "visual"
    if (it["tier"] == "med" and it["profile"] in {"secure", "secure-pinned"}
            and route_visual == "gemini-4-neon" and route_visual in eligible):
        return route_visual, "visual"
    return route_base, "visual" if route_base == route_visual else "base"

def routed_model(it):
    return routed_slot(it)[0]

def caps_for(it):
    if not route_enabled:
        return agent_caps
    return slot_caps(*routed_slot(it))

# Native Bash effort is specific to the active Claude executor. A pooled
# launch declaration must never override that executor's actual setting.
native_effort = os.environ.get("CLAUDE_EFFORT") if os.environ.get("CLAUDECODE") == "1" else None
if native_effort not in {"low", "medium", "high", "xhigh", "max"}:
    native_effort = None
current_model = configured_model("TRIPVENTORY_CLAIM_MODEL")
if len(agent_models or {}) == 1:
    current_model = next(iter(agent_models))
elif not current_model and native_effort:
    candidates = [mid for mid in agent_models or {} if mid.startswith("claude-")]
    if len(candidates) == 1:
        current_model = candidates[0]
native_model = current_model if native_effort and (current_model or "").startswith("claude-") else None
client = claim_label("agent", os.environ.get("TRIPVENTORY_CLAIM_AGENT", ""))
default_control = "unknown"
if client == "grok-build":
    default_control = "fixed"
elif native_model or current_model in CLAUDE_OPUS:
    default_control = "adjustable"
effort_control = os.environ.get("TRIPVENTORY_EFFORT_CONTROL", default_control)
if effort_control not in {"fixed", "adjustable", "unknown"}:
    print("Invalid TRIPVENTORY_EFFORT_CONTROL.", file=sys.stderr)
    sys.exit(2)

raw_fixed_effort = os.environ.get("TRIPVENTORY_FIXED_EFFORT")
fixed_effort_model = configured_model("TRIPVENTORY_FIXED_EFFORT_MODEL")
if native_model and len(agent_models or {}) == 1 and native_model in agent_models:
    raw_fixed_effort = native_effort
fixed_effort = claim_label("reasoning_effort", raw_fixed_effort) if raw_fixed_effort is not None else None
if raw_fixed_effort is not None and (not agent_models or
        not any(fixed_effort in m["efforts"] for m in agent_models.values())):
    sys.stderr.write("Invalid TRIPVENTORY_FIXED_EFFORT; declare a supported actual effort and model.\n")
    sys.exit(2)
if fixed_effort_model is not None and (fixed_effort is None or not agent_models or
        fixed_effort_model not in agent_models or fixed_effort not in agent_models[fixed_effort_model]["efforts"]):
    sys.stderr.write("Invalid TRIPVENTORY_FIXED_EFFORT_MODEL; declare an applicable model and effort.\n")
    sys.exit(2)

def local_policy_slot_ok(it, model_id, effort):
    if rating_wave(it):
        return rating_wave_run(model_id, effort)
    if local_model_policy != "astra":
        return True
    expected = {"low": "gemini-helium", "med": "gpt-6.3-astra", "high": "gpt-6-astra"}
    allowed = {"low": {"medium", "high"}, "med": {"low", "medium"}, "high": {"high"}}
    return model_id == expected.get(it["tier"]) and effort in allowed.get(it["tier"], set())


def fixed_effort_for(model_id, it, floor):
    if native_model and model_id == native_model:
        return native_effort
    # The fixed tier effort (HIGH Neon or GLM) wins. It must still satisfy
    # the normalized ticket floor. Helium development is High by default
    # on every route; a stronger explicit recommendation remains binding.
    if local_model_policy == "astra" and it["tier"] == "high" and model_id == "gpt-6-astra":
        return "high"
    if fixed_effort is not None and (fixed_effort_model is None or fixed_effort_model == model_id):
        return fixed_effort
    if route_enabled and model_id == "gemini-helium":
        return helium_effort_floor(it, model_id, floor)
    return None

def caps_ok(it):
    needs = set(effective_needs(it))
    if local_model_policy == "astra" and it["tier"] != "low" and "web-research" in needs and not native_exa_route:
        return False
    available = caps_for(it)
    if "web-research" in needs and not available:
        return False
    return available is None or needs <= available

def agent_slot(it):
    # The first recommendation the agent can launch: override, then primary, then economical.
    # Check each executor separately even if the client exposes pooled capabilities.
    for role, model, effort in fresh_model_slots(it, for_agent=True):
        if model["id"] in unavailable:
            continue
        if any(not model.get(need) for need in set(effective_needs(it)) & set(MODEL_NEEDS)):
            continue
        if (agent_models and model["id"] in agent_models
                and (not route_enabled or model["id"] == routed_model(it))):
            chosen_effort = fixed_effort_for(model["id"], it, effort)
            if not local_policy_slot_ok(it, model["id"], chosen_effort or effort):
                continue
            if chosen_effort is not None:
                if chosen_effort not in model["efforts"] or not effort_at_least(chosen_effort, effort):
                    continue
                effort = chosen_effort
            if role == "economical" and excess_cost(it, model["id"], effort):
                role = "premium"
            return role, model, effort
    return None

def effort_request(it, mid, actual, floor):
    title = models[mid]["name"]
    if effort_control != "adjustable":
        return (f"EFFORT_{effort_control.upper()} {it['id']} {mid} {actual} -> {floor}. "
                "Check available controls and select another eligible executor or compatible task.")
    return (f"EFFORT_REQUIRED {it['id']} {mid} {actual} -> {floor}. "
            f"Please switch {title} from {actual} to {floor} in the native picker, "
            f"then reply 'continue' in this chat to resume {it['id']}. "
            "Recheck the live effort and ticket availability before claiming.")


def effort_hint(it):
    # A suggestion never grants a slot. Only offer it to a single direct
    # executor when effort is the remaining mismatch, never a pinned route.
    remaining = set(agent_models or {}) - unavailable
    if (effort_control == "fixed" or len(remaining) != 1
            or route_enabled or local_model_policy or rating_wave(it) or not profile_ok(it)):
        return None
    mid = next(iter(remaining))
    if not set(effective_needs(it)) <= (agent_caps or set()):
        return None
    floors = [floor for _, model, floor in fresh_model_slots(it)
              if model["id"] == mid and floor in EFFORT_RANK
              and all(model.get(need) for need in set(effective_needs(it)) & set(MODEL_NEEDS))]
    if floors:
        floor = min(floors, key=EFFORT_RANK.get)
        actual = fixed_effort_for(mid, it, floor)
        if actual in EFFORT_RANK and not effort_at_least(actual, floor):
            return effort_request(it, mid, actual, floor)
    return None


def model_ok(it):
    if rating_wave(it):
        return agent_slot(it) is not None
    return agent_models is None or agent_slot(it) is not None

def native_exa_proof_ok(it, model, effort):
    # The trusted launcher writes this only after a successful exact-model
    # search→fetch trace (or its bounded cache). A capability declaration
    # alone is never permission to consume a new claim.
    import runpy
    from pathlib import Path
    raw = os.environ.get("TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE")
    if not native_exa_route or not raw:
        return False
    try:
        # Use the same bounded schema validator as the positive cache, loaded
        # only for this native path from the invoking script's repository.
        root = Path(os.environ["TRIPVENTORY_BACKLOG_SCRIPT_ROOT"])
        verifier = runpy.run_path(str(root / "scripts/research-preflight.py"))
        payload = verifier["private_json"](Path(raw))
        revision = os.environ.get("TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION", "")
        if (not isinstance(payload, dict) or set(payload) != {"runtime", "ticket", "model", "effort", "revision", "evidence"}
                or not re.fullmatch(r"[a-f0-9]{40}", revision)
                or payload["revision"] != revision or payload["runtime"] != "codex-exa-oauth"
                or payload["ticket"] != it["id"] or payload["model"] != model
                or payload["effort"] != effort):
            return False
        evidence = payload["evidence"]
        airport_work = bool(re.search(r"\bairport(s)?\b", it["title"], re.I)) or any("airport" in lane for lane in it["lanes"])
        sample = None
        bounds = verifier["COORDINATE_SHARDS"].get(it["id"])
        if bounds:
            # The launcher validated the sampled unresolved subjects before
            # claim. On resume those subjects may now be verified, so retain
            # range/uniqueness checks rather than recomputing a changed sample.
            sample = {e["place_slug"] for e in evidence if isinstance(e, dict)
                      and isinstance(e.get("place_slug"), str)
                      and re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", e["place_slug"])
                      and bounds[0] <= e["place_slug"][0] <= bounds[1]}
        else:
            batch = verifier["attraction_batch"](it["lanes"], ticket=it["id"])
            sample = verifier["attraction_sample"](batch, root)
        return verifier["valid_cached_evidence"](evidence, distinct_hosts=airport_work,
              sample=sample, max_age_days=None)
    except (OSError, ValueError, TypeError, KeyError, AttributeError, ImportError):
        return False


def claim_gate(it, claim_model, claim_effort):
    """Why this run may not claim a profiled ticket, or None. Legacy tickets without Run: keep explicit claims."""
    if native_effort and claim_model.startswith("claude-") and claim_effort != native_effort:
        hint = effort_hint(it) if native_model == claim_model else None
        return "declared effort differs from live CLAUDE_EFFORT. " + (hint or "Refresh the executor before claim")
    if claim_model in unavailable:
        return "model unavailable in this session"
    if rating_wave(it):
        if not rating_wave_run(claim_model, claim_effort):
            return "owner-approved rating follow-up requires exactly GPT-6.3 Astra Medium"
        if not profile_ok(it):
            return "invalid or unavailable rating follow-up Run: profile"
    if (local_model_policy == "astra" and it["tier"] != "low"
            and "web-research" in effective_needs(it)
            and not native_exa_proof_ok(it, claim_model, claim_effort)):
        return "native Astra web-research requires exact OAuth Exa preclaim evidence"
    if not local_policy_slot_ok(it, claim_model, claim_effort):
        return "model/effort is outside the owner-local Astra policy; preserve security and rating floors"
    if not fresh_model_allowed(it, claim_model):
        return f"{claim_model} is forbidden for this tier or effective Needs (vision/web/web-research)"
    if place_rating(it) and claim_model not in PLACE_RATING_MODELS:
        return "editorial place ratings require an approved strong model; GLM and non-allowlisted models are forbidden"
    if not it["run_lines"]:
        if claim_model == "gemini-helium" and not effort_at_least(claim_effort, "high"):
            return "Helium development claims require at least high effort"
        if place_rating_lane(it):
            return "editorial place rating requires place-rating profile"
        if it["tier"] == "low" and claim_effort not in (models or {}).get(claim_model, {}).get("efforts", ()):
            return "explicit LOW claims require a known model and supported effort"
        return None
    if not profile_ok(it):
        return "invalid or unavailable Run: profile"
    needs = set(effective_needs(it))
    # A declaration that is missing is refused, never assumed: unset is not "can do everything".
    available = caps_for(it)
    if route_enabled and claim_model != routed_model(it):
        return "claim model does not match the ticket's local capability route"
    if needs and available is None:
        return f"needs {', '.join(sorted(needs))}; declare TRIPVENTORY_CAPS"
    if not needs <= (available or set()):
        return f"needs {', '.join(sorted(needs - (available or set())))} that TRIPVENTORY_CAPS does not declare"
    model = (models or {}).get(claim_model) if claim_model != "unknown" else None
    if model is None or model["id"] != claim_model:
        return "declare TRIPVENTORY_CLAIM_MODEL as a Claim ID the ticket recommends"
    for need in sorted(needs & set(MODEL_NEEDS)):
        if not model.get(need):
            return f"{model['name']} lacks {need}; generating screenshots is not inspecting them"
    slots = [(m, e) for role, m, e in fresh_model_slots(it) if m["id"] == claim_model]
    if not slots:
        listed = ", ".join(f"{m['id']} {e}" for role, m, e in fresh_model_slots(it))
        return f"{claim_model} is not recommended for a fresh claim (use {listed})"
    if claim_effort == "unknown" or claim_effort not in model["efforts"]:
        return f"declare TRIPVENTORY_CLAIM_REASONING_EFFORT as an effort {model['name']} supports"
    slot_floor = min((e for _, e in slots), key=lambda e: EFFORT_RANK.get(e, 0))
    required_effort = fixed_effort_for(claim_model, it, slot_floor)
    if required_effort is not None and claim_effort != required_effort:
        return "claim effort differs from TRIPVENTORY_FIXED_EFFORT"
    if not any(effort_at_least(claim_effort, e) for _, e in slots):
        problem = f"effort {claim_effort} is below the recommended {slot_floor}"
        if not route_enabled and not local_model_policy and "fixed" not in (claim_effort, slot_floor):
            problem += ". " + effort_request(it, claim_model, claim_effort, slot_floor)
        return problem
    return None

def profile_ok(it):
    return (profiles is not None and bool(it["profile"]) and not it["run_errors"]
            and (it["tier"] != "low" or bool(fresh_model_slots(it))))

def require_profile_guide():
    if profiles is None and any(it["run_lines"] for it in items):
        sys.stderr.write("Invalid or missing execution profile table (MODEL_GUIDE_FILE); dispatch blocked.\n")
        sys.exit(2)

def run_summary(it):
    if not it["run_lines"]:
        return "run:none"
    if not profile_ok(it):
        return "run:invalid"
    needs = effective_needs(it)
    return f"run:{it['profile']}" + (f"({'+'.join(needs)})" if needs else "")

def run_expansion(it):
    if not it["profile"]:
        return "*(Run: none declared; automatic dispatch skips this ticket. See docs/agent/MODEL_GUIDE.md.)*"
    if rating_wave(it):
        text = f"*(Run: {it['profile']} → GPT-6.3 Astra · medium; owner-approved exact slot, no fallback"
    else:
        # Report the same ordered options used by --run-model on every tier.
        slots = fresh_model_slots(it)
        allowed = [f"{m['name']} · {effort}" for _, m, effort in slots if m["id"] not in unavailable]
        text = f"*(Run: {it['profile']} → " + ("; ".join(allowed) or "no eligible model under the active policy")
        for role, m, effort in model_slots(it):
            if (role == "fallback" and (role, m, effort) not in slots
                    and fresh_model_allowed(it, m["id"]) and m["id"] not in unavailable):
                text += f"; stronger fallback after claim only: {m['name']} · {effort}"
    text += f"; needs: {', '.join(effective_needs(it)) or 'none'}"
    if agent_models:
        slot = agent_slot(it)
        text += f"; this agent runs: {slot[1]['name']} · {slot[2]} ({slot[0]})" if slot else \
            "; this agent: none of its models is recommended"
    return text + ")*"

STATUS_OPEN_SECTION = re.compile(r"^##\s+(Open|Blockers|Not entered|Missing)\b", re.IGNORECASE)
# Status declarations are checked; a prose mention of PENDING is not itself a declaration.
STATUS_PENDING = re.compile(r"^\s*(?:[-*+]\s+|\*\*Status:\*\*\s*)?PENDING\b")
STATUS_EXTERNAL = re.compile(
    r"\b(?:OD|TV)-\d+\b|\bhttps?://[^\s]+|"
    r"\b(?:needs|host|credential|owner decision|capability)\s*:\s*([^\s),;]+)",
    re.IGNORECASE,
)

def names_external_dependency(line, ticket_id):
    # This is a syntax check, not validation of the existence or availability of a link.
    # A markdown link counts as its target: [label](url) -> url.
    line = re.sub(r"\[[^\]]*\]\(\s*(\S+?)(?:\s+\"[^\"]*\")?\s*\)", r"\1", line)
    # This repository's status document for the ticket, or its anchor in NEXT_BACKLOG.md. Leading zeros in the number are the same ticket.
    prefix, number = ticket_id.split("-", 1)
    ticket = rf"{re.escape(prefix)}-0*{re.escape(number)}"
    own_url = re.compile(
        rf"^https?://(?:www\.)?github\.com/mkordas/tripventory/(?:blob|tree)/\S+?"
        rf"(?:/docs/implementation/status/{ticket}\.md|/docs/implementation/NEXT_BACKLOG\.md#{ticket})(?:[?#]\S*)?$",
        re.IGNORECASE,
    )
    for match in STATUS_EXTERNAL.finditer(line):
        # Markup around the value (autolink brackets, emphasis, code spans) is not part of the reference.
        value = (match.group(1) or match.group()).strip("<>*_`()[]")
        # Compare the bare identifier: markup, trailing punctuation, a .md suffix and leading zeros are not part of it.
        bare = re.sub(r"[^A-Za-z0-9-]", "", re.sub(r"\.md$", "", value, flags=re.IGNORECASE)).strip("-")
        if not bare:
            continue
        if re.sub(r"-0+(?=\d)", "-", bare.upper()) == ticket_id:
            continue
        if value.lower().startswith(("https://", "http://")) and own_url.search(value.rstrip(")]`*_.,;:'\">")):
            continue
        return True
    return False


def status_problems(text, ticket_id):
    """Completion rules for a ticket status document (AGENTS.md, "Completion and verification")."""
    status = re.search(r"^\*\*Status:\*\*[ \t]*(\S+)", text, re.M)
    if not status:
        return ["missing **Status:** line"]
    problems = []
    if status.group(1).upper().startswith("IMPLEMENTED"):
        sections, heading, body = [], None, []
        for line in text.splitlines():
            if line.startswith("## "):
                if heading is not None:
                    sections.append((heading, body))
                heading, body = line, []
            elif heading is not None:
                body.append(line)
        if heading is not None:
            sections.append((heading, body))
        for heading, body in sections:
            if STATUS_OPEN_SECTION.match(heading) and any(line.strip() for line in body):
                problems.append(f"IMPLEMENTED but '{heading[3:]}' lists open items")
    for number, line in enumerate(text.splitlines(), start=1):
        if not STATUS_PENDING.match(line):
            continue
        if not names_external_dependency(line, ticket_id):
            problems.append(f"line {number}: PENDING without a named external dependency")
    return problems

# A status override returning a ticket to the queue needs a reviewed gap.
# Ordinary backlog-only PLANNED tickets have never been claimed.
remaining_acceptance = {}
verification_only = set()
def status_from_file(tid):
    p = os.path.join(status_dir, f"{tid}.md")
    if not os.path.isfile(p):
        return None
    with open(p, encoding="utf-8") as f:
        text = f.read()
    statuses = re.findall(r"^\*\*Status:\*\*[ \t]*([^\n]+)", text, re.M)
    if len(statuses) != 1:
        return "INVALID"
    head = statuses[0].split("(", 1)[0].strip()
    if head == "PLANNED":
        gaps = re.findall(r"^\*\*Remaining acceptance:\*\* #([1-9][0-9]*) @ ([0-9a-f]{40}) — (\S[^\n]*)$", text, re.M)
        if len(gaps) == 1:
            remaining_acceptance[tid] = gaps[0]
            if "**Dispatch:** Verification only" in text.splitlines():
                verification_only.add(tid)
    return head or "INVALID"

unreviewed = set()
for it in items:
    override = status_from_file(it["id"])
    if override:
        it["status"] = override
        it["status_override"] = override
        if override == "PLANNED" and it["id"] not in remaining_acceptance:
            unreviewed.add(it["id"])

by_id = {it["id"]: it for it in items}
focus_lines = [line for line in lines if line.lstrip().startswith("<!-- active-sprint-next:")]
sprint_focus = set()
# Several markers form one union so independent planning changes do not collide on one line.
focus_ids = []
for focus_line in focus_lines:
    match = re.fullmatch(r"<!-- active-sprint-next: (TV-\d+(?:, TV-\d+)*) -->", focus_line.strip())
    if not match:
        focus_ids = []
        break
    focus_ids.extend(match[1].split(", "))
sprint_focus = set(focus_ids)
if focus_lines and (not sprint_focus or len(focus_ids) != len(sprint_focus) or not sprint_focus <= by_id.keys()):
    sys.stderr.write("Invalid active sprint ticket list. Fix NEXT_BACKLOG.md before dispatch.\n")
    sys.exit(2)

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
if cmd == "--claimable" and len(args) == 5:
    _, tid, number, branch, head = args
    rows = [line.split("\t", 6) for line in open_prs_text.splitlines()]
    if any(len(row) != 7 or not re.fullmatch(r"[1-9][0-9]*", row[0]) for row in rows):
        sys.stderr.write("Invalid open PR response; cannot verify the claim.\n")
        sys.exit(3)
    own = [row for row in rows if row[0] == number]
    if (len(own) != 1 or own[0][1:6] != [branch, head, "main", "true", "true"]
            or tid not in ticket_ids(own[0][6])):
        sys.stderr.write("Cannot verify the draft ticket, branch, or claim commit.\n")
        sys.exit(3)
    # Preserve the same ticket and lane arbitration as --claimable below.
    open_prs_text = "\n".join(f"#{row[0]} {row[6]} {row[1]}" for row in rows)
    args = args[:3]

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
merged_branches = set()
closed_branches = set()
closed_refs = {}
open_branch_names = {line.split()[-1] for line in open_prs_text.splitlines() if line.startswith("#")}

merged_lookup_deadline = time.monotonic() + 15
merged_lookup_unavailable = False

def closed_branch(line):
    """Identify exact terminal PRs; closed-unmerged may still have a writer."""
    global merged_lookup_unavailable
    if merged_lookup_unavailable or time.monotonic() >= merged_lookup_deadline:
        return False
    match = re.fullmatch(r"branch (tv-\d+-[^\s]+) ([0-9a-f]{40})", line)
    if not match or match[1] in open_branch_names:
        return None
    branch, sha = match.groups()
    try:
        import shutil
        command = ["gh", "api", "--paginate", "-X", "GET",
            "repos/mkordas/tripventory/pulls", "-f", "state=closed",
            "-f", f"head=mkordas:{branch}", "-F", "per_page=100",
            "--jq", '.[] | select(.state == "closed") | '
            '[.base.ref, .head.ref, .head.sha, .head.repo.full_name, .base.repo.full_name, (if .merged_at then "merged" else "closed" end)] | @tsv']
        if not shutil.which("gh"):
            command = [sys.executable, "-I", os.path.join(os.environ["TRIPVENTORY_BACKLOG_SCRIPT_ROOT"],
                                                          "scripts/next-github.py"), "closed", branch]
        result = subprocess.run(command,
            capture_output=True, text=True, timeout=max(0.1, merged_lookup_deadline - time.monotonic()), check=True)
        exact = []
        for row in result.stdout.splitlines():
            fields = row.split("\t")
            if fields[:5] == ["main", branch, sha, "mkordas/tripventory", "mkordas/tripventory"] and len(fields) == 6 and fields[5] in {"merged", "closed"}:
                exact.append(fields[5])
        return exact[0] if len(exact) == 1 else None
    except (OSError, ValueError, subprocess.SubprocessError):
        merged_lookup_unavailable = True
        return False

pr_claims = set()
untracked_prs = []
for line in open_prs_text.splitlines():
    branch_ticket = re.match(r"^branch (tv-\d+)-", line)
    ids = {branch_ticket[1].upper()} if branch_ticket else ticket_ids(line)
    if line.startswith("#") and not ids & by_id.keys():
        untracked_prs.append(line.split(" ", 1)[0])
    for tid in ids & by_id.keys():
        # Only runnable/actively claimed tickets reserve a branch-only lane. An open PR still owns it.
        if line.startswith("branch ") and by_id[tid]["status"] not in ("PLANNED", "IN_PROGRESS"):
            stale_branches.add(tid)
            continue
        terminal = closed_branch(line) if line.startswith("branch ") else None
        if terminal == "merged":
            stale_branches.add(tid)
            # Merged does not imply completed. An explicitly reviewed resume
            # names the exact previous branch AND head, never an arbitrary merge.
            branch, sha = line.split()[1:]
            resume = f"- **Resume merged claim:** `{branch}` @ `{sha}`."
            if not (by_id[tid]["status"] == "PLANNED"
                    and by_id[tid].get("status_override") == "PLANNED"
                    and resume in by_id[tid]["lines"]):
                merged_branches.add(tid)
            continue
        if terminal == "closed":
            closed_branches.add(tid)
            closed_refs.setdefault(tid, set()).add(tuple(line.split()[1:]))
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

def ready_items(tier="", *, include_verification=False):
    tier = canonical_tier(tier)
    if tier and tier not in TIERS:
        sys.stderr.write(f"Unknown tier '{tier}' (use low, med or high)\n")
        sys.exit(2)
    out = []
    for it in items:
        if it["status"] != "PLANNED":
            continue
        if not include_verification and it["id"] in verification_only:
            continue
        if it["id"] in unreviewed or it["id"] in claimed_ids or it["id"] in merged_branches or it["id"] in closed_branches:
            continue
        if not all(is_implemented(d) for d in it["depends"]):
            continue
        if tier and it["tier"] != tier:
            continue
        out.append(it)
    return out

# Reverse adjacency + memoization keeps explanation and ranking bounded by the
# actual dependency graph rather than repeatedly scanning the full backlog.
from functools import lru_cache
dependents = {}
for item in items:
    if not is_implemented(item["id"]):
        for dep in item["depends"]:
            dependents.setdefault(dep, []).append(item["id"])

@lru_cache(None)
def descendants(tid):
    seen = set()
    todo = [tid]
    while todo:
        for child in dependents.get(todo.pop(), ()):
            if child not in seen:
                seen.add(child)
                todo.append(child)
    return seen

def priority_key(it):
    return (bool(sprint_focus and it["id"] not in sprint_focus), it["priority"], -len(descendants(it["id"])), items.index(it))

def dispatchable_items(tier="", *, check_model=True, check_caps=True):
    # Automatic selection needs a declared, valid execution profile and the agent's capabilities.
    return [it for it in ready_items(tier)
            if lanes_available(it["lanes"], busy_lanes)
            and profile_ok(it) and (not check_caps or caps_ok(it)) and (not check_model or model_ok(it))
            and it["id"] != os.environ.get("TRIPVENTORY_SKIP_LOCAL_TICKET")
            and it["id"] not in set(filter(None, os.environ.get("TRIPVENTORY_SKIP_LOCAL_TICKETS", "").split(",")))
            and not (os.environ.get("TRIPVENTORY_DEFER_RESEARCH") == "1"
                     and "web-research" in effective_needs(it))]

def report_fit(tier, runnable, selected=None):
    """Count distinct open tickets per recommendation, without assuming other quotas."""
    if not agent_models:
        return
    counts = {}
    alternatives = set()
    for it in dispatchable_items(tier, check_model=False, check_caps=False):
        for role, model, _ in fresh_model_slots(it):
            mid = model["id"]
            if not recommended(it, role, mid):
                continue
            counts.setdefault(mid, set()).add(it["id"])
            if it is selected:
                alternatives.add(mid)
    details = ", ".join(f"{mid}={len(ids)}" for mid, ids in
                        sorted(counts.items(), key=lambda pair: (-len(pair[1]), pair[0])))
    if selected:
        slot = agent_slot(selected)
        mid = slot[1]["id"]
        warn_cost(selected, mid, slot[2])
        if fit(selected, slot)[0]:
            print(f"FIT_WARNING {selected['id']} using {mid}. No runnable first choice left. "
                  f"Preferred: {', '.join(sorted(alternatives)) or 'none'}. Continuing.", file=sys.stderr)
    first = sum(not fit(it, agent_slot(it))[0] for it in runnable)
    print(f"RECOMMENDED {tier} runnable={len(runnable)} first={first} other={len(runnable)-first}. "
          f"Profile counts (before claim, shared tickets count for each model, "
          f"before capability/quota/effort checks): {details or 'none'}", file=sys.stderr)


def explain_tier(tier, output=sys.stderr, compact=False):
    """Explain the same selection snapshot without another GitHub query or a claim."""
    tier = canonical_tier(tier or "med")
    if tier not in TIERS:
        print(f"Unknown tier '{tier}' (use low, med or high)", file=output)
        sys.exit(2)
    pending = [it for it in items if it["tier"] == tier and not is_implemented(it["id"])]
    refs = {}
    for line in open_prs_text.splitlines():
        if line.startswith("#"):
            label = line.split(" ", 1)[0]
        elif line.startswith("branch "):
            label = "branch reservation"
        else:
            continue
        for tid in ticket_ids(line) & claimed_ids:
            refs.setdefault(tid, set()).add(label)

    def ticket_ref(tid):
        return tid + (" (" + ", ".join(sorted(refs[tid])) + ")" if tid in refs else "")

    def csv_names(values):
        return ", ".join(values) or "none"

    if compact:
        # Keep recovery details in --explain-tier. A reservation is not a model failure.
        pending = [it for it in pending if it["status"] == "PLANNED" and it["id"] not in claimed_ids]
    status_counts = {}
    for it in pending:
        status_counts[it["status"]] = status_counts.get(it["status"], 0) + 1
    label = "unclaimed planned" if compact else "unfinished"
    print(f"=== {tier.upper()} {label} tickets: {len(pending)} ===", file=output)
    print("Backlog states: " + (", ".join(f"{status}={count}" for status, count in sorted(status_counts.items())) or "none"), file=output)
    print("Declared local models: " + (csv_names(sorted(agent_models)) if agent_models is not None else "not declared"), file=output)
    print("Declared capabilities: " + (csv_names(sorted(agent_caps)) if agent_caps is not None else "not declared"), file=output)
    if route_enabled:
        print("Routes: " + ", ".join(
            f"{name}={model} [{csv_names(sorted(caps))}]"
            for name, model, caps in (
                ("base", route_base, base_caps), ("visual", route_visual, visual_caps),
                ("research", route_research, research_caps),
            ) if model
        ), file=output)
    if fixed_effort:
        print(f"Pinned effort: {fixed_effort_model or 'all declared models'} {fixed_effort}", file=output)
    print("Requirements below use the ticket's effective profile and override; only listed fresh slots may start a ticket.", file=output)
    reason_groups = {}
    dependency_blockers = {}
    for it in sorted(pending, key=lambda x: (x["status"] != "PLANNED", priority_key(x))):
        tid = it["id"]
        needs = effective_needs(it)
        available = caps_for(it)
        missing = sorted(set(needs) - (available or set()))
        reasons = []
        if it["status"] != "PLANNED":
            reasons.append(f"backlog state {it['status']} (not automatically selectable)")
        if tid in verification_only:
            reasons.append("verification only (see --verification)")
        if tid in unreviewed:
            reasons.append("review prior acceptance before dispatch; missing PR, head or remaining scope")
        if tid == os.environ.get("TRIPVENTORY_SKIP_LOCAL_TICKET") or tid in os.environ.get("TRIPVENTORY_SKIP_LOCAL_TICKETS", "").split(","):
            reasons.append("local owner lock unavailable in this invocation")
        if tid in claimed_ids:
            reasons.append("already claimed: " + ticket_ref(tid))
        if tid in merged_branches:
            reasons.append("merged branch; reconcile ticket status before redispatch")
        elif tid in closed_branches:
            reasons.append("closed PR at exact branch head; explicit recovery required before redispatch")
        elif it["status"] == "IN_PROGRESS" and tid not in claimed_ids:
            reasons.append("possible abandoned claim: no open PR or live branch; inspect before recovery")
        if os.environ.get("TRIPVENTORY_DEFER_RESEARCH") == "1" and "web-research" in needs:
            reasons.append("research deferred for this invocation after failed preflight")
        blocked = [dep for dep in it["depends"] if not is_implemented(dep)]
        if blocked:
            reasons.append("dependencies: " + ", ".join(
                f"{ticket_ref(dep)} [{by_id.get(dep, {}).get('status', 'not found')}]" for dep in blocked
            ))
        lane_holders = sorted(other for other in claimed_ids if other != tid
                              and not lanes_available(it["lanes"], by_id[other]["lanes"]))
        if lane_holders:
            reasons.append("write lane busy: " + ", ".join(ticket_ref(other) for other in lane_holders))
        # On idle runs, explain routing only for otherwise available work.
        if (not compact or not reasons) and not profile_ok(it):
            if it["tier"] == "low" and it["profile"] and not it["run_errors"] and not fresh_model_slots(it):
                reasons.append("no eligible LOW model under the active policy; check the profile and launcher filters")
            else:
                reasons.append("missing/invalid Run profile: " + (csv_names(it["run_errors"]) if it["run_errors"] else "not declared"))
        if not compact or not reasons:
            if not caps_ok(it):
                reasons.append("missing capabilities: " + csv_names(missing))
            if not model_ok(it):
                reasons.append("no compatible routed model/effort for a fresh claim")
        if compact:
            for dep in blocked:
                dependency_blockers[dep] = dependency_blockers.get(dep, 0) + 1
            for reason in reasons:
                # The detailed command retains exact lane pairs, model slots and
                # every ticket; idle output only counts categories and gives examples.
                group = reason.split(": ", 1)[0].split(" (not automatically selectable)", 1)[0]
                count, examples = reason_groups.setdefault(group, (0, []))
                reason_groups[group] = (count + 1, (examples + [tid])[:3])
            continue
        print(f"{tid} — {it['title']} [{it['status']}]", file=output)
        print("  Why not selected: " + ("; ".join(reasons) or "eligible on this snapshot"), file=output)
        if lane_holders:
            print("  Lane conflicts: " + "; ".join(
                f"{ticket_ref(other)}: {a} ↔ {b}" for other in lane_holders
                for a in it["lanes"] for b in by_id[other]["lanes"]
                if not lanes_available([a], [b])), file=output)
        print("  Needs: " + csv_names(needs) + "; profile: " + (it["profile"] or "none"), file=output)
        eligible = [f"{m['id']} {effort} ({role})"
                    for role, m, effort in fresh_model_slots(it)]
        fallback = [f"{m['id']} {effort}"
                    for role, m, effort in model_slots(it) if role == "fallback"
                    and fresh_model_allowed(it, m["id"]) and (role, m, effort) not in fresh_model_slots(it)]
        print("  Fresh-claim models (minimum effort): " + (csv_names(eligible) if eligible else "not specified"), file=output)
        if fallback:
            print("  Escalation only: " + csv_names(fallback), file=output)
        slot = agent_slot(it) if agent_models else None
        route = routed_model(it) if route_enabled else None
        if slot:
            local = f"{slot[1]['id']} {slot[2]}"
        else:
            local = "models not declared" if agent_models is None else "no matching model/effort"
            if route:
                local += f" (route {route})"
        print(f"  Local: {local}; capabilities: " + (csv_names(sorted(available)) if available is not None else "not declared"), file=output)
        release = [dep for dep in it["release"] if not is_implemented(dep)]
        if release:
            print("  Later release gate (does not block claim): " + ", ".join(ticket_ref(dep) for dep in release), file=output)

    if compact:
        print("Ready: 0; reasons overlap:", file=output)
        for group, (count, examples) in sorted(reason_groups.items(), key=lambda pair: (-pair[1][0], pair[0])):
            print(f"  {group}: {count} ({', '.join(examples)})", file=output)
        if dependency_blockers:
            print("Top dependency blockers (direct / transitive unfinished):", file=output)
            for dep in sorted(dependency_blockers, key=lambda d: (-len(descendants(d)), -dependency_blockers[d], d))[:5]:
                print(f"  {ticket_ref(dep)}: {dependency_blockers[dep]} / {len(descendants(dep))}", file=output)
        print("Recovery: review orphan/merged status on main; never mark complete from merge alone. "
              "Closed unmerged branches stay reserved until owner confirms writer stopped.", file=output)
        print(f"Full diagnostics: bash scripts/backlog-item.sh --explain-tier {tier}", file=output)


def wave_items(tier=""):
    candidates = dispatchable_items(tier)
    def conflicts(it):
        return sum(not lanes_available(it["lanes"], other["lanes"]) for other in candidates if other is not it)
    # Sprint items have first choice of lanes; non-sprint work fills unused capacity.
    # Compare deterministic heuristics without trading away sprint capacity.
    def outside_sprint(it):
        return bool(sprint_focus and it["id"] not in sprint_focus)
    orders = [sorted(candidates, key=outside_sprint), sorted(candidates, key=priority_key),
              sorted(candidates, key=lambda it: (outside_sprint(it), conflicts(it), priority_key(it))),
              sorted(candidates, key=lambda it: (outside_sprint(it), len(it["lanes"]), conflicts(it), priority_key(it)))]
    waves = []
    for order in orders:
        selected, used = [], set(busy_lanes)
        for it in order:
            if lanes_available(it["lanes"], used):
                selected.append(it)
                used.update(it["lanes"])
        waves.append(selected)
    return min(waves, key=lambda w: (-sum(it["id"] in sprint_focus for it in w),
                                     -len(w), sum(it["priority"] for it in w),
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
        for problem in it["run_errors"]:
            errors.append(f'{it["id"]}: {problem}')
        if it["status"] == "PLANNED" and it["tier"] == "low":
            if it["profile"] and not it["run_errors"] and not fresh_model_slots(it):
                errors.append(f'{it["id"]}: LOW requires an eligible fresh-claim model/effort; re-tier or choose a bounded LOW profile')
            glm_efforts = [effort for role, model, effort in model_slots(it)
                           if role != "fallback" and model["id"] == "glm-5.3"]
            if glm_efforts and all(EFFORT_RANK.get(effort, 99) > EFFORT_RANK["medium"] for effort in glm_efforts):
                errors.append(f'{it["id"]}: LOW cannot require GLM above medium; use a bounded profile or MED tier')
    if profiles is None and any(it["run_lines"] for it in items):
        errors.append("Run: profiles need the table in docs/agent/MODEL_GUIDE.md (MODEL_GUIDE_FILE)")
    errors.extend(guide_errors)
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
    if os.path.isdir(status_dir):
        for name in sorted(os.listdir(status_dir)):
            if re.fullmatch(r"TV-\d+\.md", name):
                with open(os.path.join(status_dir, name), encoding="utf-8") as handle:
                    for problem in status_problems(handle.read(), name[:-3]):
                        errors.append(f"{name[:-3]}: {problem}")
    if errors:
        print("\n".join(sorted(set(errors))), file=sys.stderr)
        return 2
    if unreviewed - claimed_ids:
        print("warning missing reviewed acceptance: " + ",".join(sorted(unreviewed - claimed_ids)), file=sys.stderr)
    if "--summary-only" in args[1:]:
        print(f"Backlog validation PASS ({len(items)} tickets); branch-only reservations={len(branch_only - pr_claims)}; reconciled={len(stale_branches)}.")
        return 0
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
    print(f"mixed wave={len(wave_items())}; stale branch reservations ignored={','.join(sorted(stale_branches)) or 'none'}")
    if branch_only - pr_claims:
        print("warning branch-only claims (inspect; never expire automatically): " + ",".join(sorted(branch_only - pr_claims)))
    orphaned = sorted(it["id"] for it in items if it["status"] == "IN_PROGRESS"
                      and it["id"] not in claimed_ids and it["id"] not in merged_branches and it["id"] not in closed_branches)
    if orphaned:
        print("warning possible abandoned claims (inspect; never reset automatically): " + ",".join(orphaned))
    if merged_branches:
        print("warning merged branches with unresolved ticket status: " + ",".join(sorted(merged_branches)))
    if closed_branches:
        print("warning closed PR branches (lane retained; explicit owner recovery required): " + ",".join(sorted(closed_branches)))
    if untracked_prs:
        print("warning open PRs without known ticket lanes (inspect changed paths): " + ",".join(untracked_prs))
    for it in sorted(planned, key=lambda it: -len(descendants(it["id"])))[:10]:
        print(f"blocker {it['id']}: {len(descendants(it['id']))} downstream")
    missing_run = [it["id"] for it in planned if not it["profile"]]
    if missing_run:
        print("warning PLANNED without Run: (automatic dispatch skips): " + ",".join(missing_run))
    by_profile = {}
    for it in planned:
        by_profile[it["profile"] or "none"] = by_profile.get(it["profile"] or "none", 0) + 1
    print("planned by run profile: " + " ".join(f"{k}={v}" for k, v in sorted(by_profile.items())))
    if agent_caps is not None:
        hidden = [it["id"] for it in planned if not caps_ok(it)]
        print(f"capabilities {','.join(sorted(agent_caps)) or 'none'} hide: {','.join(hidden) or 'none'}")
    if agent_models is not None:
        hidden = [it["id"] for it in planned if it["profile"] and not model_ok(it)]
        print(f"models {','.join(agent_models)} are not recommended for: {','.join(hidden) or 'none'}")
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
        if it["status_override"] == "PLANNED":
            if it["id"] in remaining_acceptance:
                pr, sha, gap = remaining_acceptance[it["id"]]
                print(f"Remaining acceptance after #{pr} @ {sha}: {gap}")
            print(f"*(Resume: read docs/implementation/status/{it['id']}.md for previous evidence before changing code; "
                  "after claim follow its immutable previous-status link. Verify existing acceptance evidence first; "
                  "do not reimplement delivered work.)*")
    print(run_expansion(it))

if cmd in ("", "--list"):
    for it in items:
        print(f"{it['id']} - {it['title']}")
elif cmd == "--open":
    for it in items:
        if not it["status"].startswith("IMPLEMENTED"):
            print(f"{it['id']} - {it['title']} [{it['status']}]")
elif cmd == "--verification":
    for it in ready_items(args[1] if len(args) > 1 else "", include_verification=True):
        tid = it["id"]
        if tid in verification_only:
            pr, sha, gap = remaining_acceptance[tid]
            print(f"{tid} #{pr} @ {sha} — {gap}")
elif cmd == "--ready":
    tier = args[1] if len(args) > 1 else ""
    for it in ready_items(tier):
        busy = " (lane-busy)" if not lanes_available(it["lanes"], busy_lanes) else ""
        print(f"{it['id']} - {it['title']} [{it['tier'] or 'any'} · {it['size'] or '?'} · lane:{it['lane']} · {run_summary(it)}{busy}]")
elif cmd == "--claim-metadata":
    direct = len(args) == 3 and args[2] == "--direct"
    tid = args[1] if len(args) == 2 or direct else ""
    if tid not in by_id:
        sys.stderr.write("Expected a known ticket for --claim-metadata.\n")
        sys.exit(2)
    tier = by_id[tid]["tier"]
    if tier not in TIERS:
        sys.stderr.write(f"{tid} has no valid backlog tier.\n")
        sys.exit(2)
    requested = os.environ.get("TRIPVENTORY_CLAIM_TIER", "")
    if requested and canonical_tier(requested) != tier:
        sys.stderr.write(f"{tid} belongs to {tier}; requested claim tier does not match.\n")
        sys.exit(2)
    if os.environ.get("TRIPVENTORY_CLAIM_SESSION_ID"):
        sys.stderr.write("External claim session IDs are not publishable.\n")
        sys.exit(2)
    public = {"agent": CLAIM_AGENTS, "model": CLAIM_MODELS, "reasoning_effort": CLAIM_EFFORTS}
    # Recognize only unambiguous client-specific markers. Never publish their values,
    # and never guess a model or effort from the client or task tier.
    clients = []
    if re.fullmatch(r"[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}",
                    os.environ.get("CODEX_THREAD_ID", "")):
        clients.append("codex")
    if os.environ.get("CLAUDECODE") == "1":
        clients.append("claude-code")
    if os.environ.get("CURSOR_AGENT") == "1":
        clients.append("cursor")
    detected = clients[0] if len(clients) == 1 else "unknown"
    metadata = {}
    for key in ("agent", "model", "tier", "reasoning_effort"):
        if key == "tier":
            metadata[key] = tier
            continue
        default = detected if key == "agent" else "unknown"
        raw = os.environ.get("TRIPVENTORY_CLAIM_" + key.upper()) or default
        value = claim_label(key, raw)
        if value != "unknown" and value not in public[key]:
            # Optional direct-client provenance never controls model routing or ticket arbitration.
            # Unsupported values must not be echoed or written anywhere public.
            if direct and key in ("model", "reasoning_effort"):
                value = "unknown"
                sys.stderr.write(f"Direct claim: unsupported {key} recorded as unknown.\n")
            else:
                sys.stderr.write(f"Unsupported public claim label: {key}.\n")
                sys.exit(2)
        metadata[key] = value
    if (native_effort and metadata["model"].startswith("claude-")
            and metadata["reasoning_effort"] == "unknown" and not os.environ.get("TRIPVENTORY_CLAIM_REASONING_EFFORT")):
        metadata["reasoning_effort"] = native_effort
    if agent_models and metadata["model"] != "unknown" and metadata["model"] not in agent_models:
        # The dispatch declaration and the published provenance must describe the same run.
        sys.stderr.write("TRIPVENTORY_CLAIM_MODEL is not one of TRIPVENTORY_MODELS.\n")
        sys.exit(2)
    problem = claim_gate(by_id[tid], metadata["model"], metadata["reasoning_effort"])
    if problem:
        # Same exit as an unavailable ticket: this agent must not claim it, and nothing was written.
        sys.stderr.write(f"{tid}: {problem}; claim refused.\n")
        sys.exit(4)
    warn_cost(by_id[tid], metadata["model"], metadata["reasoning_effort"])
    from uuid import uuid4
    metadata["session_id"] = "tv-claim-" + uuid4().hex
    print("## Claim metadata")
    for key, value in metadata.items():
        # Values have been normalized to allowlisted public labels; never echo raw inputs.
        print(f"- {key}: `{value}`")
elif cmd == "--closed-recovery-check":
    if len(args) != 4:
        sys.exit(2)
    _, tid, branch, sha = args
    # Require the exact closed ref to be the sole live reservation for this
    # ticket. Multiple branches, open PRs, stale evidence and unknowns fail closed.
    branch_rows = [line.split()[1:] for line in open_prs_text.splitlines()
                   if re.match(rf"^branch {re.escape(tid.lower())}-", line)]
    if (tid not in by_id or by_id[tid]["status"] != "PLANNED" or tid in pr_claims
            or branch_rows != [[branch, sha]] or closed_refs.get(tid) != {(branch, sha)}):
        print(f"{tid}: closed recovery refused; require PLANNED, one exact closed PR ref and no open PR.", file=sys.stderr)
        sys.exit(4)
elif cmd == "--claimable":
    tid = args[1] if len(args) > 1 else ""
    if not any(it["id"] == tid and lanes_available(it["lanes"], busy_lanes) for it in ready_items(include_verification=True)):
        sys.stderr.write(f"{tid} is unavailable (status, dependency, claim or busy write lane).\n")
        sys.exit(4)
    if by_id[tid]["run_lines"] and not profile_ok(by_id[tid]):
        sys.stderr.write(f"{tid} has an invalid or unavailable Run: profile; claim refused.\n")
        sys.exit(4)
    if not caps_ok(by_id[tid]):
        missing = sorted(set(effective_needs(by_id[tid])) - (caps_for(by_id[tid]) or set()))
        sys.stderr.write(f"{tid} needs {', '.join(missing)}; this agent's TRIPVENTORY_CAPS cannot complete it.\n")
        sys.exit(4)
    if not model_ok(by_id[tid]):
        if hint := effort_hint(by_id[tid]):
            print(hint, file=sys.stderr)
            sys.exit(4)
        sys.stderr.write(f"{tid} recommends none of TRIPVENTORY_MODELS at the declared effort for a fresh claim; see its Run: line.\n")
        sys.exit(4)
elif cmd == "--run-route":
    tid = args[1] if len(args) == 2 else ""
    if tid not in by_id or not profile_ok(by_id[tid]) or not caps_ok(by_id[tid]) or not agent_slot(by_id[tid]):
        sys.exit(4)
    print(routed_slot(by_id[tid])[1])
elif cmd == "--run-model":
    # The model and effort a launcher must use: the first Run: slot it can launch.
    tid = args[1] if len(args) == 2 else ""
    if tid not in by_id or agent_models is None:
        sys.stderr.write("Usage: TRIPVENTORY_MODELS=<claim id>,... backlog-item.sh --run-model TV-xxx\n")
        sys.exit(2)
    slot = agent_slot(by_id[tid])
    if (rating_wave(by_id[tid]) or agent_caps is not None or route_enabled or local_model_policy == "astra") and not caps_ok(by_id[tid]):
        missing = sorted(set(effective_needs(by_id[tid])) - (caps_for(by_id[tid]) or set()))
        sys.stderr.write(f"{tid}: unavailable capabilities: {', '.join(missing) or 'local route policy'}.\n")
        sys.exit(4)
    if by_id[tid]["run_errors"] or not by_id[tid]["profile"] or slot is None:
        if hint := effort_hint(by_id[tid]):
            print(hint, file=sys.stderr)
            sys.exit(4)
        sys.stderr.write(f"{tid} recommends none of TRIPVENTORY_MODELS at the declared effort.\n")
        sys.exit(4)
    warn_cost(by_id[tid], slot[1]["id"], slot[2])
    print(f"{slot[1]['id']} {slot[2]}")
elif cmd == "--check-env":
    pass  # Module-level parsing already rejected a malformed TRIPVENTORY_CAPS or TRIPVENTORY_MODELS.
elif cmd == "--next":
    require_profile_guide()
    tier = args[1] if len(args) > 1 else "med"
    rdy = dispatchable_items(tier)
    if not rdy:
        report_fit(tier, rdy)
        for candidate in sorted(dispatchable_items(tier, check_model=False), key=priority_key):
            if hint := effort_hint(candidate):
                print(hint, file=sys.stderr)
                sys.exit(1)
        sys.stderr.write(f"No ready unclaimed tickets{f' for {tier}' if tier else ''}.\n")
        explain_tier(tier, compact=True)
        sys.exit(1)
    def next_key(it):
        return (fit(it, agent_slot(it)) if agent_models else (), priority_key(it))

    selected = min(rdy, key=next_key)
    report_fit(tier, rdy, selected)
    print_item(selected)
elif cmd == "--explain-tier":
    require_profile_guide()
    explain_tier(args[1] if len(args) > 1 else "med", output=sys.stdout)
elif cmd == "--wave":
    require_profile_guide()
    for it in wave_items(args[1] if len(args) > 1 else ""):
        print(f"{it['id']} [{it['tier'] or 'any'} · {it['size'] or '?'} · lane:{it['lane']} · {run_summary(it)}] - {it['title']}")
elif cmd == "--release-ready":
    tid = args[1] if len(args) > 1 else ""
    if tid not in by_id:
        sys.stderr.write(f"Unknown ticket {tid}\n")
        sys.exit(2)
    # Publication must honor the same hard dependency closure as the release graph.
    # Integration-only links are not prerequisites. Follow release edges even when
    # their parent is already IMPLEMENTED: a completion marker is not a waiver.
    visited = {tid}
    pending = list(by_id[tid]["depends"] + by_id[tid]["release"])
    gates = []
    while pending:
        dep = pending.pop()
        if dep in visited:
            continue
        visited.add(dep)
        if not is_implemented(dep):
            gates.append(dep)
        entry = by_id.get(dep)
        if entry:
            pending.extend(entry["depends"] + entry["release"])
    gates.sort()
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
    sys.stderr.write("Usage: backlog-item.sh [TV-xxx | --list | --open | --ready [low|med|high] | --verification [low|med|high] | --next [low|med|high] | --explain-tier [low|med|high] | --wave [low|med|high] | --doctor | --release-ready TV-xxx | --claim-metadata TV-xxx | --run-model TV-xxx | --run-route TV-xxx | --check-env]\n")
    sys.exit(2)
PY
