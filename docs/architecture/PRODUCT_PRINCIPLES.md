# Tripventory product and architecture principles

**Updated:** 2026-12-14 · **Canonical Vision:** [Product Vision](../product/PRODUCT_VISION.md) (Architect Vision v2.0)

## 1. Shared Epistemic & Domain Architecture

1. **Five Epistemic Tiers (`A–E`):**
   - **A (Primary Facts):** Validated user flights, trip stops, GPS tracks, and place check-ins (`activity` + subtype tables), including qualified direct automatic GPS visits under OD-37 (not proximity alone).
   - **B (Read-Time Derived Projections):** Pure deterministic projections over `(Tier A + Tier D + World Graph)`. Do not materialize derived city/country propagations as synthetic `visit_episode` rows (`RV-01`). Always expose clickable `because` provenance and recompute dynamically.
   - **C (Zero-Authority Hypotheses):** Confined to `import_staging_proposal` / Discovery Inbox. Zero effect on counts, maps, locks, or `TP` until confirmed by the user.
   - **D (User Confirmed / Overridden):** Confirmed imports, `COUNT / TRANSIT` landing overrides, confirmed GPX dwell stops, transboundary country selections, and manual edits (taking precedence over imports while retaining audit history).
   - **E (Explicitly Unknown):** Missing flight numbers, `DATE_ONLY` flight times (`occupied_* = NULL`), or unmeasured metrics. Never fabricate `12:00` timestamps, `"XX000"` codes, or guessed visitor figures.

2. **Million-Entity `O(U)` Scaling:**
   - Never load global `geo_entity` or `geo_entity_relationship` graphs into JVM/client memory. Resolve only the user's `U` distinct touched `geo_entity_id`s (`U <= ~2,000`) + 1–2 hop ancestors in indexed SQL, then evaluate pure `:shared` `FootprintPolicy` over that `O(U)` subgraph.
   - Keep `geo_entity.entity_type` fixed at `('TERRITORIAL_UNIT', 'CITY', 'ATTRACTION', 'AIRPORT', 'TRANSPORT_HUB')`; use `place_detail.category_code` for the primary attraction type, not an exhaustive taxonomy; additional evidenced categories, designations and memberships are independent (section 4).
   - Use `pg_trgm` GIN + `lower(name) text_pattern_ops` prefix-first two-stage queries for place/airport autocomplete across 10M+ GeoNames aliases.

3. **Universal 6-Tier Rarity & Canonical `TP`:**
   - Shared `RarityTier(entityTp, trophyBonusTp)`: `COMMON(10, 25)` · `UNCOMMON(25, 50)` · `RARE(60, 125)` · `EPIC(150, 300)` · `LEGENDARY(400, 750)` · `MYTHIC(1000, 2000)`.
   - **Countries:** Annual international leisure arrivals (`<10k` Mythic .. `>=3M` Common).
   - **Commercial Airports (`AirportRarity` v2):** Requires commercial service (`scheduled_service`, `>=1k` commercial pax/yr, or curated historic service; GA fields get `null`). Base passenger scale (`<10k..>=5M`), with active `<250k`-pax airports within `150 km` same-landmass of a `>=1M` hub capped at `RARE` unless holding a physical extremity trait (`runway < 1,000 m`, `elevation > 2,800 m`, beach/ice surface, or curated special approach → `+1` tier promotion, explained verbatim). Permanently `CLOSED` commercial icons carry `VAULTED` + historical tier.
   - **Aircraft (`AircraftRarity`):** Documented airframe production totals (`>=2,000` Common .. `<10` active/retired classic Mythic).
   - **Places & Cities (`PlaceRarity` / `CityRarity`):** City-level progress is limited to national capitals and the curated World Top Cities 250 (`OD-11`). Cited official visitor numbers where published, else Geographic Accessibility Tier `(country leisure rarity + hub distance + elevation/roadless island)` (`RV-03`).
   - **Anti-Inflation:** Standardized Achievements and `TP` use fixed baselines (*UN-193*, *ISO-249*, *Extended Atlas*), de-duplicating sovereign/constituent replacements (`GB` vs. `England/Scotland/Wales/NI`) and crediting entity `TP` once per canonical `GeoEntity`.

4. **Distance & Methodology Honesty:**
   - Air distance (`FlightDistanceCalculator`, Haversine `R = 6371.0088 km`, `COMPLETED` + actual-destination `DIVERTED` segments), GPS-recorded PostGIS track distance, and straight-line trip-stop distance are never mixed. Missing historical non-flight transport data is normal and never framed as zero travel. API errors never render as zero.

5. **Reversible Soft-Delete & Concurrency:**
   - Deleting any flight, trip, or visit marks `activity.status = 'SOFT_DELETED', deleted_at = now()` (30-day Trash + restore; never hard-delete child `road_trip_*` rows except on `DELETE /api/v1/account`). Every active query filters `a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'`.
   - Timed activities lock per user via `UserTimelineLock` and validate UTC intervals via `TimelineValidator`.

## 2. Platform, Storage & Codebase Discipline

- **Kotlin-First & Pinned Toolchain:** Kotlin + Gradle Kotlin DSL across `:shared`, `:composeApp` (Material 3 shared UI on Android, iOS, Web/Wasm), `:androidApp`, thin Swift `iosApp` host, `:backend` (Spring Boot + PostgreSQL/PostGIS), and `:e2eTest` (Kotlin Playwright). Never add npm/JS worker toolchains or change [libs.versions.toml](../../gradle/libs.versions.toml) without owner approval and KMP compatibility verification.
- **Offline Storage (Zero-npm):** Persist large local history and snapshots (`airports`, `places/sets`, `flights`, `trips`, `visits`) via pure-KMP checksummed chunked storage (`expect/actual` app files on Android/iOS + Kotlin/Wasm IndexedDB), keeping `Settings` strictly for small preferences. Partition causal outbox streams (`TIMELINE`, `TRIP_TRACK:<id>`, `ENTITY:<id>`, `PREFS`).
- **Static Data Storage ([STATIC_DATA_STORAGE.md](STATIC_DATA_STORAGE.md)) & File Guardrails:** Zero datasets/i18n/polygons in `.kt` or Flyway `V*__.sql`. Use `Utf8Properties.parseStrict` for `.properties` (all 7 locales updated atomically), `.tsv`/`.json` manifests (`< 512 KB`) in `backend/src/main/resources/catalogue/`, binary/vectors in `composeResources`, and reproducible scripts for large open datasets. Keep every product `.kt` file **`< 48 KB`** (`verifyStaticDataPolicy` warns at `52 KB`, fails at `64 KB`).
- **Token-Efficient Agent Execution:** Read the ticket via `scripts/backlog-item.sh TV-xxx`; use [CONTEXT_DIGEST.md](../agent/CONTEXT_DIGEST.md) only to resolve missing locations, then read the touched binding rules and pinned contract; 1 ticket = 1 atomic PR (`< 350` net LOC target); run focused `scripts/check.sh <module> [filter]`, `scripts/check-changed.sh`, and `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh` (when UI changes); inspect CI failures strictly via `scripts/ci-failures.sh`.

## 3. UI Input Standards (MANDATORY, `OD-15`)

Applies to every screen on Android, iOS and Web/Wasm, present and future. A PR that adds a date input any other way is rejected.

1. **Date input = the step picker.** Dates are entered only through `explore/WhenPicker.kt` (tap-only tabs **Year → Month → Day → Until**; picking a value moves to the next step; tapping a chosen value clears it and what follows; future days disabled unless the field is explicitly forward-looking). Use the wrappers in `StepDateFields.kt`; do not hand-roll a new one:
   - `StepDateField` - one exact day (flight date, airport visit, observation date). `allowFuture = true` only for planned flights (reaches +3 years); `optional = false` hides the *clear* action.
   - `StepDateRangeField` - exact first day plus optional last day (road trips).
   - `StepWhenField` - flexible precision (year / month / day / range) where "some time in the past" (undated, Tier E, `UNKNOWN`) is the **default**, so a lazy user can confirm without picking anything. Resolve with `CheckInDates.resolve`.
   - The check-in sheet and the visit editor use `WhenPicker` directly with the same behaviour.
2. **Forbidden:** typed date text fields (`YYYY-MM-DD`, separate year/month/day boxes), Material `DatePicker` / `DatePickerDialog`, native date inputs, and any dialog or pop-up that hosts a date. Never invent a missing part of a date (`12:00`, 1 January for a year-only visit): the precision stays `YEAR` / `MONTH` / `UNKNOWN` (Tier E). Time-of-day and UTC-offset fields are separate, are not dates, and are unaffected.
3. **Inline, not pop-up (Compose Web safety).** Forms that re-render after saving (visit edit, check-in, date picking) open **in place**, not in a `Dialog`: a `Dialog` costs ~2 s to appear on Web and, when it closes while a button inside still has keyboard focus, Compose Web throws `IllegalArgumentException: layouts are not part of the same hierarchy`. Any handler that removes, hides or replaces the node that was just tapped must first call `LocalFocusManager.current.clearFocus(force = true)`; never re-create a subtree with `key(...)` in the same tick. Where a legacy `AlertDialog`/`Dialog` remains, its confirm and dismiss buttons clear focus first.
4. **Tests.** Web E2E drives dates with `Page.selectDate(tag, iso)` / `selectDay(tag, day)` in `WebE2ESupport` (locators by tag; zero typed dates); logic is covered in `CheckInPickerLogicTest` / `StepDateFieldsTest`.


## 4. Cross-feature consistency and regression prevention (MANDATORY)

Binding across all tiers and platforms; operationalizes existing owner decisions, not a change to them. Consult only the relevant subsection. Test/capture scope is defined once in [TEST_STRATEGY.md](../testing/TEST_STRATEGY.md#cross-feature-regression-gate).

### 4.1 Canonical identity; additive facets, not mutually exclusive labels

- One real collectible = canonical ID, one Been state, primary art and at most one entity TP award. Fixed entity type, primary attraction kind (`place_detail.category_code`), other verified kinds, designation (UNESCO cultural/natural/mixed), active set memberships and rarity are independent facets. A landmark can also be UNESCO and in World Icons. Show all applicable labels without duplicate rows/pins/awards; never invent membership or conflate a component with its separately inscribed property.
- Authoritative sources: primary place record, reviewed additional metadata, canonical UNESCO reconciliation, active `collection_member` joined to `SYSTEM_SET` (not `sight_catalog_entry` alone, which supplies editorial rank/art/category metadata). No stale/removed or private membership leaks.
- Preserve facets and stable IDs across DTOs, snapshots, search, filters, cards and maps; additive compatibility/codec migration where needed. Reuse localized label formatter (seven locales), dedupe by ID/code, distinguish designation and set labels, wrap or accessible overflow with all labels on demand. Unknown stays unknown. Reuse PlaceArt/rarity/TP.
- OR within a multi-select facet, AND across independent facets unless an approved contract differs. Canonical-ID union counts each once; individual set progress remains independent.

### 4.2 Single authority for actual evidence, membership and derived state

- Locate and reuse canonical owners before adding predicates/readers/writers. Current Been/collected/missing = `UserFootprintService.visitedEntityIds` / `FootprintPolicy`; history/forecast use pinned projections; sets use `CollectionProgressReader` and active SYSTEM_SET membership. Load once per request; UI and API eligibility agree, including lifecycle and OD-11. No screen-local approximation or bare `visit_episode` check as footprint.
- Apply existing policy for direct visits, qualifying stays, completed non-transit stops, applicable achievement confirmations and qualified GPS. No cancelled/planned/unconfirmed/transit, airport-only city credit, derived or soft-deleted facts. Explicit transboundary sides; surviving evidence preserves credit. Geographic links describe where a place is, not a visit. City scope uses official boundaries. Bounded indexed reads; no global graph loads.
- Search/preview/skip/staging never writes evidence, awards or progress. Failure/unknown/unauthorized/stale is not zero or empty. Scope pagination/cache by account, entity, query and edition.

### 4.3 One user action, one durable transaction

- One intent (including date precision and country sides) commits atomically in canonical service under existing lock; validate scope/permissions and roll back all writes on failure. No required client POST-then-PATCH.
- Enforce idempotency under lock via operation ID or explicit first-only invariant; double taps, lost responses, retries, concurrent devices and offline replay cannot duplicate history/awards. Preserve deliberate repeat visits, version/conflict/trash semantics; incompatible retry must not overwrite data. No partial success.
- Carry applicable fields and validation through DTOs, outbox, projection, archive/erasure and backward compatibility. No client-only workaround that loses durable state.

### 4.4 UI state and cross-screen invalidation

- Distinguish loading/refresh/paging/submitting/error/empty/skipped/success; disable incompatible actions synchronously. Retry the original request/cursor; preserve input. Skip/dismiss is session-only unless persistence is approved.
- Scope jobs/state by account/entity/query; cancel or guard obsolete responses; stable row IDs and correct focus (section 3). Failed writes never advance progress. Reconcile local card/list and invalidate affected footprint/map, sets, achievements/TP, history and offline projections via shared refresh paths.

### 4.5 Evidence-based merge gate

Cover changed invariants at the lowest meaningful layer, using existing tests when sufficient; new/changed end-to-end behavior requires real UI interaction coverage. Follow the [risk-based matrix](../testing/TEST_STRATEGY.md#cross-feature-regression-gate). Cite owners, tests/results and blockers concisely in PR. No fabricated results, waived required checks or stealth changes to owner decisions.

## 5. Premium, coherent UI (MANDATORY)

Modern premium travel collector product, not generic admin UI. Aim for 9/10 owner-visible finish; no invented numeric scores. Same design quality on all tiers/platforms. A functional but visually mediocre result fails acceptance; existing UI is a vocabulary reference, not a ceiling or excuse to repeat weak design.

### 5.1 Design from the existing product, not a blank canvas

- Inspect the nearest existing screen/component and reuse its design vocabulary. `TripventoryTheme.kt` owns brand blue/teal, semantic colors, light/dark, typography and 8/12/16/22/28 dp shapes. Use MaterialTheme/shared tokens; no per-feature palette, arbitrary typography, icon library or unrelated gradient. Introduce a shared component only for genuine reuse.
- Reuse AppChrome, ActionPill, cards, progress, StatIcons, flags, PlaceArt, rarity styles, date fields and screen states where appropriate. Rarity uses `RarityTier.accent()`; actual recognizable place art when available, honest category placeholder otherwise. Do not copy external branding or redesign unrelated screens.

### 5.2 Visual composition and interaction craft

- Craft every changed visible element (including text, identifiers, labels, buttons, filters, rows, cards, metrics and empty states) as part of the whole screen. Choose its visual role, emphasis, spacing, alignment and interaction deliberately; use shared primitives rather than one-off styling. Example: an airport identity in a flight card can lead with its IATA code in distinctive theme typography, then city and quieter airport name; in a dense list use a compact equivalent. Make key facts recognizable at a glance. No universal badge/card treatment or decoration for its own sake.
- **Explorable entity references:** when a known airport is mentioned in prose, summaries or compact metadata, default to the established rounded, tappable IATA chip (e.g. KRK) opening its airport card. Apply the same principle to other known, meaningfully explorable entities using their existing shared patterns. Reference `DiscoveryPromptChips.kt` (`PromptSentence`, `PlaceChip`, `AirportChipDialog`, `SightChipDialog`); extract/reuse the relevant component if currently private or feature-bound, rather than inventing a second style or destination. Resolve references from typed canonical data (including historical identity); never infer identity from arbitrary uppercase words. Preserve localized sentence flow, punctuation, wrapping, keyboard/accessibility, adequate hit targets and offline behavior. Avoid redundant nested actions when the enclosing control already opens that entity; use a deliberate compact/noninteractive variant for read-only exports, unavailable or ambiguous entities, or contexts where navigation would disrupt a task. Review changed entity mentions for discoverability and correct card destinations; no blanket restyling of unrelated screens.
- Clear hierarchy and primary action; editorial type for key facts, quieter metadata, aligned/tabular numbers. Deliberate 4/8 dp rhythm, breathing room and theme shapes. Avoid nested cards, excessive borders/pills, gratuitous shadows/glows/gradients, redundant headings and oversized controls.
- Real travel imagery, maps, flags and collector progress where meaningful; independently recognizable verified facets, no excessive colored badges. No decorative destination misrepresentation.
- Design relevant states (loading, populated, refreshing, partial/offline, empty, skipped, retry, confirmation, success), stable geometry/focus, feedback and preserved inputs. Clickable elements must look actionable and give clear hover (where supported), focus, pressed, disabled and selected feedback; keep hit targets generous and transitions stable. Purposeful restrained motion using existing patterns and, once TV-333 ships it, `rememberReducedMotion()` (until then honour the platform reduced-motion setting where available); no new per-feature animation framework.
- Phone/wide, light/dark, seven languages (including long PL/DE text), increased text scale: no clipping, horizontal overflow or unreachable actions. Semantic roles, keyboard/focus order, non-color status cues, WCAG AA contrast target, 48 dp default touch targets. Stable keys/lazy lists, existing art LOD/caches; no per-row expensive work.

### 5.3 Visual acceptance gate (independent of functional CI)

**Design verdict:** independently of the functional verdict, inspect the rendered UI as a critical product designer before approval. First judge the whole screen and its focal point, density, balance, alignment and visual rhythm; then inspect each changed element for typography, polish, consistency, affordance and state feedback. Ask whether it looks like a finished premium consumer travel product people would enjoy using, rather than a generic CRUD screen. Name concrete visible weaknesses and fix them, including awkward placement, clutter, flat hierarchy, raw data presentation or gratuitous ornament. Do not rubber-stamp a screenshot because data are correct or a reference was matched. If the reference is weak, improve the changed scope using the design system; escalate unresolved design to HIGH. Re-inspect affected captures after fixes. Report a separate pass/pending/fail verdict with concise screenshot-grounded observations; no invented scores. Visual failure blocks readiness regardless of CI. Static images cannot establish interaction quality: exercise changed interactions using the existing smoke/targeted checks.

Use the [risk-based visual matrix](../testing/TEST_STRATEGY.md#visual-quality-gate) as the sole capture schedule. Inspect actual rendered final UI against the nearest product reference, fix visible defects, and embed current screenshots immediately after `What you can try`. No mockups or artifact-only links; no before images. Real demo data, descriptive alt text, durable approved GitHub/repo-scoped URLs; verify rendering and source revision. Full captures/clip can be supplementary artifacts; no private data/public hosting without approval or screenshot binaries in product resources. Reuse valid unchanged captures; refresh only affected views after visual changes. Unavailable applicable capture/review = pending gate, not a pass: say "Visual gate: pending (cannot run the app here)" under the screenshots heading, and the PR may be marked ready only if the owner accepts that line. Images live on the orphan `pr-evidence` branch as `TV-xxx/<short-sha>-<view>.png`, linked as `https://github.com/<owner>/<repo>/blob/pr-evidence/TV-xxx/<file>.png?raw=true`; they never enter `main`. Capture with one of the two supported ways in [TEST_STRATEGY: How to capture](../testing/TEST_STRATEGY.md#how-to-capture-screenshots); do not invent another. Existing UI tests and accessibility/layout checks still apply; owner may explicitly approve tracked staged delivery. A green build alone is not visual approval.
