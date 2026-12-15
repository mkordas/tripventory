#!/usr/bin/env bash
# Trusted control plane. All mutating invocations share a non-cancelling Actions job lock.
# No PAT is sent into the Codespace or untrusted build. Native stop remains the fastest manual option.
set -euo pipefail
unset GH_DEBUG
source "$(dirname "$0")/preview-request.sh"
source "$(dirname "$0")/preview-auth.sh"
repo=${GITHUB_REPOSITORY:?}
mode=${PREVIEW_MODE:?}
[[ -n "${GH_TOKEN:-}" ]] || { echo "Configure PREVIEW_CODESPACES_TOKEN in the tripventory-preview environment." >&2; exit 1; }
display='Tripventory Preview Lite'
config='.devcontainer/preview-cached/devcontainer.json'
legacy_config='.devcontainer/preview/devcontainer.json'
image="ghcr.io/$repo-preview:runtime-v3"
marker_re='^TV Preview [0-9]+[.][0-9]+ [a-f0-9]{12}$'
check_request() {
  local rc=0
  preview_current_request || rc=$?
  case "$rc" in
    0) return 0 ;;
    3) echo "Superseded by a newer explicit request."; return 3 ;;
    *) echo "Cannot establish latest request; refusing to mutate Codespaces." >&2; return 2 ;;
  esac
}
if [[ "$mode" != preview-expire ]]; then
  rc=0; check_request || rc=$?
  if (( rc == 3 )); then printf 'superseded=true\n' >>"$GITHUB_OUTPUT"; exit 0; fi
  (( rc == 0 )) || exit 1
fi
preview_verify_token
list="$(gh api --paginate "repos/$repo/codespaces?per_page=100" --jq '.codespaces[] | select(.display_name == "Tripventory Preview Lite" or (.display_name | test("^TV Preview [0-9]+[.][0-9]+ [a-f0-9]{12}$"))) | .name')"
mapfile -t names < <(printf '%s\n' "$list" | sed '/^$/d')
(( ${#names[@]} <= 1 )) || { echo "Multiple managed Codespaces found; stop/delete duplicates first." >&2; exit 1; }
name=${names[0]:-}
details=''
validate_managed() {
  [[ "$name" =~ ^[a-z0-9-]+$ ]] || return 1
  details="$(gh api "user/codespaces/$name")" || return 1
  jq -e --arg repo "$repo" --arg config "$config" --arg legacy "$legacy_config" --arg display "$display" --arg re "$marker_re" '
    .repository.full_name == $repo and (.devcontainer_path == $config or .devcontainer_path == $legacy) and
    (.display_name == $display or (.display_name | test($re))) and .machine.cpus == 2' <<<"$details" >/dev/null
}
stop_managed() {
  local status
  validate_managed || { echo "Refusing to stop a non-managed Codespace." >&2; return 1; }
  status="$(jq -er .state <<<"$details")"
  case "$status" in
    Shutdown|ShuttingDown) ;;
    *) if ! gh api --silent -X POST "user/codespaces/$name/stop"; then
         echo "::error::Could not stop the managed Codespace. Stop it manually at https://github.com/codespaces. Classic PAT requires codespace; fine-grained requires Codespaces lifecycle admin (write)." >&2
         # The verified token may still be denied by account policy or the service.
         return 1
       fi ;;
  esac
}
if [[ "$mode" == preview-stop || "$mode" == preview-expire ]]; then
  if [[ -n "$name" ]]; then
    validate_managed || exit 1
    if [[ "$mode" == preview-expire ]]; then
      [[ "$name" == "${PREVIEW_EXPECTED_CODESPACE:?}" &&
        "$(jq -er .display_name <<<"$details")" == "${PREVIEW_EXPECTED_MARKER:?}" ]] || {
        echo "Lease no longer owns this Codespace; no stop."; exit 0;
      }
    else
      rc=0; check_request || rc=$?
      if (( rc == 3 )); then printf 'superseded=true\n' >>"$GITHUB_OUTPUT"; exit 0; fi
      (( rc == 0 )) || exit 1
    fi
    stop_managed
  fi
  if [[ "$mode" == preview-stop ]]; then preview_cancel_older_requests || true; fi
  echo "Managed preview stop requested (or already stopped)."
  exit 0
fi
[[ "$mode" == preview || "$mode" == preview-probe ]] || exit 2
pr=${PREVIEW_PR:?}; sha=${PREVIEW_SHA:?}; key=${PREVIEW_BACKEND_KEY:?}
[[ "$pr" =~ ^[0-9]+$ && "$sha" =~ ^[a-f0-9]{40}$ && "$key" =~ ^[a-f0-9]{64}$ ]] || exit 2
marker="TV Preview $GITHUB_RUN_ID.$GITHUB_RUN_ATTEMPT ${sha:0:12}"
if [[ -n "$name" ]]; then
  validate_managed || { echo "Unexpected managed Codespace configuration." >&2; exit 1; }
  if [[ "$(jq -er .devcontainer_path <<<"$details")" != "$config" ]]; then
    echo "::error::Legacy managed Codespace uses the old locally built image. Stop/delete it at https://github.com/codespaces before requesting the prebuilt preview." >&2
    exit 1
  fi
fi
if [[ "$mode" == preview-probe ]]; then
  # An external marker is a hint, never a proof. Avoid waking the VM for a known different revision.
  if [[ -z "$name" ]]; then printf 'miss=true\n' >>"$GITHUB_OUTPUT"; exit 0; fi
  validate_managed || exit 1
  previous="$(jq -er .display_name <<<"$details")"
  if [[ "$previous" != *" ${sha:0:12}" ]]; then printf 'miss=true\n' >>"$GITHUB_OUTPUT"; exit 0; fi
else
  [[ -f "${PREVIEW_ARCHIVE:?}" ]] || exit 1
fi
rc=0; check_request || rc=$?
if (( rc == 3 )); then printf 'superseded=true\n' >>"$GITHUB_OUTPUT"; exit 0; fi
(( rc == 0 )) || exit 1
if [[ -z "$name" ]]; then
  echo "Checking prebuilt runtime image $image before allocating compute."
  if ! timeout 30 docker manifest inspect "$image" >/dev/null; then
    echo "::error::Runtime image is unavailable to anonymous pulls. Publish the Preview runtime image workflow and make the runtime-only GHCR package public; no Codespace was allocated." >&2
    exit 1
  fi
  ref=${PREVIEW_DEFAULT_BRANCH:?}
  # The repository machine-discovery endpoint requires broader repository rights
  # than a codespace-only classic PAT. Pin the standard 2-core machine instead.
  machine=basicLinux32gb
  echo "Creating Codespace ($machine) with prebuilt runtime image."
  if ! name="$(gh api -X POST "repos/$repo/codespaces" -f ref="$ref" -f machine="$machine" \
    -f devcontainer_path="$config" -f display_name="$marker" -f geo=EuropeWest \
    -F idle_timeout_minutes=5 -F retention_period_minutes=4320 -F multi_repo_permissions_opt_out=true --jq .name)"; then
    echo "::error::GitHub refused to create the requested 2-core Codespace. No fallback to a larger machine; inspect the API error above." >&2
    exit 1
  fi
fi
validate_managed || { echo "Unexpected managed Codespace configuration." >&2; exit 1; }
[[ "$(jq -er .idle_timeout_minutes <<<"$details")" == 5 ]] || {
  stop_managed || true
  echo "Delete the old stopped managed Codespace (non-5-minute timeout) and request again." >&2; exit 1;
}
# The lock prevents a newer job from acting until this one exits. On failure, stop rather than leave an orphan.
trap 'rc=$?; if (( rc != 0 )); then stop_managed || true; fi; exit "$rc"' EXIT
trap 'exit 143' TERM
trap 'exit 130' INT
check_request
# Explicitly observe provisioning rather than leaving gh ssh silent for five minutes.
# Do not SSH into a recovery/failed container; check the runtime marker too.
wait_available() {
  local deadline=$((SECONDS + 180)) state previous='' start_requested=false
  while (( SECONDS < deadline )); do
    validate_managed || return 1
    state="$(jq -er .state <<<"$details")"
    if [[ "$state" != "$previous" ]]; then
      echo "Codespace state: $state (elapsed ${SECONDS}s)" >&2
      previous=$state
    fi
    case "$state" in
      Available) return 0 ;;
      Shutdown)
        # A previous stop is asynchronous. Request start only once, after
        # ShuttingDown has actually completed; stale polls must not repeat it.
        if [[ "$start_requested" == false ]]; then
          check_request || return 1
          echo "Starting stopped Codespace." >&2
          if ! timeout -k 5 20 gh api --silent -X POST "user/codespaces/$name/start"; then
            echo "::error::GitHub refused to restart the managed Codespace." >&2
            return 1
          fi
          start_requested=true
        fi
        sleep 5 ;;
      Failed|Deleted|Archived|Unavailable) echo "::error::Codespace entered $state. Inspect its creation log in https://github.com/codespaces." >&2; return 1 ;;
      *) sleep 5 ;;
    esac
    check_request || return 1
  done
  echo "::error::Codespace did not become Available within 180 seconds. Inspect its creation log at https://github.com/codespaces." >&2
  return 1
}
wait_available
echo "Connecting to prebuilt runtime."
remote() { timeout -k 5 "${2:-90}" gh codespace ssh -c "$name" -- -T -o BatchMode=yes -o ConnectTimeout=15 "$1" </dev/null; }
# Use an unallocated PTY-free SSH channel, not gh codespace cp: its shell
# quoting is incompatible with modern scp's default SFTP transport.
upload() {
  local source=$1 destination=$2 after=${3:-:} limit=${4:-120} digest command
  [[ -f "$source" && "$destination" =~ ^(/tmp/tripventory-preview-runtime-[0-9]+-[0-9]+\.sh|/home/dev/\.tripventory-preview/incoming-[0-9]+-[0-9]+\.tar\.gz)$ ]] || return 1
  digest="$(sha256sum <"$source")" || return 1
  digest=${digest%% *}
  [[ "$digest" =~ ^[a-f0-9]{64}$ ]] || return 1
  # The destination and digest are validated literals; never interpolate PR content.
  # A unique staged file is removed on failure, and only verified bytes are published.
  command="set -eu; umask 077; stage=\$(mktemp '${destination}.part.XXXXXX'); trap 'rm -f -- \"\$stage\"' EXIT; trap 'exit 1' HUP INT TERM; cat >\"\$stage\"; printf '%s  %s\\n' '$digest' \"\$stage\" | sha256sum --check --status; mv -fT -- \"\$stage\" '$destination'"
  # Only the trusted controller supplies the follow-up command.
  # set -e prevents execution after an unsuccessful checksum or rename.
  command="$command; $after"
  if ! timeout -k 5 "$limit" gh codespace ssh -c "$name" -- -T -o BatchMode=yes -o ConnectTimeout=15 "$command" <"$source"; then
    echo "::error::SSH transfer or integrity verification failed for ${destination##*/}, or the verified follow-up command failed." >&2
    return 1
  fi
}
# Report the transport failure separately from the remote image verification.
# No HTTP debug output or tunnel response bodies: those may contain credentials.
ssh_ready=false
identity_guard='if test "$(id -un)" = dev && test "$(cat /opt/tripventory-preview-runtime-version)" = runtime-v3 && mkdir -p /home/dev/.tripventory-preview; then echo RUNTIME_OK; else echo RUNTIME_MISMATCH; fi'
for attempt in 1 2 3; do
  check_request
  echo "SSH handshake attempt $attempt/3."
  if identity="$(timeout -k 5 25 gh codespace ssh -c "$name" -- -T -v -o BatchMode=yes -o ConnectTimeout=10 "$identity_guard" </dev/null)"; then
    [[ "$identity" == RUNTIME_OK ]] || {
      echo "::error::SSH handshake succeeded but the runtime image/user verification failed. Delete the old managed Codespace and retry." >&2
      exit 1
    }
    ssh_ready=true
    break
  fi
  if (( attempt < 3 )); then sleep 3; fi
done
if [[ "$ssh_ready" != true ]]; then
  echo "::error::GitHub CLI tunnel/SSH handshake failed before any Tripventory command ran." >&2
  # The CLI historically polls an internal API; this is a diagnostic only, never a deployment dependency.
  diag="$(timeout 15 gh api --include "user/codespaces/$name?internal=true&refresh=true" 2>&1 || true)"
  status="$(printf '%s\n' "$diag" | grep -m1 -oE 'HTTP/[0-9.]+ [0-9]{3}|HTTP [0-9]{3}' || true)"
  echo "Tunnel metadata HTTP status: ${status:-unavailable} (body withheld)." >&2
  echo "Inspect the Codespace creation log and GitHub service status. No app bundle was transferred." >&2
  exit 1
fi
ports="$(gh codespace ports -c "$name" --json sourcePort,visibility)"
if jq -e 'any(.[]; (.sourcePort|tonumber) == 8081 and (.visibility|ascii_downcase) != "private")' <<<"$ports" >/dev/null; then
  gh codespace ports visibility 8081:private -c "$name"
fi
script="/tmp/tripventory-preview-runtime-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT.sh"
args="$pr $sha $key"
echo "Installing runtime control script and inspecting exact revision."
# Inspect in the upload session. Deploy only after rechecking the owner request.
status="$(upload "$(dirname "$0")/preview-runtime.sh" "$script" "bash $script inspect $args")"
case "$status" in
  /preview/*)
    scope="$status"
    echo "Exact requested revision already running." ;;
  CACHED)
    check_request
    echo "Starting cached application and synthetic database."
    scope="$(remote "bash $script publish $args -" 210)" ;;
  MISS)
    if [[ "$mode" == preview-probe ]]; then
      # The same request can overwrite this tiny trusted script atomically.
      echo "Disk cache miss; keeping the same Codespace available for artifact lookup."
      printf 'miss=true\nprobe_active=true\n' >>"$GITHUB_OUTPUT"
      exit 0
    fi
    incoming="/home/dev/.tripventory-preview/incoming-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT.tar.gz"
    check_request
    echo "Transferring verified application bundle."
    upload "$PREVIEW_ARCHIVE" "$incoming"
    # The upload may take minutes. Never start a superseded request.
    check_request
    echo "Starting application and synthetic database."
    scope="$(remote "bash $script publish $args $incoming" 210)" ;;
  *) echo "::error::Unexpected runtime inspection result." >&2; exit 1 ;;
esac
[[ "$scope" =~ ^/preview/p$pr-$sha-[a-f0-9]{32}$ ]] || { echo "Invalid preview session path." >&2; exit 1; }
private_url() {
  gh codespace ports -c "$name" --json sourcePort,visibility,browseUrl |
    jq -er '.[] | select((.sourcePort|tonumber) == 8081 and (.visibility|ascii_downcase) == "private") | .browseUrl'
}
if ! url="$(private_url)"; then
  gh codespace ports visibility 8081:private -c "$name"
  url="$(private_url)"
fi
[[ "$url" == "https://$name-8081.app.github.dev" || "$url" == "https://$name-8081.app.github.dev/" ]] ||
  { echo "Expected a private forwarded HTTPS URL." >&2; exit 1; }
# Validate the actual authenticated HTTPS route, not merely localhost.
# The owner PAT stays on the controller; only the Codespace session token
# is used inside the VM, and no credentials or HTTP bodies are returned.
check_request
echo "Checking private forwarded HTTPS route."
[[ "$(remote "bash $script verify-https $args ${url%/} && rm -f $script" 60)" == "$scope" ]] || {
  echo "::error::Private HTTPS verification failed; no preview link will be published." >&2
  exit 1
}
check_request
# Persist lease identity outside the VM. Expiry compares the exact marker without SSH or wake-up.
[[ "$(gh api -X PATCH "user/codespaces/$name" -f display_name="$marker" --jq .display_name)" == "$marker" ]]
preview_cancel_older_requests || true
printf 'url=%s\nexpires_at=%s\ncodespace=%s\nmarker=%s\n' "${url%/}$scope/" "$(( $(date +%s) + 1800 ))" "$name" "$marker" >>"$GITHUB_OUTPUT"
