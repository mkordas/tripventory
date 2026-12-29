#!/usr/bin/env bash
# Fast repo integrity check run on every PR (`PR checks` workflow) and docs-only `check-changed.sh`:
# 1. docs/agent/CONTEXT_DIGEST.md mentions the highest TV-xxx id in NEXT_BACKLOG.md.
# 2. No duplicate Flyway migration numeric versions (including segmented versions) exist in backend/src/main/resources/db/migration/.
# 3. scripts/backlog-item.sh passes its parallel-routing self-test.
# 4. Synthetic privacy scanner unit tests (the PR observation runs separately).
set -eu
case "${1:-}" in
  "") [[ $# -eq 0 ]] || exit 2 ;;
  --context-only) [[ $# -eq 1 ]] || exit 2 ;;
  -h|--help)
    printf 'Usage: %s [--context-only]\n' "${0##*/}"
    exit 0
    ;;
  *)
    printf 'Usage: %s [--context-only]\n' "${0##*/}" >&2
    exit 2
    ;;
esac
root="$(cd "$(dirname "$0")/.." && pwd)"
backlog="$root/docs/implementation/NEXT_BACKLOG.md"
digest="$root/docs/agent/CONTEXT_DIGEST.md"

max="$(grep -oE '^### TV-[0-9]+' "$backlog" | sed 's/^### //' | sort -t- -k2 -n | tail -1)"
if [[ -z "$max" ]]; then
  echo "FAILED docs/implementation/NEXT_BACKLOG.md has no ticket headings." >&2
  exit 1
fi
if grep -qE "(^|[^[:alnum:]-])${max}([^[:alnum:]-]|$)" "$digest"; then
  echo "OK digest mentions $max"
else
  echo "FAILED docs/agent/CONTEXT_DIGEST.md is stale: backlog goes up to $max." >&2
  echo "Add a short, accurate reference to $max in the epic index; then rerun: bash scripts/check-digest.sh --context-only" >&2
  exit 1
fi

# Context-only check for editors and verified initial claim-only PRs; normal CI runs all integrity suites.
if [[ "${1:-}" == "--context-only" ]]; then exit 0; fi

python3 "$root/scripts/check-postgis-demo-seed.py"
python3 -m unittest discover -s "$root/scripts/tests" -p test_postgis_demo_seed_guard.py

if [[ ! -x "$root/scripts/ci-changes.sh" ]]; then
  printf '%s\n' 'FAILED scripts/ci-changes.sh is not executable. Restore mode 100755 before rerunning CI.' >&2
  exit 1
fi

python3 "$root/scripts/check-flyway-versions.py" "$root/backend/src/main/resources/db/migration"
python3 -m unittest discover -s "$root/scripts/tests" -p test_flyway_versions.py

python3 -m unittest discover -s "$root/scripts/tests" -p test_web_e2e_apt_cache.py

# Exercise the real launcher environment; the self-test must isolate its fixtures.
TRIPVENTORY_MODELS=glm-5.3 TRIPVENTORY_CAPS= bash "$root/scripts/test-backlog-item.sh"
bash "$root/scripts/test-check-changed.sh"
bash "$root/scripts/test-wait-ci.sh"
(cd "$root" && python3 -m unittest discover -s scripts/tests -p 'test_earth_raster*.py')
python3 -m unittest discover -s "$root/scripts/tests" -p test_next_packet.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_next_runtime.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_next_clients.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_coordinate_research.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_golden_art_packet.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_ci_failures.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_ci_claim_only.py
python3 -m unittest discover -s "$root/deploy/test" -p test_revision.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_next_local.py
# These exact suites replace platform builds for narrowly classified tooling changes.
# A missing or entirely skipped suite is not evidence.
python3 - "$root/scripts/tests" <<'PYTEST'
import sys
import unittest

for pattern in ("test_research_preflight.py", "test_research_source.py", "test_preflight_push.py", "test_bootstrap_experience_candidates.py"):
    suite = unittest.TestLoader().discover(sys.argv[1], pattern=pattern)
    if not suite.countTestCases():
        raise SystemExit(f"Required tests not discovered: {pattern}")
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    if not result.wasSuccessful() or result.testsRun <= len(result.skipped):
        raise SystemExit(f"Required tests failed or were all skipped: {pattern}")
PYTEST
python3 -m unittest discover -s "$root/scripts/tests" -p test_preflight.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_android_ci_scope.py
# Every mandatory release item stays under TV-1070, and nothing optional slips into it.
python3 -m unittest discover -s "$root/scripts/tests" -p test_release_graph.py
# The model outcome report parses claim metadata and the guide's price table without the network.
python3 -m unittest discover -s "$root/scripts/tests" -p test_model_outcomes.py

python3 -m unittest discover -s "$root/scripts/tests" -p test_privacy_scan.py

# Verify private preview admission and lifecycle with synthetic data only.
python3 -m unittest discover -s "$root/scripts/tests" -p test_preview_live_lifecycle.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_preview_live_smoke_provenance.py
