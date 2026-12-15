#!/usr/bin/env bash
# Trusted preview comment publisher. Never publish a superseded request.
set -euo pipefail
source "$(dirname "$0")/preview-request.sh"
rc=0; preview_current_request || rc=$?
if (( rc == 3 )); then echo "Skipping stale preview comment."; exit 0; fi
(( rc == 0 )) || exit 1
run_url="$GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID"
if [[ "$LABEL" == preview && -n "$URL" && "$EXPIRES_AT" =~ ^[0-9]+$ ]]; then
  deadline="$(date -u -d "@$EXPIRES_AT" '+%H:%M UTC')"
  body="**[Open Preview]($URL)** · **[Manage / stop now](https://github.com/codespaces)**

Requested PR head: **$PREVIEW_SHA** · effective revision: **$SHA** (may include the verified test merge with main) · artifact: $SOURCE · idle: 5 min · automatic stop requested at $deadline.

Native CLI stop: gh codespace stop -c $CODESPACE

Re-add **preview** to deploy or extend. Add **preview-stop** to request shutdown. Older links are scoped to their original app instance and cannot access a replacement database. Open promptly while signed in to GitHub; if the machine idles out, request a new preview."
elif [[ "$STOP_RESULT" == success && "$LABEL" == preview-stop ]]; then
  body="**Shared preview stop requested.** [Manage Codespaces](https://github.com/codespaces). Add **preview** to request it again."
else
  body="**Preview request failed or was superseded.** [Inspect the run]($run_url). No ready link is published. Check the failed step for the specific reason. If cleanup failed, [stop the managed machine manually](https://github.com/codespaces) before retrying."
fi
body="$(printf '<!-- tripventory-preview -->\n%s\n\n[Request run](%s)' "$body" "$run_url")"
comment="$(gh api --paginate "repos/$GITHUB_REPOSITORY/issues/$PREVIEW_PR/comments?per_page=100" \
  --jq '.[] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- tripventory-preview -->"))) | .id' | tail -n 1)"
# All acknowledgement, inline and fallback writes share the control lock.
# Recheck after the comment lookup, before writing.
rc=0; preview_current_request || rc=$?
if (( rc == 3 )); then echo "Skipping stale preview comment."; exit 0; fi
(( rc == 0 )) || exit 1
if [[ -n "$comment" ]]; then
  gh api --silent -X PATCH "repos/$GITHUB_REPOSITORY/issues/comments/$comment" -f body="$body"
else
  gh api --silent -X POST "repos/$GITHUB_REPOSITORY/issues/$PREVIEW_PR/comments" -f body="$body"
fi
