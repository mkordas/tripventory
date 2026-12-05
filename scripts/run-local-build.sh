#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [[ -n "${JAVA_HOME_21_X64:-}" && -x "${JAVA_HOME_21_X64}/bin/java" ]]; then
    JAVA_BIN="$JAVA_HOME_21_X64/bin/java"
elif [[ -n "${JAVA_HOME:-}" ]]; then
    JAVA_BIN="$JAVA_HOME/bin/java"
else
    JAVA_BIN="${JAVA_HOME_21_X64:+$JAVA_HOME_21_X64/bin/java}"
    JAVA_BIN="${JAVA_BIN:-/usr/lib/jvm/temurin-21-jdk-amd64/bin/java}"
fi

if [[ ! -x "$JAVA_BIN" ]]; then
    echo "JDK 21 is required. Set JAVA_HOME to a JDK 21 installation." >&2
    exit 2
fi

export JAVA_HOME="${JAVA_BIN%/bin/java}"
JAVA_VERSION="$("$JAVA_BIN" -XshowSettings:properties -version 2>&1 | sed -n 's/.*java\.version = //p' | head -n 1)"
if [[ "$JAVA_VERSION" != 21.* ]]; then
    echo "Detected Java $JAVA_VERSION; JDK 21 is required." >&2
    exit 2
fi

INIT_ARGS=()
if [[ -n "${TRIPVENTORY_ANDROID_MAVEN_URL:-}" ||
      -n "${TRIPVENTORY_GRADLE_PLUGIN_MAVEN_URL:-}" ||
      -n "${TRIPVENTORY_MAVEN_CENTRAL_URL:-}" ]]; then
    INIT_ARGS+=(--init-script "$ROOT_DIR/gradle/local-build-mirrors.gradle")
fi

exec "$ROOT_DIR/gradlew" "${INIT_ARGS[@]}" "$@"
