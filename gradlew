#!/usr/bin/env bash
# Checksum-pinned Gradle bootstrapper. It deliberately avoids downloading an unverified wrapper JAR.
# Mirrors are allowed, but the distribution SHA-256 from gradle-wrapper.properties is mandatory.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROPERTIES_FILE="$ROOT_DIR/gradle/wrapper/gradle-wrapper.properties"

read_property() {
  local key="$1"
  sed -n "s/^${key}=//p" "$PROPERTIES_FILE" | head -n 1
}

WRAPPER_URL="$(read_property distributionUrl | sed 's/\\:/\:/g')"
EXPECTED_SHA256="$(read_property distributionSha256Sum)"
[[ "$WRAPPER_URL" =~ ^https://[^/]+/distributions/gradle-([0-9]+\.[0-9]+(\.[0-9]+)?)-bin\.zip$ ]] || {
  echo "Unsupported Gradle distributionUrl in $PROPERTIES_FILE" >&2
  exit 2
}
GRADLE_VERSION="${BASH_REMATCH[1]}"
ARCHIVE_NAME="gradle-${GRADLE_VERSION}-bin.zip"
[[ "$EXPECTED_SHA256" =~ ^[a-fA-F0-9]{64}$ ]] || {
  echo "distributionSha256Sum must be a pinned SHA-256 checksum in $PROPERTIES_FILE" >&2
  exit 2
}

if command -v gradle >/dev/null 2>&1; then
  INSTALLED_VERSION="$(gradle --version | awk '/^Gradle / { print $2; exit }')"
  if [[ "$INSTALLED_VERSION" == "$GRADLE_VERSION" ]]; then
    exec gradle "$@"
  fi
fi

GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
DIST_DIR="$GRADLE_USER_HOME/tripventory-distributions"
INSTALL_DIR="$DIST_DIR/gradle-$GRADLE_VERSION"
GRADLE_BIN="$INSTALL_DIR/bin/gradle"
ARCHIVE="$DIST_DIR/$ARCHIVE_NAME"

if [[ ! -x "$GRADLE_BIN" ]]; then
  command -v curl >/dev/null 2>&1 || { echo "curl is required to bootstrap Gradle $GRADLE_VERSION" >&2; exit 1; }
  command -v unzip >/dev/null 2>&1 || { echo "unzip is required to bootstrap Gradle $GRADLE_VERSION" >&2; exit 1; }
  mkdir -p "$DIST_DIR"

  sha256_file() {
    if command -v sha256sum >/dev/null 2>&1; then
      sha256sum "$1" | awk '{ print $1 }'
    else
      shasum -a 256 "$1" | awk '{ print $1 }'
    fi
  }

  if [[ -f "$ARCHIVE" ]] && [[ "$(sha256_file "$ARCHIVE")" != "$EXPECTED_SHA256" ]]; then
    echo "Cached Gradle archive failed SHA-256 verification; deleting it." >&2
    rm -f "$ARCHIVE"
  fi

  if [[ ! -f "$ARCHIVE" ]]; then
    CANDIDATES=()
    if [[ -n "${GRADLE_DISTRIBUTION_URL:-}" ]]; then
      CANDIDATES+=("$GRADLE_DISTRIBUTION_URL")
    fi
    if [[ -n "${GRADLE_DISTRIBUTION_MIRROR:-}" ]]; then
      MIRROR="${GRADLE_DISTRIBUTION_MIRROR%/}"
      if [[ "$MIRROR" == *.zip ]]; then
        CANDIDATES+=("$MIRROR")
      else
        CANDIDATES+=("$MIRROR/$ARCHIVE_NAME")
      fi
    fi
    CANDIDATES+=(
      "https://downloads.gradle.org/distributions/$ARCHIVE_NAME"
      "$WRAPPER_URL"
    )

    TMP_ARCHIVE="$ARCHIVE.part"
    DOWNLOADED=0
    for URL in "${CANDIDATES[@]}"; do
      [[ "$URL" == https://* ]] || {
        echo "Skipping non-HTTPS Gradle source: $URL" >&2
        continue
      }
      [[ "${URL##*/}" == "$ARCHIVE_NAME" ]] || {
        echo "Skipping mirror URL that does not point to $ARCHIVE_NAME" >&2
        continue
      }
      echo "Trying checksum-pinned Gradle distribution source: $URL" >&2
      rm -f "$TMP_ARCHIVE"
      if curl --proto '=https' --proto-redir '=https' --fail --location --silent --show-error \
        --connect-timeout 10 --max-time 900 --retry 0 \
        "$URL" --output "$TMP_ARCHIVE"; then
        mv "$TMP_ARCHIVE" "$ARCHIVE"
        DOWNLOADED=1
        break
      fi
      echo "Gradle source unavailable; trying the next source." >&2
    done
    rm -f "$TMP_ARCHIVE"
    if [[ "$DOWNLOADED" -ne 1 ]]; then
      echo "Could not download Gradle $GRADLE_VERSION. Check DNS/proxy or set GRADLE_DISTRIBUTION_MIRROR / GRADLE_DISTRIBUTION_URL." >&2
      exit 1
    fi
  fi

  ACTUAL_SHA256="$(sha256_file "$ARCHIVE")"
  if [[ "$ACTUAL_SHA256" != "$EXPECTED_SHA256" ]]; then
    rm -f "$ARCHIVE"
    echo "Gradle $GRADLE_VERSION SHA-256 verification failed. Expected $EXPECTED_SHA256, got $ACTUAL_SHA256" >&2
    exit 1
  fi

  TMP_DIR="$DIST_DIR/unpack-$GRADLE_VERSION-$$"
  rm -rf "$TMP_DIR"
  mkdir -p "$TMP_DIR"
  unzip -q "$ARCHIVE" -d "$TMP_DIR"
  rm -rf "$INSTALL_DIR"
  mv "$TMP_DIR/gradle-$GRADLE_VERSION" "$INSTALL_DIR"
  rmdir "$TMP_DIR" 2>/dev/null || true
  rm -f "$ARCHIVE"
fi

exec "$GRADLE_BIN" "$@"
