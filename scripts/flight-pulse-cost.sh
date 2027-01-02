#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
version="$(sed -n 's!.*gradle-\([0-9.]*\)-bin.zip!\1!p' gradle/wrapper/gradle-wrapper.properties)"
lib="${GRADLE_USER_HOME:-$HOME/.gradle}/tripventory-distributions/gradle-$version/lib"
if [[ ! -d "$lib" ]]; then ./gradlew --version >/dev/null; fi
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
    -classpath "$(find "$lib" -name 'kotlin-stdlib-[0-9]*.jar' | head -1)" -d "$out" scripts/flight-pulse-cost.kt
java -cp "$lib/*:$out" Flight_pulse_costKt "${RADAR_UNITS:-2}" "${RADAR_MODEL_BUDGET:-40000}"
