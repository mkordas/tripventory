#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

command -v xcodebuild >/dev/null 2>&1 || {
  echo "Xcode 27 is required to run the iOS simulator UI tests." >&2
  exit 1
}
command -v xcrun >/dev/null 2>&1 || {
  echo "xcrun is required to discover an iOS Simulator." >&2
  exit 1
}

XCODE_VERSION="$(xcodebuild -version | awk '/^Xcode / { version = $2 } END { print version }')"
[[ "$XCODE_VERSION" == "27.2" ]] || {
  echo "Tripventory CI is pinned to Xcode 27.2; found ${XCODE_VERSION:-unknown}." >&2
  exit 1
}

SIMULATOR_ID="${TRIPVENTORY_IOS_SIMULATOR_ID:-}"
if [[ -z "$SIMULATOR_ID" ]]; then
  # Do not exit awk early: with pipefail, that closes xcrun's pipe and makes
  # simctl exit with SIGPIPE (141), aborting the script before xcodebuild starts.
  SIMULATOR_ID="$(xcrun simctl list devices available | awk '/iPhone/ && match($0, /\([A-F0-9-]{36}\)/) && !found { id = substr($0, RSTART + 1, RLENGTH - 2); found = 1 } END { if (found) print id }')"
fi
[[ -n "$SIMULATOR_ID" ]] || {
  echo "No available iPhone Simulator was found. The xcode-27 runner must include an iOS 27 simulator runtime, or set TRIPVENTORY_IOS_SIMULATOR_ID." >&2
  exit 1
}

BUILD_DIR="$ROOT_DIR/iosApp/build"
DERIVED_DATA="$BUILD_DIR/DerivedData"
SOURCE_PACKAGES_DIR="${TRIPVENTORY_IOS_SOURCE_PACKAGES_DIR:-$BUILD_DIR/SourcePackages}"
RESULT_BUNDLE="${TRIPVENTORY_XCODE_RESULT_BUNDLE:-$BUILD_DIR/Tripventory.xcresult}"
mkdir -p "$BUILD_DIR" "$SOURCE_PACKAGES_DIR"
rm -rf "$RESULT_BUNDLE"

# Build first with full runner RAM/CPU available for Kotlin/Native and Swift compilation.
printf 'Building Tripventory and XCUITest bundle with Xcode %s...\n' "$XCODE_VERSION"
xcodebuild \
  -project iosApp/Tripventory.xcodeproj \
  -scheme Tripventory \
  -destination "platform=iOS Simulator,id=$SIMULATOR_ID" \
  -derivedDataPath "$DERIVED_DATA" \
  -clonedSourcePackagesDirPath "$SOURCE_PACKAGES_DIR" \
  ARCHS=arm64 \
  CODE_SIGNING_ALLOWED=NO \
  build-for-testing

# Reclaim Gradle/Kotlin daemon memory before booting the iOS Simulator on memory-constrained CI runners.
if [[ "${CI:-}" == "true" ]]; then
  ./gradlew --stop >/dev/null 2>&1 || true
fi

# Wait for the simulator and its accessibility/SpringBoard services to finish booting
# before launching TripventoryUITests-Runner (prevents XCTDaemonErrorDomain Code=18 AX timeouts).
printf 'Booting iOS Simulator %s and waiting for readiness...\n' "$SIMULATOR_ID"
xcrun simctl boot "$SIMULATOR_ID" >/dev/null 2>&1 || true
xcrun simctl bootstatus "$SIMULATOR_ID" -b

printf 'Running Tripventory XCUITest on simulator %s with Xcode %s...\n' "$SIMULATOR_ID" "$XCODE_VERSION"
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
    -project iosApp/Tripventory.xcodeproj \
    -scheme Tripventory \
    -destination "platform=iOS Simulator,id=$SIMULATOR_ID" \
    -derivedDataPath "$DERIVED_DATA" \
    -clonedSourcePackagesDirPath "$SOURCE_PACKAGES_DIR" \
    -resultBundlePath "$RESULT_BUNDLE" \
    -parallel-testing-enabled NO \
    -retry-tests-on-failure \
    -test-iterations 2 \
    ARCHS=arm64 \
    CODE_SIGNING_ALLOWED=NO \
    test-without-building
fi

printf 'Xcode result bundle: %s\n' "$RESULT_BUNDLE"
