#!/usr/bin/env bash
# Restore a custom-format pg_dump into an isolated PostGIS container and time it.
set -Eeuo pipefail

readonly IMAGE="postgis/postgis:16-3.4"
readonly DATABASE="tripventory_restore_drill"
readonly expected_smoke_output=$'1\nt\n2\nt\nPOINT(1 2)\nPOINT(3 4)'

dump_path=""
record_path="restore-drill-record.json"
container=""

usage() {
  cat <<'EOF'
Usage:
  scripts/ops/restore-drill.sh --dump FILE [--record FILE]
  scripts/ops/restore-drill.sh --self-test

Restores a custom-format PostgreSQL pg_dump into an isolated PostGIS container,
runs a fixed smoke query set, and records the measured duration. The drill uses
no production data, credentials, or externally exposed database port.
EOF
}

die() {
  printf 'FAIL: %s\n' "$*" >&2
  exit 1
}

cleanup() {
  if [[ -n "$container" ]]; then
    docker rm -f "$container" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT INT TERM

self_test() {
  local temporary help_output missing_output
  temporary="$(mktemp -d)"
  trap 'rm -rf "$temporary"' EXIT INT TERM

  bash -n "${BASH_SOURCE[0]}"
  help_output="$temporary/help.txt"
  usage >"$help_output"
  grep -Fq 'custom-format PostgreSQL pg_dump' "$help_output"
  grep -Fq 'measured duration' "$help_output"

  if "${BASH_SOURCE[0]}" >"$temporary/no-args.txt" 2>&1; then
    die 'missing --dump must fail before Docker starts'
  fi
  grep -Fq 'A dump path is required' "$temporary/no-args.txt"

  if "${BASH_SOURCE[0]}" --dump "$temporary/missing.dump" \
      >"$temporary/missing-dump.txt" 2>&1; then
    die 'a missing dump must fail before Docker starts'
  fi
  grep -Fq 'Dump does not exist or is not readable' "$temporary/missing-dump.txt"

  grep -Fq 'postgis/postgis:16-3.4' "${BASH_SOURCE[0]}"
  grep -Fq 'pg_restore' "${BASH_SOURCE[0]}"
  grep -Fq 'pg_isready' "${BASH_SOURCE[0]}"
  grep -Fq 'CREATE EXTENSION IF NOT EXISTS postgis' "${BASH_SOURCE[0]}"
  grep -Fq 'ST_IsValid' "${BASH_SOURCE[0]}"
  grep -Fq '"status": "completed"' "${BASH_SOURCE[0]}"

  rm -rf "$temporary"
  trap - EXIT INT TERM
  printf '%s\n' 'PASS: restore drill self-test.'
}

while (($#)); do
  case "$1" in
    --dump)
      (($# >= 2)) || die '--dump requires a path'
      dump_path="$2"
      shift 2
      ;;
    --record)
      (($# >= 2)) || die '--record requires a path'
      record_path="$2"
      shift 2
      ;;
    --self-test)
      self_test
      exit 0
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      die "unknown option: $1"
      ;;
  esac
done

[[ -n "$dump_path" ]] || die 'A dump path is required.'
[[ -f "$dump_path" && -r "$dump_path" ]] || die 'Dump does not exist or is not readable.'
mkdir -p -- "$(dirname -- "$record_path")"

command -v docker >/dev/null 2>&1 || die 'Docker is required for a real restore drill.'
docker image inspect "$IMAGE" >/dev/null 2>&1 || docker pull "$IMAGE"

container="tv-restore-drill-$$"
start_ns="$(python3 -c 'import time; print(time.time_ns())')"
docker run --rm -d --name "$container" \
  -e POSTGRES_PASSWORD=restore-drill-only \
  "$IMAGE" >/dev/null

ready=false
for _ in {1..60}; do
  if docker exec "$container" pg_isready -h 127.0.0.1 -p 5432 -U postgres -d postgres >/dev/null 2>&1; then
    ready=true
    break
  fi
  sleep 1
done
[[ "$ready" == true ]] || die 'PostGIS container did not become ready.'

docker exec "$container" psql -U postgres -d postgres -v ON_ERROR_STOP=1 \
  -c "DROP DATABASE IF EXISTS $DATABASE;"
docker exec "$container" psql -U postgres -d postgres -v ON_ERROR_STOP=1 \
  -c "CREATE DATABASE $DATABASE;"
docker exec "$container" psql -U postgres -d "$DATABASE" -v ON_ERROR_STOP=1 \
  -c 'CREATE EXTENSION IF NOT EXISTS postgis;'
docker exec -i "$container" pg_restore -U postgres -d "$DATABASE" \
  --no-owner --no-privileges --no-comments <"$dump_path"

smoke_output="$(
  docker exec -i "$container" psql -U postgres -d "$DATABASE" \
    -v ON_ERROR_STOP=1 -At <<'SQL'
SELECT 1;
SELECT extversion IS NOT NULL FROM pg_extension WHERE extname = 'postgis';
SELECT count(*) FROM tripventory_restore_probe;
SELECT bool_and(ST_IsValid(location)) FROM tripventory_restore_probe;
SELECT ST_AsText(location) FROM tripventory_restore_probe ORDER BY id;
SQL
)"
[[ "$smoke_output" == "$expected_smoke_output" ]] || {
  printf 'Unexpected smoke output:\n%s\n' "$smoke_output" >&2
  die 'Fixed smoke query set failed.'
}

end_ns="$(python3 -c 'import time; print(time.time_ns())')"
python3 - "$record_path" "$start_ns" "$end_ns" "$dump_path" "$IMAGE" <<'PY'
import datetime as dt
import hashlib
import json
import sys
from pathlib import Path

record_path, start_ns, end_ns, dump_path, image = sys.argv[1:]
start_ns, end_ns = int(start_ns), int(end_ns)
duration = round((end_ns - start_ns) / 1_000_000_000, 3)
if duration < 0:
    raise SystemExit("FAIL: measured restore duration is negative")

with Path(dump_path).open("rb") as dump:
    dump_sha256 = hashlib.sha256()
    for chunk in iter(lambda: dump.read(1024 * 1024), b""):
        dump_sha256.update(chunk)
    dump_sha256 = dump_sha256.hexdigest()

record = {
    "schemaVersion": 1,
    "status": "completed",
    "startedAtUtc": dt.datetime.fromtimestamp(start_ns / 1_000_000_000, dt.timezone.utc).isoformat(),
    "finishedAtUtc": dt.datetime.fromtimestamp(end_ns / 1_000_000_000, dt.timezone.utc).isoformat(),
    "durationSeconds": duration,
    "dumpSha256": dump_sha256,
    "image": image,
    "database": "tripventory_restore_drill",
    "fixedSmokeQueries": [
        "SELECT 1",
        "SELECT extversion IS NOT NULL FROM pg_extension WHERE extname = 'postgis'",
        "SELECT count(*) FROM tripventory_restore_probe",
        "SELECT bool_and(ST_IsValid(location)) FROM tripventory_restore_probe",
        "SELECT ST_AsText(location) FROM tripventory_restore_probe ORDER BY id",
    ],
    "expectedSmokeOutput": ["1", "t", "2", "t", "POINT(1 2)", "POINT(3 4)"],
}
Path(record_path).write_text(json.dumps(record, indent=2) + "\n", encoding="utf-8")
PY

printf 'PASS: isolated PostGIS restore completed in %s seconds; record: %s\n' \
  "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["durationSeconds"])' "$record_path")" \
  "$record_path"
