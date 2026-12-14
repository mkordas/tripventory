#!/usr/bin/env bash
# Trusted default-branch orchestration only. The personal token never goes into a build or a remote shell.
set -euo pipefail
repo=${GITHUB_REPOSITORY:?}
mode=${PREVIEW_MODE:?}
[[ -n "${GH_TOKEN:-}" ]] || { echo "Configure PREVIEW_CODESPACES_TOKEN in the tripventory-preview environment." >&2; exit 1; }
display='Tripventory Preview Lite'
config='.devcontainer/preview/devcontainer.json'
list="$(gh api --paginate "repos/$repo/codespaces?per_page=100" --jq '.codespaces[] | select(.display_name == "Tripventory Preview Lite") | .name')"
mapfile -t names < <(printf '%s\n' "$list" | sed '/^$/d')
(( ${#names[@]} <= 1 )) || { echo "Multiple managed Codespaces found; stop/delete duplicates first." >&2; exit 1; }
name=${names[0]:-}
validate_managed() {
  [[ "$name" =~ ^[a-z0-9-]+$ ]] || return 1
  gh api "user/codespaces/$name" |
    jq -e --arg repo "$repo" --arg config "$config" --arg display "$display" '
      .repository.full_name == $repo and .devcontainer_path == $config and
      .display_name == $display and .machine.cpus == 2 and .idle_timeout_minutes <= 10' >/dev/null
}
if [[ "$mode" == preview-stop ]]; then
  if [[ -n "$name" ]]; then
    validate_managed || { echo "Refusing to stop a non-managed Codespace." >&2; exit 1; }
    status="$(gh api "user/codespaces/$name" --jq .state)"
    case "$status" in
      Shutdown|ShuttingDown) ;;
      *) gh codespace stop -c "$name" ;;
    esac
  fi
  echo "Managed preview stop requested (or already stopped)."
  exit 0
fi
[[ "$mode" == preview ]] || exit 2
pr=${PREVIEW_PR:?}; sha=${PREVIEW_SHA:?}; key=${PREVIEW_BACKEND_KEY:?}
[[ "$pr" =~ ^[0-9]+$ && "$sha" =~ ^[a-f0-9]{40}$ && "$key" =~ ^[a-f0-9]{64}$ ]] || exit 2
[[ -f "${PREVIEW_ARCHIVE:?}" ]] || exit 1
if [[ -z "$name" ]]; then
  ref=${PREVIEW_DEFAULT_BRANCH:?}
  machine="$(gh api "repos/$repo/codespaces/machines?ref=$ref" |
    jq -er '.machines | map(select(.cpus == 2)) | sort_by(.storage_in_bytes) | first.name // error("No 2-core machine available")')"
  name="$(gh api -X POST "repos/$repo/codespaces" -f ref="$ref" -f machine="$machine" \
    -f devcontainer_path="$config" -f display_name="$display" -f geo=EuropeWest \
    -F idle_timeout_minutes=5 -F retention_period_minutes=4320 -F multi_repo_permissions_opt_out=true --jq .name)"
fi
[[ "$name" =~ ^[a-z0-9-]+$ ]] || { echo "No valid Codespace name returned." >&2; exit 1; }
# Fail closed on unexpected manually renamed/reconfigured Codespaces.
validate_managed || { echo "Unexpected managed Codespace configuration." >&2; exit 1; }
# GitHub only supports changing the idle timeout at creation. Do not silently use an older 10-minute instance.
idle="$(gh api "user/codespaces/$name" --jq .idle_timeout_minutes)"
[[ "$idle" == 5 ]] || {
  gh codespace stop -c "$name" || true
  echo "Managed Codespace must have a 5-minute timeout. Delete the stopped old instance in https://github.com/codespaces and request preview again." >&2
  exit 1
}
trap 'rc=$?; if (( rc != 0 )); then gh codespace stop -c "$name" || true; fi; exit "$rc"' EXIT
remote() { gh codespace ssh -c "$name" -- -o BatchMode=yes "$1"; }
remote 'mkdir -p /home/dev/.tripventory-preview'
# Ports start private; enforce that again before and after bringing up the demo.
ports="$(gh codespace ports -c "$name" --json sourcePort,visibility)"
if jq -e 'any(.[]; (.sourcePort|tonumber) == 8081)' <<<"$ports" >/dev/null; then
  gh codespace ports visibility 8081:private -c "$name"
fi
script="/tmp/tripventory-preview-runtime-$GITHUB_RUN_ID.sh"
gh codespace cp -c "$name" "$(dirname "$0")/preview-runtime.sh" "remote:$script"
args="$pr $sha $key"
if scope="$(remote "bash $script check $args")"; then
  echo "Exact requested revision already running."
else
  incoming=-
  if ! remote "bash $script cached $args"; then
    incoming="/home/dev/.tripventory-preview/incoming-$GITHUB_RUN_ID.tar.gz"
    gh codespace cp -c "$name" "$PREVIEW_ARCHIVE" "remote:$incoming"
  fi
  remote "bash $script deploy $args $incoming"
  scope="$(remote "bash $script check $args")"
fi
[[ "$scope" =~ ^/preview/p$pr-$sha-[a-f0-9]{32}$ ]] ||
  { echo "Invalid preview session path." >&2; exit 1; }
gh codespace ports visibility 8081:private -c "$name"
url="$(gh codespace ports -c "$name" --json sourcePort,visibility,browseUrl |
  jq -er '.[] | select((.sourcePort|tonumber) == 8081 and (.visibility|ascii_downcase) == "private") | .browseUrl')"
[[ "$url" == "https://$name-8081.app.github.dev" || "$url" == "https://$name-8081.app.github.dev/" ]] ||
  { echo "Expected a private forwarded HTTPS URL." >&2; exit 1; }
[[ "$(remote "bash $script check $args && rm -f $script")" == "$scope" ]]
printf 'url=%s\nexpires_at=%s\ncodespace=%s\n' "${url%/}$scope/" "$(( $(date +%s) + 1800 ))" "$name" >>"$GITHUB_OUTPUT"
