#!/usr/bin/env bash
# Trusted control plane. All mutating invocations share a non-cancelling Actions job lock.
# No PAT is sent into the Codespace or untrusted build. Native stop remains the fastest manual option.
set -euo pipefail
source "$(dirname "$0")/preview-request.sh"
repo=${GITHUB_REPOSITORY:?}
mode=${PREVIEW_MODE:?}
[[ -n "${GH_TOKEN:-}" ]] || { echo "Configure PREVIEW_CODESPACES_TOKEN in the tripventory-preview environment." >&2; exit 1; }
display='Tripventory Preview Lite'
config='.devcontainer/preview/devcontainer.json'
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
list="$(gh api --paginate "repos/$repo/codespaces?per_page=100" --jq '.codespaces[] | select(.display_name == "Tripventory Preview Lite" or (.display_name | test("^TV Preview [0-9]+[.][0-9]+ [a-f0-9]{12}$"))) | .name')"
mapfile -t names < <(printf '%s\n' "$list" | sed '/^$/d')
(( ${#names[@]} <= 1 )) || { echo "Multiple managed Codespaces found; stop/delete duplicates first." >&2; exit 1; }
name=${names[0]:-}
details=''
validate_managed() {
  [[ "$name" =~ ^[a-z0-9-]+$ ]] || return 1
  details="$(gh api "user/codespaces/$name")" || return 1
  jq -e --arg repo "$repo" --arg config "$config" --arg display "$display" --arg re "$marker_re" '
    .repository.full_name == $repo and .devcontainer_path == $config and
    (.display_name == $display or (.display_name | test($re))) and .machine.cpus == 2' <<<"$details" >/dev/null
}
stop_managed() {
  local status
  validate_managed || { echo "Refusing to stop a non-managed Codespace." >&2; return 1; }
  status="$(jq -er .state <<<"$details")"
  case "$status" in Shutdown|ShuttingDown) ;; *) gh codespace stop -c "$name" ;; esac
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
  ref=${PREVIEW_DEFAULT_BRANCH:?}
  machine="$(gh api "repos/$repo/codespaces/machines?ref=$ref" |
    jq -er '.machines | map(select(.cpus == 2)) | sort_by(.storage_in_bytes) | first.name // error("No 2-core machine available")')"
  name="$(gh api -X POST "repos/$repo/codespaces" -f ref="$ref" -f machine="$machine" \
    -f devcontainer_path="$config" -f display_name="$marker" -f geo=EuropeWest \
    -F idle_timeout_minutes=5 -F retention_period_minutes=4320 -F multi_repo_permissions_opt_out=true --jq .name)"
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
remote() { gh codespace ssh -c "$name" -- -o BatchMode=yes "$1"; }
remote 'mkdir -p /home/dev/.tripventory-preview'
ports="$(gh codespace ports -c "$name" --json sourcePort,visibility)"
if jq -e 'any(.[]; (.sourcePort|tonumber) == 8081)' <<<"$ports" >/dev/null; then
  gh codespace ports visibility 8081:private -c "$name"
fi
script="/tmp/tripventory-preview-runtime-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT.sh"
gh codespace cp -c "$name" "$(dirname "$0")/preview-runtime.sh" "remote:$script"
args="$pr $sha $key"
scope=''
if scope="$(remote "bash $script check $args")"; then
  echo "Exact requested revision already running."
else
  incoming=-
  if ! remote "bash $script cached $args"; then
    if [[ "$mode" == preview-probe ]]; then
      remote "rm -f $script" || true
      stop_managed
      printf 'miss=true\n' >>"$GITHUB_OUTPUT"
      exit 0
    fi
    incoming="/home/dev/.tripventory-preview/incoming-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT.tar.gz"
    gh codespace cp -c "$name" "$PREVIEW_ARCHIVE" "remote:$incoming"
  fi
  check_request
  remote "bash $script deploy $args $incoming"
  scope="$(remote "bash $script check $args")"
fi
[[ "$scope" =~ ^/preview/p$pr-$sha-[a-f0-9]{32}$ ]] || { echo "Invalid preview session path." >&2; exit 1; }
gh codespace ports visibility 8081:private -c "$name"
url="$(gh codespace ports -c "$name" --json sourcePort,visibility,browseUrl |
  jq -er '.[] | select((.sourcePort|tonumber) == 8081 and (.visibility|ascii_downcase) == "private") | .browseUrl')"
[[ "$url" == "https://$name-8081.app.github.dev" || "$url" == "https://$name-8081.app.github.dev/" ]] ||
  { echo "Expected a private forwarded HTTPS URL." >&2; exit 1; }
[[ "$(remote "bash $script check $args && rm -f $script")" == "$scope" ]]
check_request
# Persist lease identity outside the VM. Expiry compares the exact marker without SSH or wake-up.
[[ "$(gh api -X PATCH "user/codespaces/$name" -f display_name="$marker" --jq .display_name)" == "$marker" ]]
preview_cancel_older_requests || true
printf 'url=%s\nexpires_at=%s\ncodespace=%s\nmarker=%s\n' "${url%/}$scope/" "$(( $(date +%s) + 1800 ))" "$name" "$marker" >>"$GITHUB_OUTPUT"
