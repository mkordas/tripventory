# Domain and engineering quick reference (binding)

Read only the section(s) touched by your ticket, after the short root AGENTS.md. These are the detailed rules formerly in the always-loaded root instructions. One sentence was added with TV-353 (the "additive facets" rule under Canonical entities) and needs owner confirmation in OWNER_DECISIONS.md; everything else is moved text. Resolve ambiguities with [OWNER_DECISIONS.md](../architecture/OWNER_DECISIONS.md), [PRODUCT_PRINCIPLES.md](../architecture/PRODUCT_PRINCIPLES.md), and the ticket's pinned contract. Do not treat a short summary as permission to bypass a specific rule.

## Domain invariants
### Independent history

**Independent history:** No mandatory parent `Trip`. One flight = one segment; candidate selection creates `PLANNED`, never implicitly `COMPLETED`.

### Canonical entities and facets

**Canonical `GeoEntity`:** Fixed 5 types `('TERRITORIAL_UNIT','CITY','ATTRACTION','AIRPORT','TRANSPORT_HUB')`; primary subcategory lives in `place_detail.category_code`; verified additional categories, UNESCO designation and all active set memberships are additive facets, never exclusive alternatives. Render all applicable labels without duplicate rows/pins/TP. Collections reference entities without duplicating them; no `ADMIN_REGION` rows (`FP-04`); serial places use multi-geometry components (`COMPONENT_POINT`) without synthetic sub-attractions.

### Evidence authority

**Epistemic Tiers (`A–E`):** Primary facts (`A`, incl. qualified opt-in `GPS_AUTOMATIC` attraction visits per `OD-37`; uncertain GPS stays `C`) · Read-time derived projections (`B`, never write synthetic `DERIVED_PROPAGATION` rows into `visit_episode`, `RV-01`; always expose `because` provenance) · Zero-authority staging/Discovery Inbox proposals (`C`, zero AI dedup/merge/mutation of core records; always confirm passenger identity on bookings; curated strong Signature Places may be preselected in Travel Story review per `OD-62` and destination-equivalent cities default to their attraction in trip forms per `OD-64`, never written before save) · User confirmations/overrides (`D`, beat imports, retain provenance) · Honest unknowns (`E`, never fabricate `12:00` times, `"XX000"` flight numbers, or unvetted visitor counts).

### Geographic propagation

**Propagation (`OD-01, FP-03`):** Read-time only: `ATTRACTION -> CITY` iff `WITHIN_CITY_BOUNDARY` (official municipal boundary); `CITY/ATTRACTION -> TERRITORIAL_UNIT` recursively (transboundary sights use explicit country-side selection; respects Western Sahara, `V23` Integral Overseas, and UK `+3` / ISO-Expanded `+7` replacements). No special airport-to-island mechanism (`FP-03`).

### Flight and airport policy

**Airports & flights (`TV-100, OD-02, FP-02, RV-02`):** Airport arrival never counts a `CITY`. Track `(flownTakeoffs, qualifyingStayLandings, transitLandings, groundVisits)` -> `FLOWN_GATEWAY`, `FLOWN_TRANSIT`, `GROUND_VISITED`. Only `qualifyingStayLandings` (`stay >= transitThresholdMinutes` default 6h, or `COUNT` override; `DATE_ONLY` same-day onward same-airport departure defaults to `TRANSIT`) derive countries; take-off never counts a country by itself. Manual country marking is opt-in (off by default). Manual/historical flights allow optional flight numbers and `DATE_ONLY` (`occupied_* = NULL`), plus `MONTH`/`YEAR` precision for Travel Story historical segments (`OD-63`).

### Rarity and TP

**Universal 6-tier Rarity & `TP` (`OD-04, OD-05, FP-01, RV-03`):** `RarityTier` (`Common..Mythic`) + canonical-baseline `TP` evaluate dynamically without sovereign/constituent double-counting. Commercial Airport Rarity v2 gates out GA fields (`null`), caps active `<250k`-pax airports within `150 km` same-landmass of a `>=1M` hub at `RARE` unless holding a physical extremity trait (`+1` tier), and marks permanently `CLOSED` commercial icons `VAULTED`. Reject closed-airport flights only when a confirmed closure date + source exist (`TV-098`). `PlaceRarity`/`CityRarity` uses cited visitors else Geographic Accessibility (`RV-03`). A transboundary attraction takes the lowest tier among its countries as its country input (unknown if any side is unknown).

### Timeline, deletion, privacy and scope

**Timeline, delete, privacy & boundaries:** Compare timed intervals in UTC under `UserTimelineLock` + `TimelineValidator` (preserve local time + IANA zone + offset + UTC instant; overlaps require typed `ActivityRelation`; uncertain `WINDOW` intervals from Travel Story never trigger false conflicts per `OD-63`). Deletions set `activity.status = 'SOFT_DELETED', deleted_at = now()` (preserve child trip/stop/GPS rows except on `DELETE /api/v1/account`, `OD-08`). Fail-closed `ONLY_ME` privacy & Google `(issuer, sub)` OIDC in non-local profiles. Out of scope: route planning/navigation/POI routing, default-on passive GPS (OD-37 permits opt-in qualified live automatic visits), days-away analytics, expenses/payments, user photo gallery, booking marketplace. Travel Story narrowly permits private editable/inferred travel bases and birth date/year solely for story interpretation (`OD-60`) and encrypted temporary story drafts expiring within 7 days (`OD-61`). Stop and ask before altering identity, propagation, overlap, achievement, privacy, or deletion rules.

### City visibility

**City visibility (`OD-11`):** visible city stats/sets/rarity exist only for national capitals + the curated World Top Cities 250; other cities are derived internally, never shown as progress. Visiting an attraction still propagates to its city/capital and country at read time. Road-trip stop entry is optional; city suggestions are dismissible opt-in Tier C prompts, never required or backfilled. Per `OD-64`, reviewed destination-equivalent cities default to their attraction in trip forms with a one-tap "Just the town" toggle.


## Engineering and testing
### Scale and SQL

**Architecture & `O(U)` scale:** Modular monolith (`domain` / `application` / `infrastructure`, parameterized SQL in `infrastructure/jdbc`, stable UUID PKs). Never load full `geo_entity` graphs into memory—query only a user's `O(U)` touched entities + 1–2 hop ancestors in indexed SQL; use `pg_trgm`/prefix-first search.

**Footprint scope (owner rule):** Materializing the user's complete footprint (`UserFootprintService.visitedEntityIds`/`footprint`) is allowed only for operations that inherently need all of it (collection progress, overview, achievements, import reveal). Entity-scoped and candidate-scoped operations (entity card, Memory Hunt pages, set member lists) must not materialize unrelated parts of the footprint: read only facts about the touched entities, for example `UserFootprintService.presentAmong` for attraction/hub candidates, run through the same `FootprintPolicy`. City and country presence also depends on propagation and flights, so it has no scoped path yet; do not add a parallel predicate, extend the service.

**DB-backed shared caches:** Keep cache hits and waits for another request's cache build outside a database transaction, including one inherited from a caller. Recheck the cache after acquiring the build gate; open the required transaction for the winning reader only and preserve its snapshot/consistency contract. This is not a reason to move required write, row-lock or advisory-lock operations out of their owning transaction, or to change pure in-memory or packaged-file caches. Regressions should hold one cold build, exercise a follower through the normal Spring entrypoint (including proxy advice), and assert connection borrows and SQL/read counts for the follower and a later warm hit, not elapsed time alone.

### Platform bridge ownership

**New platform capabilities:** Put each capability in a named `<Capability>Bridge.kt` in commonMain with matching actual files in each target source set. Keep the existing package and targeted test surface; put private platform helpers beside their actual. Do not append unrelated capabilities to shared `PlatformBridge.kt` files or move existing symbols just for this rule. Extend an existing capability in its own bridge.

**Before parallel claims:** Put exact capability paths and any shared exception in the ticket's touch list. One-shot location and confirmed link sharing belong in different bridge files. If an open PR must touch the same legacy declaration, verify the exact pair with `git merge-tree` and order the PRs only if they actually conflict. This does not replace target compilation.

### Explore lens copy ownership

Keep new lens-only string constants in the lens package (for example `UiTextExploreLenses.kt`), not appended to `UiTextWorld.kt`. In each of the seven locale packs, use a small named subsection at the lens's own stable anchor instead of extending the same shared layer block. Keep existing keys, values and placeholders unchanged during a move. When lenses overlap, compare exact heads: a shared translation file alone is not a conflict, and separate copy does not resolve a behavior conflict in `ExploreMapScreen.kt`.

### Static data and file size

**File & static-data guardrails (`docs/architecture/STATIC_DATA_STORAGE.md`):** Product `.kt` files `< 48 KB` (`verifyStaticDataPolicy` warns `52 KB`, fails `64 KB`). Zero datasets/i18n/polygons in `.kt` or Flyway `V*__.sql`: use `Utf8Properties.parseStrict` (update all 7 locales `en,pl,de,es,fr,it,pt` under section anchors, not all at EOF), `.tsv`/`.json < 512 KB` in `backend/src/main/resources/catalogue/`, vectors/binaries in `composeResources`, and pure-KMP chunked local storage (no npm/JS DB workers).

### Migrations

**Flyway parallel safety:** Forward-only migrations named `V<ticket>__<slug>.sql` (e.g., `V211__...`; `out-of-order: true` is enabled so parallel PRs never collide).

### Date input and focus

**UI input standard (mandatory, `OD-15`, `PRODUCT_PRINCIPLES.md` §3):** every date is entered with the tap-only Year → Month → Day (→ Until) step picker via `StepDateField` / `StepDateRangeField` / `StepWhenField` (`composeApp/.../StepDateFields.kt`). Never typed dates, Material `DatePicker`/`DatePickerDialog`, or a pop-up hosting a date. Release focus (`clearFocus(force = true)`) before removing a tapped node; prefer inline forms over `Dialog` on Compose Web.

### Test technology

**Testing:** Pure common/seeded property tests first; `MockEngine` for Ktor; fakes for services; Testcontainers PostGIS (never H2, never live providers/PII) for SQL/migrations/HTTP/CORS preflight; Playwright Wasm E2E (`smoke` on PRs, full browser matrix nightly/release; locators only, zero fixed sleeps, zero console/page errors, race/overlap checks).

**PostGIS fixture isolation:** Share the container, not the database. For each new stateful Spring integration suite, use a unique `SharedPostgisContainer.jdbcUrlFor("tripventory_<suite>_test")` database; do not reuse `tripventory_test`. Keep `tripventory.local.demo-data.enabled=false` for feature tests and insert only the rows they need. A suite proving demo bootstrap may enable it in its own database. Before pushing, inspect the effective Spring profile/properties and database name together; do not rely on `@AfterEach` cleanup for rows inserted by Spring context startup. When changing seed behavior or database isolation, keep the full required backend shard and include a non-seeded neighboring suite in the focused check when possible.
