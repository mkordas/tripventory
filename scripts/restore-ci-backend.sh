#!/usr/bin/env bash
# Optional Ready optimization. Keep partial downloads outside the checkout.
set -euo pipefail
[[ "$SOURCE_RUN" =~ ^[1-9][0-9]*$ && "$GITHUB_SHA" =~ ^[0-9a-f]{40}$ ]]
root=$(mktemp -d "$RUNNER_TEMP/ready-backend.XXXXXX")
gh run download "$SOURCE_RUN" --repo "$GITHUB_REPOSITORY" \
  --name web-e2e-revision --name web-e2e-backend-jar --dir "$root"
[[ "$(cat "$root/web-e2e-revision/web-e2e-revision.txt")" == "$GITHUB_SHA" ]]
shopt -s nullglob
jars=("$root"/web-e2e-backend-jar/backend-*.jar)
[[ ${#jars[@]} == 1 && -s "${jars[0]}" && ! -L "${jars[0]}" && "${jars[0]}" != *-plain.jar ]]
unzip -tq "${jars[0]}"
# A rerun could have replaced one of the two artifacts mid-download.
[[ "$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$SOURCE_RUN" --jq .run_attempt)" == 1 ]]
mkdir -p backend/build/libs
mv "${jars[0]}" backend/build/libs/
