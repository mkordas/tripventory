# Tripventory: Product Vision

**Architect Vision v2.0 · 9 December 2026**  
**Status:** Canonical product direction and locked Product-Owner decisions (`OD-01..10`, `FP-01..06`)  
**Tagline:** Collect the world.

> This document defines the long-term product identity and domain rules. See [IMPLEMENTATION_STATUS.md](../implementation/IMPLEMENTATION_STATUS.md) for what is currently shipped and [NEXT_BACKLOG.md](../implementation/NEXT_BACKLOG.md) for prioritized execution items.

## 1. Product thesis

**Tripventory transforms verifiable personal travel history into a living, automatically populated collection of the world.**  
Users never choose between a shallow scratch-map checklist and a sterile flight spreadsheet. They import or record how they actually travelled once—flights, multi-mode overland/sea trips, GPX tracks, and 1-tap place check-ins—and Tripventory deterministically illuminates the countries they genuinely entered, the commercial and vaulted historic airports they conquered, the aircraft fleet they flew, the world wonders and landforms they collected, the rare feats hidden inside their past, and privacy-safe collector artifacts worth sharing.

## 2. Core product principles

1. **History is the input; collection is the reward.** One confirmed travel fact cascades automatically into every eligible footprint, collection, rarity card, statistic, trophy, and Wrapped slide without duplicate manual entry.
2. **Epistemic honesty (`Tiers A–E`).** Primary facts (`A`), read-time deterministic projections (`B`), zero-authority Discovery Inbox hypotheses (`C`), user confirmations/overrides (`D`), and honest unknowns (`E`) never blur together. Never invent visits, fabricate missing timestamps, or silently merge uncertain records.
3. **Scarcity reflects human reality, not data noise.** `Mythic` and `Legendary` represent genuinely extraordinary places and aviation feats—never unmeasured suburban commuter strips or LLM-guessed visitor figures.
4. **Curated significance over POI bloat.** Collect ~25,000 high-significance destinations globally through dynamic World Sets, not millions of street-corner POIs.
5. **Tolerant of imperfect memory.** Historical flights and visits accept `DATE_ONLY`, `MONTH`, `YEAR`, or `UNDATED` precision and optional flight numbers without coercing fake `12:00` timestamps.
6. **Explainable provenance everywhere.** Every counted country, collected airport, set item, and trophy exposes a clickable `because` chain and supports reversible user overrides/undo.
7. **Single-player magic first; redacted pride when shared.** Everything defaults to `ONLY_ME` and works offline on mobile; sharing exports curated summary cards without exposing raw travel logs or GPS coordinates.

## 3. Five reinforcing product systems

1. **Cold-Start History Ingestion & Logbook:** Multi-format CSV auto-detection (*myFlightradar24, OpenFlights, Flighty, App in the Air*), RFC-5545 `.ics` calendar flight import, GPX track import with dwell-stop confirmation, `DATE_ONLY` historical flights, multi-mode retrospective/GPS trips, and 1-tap human place check-ins.
2. **Epistemic Travel Intelligence Engine:** Read-time deterministic footprint cascade (`UserFootprintEngine`), post-import **World Reveal** (*"Your World, Reconstructed"*), and a calm **Discovery Inbox** surfacing `UNCONFIRMED` imports, `6h–12h` borderline layovers, open-jaw overland gaps, high-signal landmark prompts near multi-day stays, and opt-in stateless AI booking/note extraction into staging (`Invariant #13, #15`).
3. **Airport Collector 2.0 & Aviation Heritage:** First-class collectible commercial airports with Commercial-Gate + Passenger-Base + PostGIS `150 km` Hub-Proximity Cap + `+1` Physical Extremity Rarity, **`VAULTED` Historic Closed Airports** (e.g., Kai Tak, Tempelhof, Tegel), dated IATA cutover resolution, orthogonal aviation traits (`MEGA_HUB`, `STOL`, `HIGH_ALTITUDE`, `POLAR`, `REMOTE_ISLAND`, `EXTREME_APPROACH`), graduated personal states (`FLOWN_GATEWAY`, `FLOWN_TRANSIT`, `GROUND_VISITED`), production-count `AircraftRarity` fleet shelf, and `PLANNED` multi-leg connection risk.
4. **Curated Global Explorer (`#/explore`):** Five stable structural `GeoEntity` types (`TERRITORIAL_UNIT`, `CITY`, `ATTRACTION`, `AIRPORT`, `TRANSPORT_HUB`) enriched with `place_detail` subcategories (`CULTURAL_LANDMARK`, `NATIONAL_PARK`, `ISLAND`, `MOUNTAIN_PEAK`, `VOLCANO`, `WATERFALL`, `CAVE`, `GLACIER`, `DESERT`, `CANYON`, `CAPE`), multi-geometry serial components, 13+ overlapping geopolitical country lenses, 100%-complete dynamic World Sets (*UNESCO World Heritage ~1,200*, *World Capitals*, *World Icons 250*, *Nature & Airport Sets*, spatial latitude/hemisphere sets), and unified Omni-Search.
5. **Universal 6-Tier Rarity Progression & Wrapped Studio (`#/achievements`):** One 6-tier rarity grammar (`Common`, `Uncommon`, `Rare`, `Epic`, `Legendary`, `Mythic`) across Countries, Airports, Places, Cities, Aircraft, World Sets, and 6-Tier Achievement Trophies; rarity-weighted Explorer Points (`TP`) on canonical baselines; Multi-Domain Rarity Vault; Personal Records; and 9:16 / 4:5 Collector Cards & Travel Wrapped.

## 4. Target UX & navigation

Five primary destinations (Material 3 NavigationBar on compact viewports, NavigationRail on wide viewports) plus universal **`+` Quick Capture** and **Settings**:
- **`Overview` (`#/overview`):** Opinionated World Passport (Interactive Atlas + Rarity filter + Flag Shelf + `TP`/Active Sets + Air/Trip Highlights + Year/Era scrubber).
- **`Explore` (`#/explore`, `#/explore/<id>`):** Map-first Living Atlas (OSM, curated attractions/UNESCO, individual vector art, Been and Want), Omni-Search, World Sets, Countries Explorer, Personal Collections, Collectible Entity Cards with 1-tap human check-in and optional qualified GPS automatic visits (OD-37) (zero exposed `stayGroupId` UUIDs).
- **`Flights` (`#/flights`, `#/flights/<id>`):** Smart Add Flight, Flight Import & Discovery Hub, My Flights, Personal Aircraft Fleet, Connection Risk, Rarest/Unvisited Airports, and Airport Collector Profiles (`#/airports/<code>`).
- **`Trips` (`#/trips`, `#/trips/<id>`):** Explicit mobile GPS recording, ordered-stop retrospective trips, GPX import/export, and the unified chronological **Life Logbook** view interleaving all activity types without a mandatory parent `Trip`.
- **`Achievements` (`#/achievements`):** Explorer Rank & `TP`, Multi-Domain Rarity Vault, 6-Tier Trophy Cabinet, Personal Records, and Travel Wrapped / Collector Card Studio.

### Visual identity and acceptance

Tripventory must feel like one beautiful, modern premium travel atlas across every surface, not a generic CRUD application with decorative travel icons. The user's next action and real travel story are immediately clear; restrained brand-led styling, intentional typography and spacing, original recognizable place art, flags, maps and collector details make it distinctive. New experiences must be visually coherent with the existing product rather than introduce a feature-specific design language. The sole dark app theme must stay coherent regardless of system appearance; narrow/wide layouts, localized labels, accessible controls and all interaction states matter equally. Functional correctness is only half of delivery: the rendered UI must be inspected and approved against [the binding premium UI standard](../architecture/PRODUCT_PRINCIPLES.md#5-premium-coherent-ui-mandatory).

## 5. Visit, transit & propagation laws

- **Airports (`FP-02`, `TV-100`):** Completed/diverted flights increment per-airport `(flownTakeoffs, qualifyingStayLandings, transitLandings)` using actual landing airport when diverted; non-flight airport visits increment `groundVisits`. `FLOWN_TRANSIT` (`stay < transit_limit`, default `6h`, or `TRANSIT` override; `DATE_ONLY` same-day onward same-airport departure defaults to `TRANSIT`) collects the **Airport** and air distance, **never** the Country or City. Take-off (`flownTakeoffs`) never counts a country by itself.
- **Cities (`OD-01`, `Invariant #7`):** Qualified by direct `CITY` check-in, non-transit `COMPLETED` trip stop, or **read-time propagation from a qualified `ATTRACTION` linked via `WITHIN_CITY_BOUNDARY`** (official municipal boundary only; e.g., Colosseum → Rome, Machu Picchu ≠ Cusco). Airport arrival never implies a city visit.
- **Countries & Territories (`OD-01`, `FP-03`, `TV-100..107`):** Qualified by `qualifyingStayLandings`, read-time recursive propagation from qualified cities and attractions (filtered by confirmed country side on transboundary sights; respecting Western Sahara city policy, `V23` Integral Overseas toggle, and UK/ISO-Expanded Category Replacements), or opt-in manual country marking. Integral islands count countries via standard flight-stay rules with no special island-propagation mechanism (`FP-03`).

## 6. Hard scope boundaries & strategic pruning

- **Out of scope:** Route planning/turn-by-turn navigation/POI routing · default-on/passive always-on GPS (OD-37 permits opt-in, time-limited automatic visits detected on the device) · home/base location & days-away analytics · expenses/budgets/payments · full user photo gallery · booking marketplace · AI mutation/dedup of core records · `ADMIN_REGION` sub-national entities (`FP-04`).
- **Simplified / Postponed:** Airport pages prioritize collector traits, physical runway/elevation facts, weather, and personal history rather than live terminal shower/lounge maps or FIDS delay boards (`FP-05`); dashboard customization is limited to lightweight section switches; opt-in social profiles & canonical leaderboards (`TV-276`) follow after single-player collection and 9:16 Wrapped cards ship; core collector/offline/imports remain Free (`OD-10`).

**Living Atlas expansion:** [OD-37 and TV-800–893](EXPLORE_LIVING_ATLAS.md) preserve canonical catalogue identity and existing scoring while adding private Want and qualified automatic GPS visits; not routing or a general POI catalogue.
