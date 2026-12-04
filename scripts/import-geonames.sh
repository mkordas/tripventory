#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DATA_DIR="${GEONAMES_DATA_DIR:-$ROOT_DIR/data/geonames}"
mkdir -p "$DATA_DIR"

BASE_URL="https://download.geonames.org/export/dump"
fetch() {
  local name="$1"
  local target="$DATA_DIR/$name"
  if [[ ! -s "$target" ]]; then
    echo "Downloading $name..."
    curl --fail --location --retry 3 --retry-delay 2 "$BASE_URL/$name" --output "$target.part"
    mv "$target.part" "$target"
  else
    echo "Using existing $target"
  fi
}

fetch allCountries.zip
fetch alternateNamesV2.zip
fetch countryInfo.txt

export SPRING_PROFILES_ACTIVE=geonames-import
export TRIPVENTORY_GEONAMES_IMPORT_ENABLED=true
export TRIPVENTORY_GEONAMES_ALL_COUNTRIES_PATH="$DATA_DIR/allCountries.zip"
export TRIPVENTORY_GEONAMES_ALTERNATE_NAMES_PATH="$DATA_DIR/alternateNamesV2.zip"
export TRIPVENTORY_GEONAMES_COUNTRY_INFO_PATH="$DATA_DIR/countryInfo.txt"

cd "$ROOT_DIR"
./gradlew :backend:bootRun --args='--spring.main.web-application-type=none'
