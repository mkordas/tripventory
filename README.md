# Tripventory

**Collect the world.**

Tripventory is a personal travel operating system built around three connected pillars: **Personal Travel OS** (a trustworthy lifetime record of activities, visits and transport), **Global Travel Platform** (a canonical world catalogue, collections and community), and **AI Travel Intelligence** (assisted reconstruction and interpretation without inventing facts).

The long-term product vision is documented in [Product Vision](docs/product/PRODUCT_VISION.md). This README describes the current implementation, not the full set of shipped capabilities. See [Implementation Status](docs/implementation/IMPLEMENTATION_STATUS.md) and [Next Backlog](docs/implementation/NEXT_BACKLOG.md) for what exists and what remains.

The product is Kotlin-first across Android, iOS and web, with shared Compose Multiplatform UI, domain rules and API contracts.

## Current implementation: World Country Definitions 0.10.2

The repository now contains these vertical slices:

1. **Flights:** airport autocomplete, route/date search, planned flight selection, explicit lifecycle changes (planned, completed, cancelled, diverted, unconfirmed), manual correction provenance, audit history, and user-scoped current-year and all-time air-distance statistics (`GET /api/v1/flights/statistics`, surfaced in Overview with explicit lifecycle separation and methodology disclosure; see `docs/architecture/FLIGHT_DISTANCE_METHODOLOGY.md`).
2. **Flight data:** an AeroDataBox provider adapter with timeout, bounded retry, circuit breaker and Micrometer metrics. It is disabled by default outside local development. Real schedule use still requires an appropriate provider subscription/API key and confirmation of the applicable usage rights. The local demo provider is synthetic and is never registered in non-local profiles.
3. **Flight history import:** RFC-4180 CSV preview, preserved source rows, timezone/offset validation, duplicate detection, overlap review, explicit keep/skip decisions and idempotent commit. Imports create `UNCONFIRMED` flights, not completed travel.
4. **Visits:** canonical place references, exact/range/month/year date precision, stay groups, parent/child relationship checks and optional typed propagation rules. A relationship in the catalogue does not itself create a visit. Propagation is opt-in.
5. **Collections:** user-owned place collections and dynamic progress calculated from the current visit log. Membership changes can therefore change progress.
6. **Transport activity capture:** two optional capture flows are in scope: add a past transport activity by entering the main cities/stops in the order actually visited, or press Record in the mobile app to capture its current GPS track. These are independent activity records, not mandatory parent containers for flights, visits or other activities. The user selects the transport mode: car, motorcycle, campervan, train, bus, ferry, bicycle, on foot, hiking or other. The selection is persisted for both retrospective and GPS-recorded activities and determines the timeline activity type. **There is no route planner, navigation, route optimization or POI recommendation flow.**
7. **Offline edits:** a local outbox for supported flight, visit and GPS edits, stable client mutation IDs, server-side idempotency, FIFO sync and visible conflicts. GPS samples are committed locally before network I/O. The 10,000-mutation cap prevents unbounded queue growth; a blocking conflict pauses capture, and a local persistence failure stops capture rather than losing samples. A corrupt queue fails closed instead of being overwritten.
8. **Google sign-in, first-party sessions and API security:** the shared app gate uses Google sign-in on web (Google Identity Services button), Android (Credential Manager + Google ID token) and iOS (Google Sign-In SDK through a minimal Swift bridge). The backend verifies the ID-token signature using Google's rotating JWKS, accepts only Google's two documented issuer spellings, validates expiry and an explicit client-ID audience allowlist, and maps the canonical `(issuer, sub)` to a stable opaque internal user ID. Email is display-only. Web and Android exchange verified Google ID tokens at `/api/v1/auth/sessions/google` for short-lived opaque first-party access tokens (`tvs_at_*`, kept in memory only) and rotating opaque refresh tokens (`tvs_rt_*`, stored only as SHA-256 hashes in PostgreSQL): Web stores refresh tokens in `HttpOnly`, path-scoped cookies with CSRF header verification (`X-Tripventory-Session: 1`), while Android encrypts refresh tokens with an Android Keystore AES-256-GCM key. Reusing an already-rotated refresh token revokes the entire session family. Direct verified Google ID tokens remain accepted (for example on iOS). Offline outbox keys are partitioned by `sub`, preventing queued edits from crossing accounts on a shared device. Local fixed identity is restricted to the `local` profile.
9. **Global place catalogue:** opt-in streaming import of the full GeoNames `allCountries.zip` populated-place set, `alternateNamesV2.zip` and `countryInfo.txt`. GeoNames IDs map to stable Tripventory UUIDs; aliases retain their BCP-47 language tags, preferred/short/colloquial/historic flags and validity years. Search works across all stored aliases and chooses the displayed city/country name using the device/browser `Accept-Language` preference (exact locale, base language, English, canonical fallback).
10. **Distance estimates:** flight air-distance statistics use the Haversine great-circle formula (`R = 6,371.0088 km`) between canonical airport coordinates (never actual flown GPS distance), separated by current calendar year and all time according to an explicit IANA time zone policy, with diverted flights using actual destination coordinates when known and cancelled/planned/unconfirmed flights never mixed into flown totals. Historical city-to-city transport legs similarly use Haversine straight-line estimates between GeoNames populated-place coordinates, never actual travelled road/ferry/route distance, and are never mixed into air-distance totals. GPS recordings continue to use their ordered recorded points.
11. **Operations:** health and metrics endpoints, request correlation IDs returned as `X-Request-Id`, explicit CORS allowlists, and provider-level latency/error/result/circuit metrics.
12. **UI localization:** the shared Compose UI ships complete offline copy packs for all shared UI keys in English, Polish, German, Spanish, French, Italian and Portuguese. The language defaults to the device/browser locale, can be overridden in the app, and the choice is persisted on the device. All app screens, air-travel statistics and methodology disclosures, validation messages, import/review statuses, flight lifecycle labels, travel modes, GPS errors and foreground-recording notifications use the selected language. The web Google sign-in overlay and Google button also receive the active locale. API clients send the active BCP-47 language in `Accept-Language`.
13. **Locale formatting:** visible trip/visit and flight candidate dates use the selected locale's date order and language conventions; decimal distance estimates use the locale's decimal separator. Stored/API date values remain ISO-8601, and CSV column names remain machine-readable English identifiers.
14. **Airport intelligence:** a searchable worldwide airport directory and profile by IATA, ICAO or OurAirports identifier, using the existing canonical airport catalogue. Profiles include coordinates/map links, source-provided official/Wikipedia links and NOAA aviation weather where a reporting station exists. An optional AeroDataBox FIDS adapter supplies departures, arrivals and a transparent current-board delay index when provider coverage and subscription allow it. See [Airport Intelligence API](docs/api/AIRPORT_INTELLIGENCE.md) and [Airport data sources, limitations and pricing](docs/data/AIRPORT_INTELLIGENCE_SOURCES.md).



### Visited countries and territories

The country log is built on a multi-label catalogue, not one mutually exclusive definition of a country. Each user can independently include or exclude 13 definitions: UN member states, UK constituent parts, UN observer states, sovereign states, ISO 3166-1 entities, ISO Expanded, dependent territories, Crown dependencies, associated states, special administrative regions, de facto entities, disputed areas and special areas. The main screen displays only the combined total. The settings dialog contains each independent toggle and that category's own visited/total statistic. Defaults include UN member states and UN observer states; the other definitions are opt-in. The current UN baseline is 193 member states and two non-member observer states (the Holy See and State of Palestine). ISO 3166-1 is a broader catalogue with 249 country/territory codes, not a sovereign-state count. See [UN member states](https://ask.un.org/faq/14345), [UN observer states](https://ask.un.org/faq?qid=14519) and [Natural Earth's boundary and code notes](https://www.naturalearthdata.com/about/disputed-boundaries-policy/).

Category membership can overlap. Montserrat belongs to ISO 3166-1 and dependent territories; Abkhazia, South Ossetia, Kosovo, Northern Cyprus and Transnistria are de facto/disputed entries; Western Sahara belongs to ISO 3166-1 and disputed areas. The UK remains one UN/ISO entity, while England, Scotland, Wales and Northern Ireland are separately selectable under UK constituent parts. Jersey, Guernsey and the Isle of Man are Crown Dependencies, not UK constituent parts. ISO Expanded breaks selected composite ISO entries into separate visitable units: Bonaire, Sint Eustatius and Saba (BQ); Guernsey, Alderney and Sark (GG); Saint Helena, Ascension Island and Tristan da Cunha (SH); and Svalbard and Jan Mayen (SJ).

The global total is the **distinct union** of visited entities in the selected definitions: one entity assigned to several definitions is counted once. When a composite and one of its expanded units are both selected, they remain distinct geographic units and may both contribute. Per-category statistics are shown only inside the counting-settings dialog, not on the main country screen.

The shared UI supports both an offline world map and an alphabetical list/autocomplete. The autocomplete searches localized GeoNames names and aliases regardless of the current UI language. Small islands and micro-territories use tappable map-centre markers and remain available through search. Selecting an entity opens a visit-date form and writes to the same visit history as the rest of the app; retryable offline failures are queued through the existing offline outbox. Completed historical transport-activity city stops also count towards country progress without requiring a second visit entry. The hierarchy is followed upwards, so marking a sub-territory can also count its parent unit according to the selected definitions. Airport visits are excluded before hierarchy expansion; GPS tracks alone do not infer a country visit.

The catalogue explicitly includes Montserrat, Saba, Bonaire, Sint Eustatius, Jersey, Guernsey, the Isle of Man, Alderney, Sark, Abkhazia, South Ossetia, Northern Cyprus, Transnistria, Kosovo, Somaliland and Western Sahara. Somaliland is selectable in both de facto and disputed definitions. ISO entities receive a country flag from their ISO alpha-2 code; curated entries and expanded sub-units use bundled flag artwork. For Western Sahara, the user can choose whether a recorded city visit such as Dakhla is enough to count the territory. A historical city stop is an explicit visit; a GPS track or road passing through without a stop never counts by itself. The offline map uses simplified [Natural Earth](https://www.naturalearthdata.com/about/) public-domain polygons. Its political boundaries follow Natural Earth's de facto display policy by default; map rendering is cartographic, not a statement of legal recognition. Tiny islands that cannot be represented clearly at world scale are easier to choose from the search/list.

### UI languages and localization

The shared UI has seven complete, bundled language packs: English (`en`), Polish (`pl`), German (`de`), Spanish (`es`), French (`fr`), Italian (`it`) and Portuguese (`pt`). The first launch follows the operating-system/browser language when supported; the language picker can override that choice or restore **Use device language**. The preference is stored locally under `tripventory.ui.language`. No translation API or network request is required, so all shipped UI copy remains available offline.

Selected public catalogue descriptions may use offline automatic translations powered by Google Translate via [Cloud Translation](https://cloud.google.com/translate) (build-time cached, zero runtime provider requests). Automatic translations display the official unaltered Google Translate attribution badge adjacent to the text; human-authored and source-fallback copy is never attributed to Google. See [Catalogue translation](docs/i18n/CATALOGUE_TRANSLATION.md) and Settings → About for the full disclosure and disclaimer.

The 266-key language pack covers sign-in, flights and flight corrections, offline sync, transport-activity capture, visit history, collections, CSV import/review, validation/errors, travel modes, accessibility labels and GPS recording notifications. On iOS, system-owned location permission dialogs and native sign-in sheets follow the iOS device language, as required by the platform; the app's in-app language preference does not override system-owned dialogs. Android Credential Manager uses the device language for its system account chooser. The web Google sign-in overlay and GIS button use the selected app language. The seven shipped language names appear in their own native spelling in the picker.

Date values remain ISO-8601 in APIs and input fields. Dates shown in the history and flight results, and decimal distance values, are formatted for the selected UI language. CSV headers stay in their fixed machine-readable schema and are not translated.

### GeoNames catalogue import

Run the GeoNames import before the OurAirports CSV import so airport municipalities can resolve to canonical GeoNames city IDs. If airport data was imported first, re-run the OurAirports import after GeoNames is loaded to upgrade matching municipality links.

The full place catalogue is intentionally not bundled in the source ZIP. GeoNames publishes daily worldwide data extracts; the full `allCountries.zip` is used instead of the population-threshold `cities500/1000/5000/15000` subsets so that small settlements are not dropped by an arbitrary population cutoff. The importer streams the ZIP entries in batches and does not load the full gazetteer into application memory.

After starting PostgreSQL/PostGIS and applying Flyway migrations, run:

```bash
./scripts/import-geonames.sh
```

The script downloads `allCountries.zip`, `alternateNamesV2.zip` and `countryInfo.txt` into `data/geonames/`, then starts the backend once with the import runner enabled. Use `./scripts/import-geonames.sh --help` to see the cache option without starting an import. The import is idempotent and can be repeated after downloading a newer daily dump. The downloaded data is git-ignored and is not included in the repository archive.

**Attribution:** Place names and reference data are from [GeoNames](https://www.geonames.org/), licensed under [Creative Commons Attribution 4.0 (CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/). The shared app footer links to GeoNames and states the licence. GeoNames requires credit with a link or other reference; the data is provided “as is”. See [GeoNames data downloads and terms](https://www.geonames.org/export/) and `docs/data/GEONAMES.md`.

## Kotlin-first stack

| Area | Technology |
|---|---|
| Language | Kotlin 2.5.0 |
| Build | Gradle 9.8.1, Kotlin DSL, version catalog, SHA-256-pinned bootstrap |
| Backend | Kotlin/JVM + Spring Boot 4.2.0 |
| Shared domain/contracts | Kotlin Multiplatform |
| Shared UI | Compose Multiplatform 1.13.0 |
| HTTP client | Ktor 3.6.2 |
| Android | AGP 9.4.1, Kotlin host, foreground location service, Compose instrumentation tests |
| iOS | Kotlin/Native Core Location adapter, Compose framework, minimal SwiftUI host and XCUITest smoke test |
| Web | Compose Multiplatform / Kotlin-Wasm |
| Database | PostgreSQL 18 + PostGIS 3.7 |
| Browser E2E | Kotlin + Playwright Java 1.65.0 |
| API integration tests | Spring Boot + Testcontainers + real PostGIS |
| Property tests | Kotest 6.2.6 |
| Coverage | Kover 0.9.11 |

## Repository structure

```text
tripventory/
├── backend/       # Kotlin Spring Boot modular monolith, API, migrations and integration tests
├── shared/        # KMP domain rules, API contracts and offline outbox
├── composeApp/    # Shared Kotlin UI, Ktor clients and platform location contracts
├── androidApp/    # Android host and foreground GPS service
├── iosApp/        # Xcode project, minimal Swift host and UI launch test
├── e2eTest/       # Kotlin Playwright browser tests
├── scripts/       # Local backend + Wasm + Playwright orchestration
├── docs/          # Test strategy, implementation status and backlog
├── gradle/        # Pinned versions and Gradle wrapper configuration
└── .github/       # CI workflows
```

## Prerequisites

- JDK 21+
- `./gradlew` bootstrap script (downloads and SHA-256-verifies Gradle 9.8.1; supports `GRADLE_DISTRIBUTION_MIRROR` and `GRADLE_DISTRIBUTION_URL`)
- Docker Engine + Compose plugin for the manual PostGIS setup and local integration tests; not required for the local demo or lightweight checks
- Android SDK 36 for Android builds
- macOS + Xcode for iOS framework/app builds

### Quick checks on a Mac without Docker

For a lightweight check that runs neither Gradle nor the browser:

```bash
scripts/preflight.sh --summary-only --no-compile
```

With JDK 21, use `scripts/preflight.sh --summary-only --compile-only` for the low-memory backend and shared/Compose JVM compilation, without running tests. This is the ordinary macOS default outside CI; a launcher-managed CI-only session still leaves local Gradle disabled. Neither route replaces the required GitHub CI and visual checks.

## Try the web app with demo data (one command)

```bash
scripts/run-local-demo.sh
```

Starts the backend and the Compose web UI against a private PostgreSQL/PostGIS and prints the link to open (`http://127.0.0.1:8080/`). The app opens already signed in (the `local` profile's fixed development user) with a large synthetic history: about 100 flights, countries derived from them, undated by-hand marks, city visits and 18 road trips across all continents, plus corner cases: Aruba, Saba, Sint Maarten, Transnistria, Vatican City, San Marino, Andorra, Monaco, Liechtenstein, short and exact-limit layovers. It works on macOS and Linux with no Docker, Homebrew or admin rights: a ~10 MB `micromamba` binary installs PostgreSQL + PostGIS (and a JDK 21 only if none is found) into `.local/demo/`, including the local database. Android and iOS are not built. Options: `--smoke` starts, checks the demo data and exits (usable in CI); `--rebuild` forces Gradle to run without resetting the database; `--verbose` streams every Gradle line (by default you get two build steps with a live progress ticker and logs in `.local/demo/logs/`). The demo data is opt-in (`tripventory.local.demo-data.enabled`), local profile only, and invented; it describes nobody.

**Keep local changes:** if the build appears stale, try `scripts/run-local-demo.sh --rebuild` first. `--fresh` resets the demo database. `--clean` stops the local demo database, removes the entire `.local/demo/` directory (including its database and any edits made in the demo), deletes the demo build outputs, and exits. With `--preview-lite --clean` it removes `.local/preview/` instead. Neither clean operation touches global Gradle caches.

Leave the script running while you edit code or switch branches with `git switch`. It rebuilds the affected components and refreshes the open browser when they are ready. Backend changes apply pending Flyway migrations on startup. The demo database keeps its data and applied migrations across branch switches. The badge at the top shows the checked-out branch and revision. Pass `--no-watch` to disable automatic rebuilds and refreshes.

## On-demand PR Preview Lite

After this configuration is merged into the default branch, the repository owner can add **`preview`** to any trusted same-repository PR targeting main. The label is consumed on acceptance and the bot posts a private HTTPS link, requested PR head, effective revision, expiry and native manage/stop link. Re-add the label to deploy another revision or extend the session. Normal pushes, opening/closing PRs and other labels never deploy.

For the fastest stop, click **Manage / stop** in the PR comment or next to the development badge, then use GitHub's native **Stop codespace** action, or run the CLI stop command printed in the comment. The **`preview-stop`** label requests stop independently of builds. Machine mutations are serialized and older requests are rejected; an already-running provisioning operation may delay an Actions stop, so use native stop for an immediate manual request. Closing the browser alone is not a stop. A superseded or failed request whose label remains attached can be removed and re-added.

One-time setup (owner only):
1. Create a GitHub Actions environment named `tripventory-preview` restricted to the default branch. Store a classic PAT with only the `codespace` scope as **`PREVIEW_CODESPACES_TOKEN`** (it can manage the owner's other Codespaces too; the control script restricts operations to the managed Tripventory instance). The managed SSH controller requires a classic PAT: fine-grained tokens have historically failed at the GitHub CLI tunnel even when public Codespaces API calls succeed (github.com/cli/cli/issues/7819). The controller verifies the actual token type, authenticated owner and full codespace scope before contacting Codespaces; use the workflow's manual `check-token` operation to verify the environment secret without allocating a machine. The token must be stored in the `tripventory-preview` environment, not merely created in account settings. A 403 on stop is an authorization failure, not a successful shutdown. The REST stop endpoint needs `codespace` for a classic PAT or `Codespaces lifecycle admin: write` for a fine-grained PAT. The runtime starts SSH at image entrypoint, with an idempotent postStart hook and readiness checks on ports 22 and 2222 (neither is publicly forwarded); the trusted development user has passwordless sudo, password and root SSH login are disabled, and host keys are generated per container, not published. CI tests real key-authenticated SSH login on both ports before postStart and before publishing; the controller retries transient handshake failures on the same machine. Delete any failed runtime-v1/v2 managed Codespace once before requesting runtime-v3. Do not put it into Codespaces secrets, a repository file or a PR. Verify live API/SSH permissions on your account.
2. Run **Actions → On-demand PR preview → Run workflow** on main once to create the two labels. This only creates labels. Run **Preview runtime image** on main if the image has not yet been published automatically. In the owner’s Packages settings for `tripventory-preview`, make the runtime-only image public (it contains only Java/PostGIS/SSH and no application or user data). The control job checks anonymous image availability before allocating compute. Delete the old managed Codespace using the locally built configuration once, after stopping it, before requesting a fresh preview. Do not delete unrelated environments.
3. Disable paid Codespaces usage or enforce a zero budget with usage stopped at the limit. The reusable managed Codespace uses 2 cores, a 5-minute native idle timeout and 3-day retention after shutdown. Stopped instances still consume storage quota. Delete it from [Your codespaces](https://github.com/codespaces) to free storage immediately. Old 10-minute instances must be deleted once before recreation. Each successful request schedules a best-effort 30-minute stop; a newer deployment or extension changes the externally recorded lease, so an old timer cannot stop it. Successful deployment or explicit stop also cancels obsolete request workflows and timers (best effort). Native idle and billing limits remain safeguards.

The preview prefers GitHub's verified test merge of the requested head and event base, so older compatible branches can be tested without pushing or modifying them. Both SHAs are reported. If a valid merge is unavailable, the exact head can be deployed only when it already contains the current preview contract; otherwise resolve conflicts or update the branch.

Fast path: reuse the existing disk if its recorded revision matches (verify the full SHA and backend fingerprint inside the VM), then exact retained or normal-CI artifacts. Preview gives a matching, already-built CI bundle up to 60 seconds to publish, but does not wait on a queued or compiling build, an unverified revision, or an already-woken Codespace. Only on a miss does an isolated standard Actions runner retrieve matching backend/Wasm component artifacts (3-day retention) and build the missing components; the old preview is stopped before that work, so it cannot burn Codespaces time during compilation. The transient bundle expires after one day. The trusted control script and bundle are streamed over non-interactive SSH, verified by SHA-256 and atomically installed; no SCP path quoting dependency. The Codespace pulls the prebuilt `runtime-v3` image, including SSH, and never compiles anything. A cache probe for a different revision does not wake it. The image is published only on runtime configuration changes or explicit main dispatch. The controller handles asynchronous shutdown followed by exactly one restart, bounds readiness and SSH waits, verifies a runtime marker, and reports cleanup failures explicitly. A disk miss keeps an already-woken machine warm during the same fast job's artifact lookup; it is stopped before a slow build or if that lookup fails. Existing Codespaces do not automatically adopt new image layers; recreate the managed machine when the runtime image contract changes. SSH handshake also verifies the runtime identity, and verified script upload includes cache inspection. After a potentially long archive upload the owner request is revalidated before deployment. The final check verifies the exact revision and authenticated private HTTPS page using the Codespace session token (not the owner PAT); no redirects or response bodies are logged. Already-private ports are not mutated again. The deploying job posts the verified link immediately; the separate report job is a failure/retry fallback only. A cold environment, queue or missing component can exceed one minute.

The real app loads **10 flights (8 completed, 2 planned), 6 visits and 2 historical land trips**. No live providers, global GeoNames/OurAirports imports, second web server, continuous watcher, production credentials or initial offline catalogue background downloads. Offline reference copies load only when a non-overview screen is opened; the shipped reference catalogue remains available online. Preview-only offline storage (including the IndexedDB blob database) is scoped to the individual application instance; every new process uses a different context path, so old tabs cannot call the new API or inflate the new session's in-memory cache. Expired synthetic browser storage may be cleared using the browser's site-data settings. UI-only changes reuse the synthetic database; different PR or backend inputs reset it. Re-requesting the exact running revision retains the existing app path, avoids a restart and renews the lease. Ordinary local hot reload is unchanged.

**Private demo only:** never expose port 8081 publicly or add real travel data or production credentials to the Codespace. The local profile has a fixed identity; request only PR code you trust. The trusted control job never executes PR code on the Actions runner with the PAT. Live Codespaces creation, SSH, port visibility and stop require owner-account verification.

For a manual fallback, create a Codespace from the PR branch using **Tripventory PR Preview** (compiles locally), follow `tail -f .local/codespaces/preview.log`, then open private port 8081. For full Docker development select **Tripventory Kotlin (full development)**. Outside Codespaces run `scripts/run-local-demo.sh --preview-lite` for the smaller fixture or omit the flag for the full demo. Stop the machine after use.

## Run locally

For manual development with Docker, start PostGIS and wait for its health check.
A fresh checkout needs no `.env` file for the built-in local defaults.

```bash
docker compose up -d --wait postgres
```

Start the backend:

```bash
./gradlew :backend:bootRun --args='--spring.profiles.active=local'
```

Start the shared web UI in another terminal:

```bash
./gradlew :composeApp:wasmJsBrowserDevelopmentRun
```

Expected local URLs:

- Compose web UI: `http://127.0.0.1:8080`
- Backend API: `http://127.0.0.1:8081`
- Health: `http://127.0.0.1:8081/actuator/health`

**Optional AI travel-text parser (TV-264), free tier, local:** create a free key in Google AI Studio, then start the app with `TRIPVENTORY_GEMINI_API_KEY=<your key> scripts/run-local-demo.sh` (or `bootRun`). Without a key the **+ → Add trips from text** option stays hidden. The local profile defaults to `gemini-3.5-flash-lite` (override with `TRIPVENTORY_GEMINI_MODEL`). Free-tier prompts may be used by Google to improve its models, so paste only invented or non-sensitive text. Never commit the key.

The `local` profile uses a fixed development user and synthetic flight fixtures. Do not expose it publicly. Non-local APIs require either a verified Google ID token or a first-party session access token minted from one, and fail closed when issuer, signature, expiry, audience, or session state is invalid. Add the Google Web OAuth client ID to the generated/hosted Web page meta tag and configure the native client IDs as described below. Web exchanges the Google ID token for a first-party session backed by an `HttpOnly` rotating refresh cookie (restoring silently across page reloads); Android exchanges it for a first-party session with an Android Keystore AES-256-GCM encrypted rotating refresh token (falling back to Credential Manager authorized-account restore if revoked); iOS restores and refreshes the Google SDK session. Production browser origins are denied unless `TRIPVENTORY_WEB_ALLOWED_ORIGINS` is configured explicitly.

## External configuration

### Google Sign-In

Create OAuth client IDs in the same Google Cloud project and configure the consent screen:

- **Web application:** add the exact production origin (for example `https://app.example.com`) to Authorized JavaScript origins. Put this ID in `GOOGLE_WEB_CLIENT_ID` and in `composeApp/src/wasmJsMain/resources/index.html`:
  ```html
  <meta name="google-signin-client_id" content="YOUR_WEB_OAUTH_CLIENT_ID.apps.googleusercontent.com">
  ```
- **Android:** register package `io.tripventory.app` and the SHA-1 fingerprints for every signing certificate (debug, internal release and production). Pass the Web client ID to the build as `GOOGLE_WEB_CLIENT_ID` or `-PgoogleWebClientId=...`; Credential Manager requests a Google ID token for that server client ID, which the client exchanges for a first-party rotating refresh-token session.
- **iOS:** register bundle ID `io.tripventory.app`, then copy `iosApp/Tripventory/GoogleAuth.example.xcconfig` to `GoogleAuth.xcconfig` and set `GOOGLE_IOS_CLIENT_ID`, `GOOGLE_WEB_CLIENT_ID` and `GOOGLE_IOS_REVERSED_CLIENT_ID`. The Swift host only bridges the Google SDK; the login screen and app state are Compose/Kotlin.

**Optional native Wrapped share links.** Leave the web origin unset for PNG-only sharing. To enable links, use the HTTPS origin (no path or fragment) of your own Tripventory web app, configured against the same backend as the native app. The address contains a viewing token, so do not point it at another service. Android accepts `TRIPVENTORY_WEB_BASE_URL` or `-PtripventoryWebBaseUrl=...`; iOS reads `TRIPVENTORY_WEB_BASE_URL` in your local `GoogleAuth.xcconfig` (write `https:/$()/your-host` so the URL is not truncated as a comment).

- **Backend:** set `GOOGLE_OAUTH_CLIENT_IDS` to a comma-separated allowlist of Web/server OAuth client IDs accepted by the API, `GOOGLE_OAUTH_ISSUERS=https://accounts.google.com,accounts.google.com`, and optionally `GOOGLE_OAUTH_JWKS_URI` (default `https://www.googleapis.com/oauth2/v3/certs`). First-party session lifetimes and cookie settings can be tuned via `TRIPVENTORY_SESSION_ACCESS_TTL` (default `15m`), `TRIPVENTORY_SESSION_REFRESH_TTL` (default `30d`), `TRIPVENTORY_SESSION_MAX_LIFETIME` (default `90d`), `TRIPVENTORY_SESSION_COOKIE_SECURE` (default `true`), and `TRIPVENTORY_SESSION_COOKIE_SAME_SITE` (default `Lax`).

OAuth client IDs are public identifiers, not client secrets. Never commit service-account credentials or OAuth client secrets. The API verifies Google token signature, expiry, issuer and audience; it uses Google's `sub` as the external identity key and never uses the email address to merge accounts. First-party session access tokens stay in memory only, refresh tokens are stored strictly as SHA-256 hashes in PostgreSQL and rotated on every refresh, and replaying a previously rotated refresh token revokes the entire session family.

The local profile intentionally bypasses sign-in and uses a fixed development user. The browser build with an empty meta tag and Android/iOS builds with no client IDs also run in this local/demo mode; never deploy those builds against a public production API.

### Flight schedules

AeroDataBox is disabled by default. Internal non-commercial development can explicitly opt into a free marketplace key; TV-720 must approve the commercial plan and data rights before production activation. Configure the approved endpoint, shared request limits, and backend secret using the [AeroDataBox setup notes](docs/implementation/status/TV-719.md).

Saved flight details reuse the matched flight-number lookup for check-in, baggage, gates, aircraft and a credited Wikimedia Commons photo link when available. External photos open only on request and may show a similar aircraft. These details do not change saved history.

- `TRIPVENTORY_AERODATABOX_DETAIL_FLIGHT_PLAN=true` requests the filed route on detail lookups. The provider may charge twice, so each such request reserves two units even when no route is returned. The route is text, independent of recorded tracks.
- `TRIPVENTORY_AERODATABOX_DETAIL_DELAYS=true` enables an on-demand Tier 3 request via `POST /api/v1/flights/{flightId}/detail-times?delays=true`. Statistics are grouped by flight number, airport and direction. Positive medians mean late, negative mean early. Identical flight numbers share the same five-minute public-cohort cache across saved dates (30 seconds for failures); every call still checks ownership. Each request reserves three local Tier 2-equivalent budget units, matching the published direct-plan ratio (6 versus 2 provider units). This local safeguard is not the subscription billing counter; confirm the actual plan, including marketplace or grandfathered rates, before activation. See [provider pricing](https://aerodatabox.com/pricing/).

Both options default to false. Check coverage, commercial rights and quota before enabling them. See the [provider contract](https://doc.aerodatabox.com/docs/openapi-direct-v1.yaml).

## Test pyramid

### Fast shared/domain tests

```bash
./gradlew :shared:jvmTest :composeApp:jvmTest
```

Covers temporal invariants, Kotest property checks with fixed seeds, the offline outbox model and FIFO sync behavior, Compose reducer transitions, and Ktor MockEngine contracts.

### Backend unit and integration tests

```bash
./gradlew :backend:test
```

The Testcontainers suite starts a real Spring Boot server and PostgreSQL/PostGIS. It covers migrations, Google identity scoping, unauthorized production requests, airport catalogue, flight selection/lifecycle, timeline conflicts, CSV staging/commit/limits, visit propagation, collections, transport-activity capture, offline mutation idempotency, request correlation and CORS.

### Android device tests

```bash
./gradlew verifyAndroidBuild
./gradlew verifyAndroidDevice
```

The instrumentation suite launches the actual Android host and shared Compose UI. It checks flight controls as well as the trip Record and retrospective city-entry controls. GPS recording is user-initiated and uses a foreground location service; precise location is required.

### iOS / Xcode

Open `iosApp/Tripventory.xcodeproj` in Xcode. The Xcode target runs `:composeApp:embedAndSignAppleFrameworkForXcode` before linking the shared Kotlin framework. Swift is only the app/bootstrap host; Core Location capture is implemented in Kotlin/Native. The XCUITest target checks that the shared Compose view launches.

```bash
./gradlew linkIosSimulator
./gradlew verifyIosXcode
```

For background GPS capture, iOS requires the user to grant Always location access. Permission denial does not silently create a completed trip.

### Browser E2E tests

The one-command path starts PostGIS, the backend and the Compose Wasm server, installs the pinned Playwright browser, and runs Kotlin browser tests:

```bash
./gradlew runLocalWebE2E
```

Or run against already-started services:

```bash
./gradlew :e2eTest:installPlaywrightBrowsers
./gradlew :e2eTest:test
```

The Chromium/Firefox/WebKit matrix covers flight search/selection/reload, historical trips, the absence of GPS capture on web, CSV preview/commit, visit creation, dynamic collection progress, validation, API conflicts, keyboard/accessibility names, mobile viewport layout and console/network failures. By default, failed browser tests retain failure screenshots when the page is still open, lightweight traces and diagnostic logs. Use `TRIPVENTORY_E2E_EVIDENCE=debug` for screenshots inside the trace, DOM snapshots and video on eligible tests. The [local E2E guide](docs/testing/RUN_E2E_LOCALLY.md#4-install-browser-and-run-the-kotlin-playwright-suite) describes the exceptions.

### Gradle entry points

```bash
./gradlew verifyJvm             # shared, Compose and backend tests
./gradlew verifyAndroidBuild    # Android debug APK
./gradlew verifyAndroidDevice   # instrumentation tests on an attached device/emulator
./gradlew linkIosSimulator      # Kotlin/Native simulator framework
./gradlew verifyIosXcode        # Xcode app + simulator UI smoke test
./gradlew runLocalWebE2E        # PostGIS + backend + Wasm + Playwright
```

[CI](.github/workflows/ci.yml) selects platform jobs from the tested changes. On a normal PR, applicable Web smoke runs in four Chromium shards (Explore, Flights, Wrapped and Catalogue); the Chromium gate requires all selected shards to pass. The nightly schedule and a manual dispatch with `full_e2e` enabled run the full Chromium suite plus the `cross-browser` subset on Firefox and WebKit. An absent Firefox/WebKit result on an ordinary PR is expected, not a missing test result. See the [test strategy](docs/testing/TEST_STRATEGY.md) and [local E2E guide](docs/testing/RUN_E2E_LOCALLY.md).

## Product boundaries and roadmap discipline

The full direction is in [Product Vision](docs/product/PRODUCT_VISION.md). The following are intentional product boundaries, not reasons to exclude future vision pillars:
- No turn-by-turn navigation, route optimization, route planning or POI recommendation flow.
- No passive/always-on GPS collection; recording is explicitly user-started. (OD-37 plans opt-in automatic visits with on-device detection and a time-limited Travel Mode; not shipped.)
- No home/base location or days-away-from-home analytics.
- No expenses, budgets, payments, group settlement or currency bookkeeping.
- No full user photo gallery/portfolio in the initial scope.
- No requirement to build a full booking marketplace.
- No AI deduplication, invented records, canonical identity changes or silent mutation of travel facts.

Achievements, points/rankings, AI Travel Intelligence, Travel Wrapped and Community are part of the long-term product vision, but are not yet implemented product slices. They must not be described as shipped.

## Data and product boundaries

- One flight is one flight segment. A multi-leg itinerary is represented by multiple flight records.
- Selecting a schedule candidate creates `PLANNED`; it does not assert that the user flew.
- CSV imports create `UNCONFIRMED`; they do not automatically become completed flights.
- Manual corrections retain provenance and are protected by row-version checks and an audit log.
- Airport arrival does not automatically imply a city or country visit.
- Visit propagation happens only through explicit canonical relationships and enabled typed rules.
- Collection progress is dynamic; historical achievement snapshots are not frozen.
- Trips are records of travel already taken: ordered historical cities or an explicitly started GPS recording only.
- No booking-email ingestion, default-on passive GPS tracking (opt-in OD-37 automatic visits planned), route planning, navigation, expense ledger or automatic AI deduplication is included in this slice.
- Offline queue payloads contain requested edits, not access tokens. The queue is persisted by multiplatform settings; conflicts are retained until the user resolves or discards them.

## Not in the currently defined implementation scope

Achievements/badges, community/social features, Travel Wrapped, expense tracking, Gmail/booking-email ingestion and production GCP infrastructure have not been specified as implementable product slices. They are intentionally not presented as completed features.

## Verification

Local checks cover only the tools and platforms available on your machine. Use the GitHub checks for the exact revision to verify the configured build and test matrix. The [build verification notes](docs/implementation/BUILD_VERIFICATION.md) describe historical environments and are not the current CI status.


## Historical city entry: countries and distances

The past-trip form is a travel-log entry tool, not a route planner. Search and add canonical cities in the order actually visited. Search matches names in every imported GeoNames language, while display names follow the device/browser locale. City search results show the linked country when the geography catalogue has that relationship. The saved trip returns its distinct country/territory list, and the Trips summary counts unique countries and dependent territories across saved city-based trips.

For historical trips, the distance is an estimate calculated from the city coordinates with the Haversine formula. It is the great-circle distance between GeoNames populated-place points, not the actual road, ferry, cycling or walking distance. A missing coordinate leg is marked unavailable; the app never invents a value. GPS-recorded trips are different: they sum geodesic distances between ordered GPS samples. GPS country detection is not currently inferred.

### Local demo: cities of the whole world

`scripts/run-local-demo.sh` imports about 235,000 GeoNames cities (everything with 500+ residents) on the first run, so the Trips place search finds almost every town. It downloads the list from geonames.org and, when that host is blocked, falls back to an offline copy from the MIT-licensed `geonamescache` wheel on PyPI (checksum-pinned, data snapshot 2020-02-02). The import happens once; pass `--no-cities` to skip it, `--cities=cities15000|cities5000|cities1000` for a smaller list, `--city-names` for localized names (needs geonames.org). City data (c) GeoNames, CC BY 4.0. Imported cities can duplicate the few built-in demo cities in the search.
