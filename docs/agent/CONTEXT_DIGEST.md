# Agent context digest

Compact summary for agents. It does NOT replace the sources: `docs/product/PRODUCT_VISION.md` (vision), `docs/architecture/PRODUCT_PRINCIPLES.md` (engineering principles), `docs/implementation/NEXT_BACKLOG.md` (backlog). On conflict the sources win; the latest explicit owner decision beats everything. Read a full source only when the task touches an ambiguity listed below.

Backlog helpers: `scripts/backlog-item.sh TV-031` (one item), `--open` (items not yet implemented, one line each), `--list` (all ids). CI runs `scripts/check-digest.sh`; update this digest when the backlog gains items or priorities change.

## Product in one paragraph
Tripventory ("Collect the world") is a personal travel-history product: flights, visits, places, countries/territories, transport activities, statistics. History is a chronological list of independent activities and visit episodes, not a mandatory `Trip`. Deterministic code owns validation, dedup, overlaps and calculations; AI (future) only interprets and asks, never invents or merges facts.

## Vision pillars (status: vision, implement in backlog order)
Personal Logbook · Global Explorer (curated catalogue, collections, UNESCO/Top 1000) · Aviation Ecosystem · AI Travel Intelligence · Achievements/points/rankings · Travel Wrapped · Community. None of these are "out of scope"; do not build them ahead of backlog priority or owner decisions.

## Hard boundaries (reject scope drift)
Route planning/navigation/route search/POI suggestions · passive or always-on GPS · home/base, days away · expenses/budgets/payments · full user photo gallery · booking marketplace · AI dedup/merge/mutation of records.

## Priorities (backlog)
P0 dashboard + flight air-distance stats (TV-030..035) → P1 flight history/imports (TV-036..042), visits/countries (TV-043..048), transport capture (TV-049..053) → statistics/exports (TV-054..061) → UX/Material 3/a11y (TV-062..067) → platform/ops/privacy (TV-068..TV-080) → P4 long-term vision (TV-081..TV-107).
Missing historical transport data is normal; never let zero non-flight distance dominate the dashboard. Air distance is a labelled estimate, never mixed with other modes; cancelled flights excluded; planned/unconfirmed visibly distinguished.

## Domain rules that most often matter
- Flight = one segment; multi-leg = several records. Candidate selection → `PLANNED`.
- One canonical `GeoEntity`; collections reference it. Visits belong to entities, not memberships.
- Containment never implies a visit; propagation is explicit and typed. Airport arrival never implies a city visit. Countries are derived (TV-100): from completed flights when the stay after landing reaches the user's transit limit (default 6 h), and from road-trip city stops not flagged Transit; marking a country by hand is an opt-in profile mode (off by default). TV-101: the add-flight form previews countries a flight adds or removes; any landing can be overridden to count or transit; screens have `#/…` addresses (Overview default); flights open a full page; removing a flight is a soft delete. TV-102: de facto states are separate toggles (Kosovo first) right after UN observers; UK constituents replace the United Kingdom (+3 net, listed in full); web text is selectable. TV-103: the Overview shows a figures strip under the map (world %, countries + flags, flights, distance, airports, time in air, airlines), all time or per year, from `GET /api/v1/dashboard/overview-stats`. TV-104: the first Add Flight box takes an airport or a flight number; a number is looked up by date in the real schedule source (`POST /flights/search-by-number`), no destination needed. TV-105: the Overview is one clean page — a single travel card (figures + interactive map with hover wheel zoom + country panel linking to Settings or marking directly when manual marking is on), monthly activity, transport invitation; big numbers are locale-grouped. TV-106: weather loads automatically on flight and airport pages (Open-Meteo); calendar export and copy work on web, Android and iOS. TV-107: the Flights screen has only "My flights" with device-side filters on top (no separate timeline); ISO Expanded is four groups (BQ, GG, SH, SJ; +7 together, choose with the + button).
- No overlaps in one user's timeline without an explicit, semantically valid relation; never auto-shift times. Keep local time + IANA zone + UTC offset + UTC instant; compare in UTC.
- Manual correction beats import; keep field provenance. Deletion reversible by default.
- Offline-first on mobile; sync idempotent, FIFO, conflict-aware.
- Transport activity capture: (1) retrospective ordered city stops + mode, (2) explicit user-started GPS recording. Modes: car, motorcycle, campervan, train, bus, ferry, bicycle, walking, hiking, other.
  Trips screen: Record GPS is the first, visually distinct card and has its own mode; Add a past trip (own mode) works while recording, autosaves and ends with Done (the trip then sits in the saved list). The trip name is optional: only a typed name is `customTitle`, otherwise clients show the stops ("A → B") or "<mode> · <date>". Delete is sent after a 6 s undo window (client-side; server delete semantics unchanged). Distance caveats live in a small (i) hint. Modes are an compact exposed drop-down (max 280 dp, icon + name; tags `trip-mode` and `trip-mode-<MODE>`) (on foot is no longer offered; hiking covers it, legacy WALKING data still displays). Places, not "cities", is the user-facing word; optional start/end times are two tiny fields; adding stops shows a live straight-line km total and per-leg km; trip cards show country flags (an emoji, or `asset:KEY` for territories without one such as Transnistria, drawn with the vector flags); times use a Material time picker pill; the Record GPS card is greyed out where GPS is unavailable (web); the trip map labels places, has +/−/fit buttons, pinch/wheel zoom and pan, and never frames tighter than ~0.8°; the detail page states the mode in words. Trip cards show a dotted route strip (transit hollow/dimmed), a "★" before each country reached for the first time on the trip (every country is listed once; the detail page adds a one-line legend) (`firstTimeCountries`, computed by `CountryCatalogService.firstTimeCountriesByTrip` with the same counting rules as the country list: earliest of visits, flight stays and non-transit trip stops wins; a visit or flight on the same day beats a trip, an undated source ranks last, transit never counts) and open the trip page `#/trips/<id>`: offline world map (dashed straight lines between places, or the GPS track; routes over the antimeridian are unwrapped so the line stays continuous and a second copy of the land is drawn), places in order with leg km, and a plain-text summary to copy. The stats card adds highlights: longest trip, favourite mode, best year by countries.

## Stop and ask the owner before changing
Canonical entity identity · visit propagation · temporal-overlap semantics · achievement rules · privacy defaults · deletion semantics.

## Engineering quick reference
- Kotlin only; Gradle Kotlin DSL; versions pinned in the catalog; modular monolith (`:backend :shared :composeApp :androidApp :e2eTest`); package-by-feature.
- Flyway forward-only; Testcontainers PostgreSQL/PostGIS (no H2); parameterized SQL; static data per `docs/architecture/STATIC_DATA_STORAGE.md`.
- Tests: pure common-domain tests first; Ktor client via `MockEngine`; fakes for services; Playwright web E2E (PRs: `smoke` tests on Chromium; full Chromium/Firefox/WebKit suite nightly and before release); CORS preflight test when routes/origins change.
- Never commit secrets, dumps, booking emails or personal travel data.
- Maintainability: `docs/architecture/REFACTOR_PLAN.md` (proposed 2026-12-07) — App.kt is at the 64 KB guardrail; do refactor steps as separate behaviour-preserving PRs, never mixed with features.

## Token-efficient workflow
1. One backlog item per session; read the digest + that item only.
2. Run focused tests with `scripts/check.sh <module> [test-filter]` (quiet output). Leave the full target matrix to CI.
3. Do not re-read files you just edited; do not dump full Gradle logs.
