# Explorer Rank Calibration Dossier — Edition D: The Atlas Odyssey (TV-410)

**Status:** OFFLINE PROPOSAL FOR TV-408 · POSTGIS RECHECK PENDING (no runtime, scoring, enum or feature-flag change).
**Keep `tripventory.achievements.explorer-rank-enabled=false`** until TV-408 explicitly approves the exact table and TV-409 implements and passes release checks.

## Recorded inputs and reproducibility

| Input | Value |
|---|---|
| Base commit | `3e3f28d` (`main`, before TV-410 claim) |
| OurAirports pinned mirror | `davidmegginson/ourairports-data` @ `b025de815aa02d2f0e4de740fb469f73d130e5ce` |
| `airports.csv` SHA-256 | `fc01f53f6bf92a1082836cc6d0c80d4cb35182c8003555f4e56ec60c90765921` |
| `runways.csv` SHA-256 | `4d03c6653baf6388a7f32773446be39d7a1e4ef7865e1871f20c9261558a4dc9` |
| UNESCO snapshot | `whc001` (`1,273` properties: `991` Cultural, `240` Natural, `42` Mixed) |
| Curated World Sets | `WORLD_ICONS_250` (`250`), `WORLD_ISLANDS` (`49`), `WORLD_NATIONAL_PARKS` (`32`), `WORLD_PEAKS_VOLCANOES` (`53`), `WORLD_WATERFALLS_CAVES_DESERTS` (`45`) |
| Machine-readable artifact | [`explorer-rank-calibration-fixtures.json`](explorer-rank-calibration-fixtures.json) |
| Hermetic OurAirports slice | `backend/src/test/resources/calibration/ourairports-calibration-airports.csv` (`533` airports, incl. active `>= 1M` hubs within `160 km` of any fixture airport) & `ourairports-calibration-runways.csv` |
| Production scoring rules | `OD-04` / `OD-05` / `OD-42`: entity weights `10 / 25 / 60 / 150 / 400 / 1,000`; trophy bonuses `25 / 50 / 125 / 300 / 750 / 2,000` (6-tier cumulative `25 / 75 / 200 / 500 / 1,250 / 3,250`) |

### Reproduction commands

```bash
# Offline verification against bundled repository catalogue (zero network required)
python3 scripts/calibrate-explorer-rank.py --verify

# Full regeneration against the pinned OurAirports snapshot
source scripts/lib/ourairports-offline.sh && ourairports_fetch /tmp/ourairports
python3 scripts/calibrate-explorer-rank.py --ourairports-dir /tmp/ourairports --generate --export-ourairports-slice --verify

# Real PostGIS Testcontainers verification against AchievementService.achievements(AchievementInputs)
CHECK_NO_RETRY=1 scripts/check.sh backend '*ExplorerRankCalibration*'
CHECK_NO_RETRY=1 scripts/check.sh shared '*ExplorerRank*'
```

Current revision: offline verification passed for all 42 scenarios. PostGIS and shared checks must be rerun on this revision.

**Catalogue maintenance note (2026-12-25):** The dossier tables below preserve the original proposal snapshot. The regenerated machine-readable artifact is the current evidence: ISO-249 entity TP 53,675, UN-193 entity TP 31,840, absolute non-flight ceiling 75,275 TP, broad collector 79,635 TP. The 70-country synthetic case adds four documented regular airports to preserve the Stage IX boundary witness. No thresholds, production rules or feature flags changed.

---

## 1. Real seeded catalogue census

> A loose sum of maximal domain or family totals is an **upper bound**, not an achievable traveller history. Unknown/unavailable items are reported separately and earn `0 TP` (never guessed).

### 1.1 Canonical entity TP by domain and rarity

| Domain | Common (10) | Uncommon (25) | Rare (60) | Epic (150) | Legendary (400) | Mythic (1,000) | Unknown / Unscored | Total Scored | Entity TP Sum |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| **Countries — ISO-249** *(canonical TP baseline)* | 52 | 45 | 48 | 46 | 25 | 33 | 0 | 249 | 54,425 |
| *— subset: UN-193 member states* | *48* | *42* | *36* | *30* | *21* | *16* | *0* | *193* | *32,590* |
| **Aircraft types** (`aircraft-types.tsv`) | 7 | 48 | 54 | 48 | 9 | 10 | 0 | 176 | 25,310 |
| *— IN_PRODUCTION* | *4* | *10* | *7* | *8* | *3* | *2* | *0* | *34* | — |
| *— OUT_OF_PRODUCTION* | *3* | *38* | *47* | *40* | *6* | *8* | *0* | *142* | — |
| *— excl. cargo, military transports & prototypes (`A225, BLCF, A3ST, A337, B37M, MC21, A400, AN12, AN26, AN32, DHC5`)* | *7* | *46* | *53* | *46* | *9* | *4* | *—* | *165* | *18,900* |
| **Active IATA airports** *(OurAirports `b025de8` + `AirportRarityV2`)* | 368 | 527 | 1,064 | 406 | 273 | 353 | 2,345 | 2,991 | 603,795 |
| **Sights & UNESCO** *(entity TP not catalogued)* | — | — | — | — | — | — | all | 0 | 0 |

Key census findings:
- **Countries (`ISO_3166_1_ENTITY`):** All `249` territories carry a leisure-adjusted arrival estimate (`tourist-arrivals.properties` × `tourist-leisure-share.properties`). `16` of the `33` Mythic territories are UN members (many with extreme travel restrictions or conflict), and `17` are remote/uninhabited non-UN territories (e.g., `BV, HM, IO, UM, TF, GS`).
- **Aircraft (`aircraft-types.tsv`):** `121` of `176` types are `RARE+`. Excluding cargo/military transports and uncertified prototypes (`A225, BLCF, A3ST, A337, B37M, MC21, A400, AN12, AN26, AN32, DHC5`) leaves **`0` active passenger Mythic aircraft** in production — the remaining `4` Mythic entries (`CONC, B74S, B731, T144`) are retired classics.
- **Airports (`OurAirports b025de8` + `airport-passengers.tsv`):**
  - `airport-passengers.tsv` has `4,356` rows.
  - `OurAirportsCommercialFilter` retains `6,162` rows (`5,336` active with a unique IATA code).
  - `AirportRarityV2` breakdown over the `5,336` active IATA airports:
    - `PASSENGER_BASE`: `2,408`
    - `HUB_CAPPED`: `469` (capped at `RARE` within `150 km` of an active `>= 1M` hub)
    - `EXTREMITY_PROMOTED`: `60`
    - `HUB_CAPPED_EXTREMITY_PROMOTED`: `54`
    - `NOT_COMMERCIAL` (`scheduled_service = false`): `1,328` (unscored)
    - `NO_PASSENGER_FIGURE`: `1,016` (unscored)
    - `ZERO_PASSENGERS`: `1` (unscored)
  - Total active TP-eligible airports: **`2,991`** (`2,096` are `RARE+`).
- **Sights & UNESCO deduplication:**
  - `WORLD_ICONS_250` = `250`; `ISLANDS_AND_NATURE` union = `179` (`49` islands + `32` parks + `53` peaks/volcanoes + `45` waterfalls/caves/deserts; `128` overlap with `WORLD_ICONS_250`).
  - `UNESCO_SITES` = `1,273` properties (`6,611` serial components deduplicated to one entity per `unesco_ref`).
  - `unesco-curated-map.tsv` maps `100` curated slugs to canonical UNESCO UUIDs (`99` in `WORLD_ICONS_250`, `26` in `ISLANDS_AND_NATURE`). Zero duplicate entities exist.
  - Sight entity TP is currently `0` (sights contribute trophy TP only).

### 1.2 Achievement manifest families (`backend/src/main/resources/catalogue/achievements.json`)

The manifest currently defines **`24` families** (`18` six-tier + `6` UNESCO one-shots), **not** `18` as earlier noted in `EXPLORER_RANK_PROPOSAL.md`:

| Group | Count | Formal TP Ceiling | Resolver Status |
|---|---:|---:|---|
| Resolved 6-tier families (`un193, iso249, airport_rarity, vaulted_time_traveller, fleet_collector, unesco, islands_nature, world_icons`) | 8 | 26,000 | Resolved via `11` sets in `CompositeAchievementMembership` |
| Resolved 1-shot UNESCO families (`nature_masterpieces`, `echoes_of_civilization`, `best_of_both_worlds`, `where_worlds_meet`, `earth_living_museum`, `heritage_complete`) | 6 | 7,350 | Resolved via `UNESCO_*` sets |
| Unresolved 6-tier families (`extended_atlas, capitals, high_altitude, polar_hemispheres, border_crosser, top_cities, mega_hubs, extreme_approaches, remote_islands, equatorial_belt`) | 10 | 32,500 | `resolved = false` (`0 TP` today) |
| **Total manifest (formal ceiling)** | **24** | **65,850** | **14 resolved / 10 unresolved** |

**Resolver-achievable trophy ceilings (honest gaps found):**
- **`islands_nature` cannot reach `MYTHIC`:** `179` catalogued sights < `250` threshold → maximum achievable is `LEGENDARY` (`1,250 TP`, `-2,000 TP` below formal).
- **`vaulted_time_traveller` cannot reach `MYTHIC` and currently resolves to `0`:**
  - `airport-historic-vault.tsv` lists `10` entries (< `12` `MYTHIC` threshold).
  - In pinned OurAirports `b025de8`, only **`4`** rows match `type=closed` (`IL-0021`, `KH-0003`, `MS-0001`, `VC-0001`). `KDEN` matches open Denver (`large_airport`), `ENFB` is `heliport`, and `VHHX, EDDI, EDDT, LGAT` are absent.
  - Because `OurAirportsImportService` clears `current_iata_code` on `CLOSED` rows and both `JdbcAirportCatalog.findByIds` (`WHERE btrim(coalesce(a.current_iata_code, '')) <> ''`) and `AirportSnapshotService.airportsByIds` (`!it.iataCode.isNullOrBlank()`) filter out blank IATA codes, closed vaulted airports currently contribute **`0` entity TP and `0` `vaulted_time_traveller` progress**.
- **Current resolver-achievable trophy ceiling:** `26,000 − 3,250 (vaulted) − 2,000 (islands_nature MYTHIC) + 7,350 (one-shots)` = **`28,100 TP`** (`29,350 TP` if the `4` closed vaulted matches were resolved in a future ticket; out of scope for TV-410).

---

## 2. Calibration profiles

### Discovery balance and first sessions

**Decision for TV-408.** Keep one canonical TP total. Adopt the proposed opening bands independently of the scoring decision. Test the balanced policy below before freezing the higher bands. A threshold adjustment alone cannot reverse two travellers' order. Changing the TP economy requires explicit approval and a separate implementation in the canonical calculator with matching receipts, corrections and exports. TV-409 must never apply a hidden multiplier.

**Baseline.** For each of 42 synthetic histories, remove countries, sights, aircraft, airports and all aviation separately and rerun the resolver, including trophies. These are controlled attribution experiments. Holding sights fixed while removing country IDs isolates a scoring domain and does not model visit propagation. The comparison uses the same thresholds in every column. No real user data, route feasibility inference or population percentiles.

**Candidate.** Let G be the recomputed total with no aviation, A the difference from today's total, C distinct confirmed ISO entities and P distinct canonical sights in these sets. Merge mapped slugs and UNESCO references before counting. The candidate total is

`G + min(A, 1000) + floor(max(A − 1000, 0) / 4) + 50 × max(C − 4, 0) + 30 × P`.

The first 1,000 aviation TP retain full value. Later aviation discoveries still contribute, with rounding applied once to the whole collection. A five-country milestone starts the breadth bonus. A confirmed sight adds modest credit between trophy thresholds. Recompute from sets after edits, regardless of logging order. This replaces any future overlapping entity bonus in the experiment. Never stack both. Revisit the weights before including the wider place catalogue: mass imports of low-effort places, catalogue growth and the perceived loss for aviation specialists are material risks.

| Profile | Current TP / stage | Balanced TP / stage |
|---|---:|---:|
| `local_road_weekend` | 35 / 1 | 95 / 1 |
| `ordinary_european_holiday` | 165 / 2 | 465 / 4 |
| `frequent_hub_flyer_transit` | 1,530 / 7 | 3,036 / 8 |
| `non_flying_rail_road_explorer` | 1,590 / 7 | 4,590 / 10 |
| `unesco_city_specialist` | 2,790 / 8 | 10,300 / 12 |
| `multi_continent_generalist` | 4,435 / 10 | 8,845 / 12 |
| `non_flight_overland_veteran` | 5,665 / 10 | 18,805 / 14 |
| `island_territory_collector` | 14,965 / 13 | 12,820 / 13 |
| `historical_vaulted_specialist` | 14,755 / 13 | 11,755 / 13 |
| `rare_airport_aircraft_collector` | 22,615 / 15 | 11,447 / 13 |
| `experienced_near_un_completion` | 43,050 / 18 | 44,605 / 18 |
| `long_term_broad_collector` | 80,385 / 20 | 75,426 / 20 |
| `first_flight_unknown_type` | 20 / 1 | 20 / 1 |
| `beginner_5` | 165 / 2 | 305 / 3 |
| `family_8` | 325 / 3 | 765 / 5 |
| `holiday_15` | 510 / 4 | 1,540 / 7 |
| `city_breaks_20` | 700 / 5 | 2,310 / 8 |
| `weekends_30` | 1,130 / 6 | 3,720 / 9 |
| `europe_45` | 3,355 / 9 | 8,045 / 11 |
| `backpacker_70` | 3,760 / 9 | 10,750 / 12 |
| `advanced_100` | 5,975 / 10 | 15,803 / 14 |
| `independent_133` | 9,920 / 12 | 22,902 / 15 |
| `collector_160` | 15,970 / 14 | 31,513 / 16 |
| `collector_170` | 19,970 / 15 | 36,013 / 17 |
| `un_193` | 41,370 / 18 | 60,052 / 20 |
| `crew_60` | 7,045 / 11 | 7,726 / 11 |
| `photographer_80` | 5,930 / 10 | 16,600 / 14 |
| `heritage_65` | 5,915 / 10 | 23,965 / 15 |
| `broad_regular_only` | 39,075 / 17 | 65,098 / 20 |
| `broad_no_aviation` | 32,440 / 17 | 62,690 / 20 |
| `near_regular_only` | 25,540 / 16 | 40,227 / 18 |
| `broad_without_countries` | 47,945 / 18 | 12,736 / 13 |
| `broad_no_mythic_or_fleet` | 51,660 / 19 | 68,245 / 20 |
| `broad_without_rare_hubs` | 45,075 / 18 | 66,598 / 20 |

**Interpretation.** The broad collector earns 47,945 of 80,385 TP from aviation today (59.6%). Under the candidate, aviation supplies 12,736 of 75,426 (16.9%). Tapering alone leaves 45,176. Adding only sight credit yields 100,335. The paired flight-free case achieves 62,690 from identical country and place evidence. That margin is only 2,690. This demonstrates feasibility in a synthetic collection, not typical attainability. The 133-country scenario is illustrative and uses no private travel history. The 193-member case is a mathematical stress test, never a recommendation to visit restricted destinations.

**Finale.** Compare 60,000 alone, 60,000 with 100 UN members and five continents, and 60,000 with either that breadth or 500 UNESCO properties or 200 World Icons. The JSON uses positive country witnesses for a conservative continent lower bound. False means unproven, never a production exclusion. Check boundary cases at 59,999/60,000, 99/100, four/five continents, 499/500 UNESCO and 199/200 icons. Prefer TP alone under the standing contract. The extra gates can strand a traveller at full progress and would require an explicit rule change.

**Coverage.** The 14 original cases below are supplemented by 28 profiles including empty, outbound, return, corrections via paired snapshots, occupation of every rank, specialists and matched histories without extreme airports or historic aircraft. The complete JSON includes six uniform shocks (±10%, ±25%, ±50%) for each non-duplicate baseline, 12 save/import transitions and all domain comparisons. The [first sessions contract](EXPLORER_RANK_PROPOSAL.md#first-sessions-and-returning-travellers-tv-409-acceptance) uses the current TP policy.


### Original 14 fixtures

> **Fixture occupancy is NOT a user-population distribution.** The original rows below were previously resolved through real PostGIS `AchievementService.achievements(AchievementInputs)` using canonical IDs from the bundled catalogue and pinned OurAirports `b025de8`.

| # | Fixture ID | Countries (ISO-249) | Airports (Active / Closed*) | Aircraft | UNESCO / Icons / Nature | Entity TP (C / Ap / Ac) | Trophy TP | Total TP | Stage & Code | Progress | Gap to Next |
|---:|---|---:|---:|---:|---|---:|---:|---:|---|---:|---:|
| 1 | `first_record_entry` | 1 | 0 / 0 | 0 | 0 / 0 / 0 | 10 *(10 / 0 / 0)* | 0 | **10** | I `FIRST_STEPS` | 9.1% | 90 |
| 2 | `local_road_weekend` | 1 | 0 / 0 | 0 | 2 / 2 / 0 | 10 *(10 / 0 / 0)* | 25 | **35** | I `FIRST_STEPS` | 34.3% | 65 |
| 3 | `ordinary_european_holiday` | 4 | 3 / 0 | 2 | 5 / 8 / 1 | 90 *(40 / 30 / 20)* | 75 | **165** | II `WANDERER` | 46.4% | 75 |
| 4 | `frequent_hub_flyer_transit` | 18 | 35 / 0 | 14 | 22 / 24 / 7 | 1,205 *(180 / 645 / 380)* | 325 | **1,530** | VII `VOYAGER` | 4.6% | 620 |
| 5 | `non_flying_rail_road_explorer` | 25 | 0 / 0 | 0 | 46 / 40 / 12 | 1,265 *(1,265 / 0 / 0)* | 325 | **1,590** | VII `VOYAGER` | 13.8% | 560 |
| 6 | `unesco_city_specialist` | 42 | 15 / 0 | 5 | 142 / 93 / 23 | 1,740 *(1,510 / 150 / 80)* | 1,050 | **2,790** | VIII `TRAILBLAZER` | 71.1% | 260 |
| 7 | `multi_continent_generalist` | 55 | 65 / 0 | 22 | 83 / 73 / 26 | 3,285 *(845 / 1,805 / 635)* | 1,150 | **4,435** | X `SEASONED_TRAVELLER` | 7.9% | 1,565 |
| 8 | `non_flight_overland_veteran` | 85 | 0 / 0 | 0 | 224 / 138 / 50 | 3,165 *(3,165 / 0 / 0)* | 2,500 | **5,665** | X `SEASONED_TRAVELLER` | 80.3% | 335 |
| 9 | `island_territory_collector` | 40 | 38 / 0 | 16 | 19 / 15 / 20 | 13,865 *(6,745 / 6,425 / 695)* | 1,100 | **14,965** | XIII `WORLD_COLLECTOR` | 96.4% | 135 |
| 10 | `historical_vaulted_specialist` | 40 | 65 / 4* | 45 | 76 / 50 / 18 | 12,555 *(2,685 / 2,850 / 7,020)* | 2,200 | **14,755** | XIII `WORLD_COLLECTOR` | 90.9% | 345 |
| 11 | `rare_airport_aircraft_collector` | 40 | 90 / 0 | 50 | 34 / 36 / 16 | 19,615 *(1,785 / 12,655 / 5,175)* | 3,000 | **22,615** | XV `LEGENDARY_EXPLORER` | 49.4% | 2,885 |
| 12 | `experienced_near_un_completion` | 192 | 170 / 0 | 42 | 205 / 142 / 50 | 37,750 *(16,880 / 18,075 / 2,795)* | 5,300 | **43,050** | XVIII `MYTHIC_EXPLORER` | 32.1% | 6,450 |
| 13 | `long_term_broad_collector` | 210 | 230 / 0 | 62 | 524 / 221 / 117 | 66,285 *(24,840 / 34,950 / 6,495)* | 14,100 | **80,385** | XX `LIVING_ATLAS` | — | 0 |
| 14 | `bulk_import_multi_band_jump` | 55 | 65 / 0 | 22 | 83 / 73 / 26 | 3,285 *(845 / 1,805 / 635)* | 1,150 | **4,435** | X `SEASONED_TRAVELLER` *(I → X)* | 7.9% | 1,565 |

\* All `4` closed vaulted airports (`IL-0021, KH-0003, VC-0001, MS-0001`) are passed in `airportIds`, yielding `0` entity TP and `0` `vaulted_time_traveller` progress under current resolver behavior. All `10` unresolved manifest families report `resolved = false` across every fixture.
**Transit isolation verified:** `frequent_hub_flyer_transit` places `DOH, DXB, IST, SIN, AUH, HKG` in `airportIds` only; `QA, AE, TR, SG, HK` are excluded from `countryIds`.
**Deduplication verified:** `ordinary_european_holiday` passes both `colosseum` and UNESCO ref `91`; PostGIS resolves both to one canonical UUID.
**Coverage across all 42 profiles** includes the empty journal and every one of the 20 stages. See `fixtureOccupancyByStage` for counts excluding the repeated import destination.

---

## 3. Calibrated Edition D — The Atlas Odyssey (20 stages)

All five chapters (`4 / 4 / 5 / 4 / 3`) and the owner-endorsed seven-stage finale (XIV–XX) are preserved unchanged. Every one of the `19` promotion gaps is strictly non-decreasing.

**Pacing decision.** A first entry earns a title. The first promotion marks a growing collection. Previous gaps of 19 → 55 → 105 TP more than doubled the first hurdle. The revised gaps start at 99 → 140 → 190 → 260 TP. Each successive gap grows by at most 45%, checked across chapter boundaries too. This is a design constraint for this proposal, not measured traveller effort. The last two gaps are 9,500 and 10,500 TP.

Check both policies on the same histories. KRK → FCO, its return and a confirmed A320 stay in I. The local weekend stays in I at 35 or 95 TP. Adding two confirmed countries and the Colosseum to the flight produces 75 TP today or 105 under discovery weighting. The next trip reaches II under both. A rare airport or an import can still cross bands immediately. Never suppress legitimate TP or delay a promotion based on session count.

| Stage | Chapter | Code | EN Title | Provisional D Min | **Calibrated Min TP** | Inclusive Range | Gap to Next |
|---:|---|---|---|---:|---:|---:|---:|
| I | Discovery | `FIRST_STEPS` | First Steps | 1 | **1** | 1–99 | 99 |
| II | Discovery | `WANDERER` | Wanderer | 50 | **100** | 100–239 | 140 |
| III | Discovery | `TRAVELLER` | Traveller | 100 | **240** | 240–429 | 190 |
| IV | Discovery | `ADVENTURER` | Adventurer | 200 | **430** | 430–689 | 260 |
| V | Exploration | `EXPLORER` | Explorer | 400 | **690** | 690–1,039 | 350 |
| VI | Exploration | `PATHFINDER` | Pathfinder | 700 | **1,040** | 1,040–1,499 | 460 |
| VII | Exploration | `VOYAGER` | Voyager | 1,200 | **1,500** | 1,500–2,149 | 650 |
| VIII | Exploration | `TRAILBLAZER` | Trailblazer | 1,800 | **2,150** | 2,150–3,049 | 900 |
| IX | The Wider World | `NAVIGATOR` | Navigator | 3,000 | **3,050** | 3,050–4,299 | 1,250 |
| X | The Wider World | `SEASONED_TRAVELLER` | Seasoned Traveller | 4,500 | **4,300** | 4,300–5,999 | 1,700 |
| XI | The Wider World | `GLOBETROTTER` | Globetrotter | 7,000 | **6,000** | 6,000–8,299 | 2,300 |
| XII | The Wider World | `HORIZON_CHASER` | Horizon Chaser | 10,000 | **8,300** | 8,300–11,299 | 3,000 |
| XIII | The Wider World | `WORLD_COLLECTOR` | World Collector | 15,000 | **11,300** | 11,300–15,099 | 3,800 |
| XIV | Legends *(endorsed)* | `GRAND_EXPLORER` | Grand Explorer | 22,000 | **15,100** | 15,100–19,799 | 4,700 |
| XV | Legends *(endorsed)* | `LEGENDARY_EXPLORER` | Legendary Explorer | 30,000 | **19,800** | 19,800–25,499 | 5,700 |
| XVI | Legends *(endorsed)* | `TRAVEL_LEGEND` | Travel Legend | 45,000 | **25,500** | 25,500–31,999 | 6,500 |
| XVII | Legends *(endorsed)* | `LIVING_LEGEND` | Living Legend | 60,000 | **32,000** | 32,000–39,999 | 8,000 |
| XVIII | Beyond Legend *(endorsed)* | `MYTHIC_EXPLORER` | Mythic Explorer | 75,000 | **40,000** | 40,000–49,499 | 9,500 |
| XIX | Beyond Legend *(endorsed)* | `ETERNAL_VOYAGER` | Eternal Voyager | 90,000 | **49,500** | 49,500–59,999 | 10,500 |
| XX | Beyond Legend *(endorsed)* | `LIVING_ATLAS` | Living Atlas | 100,000 | **60,000** | 60,000+ | — |

### Why 60,000 TP (instead of provisional 100,000 TP)

- **Early progression.** One Common country and two UNESCO sites total 35 TP (I). Two Common airports yield 20 TP (I), with 80 remaining to Wanderer. The two-trip example reaches 105 TP (II).
- **Non-flight reach and mathematical ceiling:**
  - `non_flying_rail_road_explorer` (`25` countries, `0` flights) reaches **Stage VII `VOYAGER`** (`1,590 TP`).
  - `non_flight_overland_veteran` (`85` countries, `0` flights) reaches **Stage X `SEASONED_TRAVELLER`** (`5,665 TP`).
  - Absolute non-flight ceiling (all `249` ISO territories including uninhabited reserves + all `1,273` UNESCO sites + `250` World Icons + `179` nature sights): `54,425` entity TP + `21,600` trophy TP = **`76,025 TP`**. Provisional `100,000 TP` was **mathematically impossible without flights**.
- **Bulk import multi-band jump:** `bulk_import_multi_band_jump` imports `multi_continent_generalist` onto `first_record_entry` (`+4,425 TP`, **Stage I → Stage X**, `9` bands crossed). Per `EXPLORER_RANK_PROPOSAL.md`, the reveal presents the single final title (`Seasoned Traveller`), never sequential animations.
- **Plausible top-rank witness (`long_term_broad_collector`):** **`80,385 TP`** (`+20,385 TP` margin above `60,000 TP`) using `210` countries/territories (`182` UN + `28` non-UN; excludes uninhabited reserves `BV, HM, IO, UM, AQ, GS, TF` and the listed extreme/closed/active-war zones `KP, AF, SO, SS, YE, SY, LY, SD, TD, CF, UA, PS, EH, PN` — note that some travel-restricted/affected countries remain in the 182 UN set), `230` active `scheduled_service=yes` commercial airports (`40` C, `50` U, `55` R, `40` E, `35` L, `10` extremity-promoted Mythic), `62` commercial passenger aircraft (`1` retired classic `CONC`; zero cargo/military/prototypes), `524` UNESCO sites, `221` World Icons, and `117` nature sights. Even dropping `~20,000 TP` (e.g., fewer rare airports or territories) still clears Stage XX cleanly.

---

## 4. Sensitivity and what-if scenarios

> Labelled projections only. Production scoring grants **zero** speculative awards and bands remain fixed until a new explicit owner decision.

### 4.1 Uniform TP growth (+10% / +25% / +50%, half-up integer rounding)

| Fixture | Base TP (Stage) | +10% TP (Stage) | +25% TP (Stage) | +50% TP (Stage) |
|---|---:|---:|---:|---:|
| `first_record_entry` | 10 (I) | 11 (I) | 13 (I) | 15 (I) |
| `local_road_weekend` | 35 (I) | 39 (I) | 44 (I) | 53 (I) |
| `ordinary_european_holiday` | 165 (II) | 182 (II) | 206 (II) | 248 (III) |
| `frequent_hub_flyer_transit` | 1,530 (VII) | 1,683 (VII) | 1,913 (VII) | 2,295 (VIII) |
| `non_flying_rail_road_explorer` | 1,590 (VII) | 1,749 (VII) | 1,988 (VII) | 2,385 (VIII) |
| `unesco_city_specialist` | 2,790 (VIII) | 3,069 (IX) | 3,488 (IX) | 4,185 (IX) |
| `multi_continent_generalist` | 4,435 (X) | 4,879 (X) | 5,544 (X) | 6,653 (XI) |
| `non_flight_overland_veteran` | 5,665 (X) | 6,232 (XI) | 7,081 (XI) | 8,498 (XII) |
| `island_territory_collector` | 14,965 (XIII) | 16,462 (XIV) | 18,706 (XIV) | 22,448 (XV) |
| `historical_vaulted_specialist` | 14,755 (XIII) | 16,231 (XIV) | 18,444 (XIV) | 22,133 (XV) |
| `rare_airport_aircraft_collector` | 22,615 (XV) | 24,877 (XV) | 28,269 (XVI) | 33,923 (XVII) |
| `experienced_near_un_completion` | 43,050 (XVIII) | 47,355 (XVIII) | 53,813 (XIX) | 64,575 (XX) |
| `long_term_broad_collector` | 80,385 (XX) | 88,424 (XX) | 100,481 (XX) | 120,578 (XX) |

### 4.2 Structural what-if scenarios on top-rank witness (`80,385 TP` base)

| Scenario | Resulting TP | Stage |
|---|---:|---:|
| 10 unresolved manifest families partial (typical veteran: `+4,000 TP`) | 84,385 | XX |
| 10 unresolved manifest families full formal (`+32,500 TP` upper bound) | 112,885 | XX |
| OD-26–28 / OD-43–45 hypothetical future sight entity TP (`500` UNESCO × `60` avg = `+30,000 TP`) | 110,385 | XX |
| Catalogue correction removing 3 Mythic airports (`−3,000 TP`) | 77,385 | XX |
| User deletion removing 8 Epic airports & 1 Legendary country (`−1,600 TP`) | 78,785 | XX |

---

## 5. Seven-locale naming & collision audit

Checked programmatically against **`docs/product/travel-dna-proposal.json`** (`41` traits, EN/PL strings) and **`docs/product/curiosities.json`** (`65` curiosities, EN/PL strings), plus intra-ladder duplicate detection across all `7` locales (`en, pl, de, es, fr, it, pt`). Because both source JSON files currently carry EN and PL only, cross-checks of `de/es/fr/it/pt` against localized Traits/Curiosities remain part of native/TV-408 review. Polish titles use ordinary sentence capitalization and gender-neutral framing (`Ranga: …` where paired with copy).

### Refinements applied (zero EN/PL collisions or intra-ladder duplicates remain)

| Stage | Code | Locale | Previous Draft | **Proposed Refined Title** | Reason |
|---:|---|---|---|---|---|
| II | `WANDERER` | `fr` | Chemineur | **Arpenteur** | Replaces archaic register with natural travel phrasing. |
| VI | `PATHFINDER` | `pl` | Odkrywca szlaków | **Tropiciel szlaków** | Avoids repeating `Odkrywca` right after Stage V and reduces overlap with Travel DNA `MULTIMODE` (`Odkrywca wielu szlaków`). |
| VII | `VOYAGER` | `pl` | Podróżnik dalekich stron | **Wędrowiec świata** | Shorter title for narrow headers. |
| VI | `PATHFINDER` | `de` | Pfadfinder | **Wegefinder** | Avoids strong Boy Scout association in German. |
| XI | `GLOBETROTTER` | `pt` | Trotamundos | **Globetrotter** | Replaces Spanish loanword; matches `composeApp/src/commonMain/composeResources/files/i18n/pt.properties:866`. |
| XVI | `TRAVEL_LEGEND` | `es` | Leyenda viajera | **Leyenda de los viajes** | More idiomatic ceremonial phrasing in Spanish. |
| XIX | `ETERNAL_VOYAGER` | `pl` | Wieczny podróżnik | **Wieczny wędrowiec** | **Resolves exact collision** with Travel DNA `EVERY_YEAR` (`The Perennial` = `Wieczny podróżnik`). |
| XIX | `ETERNAL_VOYAGER` | `de` | Ewiger Reisender | **Ewiger Weltreisender** | Avoids repeating bare `Reisender` a fourth time in the ladder. |
| XX | `LIVING_ATLAS` | `de` | Lebender Atlas | **Lebendiger Atlas** | Idiomatic German adjective for living/vital atlas. |
| XX | `LIVING_ATLAS` | `es` | Atlas viviente | **Atlas vivo** | More natural Spanish equivalent of Living Atlas. |

> **Alternative option for TV-408 (Stage XIX PL):** The owner may instead keep `Wieczny podróżnik` for Stage XIX `ETERNAL_VOYAGER` and rename Travel DNA `EVERY_YEAR` in Polish to `Coroczny podróżnik` or `Stały bywalec szlaków`.

### Unresolved items / TV-408 owner approval checklist

1. Decide separately on the discovery TP experiment above. Approve the calibrated twenty-stage thresholds (`1 … 60,000+`) or request adjustments.
2. Approve all `20` stable codes and the refined seven-locale table (including Stage XIX PL resolution above).
3. Decide separately whether to resolve closed vaulted airports with null `current_iata_code` (`IL-0021, KH-0003, VC-0001, MS-0001`) in a follow-up ticket; this does not block TV-408.
4. Keep `tripventory.achievements.explorer-rank-enabled=false` until TV-409 implements the approved table and passes regression and visual review.
