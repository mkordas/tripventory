# Explorer Rank — The Living Atlas (TV-407)

**Status:** OD-42 selects twenty-stage Atlas Odyssey; TV-410 offline calibration is recorded in [EXPLORER_RANK_CALIBRATION.md](EXPLORER_RANK_CALIBRATION.md) and [explorer-rank-calibration-fixtures.json](explorer-rank-calibration-fixtures.json). Exact final names/bands remain pending TV-408 owner approval; no runtime, scoring, enum or flag change. OD-25 accepts the mechanism, not the provisional OD-14 bands. Keep `tripventory.achievements.explorer-rank-enabled=false` until TV-409 and the calibration/release gates below.

## Product promise

**Collect the world. Become a living atlas.** A rank is the title on the cover of someone's personal atlas, not a competitive ladder or a measure of worth. A first weekend should feel like the opening of a story; a lifetime of discoveries should earn a title worth putting on a Chronicle or sharing. The rank should feel equally at home next to Curiosities, Mappa Mundi, Worldmark and Almanac. A reader must understand the rank, the next milestone and why their TP changed in seconds.

Three independent concepts: **Rank** = current total TP; **Traits** = how the recorded world was explored (existing approved Travel DNA); **Worldmark** = personal visual signature. Do not create a second DNA system, score, rarity scale, badge economy or leaderboard. Ranks themselves grant zero TP.

## Non-negotiable contract

- OD-04/05/14/25: rank is the highest inclusive minimum not exceeding canonical entity + trophy TP, evaluated at read time; no persisted rank or irreversible unlock. Zero (and defensive negative input) unranked, flag off hides rank, not TP. Personal country-lens settings do not affect it.
- Canonical deduplication, completed/confirmed evidence, existing transit and vaulted rules, corrections and revocations apply. No claim to places from airport transit or proximity. No invented user percentile, risk incentive, streak, purchase or status competition.
- Entity weights C/U/R/E/L/M = 10/25/60/150/400/1000; trophy bonuses 25/50/125/300/750/2000 per unlocked tier. A six-tier family accumulates 25/75/200/500/1250/3250. One-shot awards, when approved and actually included by the TP evaluator, use their own single tier bonus, not a family cumulative bonus.
- No changes to existing award eligibility, source resolution or privacy. Unresolved data stays unknown; never manufacture score to fill a rank. The rank is a projection of today's supported recorded collection, not an assessment of someone's entire life.
- Reuse `ExplorerRank.of`, `AchievementService`, `TpScoreCalculator`, `AchievementsDto` and existing UI. No new endpoint, DB table, graph traversal or engine for the core.

## Selected direction D — The Atlas Odyssey (20 stages)

Natural everyday travel titles first, increasingly aspirational titles later. The owner endorsed the exact seven-stage finale (XIV–XX) and rejected Cartographer and World Chronicler; do not reintroduce them as rank titles. Earlier names remain editorial candidates; the calibrated TV-410 minima below are **proposed thresholds pending TV-408 owner approval** (shown beside the earlier provisional D minima). Five chapters, not separate levels or reward systems: **Discovery** (I–IV), **Exploration** (V–VIII), **The Wider World** (IX–XIII), **Legends** (XIV–XVII), **Beyond Legend** (XVIII–XX). Titles are metaphors, not proof of travel style, expertise, global coverage or superiority.

| Stage | Candidate code / EN | PL *(refined)* | Calibrated TP *(TV-410, pending TV-408)* | Provisional D Min | Distinct vector silhouette | EN title line |
|---|---|---|---:|---:|---|---|
| I | FIRST_STEPS / First Steps | Pierwsze kroki | 1–99 | 1 | single footprint and contour ring | Every journey starts somewhere. |
| II | WANDERER / Wanderer | Wędrowiec | 100–239 | 50 | winding path | The road is calling. |
| III | TRAVELLER / Traveller | Podróżnik | 240–429 | 100 | folded map and pin | A new page in your story. |
| IV | ADVENTURER / Adventurer | Poszukiwacz przygód | 430–689 | 200 | mountain and rising sun | Adventure awaits. |
| V | EXPLORER / Explorer | Odkrywca | 690–1,039 | 400 | four-point compass | The world opens up. |
| VI | PATHFINDER / Pathfinder | Tropiciel szlaków | 1,040–1,499 | 700 | route through an arch | Find your own way. |
| VII | VOYAGER / Voyager | Wędrowiec świata | 1,500–2,149 | 1,200 | sail-shaped route over horizon | New horizons await. |
| VIII | TRAILBLAZER / Trailblazer | Pionier | 2,150–3,049 | 1,800 | branching route and north star | Make the journey your own. |
| IX | NAVIGATOR / Navigator | Nawigator | 3,050–4,299 | 3,000 | sextant silhouette | Find your bearings. |
| X | SEASONED_TRAVELLER / Seasoned Traveller | Doświadczony podróżnik | 4,300–5,999 | 4,500 | well-worn passport-shaped travel journal with route | Every journey adds experience. |
| XI | GLOBETROTTER / Globetrotter | Obieżyświat | 6,000–8,299 | 7,000 | globe with sweeping route | The world has many chapters. |
| XII | HORIZON_CHASER / Horizon Chaser | Łowca horyzontów | 8,300–11,299 | 10,000 | layered horizon and sun | There is always another horizon. |
| XIII | WORLD_COLLECTOR / World Collector | Kolekcjoner świata | 11,300–15,099 | 15,000 | open atlas with three map markers | A world of memories. |
| XIV | GRAND_EXPLORER / Grand Explorer | Wielki odkrywca | 15,100–19,799 | 22,000 | eight-point compass in an octagonal seal | Your atlas has come a long way. |
| XV | LEGENDARY_EXPLORER / Legendary Explorer | Legendarny odkrywca | 19,800–25,499 | 30,000 | compass star with an open laurel wreath | A legendary chapter begins. |
| XVI | TRAVEL_LEGEND / Travel Legend | Legenda podróży | 25,500–31,999 | 45,000 | globe in a radiant medallion | Every journey adds to the legend. |
| XVII | LIVING_LEGEND / Living Legend | Żywa legenda | 32,000–39,999 | 60,000 | globe with rising wings of map contours | The legend is still being written. |
| XVIII | MYTHIC_EXPLORER / Mythic Explorer | Mityczny odkrywca | 40,000–49,499 | 75,000 | armillary sphere and constellation | Beyond the familiar horizons. |
| XIX | ETERNAL_VOYAGER / Eternal Voyager | Wieczny wędrowiec | 49,500–59,999 | 90,000 | globe encircled by an infinity route | The journey never ends. |
| XX | LIVING_ATLAS / Living Atlas | Żywy Atlas | 60,000+ | 100,000 | open atlas with celestial globe and north star | Your atlas is a living story. |

Calibrated example: `4,435 TP` (`multi_continent_generalist`) = Seasoned Traveller, `7.9%` through `[4,300, 6,000)`, `1,565 TP` to Globetrotter. At `6,000 TP` the new band begins at `0%`. All `19` promotion gaps (`99 … 10,500`, non-decreasing) are documented in [EXPLORER_RANK_CALIBRATION.md](EXPLORER_RANK_CALIBRATION.md).

### Celestial Cartography — visual identity

One family of contemporary engraved travel emblems: clean atlas linework, compass geometry and increasing ceremonial detail. Five accents: Discovery (slate/forest), Exploration (teal), The Wider World (copper/blue), Legends (brass/rose gold), Beyond Legend (amethyst/platinum). Rank colors are independent of rarity colors; the words Legendary and Mythic do not award rare items or unlock a new economy.

| Rank | Emblem geometry | Accent direction | Optional foreground reveal |
|---|---|---|---|
| Grand Explorer | Octagonal instrument bezel and eight-point compass | antique brass | compass settles north |
| Legendary Explorer | Open laurel, compass star, engraved rim | warm gold | laurel traces around compass |
| Travel Legend | Radiant globe medallion | amber and gold | globe emerges from map grid |
| Living Legend | Globe with rising map-contour wings | rose gold | contours unfold outward |
| Mythic Explorer | Armillary sphere, three constellation points | amethyst and silver | orbits align; stars appear |
| Eternal Voyager | Infinity route crossing a meridian globe | indigo and icy platinum | continuous route draws itself |
| Living Atlas | Open atlas, celestial globe, single north star | midnight navy, champagne gold, ivory | pages open into globe |

**Production art contract:** normalized 96×96 viewBox, optical centering, 8-unit safe margin, rounded line joins, consistent 2–3 unit core strokes. Distinct silhouettes, not recolors. 24dp simplified, 48dp standard, 96–160dp ceremonial; same core geometry across sizes. Existing Compose vector resources and theme tokens, dark UI and monochrome variants, no external assets, no SVG filters, raster textures or mandatory motion. Avoid crowns, military insignia and gem-heavy fantasy. Labels and TP remain actual localized text, never baked into the icon. See [editable finale emblem study](EXPLORER_RANK_FINALE.svg), an illustrative dark presentation, not production vector resources.

**Identity in existing surfaces:** compact Achievements header uses emblem, rank and next gap; Rank Atlas groups five chapters, future/current/previous distinguished by text and outline, never color alone. Collector Studio can reuse a rank frame around the personal Worldmark; keep Worldmark itself unchanged. Existing share templates may add rank to a 9:16 story and 4:5 feed card, preview privately, optional TP/name, no raw travel details. World Reveal can use one short optional promotion animation with reduced-motion still; no replay on sync or correction. Wrapped/Chronicle may reuse the same vector geometry through existing MotionScript/renderer only where supported, with evidence-backed historical ranks under the same rules. No new renderer, rank persistence, trophies, extra currency, or backlog IDs. TV-409 owns core static assets; other integrations require existing feature owner approval.

### D localization draft (seven locales, TV-410 refined)

Reviewed against `travel-dna-proposal.json` (`41` traits) and `curiosities.json` (`65` curiosities); exact collision on PL `Wieczny podróżnik` (`EVERY_YEAR`) resolved below (alternative for TV-408: keep `Wieczny podróżnik` for Stage XIX and rename `EVERY_YEAR` in PL to `Coroczny podróżnik` / `Stały bywalec szlaków`). See [EXPLORER_RANK_CALIBRATION.md](EXPLORER_RANK_CALIBRATION.md#5-seven-locale-naming--collision-audit) for the full list of `10` refinements. Native review remains required before enabling. Polish uses ordinary sentence capitalization.

| Code | EN | PL | DE | ES | FR | IT | PT |
|---|---|---|---|---|---|---|---|
| FIRST_STEPS | First Steps | Pierwsze kroki | Erste Schritte | Primeros pasos | Premiers pas | Primi passi | Primeiros passos |
| WANDERER | Wanderer | Wędrowiec | Wanderer | Caminante | Arpenteur | Viandante | Caminhante |
| TRAVELLER | Traveller | Podróżnik | Reisender | Viajero | Voyageur | Viaggiatore | Viajante |
| ADVENTURER | Adventurer | Poszukiwacz przygód | Abenteurer | Aventurero | Aventurier | Avventuriero | Aventureiro |
| EXPLORER | Explorer | Odkrywca | Entdecker | Explorador | Explorateur | Esploratore | Explorador |
| PATHFINDER | Pathfinder | Tropiciel szlaków | Wegefinder | Abrecaminos | Éclaireur | Apripista | Desbravador |
| VOYAGER | Voyager | Wędrowiec świata | Fernreisender | Viajero de largo recorrido | Grand voyageur | Viaggiatore di lungo corso | Viajante de longo curso |
| TRAILBLAZER | Trailblazer | Pionier | Wegbereiter | Pionero | Pionnier | Pioniere | Pioneiro |
| NAVIGATOR | Navigator | Nawigator | Navigator | Navegante | Navigateur | Navigatore | Navegador |
| SEASONED_TRAVELLER | Seasoned Traveller | Doświadczony podróżnik | Erfahrener Reisender | Viajero experimentado | Voyageur chevronné | Viaggiatore esperto | Viajante experiente |
| GLOBETROTTER | Globetrotter | Obieżyświat | Weltenbummler | Trotamundos | Globe-trotteur | Giramondo | Globetrotter |
| HORIZON_CHASER | Horizon Chaser | Łowca horyzontów | Horizontjäger | Cazador de horizontes | Chasseur d’horizons | Cacciatore di orizzonti | Caçador de horizontes |
| WORLD_COLLECTOR | World Collector | Kolekcjoner świata | Weltsammler | Coleccionista del mundo | Collectionneur du monde | Collezionista del mondo | Colecionador do mundo |
| GRAND_EXPLORER | Grand Explorer | Wielki odkrywca | Großer Entdecker | Gran explorador | Grand explorateur | Grande esploratore | Grande explorador |
| LEGENDARY_EXPLORER | Legendary Explorer | Legendarny odkrywca | Legendärer Entdecker | Explorador legendario | Explorateur légendaire | Esploratore leggendario | Explorador lendário |
| TRAVEL_LEGEND | Travel Legend | Legenda podróży | Reiselegende | Leyenda de los viajes | Légende du voyage | Leggenda dei viaggi | Lenda das viagens |
| LIVING_LEGEND | Living Legend | Żywa legenda | Lebende Legende | Leyenda viva | Légende vivante | Leggenda vivente | Lenda viva |
| MYTHIC_EXPLORER | Mythic Explorer | Mityczny odkrywca | Mythischer Entdecker | Explorador mítico | Explorateur mythique | Esploratore mitico | Explorador mítico |
| ETERNAL_VOYAGER | Eternal Voyager | Wieczny wędrowiec | Ewiger Weltreisender | Viajero eterno | Voyageur éternel | Viaggiatore eterno | Viajante eterno |
| LIVING_ATLAS | Living Atlas | Żywy Atlas | Lebendiger Atlas | Atlas vivo | Atlas vivant | Atlante vivente | Atlas vivo |

## Historical alternative A — The Living Atlas (10 ranks)

Visual arc: a single mark becomes a route, compass, chart, atlas and ultimately a miniature world. Four editorial chapters (not additional levels): First Pages (I–III), Beyond the Familiar (IV–VI), The Far Horizons (VII–IX), The Living Atlas (X). Codes are proposed stable API identifiers; ordinals are presentation only. All thresholds below are **candidate** thresholds pending catalogue calibration and owner approval.

| Level | Code / English | Polish | Inclusive TP | Emblem motif | EN title line |
|---|---|---|---:|---|---|
| I | WAYFARER / Wayfarer | Wędrowiec | 1–99 | first compass needle, single star | Every atlas starts somewhere. |
| II | PATHFINDER / Pathfinder | Przecieracz szlaków | 100–399 | two connected waypoints | The first paths are yours. |
| III | VOYAGER / Voyager | Podróżnik | 400–1,199 | compass rose with route | Familiar horizons give way. |
| IV | TRAILBLAZER / Trailblazer | Pionier | 1,200–2,999 | branching paths, rising sun | More of the map is yours to remember. |
| V | SEASONED_TRAVELLER / Seasoned Traveller | Doświadczony podróżnik | 3,000–6,999 | travel journal and route | Your atlas takes shape. |
| VI | GLOBETROTTER / Globetrotter | Obieżyświat | 7,000–14,999 | globe with orbit | The world has many chapters now. |
| VII | HORIZON_HUNTER / Horizon Hunter | Łowca Horyzontów | 15,000–29,999 | distant horizon and three stars | There is always another horizon. |
| VIII | ATLAS_KEEPER / Atlas Keeper | Strażnik Atlasu | 30,000–59,999 | open atlas framed by meridians | A world of memories, carefully kept. |
| IX | WORLDWALKER / Worldwalker | Wędrowiec Świata | 60,000–99,999 | globe, compass and constellation | A lifetime of journeys, one atlas. |
| X | LIVING_ATLAS / Living Atlas | Żywy Atlas | 100,000+ | full celestial globe in an open atlas | Your atlas has become a story of the world. |

The title is metaphorical: it never certifies global coverage, distance, a specific activity or a lifetime of travel. Avoid crowns of conquest, flags as superiority, military ranks, and terms such as "World Conqueror". Render names in sentence/title case as appropriate to locale.

### Historical alternative editions (not authorized for implementation)

| Edition | Sequence (inclusive minima) | Trade-off |
|---|---|---|
| B — Compass & Chronicle (8) | Wayfarer 1 · Pathfinder 150 · Voyager 600 · Seasoned Traveller 2,000 · Horizon Seeker 6,000 · Atlas Keeper 15,000 · Worldwalker 40,000 · Living Atlas 90,000 | Compact, fewer transitions, clean mobile presentation. |
| C — Celestial Atlas (12) | First Light 1 · Wayfarer 75 · Pathfinder 250 · Voyager 700 · Trailblazer 1,500 · Seasoned Traveller 3,000 · Globetrotter 6,000 · Horizon Seeker 12,000 · Atlas Keeper 24,000 · Meridian Keeper 45,000 · Worldwalker 75,000 · Living Atlas 120,000 | More granular early/mid progression, more art/localization, late thresholds particularly uncertain. |

D is the only selected direction under OD-42. A/B/C are historical comparison material, not fallbacks; changing the twenty-stage edition or endorsed finale requires a new explicit owner decision. Retire the earlier Ledger/nautical/Compact candidates: Passport Stamper, Logkeeper, World Archivist, Deckhand, Admiral and generic Master/Paragon do not carry the same aspirational, travel-neutral identity.

Editorial longlist for owner selection (not new ranks): First Light, First Footstep, Wayfarer, Wanderer, Roamer, Trailfinder, Pathfinder, Voyager, Waymaker, Trailblazer, Seasoned Traveller, Compass Keeper, Map Weaver, Atlas Weaver, Globetrotter, Horizon Seeker, Horizon Hunter, Far Horizons, Meridian Keeper, Meridian Walker, Atlas Keeper, Atlas Laureate, Atlas Master, Worldwalker, World Weaver, World Collector, World of Stories, Earthbound Legend, Atlas Eternal, Living Atlas. Reject confusing synonyms in neighboring levels, titles already used by Traits or Curiosities, militaristic/conquest language, overly long labels, and names implying unsupported achievements. Choose one coherent arc, not a bag of individually catchy titles.

## Calibration: what is known, what remains to prove

Source: the branch's `backend/src/main/resources/catalogue/achievements.json` contains **`24` families** (`18` six-tier + `6` UNESCO one-shots). Their **formal manifest trophy ceiling** is `18 × 3,250 + 7,350 = 65,850 TP` (assuming every family resolves and reaches its final tier); it is not an achievable bound, not total TP, and excludes separate future awards. In the current resolver (`11` resolved sets, `14` resolved families, `10` unresolved families), the **achievable trophy ceiling is `28,100 TP`** (`29,350 TP` if the `4` closed vaulted matches in OurAirports `b025de8` were resolved — currently `0` due to null `current_iata_code` filtered by `JdbcAirportCatalog.findByIds` and `AirportSnapshotService.airportsByIds`; `islands_nature` caps at `179 < 250`). See [EXPLORER_RANK_CALIBRATION.md](EXPLORER_RANK_CALIBRATION.md) and [explorer-rank-calibration-fixtures.json](explorer-rank-calibration-fixtures.json) for the catalogue census, `41` calibration fixtures, non-flight ceiling (`76,025 TP`), and top-rank witness (`80,385 TP`). Declared closed set totals: UN `193`, ISO `249`, UNESCO `1,273` (`991` Cultural, `240` Natural, `42` Mixed), capitals `193`, World Icons `250`, Top Cities `250`, polar/hemisphere marks `6`, mega hubs `30`.

Known family examples (conditional, not entire user score): 5/25/60/100/150/193 UN members yield 25/75/200/500/1,250/3,250 trophy TP respectively. UNESCO's 1/10/50/150/500/1,200 thresholds use the same cumulative amounts. Five qualifying rare airports imply at least 300 entity TP if distinct, independently TP-eligible and not already scored; the airport-rarity family at five members contributes 75 TP. Do not add overlapping families' member counts as entities. For a newly unlocked Common-through-Rare family, two new Rare entities plus all three unlocked tiers contribute 120 + 200 = 320; if only the Rare tier is newly unlocked, the incremental bonus is 125 (245 total delta under those assumptions).

### Reproducible stress fixtures (not user distributions)

Counts C/U/R/E/L/M; family values are highest unlocked tiers; all rows are arithmetic fixtures, not proof that such evidence combinations exist. The last row is a high-volume stress profile, **not** a theoretical maximum. Same inputs for all four editions.

| Profile | Entity counts | Family tiers | Entity TP | Trophy TP | Total | A | B | C | D |
|---|---|---|---:|---:|---:|---|---|---|---|
| Weekend | 3/1/0/0/0/0 | 1 | 55 | 25 | 80 | I | I | II | II |
| Annual holiday | 6/4/1/0/0/0 | 1,1,1 | 220 | 75 | 295 | II | II | III | IV |
| Regular flyer | 10/8/4/1/0/0 | 2,1,1,1 | 690 | 150 | 840 | III | III | IV | VI |
| Seasoned | 25/20/12/5/1/0 | 3,2,2,1,1 | 2,620 | 400 | 3,020 | V | IV | VI | IX |
| Serious collector | 60/45/30/14/4/0 | 4,3,3,2,2,1 | 7,225 | 1,075 | 8,300 | VI | V | VII | XI |
| World-roamer | 90/70/55/30/10/1 | 5,4,4,3,3,2,1 | 15,450 | 2,750 | 18,200 | VII | VI | VIII | XIII |
| Extensive atlas | 150/120/100/70/30/6 | 6,6,5,5,4,4,3,3 | 39,000 | 10,400 | 49,400 | VIII | VII | X | XVI |
| High-volume stress | 400/300/250/180/80/20 | 12 families at 6 | 105,500 | 39,000 | 144,500 | X | VIII | XII | XX |

Edition D proposes 1, 100 and 240 TP. A typical first route between two Common airports earns First Steps. A higher-value first record may land further up the same canonical ladder; do not cap its score or replay intermediate ranks. In a Common-only flight log, ten distinct airports or nine and a confirmed aircraft type earn Wanderer. Return legs still enrich the map. The earlier comparison table uses provisional thresholds only.

### Required TV-410 calibration deliverable (TV-408 gate; TV-409 must not silently choose bands)

Run a reproducible offline/integration audit using the real seeded catalogue and production membership and score logic at a recorded commit/catalogue version. It must not be a new user-facing runtime scan. Report:
1. Distinct TP-eligible entity count and TP sum by canonical domain and rarity (unknown/unavailable separately; dedup across sets, country lenses, aliases and UNESCO serial components). Count actual resolver-supported families and independently eligible one-shots; report upper bounds separately for active and historical-only items. A loose sum of independently maximal awards is an upper bound, not an achievable collection.
2. Named feasible fixtures based on actual canonical IDs/evidence via existing resolver: one local/road weekend; ordinary European holiday; non-flying rail/road explorer; UNESCO/city specialist; frequent hub flyer with transit; island/territory collector; rare airport/aircraft collector; multi-continent generalist; experienced near-UN-completion traveller; historical/vaulted specialist; long-term broad collector. Record TP breakdown, supported/unknown awards, band and next gap. No private user data or invented travel percentile. Use only logically compatible confirmed inputs; fixtures need not claim real users made those trips.
3. For selected edition D only, measure early first promotion, rank occupancy of *fixtures* (not population distribution), skipped bands on bulk import, progress gaps relative to ordinary new collections, non-flight route to meaningful mid/high ranks and at least one plausible evidence-backed route to top rank. If no such top-rank witness exists, lower the threshold or explicitly withhold the final table for owner review. No claims of universal attainable vaulted history.
4. Sensitivity: recompute with separately approved future one-shots/Atlas/Regional/History editions only in labelled what-if scenarios (OD-26–28); assess +10/+25/+50% TP growth, newly resolved sets, catalogue corrections and deletions. Do not grant speculative awards or silently retune after launch. Stable bands until new owner decision; display a rules-version in audit/export if available, not invented precision.
5. Produce machine-readable fixtures and a compact summary with selected thresholds, actual evidence, unknowns, reproduction command and commit. If an environment or data source is missing, mark that part BLOCKED and keep flag false. TV-408 can approve names/art independently; final thresholds require the evidence. No survey/analytics collection or background job.

## The experience — one atlas, not a screen per stage

**Core TV-409 (proposed acceptance extension, no extra navigation):** existing Achievements TP header becomes a compact rank title with distinct emblem, total and entity/trophy breakdown, current-band progress, next rank name and exact TP remaining. Expand into a simple Rank Atlas list inside the same screen: earned/current/future with semantic state (not irreversible unlock). At top rank show actual total and “Your atlas keeps growing”; no made-up progress bar, prestige reset or infinite ranks. Zero has “Every atlas starts somewhere” + existing capture/import action; feature off hides rank UI entirely; load/error never pretend to be zero. Unknown server code falls back to TP without crashing, never invents a rank client-side.

Progress = (TP − currentMin)/(nextMin − currentMin), clamped, using safe numeric conversion, not TP/nextMin; text “X TP to [rank]”; exact boundary starts the new band at 0%. Example for proposed Edition D: 4,435 TP = Seasoned Traveller, 7.9% of its band, 1,565 TP to Globetrotter. Never round a non-complete band to 100%. Rank list can render future titles without disclosing any hidden Curiosities. No new milestone TP.

### First sessions and returning travellers (TV-409 acceptance)

Use the existing saved-flight confirmation and Achievements header. One quiet line for the memory, one for the collection, one optional action. The trip stays visible when rank is hidden. Derive examples from `starterJourneys` using canonical TP. Recompute copy and gaps if the TP policy changes.

| Confirmed change | Visible result in Polish | Optional action |
|---|---|---|
| Empty journal | „Od czego zaczęła się Twoja podróż?” | Add a past flight, mark a visit or import. No empty progress meter. |
| First Common country | „Polska otwiera Twój atlas · 90 TP do rangi Wędrowiec” | View the country. No need to fly. |
| Local weekend, two Polish UNESCO sites | „2 miejsca UNESCO · Pierwsze kroki · 65 TP do rangi Wędrowiec” | View both entries. The first tier pays once. |
| KRK → FCO, unknown aircraft | „Pierwsza trasa w atlasie · 2 nowe lotniska · Pierwsze kroki” | Open route. Keep aircraft unknown and visits unconfirmed. |
| Exceptional first record, ATH → JNX | „Wędrowiec · 185 TP · 55 TP do następnej rangi” | One final title only, no separate First Steps reveal. Keep unknown aircraft and visits unconfirmed. |
| FCO → KRK, same two airports | „Podróż w obie strony · Trasa zapisana” | Revisit the map. Show this only for an actual paired return. No zero-point warning. |
| First confirmed A320 | „Airbus A320 w Twojej kolekcji · +10 TP” | Open the aircraft. Never ask the user to guess. |
| Confirmed PL, IT and Colosseum | „Koloseum w Twoim atlasie · 25 TP do rangi Wędrowiec” | Open the sight. UNESCO 91 and Colosseum are one place. |
| Second trip, KRK → BCN with ES and B738 confirmed | „Wędrowiec · Nowe lotnisko w kolekcji · Barcelona” | Expand the breakdown. Only 10 of the 30 TP come from BCN. |

Use localized entity names, existing message/plural resources and seven locales. These are sample strings. Show the most personal verified fact first. If route pairing or a name is uncertain, fall back to the saved flight. Avoid an empty meter immediately after promotion by leading with the new title and exact remaining TP. The meter, if shown, starts at its true 0%. Never display 100% before promotion.

Between ranks, surface the latest real change in the collection (a new route, first aircraft type, or next verified trophy milestone) in the same compact header. At a long gap, prioritize that nearer goal while keeping the exact rank gap accessible. No extra currency or intermediate titles. An ordinary First Steps introduction is quiet. If verified evidence earns a higher first title, show only the actual final title once; do not cap TP or animate skipped titles.

- After one successful save or committed import, compare pre/post snapshots once. A jump I → X reveals Seasoned Traveller once and offers the summary. Retry, refresh, undo, correction, cancelled import, background sync and login never replay a celebration. At XX omit the next goal. Failed saves preserve the draft.
- On return, let the user reopen their last confirmed route or place privately. When an existing what-if result is available, offer one dismissible idea from the user's history. Never suggest logging an unvisited place, taking an extra flight or filling unknown data for points.
- Use one polite accessibility announcement, a static alternative for reduced motion, and wrapping at 200% text. No automatic sharing, countdowns, streak losses, variable rewards or unsolicited reminders. Users can skip the reveal and continue logging immediately.
- Check empty → save → return → edit → undo and preview → commit → retry with keyboard and touch. Verify that users can explain their next goal and why a repeated route still matters. These are design hypotheses. No measured retention claim or new tracking.

**Emblem system:** one vector family in Compose resources, one distinct silhouette per approved rank (20 for D), not recolored identical icons. Use the selected edition’s motif sequence above. Consistent linework, stroke at small sizes, one accent per chapter, dark UI and monochrome variants, no reliance on hue or animation, named accessible descriptions, 200% font wrapping. A Worldmark remains personal and independent; rank is a frame/cover motif, never a competing identity. No external images/fonts or AI runtime required.

**Collector's Moment (reuse World Reveal / TV-255 and actual score delta):** first confirmed score or genuine rank promotion after a user action can produce one quiet foreground reveal. If bulk import crosses four bands, show final title and optional compact crossed-band ribbon, not four animations. No reveal on ordinary reload, sync, catalogue reclassification, correction, removal or restoring deleted evidence; do not persist a "highest ever" rank without a separate decision. If no reliable before/after state exists, present current rank quietly. Reduced-motion static equivalent. Undo/correct may lower current rank; show neutral “Your atlas was updated” and existing evidence, never punish or shame.

**The Atlas cover (reuse approved Worldmark, Traits, Collector Studio TV-270/285):** rank + up to two already supported Traits + existing personal Worldmark + optional TP. Example “Atlas Keeper · Island Hopper · Runway Nomad” only if those exact localized Traits actually match; do not synthesize arbitrary labels. One static share template, optional display name and TP, private preview, explicit publish/share, existing revocable aggregate snapshot rules; no routes, exact dates, GPS, booking details or raw activity. Rank names are decorative, not a public profile or leaderboard.

**Within Reach / Briefing (reuse NH-07/08, TV-388, canonical what-if evaluator TV-330):** optionally show a verified candidate gap from existing set recommendations, e.g. “A completed collection could add 125 TP; 160 TP to next rank” only if actual delta after dedup is known. Show conditional future unlocks separately, do not rank destinations by risk, price or TP, do not recommend unsafe travel, do not claim plans count. No need for exact next-trip planning or search engine.

**Chronicle / Almanac / Time Machine (reuse TV-389 / NH-17):** rank can appear as an ending card or compare two known-history projections under the same current rule/catalogue version. Label “Reconstructed with today's rules”; undated evidence separate, no fake historical achievement date, no import date as travel date. If the existing projection cannot reconstruct accurately, show current rank only. No rank timeline store in TV-409.

**Beyond the Atlas:** after highest rank, use existing personal records, missing collections and rare finds as optional exploration; no endless prestige loops, artificial daily goals, extra currencies or completion pressure. Never claim the world is fully collected.

These integrations are proposed extensions, not promised shipped features. TV-409 owns the rank header/atlas and reusable vector art only if owner approves that scope. Map each later integration to the existing feature owner/ticket and its status before implementation; do not add overlapping backlog tasks or new TV IDs in this docs PR. If an existing feature cannot cover a needed slice, owner can promote a focused follow-up after TV-409.

## Historical localization draft for A (not the TV-410 deliverable)

Stable codes above; actual user-facing words can differ by locale. Gender-neutral framing where possible (“Ranga: …”); avoid mechanically translating English idioms. All entries are proposed editorial translations, not native-speaker certified. PT is pt-PT draft consistent with voice guide. Wrap rather than truncate at 200%; don't force an 18-character limit that harms natural language.

| Code | EN | PL | DE | ES | FR | IT | PT |
|---|---|---|---|---|---|---|---|
| WAYFARER | Wayfarer | Wędrowiec | Wanderer | Caminante | Voyageur | Viandante | Caminhante |
| PATHFINDER | Pathfinder | Przecieracz szlaków | Pfadfinder | Explorador | Éclaireur | Esploratore | Explorador |
| VOYAGER | Voyager | Podróżnik | Reisender | Viajero | Grand voyageur | Viaggiatore | Viajante |
| TRAILBLAZER | Trailblazer | Pionier | Wegbereiter | Pionero | Pionnier | Pioniere | Pioneiro |
| SEASONED_TRAVELLER | Seasoned Traveller | Doświadczony podróżnik | Erfahrener Reisender | Viajero experimentado | Voyageur chevronné | Viaggiatore esperto | Viajante experiente |
| GLOBETROTTER | Globetrotter | Obieżyświat | Weltenbummler | Trotamundos | Globe-trotteur | Giramondo | Trotamundos |
| HORIZON_HUNTER | Horizon Hunter | Łowca Horyzontów | Horizontjäger | Tras el horizonte | Chasseur d’horizons | Cacciatore d’orizzonti | Caçador de horizontes |
| ATLAS_KEEPER | Atlas Keeper | Strażnik Atlasu | Atlashüter | Guardián del atlas | Gardien de l’atlas | Custode dell’atlante | Guardião do atlas |
| WORLDWALKER | Worldwalker | Wędrowiec Świata | Weltenwanderer | Andariego del mundo | Arpenteur du monde | Viandante del mondo | Andarilho do mundo |
| LIVING_ATLAS | Living Atlas | Żywy Atlas | Lebender Atlas | Atlas viviente | Atlas vivant | Atlante vivente | Atlas vivo |

Review collisions with existing Traits/Curiosities in all locales and ordering/idiomaticity, especially Pathfinder vs Voyager and Horizon Hunter; owner can choose alternatives. All seven locale packs under existing achievements anchors, strict UTF-8 parse, plural/number formatting, no string concatenation for translated sentences. EN/PL UI copy first, native review all seven before enabling. Stable code not translated or renamed silently.

## Verification and release

- Boundaries for every minimum m: m−1 previous (or null), m and m+1 current; negative, zero, max supported Int, unknown server code, flag off/on. Strict ascending unique minima/codes, last band unbounded; monotone rank for monotone TP. Generate boundary cases from all 20 final TV-408-approved D minima; validate chapter sizes 4/4/5/4/3. Provisional D minima and historical A comparisons are not runtime acceptance thresholds.
- Convert fixture calculations to deterministic shared tests; score unchanged on rank toggles, canonical dedup, overlap, confirmed import, transit, planned, correction/deletion/restoration and unknown-source cases. Same total always same rank even with different Traits. API code not locale-dependent.
- Compose tests: zero, error, disabled, every rank, exact boundary, near-complete rounding, top rank, multi-band import, dark/light, reduced motion, accessibility/keyboard, seven locales and unknown-code fallback. Web smoke and supported mobile rendering checks.
- No production flag enable until TV-408 explicitly approves exact edition/codes/names/thresholds after calibration, localization review and TV-409 regression. Flag rollback must leave scoring and cabinet intact; no rank DB migration. Check changed scripts and shared rank tests plus existing backend/compose regression when runtime changes land.

## Exact table decisions for TV-408 (edition D already selected)

1. Confirm D's remaining early/mid titles and calibrated bands; preserve the owner-endorsed finale and Celestial Cartography direction. A/B/C are historical only; reconsideration requires a new owner decision.
2. Review evidence-backed calibration, choose exact thresholds, approve all stable codes and localized names.
3. Approve core Rank Atlas/header scope and flag gate; optionally promote existing-feature integrations in dependency order (Reveal, Studio, Briefing, Chronicle).
4. Confirm no rank persistence, additional awards, leaderboard, scoring change, telemetry or public profile. Future threshold changes require owner decision.
