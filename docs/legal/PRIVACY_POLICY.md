# Tripventory Privacy Policy (draft)

> **DRAFT — NOT PUBLISHED.** Prepared for owner and legal review under TV-1009. Do not link from the product until approved. This text is engineering-sourced from the current codebase, not legal advice.

**Last reviewed against code:** 2026-12-20  
**Controller (pending legal identity):** *[owner to insert legal entity name and contact]*

## Summary

Tripventory is a signed-in personal travel record and world catalogue. The app stores your trips, visits, flights and related settings in our database when you use the online service. Some features call third-party APIs directly from your device (weather, map tiles). Optional AI-assisted text parsing sends the text you paste to Google Gemini when enabled on the server.

## What we process

### Account and authentication

| Data | Purpose | Evidence |
| --- | --- | --- |
| Google ID token (`iss`, `sub`, `aud`, expiry) | Verify sign-in and map to an internal user id | `backend/.../identity/application/GoogleIdTokenVerifier.kt`; `POST /api/v1/auth/sessions/google` in `AuthSessionController.kt` |
| Opaque internal user id | Stable account key in PostgreSQL | `OidcIdentityRepository`; domain rules in `docs/architecture/OWNER_DECISIONS.md` (identity) |
| Email (if present in token) | Display only, not used as primary key | README § Google sign-in; `SessionAccountDto` |
| First-party access and refresh tokens | Session continuity; refresh stored as SHA-256 hash | `FirstPartySessionService`; `FirstPartySessionProperties` |
| `Accept-Language` | Localized API errors and content negotiation | README § UI localization |

### Travel data you create

| Data | Purpose | Evidence |
| --- | --- | --- |
| Flights, visits, transport activities, collections, countries | Core product record | Domain services under `backend/src/main/kotlin/io/tripventory/` (flights, visits, roadtrips, countries) |
| GPS track points (when you record) | Ordered samples for a transport activity | Mobile GPS capture; README § offline edits |
| Offline outbox mutations | Sync with idempotency | `sync/` package; README |
| Privacy scopes and share settings | ONLY_ME and related visibility | `privacy/` package; OD-07 in owner decisions |
| Sharing circles: the names you give them, and which kinds of live moments each may see, from when until when | Your consent for live sharing (not offered in the app yet). Deleted circles and ended consents are kept until you delete the account | `SharingCircleService`; Flyway `V1051__sharing_circles.sql` |
| Motion projects: the film script and the summary figures you approved, for each saved version | Your private film projects (not offered in the app yet). They hold no flight, place or date records and no video. Kept until you delete the project or the account; included in the data export | `MotionProjectService`; Flyway `V513__motion_projects.sql` |

### Imports and attachments

| Data | Purpose | Evidence |
| --- | --- | --- |
| Flight CSV rows | Import preview and commit | Flight import controllers/tests |
| Optional first name (profile) | Display / matching | Flyway `V378__app_user_first_name.sql` |

### Optional AI travel-text and voice parsing (Travel Story)

When the server enables Gemini (`tripventory.intelligence.gemini.*`) or a configured speech-to-text provider (`tripventory.intelligence.stt.*`, e.g., Gemini or OpenAI), text and **voice audio** you submit are sent to that provider for transcription and structured extraction. **Evidence:** `TravelTextParsingService.kt`, `GeminiTravelParserAdapter.kt`, `StoryReconstructionService.kt`, `StoryDraftService.kt`, `SpeechTranscriber.kt`. Quotas and abuse limits: `docs/api/ABUSE_LIMITS.md` (TV-1006, TV-1187). We do not use your stories, audio or parsing output to train Tripventory models beyond storing the confirmed trips, flights and visits you save in your account.

- **Temporary story drafts (OD-61):** Long recordings and transcripts may be stored temporarily in your account scope so a story survives interruption. Draft audio chunks and transcript text are encrypted in transit and at rest. Encrypted audio is deleted immediately once transcription succeeds; on a transient transcription failure it is retained encrypted until a retry succeeds, you discard the draft, sign out, erase your account, or it expires after at most 7 days. Drafts are deleted immediately when you confirm/save, discard, sign out, or erase your account, and expire automatically after at most 7 days. Logs never contain audio, transcripts, story text, birth dates, payloads or tokens.
- **Travel Context (OD-60):** Optional date of birth (or birth year) and current/earlier travel bases (city or country) are stored privately in your account solely to interpret travel stories (e.g., resolving "when I was 18" and suggesting missing trip origins). Your raw birth date is never sent to an external AI provider; age expressions are resolved deterministically on our server. Travel bases never credit countries or cities as visited and are never used for location tracking or days-away analytics.

### Data fetched on your device (not stored on our servers by default)

| Recipient | What leaves the device | Evidence |
| --- | --- | --- |
| **Open-Meteo** | Public latitude/longitude for weather | `composeApp/.../AirportWeather.kt` (`https://api.open-meteo.com`); i18n `airport.weather_privacy`, `flightd.weather_note` |
| **CARTO / OpenStreetMap** | Map tile requests (URL includes zoom/x/y and API key when configured) | `composeApp/.../explore/map/OsmBasemap*.kt`; qualification `docs/architecture/OWNER_DECISIONS.md` (TV-888) |
| **Google Cloud Storage** (our own offline maps) | Requests for the map file of a country you save, or of a country you will fly to while automatic downloads are on (the address names the country; no account, flight or location data), with your IP address. Automatic downloads can be switched off in "Offline maps" and are off in browsers | `composeApp/.../explore/map/OfflineRegionSource.kt`; `docs/architecture/OWNER_DECISIONS.md` (OD-67). Off until the maps are published |
| **Google** | Sign-in tokens and GIS widget (web/Android/iOS) | README § Google sign-in |

**CARTO map-tile processing notice (TV-888 evidence E3):** When Explore shows CARTO basemap tiles, your app requests raster tiles from CARTO's CDN. CARTO processes truncated IP addresses and related HTTP metadata as part of tile delivery; their Basemaps terms describe retention (documented in `docs/implementation/status/TV-888.md`). Tripventory does not proxy map tiles through our backend in the qualified design. On-screen attribution: `© OpenStreetMap contributors, © CARTO` when tiles are visible.

### Public share links

If you create a redacted public snapshot link, anyone with the token can read the pre-aggregated payload until you revoke it or it expires. **Evidence:** `PublicSnapshotController.kt` (`GET /api/v1/public/snapshots/{token}`), `PrivacyService.resolvePublicSnapshot`. Unknown or revoked tokens return 404.

### Reference catalogue data

GeoNames and OurAirports imports run on the infrastructure you operate (demo/ops); imported place and airport facts are stored in PostGIS. **Evidence:** README § GeoNames import; `OurAirportsImportService`. See `docs/legal/DATA_SOURCES.md` (TV-1008) for third-party licences.

## What we do not do (current code)

- No default-on passive background GPS for automatic visits without the auto-visit consent flows described in `docs/architecture/EXPLORE_ARCHITECTURE.md` (TV-821+; client detector TV-820).
- Production logging redacts common PII patterns in structured logs (TV-1007); access lines omit query strings. **Evidence:** `RedactingLogAppender`, `RequestCorrelationFilter`.
- **First-party product analytics (TV-717):** not implemented in backend sources searched at draft time; if enabled later, this policy must be updated before collection starts.

## Retention and deletion

| Action | Effect | Evidence |
| --- | --- | --- |
| Export archive | JSON or ZIP download of your data, including journeys, visits, flights and Travel Context | `GET /api/v1/account/export` — `PersonalArchiveController.kt` |
| Delete account | Synchronous hard erasure of user rows, sessions, story drafts, Travel Context, journeys and linked data | `DELETE /api/v1/account` — `PersonalArchiveService.eraseAccount`, `JdbcPersonalArchiveRepository` |
| Story draft expiry / discard / sign-out | Temporary encrypted audio/transcript drafts deleted immediately on confirm, discard, sign-out or account erasure; expired at most 7 days after creation | `StoryDraftService.kt`, `StoryDraftService.purgeExpired` |
| Soft-deleted visits/flights/journeys | Restorable until account erasure | Domain rules in `docs/agent/DOMAIN_RULES.md` |

## Security

HTTPS to the API; AES-256-GCM encryption at rest for temporary story drafts; first-party tokens; CSRF header for cookie-based web sessions. See README § API security.

## Your rights

Depending on jurisdiction you may have rights of access, rectification, erasure, restriction, and portability. Account export and delete implement core requests; contact *[owner email]* for other requests.

## International transfers

Google, CARTO, Open-Meteo, and (if enabled) Gemini may process data outside your country. Contractual mechanisms depend on each provider's terms; owner/legal review required before publication.

## Children

The service is not directed at children under 16; *[owner policy on minimum age]*.

## Changes

We will update this draft after material code or provider changes. Published versions will carry a version date.

## Open questions for owner / legal

1. Legal entity, DPO/contact, and EU/UK representative if required.
2. Final hosting region(s) and whether CARTO PDPA/subprocessor PDFs (TV-888 E2) change the processor wording.
3. Whether AeroDataBox or other flight providers receive data in production profiles beyond local demo.
4. Cookie/consent banner requirements for web refresh cookies and map tiles in target markets.
5. Analytics (TV-717) scope if shipped before first public release.