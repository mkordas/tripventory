#!/usr/bin/env bash
set -euo pipefail

usage() {
  printf '%s\n' 'Usage: scripts/run-ios-xcode-tests.sh [--framework-only|--verify-framework|-h|--help]' \
    'Run Tripventory XCUITest on an iPhone Simulator with the pinned Xcode version.' \
    'TRIPVENTORY_IOS_SIMULATOR_ID overrides automatic simulator selection.' \
    '--framework-only prepares framework/resources; --verify-framework checks them without running Xcode tests.'
}

FRAMEWORK_ONLY=false
VERIFY_FRAMEWORK=false
if (( $# > 0 )); then
  if (( $# == 1 )) && [[ "$1" == "-h" || "$1" == "--help" ]]; then
    usage
    exit 0
  fi
  if (( $# == 1 )) && [[ "$1" == "--framework-only" ]]; then
    FRAMEWORK_ONLY=true
  elif (( $# == 1 )) && [[ "$1" == "--verify-framework" ]]; then
    VERIFY_FRAMEWORK=true
  else
    usage >&2
    exit 2
  fi
fi

# Never inherit a screenshot grant from the caller or from cached test build
# inputs. Only the hosted test invocation below can set the runner marker.
unset TRIPVENTORY_NATIVE_CHROME_EVIDENCE TEST_RUNNER_TRIPVENTORY_NATIVE_CHROME_EVIDENCE

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

command -v xcodebuild >/dev/null 2>&1 || {
  echo "Xcode 27 is required to run the iOS simulator UI tests." >&2
  exit 1
}

XCODE_VERSION="$(xcodebuild -version | awk '/^Xcode / { version = $2 } END { print version }')"
[[ "$XCODE_VERSION" == "27.2" ]] || {
  echo "Tripventory CI is pinned to Xcode 27.2; found ${XCODE_VERSION:-unknown}." >&2
  exit 1
}

XCODE_PROJECT_ARGS=(-project iosApp/Tripventory.xcodeproj -scheme Tripventory)
if [[ "${CI:-}" == "true" ]]; then
  PACKAGE_RESOLVED="$ROOT_DIR/iosApp/Tripventory.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved"
  [[ -s "$PACKAGE_RESOLVED" ]] || {
    echo "Missing iOS Package.resolved. Resolve packages in Xcode and commit the updated lockfile." >&2
    exit 1
  }
  XCODE_PROJECT_ARGS+=(-disableAutomaticPackageResolution)
fi


BUILD_DIR="$ROOT_DIR/iosApp/build"
DERIVED_DATA="$BUILD_DIR/DerivedData"
PRODUCTS_DIR="$DERIVED_DATA/Build/Products/Debug-iphonesimulator"
SOURCE_PACKAGES_DIR="${TRIPVENTORY_IOS_SOURCE_PACKAGES_DIR:-$BUILD_DIR/SourcePackages}"
RESULT_BUNDLE="${TRIPVENTORY_XCODE_RESULT_BUNDLE:-$BUILD_DIR/Tripventory.xcresult}"
FRAMEWORK_ROOT="$ROOT_DIR/composeApp/build/xcode-frameworks"
FRAMEWORK_BIN="$FRAMEWORK_ROOT/Debug/iphonesimulator${XCODE_VERSION}/ComposeApp.framework/ComposeApp"
FRAMEWORK_MARKER="$FRAMEWORK_ROOT/.tripventory-framework-ready"
COMPOSE_RESOURCES_CACHE="$ROOT_DIR/composeApp/build/compose-resources-cache"
APP_COMPOSE_RESOURCES="$PRODUCTS_DIR/Tripventory.app/compose-resources"
framework_outputs_present() {
  [[ -s "$FRAMEWORK_BIN" && -d "$COMPOSE_RESOURCES_CACHE" ]] &&
    find "$COMPOSE_RESOURCES_CACHE" -type f -size +0c -print | awk 'NR == 1 { found = 1 } END { exit !found }'
}

framework_manifest() {
  # Compare full byte-level contents, not merely the existence of a binary and one resource.
  # Paths are relative to the checkout so the same exact cache works on another runner.
  local framework_dir="${FRAMEWORK_BIN%/ComposeApp}"
  # Hash in batches rather than spawning a process per asset. NUL separation handles spaces.
  find "${framework_dir#"$ROOT_DIR"/}" "${COMPOSE_RESOURCES_CACHE#"$ROOT_DIR"/}" -type f -print0 |
    xargs -0 shasum -a 256 |
    LC_ALL=C sort
}

framework_ready() {
  [[ -s "$FRAMEWORK_MARKER" ]] && framework_outputs_present &&
    framework_manifest | cmp -s "$FRAMEWORK_MARKER" -
}

if [[ "$VERIFY_FRAMEWORK" == "true" ]]; then
  framework_ready
  exit
fi
mkdir -p "$BUILD_DIR" "$SOURCE_PACKAGES_DIR"
rm -rf "$RESULT_BUNDLE"

# Always relink app and UI test bundles against the current ComposeApp.framework while preserving
# cached SwiftPM intermediates inside DerivedData.
rm -rf "$PRODUCTS_DIR/Tripventory.app" \
  "$PRODUCTS_DIR/TripventoryUITests-Runner.app" \
  "$DERIVED_DATA/Build/Products"/*.xctestrun

# Kotlin/Native framework linking runs in the Gradle build JVM. The 2 GiB
# limit exhausted that heap during ObjC export while the other JVMs were
# provisioned as if compiling JVM targets. Give the linker headroom, using
# one worker to avoid overlapping memory-intensive tasks. On the constrained
# hosted Mac, total default JVM heap caps fall from 6 GiB to 5 GiB:
# wrapper 256 MiB, Gradle 4 GiB, optional Kotlin/JVM daemon 768 MiB.
# The framework is still built before Xcode or the simulator is started.
if [[ "${CI:-}" == "true" ]]; then
  export GRADLE_OPTS="${GRADLE_OPTS:--Xmx256m}"
  export TRIPVENTORY_IOS_GRADLE_ARGS="${TRIPVENTORY_IOS_GRADLE_ARGS:---no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g -Pkotlin.daemon.jvmargs=-Xmx768m}"
fi

USE_PREBUILT_FRAMEWORK=false
if [[ "${TRIPVENTORY_IOS_PREBUILT_FRAMEWORK:-false}" == "true" ]] && framework_ready; then
  USE_PREBUILT_FRAMEWORK=true
  printf 'Reusing cached ComposeApp.framework (%s); skipping Gradle framework build.\n' "$FRAMEWORK_BIN"
fi
if [[ "${TRIPVENTORY_IOS_REQUIRE_PREBUILT_FRAMEWORK:-false}" == "true" && "$USE_PREBUILT_FRAMEWORK" != "true" ]]; then
  echo "The prepared iOS framework or Compose resources are missing; refusing to run Xcode against stale outputs." >&2
  exit 1
fi

# Build ComposeApp.framework before booting the simulator so Gradle gets full runner RAM/CPU,
# then stop Gradle daemons before booting the simulator in parallel with xcodebuild.
GRADLE_ELAPSED=0
if [[ "$USE_PREBUILT_FRAMEWORK" != "true" ]]; then
  GRADLE_START=$SECONDS
  rm -f "$FRAMEWORK_MARKER"
  if [[ "$FRAMEWORK_ONLY" == "true" ]]; then
    # A rejected cache may still contain a nonempty binary. Require this run's outputs.
    rm -rf "$FRAMEWORK_ROOT" "$COMPOSE_RESOURCES_CACHE"
  fi
  printf 'Building ComposeApp.framework for iphonesimulator%s with Gradle...\n' "$XCODE_VERSION"
  if [[ "${CI:-}" == "true" ]]; then
    host_memory="$(sysctl -n hw.memsize 2>/dev/null || true)"
    if [[ "$host_memory" =~ ^[0-9]+$ ]]; then
      printf 'iOS framework runner memory: %s bytes.\n' "$host_memory"
    fi
  fi
  mkdir -p "$PRODUCTS_DIR/Tripventory.app"
  GRADLE_EXTRA_ARGS=()
  if [[ -n "${TRIPVENTORY_IOS_GRADLE_ARGS:-}" ]]; then
    read -r -a GRADLE_EXTRA_ARGS <<< "$TRIPVENTORY_IOS_GRADLE_ARGS"
  fi
  CONFIGURATION=Debug \
  SDK_NAME="iphonesimulator${XCODE_VERSION}" \
  PLATFORM_NAME=iphonesimulator \
  ARCHS=arm64 \
  CONFIGURATION_BUILD_DIR="$PRODUCTS_DIR" \
  TARGET_BUILD_DIR="$PRODUCTS_DIR" \
  BUILT_PRODUCTS_DIR="$PRODUCTS_DIR" \
  FRAMEWORKS_FOLDER_PATH="Tripventory.app/Frameworks" \
  CONTENTS_FOLDER_PATH="Tripventory.app" \
  UNLOCALIZED_RESOURCES_FOLDER_PATH="Tripventory.app" \
  ENABLE_USER_SCRIPT_SANDBOXING=NO \
  CODE_SIGNING_ALLOWED=NO \
  ./gradlew -Ptripventory.iosSimOnly=true ${GRADLE_EXTRA_ARGS[@]+"${GRADLE_EXTRA_ARGS[@]}"} \
    :composeApp:embedAndSignAppleFrameworkForXcode
  GRADLE_ELAPSED=$((SECONDS - GRADLE_START))
  printf 'Gradle framework build completed in %ds.\n' "$GRADLE_ELAPSED"

  if [[ -s "$FRAMEWORK_BIN" && -d "$APP_COMPOSE_RESOURCES" ]]; then
    rm -rf "$COMPOSE_RESOURCES_CACHE"
    cp -R "$APP_COMPOSE_RESOURCES" "$COMPOSE_RESOURCES_CACHE"
    if framework_outputs_present; then
      framework_manifest > "$FRAMEWORK_MARKER"
    fi
  fi

  # Reclaim any remaining Gradle/Kotlin daemon memory before booting the iOS Simulator on CI runners.
  if [[ "${CI:-}" == "true" ]]; then
    ./gradlew --stop >/dev/null 2>&1 || true
  fi
fi

if [[ "$FRAMEWORK_ONLY" == "true" ]]; then
  framework_ready || {
    echo "The iOS build did not produce both the framework and Compose resources; nothing is cacheable." >&2
    exit 1
  }
  printf 'Verified iOS framework and Compose resources; Xcode tests have not run.\n'
  exit 0
fi

command -v xcrun >/dev/null 2>&1 || {
  echo "xcrun is required to discover an iOS Simulator." >&2
  exit 1
}

SIMULATOR_ID="${TRIPVENTORY_IOS_SIMULATOR_ID:-}"
SIMULATOR_DESC=""
if [[ -z "$SIMULATOR_ID" ]]; then
  # Prefer an available iPhone on the runtime matching Xcode (e.g. iOS 27.2), favoring a lighter
  # non-Pro/Max model when available to avoid older-runtime boot stalls; fall back to any iPhone.
  # Do not exit awk early: with pipefail, that closes xcrun's pipe and makes simctl exit with SIGPIPE (141).
  SIMULATOR_LINE="$(xcrun simctl list devices available | awk -v target="iOS $XCODE_VERSION" '
    /^-- / {
      runtime = $0
      gsub(/^-- | --$/, "", runtime)
      next
    }
    /iPhone/ && match($0, /\([A-F0-9-]{36}\)/) {
      id = substr($0, RSTART + 1, RLENGTH - 2)
      name = $0
      sub(/^[[:space:]]+/, "", name)
      sub(/[[:space:]]+\([A-F0-9-]{36}\).*/, "", name)
      entry = id "|" runtime "|" name
      if (any_iphone == "") any_iphone = entry
      if (runtime == target) {
        if (target_any == "" && name !~ /(Duo|Fold)/) target_any = entry
        if (target_light == "" && name !~ /(Pro|Max|Duo|Fold)/) target_light = entry
      }
    }
    END {
      if (target_light != "") print target_light
      else if (target_any != "") print target_any
      else if (any_iphone != "") print any_iphone
    }
  ')"
  IFS='|' read -r SIMULATOR_ID SIMULATOR_RUNTIME SIMULATOR_NAME <<< "$SIMULATOR_LINE"
  if [[ -n "$SIMULATOR_ID" ]]; then
    SIMULATOR_DESC="$SIMULATOR_NAME ($SIMULATOR_RUNTIME, $SIMULATOR_ID)"
  fi
else
  SIMULATOR_DESC="$SIMULATOR_ID"
fi
[[ -n "$SIMULATOR_ID" ]] || {
  echo "No available iPhone Simulator was found. The xcode-27 runner must include an iOS 27 simulator runtime, or set TRIPVENTORY_IOS_SIMULATOR_ID." >&2
  exit 1
}
printf 'Selected iOS Simulator: %s\n' "$SIMULATOR_DESC"

# When SwiftPM intermediates are cached, start booting the iOS Simulator in the background while
# xcodebuild compiles our two Swift files and links. On a cold DerivedData build, let xcodebuild
# finish compiling SPM packages with all 3 vCPUs before booting the simulator.
SIM_BOOT_PID=""
BOOT_START=0
if [[ "${TRIPVENTORY_IOS_DERIVED_CACHE_HIT:-false}" == "true" ]]; then
  BOOT_START=$SECONDS
  printf 'Starting iOS Simulator %s boot in background...\n' "$SIMULATOR_DESC"
  xcrun simctl boot "$SIMULATOR_ID" >/dev/null 2>&1 &
  SIM_BOOT_PID=$!
fi

BUILD_START=$SECONDS
printf 'Building Tripventory and XCUITest bundle with Xcode %s...\n' "$XCODE_VERSION"
xcodebuild \
  "${XCODE_PROJECT_ARGS[@]}" \
  -destination "platform=iOS Simulator,id=$SIMULATOR_ID" \
  -derivedDataPath "$DERIVED_DATA" \
  -clonedSourcePackagesDirPath "$SOURCE_PACKAGES_DIR" \
  ARCHS=arm64 \
  ONLY_ACTIVE_ARCH=YES \
  DEBUG_INFORMATION_FORMAT=dwarf \
  CODE_SIGNING_ALLOWED=NO \
  OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED=YES \
  build-for-testing
BUILD_ELAPSED=$((SECONDS - BUILD_START))
printf 'xcodebuild build-for-testing completed in %ds.\n' "$BUILD_ELAPSED"

if [[ -d "$COMPOSE_RESOURCES_CACHE" && ( "$USE_PREBUILT_FRAMEWORK" == "true" || ! -d "$APP_COMPOSE_RESOURCES" ) ]]; then
  rm -rf "$APP_COMPOSE_RESOURCES"
  cp -R "$COMPOSE_RESOURCES_CACHE" "$APP_COMPOSE_RESOURCES"
fi

# Wait for the simulator and its accessibility/SpringBoard services to finish booting
# before launching TripventoryUITests-Runner (prevents XCTDaemonErrorDomain Code=18 AX timeouts).
if [[ -n "$SIM_BOOT_PID" ]]; then
  wait "$SIM_BOOT_PID" || true
else
  BOOT_START=$SECONDS
  printf 'Booting iOS Simulator %s...\n' "$SIMULATOR_DESC"
  xcrun simctl boot "$SIMULATOR_ID" >/dev/null 2>&1 || true
fi
BOOT_WAIT_START=$SECONDS
printf 'Waiting for iOS Simulator %s readiness...\n' "$SIMULATOR_DESC"
xcrun simctl bootstatus "$SIMULATOR_ID" -b
BOOT_WAIT_ELAPSED=$((SECONDS - BOOT_WAIT_START))
BOOT_ELAPSED=$((SECONDS - BOOT_START))
printf 'Simulator ready (wait=%ds, total_since_boot_start=%ds).\n' "$BOOT_WAIT_ELAPSED" "$BOOT_ELAPSED"

# Apple documents TEST_RUNNER_ propagation (prefix stripped) for XCTest
# runner processes, including test-without-building with an xctestrun.
# GitHub-hosted jobs run on a newly provisioned VM; the simulator chosen by
# this script is not a user's local/explicitly selected simulator. Do not
# opt in for a self-hosted/local runner or even an empty explicit override.
# https://developer.apple.com/documentation/xcode-release-notes/xcode-13-release-notes
# https://docs.github.com/en/actions/concepts/runners/github-hosted-runners
if [[ "${GITHUB_ACTIONS:-}" == "true" && "${RUNNER_ENVIRONMENT:-}" == "github-hosted" && \
      "${CI:-}" == "true" && "${TRIPVENTORY_IOS_SIMULATOR_ID+x}" != "x" ]]; then
  export TEST_RUNNER_TRIPVENTORY_NATIVE_CHROME_EVIDENCE=github-hosted-ephemeral-v1
  printf 'Native chrome evidence enabled for this isolated hosted simulator.\n'
fi

TEST_START=$SECONDS
printf 'Running Tripventory XCUITest on simulator %s with Xcode %s...\n' "$SIMULATOR_DESC" "$XCODE_VERSION"
XCTESTRUN_FILE="$(find "$DERIVED_DATA/Build/Products" -maxdepth 1 -name '*.xctestrun' | head -n 1 || true)"
if [[ -n "$XCTESTRUN_FILE" && -f "$XCTESTRUN_FILE" ]]; then
  printf 'Using xctestrun bundle: %s\n' "$(basename "$XCTESTRUN_FILE")"
  xcodebuild \
    -xctestrun "$XCTESTRUN_FILE" \
    -destination "platform=iOS Simulator,id=$SIMULATOR_ID" \
    -resultBundlePath "$RESULT_BUNDLE" \
    -parallel-testing-enabled NO \
    -retry-tests-on-failure \
    -test-iterations 2 \
    test-without-building
else
  xcodebuild \
    "${XCODE_PROJECT_ARGS[@]}" \
    -destination "platform=iOS Simulator,id=$SIMULATOR_ID" \
    -derivedDataPath "$DERIVED_DATA" \
    -clonedSourcePackagesDirPath "$SOURCE_PACKAGES_DIR" \
    -resultBundlePath "$RESULT_BUNDLE" \
    -parallel-testing-enabled NO \
    -retry-tests-on-failure \
    -test-iterations 2 \
    ARCHS=arm64 \
    ONLY_ACTIVE_ARCH=YES \
    DEBUG_INFORMATION_FORMAT=dwarf \
    CODE_SIGNING_ALLOWED=NO \
    test-without-building
fi
TEST_ELAPSED=$((SECONDS - TEST_START))
printf 'XCUITest completed in %ds (gradle=%ds, xcodebuild=%ds, boot_wait=%ds, test=%ds).\n' \
  "$TEST_ELAPSED" "$GRADLE_ELAPSED" "$BUILD_ELAPSED" "$BOOT_WAIT_ELAPSED" "$TEST_ELAPSED"

# Keep the cached DerivedData lean on CI by pruning volatile app/test bundles and logs
# while preserving compiled SwiftPM intermediates.
if [[ "${CI:-}" == "true" ]]; then
  rm -rf "$PRODUCTS_DIR/Tripventory.app" \
    "$PRODUCTS_DIR/TripventoryUITests-Runner.app" \
    "$DERIVED_DATA/Build/Products"/*.xctestrun \
    "$DERIVED_DATA/Logs" \
    "$DERIVED_DATA/Index.noindex"
fi

printf 'Xcode result bundle: %s\n' "$RESULT_BUNDLE"
