#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
# Assert the exact safe Gradle invocation without running any build tasks.
cat > gradlew <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$@" > gradle-args
EOF
chmod +x gradlew
script="$root/scripts/release-plan.sh"
# The two complete-config branches use the same release asset validators.
# Test their wiring and the owner gate for each target without repeating the
# expensive catalogue reads; one real complete-config check remains below.
fixture="$tmp/fixture/scripts"
mkdir -p "$fixture"
cp "$script" "$fixture/release-plan.sh"
cat > "$fixture/prepare-airline-brand-rasters.py" <<'PY'
import os
from pathlib import Path
import sys

name = Path(__file__).name
expected = {
    "prepare-airline-brand-rasters.py": ["--check-release"],
    "prepare-airline-quality.py": ["--check"],
}
if sys.argv[1:] != expected[name]:
    sys.exit(2)
with open(os.environ["RELEASE_TEST_TRACE"], "a", encoding="utf-8") as trace:
    trace.write(name + "\n")
sys.exit(1 if os.environ.get("RELEASE_TEST_FAILURE") == name else 0)
PY
cp "$fixture/prepare-airline-brand-rasters.py" "$fixture/prepare-airline-quality.py"
trace="$tmp/validators"
raster=prepare-airline-brand-rasters.py
quality=prepare-airline-quality.py

configured_preflight() {
  local command="$1" expected="$2"
  shift 2
  if env -i "${config[@]}" "$@" bash "$command" preflight > output 2>&1; then
    echo "Complete configuration bypassed TV-275" >&2; exit 1
  fi
  grep -Fq "$expected" output
  if grep -Fq 'synthetic-secret-marker' output; then exit 1; fi
}

required=(ANDROID_KEYSTORE_FILE ANDROID_KEY_ALIAS ANDROID_KEYSTORE_PASSWORD
  ANDROID_KEY_PASSWORD IOS_SIGNING_CERT_P12 IOS_SIGNING_CERT_PASSWORD
  IOS_PROVISIONING_PROFILE_B64 GCP_WORKLOAD_IDENTITY_PROVIDER
  GCP_RELEASE_SERVICE_ACCOUNT RELEASE_HEALTH_URL)
for target in staging production; do
  env -i PATH="$PATH" RELEASE_TARGET="$target" GITHUB_STEP_SUMMARY="$tmp/summary" \
    bash "$script" plan > output
  diff -u <(printf '%s\n' --dry-run --stacktrace verifyJvm :backend:bootJar \
    :composeApp:wasmJsBrowserProductionWebpack :androidApp:bundleRelease) gradle-args
  grep -Fq "Target: $target" output
  grep -Fq 'Deploy: none.' output
  grep -Fq 'Deploy: none.' summary
  grep -Fq 'iOS archive' output

  config=(PATH="$PATH" RELEASE_TARGET="$target")
  for name in "${required[@]}"; do config+=("$name=synthetic-secret-marker"); done
  : > "$trace"
  configured_preflight "$fixture/release-plan.sh" 'TV-275' "RELEASE_TEST_TRACE=$trace"
  diff -u <(printf '%s\n' "$raster" "$quality") "$trace"
  for validator in "$raster" "$quality"; do
    : > "$trace"
    configured_preflight "$fixture/release-plan.sh" 'Airline mark release gate is not satisfied.' \
      "RELEASE_TEST_TRACE=$trace" "RELEASE_TEST_FAILURE=$validator"
    grep -Fq 'TV-275' output
    if [[ "$validator" == "$raster" ]]; then
      diff -u <(printf '%s\n' "$raster") "$trace"
    else
      diff -u <(printf '%s\n' "$raster" "$quality") "$trace"
    fi
  done
  for name in "${required[@]}"; do
    for absent in '' '   '; do
      if env -i "${config[@]}" "$name=$absent" bash "$script" preflight > output 2>&1; then
        echo "Missing configuration accepted: $name" >&2; exit 1
      fi
      grep -Fq "Missing required configuration: $name" output
      if grep -Fq 'synthetic-secret-marker' output; then exit 1; fi
    done
  done
done
# This is still a real checked-in asset validation, with synthetic credentials.
# Run it on production configuration exactly once.
configured_preflight "$script" 'TV-275'
# The owner block is printed even after an asset failure. Require both real
# success receipts rather than treating that final block as validator proof.
if ! grep -Eq '^Verified approved runtime pack: [1-9][0-9]* identities, [1-9][0-9]* PNGs$' output ||
   ! grep -Eq '^Verified quality index: [1-9][0-9]* marks, [0-9]+ additional bytes$' output ||
   grep -Fq 'Airline mark release gate is not satisfied.' output; then
  grep -E '^Verified|^::error::' output >&2
  exit 1
fi
rm -f gradle-args
if env -i PATH="$PATH" RELEASE_TARGET=invalid bash "$script" plan > output 2>&1; then
  echo "Invalid target accepted" >&2; exit 1
fi
test ! -e gradle-args
# A failing Gradle graph must never emit a successful plan.
printf '#!/usr/bin/env bash\nexit 42\n' > gradlew
rm -f summary
if env -i PATH="$PATH" RELEASE_TARGET=staging GITHUB_STEP_SUMMARY="$tmp/summary" \
  bash "$script" plan > output 2>&1; then
  echo "Failed graph accepted" >&2; exit 1
fi
test ! -e summary
echo "Release plan contract tests passed."
