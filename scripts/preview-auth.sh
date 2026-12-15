#!/usr/bin/env bash
# Validate the actual environment credential, not its name or the owner's recollection.
# Never print credentials, raw API bodies, or unfiltered HTTP headers.
preview_verify_token() {
  local owner scopes response
  case "${GH_TOKEN:-}" in
    ghp_*) ;;
    github_pat_*) echo "::error::PREVIEW_CODESPACES_TOKEN is fine-grained. This SSH controller requires an owner classic PAT with codespace scope. Update the environment secret; no machine was started." >&2; return 1 ;;
    *) echo "::error::PREVIEW_CODESPACES_TOKEN must be a GitHub classic PAT (ghp_ prefix), with codespace scope. Update the environment secret; no machine was started." >&2; return 1 ;;
  esac
  owner="$(timeout 20 gh api user --jq .login 2>/dev/null)" || {
    echo "::error::Preview token cannot authenticate as a GitHub user; check expiration and secret." >&2; return 1;
  }
  [[ "$owner" == "${GITHUB_REPOSITORY_OWNER:?}" ]] || {
    echo "::error::Preview token does not belong to the repository owner." >&2; return 1;
  }
  response="$(timeout 20 gh api --include user 2>/dev/null)" || {
    echo "::error::Could not verify token scopes." >&2; return 1;
  }
  scopes="$(printf '%s\n' "$response" | awk 'tolower($0) ~ /^x-oauth-scopes:/ {sub(/^[^:]*:/,""); print; exit} /^\r?$/ {exit}' | tr -d '[:space:]')"
  [[ ",$scopes," == *,codespace,* ]] || {
    echo "::error::Classic PAT does not have the full codespace scope. Check it in https://github.com/settings/tokens and update PREVIEW_CODESPACES_TOKEN." >&2; return 1;
  }
  echo "Preview credential verified: owner classic PAT with codespace scope."
}
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  set -euo pipefail
  unset GH_DEBUG
  preview_verify_token
  timeout 20 gh api --silent "repos/${GITHUB_REPOSITORY:?}/codespaces?per_page=1"
  echo "Repository Codespaces list access verified. No machine was allocated or started."
fi
