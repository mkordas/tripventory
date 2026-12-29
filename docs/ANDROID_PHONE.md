# Personal Android builds

After the first successful push CI containing the workflow, create the GitHub
environment `android-phone` with selected deployment branches, only branch
`main`. On a trusted owner machine with GitHub CLI access to Actions settings,
JDK 21, jq and openssl, run
`bash scripts/android-phone-setup.sh WEB_CLIENT_ID` using the web client
accepted by the test service (TEST_GOOGLE_CLIENT). Back up both files under
~/.tripventory/phone securely. Always reuse this key. Register the printed
SHA-1 with package io.tripventory.app.phone as an Android OAuth client
in the same Google project. Losing the key requires uninstalling the app.

Open [Releases](https://github.com/mkordas/tripventory/releases) signed in
with write access. Download Tripventory.apk from the highest numbered
Tripventory Android draft. Keep drafts unpublished. Allow the browser to
install unknown apps, confirm installation and revoke that permission.
Repeat for updates. Anyone with repo write access can see drafts.
A public release tracker cannot see them. Download links are temporary.
Keep the latest successful draft when cleaning up older ones.

The workflow coalesces queued builds and picks the latest successful main
push by CI creation order and checks it is still an ancestor of main. A green revision from before the personal phone build was introduced is not signed. The unsigned and signed APKs must both declare the personal package and the exact selected CI run number, and must not be debuggable. Manual dispatch retries the same selection.
If asset upload fails after draft creation, delete only the incomplete draft
before retrying. Set PHONE_APK_ENABLED to false to pause builds.

The test service deploys independently. Health does not prove provider access.
Use synthetic data. Verify Google login, sync after restart, airport weather
(keyless Open-Meteo), Gemini import and speech, and flight lookup on device.
Check Cloud Run configuration and secret bindings for TRIPVENTORY_GEMINI_ENABLED
and TRIPVENTORY_GEMINI_API_KEY, TRIPVENTORY_AERODATABOX_ENABLED and
TRIPVENTORY_AERODATABOX_API_KEY, TRIPVENTORY_WINGBITS_ENABLED and
TRIPVENTORY_WINGBITS_TOKEN, TRIPVENTORY_STORY_DRAFT_KEY_BASE64 and,
if using OpenAI speech, TRIPVENTORY_OPENAI_API_KEY. Keep these server-side.
