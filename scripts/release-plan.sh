#!/usr/bin/env bash
# Dry-run and legacy staging/store configuration; production delivery is separate.
set -euo pipefail

case "${RELEASE_TARGET:-}" in
  staging|production) ;;
  *) echo "::error::Invalid release target"; exit 2 ;;
esac

case "${1:-}" in
  plan)
    # Gradle configuration may download dependencies; no task actions are executed.
    ./gradlew --dry-run --stacktrace verifyJvm :backend:bootJar \
      :composeApp:wasmJsBrowserProductionWebpack :androidApp:bundleRelease
    {
      printf '## Release dry-run plan\n'
      printf -- '- Target: %s\n' "$RELEASE_TARGET"
      printf -- '- Commit: %s\n' "${GITHUB_SHA:-local}"
      printf -- '- Graph checked: JVM verification, backend JAR, production Web/Wasm webpack, Android release bundle.\n'
      printf -- '- iOS archive, signing, packaging, publication and deployment: placeholders, not executed or graph-validated.\n'
      printf -- '- Deploy: none. Real production delivery uses the existing protected web and phone workflows; new staging/store provisioning remains gated by TV-275.\n'
    } | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
    ;;
  preflight)
    # Provisional manual signing contract; presence only, never inspect or print values.
    required=(ANDROID_KEYSTORE_B64 ANDROID_KEY_ALIAS ANDROID_KEYSTORE_PASSWORD
      ANDROID_KEY_PASSWORD IOS_SIGNING_CERT_P12 IOS_SIGNING_CERT_PASSWORD
      IOS_PROVISIONING_PROFILE_B64 GCP_WORKLOAD_IDENTITY_PROVIDER
      GCP_RELEASE_SERVICE_ACCOUNT RELEASE_HEALTH_URL)
    missing=0
    for name in "${required[@]}"; do
      if [[ ! "${!name:-}" =~ [^[:space:]] ]]; then
        printf '::error::Missing required configuration: %s\n' "$name"
        missing=1
      fi
    done
    if (( missing )); then
      echo "Release stopped: configuration is absent. Nothing was built, signed or published."
      exit 1
    fi
    # Check exact asset approvals in addition to the existing owner release gate.
    root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
    if ! python3 "$root/scripts/prepare-airline-brand-rasters.py" --check-release ||
       ! python3 "$root/scripts/prepare-airline-quality.py" --check; then
      echo "::error::Airline mark release gate is not satisfied."
    fi
    echo "::error::Real release is not enabled. TV-275 requires explicit owner approval."
    exit 1
    ;;
  *) echo "Usage: bash scripts/release-plan.sh plan|preflight" >&2; exit 2 ;;
esac
