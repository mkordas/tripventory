#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${{BASH_SOURCE[0]}")/.." && pwd)"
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
required=(ANDROID_KEYSTORE_B64 ANDROID_KEY_ALIAS ANDROID_KEYSTORE_PASSWORD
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
  for name in "${{required[@]}"; do config+=("$name=synthetic-secret-marker"); done
  if env -i "${{config[@]}" bash "$script" preflight > output 2>&1; then
    echo "Complete configuration bypassed TV-275" >&2; exit 1
  fi
  grep -Fq 'TV-275' output
  if grep -Fq 'synthetic-secret-marker' output; then exit 1; fi
  for name in "${{required[@]}"; do
    for absent in '' '   '; do
      if env -i "${{config[@]}" "$name=$absent" bash "$script" preflight > output 2>&1; then
        echo "Missing configuration accepted: $name" >&2; exit 1
      fi
      grep -Fq "Missing required configuration: $name" output
      if grep -Fq 'synthetic-secret-marker' output; then exit 1; fi
    done
  done
done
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
