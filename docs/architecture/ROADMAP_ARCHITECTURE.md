# Tripventory v2.0 — First-Principles Architecture & Roadmap Blueprint

> Deep architectural reference for humans and cross-cutting design reviews. Routine single-ticket agent runs should **not** read this file—use `AGENTS.md` (auto-loaded), `docs/agent/CONTEXT_DIGEST.md`, and `scripts/backlog-item.sh --next <standard|advanced>`.

## 1. Five Reinforcing Product Systems

```mermaid
flowchart TD
    S1["1. Cold-Start Ingestion & Logbook (CSV, ICS, GPX+Dwell, DATE_ONLY Flights, Trips, 1-Tap Check-Ins)"]
    S2["2. O(U) Epistemic Travel Intelligence (Tiers A-E: Facts -> Read-Time Derived -> Inbox -> Overrides)"]
    S3["3. Curated World Catalogue & Dynamic Sets (~25k Destinations on 5-Type GeoEntity + place_detail)"]
    S4["4. Airport Collector 2.0 & Fleet Heritage (150km Hub Cap, +1 Extremity, Vaulted Icons, AircraftRarity)"]
    S5["5. Universal 6-Tier Rarity Progression & Wrapped (Trophies, Canonical TP, Vault, 9:16 Cards)"]

    S1 --> S2
    S3 --> S2
    S4 --> S2
    S2 --> S3
    S2 --> S4
    S3 --> S5
    S4 --> S5
    S5 -->|"Motivates next exploration & import"| S1
```

### The 7-Stage "Magical Reveal" First-Session Journey
1. **Drop-In Import:** User uploads 10–20 years of flights (*myFlightradar24, OpenFlights, Flighty, App in the Air*, or Calendar `.ics`) or GPX tracks. Dated historical IATA codes (`TXL`, `HKG` Kai Tak, `IST` Atatürk) resolve by flight date (`TV-223`).
2. **Deterministic Processing:** Confirmed past segments evaluate layovers in UTC (or `RV-02` same-day `DATE_ONLY` transit rules), separating `FLOWN_TRANSIT` connections from `FLOWN_GATEWAY` stays.
3. **Interactive World Reveal (`TV-255`):** World Atlas lights up with collected countries, transparently noting how many short transit hubs were excluded from country totals.
4. **Automatic Set Population:** Airport Sets (*Mega-Hubs, Polar, Extreme Approaches, Vaulted Icons*), Aircraft Fleet (`AircraftRarity`), and geographic spatial sets populate immediately.
5. **Retroactive Trophy Cascade (`TV-240..242`):** 6-tier Rarity Trophies and canonical `TP` unlock retroactively, populating the **Multi-Domain Rarity Vault**.
6. **Calm Tier C Discovery Inbox (`TV-256`):** Surfaces only high-leverage questions: `UNCONFIRMED` rows, `6h–12h` borderline layovers, open-jaw overland gaps, and `Rare..Mythic`/UNESCO wonders within `80 km` of multi-day stays.
7. **Exploration & Sharing (`TV-244, TV-270`):** User scrubs the cumulative Year/Era slider, explores `#/explore`, and exports privacy-redacted **9:16 Rarity Collector Cards**.

---

## 2. Canonical Catalogue Ontology vs. Dynamic Sets

Keep `geo_entity.entity_type` strictly at `('TERRITORIAL_UNIT', 'CITY', 'ATTRACTION', 'AIRPORT', 'TRANSPORT_HUB')` so all composite SQL foreign keys remain valid.

| Layer | Representation | Scale & Rule |
| :--- | :--- | :--- |
| **Territorial Units** | `TERRITORIAL_UNIT` + `territorial_unit_detail` | ~275 sovereigns, constituents (`England..NI`, `BQ/GG/SH/SJ`), dependencies, de facto units, Antarctica. Zero `ADMIN_REGION` rows (`FP-04`). |
| **Settlements & Capitals** | `CITY` + `city_detail` | ~235k GeoNames `cities500` backbone used only for optional trip-stop pick/search and internal propagation + ~195 national Capitals + a curated World Top Cities 250 list as the **only** city-level collectible/progress surfaces (`OD-11`); no stats, sets or rarity for other cities. |
| **Airports & Iconic Hubs** | `AIRPORT` (`airport_detail`), `TRANSPORT_HUB` | ~9,500 IATA/commercial airports (active + historic `CLOSED`) + ~300 iconic rail terminals, expedition ports, and passes. |
| **Landmarks & Nature** | `ATTRACTION` + `place_detail.category_code` | ~12,000–20,000 curated destinations subtyped as `CULTURAL_LANDMARK`, `NATIONAL_PARK`, `ISLAND`, `MOUNTAIN_PEAK`, `VOLCANO`, `WATERFALL`, `CAVE`, `GLACIER`, `DESERT`, `CANYON`, `CAPE`. Multi-point serial components live in `geo_entity_geometry` (`COMPONENT_POINT`)—never synthetic sub-attractions. |
| **Designations & Quests** | Unified `WorldSet` / `Collection` (`TV-213`) | *UNESCO World Heritage (~1,200)*, *World Capitals*, *World Icons 250*, *Legendary Approaches*, *Polar Circle (`>66.56°N`)*, and personal collections reference canonical `GeoEntity` IDs without entity duplication. |

---

## 3. Scalable `O(U)` Footprint & Attribution Matrix

Never load millions of `geo_entity` rows into memory. Query only the user's `U` touched `geo_entity_id`s (`U <= ~2,000`) + 1–2 hop ancestors in indexed SQL, then evaluate pure `:shared` `FootprintPolicy`:

| Target Type | Deterministic Qualification (Active `activity` Rows Only) | Never Qualifies From |
| :--- | :--- | :--- |
| **`AIRPORT`** | `COMPLETED`/`DIVERTED` flight origin (`flownTakeoffs`) or actual landing (`qualifyingStayLandings` vs. `transitLandings`) -> `FLOWN_GATEWAY` or `FLOWN_TRANSIT`; direct airport `VisitEpisode` -> `GROUND_VISITED`. | City/country visits, `PLANNED`/`UNCONFIRMED`/`CANCELLED` flights, overflights. |
| **`ATTRACTION` / `TRANSPORT_HUB`** | Direct `VisitEpisode` or non-transit `COMPLETED` trip stop (`is_transit = FALSE`). | Parent city/country visits; unconfirmed GPS proximity. |
| **`CITY`** | Direct `CITY` `VisitEpisode`, non-transit `COMPLETED` trip stop, or **read-time propagation (`RV-01`)** from a qualified `ATTRACTION` linked via **`WITHIN_CITY_BOUNDARY`**. | Airport arrival (`Invariant #7`); sights outside municipal boundaries; transit stops; GPS tracks alone. |
| **`TERRITORIAL_UNIT`** | `qualifyingStayLandings` (`stay >= transitThresholdMinutes` or `COUNT` override; `DATE_ONLY` same-day onward same-airport departure defaults to `TRANSIT` per `RV-02`), recursive read-time propagation from qualified `CITY`/`ATTRACTION` (filtered by `visit_episode_country_scope` on transboundary sights; respecting Western Sahara, `V23` Integral Overseas, and Category Replacements), or opt-in manual mark. | Take-off airport alone (`TV-100`); short transit landings; transit trip stops; unconfirmed GPS tracks. |

---

## 4. Epic Dependency Graph (`E0`–`E7`)

```mermaid
flowchart LR
    subgraph E0["E0: Foundation (DONE)"]
        T201["TV-201..206 Shipped"]
        T207["TV-207 RarityFilterBar & Emblems"]
    end

    subgraph E1["E1: O(U) Footprint Spine"]
        T210["TV-210 FootprintPolicy"]
        T211["TV-211 O(U) Repo & Read-Time Prop"]
        T212["TV-212 Multi-Source Yearly Stats"]
        T213["TV-213 Universal Collections & Sets"]
        T214["TV-214 Visit Edit & 30d Trash"]
        T215["TV-215 First-Time (★)"]
    end

    subgraph E2["E2: Airport Collector 2.0"]
        T220["TV-220 Facets & Vault (DONE)"]
        T221["TV-221 AirportRarity v2 & TVAP3"]
        T222["TV-222 Graduated Airport UI"]
        T223["TV-223 Dated IATA Cutovers"]
        T224["TV-224 AircraftRarity Catalogue"]
        T225["TV-225 Fleet, Sets & Connection Risk"]
    end

    subgraph E3["E3: Global Explorer"]
        T230["TV-230 place_detail & PlaceRarity"]
        T231["TV-231 Capitals & Cities"]
        T232["TV-232 Scripted UNESCO 1200"]
        T233["TV-233 Nature & Icons 250"]
        T234["TV-234 #/explore & Omni-Search"]
        T235["TV-235 Entity Card & 1-Tap Check-In"]
        T236["TV-236 Map Pins & Quick Capture"]
    end

    subgraph E4["E4: Trophies, Vault & Logbook"]
        T240["TV-240 6-Tier Trophy Evaluator"]
        T241["TV-241 Achievements API"]
        T242["TV-242 #/achievements & Vault"]
        T243["TV-243 Personal Records"]
        T244["TV-244 Life Logbook"]
    end

    subgraph E5_E7["E5-E7: Ingestion, Offline, AI & Wrapped"]
        T250["TV-250..251 DATE_ONLY Flights"]
        T252["TV-252..253 Multi-CSV & .ics"]
        T254["TV-254 GPX & Dwell Stops"]
        T255["TV-255..256 World Reveal & Inbox"]
        T260["TV-260..264 Chunked Offline & AI"]
        T270["TV-270..275 Wrapped, Privacy & GCP"]
    end

    T201 --> T207 --> T234
    T201 --> T210 --> T211
    T211 --> T212 --> T215
    T211 --> T213 --> T230
    T211 --> T214 --> T235
    T220 --> T221 --> T222 --> T255
    T220 --> T223 --> T252
    T224 --> T225 --> T234
    T230 --> T231 --> T234 --> T235 --> T236
    T230 --> T232 --> T256
    T230 --> T233
    T221 --> T240 --> T241 --> T242 --> T270
    T224 --> T240
    T230 --> T240
    T221 --> T243 --> T270
    T212 --> T244
    T211 --> T250 --> T252 --> T253
    T211 --> T254
    T252 --> T255
    T242 --> T255
    T210 --> T260
```
