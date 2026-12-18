#!/usr/bin/env bash
# Admission for a future credentialed preview, not for the existing PR preview.
# Call from trusted main workflow code with trusted GitHub context and branch-tip
# identity. This is not artifact attestation and must not run from a PR checkout.
set -euo pipefail

deny() {
  printf '%s\n' 'Refusing credentialed preview: protected main identity was not established.' >&2
  exit 1
}

[[ ${GITHUB_EVENT_NAME:-} == workflow_dispatch &&
   ${GITHUB_REF:-} == refs/heads/main &&
   ${GITHUB_REF_PROTECTED:-} == true &&
   -n ${GITHUB_REPOSITORY_OWNER:-} &&
   ${GITHUB_ACTOR:-} == "$GITHUB_REPOSITORY_OWNER" &&
   ${GITHUB_TRIGGERING_ACTOR:-} == "$GITHUB_REPOSITORY_OWNER" ]] || deny

# Positional arguments must come from the trusted branch lookup and the fresh
# deployment source, never user inputs, manifests supplied by PRs, or caches.
[[ $# == 4 ]] || deny
main_sha=$1 main_tree=$2 deployment_sha=$3 deployment_tree=$4
[[ $main_sha =~ ^[0-9a-f]{40}$ &&
   $main_tree =~ ^[0-9a-f]{40}$ &&
   $main_sha == "${GITHUB_SHA:-}" &&
   $deployment_sha == "$main_sha" &&
   $deployment_tree == "$main_tree" ]] || deny
