#!/usr/bin/env bash
# Trusted protected-main controller. Never execute files from the PR or pass the owner PAT to the VM.
set +x
set +a
set -euo pipefail
unset GH_DEBUG live_key ai_key control_token
control_token=${PREVIEW_CONTROL_TOKEN:-}
unset PREVIEW_CONTROL_TOKEN
action=${1:-}
if [[ "$action" == start ]]; then
  live_key=${TRIPVENTORY_AERODATABOX_API_KEY:?}
  ai_key=disabled
  if [[ "${PREVIEW_AI:-false}" == true ]]; then
    ai_key=${TRIPVENTORY_GEMINI_API_KEY:?}
    [[ "$ai_key" =~ ^[A-Za-z0-9_-]{20,256}$ ]] || exit 2
  fi
fi
unset TRIPVENTORY_AERODATABOX_API_KEY TRIPVENTORY_GEMINI_API_KEY
umask 077

verify_bundle() {
  python3 - "$@" <<'PY'
import hashlib
import io
import re
import sys
import tarfile
import zipfile

archive, expected, head = sys.argv[1:]
if not re.fullmatch(r"[a-f0-9]{64}", expected) or not re.fullmatch(r"[a-f0-9]{40}", head):
    raise SystemExit("Invalid trusted artifact identity")
with open(archive, "rb") as source:
    digest = hashlib.sha256()
    for chunk in iter(lambda: source.read(1024 * 1024), b""):
        digest.update(chunk)
    if digest.hexdigest() != expected:
        raise SystemExit("Live preview archive does not match the trusted build checksum")
    source.seek(0)
    with tarfile.open(fileobj=source, mode="r:gz") as packed:
        files = {}
        total = count = 0
        for member in packed:
            count += 1
            name = member.name.removeprefix("./").rstrip("/")
            if name == "." and member.isdir():
                continue
            if (count > 20000 or name in files or not re.fullmatch(r"[A-Za-z0-9_.@+/-]+", name)
                    or any(part in {"", ".", ".."} for part in name.split("/"))
                    or (name not in {"app.jar", "head", "backend-key", "web"} and not name.startswith("web/"))
                    or not (member.isfile() or member.isdir())):
                raise SystemExit("Unexpected live preview archive entry")
            total += member.size
            if total > 350 * 1024 * 1024:
                raise SystemExit("Live preview archive exceeds size limit")
            files[name] = member
        def read(name, limit):
            entry = files.get(name)
            if not entry or not entry.isfile() or not 0 < entry.size <= limit:
                raise SystemExit("Missing or invalid required live preview artifact entry")
            return packed.extractfile(entry).read()

        if read("head", 64).strip() != head.encode() or not re.fullmatch(
                rb"[a-f0-9]{64}", read("backend-key", 70).strip()):
            raise SystemExit("Live preview artifact revision or backend fingerprint mismatch")
        if read("web/preview-web-mode.txt", 64).strip() != b"production-v1":
            raise SystemExit("Live preview requires the production Web artifact")
        for path in ("web/index.html", "web/composeApp.js"):
            if path not in files or not files[path].isfile() or files[path].size <= 0:
                raise SystemExit("Live preview is missing the Web entrypoint")
        jar = read("app.jar", 220 * 1024 * 1024)
        with zipfile.ZipFile(io.BytesIO(jar)) as backend:
            required = {
                "db/migration/V1093_2__persist_aerodatabox_journey_budget.sql",
                "db/migration/V1093_3__expire_aerodatabox_tracking_and_bind_leg_cooldown.sql",
                "db/migration/V1093_4__isolate_live_tracking_by_provider.sql",
                "io/tripventory/aviation/infrastructure/aerodatabox/JdbcAeroDataBoxJourneyBudget.class",
                "io/tripventory/aviation/infrastructure/aerodatabox/AeroDataBoxLiveFlightTrackingProvider.class",
            }
            entries = backend.namelist()
            if any(entries.count("BOOT-INF/classes/" + path) != 1 for path in required):
                raise SystemExit("Live preview backend guard artifacts are missing or duplicated")
PY
}

validate_fixture() {
  python3 - "$1" <<'PY'
from datetime import datetime, timedelta, timezone
import json
import re
import sys
import uuid

def unique(items):
    result = {}
    for key, value in items:
        if key in result:
            raise ValueError("duplicate key")
        result[key] = value
    return result

def moment(entry):
    value = datetime.fromisoformat(entry["localDateTime"] + entry["utcOffset"])
    if value.utcoffset() is None:
        raise ValueError("missing offset")
    return value.astimezone(timezone.utc)

def flight(payload, precision, status):
    if set(payload) != {"clientMutationId", "flight"}:
        raise ValueError("unexpected manual flight payload")
    uuid.UUID(payload["clientMutationId"])
    row = payload["flight"]
    if (set(row) != {"flightNumber", "originIata", "destinationIata", "departure", "arrival", "status", "timePrecision"}
            or row["timePrecision"] != precision or row["status"] != status
            or not re.fullmatch(r"[A-Z]{3}", row["originIata"])
            or not re.fullmatch(r"[A-Z]{3}", row["destinationIata"])
            or row["originIata"] == row["destinationIata"]):
        raise ValueError("invalid flight payload")
    return row

try:
    with open(sys.argv[1], encoding="utf-8") as source:
        raw = source.read(16385)
    if len(raw) > 16384:
        raise ValueError("oversized fixture")
    data = json.loads(raw, object_pairs_hook=unique)
    if data["schema"] != 1 or len(data["syntheticFlights"]) != 2:
        raise ValueError("expected one approved and two synthetic flights")
    real = flight(data["manualFlight"], "EXACT_INSTANT", "PLANNED")
    # Only the missing airport needed for the owner-approved static fixture is imported.
    airport = data["airportReference"]
    if airport != {
        "iata": "CAG", "icao": "LIEE", "name": "Cagliari Elmas Airport",
        "latitude": 39.251499, "longitude": 9.054280, "timezone": "Europe/Rome",
        "countryAlpha2": "IT", "airportSource": "https://ourairports.com/airports/LIEE/",
        "timezoneSource": "https://www.geonames.org/6301780/cagliari-elmas-airport.html",
    } or real["destinationIata"] != airport["iata"]:
        raise ValueError("unexpected airport reference")
    if not re.fullmatch(r"[A-Z0-9]{2,3}[0-9]{1,4}[A-Z]?", real["flightNumber"]):
        raise ValueError("invalid approved flight number")
    dep, arr = moment(real["departure"]), moment(real["arrival"])
    if not timedelta() < arr - dep <= timedelta(hours=24):
        raise ValueError("invalid approved flight interval")
    for record in data["syntheticFlights"]:
        row = flight(record, "DATE_ONLY", "COMPLETED")
        if row["flightNumber"] is not None:
            raise ValueError("synthetic flights must not carry a real number")
        for field in ("departure", "arrival"):
            if set(row[field]) != {"localDateTime"} or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", row[field]["localDateTime"]):
                raise ValueError("invalid date-only fixture")
    ids = {x["clientMutationId"] for x in [data["manualFlight"], *data["syntheticFlights"]]}
    if len(ids) != 3:
        raise ValueError("duplicate fixture mutation identity")
    expected = data["expectedPaidRequest"]
    if expected != {
        "method": "GET",
        "path": f"/flights/number/{real['flightNumber']}/{real['departure']['localDateTime'][:10]}",
        "query": {"dateLocalRole": "Departure", "withAircraftImage": "false", "withLocation": "true", "withFlightPlan": "false"},
    }:
        raise ValueError("paid request manifest does not describe the approved fixture")
    if (datetime.fromisoformat(data["scheduledDepartureUtc"].replace("Z", "+00:00")) != dep or datetime.fromisoformat(data["scheduledArrivalUtc"].replace("Z", "+00:00")) != arr
            or datetime.fromisoformat(data["earliestPaidOpenUtc"].replace("Z", "+00:00")) != dep - timedelta(hours=3)
            or datetime.fromisoformat(data["latestPaidOpenUtc"].replace("Z", "+00:00")) != arr + timedelta(minutes=90)):
        raise ValueError("fixture window does not match the recorded schedule")
except (AttributeError, KeyError, OSError, TypeError, ValueError):
    raise SystemExit("Invalid protected-main live preview fixture")
PY
}

check_fixture_window() {
  python3 - "$@" <<'PY'
from datetime import datetime
import json
import re
import sys

try:
    path, expires, now = sys.argv[1:]
    if not all(re.fullmatch(r"[1-9][0-9]{0,11}", edge) for edge in (expires, now)):
        raise ValueError("invalid timestamps")
    with open(path, encoding="utf-8") as source:
        data = json.loads(source.read(16385))
    first = datetime.fromisoformat(data["earliestPaidOpenUtc"].replace("Z", "+00:00"))
    last = datetime.fromisoformat(data["latestPaidOpenUtc"].replace("Z", "+00:00"))
    if first.utcoffset() is None or last.utcoffset() is None or not (
            first.timestamp() <= int(now) < int(expires) <= last.timestamp()):
        raise ValueError("outside approved window")
except (AttributeError, KeyError, OSError, TypeError, ValueError):
    raise SystemExit("The live lease does not fit the approved test-flight window.")
PY
}
if [[ "$action" == verify-fixture-window ]]; then shift; [[ $# == 3 ]]; check_fixture_window "$@"; exit; fi
if [[ "$action" == verify-fixture ]]; then shift; [[ $# == 1 ]]; validate_fixture "$1"; exit; fi
if [[ "$action" == verify-bundle ]]; then shift; [[ $# == 3 ]]; verify_bundle "$@"; exit; fi
[[ "$action" == start || "$action" == stop || "$action" == reap || "$action" == identity ]] || exit 2

repo=${GITHUB_REPOSITORY:?}; owner=${GITHUB_REPOSITORY_OWNER:?}
[[ "$GITHUB_REF" == refs/heads/main && "$GITHUB_ACTOR" == "$owner" ]] || exit 2
[[ "$repo" == "$owner/"* && "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || exit 2
derive_marker() {
  [[ "$1" =~ ^[1-9][0-9]{0,15}$ && "$2" =~ ^[a-f0-9]{40}$ ]] || return 1
  printf 'TV Live Journey %s %s\n' "$1" "${2:0:12}"
}
if [[ "$action" == identity ]]; then
  marker="$(derive_marker "${GITHUB_RUN_ID:?}" "${PREVIEW_LIVE_HEAD:?}")"
  printf 'marker=%s\n' "$marker" >>"${GITHUB_OUTPUT:?}"
  exit
fi
config='.devcontainer/preview-cached/devcontainer.json'
script_dir="$(cd "$(dirname "$0")" && pwd)"
source "$script_dir/preview-auth.sh"
gh_api() { timeout -k 3 20 gh api "$@" 2>/dev/null; }
gh_control() {
  [[ -n "$control_token" ]] || return 1
  GH_TOKEN="$control_token" timeout -k 3 20 gh api "$@" 2>/dev/null
}
list_matching() {
  gh_api --paginate "repos/$repo/codespaces?per_page=100" --jq ".codespaces[] | select(.display_name == \"$marker\") | .name"
}
check_expired_reservation() {
  local data ledger_sha exact_matches
  [[ "$expires" =~ ^[1-9][0-9]{0,11}$ ]] || return 1
  (( $(date +%s) >= expires )) || return 1
  gh_control "repos/$repo/rulesets/30244559" | jq -e '
    .enforcement == "active" and .target == "branch" and .bypass_actors == [] and
    .conditions.ref_name.include == ["refs/heads/automation/pr-coordination"] and
    .conditions.ref_name.exclude == [] and ([.rules[].type] | sort) == ["deletion","non_fast_forward"]
  ' >/dev/null || return 1
  ledger_sha="$(gh_control "repos/$repo/git/ref/heads/automation/pr-coordination" --jq .object.sha)" || return 1
  [[ "$ledger_sha" =~ ^[a-f0-9]{40}$ ]] || return 1
  data="$(gh_control "repos/$repo/contents/preview-live-reservations.json?ref=$ledger_sha")" || return 1
  jq -er 'select(.type == "file" and .encoding == "base64" and .size >= 1 and .size <= 1000000) | .content' <<<"$data" |
    tr -d '\n' | base64 --decode |
    jq -e --arg run "$cleanup_run" --argjson expires "$expires" '
      .schema == 1 and ([.reservations[] | select(.run_id == $run)] | length) == 1 and
      any(.reservations[]; .run_id == $run and .expires_at == $expires and .calls == 1 and .expires_at - .reserved_at == 900)
    ' >/dev/null || return 1
  gh_control "repos/$repo/actions/runs/$cleanup_run" | jq -e --arg owner "$owner" --argjson run "$cleanup_run" '
    .id == $run and .event == "pull_request_target" and .actor.login == $owner and
    .run_attempt == 1 and .path == ".github/workflows/preview-live.yml"
  ' >/dev/null || return 1
  exact_matches="$(gh_control "repos/$repo/actions/runs/$cleanup_run/artifacts?per_page=100" --jq \
    "[.artifacts[] | select(.name == \"preview-live-bundle-$head\")] | length")" || return 1
  [[ "$exact_matches" == 1 ]]
}
details=''
validate_machine() {
  [[ "$name" =~ ^[a-z0-9-]+$ ]] || return 1
  details="$(gh_api "user/codespaces/$name")" || return 1
  jq -e --arg repo "$repo" --arg config "$config" --arg marker "$marker" --arg owner "$owner" '
    .repository.full_name == $repo and .owner.login == $owner and .devcontainer_path == $config
    and .display_name == $marker and .machine.cpus == 2 and .idle_timeout_minutes == 5
  ' <<<"$details" >/dev/null
}
stop_machine() {
  validate_machine || return 1
  case "$(jq -er .state <<<"$details")" in Shutdown|ShuttingDown) return 0 ;; esac
  gh_api --silent -X POST "user/codespaces/$name/stop"
}
if [[ "$action" == stop || "$action" == reap ]]; then
  cleanup_run=${GITHUB_RUN_ID:?}; head=${PREVIEW_LIVE_HEAD:?}
  if [[ "$action" == reap ]]; then cleanup_run=${PREVIEW_LIVE_REAP_RUN_ID:?}; expires=${PREVIEW_LIVE_EXPIRES_AT:?}; fi
  marker="$(derive_marker "$cleanup_run" "$head")"
  [[ -z "${PREVIEW_LIVE_MARKER:-}" || "$PREVIEW_LIVE_MARKER" == "$marker" ]] || exit 2
  if [[ "$action" == reap ]]; then check_expired_reservation; fi
  preview_verify_token >&2
  name="$(list_matching)"
  [[ -z "$name" ]] && exit 0
  [[ "$name" =~ ^[a-z0-9-]+$ && ( -z "${PREVIEW_LIVE_CODESPACE:-}" || "$PREVIEW_LIVE_CODESPACE" == "$name" ) ]] || exit 1
  stop_machine
  exit
fi

pr=${PREVIEW_LIVE_PR:?}; head=${PREVIEW_LIVE_HEAD:?}; tree=${PREVIEW_LIVE_TREE:?}
run=${GITHUB_RUN_ID:?}; expires=${PREVIEW_LIVE_EXPIRES_AT:?}; archive=${PREVIEW_LIVE_ARCHIVE:?}
checksum=${PREVIEW_LIVE_ARCHIVE_SHA256:?}; control=${GITHUB_SHA:?}
fixture="$script_dir/fixtures/preview-live/one-real-flight.json"
fixture_sha=${PREVIEW_LIVE_FIXTURE_SHA256:?}
[[ "${GITHUB_RUN_ATTEMPT:?}" == 1 && "${PREVIEW_LIVE_RESERVATION_RUN_ID:?}" == "$run" &&
   "${PREVIEW_LIVE_REVIEWED_HEAD:?}" == "$head" && "$pr" =~ ^[1-9][0-9]{0,8}$ &&
   "$run" =~ ^[1-9][0-9]{0,15}$ && "$expires" =~ ^[1-9][0-9]{0,11}$ &&
   "$head" =~ ^[a-f0-9]{40}$ && "$tree" =~ ^[a-f0-9]{40}$ && "$control" =~ ^[a-f0-9]{40}$ &&
   "$fixture_sha" =~ ^[a-f0-9]{64}$ && -f "$archive" && -f "$fixture" ]] || exit 2
[[ "$(sha256sum <"$fixture" | cut -d' ' -f1)" == "$fixture_sha" ]] || exit 2
validate_fixture "$fixture"
check_fixture_window "$fixture" "$expires" "$(date +%s)"
[[ "$live_key" =~ ^[A-Za-z0-9._~+/=-]{12,512}$ ]] || exit 2
[[ "$(git rev-parse HEAD)" == "$control" ]] || exit 1
check_time() { local now; now="$(date +%s)"; (( expires - now >= 25 && expires - now <= 900 )); }
check_pr() {
  local data git_tree
  data="$(gh_control "repos/$repo/pulls/$pr")" || return 1
  jq -e --arg repo "$repo" --arg head "$head" '
    .state == "open" and .base.repo.full_name == $repo and .base.ref == "main" and
    .head.repo.full_name == $repo and .head.sha == $head and any(.labels[]; .name == "preview-live")
  ' <<<"$data" >/dev/null || return 1
  git_tree="$(gh_control "repos/$repo/git/commits/$head" --jq .tree.sha)" || return 1
  [[ "$git_tree" == "$tree" ]]
}
check_time
verify_bundle "$archive" "$checksum" "$head"
preview_verify_token >&2
check_pr
marker="$(derive_marker "$run" "$head")"
existing="$(list_matching)"
[[ -z "$existing" ]] || exit 1
check_time && check_pr
name=''
failed_reap() {
  local rc=$? found
  trap - EXIT INT TERM
  (( rc != 0 )) || exit 0
  if [[ -z "$name" ]]; then
    # A transport error can follow successful creation. Never create again.
    found="$(list_matching)" || found=''
    if [[ "$found" =~ ^[a-z0-9-]+$ ]]; then name="$found"; fi
  fi
  if [[ -z "$name" ]] || ! stop_machine; then
    echo "Live preview creation or stop could not be verified; check its unique dedicated Codespace marker." >&2
  fi
  exit "$rc"
}
trap failed_reap EXIT
trap 'exit 143' TERM
trap 'exit 130' INT
# No fallback, adoption or restart: one fresh private 2-core machine.
name="$(gh_api -X POST "repos/$repo/codespaces" -f ref="$control" -f machine=basicLinux32gb \
  -f devcontainer_path="$config" -f display_name="$marker" -f geo=EuropeWest \
  -F idle_timeout_minutes=5 -F retention_period_minutes=60 -F multi_repo_permissions_opt_out=true --jq .name)"
remote() {
  timeout -k 4 "${2:-45}" gh codespace ssh -c "$name" -- -T -o BatchMode=yes -o ForwardAgent=no -o ConnectTimeout=10 "$1" 2>/dev/null
}
upload() {
  local file=$1 target=$2 hash
  hash="$(sha256sum <"$file")"; hash=${hash%% *}
  [[ "$target" =~ ^/tmp/tv-live-[0-9]+\.(sh|tar\.gz|verify\.sh|fixture\.json)$ ]] || return 1
  remote "set -eu; umask 077; stage=\$(mktemp '$target.XXXXXX'); trap 'rm -f -- \"\$stage\"' EXIT; cat >\"\$stage\"; printf '%s  %s\\n' '$hash' \"\$stage\" | sha256sum --check --status; mv -T -- \"\$stage\" '$target'" 180 <"$file"
}
deadline=$((SECONDS + 180))
while (( SECONDS < deadline )); do
  check_time
  if validate_machine && [[ "$(jq -er .state <<<"$details")" == Available ]]; then break; fi
  sleep 5
done
validate_machine
[[ "$(jq -er .state <<<"$details")" == Available ]]
remote "test \"\$(id -un)\" = dev && test \"\$(cat /opt/tripventory-preview-runtime-version)\" = runtime-v3 && test \"\$(git -C /workspaces/${repo#*/} rev-parse HEAD)\" = '$control'" </dev/null
private_base() {
  timeout 20 gh codespace ports -c "$name" --json sourcePort,visibility,browseUrl 2>/dev/null |
    jq -er '[.[] | select((.sourcePort|tonumber) == 8081 and (.visibility|ascii_downcase) == "private") | .browseUrl] |
      if length == 1 then .[0] else error("Expected one private Web port") end'
}
base="$(private_base)"; base=${base%/}
[[ "$base" == "https://$name-8081.app.github.dev" ]]
runtime="/tmp/tv-live-$run.sh"; incoming="/tmp/tv-live-$run.tar.gz"; verify="/tmp/tv-live-$run.verify.sh"
remote_fixture="/tmp/tv-live-$run.fixture.json"
upload "$script_dir/preview-live-runtime.sh" "$runtime"
upload "$script_dir/preview-runtime.sh" "$verify"
upload "$archive" "$incoming"
upload "$fixture" "$remote_fixture"
printf -v args '%q ' "$run" "$expires" "$pr" "$head" "$fixture_sha"
remote "bash $runtime prepare $args $incoming $remote_fixture" 210 </dev/null
check_time && check_pr && validate_machine
[[ "$(private_base | sed 's:/$::')" == "$base" ]]
check_fixture_window "$fixture" "$expires" "$(date +%s)"
# The key is shell-local, never an exported controller env or an argument, and SSH is PTY-free.
scope="$(printf '%s\n' "$live_key" "$ai_key" | remote "bash $runtime launch $args" 180)"
unset live_key ai_key
[[ "$scope" =~ ^/preview/p$pr-$head-[a-f0-9]{32}$ ]]
key_fingerprint="$(remote "cat \"\$HOME/.tripventory-live-$run/bundle/backend-key\"" </dev/null)"
[[ "$key_fingerprint" =~ ^[a-f0-9]{64}$ ]]
[[ "$(remote "TRIPVENTORY_PREVIEW_HOME=\$HOME/.tripventory-live-$run bash $verify verify-https $pr $head $key_fingerprint $base" 50 </dev/null)" == "$scope" ]]
check_time && check_pr && validate_machine
[[ "$(private_base | sed 's:/$::')" == "$base" ]]
printf 'url=%s\ncodespace=%s\nmarker=%s\nexpires_at=%s\n' "$base$scope/" "$name" "$marker" "$expires" >>"${GITHUB_OUTPUT:?}"
