#!/usr/bin/env bash
# Run once from a trusted owner machine with gh, openssl and JDK 21.
set -euo pipefail
umask 077
repo=mkordas/tripventory
dir="$HOME/.tripventory/phone"
client=${1:?Pass the test web OAuth client ID}
[[ "$client" =~ ^[0-9]+-[a-zA-Z0-9_-]+\.apps\.googleusercontent\.com$ ]]
# Require a main-only environment before uploading any signing material.
gh api "repos/$repo/environments/android-phone/deployment-branch-policies" |
  jq -e '.total_count == 1 and .branch_policies[0].name == "main" and .branch_policies[0].type == "branch"' >/dev/null
mkdir -p "$dir"
cd "$dir"
if [[ ! -e phone.p12 && ! -e password ]]; then
  openssl rand -hex 32 > password
  keytool -genkeypair -alias phone -keyalg RSA -keysize 3072 -validity 10000 \
    -dname CN=TripventoryPhone -keystore phone.p12 -storetype PKCS12 -storepass:file password
fi
keytool -list -v -keystore phone.p12 -storepass:file password -alias phone
base64 < phone.p12 | tr -d '\n' | gh secret set PHONE_KEYSTORE_B64 -R "$repo" --env android-phone
tr -d '\n' < password | gh secret set PHONE_PASSWORD -R "$repo" --env android-phone
gh variable set TEST_GOOGLE_CLIENT -R "$repo" --env android-phone --body "$client"
gh variable set PHONE_APK_ENABLED -R "$repo" --body true
gh workflow run android-sideload.yml --ref main -R "$repo"
