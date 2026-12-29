#!/usr/bin/env bash
# Run once from a trusted owner machine with gh, openssl and JDK 21.
set -euo pipefail
umask 077
repo=mkordas/tripventory
dir="$HOME/.tripventory/phone"
client=${1:?Pass the test web OAuth client ID}
[[ "$client" =~ ^[0-9]+-[a-zA-Z0-9_-]+\.apps\.googleusercontent\.com$ ]]
# Create a restricted environment only when missing. Preserve existing rules.
names=$(gh api --paginate "repos/$repo/environments?per_page=100" --jq '.environments[].name')
if ! grep -Fxq android-phone <<< "$names"; then
  echo '{"deployment_branch_policy":{"protected_branches":false,"custom_branch_policies":true}}' |
    gh api -X PUT "repos/$repo/environments/android-phone" --input - --silent
  gh api -X POST "repos/$repo/environments/android-phone/deployment-branch-policies" -f name=main -f type=branch --silent
fi
gh api "repos/$repo/environments/android-phone" |
  jq -e '.deployment_branch_policy.custom_branch_policies == true' >/dev/null
gh api "repos/$repo/environments/android-phone/deployment-branch-policies" |
  jq -e '.total_count == 1 and .branch_policies[0].name == "main" and .branch_policies[0].type == "branch"' >/dev/null
mkdir -p "$dir"
cd "$dir"
existing=$(gh secret list -R "$repo" --env android-phone --json name --jq '.[].name')
pin=$(gh variable list -R "$repo" --env android-phone --json name,value --jq '.[] | select(.name=="PHONE_CERT_SHA256") | .value')
if [[ ! -e phone.p12 && ! -e password ]]; then
  if [[ -n "$pin" ]] || grep -Eq '^PHONE_(KEYSTORE_B64|PASSWORD)$' <<< "$existing"; then
    echo "Restore the original phone key backup before continuing." >&2
    exit 1
  fi
  openssl rand -hex 32 > password
  keytool -genkeypair -alias phone -keyalg RSA -keysize 3072 -validity 10000 \
    -dname CN=TripventoryPhone -keystore phone.p12 -storetype PKCS12 -storepass:file password
fi
keytool -list -v -keystore phone.p12 -storepass:file password -alias phone
fingerprint=$(keytool -exportcert -alias phone -keystore phone.p12 -storepass:file password |
  openssl dgst -sha256 -r | cut -d' ' -f1)
[[ "$fingerprint" =~ ^[0-9a-f]{64}$ ]]
if [[ -z "$pin" ]]; then
  if grep -Eq '^PHONE_(KEYSTORE_B64|PASSWORD)$' <<< "$existing"; then
    echo "Existing signer without a recorded fingerprint. Verify it manually." >&2
    exit 1
  fi
  gh variable set PHONE_CERT_SHA256 -R "$repo" --env android-phone --body "$fingerprint"
elif [[ "$fingerprint" != "$pin" ]]; then
  echo "Wrong Android signing certificate. Restore the original backup." >&2
  exit 1
fi
base64 < phone.p12 | tr -d '\n' | gh secret set PHONE_KEYSTORE_B64 -R "$repo" --env android-phone
tr -d '\n' < password | gh secret set PHONE_PASSWORD -R "$repo" --env android-phone
gh variable set TEST_GOOGLE_CLIENT -R "$repo" --env android-phone --body "$client"
gh variable set PHONE_APK_ENABLED -R "$repo" --body true
gh workflow run android-sideload.yml --ref main -R "$repo"
