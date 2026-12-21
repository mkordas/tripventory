#!/usr/bin/env bash
# Optional pre-warm script for fresh cloud/devbox sessions:
# compiles JVM classes under -Ptripventory.jvmOnly=true and pre-pulls PostGIS/Ryuk Docker images.
set -euo pipefail

usage() {
  printf '%s\n' 'Usage: scripts/warm-devbox.sh [-h|--help]' \
    'Warm JVM test classes and cache the PostGIS/Ryuk images when Docker is available.'
}

if (( $# > 0 )); then
  if (( $# == 1 )) && [[ "$1" == "-h" || "$1" == "--help" ]]; then
    usage
    exit 0
  fi
  usage >&2
  exit 2
fi

cd "$(dirname "$0")/.."

echo "Warming Gradle JVM caches and test classes (-Ptripventory.jvmOnly=true)..."
./gradlew --console=plain -Ptripventory.jvmOnly=true :shared:testClasses :composeApp:testClasses :backend:testClasses

if command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
  for img in postgis/postgis:18-3.7 testcontainers/ryuk:0.14.0; do
    if ! docker image inspect "$img" >/dev/null 2>&1; then
      echo "Pulling $img..."
      docker pull "$img"
    else
      echo "Image cached: $img"
    fi
  done
else
  echo "Docker unavailable; skipped Testcontainers image pull."
fi
