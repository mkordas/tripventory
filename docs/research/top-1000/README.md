# Tripventory Top 1000 research (draft)

Goal: maintain a provisional shortlist of exactly 3,000 credible world-class candidates, then select and rank 1,000. This is editorial staging, not a production catalogue, visit authority, rarity/TP input, or replacement for World Icons. No user-visible changes yet.

## Agent workflow

1. Claim a narrow geography or category in the PR description; check other active PRs. Work in batches of 25–50. Use independent geographic and thematic sweeps, including underrepresented regions; no quotas or filler. Geography is a discovery/audit dimension only: never apply country-density penalties, country quotas or geographic bonuses to selection or scoring.
2. Search existing candidate IDs, names, aliases and countries with targeted grep; also search existing World Sets and UNESCO mappings/entities. Do not load all 3,000 rows into the model. Reuse an existing canonical slug where available. For new places use a stable lowercase ASCII kebab-case ID (not a runtime UUID).
3. Add one UTF-8 TSV row per distinct experience, in ID order (no global reformatting). Verify the place and its scope/countries from a credible source. Existing candidates: edit the row instead of appending. Use the existing category where available; new category codes must be specific and consistent. No city/country as a whole; no events or activities without a distinct place. Prefer bounded visit experiences over whole large islands, regions or serial properties. A coherent exceptional archipelago or protected area (e.g. Galápagos) may qualify as one place, with explicit visit semantics; do not rank its ordinary components separately. Keep transboundary sites together; list all sides. A viewpoint, summit or component is not a second candidate unless independently world-class with a substantially different experience. Never auto-merge ambiguous identities.
4. Run `python3 docs/research/top-1000/validate.py`. Resolve errors and review duplicate warnings; explain intentional overlaps in the PR. Small nonoverlapping PRs, no mass score churn. The discovery and reserve TSVs preserve nominations; `shortlist.tsv` is the current editorial selection snapshot. Update the corresponding source row whenever a shortlist row changes; recheck all three against the same branch head before writing. Never edit the shortlist concurrently. Git records authors and review; no per-row prose or duplicated metadata.
5. During discovery leave all five scores blank. Score only after the calibration pilot below; evaluate a small mixed-category batch against fixed anchors. Uncertain evidence: leave blank. Independent reviewer checks disputed decisions and a sample of routine scores. Source URLs are evidence, not copied third-party rankings or descriptions.

## Single-file schema

`id  name  countries  category  source  aliases  wow  unique  significance  appeal  iconic` (TAB separators).

- name: recognizable English display name; local aliases separated by |, optional. No tabs/newlines in fields.
- countries: Tripventory's three-letter territory codes, sorted and separated by | (e.g. ARG|BRA).
- source: `catalogue:<existing-slug>` for an already curated entity, otherwise a credible direct HTTPS reference (official heritage/park site, authoritative gazetteer, etc.). Add more evidence in the PR only when needed. A source must identify the actual place, not merely a generic homepage. `nomination:editorial` is allowed only for an unverified discovery nomination; it is not evidence. Verify it and replace the marker before scoring or publication. UNESCO property names are sourced from the repository's UNESCO DataHub snapshot (CC BY-SA 4.0; see `docs/data/UNESCO_SOURCES.md`), with each official property URL. A nomination is not an endorsement of outstanding visitor appeal.
- scores: all blank or all five numbers in 0..10, increments of 0.5. Zero is a real judgment, not missing data. No manual total/rank column.
- 301 initial rows copied by slug from the five existing World Sets at main commit f4e36bf37b49ef590f7a034a71a0bf25ce368b20 (overlapping memberships collapsed by identical slug only). They are nominations, not automatically selected, scored, externally reverified or semantic-deduplicated. Do not inherit their old ranks.

## Shortlist selection gate

- A seeded catalogue entry is not automatically entitled to a shortlist position. Compare iconic omissions and weak existing entries directly, regardless of country. Keep discarded nominations in the discovery/reserve pool; shortlist removals never delete runtime entities, memberships or visits.
- Resolve duplicate aliases using evidence and reuse the canonical slug; broader UNESCO properties and nested experiences are scope relationships, not automatically synonyms. Keep a single ranking slot for substantially the same experience. No automatic entity merging.
- Validate the selected snapshot with `python3 docs/research/top-1000/validate.py --shortlist --coverage`. Require exactly 3,000 unique IDs, matching rows in the nomination pool, no unresolved exact name/alias collisions and explicit review of semantic overlaps. Coverage counts are informational, not targets.
- December 15 editorial audits: successive targeted passes challenge omitted icons, duplicate scopes and weaker entries. Replacement counts are tracked in Git history; no final ranking or independent exhaustive source verification yet.

## Scoring v0.1 (proposed; pilot before mass scoring)

| Criterion | Weight | Question |
|---|---:|---|
| wow | 30% | Strength of the actual on-site experience (not photo popularity) |
| unique | 25% | How few genuinely comparable places exist globally? |
| significance | 20% | Natural, cultural or historical importance |
| appeal | 15% | Breadth of appeal across reasonable traveller profiles |
| iconic | 10% | Enduring symbolic or representative value, not visitor counts |

Score each criterion independently: 0 none; 2 weak; 4 ordinary; 6 notable; 8 exceptional internationally; 10 world benchmark. Half steps only when justified. Ignore cost, ease of access, crowds, country quotas, rarity/TP and UNESCO status alone. Evaluate the place, not the difficulty of climbing it or the quality of a particular day's weather.

Total = (30*wow + 25*unique + 20*significance + 15*appeal + 10*iconic)/100. Use exact decimal arithmetic; keep three decimals internally. Editorial score, never a measured fact or user rating. One decimal publicly by default; two only if clearly labelled editorial and useful. Ties are valid. No arbitrary score nudging to force distinct ranks.

Pilot: independently score 30–50 mixed places spanning score bands and continents, including Machu Picchu, Iguazu Falls, Grand Canyon, Petra, Taj Mahal, Matterhorn and less iconic comparators. Review disagreement, agree anchor rows and rubric with owner, pin their IDs and scores here before bulk scoring. Do not silently recalibrate by batch. No published score until calibrated.

## Finish, not now

Audit coverage by country/region and category; discover missing contenders and challenge weak entries. Aim for ~3,000 genuine candidates, not an arbitrary minimum per country. Independently rescore the boundary and top 100, compare neighbouring and cross-category contenders, and resolve material disagreements with human review. Keep provisional score ties; `--rank` sorts only scored rows, tie by ID for reproducibility, not quality. Later freeze a reviewed 1..1000 editorial ordering, keep reserve candidates, record edition and explicit tie decisions. No claim that small score differences are statistically meaningful or that a majority agrees absent representative evidence.

Publication is a separate approved task: reconcile with canonical GeoEntity/UNESCO identities and verified coordinates/licences, reuse existing catalogue loader/collections and all locales, preserve visits and stable IDs, version the edition. Never use staging data to create or merge runtime entities automatically.

## December 15 thematic audit: natural history and marine life

12 shortlist replacements; eight editorial nominations gained direct evidence (Apo Reef is on the tentative list, not inscribed). Existing UNESCO references for Joggins, Mistaken Point, Miguasha and Chengjiang were reviewed. No quotas; conventional beach entries remain in the nomination pool, and broad Greenland/Danakil entries remain available outside the shortlist. Dallol and Erta Ale remain distinct experiences. White Pocket is distinct from the Wave. Scores remain blank.

| Removed ID | Selected ID | Editorial rationale |
|---|---|---|
| greenland | unesco-1285 | Whole territory rather than bounded attraction; Carboniferous fossil coast |
| danakil | lonar-crater-lake | Broad overlapping depression; retain Dallol and Erta Ale; meteorite-impact crater |
| aruba-baby-beach | apo-reef-natural-park | Replace conventional beach with exceptional coral reef system (tentative list, not inscription) |
| bavaro-beach | atauro-island-coral-reefs | Exceptional reef biodiversity |
| bequia-princess-margaret-beach | kaikoura-whale-waters | Distinct offshore canyon and sperm whale encounters |
| darkwood-beach | bisti-de-na-zin-wilderness | Distinctive erosional badlands |
| doctor-s-cave-beach | unesco-1497 | Ediacaran fossil-bearing coastal exposures |
| gouverneur-beach | okefenokee-swamp | Distinctive intact peatland and wildlife experience |
| les-salines-beach | unesco-686 | Devonian fossil record |
| mustique-macaroni-beach | naracoorte-caves | Accessible fossil cave system; not the entire serial UNESCO property |
| pinney-s-beach | white-pocket-vermilion-cliffs | Distinct sandstone formations, separate from Coyote Buttes |
| santa-maria-beach-sal | unesco-1388 | Cambrian fossil record |

Validation: programmatic JavaScript structural and pool-consistency checks, 3,000 rows, zero shortlist normalized label collisions; Python validator not executed in this session. Remaining editorial-source markers: 2316.

## December 15 thematic audit: overlapping visit scopes

16 replacements. Keep distinct experiences even if they share a UNESCO property (e.g. Segovia aqueduct and Alcázar, Giza and Saqqara, Saint Sophia and Kyiv Pechersk Lavra). A shared source URL alone is not a duplicate. Scope decisions below affect editorial ranking slots only, not runtime identities, catalogue membership or visits. Selected replacements are existing UNESCO nominations with property references corroborated by the World Heritage Centre index or its property/document pages. No new scores or geographic quotas. Both nomination files are unchanged.

| Removed ID | Selected ID | Reason |
|---|---|---|
| port-royal-archaeological-site | unesco-1502 | Same archaeological ensemble as unesco-1595; retain sourced entry. |
| lope-national-park | unesco-1570 | Same Lopé landscape as unesco-1147; retain sourced entry. |
| odzala-kokoua-national-park | unesco-1592 | Same forest massif as unesco-692; retain sourced entry. |
| split-diocletian-s-palace | unesco-1736 | Palace is the nucleus of the listed Split historical complex unesco-97. |
| old-havana | unesco-1101 | Same historic district as unesco-204. |
| dubrovnik-city-walls | unesco-1277 | Walls are the signature experience of dubrovnik-old-town; keep canonical umbrella. |
| vaavu-atoll-alimatha | unesco-1593 | Alimatha island and adjacent shark reef overlap; retain the more distinctive shark experience. |
| socotra-homhil-plateau | unesco-1686 | Overlaps the signature dragon-blood-tree experience; keep dragon-blood trees, dunes, lagoon and cave. |
| unesco-1263 | unesco-1724 | Whole Socotra archipelago overlaps four individually selected bounded experiences. |
| unesco-145 | unesco-219 | Los Glaciares umbrella overlaps distinct Perito Moreno and Fitz Roy experiences; keep both. |
| unesco-701 | unesco-942 | Canaima umbrella overlaps Angel Falls and Canaima Lagoon; retain these distinct destinations. |
| unesco-100 | unesco-1488 | Durmitor umbrella overlaps Black Lake and Tara River Canyon; keep concrete experiences. |
| unesco-1012 | unesco-1808 | Retain the concrete Mount Kinabalu summit experience rather than additionally ranking its containing park. |
| unesco-527 | unesco-1534 | Retain Saint Sophia Cathedral and Kyiv Pechersk Lavra as distinct sites; remove combined UNESCO umbrella. |
| morne-trois-pitons-valley-of-desolation | unesco-1591 | Valley is on the standard Boiling Lake route; retain Boiling Lake and park for other independent features. |
| pendjari-national-park | unesco-663 | Pendjari is part of the selected W-Arly-Pendjari transboundary complex; retain whole complex. |

Validation: JavaScript structural and nomination-pool checks; exactly 3,000 unique IDs, no normalized name/alias collisions or structural errors, 2306 editorial-source markers. Python validator and CI not yet verified. Semantic review is targeted, not exhaustive.

## December 15 thematic audit: modern icons and engineering

11 replacements, including three newly discovered nominations, and four source/identity corrections. Direct sources were checked for the incoming places and corrected entries. Bamiyan's surviving niches and Grenada's sculpture park each retain one ranking slot. Itaipu includes both territorial sides (BRA|PRY). Existing catalogue entries displaced from the shortlist remain in the nomination pool. Two separate buildings may share a serial World Heritage source (Fallingwater and Guggenheim). No scoring or runtime changes.

| Removed ID | Selected ID | Reason |
|---|---|---|
| bamiyan-buddhas | guggenheim-museum-new-york | Duplicate of surviving niches; add Wright's New York museum, distinct from Fallingwater. |
| underwater-sculpture-park | lotus-temple-delhi | Duplicate Moliniere sculpture park; add iconic modern religious architecture. |
| maldives-male-atoll | falkirk-wheel | Entire country, not a bounded attraction; add rotating boat lift. |
| laamu-atoll-six-senses-reef | crystal-river-three-sisters-springs | Resort reef versus distinctive manatee habitat. |
| noonu-atoll-christmas-tree-rock | wave-rock | Local dive site versus characteristic granite formation. |
| thaa-atoll-whale-shark-reef | atlantic-ocean-road | Retain Ari Atoll whale shark experience; add engineered coastal route. |
| cayman-crystal-caves | oslo-opera-house | Less distinctive cave versus major modern architecture. |
| norman-island-caves | kamakura-great-buddha | Local cave versus historic monumental sculpture. |
| river-number-two-beach | bauhaus-dessau-building | Conventional beach versus pioneering modernist architecture. |
| saline-beach | ronchamp-chapel | Conventional beach versus influential modern sacred architecture. |
| crane-beach | trollstigen | Conventional beach versus distinctive mountain road. |

## Completion gates

- `python3 docs/research/top-1000/validate.py --shortlist --coverage`: structural checks across all three TSVs, exact size, unique IDs, exact row equality, and no shortlist name/alias collisions. Pool label collisions are advisory because alternative scopes and historical names may coexist outside the selection.
- `python3 docs/research/top-1000/validate.py --shortlist --require-sources`: also reject editorial-only nominations. This is a necessary but insufficient condition for publication: URL syntax and catalogue references do not establish independently verified factual correctness.
- At this snapshot: 2292 editorial-only shortlist rows; remaining rows have source references or catalogue IDs, not necessarily independently rechecked. Semantic review is targeted, not exhaustive. Do not mark the shortlist fully audited until remaining sources and scopes are reviewed. Keep scoring blank pending rubric calibration.

Regression tests: `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`. Eight synthetic-fixture tests executed locally successfully; actual repository TSVs were checked through the GitHub connector in JavaScript, not yet with Python. The repository checkout is unavailable in the local execution environment.

## December 15 thematic audit: UNESCO name cross-check

A token-based shortlist/UNESCO title comparison generated review candidates; no automatic merges. Five duplicate ranking slots removed, five directly sourced attractions added, and 12 existing shortlist nominations linked to checked UNESCO property references. A component's reference to its containing property does not imply the component is separately inscribed. Central Suriname Nature Reserve and Raleighvallen remain a scope-review case rather than an automatic deletion.

| Removed ID | Selected ID | Reason |
|---|---|---|
| cyrene | frank-lloyd-wright-taliesin | Retain UNESCO-190; distinct Wright residence and studio. |
| joya-de-ceren | tulamben-liberty-wreck | Retain UNESCO-675; add accessible historic shipwreck. |
| leptis-magna | kasha-katuwe-tent-rocks | Retain UNESCO-183; add distinctive volcanic rock cones. |
| minaret-of-jam | high-line | Retain UNESCO-211; add influential elevated urban park. |
| sabratha | racetrack-playa | Retain UNESCO-184; add sailing-stone phenomenon distinct from general Death Valley scenery. |

Source corrections: bodh-gaya-mahabodhi-temple, changdeokgung-palace, church-of-peace-swidnica, dinosaur-provincial-park-hoodoos, durham-cathedral, great-himalayan-national-park, huanglong-scenic-area, humayun-s-tomb, kaluts-lut-desert, matera-sassi, seokguram-grotto, suzhou-classical-gardens.

Current snapshot: 3,000 shortlist rows; 2275 editorial-only nominations. The path-filtered Top 1000 research validation workflow runs Python tests and the full structural gate. Previous snapshot `29a87e0` passed that workflow; check the current head separately. Full editorial verification remains incomplete.

## December 15 full shortlist ID screening

All 3,000 IDs at `95c95ad` were displayed and reviewed in territory groups. This is a scope and name screen, not proof of factual accuracy or individual source verification. The following 39 replacements resolve clear duplicate or overlapping ranking slots and overbroad island/country entries. Existing nomination pool is preserved. New references for five replacements were retrieved from official tourism, Parks Australia and UNESCO sources; UNESCO replacements reuse existing pool references. Other replacements remain editorial nominations until independently verified. 16 existing rows received references from the local UNESCO nomination pool (not an independent live source audit). 10 category labels were corrected. Scoring remains blank.

| Removed ID | Retained ID | Added ID | Reason |
|---|---|---|---|
| arikok-natural-pool | natural-pool-conchi | christmas-island-red-crab-migration | same pool |
| band-e-amir-national-park | band-e-amir-lakes | sultan-omar-ali-saifuddien-mosque | park and signature lakes |
| paradise-bay-antarctica | paradise-bay | unesco-637 | same bay |
| caracol | caracol-maya-ruins | unesco-437 | same archaeological site; retain correctly classified row |
| damajagua-27-waterfalls | 27-charcos-de-damajagua | unesco-231 | same waterfalls |
| el-limon-waterfall | samana-el-limon-falls | unesco-1466 | same waterfall; retain correct category |
| drangarnir-sea-stacks | drangarnir | unesco-704 | same sea stacks |
| eqip-sermia-glacier | eqi-glacier | unesco-738 | same glacier |
| kangerlussuaq-russell-glacier | russell-glacier | unesco-1508 | same glacier |
| krka-skradinski-buk | krka-falls | unesco-1509 | signature waterfall of canonical entry |
| sibenik-cathedral | unesco-963 | unesco-911 | same cathedral |
| quirigua-stelae | unesco-149 | unesco-234 | same archaeological visit |
| ghadames | ghadames-old-town | wat-traimit-golden-buddha | same town; retain historical site |
| baalbek | baalbek-temple-of-bacchus | bratislava-castle | same archaeological visit; retain bounded temple |
| luminous-lagoon-falmouth | luminous-lagoon | dong-van-karst-plateau | same lagoon |
| dead-sea-jordan | dead-sea | unesco-824 | same transboundary lake |
| vieques-mosquito-bay | mosquito-bay-vieques | unesco-167 | same bay |
| meroe-pyramids | pyramids-of-meroe | unesco-1352 | same pyramids; retain canonical ID |
| palmyra | palmyra-ruins | unesco-1135 | same ancient city; retain correct category |
| pamir-highway-ak-baital-pass | pamir-highway-ak-baital | unesco-1540 | same pass |
| kunya-urgench | kunya-urgench-mausoleums | unesco-1692 | same archaeological complex |
| ancient-jericho | tell-es-sultan-jericho | unesco-1004 | same tell |
| mount-kumgang | unesco-1642 | unesco-1319 | same mountain landscape |
| ennedi-plateau | unesco-1475 | paricutin-volcano | same landscape |
| alamut-castle | unesco-1770 | jenolan-caves | overlapping castle complex |
| church-of-the-nativity | unesco-1433 | gokteik-viaduct | same principal site |
| cocos-island | unesco-820 | turpan-jiaohe-ruins | same island park |
| bandiagara-escarpment | unesco-516 | san-ignacio-mini-jesuit-ruins | same cultural landscape |
| cuba | unesco-204 | saipan-grotto | whole country; retain specific attractions |
| jamaica | dunn-s-river-falls | saint-helena-whale-shark-waters | whole country; retain specific attractions |
| fiji-viti-levu | sigatoka-sand-dunes | fagatele-bay-marine-sanctuary | broad island; retain specific attractions |
| tonga-tongatapu | ha-amonga-a-maui | buddha-dordenma | broad island; retain specific attractions |
| faroe-islands | sorvagsvatn | kashgar-id-kah-mosque | whole archipelago; retain specific attractions |
| gotland | visby-ring-wall | cabo-da-roca | broad island; retain bounded experiences |
| central-suriname-nature-reserve-raleighvallen | raleighvallen-voltzberg | head-of-bight-whale-lookout | same reserve visit |
| voltzberg | raleighvallen-voltzberg | araku-valley-borra-caves | same summit excursion |
| corn-islands | little-corn-island | jomblang-cave | overlapping island experience |
| baa-atoll | hanifaru-bay | gandikota-canyon | retain signature marine experience |
| supertree-grove | gardens-by-the-bay | mauna-loa | same park signature feature |

Source reference matches: haghpat-monastery:777, sanahin-monastery:777, geghard-monastery:960, ischigualasto-provincial-park:966, talampaya-national-park:966, congonhas-twelve-prophets:334, manas-national-park:338, konark-sun-temple:246, brihadisvara-temple:250, haeinsa-temple:737, nikko-toshogu:913, aqaba-coral-reef:1742, reims-cathedral:601, canterbury-cathedral:496, sao-miguel-das-missoes:275, san-ignacio-mini-jesuit-ruins:275.

Category corrections: churchill-polar-bears, ha-amonga-a-maui, salar-de-uyuni, great-barrier-reef, dead-sea, shirakawa-go, sigatoka-sand-dunes, gyeongju-tumuli-park, shravanabelagola, ryongmun-cave.

Current shortlist: 3,000 rows, 2242 editorial-only nominations. Further source-level review, unresolved scope decisions and calibration remain mandatory. No claim of exhaustive semantic correctness or independent verification.
