#!/usr/bin/env bash
# Compact CI failure summary: failed job names, failing test names and the first assertion line from the
# JUnit XML artifacts. Max 60 lines, never raw logs.
#   scripts/ci-failures.sh <pr-number|run-id>   (a number >= 1000000000 is a run id, otherwise a PR)
#   scripts/ci-failures.sh --from-dir <dir>     parse JUnit XML under <dir> only (offline; used by tests)
# Needs `gh` (REST only) and python3. Artifacts are fetched from the Actions artifact store.
set -u
cd "$(dirname "$0")/.."

summarize_xml() { # <dir>: print failing tests, one "test | first assertion line" per failure
  python3 -I - "$1" <<'PY'
import sys, os, xml.etree.ElementTree as ET
seen = set()
for root, _, names in os.walk(sys.argv[1]):
    for n in sorted(names):
        if not (n.startswith("TEST-") and n.endswith(".xml")):
            continue
        try:
            tree = ET.parse(os.path.join(root, n))
        except ET.ParseError:
            continue
        for tc in tree.iter("testcase"):
            for kind in ("failure", "error"):
                el = tc.find(kind)
                if el is None:
                    continue
                text = (el.get("message") or el.text or "").strip()
                first = next((l.strip() for l in text.splitlines() if l.strip()), kind)[:160]
                name = f"{tc.get('classname', '')}.{tc.get('name', '')}"
                if (name, first) not in seen:
                    seen.add((name, first))
                    print(f"  {name} | {first}")
PY
}

if [ "${1:-}" = "--from-dir" ]; then
  [ -d "${2:-}" ] || { echo "usage: $0 --from-dir <dir>" >&2; exit 2; }
  summarize_xml "$2" | head -60
  exit 0
fi
arg="${1:-}"
case "$arg" in ''|*[!0-9]*) sed -n '2,7p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;; esac

repo="${GITHUB_REPOSITORY:-$(git remote get-url origin | sed -E 's#^.*github\.com[:/]##; s#\.git$##')}"
api() { local p="$1"; shift; gh api "repos/$repo/$p" "$@"; }

if [ "$arg" -ge 1000000000 ]; then
  run="$arg"
else
  sha="$(api "pulls/$arg" --jq .head.sha 2>/dev/null || true)"
  [ -n "$sha" ] || { echo "PR $arg not found in $repo" >&2; exit 1; }
  run="$(api "actions/runs?head_sha=$sha&per_page=20" --jq '[.workflow_runs[]|select(.name=="Tripventory CI")]|sort_by(.created_at)|last|.id // empty')"
  [ -n "$run" ] || { echo "No Tripventory CI run for PR $arg ($sha)"; exit 0; }
fi

out="$(mktemp)"; work="$(mktemp -d)"
trap 'rm -rf "$out" "$work"' EXIT
{
  api "actions/runs/$run" --jq '"Run \(.id): \(.status)/\(.conclusion // "-") on \(.head_branch) @ \(.head_sha[0:8])"'
  bad="$(api "actions/runs/$run/jobs?per_page=100" --jq '.jobs[]|select(.conclusion=="failure" or .conclusion=="timed_out" or .conclusion=="cancelled")|"  \(.conclusion|ascii_upcase) \(.name)" + (([.steps[]|select(.conclusion=="failure")|.name]|first) as $s | if $s then " (step: \($s))" else "" end)')"
  if [ -n "$bad" ]; then echo "Jobs not green:"; echo "$bad"; else echo "All jobs green or still running."; fi

  # Only artifacts that carry JUnit XML; skip APKs, jars and the wasm dist.
  ids="$(api "actions/runs/$run/artifacts?per_page=100" --jq '.artifacts[]|select(.expired==false and (.name|test("^(jvm-test-reports|web-e2e-(chromium|firefox|webkit))$")))|"\(.id) \(.name)"')"
  blocked=""
  while read -r id name; do
    [ -n "$id" ] || continue
    if gh api "repos/$repo/actions/artifacts/$id/zip" >"$work/$name.zip" 2>"$work/err" && unzip -q -o "$work/$name.zip" '*TEST-*.xml' -d "$work/$name" 2>/dev/null; then :
    else blocked="$blocked $name"; fi
  done <<IDS
$ids
IDS
  tests="$(summarize_xml "$work")"
  if [ -n "$tests" ]; then echo "Failing tests (test | first assertion line):"; echo "$tests"
  elif [ -z "$blocked" ]; then echo "No failing tests in the JUnit artifacts."; fi
  if [ -n "$blocked" ]; then
    host="$(grep -o 'https://[^/]*' "$work/err" 2>/dev/null | head -1)"
    echo "Could not download artifact(s):$blocked ${host:+(blocked host: ${host#https://})}"
  fi
} >"$out" 2>&1
cut -c1-200 "$out" | head -60
