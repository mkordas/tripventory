#!/usr/bin/env bash
# Existing map renderer and exact pack validation, shared by the dry/GCS/GitHub lanes.
set -euo pipefail
[[ "$BUILD" =~ ^20[0-9]{6}$ ]]
if [[ "$PUBLISH" == true ]]; then
  [[ -z "$COUNTRIES" && "$PART" =~ ^[0-7]$ ]]
else
  [[ "$PUBLISH" == false && "$COUNTRIES" == "MCO SGP" ]]
fi
go install github.com/protomaps/go-pmtiles@v1.31.2
PATH="$(go env GOPATH)/bin:$PATH"
pip install -r scripts/map-tiles/requirements.txt
python3 scripts/map-tiles/codec_test.py
mkdir -p "$RUNNER_TEMP/packs"
if [[ "$PUBLISH" == true ]]; then
  python3 scripts/map-tiles/pack.py --build "$BUILD" --out "$RUNNER_TEMP/packs" --shard "$PART/8"
  python3 scripts/map-tiles/pack.py --index "$RUNNER_TEMP/packs" --shard "$PART/8" --require-packs --shard-budget > "$RUNNER_TEMP/validated.json"
else
  python3 scripts/map-tiles/pack.py --build "$BUILD" --out "$RUNNER_TEMP/packs" MCO SGP
  python3 scripts/map-tiles/pack.py --index "$RUNNER_TEMP/packs" --expected MCO SGP --require-packs > "$RUNNER_TEMP/validated.json"
fi
python3 - >> "$GITHUB_STEP_SUMMARY" <<'PY'
import json, os
packs = json.load(open(os.environ["RUNNER_TEMP"] + "/validated.json"))["countries"]
print(f"Validated {len(packs)} packs, {sum(x['packBytes'] for x in packs.values())/1e9:.3f} GB.")
PY
