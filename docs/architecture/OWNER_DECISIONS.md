# Tripventory Product-Owner Decision Register

Authoritative ledger of locked product and domain decisions (`2026-12-09` v2.0 reset). Latest explicit owner decision overrides older prose. Agents must not alter any locked rule below without recording a new owner decision.

## 1. Product & Domain Reset Decisions (`OD-01`–`OD-10`, Locked 2026-12-09)

| ID | Area | Locked Rule |
| :--- | :--- | :--- |
| **`OD-01`** | **Attraction Visit Propagation** | Confirmed `ATTRACTION` visits always propagate at read time to their `CITY` **iff** linked via `WITHIN_CITY_BOUNDARY` (official municipal boundary; e.g., Colosseum -> Rome, Machu Picchu != Cusco), and always propagate to their confirmed `TERRITORIAL_UNIT` (using explicit side selection on transboundary sights spanning `>1` country). `AIRPORT -> CITY` is **never** inferred. |
| **`OD-02`** | **Historical Manual Flights** | Manual/offline flights allow optional `flightNumber` (nullable when unknown) and `DATE_ONLY` precision (`occupied_start_at = occupied_end_at = NULL`, zero fabricated `12:00` clock times). |
| **`OD-03`** | **Airport Transit Threshold** | `TV-100`/`TV-101` (`transitThresholdMinutes` default `360m`, range `30..1440m`, plus per-landing `COUNT / TRANSIT / AUTO` override) is canonical. Borderline `6h–12h` layovers appear only as non-blocking review chips in the Discovery Inbox. |
| **`OD-04`** | **Canonical Achievement Baselines** | Overview country counts follow the user's personal category toggles; standardized Achievements, `TP`, and future Rankings evaluate against fixed canonical baselines (*UN-193*, *ISO-249*, *Extended Atlas*) without sovereign/constituent double-counting (`GB` vs. `England/Scotland/Wales/NI`). |
| **`OD-05`** | **Universal 6-Tier Rarity & `TP`** | One 6-tier scale (`Common, Uncommon, Rare, Epic, Legendary, Mythic`) and fixed `RarityTier(entityTp, trophyBonusTp)` weights (`10/25`, `25/50`, `60/125`, `150/300`, `400/750`, `1000/2000`) apply across Countries, Commercial Airports, Curated Places/UNESCO, Capitals/Cities, Aircraft Types, World Sets, and 6-Tier Achievement Trophies. Entity `TP` is awarded once per canonical `GeoEntity` and recomputed dynamically. |
| **`OD-06`** | **Approved Catalogue Sources** | Wikidata (`CC0`), official UNESCO World Heritage coordinates/metadata (with attribution), OurAirports (Public Domain), and GeoNames (`CC BY 4.0`) are approved for curated `.tsv`/`.json` manifests and scripted importers. |
| **`OD-07`** | **Granular Privacy Defaults** | 100% `ONLY_ME` fail-closed defaults across all visibility scopes. Shared Wrapped/Collector cards and Trophy links publish revocable, pre-aggregated snapshots exposing zero flight rows, booking codes, exact timestamps, or GPS coordinates. |
| **`OD-08`** | **Soft-Delete Trash & GDPR Erasure** | Removing any flight, trip, or visit sets `activity.status = 'SOFT_DELETED', deleted_at = now()` (30-day Trash + restore; never hard-delete child trip/stop/GPS rows). `DELETE /api/v1/account` performs synchronous cascading hard-erasure of all user data, OIDC links, and auth sessions. |
| **`OD-09`** | **AI Reconstruction Boundary** | Stateless, opt-in-per-invocation LLM extraction writes strictly to `import_staging_proposal` (Epistemic Tier C) with mandatory passenger-name confirmation and deterministic `GeoEntity`/`TimelineValidator` checks; raw prompt PII is discarded after staging. Zero AI writes/merges on core records. |
| **`OD-10`** | **Freemium Boundary** | Core logbook, manual/CSV/`.ics`/GPX imports, World Atlas, Sets, Rarity, Offline, and standard Wrapped cards remain Free; Pro paywall packaging is deferred until post-`E5` for high-marginal-cost live schedule alerts, AI quotas, regional HD map packs, and premium Wrapped themes. |

## 2. First-Principles Collector Decisions (`FP-01`–`FP-06`, Locked 2026-12-09)

| ID | Area | Locked Rule |
| :--- | :--- | :--- |
| **`FP-01`** | **Commercial Airport Rarity v2 & Vaulted Icons** | Supersedes passenger-only `TV-109` v1: (1) Gate out non-commercial General Aviation fields (`rarity = null`); (2) Base passenger scale (`<10k` Mythic .. `>=5M` Common); (3) Cap active `<250k`-pax airports within `150 km` same-landmass of a `>=1M`-pax hub at `RARE` unless holding a physical extremity trait; (4) Promote `+1` tier (explained verbatim) for verified `runway < 1,000 m`, `elevation > 2,800 m`, beach/ice commercial surface, or curated special approach; (5) Grant permanently `CLOSED` commercial passenger icons **`VAULTED`** status + historical rarity tier. |
| **`FP-02`** | **Graduated Personal Airport States** | Track orthogonal per-airport counters `(flownTakeoffs, qualifyingStayLandings, transitLandings, groundVisits)` -> `FLOWN_GATEWAY`, `FLOWN_TRANSIT`, or `GROUND_VISITED`. `FLOWN_TRANSIT` collects the **Airport** and air km without counting the Country or City; take-off never counts a country by itself. |
| **`FP-03`** | **No Special Island Mechanism** | Integral islands (e.g., Madeira -> Portugal) count countries through standard non-transit flight-stay rules; no bespoke airport-to-island propagation mechanism. |
| **`FP-04`** | **No `ADMIN_REGION` Entities** | First-level sub-national administrative divisions (`ADMIN_REGION`) are excluded from canonical `GeoEntity` scope for now. |
| **`FP-05`** | **Collector-Focused Airport Pages** | Airport pages focus on rarity, physical runway/elevation/approach traits, dated IATA lineage, weather, and personal flight history; live terminal shower/lounge maps and live FIDS delay-board operations are excluded/postponed. |
| **`FP-06`** | **Tier C Discovery Prompts** | Post-import Discovery Inbox may present dismissible, opt-in Tier C prompts for open-jaw overland gaps, borderline layovers, and `Rare..Mythic`/UNESCO wonders near multi-day confirmed destination stays (never auto-marked). |

## 3. Architectural Review Safeguards (`RV-01`–`RV-03`, Locked 2026-12-09)

| ID | Unblocks | Locked Rule |
| :--- | :--- | :--- |
| **`RV-01`** | `TV-211` | **Retire write-time `DERIVED_PROPAGATION` rows:** Stop inserting synthetic `source = 'DERIVED_PROPAGATION'` rows in `VisitEpisodeService`, soft-delete legacy note-free synthetic rows in migration `V211`, and derive city/country propagation 100% at read time in `UserFootprintEngine`. |
| **`RV-02`** | `TV-210`, `TV-250` | **`DATE_ONLY` same-day transit default:** When a `DATE_ONLY` flight lands at airport `X` and another non-cancelled flight departs airport `X` on the **same local calendar date**, classify the landing at `X` as `FLOWN_TRANSIT` by default (does not count `X`'s country unless overridden to `COUNT`); next-day+ departure (or no onward flight) defaults to `STAY` (`COUNT`). |
| **`RV-03`** | `TV-230` | **Hallucination-free `PlaceRarity` / `CityRarity`:** Use cited official annual visitor figures when published; otherwise derive an explicit **Geographic Accessibility Tier** from `(parent Country leisure rarity + PostGIS distance to nearest >=1M-pax airport + elevation > 3,000m / roadless island flag)`. Never invent unverified visitor counts. |

## 4. Deferred Launch Operational Choices (`OP-01`–`OP-02`, Non-Blocking Until `TV-275`)

- **`OP-01` (Commercial Live Flight Schedule Plan):** Choose commercial AeroDataBox subscription tier before enabling live schedule search in production, or launch initially with manual/offline/CSV/`.ics` flows while keeping live lookup disabled (`503` graceful fallback).
- **`OP-02` (Production Telemetry Scope):** Default to backend-only PII-free Micrometer operational metrics (zero user IDs, routes, or client analytics SDKs) unless owner requests otherwise before launch.
