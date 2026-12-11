#!/usr/bin/env bash
# Airport list for the local demo: OurAirports airports.csv and runways.csv (public domain, https://ourairports.com/data/),
# read from the official OurAirports data mirror on GitHub (davidmegginson/ourairports-data) at ONE pinned commit and verified by
# SHA-256, so the nightly upstream refresh can never change the demo silently. Sourced by scripts/run-local-demo.sh.
#
#   ourairports_fetch <dir>    writes <dir>/airports.csv and <dir>/runways.csv; re-downloads only what is missing or fails its checksum
#
# To move the pin: fetch the new commit's two files, sha256sum them, and update the three constants below together.

OURAIRPORTS_REPO="davidmegginson/ourairports-data"
OURAIRPORTS_COMMIT="b025de815aa02d2f0e4de740fb469f73d130e5ce"
OURAIRPORTS_AIRPORTS_SHA256="fc01f53f6bf92a1082836cc6d0c80d4cb35182c8003555f4e56ec60c90765921"
OURAIRPORTS_RUNWAYS_SHA256="4d03c6653baf6388a7f32773446be39d7a1e4ef7865e1871f20c9261558a4dc9"

ourairports_sha256() { # file
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | awk '{print $1}'
  else shasum -a 256 "$1" | awk '{print $1}'; fi
}

ourairports_fetch() {
  local dir="$1" file want
  mkdir -p "$dir"
  for file in airports.csv runways.csv; do
    if [[ "$file" == "airports.csv" ]]; then want="$OURAIRPORTS_AIRPORTS_SHA256"; else want="$OURAIRPORTS_RUNWAYS_SHA256"; fi
    if [[ -s "$dir/$file" && "$(ourairports_sha256 "$dir/$file")" == "$want" ]]; then
      echo "Using the checked $file (OurAirports ${OURAIRPORTS_COMMIT:0:7})"
      continue
    fi
    echo "Downloading $file from OurAirports (pinned commit ${OURAIRPORTS_COMMIT:0:7}) ..."
    rm -f "$dir/$file.part"
    if ! curl -fL --retry 3 -sS -o "$dir/$file.part" "https://raw.githubusercontent.com/$OURAIRPORTS_REPO/$OURAIRPORTS_COMMIT/$file"; then
      rm -f "$dir/$file.part"
      echo "Could not download $file from raw.githubusercontent.com." >&2
      return 1
    fi
    if [[ "$(ourairports_sha256 "$dir/$file.part")" != "$want" ]]; then
      rm -f "$dir/$file.part"
      echo "Checksum mismatch for $file; refusing to import it." >&2
      return 1
    fi
    mv "$dir/$file.part" "$dir/$file"
  done
}
