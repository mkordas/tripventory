# Explorer Rank proposal: collector-style names and calibrated TP bands (TV-407)

**Status:** PROPOSAL for owner decision in TV-408. Nothing here changes production scoring, the `ExplorerRank` enum, or
`tripventory.achievements.explorer-rank-enabled` (stays `false` until TV-409). The provisional OD-14 names and thresholds
(`TRAVELLER 1 · VOYAGER 500 · PATHFINDER 2,500 · TRAILBLAZER 10,000 · GLOBETROTTER 30,000 · LEGEND 75,000`) are **not** approved (OD-25).

## Fixed rules (unchanged, from OD-05 / OD-14 / OD-25)
- Rank is derived at read time from total `TP` (entity + trophy) only; never stored, never a leaderboard position or comparison with other users.
- Lower bounds are inclusive; each band ends one TP before the next begins, so bands never overlap and leave no gap.
- `TP = 0` has **no rank** (shown as "pending"), never a zero rank.
- Weights used below are the production constants: entity TP `Common 10 · Uncommon 25 · Rare 60 · Epic 150 · Legendary 400 · Mythic 1000`;
  trophy bonus per unlocked tier `25 · 50 · 125 · 300 · 750 · 2000` (a family at tier *k* earns the cumulative sum: 25, 75, 200, 500, 1,250, 3,250).

## Why recalibrate
The OD-14 bands start at 500 for the first promotion and jump 5x then 4x then 3x then 2.5x. A typical first season (a few countries, a couple of
airports, one trophy) sits around 50-300 TP, so a new user stays on the first rank for a long time and the first promotion feels distant.
The proposals below make the first promotion reachable in a handful of trips, use roughly 3x spacing through the middle, and tighten toward the top
so the last ranks need a broad, rare-heavy collection rather than volume of Common entities.

## Synthetic travel profiles
Illustrative only. They are hand-built tier counts, **not** an observed or assumed user distribution, and no real user data was used.
"Families" are trophy families with the stated highest unlocked tier (1 = Common ... 6 = Mythic).

| Profile | Entities by tier (C/U/R/E/L/M) | Trophy families (highest tier each) |
|---|---|---|
| Weekend tripper | 3/1/0/0/0/0 | 1 |
| Annual holidaymaker | 6/4/1/0/0/0 | 1, 1, 1 |
| Regular flyer | 10/8/4/1/0/0 | 2, 1, 1, 1 |
| Seasoned traveller | 25/20/12/5/1/0 | 3, 2, 2, 1, 1 |
| Serious collector | 60/45/30/14/4/0 | 4, 3, 3, 2, 2, 1 |
| World-roamer | 90/70/55/30/10/1 | 5, 4, 4, 3, 3, 2, 1 |
| Near-complete atlas | 150/120/100/70/30/6 | 6, 6, 5, 5, 4, 4, 3, 3 |
| Theoretical maximum | 400/300/250/180/80/20 | 6 in 12 families |

## Alternatives compared (rank each profile lands on)

| Profile | Entity TP | Trophy TP | Total | Alt A | Alt B | Alt C |
|---|---:|---:|---:|---|---|---|
| Weekend tripper | 55 | 25 | 80 | Wayfinder | Deckhand | Newcomer |
| Annual holidaymaker | 220 | 75 | 295 | Passport Stamper | Scout | Newcomer |
| Regular flyer | 690 | 150 | 840 | Logkeeper | Navigator | Rover |
| Seasoned traveller | 2,620 | 400 | 3,020 | Cartographer | Pioneer | Explorer |
| Serious collector | 7,225 | 1,075 | 8,300 | Curator | Trailmaster | Explorer |
| World-roamer | 15,450 | 2,750 | 18,200 | Atlas Keeper | Expeditioner | Veteran |
| Near-complete atlas | 39,000 | 10,400 | 49,400 | Grand Collector | Admiral | Master |
| Theoretical maximum | 105,500 | 39,000 | 144,500 | World Archivist | Meridian | Paragon |

Alt A gives every profile a distinct rank (8 ranks, 8 profiles, no clustering). Alt B has finer steps (10 ranks) but its top two ranks are
reached only by profiles beyond any realistic collection, and its nautical theme fits poorly with road trips and rail. Alt C is the simplest but
merges profiles (Newcomer and Explorer each cover two), which weakens progression feedback.

### Alt A: Collector's Ledger (recommended), 8 ranks
Theme: a collector's passport/atlas. Names describe what the user keeps, not a status contest.

| # | Code | English name | Min TP (inclusive) | Max TP |
|---|---|---|---:|---:|
| 1 | `WAYFINDER` | Wayfinder | 1 | 149 |
| 2 | `STAMPER` | Passport Stamper | 150 | 599 |
| 3 | `LOGKEEPER` | Logkeeper | 600 | 1,999 |
| 4 | `CARTOGRAPHER` | Cartographer | 2,000 | 5,999 |
| 5 | `CURATOR` | Curator | 6,000 | 14,999 |
| 6 | `ATLAS_KEEPER` | Atlas Keeper | 15,000 | 39,999 |
| 7 | `GRAND_COLLECTOR` | Grand Collector | 40,000 | 89,999 |
| 8 | `ARCHIVIST` | World Archivist | 90,000 | no cap |

### Alt B: Expedition Ranks, 10 ranks
`DECKHAND 1` · `SCOUT 100` · `NAVIGATOR 400` · `PIONEER 1,200` · `TRAILMASTER 3,500` · `EXPEDITIONER 9,000` · `COMMODORE 20,000` · `ADMIRAL 40,000` · `FLEET_LEGEND 75,000` · `MERIDIAN 125,000` (each band ends one TP below the next).

### Alt C: Compact, 6 ranks
`NEWCOMER 1` · `ROVER 300` · `EXPLORER 2,000` · `VETERAN 10,000` · `MASTER 35,000` · `PARAGON 90,000` (each band ends one TP below the next).

## Attainable milestones (Alt A)
- Rank 1 on the very first collected entity (10 TP minimum; zero TP stays unranked).
- Rank 2 (150 TP): for example 15 Common entities, or one Epic entity, or 1 Rare country + 1 Rare airport + a first Rare trophy (60 + 60 + 125 = 245 also clears it).
- Rank 4 (2,000 TP): roughly the Seasoned traveller above: 60+ entities with a Legendary or a few Epics.
- Rank 6 (15,000 TP): needs a broad collection with several Epic/Legendary entities and trophy families at Epic or above; Common volume alone cannot get there
  (1,500 Common entities would be needed, more than exist).
- Rank 8 (90,000 TP): needs Mythic entities and multiple families at Mythic; deliberately rare.
- Step ratios between lower bounds: 150x, 4x, 3.3x, 3x, 2.5x, 2.7x, 2.25x; the ratio shrinks toward the top so late ranks stay reachable without Common grinding.

## Deterministic boundary examples (Alt A)
Computed with the production formula `rank = highest band with minTp <= totalTp`; `0 TP` has no rank.

| Total TP | Rank |
|---:|---|
| 0 | none (pending) |
| 1 | Wayfinder |
| 149 | Wayfinder |
| 150 | Passport Stamper |
| 599 | Passport Stamper |
| 600 | Logkeeper |
| 1,999 | Logkeeper |
| 2,000 | Cartographer |
| 5,999 | Cartographer |
| 6,000 | Curator |
| 14,999 | Curator |
| 15,000 | Atlas Keeper |
| 39,999 | Atlas Keeper |
| 40,000 | Grand Collector |
| 89,999 | Grand Collector |
| 90,000 | World Archivist |
| 144,500 | World Archivist |

Profile totals above were recomputed from the entity and trophy weights; TV-409 should turn this table and the profile table into a
common test so the thresholds and the examples cannot drift apart.

## Seven-locale naming plan (`en, pl, de, es, fr, it, pt`)
- Stable codes (`WAYFINDER` ...) are the API/enum identity; names are display only and may be revised per locale without a rank change.
- Keys `achievements.rank.<code>.name` plus one `achievements.rank.pending` string, added to all seven `i18n/*.properties` files inside the existing
  achievements section anchor (not appended at EOF) in the same PR; `Utf8Properties.parseStrict` must pass for every locale.
- Names should be short (<= 18 characters, to fit the rank banner) and noun-like. Collector words (stamp, log, chart/map, curator, atlas, archive) translate
  directly in all seven languages; the translator picks the natural term, for example Cartographer (en) / Kartograf (de) / Cartógrafo (es, pt) / Cartographe (fr) / Cartografo (it) / Kartograf (pl).
  Final non-English names are confirmed in TV-408 together with the approved English set.
- Never mix a locale's name into the stored data; the read-time rank only needs the code and `totalTp`.

## Decision requested in TV-408
1. Pick Alt A, B, C or request a variant (names and/or bands).
2. Confirm the seven-locale policy above (stable codes, short noun names).
3. Confirm that TV-409 may replace the provisional enum, keep `TP = 0` unranked, and flip the flag.
