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

Modern premium travel collector product, not generic admin UI. Aim for 9/10 owner-visible finish; no invented numeric scores. Same design quality on all tiers/platforms. Mediocre UI fails even when functional; existing design is a vocabulary, not a quality ceiling.

### 5.1 Design from the existing product, not a blank canvas

- Inspect the nearest existing screen/component and reuse its design vocabulary. `TripventoryTheme.kt` owns the sole dark palette, typography and 8/12/16/22/28 dp shapes. Follow the [semantic design system](DESIGN_SYSTEM.md) for all shared and feature UI. Use MaterialTheme/shared tokens; no per-feature palette, arbitrary typography, icon library or unrelated gradient. Introduce a shared component only for genuine reuse. No light app variant or theme selector; independent export palettes and offscreen artwork fixtures may remain.
- Reuse AppChrome, ActionPill, cards, progress, StatIcons, flags, PlaceArt, rarity styles, date fields and screen states where appropriate. Rarity uses `RarityTier.accent()`; actual recognizable place art when available, honest category placeholder otherwise. Do not copy external branding or redesign unrelated screens.

### 5.2 Visual composition and interaction craft

- Craft every changed element (even labels, codes, metrics, controls and empty states) in context: deliberate hierarchy, typography, spacing, alignment and affordance; shared primitives, not decorative clutter. Flight cards: prominent IATA, city, quieter airport name; compact equivalent in dense lists.
- **Explorable references:** default to rounded clickable IATA chips (e.g. KRK → airport card) in prose, summaries and metadata; likewise other known entities. Reuse/extract `PromptSentence`, `PlaceChip`, `AirportChipDialog`, `SightChipDialog` (`DiscoveryPromptChips.kt`), not parallel styles/destinations. Use typed canonical identity, including historical codes; never guess from uppercase text. Preserve localized wrapping/punctuation, accessibility, hit targets and offline behavior. Avoid nested duplicate actions; plain/compact variants for exports, unknown/ambiguous identity or disruptive navigation. Verify changed references and destinations; no unrelated restyling.
- Clear hierarchy and primary action; editorial type for key facts, quieter metadata, aligned/tabular numbers. Deliberate 4/8 dp rhythm, breathing room and theme shapes. Avoid nested cards, excessive borders/pills, gratuitous shadows/glows/gradients, redundant headings and oversized controls.
- Real travel imagery, maps, flags and collector progress where meaningful; independently recognizable verified facets, no excessive colored badges. No decorative destination misrepresentation.
- Design relevant states (loading, populated, refreshing, partial/offline, empty, skipped, retry, confirmation, success), stable geometry/focus, feedback and preserved inputs. Clear affordance and hover (where supported), focus, pressed, disabled and selected feedback; generous targets, stable transitions. Purposeful restrained motion using existing patterns and, once TV-333 ships it, `rememberReducedMotion()` (until then honour the platform reduced-motion setting where available); no new per-feature animation framework.
- Phone/wide, dark-only regardless of OS/browser preference, seven languages (including long PL/DE text), increased text scale: no clipping, horizontal overflow or unreachable actions. Semantic roles, keyboard/focus order, non-color status cues, WCAG AA contrast target, 48 dp default touch targets. Stable keys/lazy lists, existing art LOD/caches; no per-row expensive work.

**Mobile-first composition (binding):** Start every new or materially redesigned screen at 390 CSS px (equivalent narrow logical layout on native), before designing the wide variant. The first usable viewport must prioritize the screen's actual job: relevant content, primary facts or the first meaningful decision, not repeated headings, nested cards, persistent global actions or explanatory chrome. Prefer flat sections, progressive disclosure and compact shared spacing; do not sacrifice 48 dp targets, safe areas, accessible text scaling, semantic labels or keyboard access. All data and actions remain reachable.

- Root destinations retain navigation and context-appropriate Quick Capture. On narrow detail/task routes (e.g. flight and place detail), prefer focused content with one clear back affordance and relevant local actions; suppress redundant global headers/navigation/FAB and their reserved space when the route has a reliable exit and no ongoing capture or critical status would be hidden. Deep links, browser/native back, return state, sync/error notices and active recording remain correct. Do not blanket-hide controls across all routes.
- Wide layouts intentionally recompose using columns, contextual side panels and existing shared tokens; do not stretch the phone layout or shrink the desktop layout. Verify 390 CSS px first, then a smaller supported phone width (e.g. 360 px), wide and relevant long-text/accessibility states. For changed layouts, inspect the initial viewport, meaningful content without unnecessary scrolling, bottom/safe-area clearance, and absence of duplicate headings/actions or clipped content. Use the existing risk-based screenshot/review gate; no arbitrary screenshot multiplication.

### 5.3 Visual acceptance gate (independent of functional CI)

**Design verdict:** critique actual final screenshots as a product designer, independently of functionality. Assess whole-screen focal point, balance, density, rhythm and each changed element's typography, polish, consistency, affordance and feedback. Would users enjoy this premium consumer app? Reject generic CRUD, clutter, flat hierarchy, raw data, awkward placement and gratuitous decoration, even if consistent with weak existing UI. Fix within scope, reinspect affected views; escalate unresolved design to HIGH. Exercise changed interactions, not just stills. Report per TEST_STRATEGY; visual failure blocks readiness regardless of CI.

Use the [risk-based visual matrix](../testing/TEST_STRATEGY.md#visual-quality-gate). Inspect current real demo screenshots via the [reviewer quick path](SCREENSHOT_REGISTRY.md#reviewer-quick-path); fix defects and reinspect. No vision or inaccessible evidence: mark pending, do not hunt or rebuild. No before images, mockups, private data, manual image links or screenshot binaries in product resources. The hybrid screenshot workflow selects views from the diff; override only where needed. Each set is isolated by PR, exact head SHA and frozen selection, with immutable GitHub image links on the evidence branch. Evidence labels its actual source (HEAD or already-built integrated snapshot); integration CI independently tests the proposed merge. Missing or incomplete captures/review remain pending, never a pass; see [TEST_STRATEGY: How to capture](../testing/TEST_STRATEGY.md#how-to-capture-screenshots). Existing UI tests and accessibility/layout checks still apply; owner may explicitly approve tracked staged delivery. A green build alone is not visual approval.
