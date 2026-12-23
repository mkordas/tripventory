#!/usr/bin/env bash
# Restore a custom-format pg_dump into an isolated PostGIS container and time it.
set -Eeuo pipefail

readonly IMAGE="postgis/postgis:17-3.7" # Cloud SQL target in deploy/gcp/main.tf is PostgreSQL 17.
readonly DATABASE="tripventory_restore_drill"
smoke_mode=application

dump_path=""
record_path="restore-drill-record.json"
container=""
digest_path=""

usage() {
  cat <<'EOF'
Usage:
  scripts/ops/restore-drill.sh --dump FILE [--record FILE] [--synthetic]
  scripts/ops/restore-drill.sh --image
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
  if [[ -n "$digest_path" ]]; then
    rm -f -- "$digest_path"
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

  printf 'synthetic input must survive\n' >"$temporary/input.dump"
  ln "$temporary/input.dump" "$temporary/input-alias.dump"
  for alias in "$temporary/input.dump" "$temporary/input-alias.dump"; do
    if "${BASH_SOURCE[0]}" --dump "$temporary/input.dump" --record "$alias" \
        >"$temporary/alias.txt" 2>&1; then
      die 'record alias must fail before Docker starts'
    fi
    grep -Fq 'Record path must not alias the input dump' "$temporary/alias.txt"
  done
  grep -Fxq 'synthetic input must survive' "$temporary/input.dump"

  digest_path="$temporary/digest"
  printf '%s\n' 'synthetic digest' >"$digest_path"
  cleanup
  [[ ! -e "$digest_path" ]] || die 'Restore temporary digest was not cleaned.'
  digest_path=""

  local terraform_major
  terraform_major="$(sed -nE 's/^[[:space:]]*database_version[[:space:]]*=[[:space:]]*"POSTGRES_([0-9]+)".*/\1/p' "$(dirname "${BASH_SOURCE[0]}")/../../deploy/gcp/main.tf")"
  [[ -n "$terraform_major" && "$IMAGE" == "postgis/postgis:$terraform_major-"* ]] ||
    die 'Restore image must match the configured Cloud SQL PostgreSQL major version.'
  [[ "$("${BASH_SOURCE[0]}" --image)" == "$IMAGE" ]] || die 'Wrong restore image discovery.'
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
    --image)
      printf "%s\n" "$IMAGE"
      exit 0
      ;;
    --synthetic)
      smoke_mode=synthetic
      shift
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
# Never overwrite the caller's only backup, including a symlink or hard link.
python3 - "$dump_path" "$record_path" <<'PY_CHECK'
import os
import sys
from pathlib import Path
dump, record = map(Path, sys.argv[1:])
if dump.resolve() == record.resolve() or (record.exists() and os.path.samefile(dump, record)):
    raise SystemExit("FAIL: Record path must not alias the input dump.")
PY_CHECK
mkdir -p -- "$(dirname -- "$record_path")"

command -v docker >/dev/null 2>&1 || die 'Docker is required for a real restore drill.'
docker image inspect "$IMAGE" >/dev/null 2>&1 || docker pull "$IMAGE"

start_ns="$(python3 -c 'import time; print(time.time_ns())')"
start_tick="$(python3 -c 'import time; print(time.monotonic_ns())')"
digest_path="$(mktemp)"
container="$(docker run --rm -d --network none \
  -e POSTGRES_PASSWORD=restore-drill-only \
  "$IMAGE")"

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
# Hash exactly the bytes sent to pg_restore, not a second read of a path
# that could have changed during the restore. Pipe failures fail the drill.
python3 - "$dump_path" "$digest_path" <<'PY_STREAM' | docker exec -i "$container" pg_restore -U postgres -d "$DATABASE" \
  --exit-on-error --no-owner --no-privileges --no-comments
import hashlib
import sys
from pathlib import Path
digest = hashlib.sha256()
with Path(sys.argv[1]).open("rb") as dump:
    for chunk in iter(lambda: dump.read(1024 * 1024), b""):
        sys.stdout.buffer.write(chunk)
        digest.update(chunk)
sys.stdout.buffer.flush()
Path(sys.argv[2]).write_text(digest.hexdigest(), encoding="ascii")
PY_STREAM

if [[ "$smoke_mode" == synthetic ]]; then
  smoke_sql="$(cat <<'SQL'
SELECT 1;
SELECT extversion IS NOT NULL FROM pg_extension WHERE extname = 'postgis';
SELECT count(*) FROM tripventory_restore_probe;
SELECT bool_and(ST_IsValid(location)) FROM tripventory_restore_probe;
SELECT ST_AsText(location) FROM tripventory_restore_probe ORDER BY id;
SQL
)"
  expected_smoke_output=$'1\nt\n2\nt\nPOINT(1 2)\nPOINT(3 4)'
else
  # The application dump has no synthetic probe. Verify representative live tables
  # via bounded reads and PostGIS operation without printing personal rows.
  smoke_sql="$(cat <<'SQL'
SELECT 1;
SELECT extversion IS NOT NULL FROM pg_extension WHERE extname = 'postgis';
SELECT count(*) >= 0 FROM (SELECT 1 FROM activity LIMIT 1) q;
SELECT count(*) >= 0 FROM (SELECT 1 FROM flight_activity LIMIT 1) q;
SELECT count(*) >= 0 FROM (SELECT 1 FROM geo_entity LIMIT 1) q;
SELECT count(*) >= 0 FROM (SELECT 1 FROM geo_entity_geometry LIMIT 1) q;
SELECT ST_IsValid(ST_SetSRID(ST_MakePoint(1,2),4326));
SQL
)"
  expected_smoke_output=$'1\nt\nt\nt\nt\nt\nt'
fi
smoke_output="$(docker exec -i "$container" psql -U postgres -d "$DATABASE" -v ON_ERROR_STOP=1 -At <<< "$smoke_sql")"
[[ "$smoke_output" == "$expected_smoke_output" ]] || {
  printf 'Unexpected smoke output:\n%s\n' "$smoke_output" >&2
  die 'Fixed smoke query set failed.'
}

end_tick="$(python3 -c 'import time; print(time.monotonic_ns())')"
end_ns="$(python3 -c 'import time; print(time.time_ns())')"
python3 - "$record_path" "$start_ns" "$end_ns" "$start_tick" "$end_tick" "$dump_path" "$digest_path" "$IMAGE" "$smoke_mode" "$smoke_sql" "$expected_smoke_output" <<'PY'
import datetime as dt
import json
import os
import re
import sys
import tempfile
from pathlib import Path

record_path, start_ns, end_ns, start_tick, end_tick, dump_path, digest_path, image, mode, smoke_sql, expected = sys.argv[1:]
start_ns, end_ns = int(start_ns), int(end_ns)
duration = round((int(end_tick) - int(start_tick)) / 1_000_000_000, 3)
if duration < 0:
    raise SystemExit("FAIL: measured restore duration is negative")
dump_sha256 = Path(digest_path).read_text(encoding="ascii")
if not re.fullmatch(r"[a-f0-9]{64}", dump_sha256):
    raise SystemExit("FAIL: missing exact streamed backup digest")

record = {
    "schemaVersion": 1,
    "status": "completed",
    "startedAtUtc": dt.datetime.fromtimestamp(start_ns / 1_000_000_000, dt.timezone.utc).isoformat(),
    "finishedAtUtc": dt.datetime.fromtimestamp(end_ns / 1_000_000_000, dt.timezone.utc).isoformat(),
    "durationSeconds": duration,
    "dumpSha256": dump_sha256,
    "image": image,
    "database": "tripventory_restore_drill",
    "smokeMode": mode,
    "fixedSmokeQueries": smoke_sql.splitlines(),
    "expectedSmokeOutput": expected.splitlines(),
}
# Atomic output avoids partial success records and never writes through a
# symlink/hardlink to the backup. Recheck aliasing after the long restore.
destination, dump = Path(record_path), Path(dump_path)
if destination.resolve() == dump.resolve() or (destination.exists() and os.path.samefile(destination, dump)):
    raise SystemExit("FAIL: Record path must not alias the input dump.")
temporary = None
try:
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=destination.parent, delete=False) as out:
        temporary = Path(out.name)
        out.write(json.dumps(record, indent=2) + "\n")
    os.replace(temporary, destination)
finally:
    if temporary is not None:
        temporary.unlink(missing_ok=True)
PY

printf 'PASS: isolated PostGIS restore completed in %s seconds; record: %s\n' \
  "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["durationSeconds"])' "$record_path")" \
  "$record_path"
