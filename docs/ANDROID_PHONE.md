# Public Android test builds

After the first successful push CI containing the workflow, run the setup
script on a trusted owner machine. It creates a main-only android-phone
environment if absent. Use an authenticated admin GitHub CLI with access to
Actions settings, JDK 21, jq and openssl. Run
`bash scripts/android-phone-setup.sh WEB_CLIENT_ID` using the web client
accepted by the test service (TEST_GOOGLE_CLIENT). Back up both files under
~/.tripventory/phone securely. Always reuse this key. Register the printed
SHA-1 with package io.tripventory.app.phone as an Android OAuth client
in the same Google project. Losing the key requires uninstalling the app.

Install Obtainium from https://obtainium.imranr.dev/ and add
https://github.com/mkordas/tripventory as a GitHub source.
Include prereleases, filter release titles with `^Tripventory Android [0-9]+$`
and APK names with `^Tripventory[.]apk$`. Install through Obtainium, grant
it permission to install unknown apps and enable background update checks.
Android may require confirmation. Direct downloads are also available on
[Releases](https://github.com/mkordas/tripventory/releases).
Every phone-N prerelease and its assets are public.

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

Build Tools 37 changed the signer certificate report format. The personal
phone publication must continue to verify the actual APK signer certificate
against the configured SHA-256 pin, regardless of report labels.
