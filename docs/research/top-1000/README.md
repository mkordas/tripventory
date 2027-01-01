# Tripventory world sights research (draft; capacity 5,000)

Goal: maintain a quality-driven provisional shortlist of up to 5,000 exceptional attractions, then calibrate and rank the reviewed catalogue. The flagship Top 1000 remains a nested collection. No fixed 3,000 target or obligation to fill all 5,000 slots. This is editorial staging, not a production catalogue, visit authority, rarity/TP input, or replacement for World Icons. The source shortlist does not itself publish ratings. The official rated catalogue appears in normal Explore for every signed-in account; optional source preview and personal calibration are separate from product score visibility.

## Read-only Explore preview

After changing the shortlist, canonical bindings or representative points, run `python3 docs/research/top-1000/generate_candidate_preview.py` and commit the regenerated `backend/src/main/resources/catalogue/candidate-preview.tsv`. Research CI compares it against the audited resolver. The preview includes selected IDs only, with representative points and explicit known identity references; it does not create database entities, transfer visits, set membership, scores or rarity. Preview names use the research English labels and aliases. The authoritative Places snapshot and publication gates are unchanged.

## Agent workflow

1. Claim a narrow geography or category in the PR description; check other active PRs. Work in batches of 25–50. Use independent geographic and thematic sweeps, including underrepresented regions; no quotas or filler. Geography is a discovery/audit dimension only: never apply country-density penalties, country quotas or geographic bonuses to selection or scoring.
2. Search existing candidate IDs, names, aliases and countries with targeted grep; also search existing World Sets and UNESCO mappings/entities. Do not load the entire shortlist into the model. Reuse an existing canonical slug where available. For new places use a stable lowercase ASCII kebab-case ID (not a runtime UUID).
3. Add one UTF-8 TSV row per distinct experience, in ID order (no global reformatting). Verify the place and its scope/countries from a credible source. Existing candidates: edit the row instead of appending. Use the existing category where available; new category codes must be specific and consistent. No city/country as a whole; no events or activities without a distinct place. Prefer recognizable, coherent visitor destinations and signature experiences over obscure micro-sites. Apply the recognition-first scope below; use independently exceptional components when an umbrella is geographically diffuse or represents materially different destinations. Keep transboundary sites together; list all sides. A viewpoint, summit or component is not a second candidate unless independently world-class with a substantially different experience. Never auto-merge ambiguous identities.
4. Run `python3 docs/research/top-1000/validate.py`. Resolve errors and review duplicate warnings; explain intentional overlaps in the PR. Small nonoverlapping PRs, no mass score churn. The discovery and reserve TSVs preserve nominations; `shortlist.tsv` is the current editorial selection snapshot. Update the corresponding source row whenever a shortlist row changes; recheck all three against the same branch head before writing. Never edit the shortlist concurrently. Git records authors and review; no per-row prose or duplicated metadata.
5. During discovery leave all five scores blank. Score only after the calibration pilot below; evaluate a small mixed-category batch against fixed anchors. Uncertain evidence: leave blank. Independent reviewer checks disputed decisions and a sample of routine scores. Source URLs are evidence, not copied third-party rankings or descriptions.


## Recognition-first attraction scope (owner clarification, December 16; supersedes December 15 scope calibration)

The shortlist ranks internationally recognizable or locally iconic, compelling visitor destinations, not an inventory of the smallest photographable points. Choose the widely used, recognizable travel name and a coherent on-site experience. A famous archaeological complex, historic ensemble, cultural landscape, natural feature or recognizable protected-area destination may be one attraction even when it covers a substantial area. Do not mechanically impose a surface-area threshold or replace a famous UNESCO property with an obscure component, viewpoint, trail segment or individual building solely to make the pin more precise. Prefer the familiar umbrella when the component is primarily its signature experience; select a component separately only when it is independently exceptional and recognized as a materially distinct destination or visit experience. For example, Petra, Machu Picchu, Meteora and Pamukkale can be single recognizable destinations; Patagonia, the Alps, entire countries, large cities as a whole and geographically dispersed serial properties with no coherent single visit are too broad. Iconic parks and landscapes require case-by-case review rather than blanket inclusion or exclusion; keep separately catalogued park status and visit semantics independent. Recognizability, appeal, trend relevance and on-site WOW matter; obscurity is not automatically disqualifying when an experience is genuinely world-class. Do not fabricate popularity metrics. A mountain is a visible subject and does not imply summit access. Use one representative map pin; it does not define the complete geographic extent or visit completion. Reuse an existing canonical point first, or an explicitly verified existing signature-component point when it represents the selected umbrella better and no suitable canonical point exists. Do not copy or cosmetically overwrite existing coordinates; keep genuine data corrections in their authoritative source. Do not treat parent and component as identical catalogue entities merely because a point represents the parent. A UNESCO property reference does not establish a separately inscribed component. Keep prior nominations and stable runtime IDs; no automatic identity merges or transfer of visits. Revisit earlier overly granular substitutions individually, without blindly restoring broad parents, double-counting experiences, or filling to a quota. Historical audit sections below record earlier decisions, not current scope policy.

**Official score scope (TV-902):** The naming rule above governs research nominations only. An official score is for one exact named visitor place, not a town, park, broad landscape or dispersed ensemble. Verify its actual anchor and five independent reasons; a representative pin for the broader shortlist nomination does not qualify as a scored place. Use a UNESCO identity only if it denotes the exact rated subject. The normal Explore ranking has no preview-only or staged score tier; see [TV-902](../../implementation/status/TV-902.md).

## Single-file schema (v2)

`id  name  countries  category  source  aliases  wow  unique  significance  appeal  iconic  tags` (TAB separators).

- name: recognizable English display name; local aliases separated by |, optional. No tabs/newlines in fields.
- countries: Tripventory's three-letter territory codes, sorted and separated by | (e.g. ARG|BRA).
- source: `catalogue:<existing-slug>` for an already curated entity, otherwise a credible direct HTTPS reference (official heritage/park site, authoritative gazetteer, etc.). Add more evidence in the PR only when needed. A source must identify the actual place, not merely a generic homepage. `nomination:editorial` is allowed only for an unverified discovery nomination; it is not evidence. Verify it and replace the marker before scoring or publication. UNESCO property names are sourced from the repository's UNESCO DataHub snapshot (CC BY-SA 4.0; see `docs/data/UNESCO_SOURCES.md`), with each official property URL. A nomination is not an endorsement of outstanding visitor appeal.
- tags: sorted unique pipe-separated controlled slugs from `tags.json`. Empty = classification pending; `-` = reviewed, no applicable tag. Nonempty tags must be editorially checked, not inferred blindly from names. Update all matching staging rows together.
- scores: all blank or all five numbers from `0.00` to `10.00` inclusive in increments of `0.01` (1,001 possible values per criterion). Canonical TSV format uses a decimal point and exactly two decimal places; localized displays may use a comma. `0.00` is a real judgment, not missing data. No manual total/rank column.
- 301 initial rows copied by slug from the five existing World Sets at main commit f4e36bf37b49ef590f7a034a71a0bf25ce368b20 (overlapping memberships collapsed by identical slug only). They are nominations, not automatically selected, scored, externally reverified or semantic-deduplicated. Do not inherit their old ranks.

## Shortlist selection gate

- A seeded catalogue entry is not automatically entitled to a shortlist position. Compare iconic omissions and weak existing entries directly, regardless of country. Keep discarded nominations in the discovery/reserve pool; shortlist removals never delete runtime entities, memberships or visits.
- Resolve duplicate aliases using evidence and reuse the canonical slug; broader UNESCO properties and nested experiences are scope relationships, not automatically synonyms. Keep a single ranking slot for substantially the same experience. No automatic entity merging.
- Validate the selected snapshot with `python3 docs/research/top-1000/validate.py --shortlist --coverage`. Require a nonempty selection of at most 5,000 unique IDs, matching rows in the nomination pool, no unresolved exact name/alias collisions and explicit review of semantic overlaps. Coverage counts are informational, not targets.
- December 15 editorial audits: successive targeted passes challenge omitted icons, duplicate scopes and weaker entries. Replacement counts are tracked in Git history; no final ranking or independent exhaustive source verification yet.

## Catalogue capacity and nested collections (owner-approved direction)

- 5,000 is a hard maximum for the selected catalogue, not a target or quality threshold. The research nomination pool remains uncapped. Until scoring is calibrated, inclusion is provisional and must still satisfy concrete scope, independent experience, credible evidence and comparative quality. No automatic promotion of the reserve, and no removal solely to free a slot below the ceiling.
- Proposed collection thresholds: 10, 100, 500, 1,000 and 5,000, all prefixes of one editioned ordering. Only enable a named Top N collection if at least N reviewed eligible entries exist; otherwise expose the actual count and never imply that the missing places are published. Top 1000 is the flagship; the additional thresholds are design proposals, not runtime changes.
- Future runtime: one stable entity ID per place; one ranked edition; collection membership derived from rank <= threshold. Visits are stored once and count across nested collections without duplication. Persist edition and membership snapshots for reproducible achievements and Travel Wrapped; define edition migration before publication. No score, rank, quota or threshold inflation for marketing.
- Design for 5,000 rows with indexed lookup, bounded pages or lazy rendering, filtered map queries/clustering and offline catalogue support; no requirement to render all markers or cards at once. Runtime implementation and performance tests are separate from this research PR. Preserve canonical IDs and existing visits.

## Historical scoring v0.2 (retained for reproducibility)

**New scoring work uses [v0.3](scoring-calibration-v03.md).** Do not reuse the v0.2 staging fields for v0.3 or publish either pilot. The legacy schema stays frozen until reviewed canonical publication.

| Criterion | Weight | Question |
|---|---:|---|
| wow | 30% | Strength of the actual on-site experience (not photo popularity) |
| unique | 25% | How few genuinely comparable places exist globally? |
| significance | 20% | Natural, cultural or historical importance |
| appeal | 15% | Breadth of appeal across reasonable traveller profiles |
| iconic | 10% | Enduring symbolic or representative value, not visitor counts |

Score each criterion independently: 0 none; 2 weak; 4 ordinary; 6 notable; 8 exceptional internationally; 10 world benchmark. Use the full hundredth-resolution scale (e.g. 8.37, 8.42, 9.99); compare neighboring anchors and select each criterion on its merits, not by adding random jitter. Do not equate editorial precision with measured accuracy. Ignore cost, ease of access, crowds, country quotas, rarity/TP and UNESCO status alone. Evaluate the place, not the difficulty of climbing it or the quality of a particular day's weather.

Total = (30*wow + 25*unique + 20*significance + 15*appeal + 10*iconic)/100. Use exact Decimal arithmetic; keep and export four decimal places, sufficient for every weighted combination (minimum nonzero difference 0.0005). Display criterion scores and the editorial total to two decimals by default, using the locale's decimal separator. Rank by the full unrounded total, never by its display value. Exact ties remain valid; use stable ID only as a deterministic provisional fallback and review ties at meaningful cutoffs. No arbitrary score nudging to force distinct ranks.

Pilot: independently score 30–50 mixed places spanning score bands and continents, including Machu Picchu, Iguazu Falls, Grand Canyon, Petra, Taj Mahal, Matterhorn and less iconic comparators. Review disagreement, agree anchor rows and rubric with owner, pin their IDs and scores here before bulk scoring. Do not silently recalibrate by batch. No published score until calibrated.

## Finish, not now

Audit coverage by country/region and category; discover missing contenders and challenge weak entries. Add genuine quality-qualified candidates up to the 5,000 ceiling without filler, forced replacements or an arbitrary minimum per country. Independently rescore the boundary and top 100, compare neighbouring and cross-category contenders, and resolve material disagreements with human review. Keep provisional score ties; `--rank` sorts only scored rows, tie by ID for reproducibility, not quality. Later freeze a reviewed 1..N editorial ordering (N <= 5,000), keep reserve candidates, record edition and explicit tie decisions. The flagship Top 1000 is a prefix of that same ordering, not a separate ranking. No claim that small score differences are statistically meaningful or that a majority agrees absent representative evidence. More precision reduces numerical ties, not genuine editorial disagreement.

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

Current snapshot: 3,000 shortlist rows; 2275 editorial-only nominations. The PR checks workflow runs Python tests and the full structural gate for affected pull requests and pushes to `main`. Run `bash docs/research/top-1000/ci.sh` from the repository root to reproduce the checks. Full editorial verification remains incomplete.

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

## December 15 complete UNESCO snapshot cross-check and factual corrections

Compared all shortlist records with the pinned 1,273-property repository UNESCO inventory, official English labels and curated map, rather than only the research pool. Existing UNESCO-ID rows matched the pinned titles and territory codes; existing UNESCO links and curated mappings showed no territory or mapped-reference conflict. Reviewed 149 additional explicit title/component matches and linked them to official property references; this is snapshot-derived evidence, not independent retrieval of each page. A shared property reference does not imply separate inscription or duplicate visit scope. No automatic fuzzy matching was committed. Corrected 6 territorial attributions using direct sources and 20 other category labels. Removed 14 duplicate, overbroad or stale shortlist rows. Chacaltaya glacier disappeared by 2009 (see https://www.cambridge.org/core/journals/annals-of-glaciology/article/vanishing-small-glaciers-in-the-cordillera-real-bolivia-19982024/BAD1FF3606EDDF87578CD587AF74B096). The historical nomination is retained outside the shortlist.

| Removed ID | Added ID | Reason |
|---|---|---|
| chacaltaya-glacier-site | cenderawasih-bay-whale-sharks | Glacier disappeared in 2009; replace with a distinct wildlife habitat. |
| willemstad-handelskade | donsol-whale-shark-waters | Handelskade is the signature waterfront of retained historic Willemstad. |
| christoffel-national-park | cape-agulhas | Retain the concrete mountain experience. |
| grand-etang-national-park | jame-asr-hassanil-bolkiah-mosque | Retain the signature crater lake. |
| byblos-crusader-castle | unesco-537 | Retain the archaeological city of Byblos. |
| el-yunque-la-mina-falls | unesco-877 | Retain El Yunque forest; remove nested waterfall. |
| ivindo-kongou-falls | unesco-486 | Retain Ivindo park; remove signature component. |
| unesco-171 | joao-vieira-poilao-marine-park | Retain Lahore Fort as the more concrete experience; link serial property reference. |
| unesco-1746 | bezeklik-thousand-buddha-caves | Retain Tiwai Island as a bounded experience rather than also counting Gola-Tiwai serial property. |
| blue-mountains | unesco-934 | Retain UNESCO Blue and John Crow Mountains and distinct summit experience. |
| svalbard | unesco-1574 | Remove broad archipelago overlapping concrete sites. |
| tahiti | lake-bogoria | Remove whole large island without a specified visit experience. |
| bonaire-national-marine-park | salkantay-pass | Retain two concrete Bonaire reef experiences; avoid ranking parent park as an additional slot. |
| bijagos-archipelago | cabo-girao | Retain Orango and listed protected ecosystems. |

Territorial corrections: ojos-del-salado (ARG|CHL), licancabur-volcano (BOL|CHL), mount-paektu-heaven-lake (CHN|PRK), mocona-falls (ARG|BRA), kalambo-falls (TZA|ZMB), kgalagadi-transfrontier-park (BWA|ZAF).

UNESCO references added (ID:property): agadez-historic-centre:1268, al-ahsa-oasis:1563, al-saflieni-hypogeum:130, alberobello-trulli:787, antigua-guatemala:65, anuradhapura:200, aphrodisias-ruins:1519, asmara-modernist-architecture:1550, babylon:278, baptism-site-bethany-beyond-the-jordan:1446, butrint:570, byblos:295, cahokia-mounds:198, castel-del-monte:398, chief-roi-mata-s-domain:1280, delos-archaeological-site:530, dilmun-burial-mounds:1542, djemila:191, dujiangyan-irrigation-system:1001, fujian-tulou:1113, galle-fort:451, ghadames-old-town:362, gondar-fasil-ghebbi:19, goree-island:26, grand-bassam:1322, grand-place-brussels:857, harar-jugol:1189, hatra:277, independence-hall-philadelphia:78, kata-tjuta:447, khiva-itchan-kala:543, kunya-urgench-mausoleums:1199, l-anse-aux-meadows-viking-site:4, levuka-historical-port:1399, longmen-grottoes:1003, luang-prabang-old-town:479, matobo-hills:306, monte-alban:415, mostar-old-bridge:946, mount-mulanje:1201, nisa-parthian-fortress:1242, orkhon-valley:1081, osun-osogbo-sacred-grove:1118, palmyra-ruins:23, polonnaruwa:201, porec-euphrasian-basilica:809, quebrada-de-humahuaca:1116, royal-hill-of-ambohimanga:950, royal-palaces-of-abomey:323, saint-catherine-monastery:954, saloum-delta:1359, san-gimignano-towers:550, santiago-de-compostela-cathedral:347, serra-da-capivara-national-park:606, sheki-khan-palace:1549, shushtar-historical-hydraulic-system:1315, sidi-bou-said:1769, sierra-de-san-francisco-rock-paintings:714, solovetsky-monastery:632, stone-town-zanzibar:173, sulaiman-too-sacred-mountain:1230, tell-es-sultan-jericho:1687, thingvellir-national-park:1152, timbuktu:119, timgad:194, tipasa:193, vigan-historic-town:502, villa-d-este-tivoli:1025, villa-romana-del-casale:832, villa-tugendhat:1052, vinales-valley:840, vlkolinec:622, yungang-grottoes:1039, aksum-obelisks:15, anjar-umayyad-ruins:293, atol-das-rocas:1000, baalbek-temple-of-bacchus:294, baha-i-gardens-haifa:1220, berat-castle:569, bikini-atoll:1339, bosra-roman-theatre:22, caral:1269, cedars-of-god:850, chapada-dos-veadeiros:1035, chhatrapati-shivaji-terminus:945, cidade-velha:1310, copan-ruins:129, cordoba-mosque-cathedral:313, dholavira:1645, dougga:794, glacier-bay-national-park:72, hiroshima-peace-memorial:775, horyu-ji-temple:660, huangshan-yellow-mountain:547, ilha-de-mozambique:599, jesus-de-tavarangue:648, kairouan-great-mosque:499, kato-paphos-archaeological-park:79, khao-yai-national-park:590, koutammakou:1140, kunta-kinteh-island:761, kyiv-pechersk-lavra:527, la-fortaleza-san-juan:266, lahore-fort:171, le-morne-brabant:1259, lednice-palace:763, leshan-giant-buddha:779, maiden-tower-baku:958, mapungubwe-hill:1099, mount-kinabalu-summit:1012, nan-madol:1503, nanda-devi:335, old-san-juan:266, palau-de-la-musica-catalana:804, palenque:411, pattadakal:239, plain-of-jars:1587, qal-at-al-bahrain:1192, qal-at-salah-el-din:1229, raiatea-taputapuatea:1529, rani-ki-vav:922, saint-sophia-cathedral-kyiv:527, sanganeb-marine-national-park:262, sarazm:1141, seville-alcazar:383, seville-cathedral-giralda:383, shirakawa-go:734, sighisoara-clock-tower:902, tallinn-city-walls:822, temple-of-heaven:881, tierradentro:743, tiwai-island:1746, tiwanaku:567, tombs-of-the-kings-paphos:79, trinidad-historic-centre:460, trinidad-jesuit-mission:648, tsodilo-hills:1021, twyfelfontein:1255, umayyad-mosque-damascus:20, uxmal:791, valley-of-flowers:335, visegrad-bridge:1260, westminster-abbey:426, willemstad-historic-centre:819, wolong-panda-reserve:1213, wulingyuan:640, zabid-historic-mosque:611, zvartnots-cathedral-ruins:1011, old-city-baku:958.

Category corrections: byblos, anuradhapura, babylon, dougga, dholavira, fujian-tulou, polonnaruwa, osun-osogbo-sacred-grove, bikini-atoll, timgad, tipasa, pattadakal, palenque, nan-madol, tierradentro, timbuktu, twyfelfontein, tsodilo-hills, koutammakou, sulaiman-too-sacred-mountain.

Current shortlist: 3,000 rows, 2083 without a reference. Full ID-level screen completed for the prior snapshot, and all current rows structurally checked; per-place source, accessibility, comparative significance and further semantic checks remain incomplete. No scores assigned.

## December 15 source pass: park authorities and named heritage components

Added 46 directly checked park authority, heritage authority or geopark references and 54 explicitly reviewed named-property/component references from the pinned UNESCO inventory. The latter establish a reference to the containing property, not independent review of its component's accessibility or separate inscription. Corrected Pangong Tso to CHN|IND with a wetland inventory reference (territorial visit sides, not a sovereignty determination). Zhangye's reference is the Global Geopark programme, not the China Danxia World Heritage property. No ranking or shortlist membership changes in this pass.

Direct references added: badlands-national-park, bandelier-national-monument, black-canyon-of-the-gunnison, bryce-canyon-amphitheatre, canyon-de-chelly, channel-islands-national-park, devils-tower, dinosaur-national-monument, dry-tortugas-fort-jefferson, grand-teton-national-park, great-basin-national-park, great-sand-dunes-national-park, isle-royale-national-park, kenai-fjords, mount-rainier-national-park, pictured-rocks-national-lakeshore, saguaro-national-park, sleeping-bear-dunes, voyageurs-national-park, point-reyes-national-seashore, chaco-canyon-pueblo-bonito, gateway-arch, gettysburg-battlefield, pearl-harbor-uss-arizona-memorial, washington-monument, buck-island-reef-national-monument, the-wave-coyote-buttes, mcway-falls, bodie-ghost-town, apostle-islands-sea-caves, painted-hills-oregon, horseshoe-bend, auyuittuq-national-park, mount-thor, kluane-national-park, pacific-rim-national-park, torngat-mountains-national-park, emerald-lake-yoho, takakkaw-falls, abel-tasman-national-park, mount-aspiring-national-park, wharariki-beach, hadrian-s-wall-housesteads, caernarfon-castle, conwy-castle, danxia-zhangye.

Pinned UNESCO property references added (ID:property): albi-cathedral:1337, bath-roman-baths:428, carcassonne-cite:345, chittorgarh-fort:247, jaisalmer-fort:247, belur-chennakeshava-temple:1670, halebidu-hoysaleswara-temple:1670, jokhang-temple:707, kasuga-taisha:870, nara-todai-ji:870, kiyomizu-dera:688, koyasan:1142, kumano-kodo:1142, kumano-nachi-taisha:1142, libo-karst:1248, wulong-karst:1248, mahabalipuram-shore-temple:249, mount-emei:779, pingyao-ancient-city:812, sanchi-stupa:524, sanssouci-palace:532, skara-brae:514, ring-of-brodgar:514, palais-des-papes:228, paestum-temples:842, padua-scrovegni-chapel:1623, palermo-palatine-chapel:1487, ravenna-san-vitale-basilica:788, herculaneum:829, path-of-the-gods-amalfi:830, positano:830, manarola:826, vernazza:826, cirque-de-gavarnie:773, tianshan-tianchi:1414, siguniang-mountain:1213, turpan-jiaohe-ruins:1442, yuanyang-rice-terraces:1111, burano:394, venice-st-mark-s-basilica:394, grand-canal-venice:394, pantheon-rome:91, roman-forum:91, bruges-belfry:996, hue-imperial-city:678, khai-dinh-tomb:678, ancient-merv:886, shah-i-zinda:603, shahrisabz-ak-saray-palace:885, temple-of-the-tooth:450, canaima-lagoon:701, auyan-tepui:701, lake-nakuru:1060, lake-bogoria:1060.

Current shortlist: 3,000 rows, 1982 without a reference. Source completeness remains distinct from structural validity and independent verification. Existing catalogue markers and previous references were not all independently rechecked in this pass.

## December 15 source pass: African, Latin American and Caribbean protected areas

Added 45 sources from park authorities and conservation managers, using individual park pages when available and named official inventories otherwise. TANAPA's listed tariffs are historical; the page is cited for named park identity only. SINAC entries were corroborated via indexed official page excerpts where direct page extraction was unavailable. No claim about present-day operating hours, rates or access. No membership or ranking changes.

Added: abrolhos-marine-national-park, addo-elephant-national-park, akagera-national-park, braulio-carrillo-national-park, conguillio-national-park, lauca-national-park, patagonia-national-park-chacabuco, pumalin-douglas-tompkins-national-park, iona-national-park, kibale-national-park, kidepo-valley-national-park, queen-elizabeth-national-park, mgahinga-gorilla-national-park, murchison-falls-national-park, bangweulu-wetlands, bazaruto-archipelago, liuwa-plain-national-park, liwonde-national-park, zakouma-national-park, los-nevados-national-park, purace-national-park, tayrona-national-park, utria-national-park, quill-national-park-sint-eustatius, sint-eustatius-marine-park, gombe-stream-national-park, katavi-national-park, lake-manyara-national-park, mahale-mountains-national-park, nyerere-national-park, ruaha-national-park, tarangire-national-park, udzungwa-mountains-national-park, corcovado-national-park, manuel-antonio-national-park, palo-verde-national-park, santa-rosa-national-park, tortuguero-national-park, irazu-volcano, jau-national-park, tijuca-national-park, tsitsikamma-national-park, oulanka-national-park, riisitunturi, pallas-yllastunturi.

Current shortlist: 3,000 rows, 1937 without a reference. Full independent source review remains incomplete.

## December 15 source pass: volcanic inventory and UNESCO descriptions

Added 51 references: 31 named entries in the Smithsonian Global Volcanism Program Holocene Volcano List, 5 specific official pages and 15 matches to named properties or components in the pinned UNESCO metadata descriptions. The GVP inventory is cited for geographic identity, not current activity or access. Lanín is transboundary Argentina/Chile (ARG|CHL). Updated three earlier links to more specific or canonical URLs. No membership or ranking changes.

Added: acatenango-volcano, arenal-volcano, askja, bali-mount-batur, baru-volcano, erta-ale-volcano, fuego-volcano, lanin-volcano, masaya-volcano, mauna-loa, mayon-volcano, misti-volcano, momotombo-volcano, mount-cameroon, mount-ijen, mount-karthala, mount-nyiragongo, mount-popa, mount-rinjani, mount-taranaki, mount-yasur, mutnovsky-volcano, ometepe-concepcion-volcano, osorno-volcano, pacaya-volcano, poas-volcano, villarrica-volcano, tolbachik-volcano, telica-volcano, santa-ana-volcano, la-soufriere-volcano, kelimutu-crater-lakes, mount-pinatubo-crater, sakurajima-volcano, chachani-volcano, edinburgh-castle, battir-terraces, dome-of-the-rock, geirangerfjord, hoi-an-ancient-town, khinalig-mountain-village, lamu-old-town, m-zab-valley, mount-pelee, n-royfjord, nesvizh-palace, newgrange, qadisha-valley, strasbourg-cathedral, tara-river-canyon, tiya-stelae.

Current shortlist: 3,000 rows, 1886 without a reference. Full independent source review remains incomplete.

## December 15 source pass: Antarctic, New Zealand, Iceland and Britain

Added 45 identity references from the Antarctic Treaty Secretariat site guidance and visitation register, British Antarctic Survey, US National Science Foundation, NZ Department of Conservation, Visit Iceland, VisitScotland, Historic Royal Palaces, National Trust and Historic Environment Scotland. Where a named inventory identifies several places, the source is shared; no implication of current access, wildlife sightings or editorial rank. The Antarctic visitation register was corroborated by indexed official excerpts where direct extraction failed. No membership or ranking changes.

Added: hampton-court-palace, kynance-cove, white-cliffs-of-dover, callanish-stones, stirling-castle, old-man-of-storr, neist-point, quiraing, brown-bluff, cuverville-island, danco-island, neko-harbour, elephant-island-point-wild, port-lockroy, lemaire-channel, paradise-bay, paulet-island, petermann-island, half-moon-island-antarctica, deception-island, snow-hill-island-emperor-penguins, mcmurdo-dry-valleys, ross-ice-shelf, south-pole, south-shetland-islands, routeburn-track, hooker-valley, moeraki-boulders, tasman-glacier, fox-glacier, franz-josef-glacier, cape-reinga, cathedral-cove, poor-knights-islands-marine-reserve, lake-matheson, nugget-point, dettifoss, godafoss, asbyrgi-canyon, studlagil-canyon, seljalandsfoss, reynisfjara-beach, landmannalaugar, kerlingarfjoll, thorsmork.

Current shortlist: 3,000 rows, 1841 without a reference. Full independent source review remains incomplete.

## December 15 Missing World Icons audit: owner-requested correction

Screened the full 10,467-ID nomination pool and 3,000-row shortlist for the owner-supplied missing icons and additional targeted world-icon names (not an exhaustive quality assessment of each nomination). All 20 incoming selections have direct authoritative sources: national park authorities, official tourism/heritage bodies, museums, government or UNESCO. Retain the five-factor rubric and weights; no scores, visitor-count claims, country quotas or runtime edits. Compare visitor experience, significance, uniqueness and iconic value jointly before replacing a nomination. Distinguish built attractions from natural features, and keep both only where the actual experiences differ. Tentative UNESCO entries are not inscriptions. The Lake District and Val d'Orcia are cultural landscapes on the World Heritage List; their staging categories describe the visit experience, not UNESCO's classification. Mount Kailash means the mountain/pilgrimage landscape, not summit access. Great Rann means the Indian White Rann visitor area near Dhordo, not the entire transboundary salt marsh. 

| Removed shortlist ID | Selected ID | Editorial rationale |
|---|---|---|
| blue-lagoon-port-antonio | blue-lagoon | Distinctive geothermal bathing and volcanic setting versus a less globally defining lagoon. |
| grand-etang-crater-lake | crater-lake | Exceptional caldera and deepest US lake versus a smaller crater lake. |
| lucayan-national-park-gold-rock-beach | haleakala-national-park | Distinctive volcanic summit landscape and Hawaiian ecology versus a conventional beach visit. |
| seven-mile-beach-grand-cayman | copacabana-beach | Globally recognizable urban beach and promenade versus a conventional resort coastline. |
| colombier-beach | ipanema-beach | Distinct coastal setting and internationally influential cultural associations versus a local beach. |
| gjipe-beach | bondi-beach | Internationally iconic surf and lifesaving culture versus a less distinctive coastal experience. |
| st-george-s-st-peter-s-church | peterhof-grand-palace | Exceptional imperial architectural and fountain ensemble versus a smaller historic church. |
| antigua-la-merced-church | church-of-the-savior-on-spilled-blood | Highly distinctive architecture and independent visit; La Merced remains within selected Antigua Guatemala's broader experience. |
| arikok-national-park | mount-kailash | Exceptional sacred mountain and pilgrimage landscape; retain Natural Pool Conchi as Arikok's signature selected visit. |
| half-moon-bay-antigua | three-gorges-yangtze | Major river-gorge landscape versus a conventional coastal bay. |
| tugboat-beach-curacao | three-gorges-dam | World-scale engineering experience versus a local shore-diving site. |
| ngapali-beach | great-rann-of-kutch | Seasonal salt-desert landscape near Dhordo versus a more conventional beach; Indian visitor scope only. |
| blue-hole-park-bermuda | mysore-palace | Exceptional palace architecture versus a smaller local natural swimming area. |
| antigua-santa-catalina-arch | unesco-2 | Major independent historic district; the removed arch is within selected Antigua Guatemala. |
| el-tunco-beach | zocalo-mexico-city | National civic and historical centre versus a less globally distinctive surf beach. |
| bonaire-1000-steps-reef | templo-mayor | Distinct archaeological site of Tenochtitlan versus one of several comparable reef sites. |
| grand-anse-beach-grenada | basilica-of-our-lady-of-guadalupe | International pilgrimage and sacred architecture versus conventional resort beach. |
| sugar-beach-saint-lucia | unesco-422 | Distinct cultural landscape and conservation significance; retain the adjacent Pitons experience. |
| bonaire-klein-bonaire-reef | unesco-1026 | Iconic Renaissance cultural landscape versus another regional reef nomination. |
| levera-beach | unesco-59 | Distinct historic Hanseatic waterfront versus a less broadly distinctive beach; turtle nesting nomination remains in reserve. |

All 20 displaced rows remain in their original nomination pools, without deleting runtime attractions or visits. Exact staging duplicate IDs retired: `shanghai-bund` -> `bund-shanghai` (canonical), `great-rann-of-kutch-white-desert` -> `great-rann-of-kutch` (explicit White Rann scope). `haleakala-crater`, `bondi-icebergs`, both Quito churches, and `val-d-orcia-chapel-of-vitaleta` remain unselected narrower-scope nominations, not additional ranking slots; no automatic runtime merges. Copacabana and Ipanema are distinct beaches; Zócalo and Templo Mayor are distinct civic and archaeological experiences; the Yangtze gorges and dam are distinct natural and engineering experiences. UNESCO IDs reused for Quito, Lake District, Val d'Orcia and Bryggen. Full canonical reconciliation remains a publication gate.

Structural cross-check (JavaScript against all three complete TSV files): 3000 unique shortlist rows; 10474 unique pool IDs; zero shared IDs between pools, zero shortlist/pool row differences and zero shortlist normalized label collisions; 937 URLs, 242 catalogue references, 1821 editorial-only markers. Python validator and CI must run on the new commit separately. This is a targeted omission pass, not completed per-place comparative evidence review of all 10k nominations. Keep draft and leave scores blank.

## December 15 concrete photo-place audit (owner clarification)

15 shortlist swaps, including six corrections to the previous Missing World Icons additions; White Rann scope explicitly bounded to Dhordo. The broad former selections remain in their original pools, including canonical/UNESCO parent IDs. New selected rows have specific official identity sources; no claims about access, photography permission, coordinates or final scores. Existing bounded beaches, landmarks, mountains and the Bryggen wharf remain eligible. The Gobi and Atacama umbrella slots are removed because concrete representatives are already selected; the two freed slots go to distinct sourced spots, without country quotas.

| Removed ID | Selected ID | Rationale |
|---|---|---|
| crater-lake | crater-lake-watchman-overlook | Named overlook of Wizard Island and the caldera, not the whole park. |
| haleakala-national-park | haleakala-crater | Crater panorama from a named overlook, not the summit-to-coast park. |
| unesco-2 | quito-la-compania-de-jesus | Specific Baroque church rather than the whole historic city. |
| unesco-422 | friars-crag-derwentwater | Named lake-and-mountain viewpoint rather than a region. |
| unesco-1026 | val-d-orcia-chapel-of-vitaleta | Specific iconic chapel and cypress composition, not the whole Tuscan landscape. |
| three-gorges-yangtze | baidicheng-white-emperor-city | Specific heritage complex at the gorge; retain the distinct dam. |
| arches | arches-delicate-arch | Iconic freestanding arch rather than a national park. |
| canyonlands-national-park | canyonlands-mesa-arch | Named arch framing the canyon. |
| grand-teton-national-park | schwabacher-landing | Specific riverbank and mountain reflection spot. |
| death-valley | death-valley-badwater-basin | Named salt-flat destination rather than the whole valley. |
| antigua-guatemala | antigua-santa-catalina-arch | Restore the distinctive arch rather than a city-wide entry. |
| old-quebec | chateau-frontenac | Specific iconic building rather than all of Old Québec. |
| thar | sam-sand-dunes-jaisalmer | Bounded dune destination; do not imply it represents visits to Pakistan. |
| gobi | zabriskie-point | Gobi's Flaming Cliffs and Khongoryn Els already selected; use freed slot for a distinct badlands viewpoint, not another Badwater view. |
| atacama | castlerigg-stone-circle | Atacama's Valle de la Luna and Salar already selected; use freed slot for a distinct prehistoric monument and mountain setting. |

Structural checks against the complete TSVs: 3000 unique shortlist IDs, 10477 unique pool IDs, no shared pool IDs, no row mismatches, no normalized shortlist name collisions. 942 URLs, 237 catalogue references, 1821 editorial markers. JavaScript checks only; Python workflow must validate the commit separately. Scope audit is a targeted first batch, not a complete 3,000-row semantic or source review. No runtime changes; keep draft.

## December 15 scope calibration: compact historic ensembles

Owner clarification: approximately 1 km² is an acceptable scale, not a hard limit; the target of the scope rule is vast regions covering hundreds of square kilometres, not compact historic towns. Restore `antigua-guatemala` (historic colonial ensemble, LANDMARK, existing UNESCO reference) in place of `antigua-santa-catalina-arch`. The arch remains in the nomination pool as a possible sub-place. Other previous substitutions remain unchanged pending individual scope review, including Old Québec and Quito. No runtime edits or new scores. Shortlist remains 3,000, pool 10,477; zero pool mismatches or normalized shortlist label collisions in JavaScript checks. Python CI required on the new commit.

## December 15 concrete-area audit: national parks and compact heritage

23 shortlist substitutions, 2 new nomination IDs. Verified named places in official NPS, Parks Canada, NZ DOC, UNESCO and Galápagos Conservancy sources, or reused existing canonical IDs. No claims about current access or final ranking. Preserve all displaced rows, including alternate views and broad canonical entities. Old Québec is a coherent UNESCO property of 135 hectares (1.35 km²); restore the ensemble, not just its hotel. Banff and Sagarmatha umbrella slots freed because selected concrete experiences already represent them. Other large parks require individual review; no country quotas. No runtime edits or score changes.

| Removed ID | Selected ID | Rationale |
|---|---|---|
| chateau-frontenac | old-quebec | UNESCO property is a coherent 135 ha historic ensemble; Château Frontenac remains a sub-place. |
| yellowstone | grand-prismatic-spring | Distinct thermal spring and elevated viewing experience. |
| yosemite | yosemite-tunnel-view | Signature valley panorama. |
| sequoia-national-park | sequoia-general-sherman-tree | Individual giant sequoia. |
| katmai-national-park | katmai-brooks-falls | Named waterfall and independent wildlife-viewing experience. |
| mesa-verde-national-park | mesa-verde-cliff-palace | Specific cliff dwelling complex. |
| acadia-national-park | acadia-cadillac-mountain | Named coastal summit. |
| big-bend-national-park | big-bend-santa-elena-canyon | US-side named overlook of the binational canyon; no visit implied on the Mexican side. |
| capitol-reef-national-park | capitol-reef-hickman-bridge | Named natural bridge. |
| joshua-tree-national-park | joshua-tree-hidden-valley | Compact rock-enclosed desert valley. |
| everglades | everglades-anhinga-trail | Bounded wildlife boardwalk. |
| unesco-151 | ruby-beach | Distinct beach with sea stacks. |
| glacier-national-park | glacier-grinnell-glacier | Individual glacier rather than entire park. |
| rocky-mountain-national-park | dream-lake-rocky-mountain | Specific alpine lake. |
| petrified-forest-national-park | petrified-forest-blue-mesa | Named badlands landform. |
| fiordland | fiordland-gertrude-saddle | Specific saddle distinct from the Milford Sound visit. |
| tongariro | tongariro-emerald-lakes | Compact volcanic lake group. |
| jasper | athabasca-falls | Waterfall distinct from Athabasca Glacier and Maligne Lake. |
| banff | old-faithful | Banff already represented by Lake Louise, Moraine and Peyto; add another globally distinct geothermal feature. |
| galapagos-santa-cruz | galapagos-bartolome-pinnacle-rock | Named rock and viewpoint, not whole archipelago. |
| denali-national-park | denali | Canonical mountain entity rather than national park. |
| sagarmatha | yosemite-falls | Everest, Kala Patthar and Khumbu already selected; use freed slot for a distinct waterfall, existing canonical ID. |
| saguaro-national-park | saguaro-signal-hill | Specific desert landscape and named visitor site. |

Structural JavaScript checks: 3000 unique shortlist IDs, 10479 unique pool IDs, no shared pool IDs, no row mismatches, no normalized shortlist name collisions. 951 URLs, 228 catalogue references, 1821 editorial markers. Python CI required. Targeted batch, not exhaustive scope review.

## December 15 concrete-area audit: wildlife, Asia and polar regions

19 shortlist substitutions, 10 newly nominated IDs and two reference upgrades to existing Mongolian landmarks. Sources inspected from park authorities, tourism offices, heritage institutions, CONAF and Antarctic Treaty Secretariat. Source checks establish identity and visitor experience, not present access, permissions, guaranteed sightings or superiority to every other candidate. Wildlife spots are geographically anchored visitor experiences: do not infer a visit from an arbitrary park entry or record the current location of a particular animal. Kazinga Channel is a coherent linear experience; Buhoma is a named trekking sector and Kanyanchu a named departure hub, not exact sighting coordinates. These scopes and competing wildlife sectors need final visit-semantics and rank calibration. Keep compact historic towns and coherent natural features. All displaced nominations retained; no country quotas or runtime edits. Orkhon remains represented by selected monastery and waterfall entries, and two overly broad polar nominations are replaced by specific independently visitable sites. No final scores.

| Removed ID | Selected ID | Rationale |
|---|---|---|
| amboseli | amboseli-observation-hill | Named panoramic hill; not a claim that every elephant sighting takes place here. |
| etosha | okaukuejo-waterhole | Specific wildlife-viewing waterhole. |
| kruger | kruger-lake-panic-hide | Named photographic wildlife site with its own experience, not all of Kruger. |
| murchison-falls-national-park | murchison-falls | Individual signature waterfall. |
| kibale-national-park | kanyanchu-primate-walk | Named visitor hub and guided primate encounter, not general park entry. |
| bwindi | bwindi-buhoma-gorilla-trekking | Named trekking sector; other sectors remain valid separate future nominations, not automatically visited. |
| queen-elizabeth-national-park | kazinga-channel | One coherent linear wildlife-viewing waterway rather than entire park; future visit boundaries require reconciliation. |
| kakum-national-park | kakum-national-park-canopy-walk | Specific suspended walkway, not the forest reserve. |
| hunza-valley | baltit-fort | Historic fort above Karimabad, specific visit. |
| nubra-valley | nubra-valley-hunder-dunes | Named visitor dune area rather than entire valley. |
| gorkhi-terelj-national-park | gorkhi-terelj-turtle-rock | Specific granite formation. |
| koli-national-park | ukko-koli | Named summit panorama. |
| thingvellir-national-park | thingvellir-almannagja | Named fissure walk, distinct from Silfra diving. |
| deception-island | deception-island-whalers-bay | Bounded volcanic shore and historic whaling remains; not whole island. |
| south-shetland-islands | hannah-point | Named peninsula and wildlife site; other islands already represented. |
| salar-de-atacama | laguna-chaxa | Named lagoon in salt flat; precise visitor site. |
| orkhon-valley | galapagos-fernandina-punta-espinoza | Orkhon already represented by Erdene Zuu, Tövkhön and waterfall; freed slot goes to distinct volcanic coastal wildlife site. |
| ross-ice-shelf | deception-island-baily-head | Specific wildlife site, distinct from Whalers Bay; the enormous Ross Ice Shelf remains a research nomination. |
| northeast-greenland-national-park | galapagos-santa-cruz-tortuga-bay | Extremely broad Greenland park slot replaced by a named coastal visitor site; no geographical quota. |

Structural JavaScript checks: 3000 unique shortlist IDs, 10489 unique pool IDs, no shared pool IDs, no row mismatches, no normalized shortlist name collisions. 964 URLs, 224 catalogue references, 1812 editorial markers. Python CI required. Other broad areas (including Serengeti, Chobe, McMurdo Dry Valleys and numerous UNESCO ensembles) still require individually justified comparisons; this is not an exhaustive audit.

## Owner-requested museum omissions, scope overlaps and category audit

Peterhof, Church of the Savior on Spilled Blood, Mount Kailash and Crater Lake Watchman Overlook were already selected. Three missing icons added (David at Galleria dell’Accademia, Catherine Palace and Museum Island). Museum Island is a compact ensemble; Pergamonmuseum and Ishtar Gate remain potential sub-places. The museum’s partial reopening is scheduled for June 4, 2027, and its south wing with the Ishtar Gate is expected in 2037; dates may change (https://www.smb.museum/en/museums-institutions/pergamonmuseum/about-us/profile/). No access promise. 

All eleven reported overlap groups were assessed (including the two pairs in the final bullet). Shared UNESCO links indicate relationships, not automatic duplicates. Keep distinct caves and independently visitable monuments; narrow Kutná Hora to the historic centre and St Barbara, excluding Sedlec which has its own slot. UNESCO 1145 and Tamgaly refer to the same site; keep specific ID and both spellings. Fo Guang Shan museum and monastery remain distinct potential sub-places within one ranked ensemble. Malapascua dive sources report a shift of thresher sightings from Monad to Kimud Shoal; retain Monad separately in the pool and do not transfer visits. Source checks establish identity or documented observations, not guaranteed sightings. All displaced nominations remain in their pools. 

| Removed ID | Selected ID | Rationale |
|---|---|---|
| unesco-486 | galleria-dell-accademia-david | World-class museum omission; remove vast Wet Tropics umbrella. |
| unesco-262 | catherine-palace | Independent imperial palace; retain Sanganeb atoll, not combined marine property. |
| unesco-1145 | museum-island-pergamon-museum | Retain Tamgaly/Tanbaly as one named site; add compact museum ensemble. |
| daintree-rainforest | mossman-gorge | Named rainforest experience instead of vast Daintree. |
| unesco-725 | monreale-cathedral | Retain three independent caves; add distinct cathedral and mosaics. |
| unesco-180 | haiti-sans-souci-palace | Distinct palace ruins, separate from Citadelle. |
| unesco-659 | knowth-passage-tomb | Independent megalithic monument; retain Newgrange. |
| unesco-276 | cefalu-cathedral | Retain Malwiya and remove broad archaeological city; add independent cathedral. |
| unesco-1487 | mount-kosciuszko | Remove dispersed serial property; retain named monuments and restore canonical mountain. |
| foguangshan-monastery | galapagos-kicker-rock | One Fo Guang Shan ranking slot; add distinct offshore rock formation. |
| malapascua-island | galapagos-espanola-punta-suarez | Avoid general island and dive overlap; add specific wildlife trail. |
| malapascua-monad-shoal-thresher-sharks | malapascua-kimud-shoal | Thresher shark observations shifted principally from Monad to Kimud; preserve Monad as a separate nomination, not an alias or visit transfer. |

Corrected the 16 reported LANDMARK categories: wat-pho, wat-rong-khun, swayambhunath, bukhara-poi-kalyan, ben-youssef-madrasa, chefchaouen-medina, casbah-of-algiers, hampi, jerash, intramuros-manila, old-san-juan, alexandria-bibliotheca, national-gallery-singapore, sultan-abdul-samad-building, shibam-hadramawt, djemila. Additionally corrected the three caves to CAVE, and Sanganeb to NATURAL_SITE with atoll scope. Panmunjom JSA now KOR|PRK, as it spans the military demarcation line; a visit on one side must not imply visits to both countries. Source references updated for selected named sites. No runtime edits or new scores. Structural JavaScript checks: 3000 unique shortlist IDs, 10493 unique pool IDs, no shared pool IDs, no row mismatches, no normalized shortlist name collisions. 974 URLs, 225 catalogue references, 1801 editorial markers. Python CI required. Targeted review, not exhaustive.

## December 15 capacity expansion and first growth audit

The owner removed the 3,000 limit and approved design capacity up to 5,000. The former 3,000 counts in historical audit sections are snapshots, not current requirements. Five scope corrections and eight additional distinct attractions; 1 new nomination IDs. Three existing reference upgrades. No filler, score calibration or runtime changes. Quito's official UNESCO property is 70.43 ha (0.7043 km²), so restore the coherent historic centre rather than a single church. Maligne Canyon is currently closed for rehabilitation; the source is for identity and no access promise is made. Huayna Picchu is a separate summit experience, not automatically visited with Machu Picchu. Named Rapa Nui and Hampi components are independent experiences, not entire serial properties. Kīlauea and Oia reuse existing canonical IDs. References for canonical additions: https://www.nps.gov/thingstodo/hike-crater-rim-trail.htm ; https://www.visitgreece.gr/en/routes/santorini-sunset-overlooking-the-caldera ; https://www.peru.travel/experiences/experiencing-the-view-from-huayna-picchu .

| Removed ID (if any) | Selected ID | Rationale |
|---|---|---|
| santorini | santorini-oia | Compact sunset village; island remains a parent nomination. |
| hawaii-volcanoes-national-park | kilauea | Distinct volcanic feature; summit caldera is the representative visit. |
| easter-island-moai | rapa-nui-ahu-tongariki | Named platform of 15 moai, not an island-wide collection. |
| hampi | hampi-vittala-temple-stone-chariot | Named temple ensemble rather than expansive archaeological landscape. |
| quito-la-compania-de-jesus | unesco-2 | Restore coherent historic centre, UNESCO property 70.43 ha; the church remains a potential sub-place. |
| New selection | rapa-nui-rano-raraku | Distinct quarry and carving history, not another viewpoint of Tongariki. |
| New selection | hampi-virupaksha-temple | Independent living temple complex. |
| New selection | hampi-lotus-mahal | Distinct architectural ensemble. |
| New selection | huayna-picchu | Independent summit hike and panorama; does not follow automatically from a Machu Picchu visit. |
| New selection | maligne-canyon | Named limestone gorge distinct from Maligne Lake; current closure is not an identity change. |
| New selection | church-of-peace-jawor | Separate timber church, distinct from Świdnica. |
| New selection | el-capitan | Distinct monumental rock face, not a second general valley panorama. |
| New selection | half-dome | Distinct granite summit; summit ascent not automatically earned from viewing. |

Structural JavaScript checks: 3008 unique shortlist IDs, 10494 unique pool IDs, no shared pool IDs, no row mismatches, no normalized shortlist name collisions. 984 URLs, 226 catalogue references, 1798 editorial markers. Python CI required. Source presence is not independent full verification.

## December 15 growth audit: signature landscapes and bounded heritage

Seven scope substitutions and seven additional selections; 2 new nomination IDs. Named identity references checked against the park authority, national tourism bodies, Chinese Academy of Sciences, UNESCO and local reporting. All displaced nominations remain in the pool. Chobe Riverfront is a named linear wildlife sector (final visitor boundaries need calibration), not an arbitrary GPS point. No score, rank, quota or current access claim. Keep compact Casco Viejo and distinct archaeological Panamá Viejo; update both to the current UNESCO serial property's component map (1582). Correct Casco Viejo from NATURAL_SITE to LANDMARK. Banaue Viewpoint is explicitly distinguished from the UNESCO-inscribed Batad and Bangaan clusters, which have independent village/terrace experiences. Deadvlei and Big Daddy have distinct ground-level and dune-ascent experiences, not automatic shared visits. Zeila is near Henties Bay, not a claim that the wreck lies inside Skeleton Coast National Park. Comparative quality still requires rubric calibration; no obligation to reach 5,000.

| Removed ID (if any) | Selected ID | Rationale |
|---|---|---|
| torres-del-paine | torres-del-paine-base-torres | Named classic tower panorama; no implication of summiting the towers. |
| bora-bora | bora-bora-mount-otemanu | Individual mountain subject, not a whole-island visit or summit claim. |
| triglav | mount-triglav | Named mountain, not a whole national park. |
| wulingyuan | zhangjiajie-yuanjiajie-pillars | Named plateau and pillar panorama instead of the large UNESCO scenic area. |
| skeleton-coast | zeila-shipwreck | Specific wreck on the Namibian coast south of Henties Bay; do not identify it with the national park. |
| chobe | chobe-riverfront | Named wildlife viewing sector, distinct from Savuti; final visitor boundaries still require calibration. |
| sossusvlei | deadvlei | Specific clay pan with dead camelthorn trees; preserve Sossusvlei canonical parent in pool. |
| New selection | grey-glacier | Distinct glacial subject and visitor experience. |
| New selection | bora-bora-matira-beach | Coherent lagoon beach visit, distinct from mountain. |
| New selection | big-daddy-dune | Independent dune ridge and ascent experience; Deadvlei does not automatically count. |
| New selection | jiuzhaigou-five-flower-lake | Distinct multicoloured lake. |
| New selection | jiuzhaigou-nuorilang-waterfall | Independent waterfall, not a second view of the lake. |
| New selection | sonargaon-panam-city | Compact historic merchant street. |
| New selection | bangaan-rice-terraces | Distinct village and inscribed terrace cluster; not a second name for Batad. |

Structural JavaScript checks: 3015 unique shortlist IDs, 10496 unique pool IDs, no shared pool IDs, no row mismatches, no normalized shortlist name collisions. 1001 URLs, 221 catalogue references, 1793 editorial markers. Python CI required. Source presence is not independent full verification.

## December 16 growth audit: bounded parks and islands

Screened park, island and desert entries by name/category; targeted decisions below (not a complete individual source review). Twelve scope substitutions, five additional selections, one redundant umbrella removal (La Digue, with Anse Source d'Argent already selected); net +4. 0 new nomination IDs. Displaced nominations remain in the pool. Identity references retrieved from official tourism and park authorities. Jim Jim Falls remains closed in 2026 per Parks Australia; nomination indicates intrinsic significance, not current access. Angels Landing requires a permit for the hike. Loh Liang is a named guided viewing area, not guaranteed dragon sightings. The Narrows and Paradise Meadows require final visit-boundary calibration. Padar narrowed to its signature panorama, Anse Source d'Argent and Padar gained source references. Corrected four categories (Padar, Remarkable Rocks, Scărișoara Ice Cave and El Ghriba Synagogue). No scores, runtime edits or forced expansion.

| Removed ID (if any) | Selected ID | Rationale |
|---|---|---|
| abel-tasman-national-park | split-apple-rock | Named split granite boulder. |
| cape-le-grand-national-park | esperance-cape-le-grand-lucky-bay | Named white-sand bay. |
| hallasan-national-park | jeju-hallasan | Named summit crater. |
| kakadu | ubirr-rock-art | Specific Aboriginal rock art galleries. |
| karijini-national-park | hamersley-gorge-spa-pool | Named gorge and pool, not whole park. |
| litchfield-national-park | magnetic-termite-mounds-litchfield | Named mound viewing site. |
| koh-phi-phi | koh-phi-phi-maya-bay | Coherent limestone-framed bay. |
| komodo | komodo-island-dragon-habitat | Named ranger-guided wildlife visitor area, not general island arrival or guaranteed sighting. |
| mount-rainier-national-park | mount-rainier-paradise | Specific alpine meadow and mountain-view experience. |
| quill-national-park-sint-eustatius | sint-eustatius-the-quill | Named volcano crater and rim; not general park entry. |
| talampaya-national-park | talampaya-canyon | Named canyon and defined excursion sector. |
| zion | zion-narrows | Named slot canyon experience; anchor visit to a verified trail segment, not arbitrary park entry. |
| New selection | angels-landing | Independent ridge hike and panorama; permit required for hike. |
| New selection | nourlangie-rock-art | Separate rock art site, not another name for Ubirr. |
| New selection | komodo-pink-beach | Distinct beach; competing pink-beach-komodo nomination retained outside shortlist. |
| New selection | florence-falls-litchfield | Independent waterfall and plunge pool. |
| New selection | kakadu-jim-jim-falls | Specific escarpment waterfall; official 2026 closure, not an access recommendation. |

Structural JavaScript checks: 3019 unique shortlist IDs, 10496 unique pool IDs, no shared pool IDs, no row mismatches, no normalized shortlist name collisions. 1016 URLs, 216 catalogue references, 1787 editorial markers. Python CI required. Source presence is not independent full verification.

## Owner-requested global omissions expansion (December 16)

Backlog: [#274](https://github.com/mkordas/tripventory/issues/274) tracks World Records, Engineering Icons, Civilization Origins, Global City Icons, Extreme Geography, UNESCO Components and Symmetry Audit. National parks will have a separate catalogue; this research focuses on concrete sights, not park coverage.

Added 30 provisional source-linked selections without displacing existing sights: `shibuya-crossing`, `svalbard-global-seed-vault`, `suez-canal-port-said`, `baikonur-cosmodrome`, `cholula-great-pyramid`, `meteor-crater-arizona`, `statue-of-unity`, `merdeka-118`, `catalhoyuk`, `villa-adriana`, `gunkanjima-hashima-island`, `shilin-stone-forest`, `hanging-temple-datong`, `shaolin-temple`, `huangguoshu-waterfall`, `pasargadae-tomb-of-cyrus`, `san-juan-de-gaztelugatxe`, `dom-luis-i-bridge`, `quebrada-de-humahuaca-hornocal`, `grutas-de-tolantongo`, `osaka-castle`, `bonneville-salt-flats`, `giverny-monet-gardens`, `paris-catacombs`, `centre-pompidou`, `lavaux-chexbres-photo-spot`, `qumran-archaeological-site`, `seven-mile-bridge`, `abraham-lake`, `mount-logan`. The North Pole is deferred until the territory model can represent international Arctic waters without a fictional ISO code. Suez is scoped to Port Said; Seed Vault to its exterior; Lavaux to the Chexbres photo spot; Hornocal to its viewpoint. Baikonur requires exact visitor-boundary/access review; Centre Pompidou is closed for renovation until planned reopening in 2030, not an assurance of current access. Qumran is in the West Bank (PSE); operator identity is not territorial sovereignty. Bonneville and Abraham Lake are named visitor experiences with access/safety review still required. Remaining owner suggestions are queued for source and scope verification in #274. Duplicate staging nominations are not automatically merged; one Meteor Crater selection only, alternate ID retained pending canonical review. Gateway of India category corrected.

3049 selected; 10508 pool IDs. JS structural checks (unique IDs, cross-file equality, row fields, shortlist normalized names/aliases, capacity) passed; Python CI required. Scores remain blank for new rows; no runtime changes or final ranking.

Second sourced batch: `meiji-shrine`, `tokyo-skytree`, `ryoan-ji-rock-garden`, `gateway-of-india`, `india-gate`, `jama-masjid-delhi`, `bukchon-hanok-village`, `n-seoul-tower`, `val-verzasca-ponte-dei-salti`, `hoh-rain-forest`, `wrangell-st-elias-root-glacier`. Hoh is scoped to the Hall of Mosses trail; Root Glacier is a concrete site rather than its enclosing national park. Gateway of India uses one selected ID; alternate nomination retained pending canonical reconciliation. 3060 selected, 10508 pool IDs; JS consistency checks passed. Python CI pending. No new scores.

## European and Asian omissions audit (December 16)

Promoted 19 existing nominations with retrieved source references: `stelvio-pass`, `sirmione-scaliger-castle`, `lakes-of-covadonga`, `cares-gorge`, `picos-de-europa-naranjo-de-bulnes`, `madrid-royal-palace`, `pico-mountain`, `oxford-radcliffe-camera`, `bodleian-library`, `rothenburg-plonlein`, `vikos-gorge`, `elafonissi-beach`, `dynjandi`, `flam-railway`, `volgograd-mamayev-kurgan`, `national-palace-museum-taipei`, `yushan`, `boracay-white-beach`, `besakih-temple`. Distinguish the three concrete Picos de Europa experiences; Oxford Old Library and Radcliffe Camera are distinct buildings with separate interior experiences, but flag potential overlap at final ranking. Flåm Railway is one coherent engineered visitor experience. Mamayev Kurgan is on UNESCO's tentative list, not inscribed. Yushan is Taiwan's highest peak, not a claim about Northeast Asia. No park entries added. Updated Lavaux and Ponte dei Salti references from retrieved tourism pages. 3079 selected, 10508 pool IDs; JS consistency checks passed. Python CI pending. No new scores or runtime changes.

## Americas, Africa, Oceania and remaining Asian icons (December 16)

Promoted 14 existing nominations with retrieved source references: `lake-tahoe-emerald-bay`, `griffith-observatory`, `rideau-canal-locks`, `gold-museum-bogota`, `monserrate-sanctuary-bogota`, `kirstenbosch-botanical-garden`, `rottnest-little-salmon-bay`, `port-arthur-historic-site`, `flinders-ranges-wilpena-pound`, `tahiti-teahupoo-surf-break`, `pico-de-orizaba`, `potosi-cerro-rico`, `katskhi-pillar`, `faisal-mosque`. Added the Serbian Orthodox Church in Coober Pedy as a concrete underground landmark, retaining the town-level nomination. Ottawa Locks represent one specific canal site. Cerro Rico is part of the City of Potosí UNESCO property and is in emergency conservation status; selection does not imply mine access. Teahupoʻo is a named surf break/observation experience, not a requirement to surf. No park entries added. 3094 selected, 10509 pool IDs; JS consistency checks passed. Python CI pending. No new scores or runtime changes.

## Owner omissions completion and initial world-record sweep (December 16)

18 net additions: `manpupuner-rock-formations`, `namtso-lake`, `key-monastery`, `badab-e-surt-terraces`, `oludeniz-blue-lagoon`, `parliament-hill-ottawa`, `sotano-de-las-golondrinas`, `yungas-death-road`, `bay-of-islands-hole-in-the-rock`, `rottnest-island-quokkas`, `lotte-world-tower`, `shenzhen-ping-an-finance-centre-observation-deck`, `huajiang-grand-canyon-bridge`, `makkah-clock-tower-museum`, `ain-dubai`, `bailong-elevator`, `canakkale-1915-bridge`, `ushiku-daibutsu`. Updated `tugela-falls`, `chimborazo`. Namtso scoped to the Tashi Peninsula visitor experience, supported by a specialist travel source; alternate Namtso and Key Monastery staging nominations retained pending canonical reconciliation. Thomson Bay is a documented quokka habitat, not a guaranteed sighting; do not touch/feed wildlife. Yungas Road is a specific historic road, not an endorsement of unsafe cycling (Canadian travel advisory). Cave of Swallows category corrected to CAVE. Hole in the Rock passage depends on sea conditions. Parliament Hill access is subject to ongoing renovation. The North Pole remains deferred (no invented territory code). No broad national parks promoted.

World Records first pass: checked major building/observation attractions, highest and longest-span bridges, elevators, statue and waterfall definitions, and highest points. Record evidence does not confer automatic eligibility. Huajiang Grand Canyon Bridge is a documented visitor landmark (Guizhou government); 1915 Çanakkale Bridge is the longest main span, not the longest bridge overall; Makkah Clock Tower has newly documented museum/deck records (https://spa.gov.sa/en/w2728477), access restrictions apply in Mecca; source identifies museum and not generic city. Bailong Elevator is a distinct engineered experience, not a second Zhangjiajie landscape slot. Angel Falls vs Tugela height depends on measurement methodology; no unqualified highest claim. Existing Sagrada Família record changed on 2026-02-20 (https://www.guinnessworldrecords.com/world-records/69127-tallest-cathedral-spire). This is only an initial record sweep, not exhaustive. 3112 selected; 10514 pool IDs; JS structural checks passed. Python CI required. Scores remain unassigned.

## Engineering Icons and World Records follow-up (December 16)

15 net additions: `forth-bridge`, `pontcysyllte-aqueduct`, `akashi-kaikyo-bridge`, `corinth-canal`, `oresund-bridge`, `great-belt-bridge`, `oosterschelde-storm-surge-barrier`, `thames-barrier`, `cern-science-gateway`, `paranal-observatory`, `very-large-array`, `jodrell-bank-observatory`, `darjeeling-himalayan-railway`, `nilgiri-mountain-railway`, `train-to-the-clouds-viaducto-la-polvorilla`. Three existing selections upgraded: `glacier-express-landwasser-viaduct`, `hoover-dam`, `jungfraujoch`. Primary references retrieved from UNESCO, government agencies, railway/bridge operators, CERN, ESO, NRAO and official tourism organizations. Checked the three staging files for matching IDs, names and aliases; runtime-wide canonical reconciliation remains pending. Scope: bridge crossing or named public viewpoint, aqueduct, canal visit, specific visitor centre or coherent railway ride; not a broad region. Øresund has both territorial codes. Jodrell, Paranal and VLA are public-facing observatory sites; CERN Science Gateway is not a claim of access to the collider itself. Darjeeling and Nilgiri are distinct components of the same UNESCO serial property, not independently inscribed. Nilgiri alternate staging ID remains pending reconciliation. Jungfraujoch refers to the built visitor complex, not the Jungfrau peak. Landwasser retained its ID but uses operator-neutral display name. No new parks or scores. 3127 selected; 10525 pool IDs; JS structural checks passed. Python CI required. Engineering sweep is partial, not exhaustive.

## Civilization Origins pilot (December 16)

Six existing nominations promoted (`karahantepe`, `lothal-archaeological-site`, `sechin`, `yoshinogari-historical-park`, `la-venta-olmec-park`, `sterkfontein-caves`), four new nominations (`hattusha`, `yin-xu`, `susa-archaeological-complex`, `poverty-point-earthworks`); one broad umbrella removed from shortlist (`cradle-of-humankind`, retained in pool). Net +9. Sterkfontein is a CAVE, visitor operation confirmed by Wits; no claim that visiting it covers all UNESCO fossil sites. La Venta Park Museum in Villahermosa exhibits relocated Olmec artifacts, distinct from the original Huimanguillo archaeological zone. Lothal archaeological site is distinct from the museum, whose closure notice requires checking. Susa selection is the archaeological complex, not the whole modern city or all serial components. Yoshinogari is a bounded 117-hectare archaeological park, not a national park. Official UNESCO, government, operator, university and heritage sources retrieved. Lascaux IV operator source confirms it is a replica; existing Chauvet and Altamira original-property entries retained pending explicit replica/visit-boundary decisions. Already selected Göbekli Tepe, Caral, Cahokia, Dholavira, Mohenjo-daro, Jericho, Çatalhöyük, Liangzhu, Chogha Zanbil, Atapuerca and Chavín not duplicated. Sanxingdui deferred pending direct official source and museum/site identity review. No ranking scores, no runtime changes. 3136 selected; 10529 pool; 1140 URL references, 216 catalogue references, 1780 editorial markers. JS structural checks passed; Python CI and runtime canonical reconciliation pending. Partial thematic sweep, not full comparative review.

## Geological singularities and extreme geography pilot (December 16)

Eight net additions: Fly Geyser, Wolfe Creek Crater, Hutt Lagoon, Pâclele Mari mud volcanoes, Svartifoss, Pūtangirua Pinnacles, Kaali main meteorite crater and Umi Jigoku. Two scope substitutions: Huanglong Travertine Pools for Huanglong Scenic Area; Giant's Causeway stones for the broad UNESCO coast property. Two new pool IDs; displaced nominations retained. Updated institutional sources for already selected Pinnacles Nambung, Pancake Rocks and Ol Doinyo Lengai; corrected the latter to VOLCANO and Svartifoss to WATERFALL. The Fly Geyser was induced by drilling and access is guided/seasonal, not pristine natural origin. Hutt Lagoon color varies. Pūtangirua has rockfall/landslide hazards; check current DOC guidance, use designated lookout rather than unsafe stream-bed access. Pâclele Mari is a specific mud-volcano field, not a magmatic volcano. Umi Jigoku is one named spring, not all seven Beppu sites; alternate umbrella nominations retained. Pinnacles Nambung duplicate not promoted. UNESCO property references identify containing properties, not independent inscriptions. Blood Falls deferred pending protected-area access/visit scope; no North Pole territory change. Reviewed official tourism, land managers, geopark, UNESCO and Smithsonian sources. 3144 selected; 10531 pool; 1151 URL references, 216 catalogue references, 1777 editorial markers. JS consistency checks passed; Python CI and runtime canonical reconciliation pending. Partial thematic sweep; no scores or broad national parks added.

## Global City Icons pilot (December 16)

Promoted 13 existing nominations: `artscience-museum`, `auckland-sky-tower`, `dubai-frame`, `flinders-street-station`, `zeitz-mocaa`, `azadi-tower`, `canton-tower`, `dongdaemun-design-plaza`, `kingdom-centre-sky-bridge`, `palacio-barolo`, `pike-place-market`, `tokyo-tower`, `supertree-grove`. Four new reserve and shortlist IDs: `berlin-tv-tower`, `hundertwasser-house-vienna`, `prague-dancing-house`, `metropol-parasol-seville`. Replaced broad Gardens by the Bay entry with Supertree Grove (LANDMARK, artificial structures), retaining the parent in its pool; separately selected Cloud Forest remains distinct. ArtScience Museum is a separate building and experience from Marina Bay Sands; the SkyPark nomination is not separately promoted. Bibliotheca Alexandrina standardized on existing `alexandria-bibliotheca` ID with official visitor source and former name retained as alias; not ancient library ruins. Duplicate Bibliotheca, Petronas, Space Needle, Gateway of India and Museum of the Future nominations remain outside shortlist. Hundertwasser House exterior is visitable; private apartments are not. Tokyo Tower and Skytree are distinct buildings, as are Pike Place Market and Space Needle. Official venue and municipal/national tourism pages retrieved for all 17 selections and library correction. No quotas, scores, runtime changes or automatic parent visit propagation. 3160 selected; 10535 pool; 1169 URL references, 215 catalogue references, 1776 editorial markers. JS consistency checks passed; Python CI and runtime canonical reconciliation pending. Partial city-icon sweep, not exhaustive.

## Generated thematic collections (owner-approved December 16)

One catalogue, one scoring model, many collection definitions. Preserve the existing primary category and add orthogonal controlled tags; no separate attraction IDs, per-collection scores, or visits. `collection-definitions.json` contains 30 proposed definitions, including thematic, global prefixes and a country example. The initial explicit tag pilot covers 69 selected IDs; the remaining rows are blank (classification pending). Pilot tags require editorial completeness review before release. Never infer a skyscraper from the word tower; distinguish freestanding observation towers and habitable buildings. Use PEAK (not a fictitious MOUNTAIN category); volcanoes are separate unless a future deliberate combined definition includes them. UNESCO status belongs in existing heritage metadata, not a proxy for quality. Top iconic is not tallest; objective record rankings require separate verified metrics.

Run `python3 docs/research/top-1000/generate_collections.py` for preview. Preview is not an authoritative collection and does not invent scores. Ranking uses existing Decimal weighted score descending, stable ID ascending for ties. Filters support category, tags-any/all, country intersection and explicit thematic OR. No geography bonus or quotas. A release candidate requires every selected row classified, sourced and scored; independent evidence, taxonomy and ranking review still required. Underfilled definitions stay incomplete (no published membership and no fake Top N). Edition outputs use explicit IDs and exclusive file creation; production storage must enforce immutable snapshots and preserve previously earned achievements. Runtime reconciliation, edition lifecycle, localized titles and UI are separate work. Existing visits count once per place across applicable collections. No scores or nominations changed by schema migration.

## Hierarchical tags (December 16)
`tag-parents.json` defines an explicit directed acyclic graph of is-a relations between controlled tags. Store the most specific applicable tags in the TSV; unrelated tags can coexist. Collection matching expands all ancestors transitively for both `tags_any` and `tags_all`, never descendants. Multiple paths do not duplicate a sight. Unknown nodes, duplicate parent edges and cycles are rejected. `temple` means places of worship across traditions (including churches, mosques and synagogues); `sacred-architecture` also includes mausolea and monasteries which are not automatically temples. `ancient-temple` inherits both `temple` and `archaeology`. Do not infer engineering significance from every bridge or skyscraper. Existing explicit ancestor tags were reduced without losing any effective membership; targeted sacred-place refinements are provisional editorial classifications, not a source audit. Top 10 Temples and Places of Worship and Top 10 Synagogues use the same score and distinct stable IDs. Underfilled collections remain incomplete; no synthetic members. Existing collection IDs, ranking, shortlist membership and release gates are unchanged.

## Cross-domain hierarchy and natural-feature pilot
Extend the DAG across architecture, defensive architecture, cultural sites, transport and water infrastructure, geological features, water bodies, ice and geothermal features. `engineering` remains an independent editorial distinction: not every bridge, dam or skyscraper is an exceptional engineering achievement. Dunes are not necessarily deserts; natural arches are not constructed bridges. The natural-wonders collection also accepts existing natural primary categories without treating the category as completed tag review. New definitions are provisional, with existing IDs and publication gates preserved. A narrowly screened natural-feature pilot adds explicit leaf tags without changing scores, sources, categories or membership. Candidate coverage is not a final ranking or verification of visit boundaries.

## Urban and cultural icon classification
Add urban public spaces, bounded historic quarters, designed landscapes, gardens, museum subtypes, opera houses, ancient theatres, observatories, memorials and shopping arcades to the DAG. Urban public places need not be cultural institutions; archaeological theatres are not inferred to be modern performing arts venues. Memorials are treated as places of remembrance, not entertainment; their inclusion does not imply gamification of suffering. Museums and their specific subtypes are classified by the subject of the visit, not by words in adjacent place names. Explicit pilot tags are editorial and not a source audit. Existing shortlist scope and scores remain unchanged; underfilled collections remain unpublished.

## Wildlife and extraordinary experience sites
Extend hierarchical tags with geographically anchored wildlife observation, safari, conservation facilities, underwater sites, wreck dives, and natural phenomenon sites. These are site classifications, never proof that a visitor encountered an animal, witnessed a phenomenon, or completed an activity. Keep sightings and activity completion separate from place visits in any future runtime model; no runtime changes here. Whale sharks inherit shark and marine wildlife, not whale watching; conservation centres do not imply wild encounters; coral reefs do not automatically imply a dive site. Broad park/region nominations and visit boundaries remain subject to the existing scope review. The pilot uses explicit editorial assignments and is not fresh individual source verification. Collection sizes are provisional; do not lower quality thresholds to fill an underfilled definition. No safety, access or seasonal guarantees are implied.

## Archaeology and ancient civilizations
Separate archaeological structure types from cultural/historical affiliations. A pyramid can independently carry an Egyptian, Maya or other civilization tag; the pyramid tag alone implies neither Egypt nor a tomb. Civilization tags describe documented historical sites, not present-day ethnic identity or territorial claims. Dolmens inherit both megalithic site and archaeological tomb. Fossils inherit geology, not archaeology. Replica experiences remain distinct from original archaeological sites; original-site access is not inferred. Pilot assignments use existing editorial nominations and are not new individual source verification. Collection sizes and eligibility are provisional pending evidence, canonical visit-boundary review and scores. No changes to shortlist membership or scores.

## Mountain and landscape icons
Use existing primary categories for waterfalls, peaks, caves and canyons; extend their existing collection filters with explicit secondary feature tags for cases whose primary category differs. This is a union, never a duplicate membership. Do not blanket-copy categories to tags or mark rows reviewed solely because they have a primary category. Add precise mountain, coastal, karst, volcanic, valley and cultural landscape branches. A caldera is not automatically a crater, an impact crater is not volcanic, and a summit visit does not imply climbing it. Coastal islands/archipelagos and broad landscapes retain the existing visit-scope review gate. Natural viewpoints must be a named visitor subject, not merely any scenic place. Existing category anomalies (e.g. tidal rapids categorized as waterfalls) are retained for a separate editorial category audit, not silently corrected. No new scores or shortlist members. Pilot classifications are not fresh source verification.

## Engineering, transport and modern icons
Add rail infrastructure, stations, mountain railways, cableways, maritime infrastructure, industrial heritage, spaceflight, scientific facilities, modern architecture, stadiums, historic towers and other precise visitor subjects. Exceptional engineering remains an independent editorial distinction. A summit reached by a cableway does not automatically represent a cableway visit; a funicular uses rails; surface saltworks are not underground salt mines; a space museum does not imply launch-site access; a shore wreck is not a dive site. Tags describe the selected visitor subject and do not establish current access, completed activities or historical source verification. Collection sizes are provisional and underfilled collections remain unpublished. No new scores or shortlist members.

## Ecosystems and conservation designation
Fill the genuine gaps in the existing tag vocabulary with forests, wetlands, oases, notable trees, grassland, atolls, desert landscapes, coastal blowholes, trails and protected-area designations. Do not equate national-park or marine-protected-area status with wildlife encounters, diving or a bounded attraction. Protected-area is orthogonal to natural-wonder. Broad nominations remain provisional pending canonical visit-scope review. The classification is based on existing editorial rows, not independent source verification; no score, source or shortlist membership changes. Leave uncertain rows blank. Collection definitions remain unchanged until the coverage audit is reviewed.

## Collection coverage audit
Run `python3 docs/research/top-1000/audit_collections.py` to produce a read-only JSON report of all collection definitions, inherited tag coverage, unclassified rows, unused tags, redundant explicit ancestors and known matches outside the shortlist. Pool matches are only known matches, not a proof of absence: unclassified nominations may still qualify. A numerical gap is not a reason to admit low-quality or over-broad places. The world Top 5000 definition is capacity-only, excluded from thematic gap totals. Do not equate sufficient candidate count with publication readiness or source verification.

## First full-pool classification sweep (December 16)

Classified 3262 previously untagged nominations outside the shortlist and 5 existing shortlist nominations. 4113 outside nominations remain unclassified. Used conservative explicit visitor-subject wording (e.g. named waterfalls, beaches, lakes, national parks, markets and religious structures) with category/context exclusions, plus targeted identity-based assignments for transport, ancient civilizations and wildlife. These are **provisional type assignments from existing editorial names**, not individual source checks or a comparative quality review. No new nominations, sources, scores, collection definitions or shortlist memberships. Do not treat broad park, island, protected-area or route nominations as approved visit boundaries. Ambiguous names were left unclassified rather than using a generic fallback. Multiple direct tags use the existing hierarchy to suppress redundant ancestors on edited rows.

Of 103 thematic shortlist deficits (excluding World Top 5000 capacity), 26 now have sufficient known outside candidates numerically; 77 remain insufficient even with the currently classified pool. Newly numerically covered themes: world-top-10-dams, world-top-10-canals, world-top-25-ancient-temples, world-top-10-salt-flats, world-top-10-hot-springs, world-top-25-art-museums, world-top-25-city-squares, world-top-25-gardens, world-top-10-botanical-gardens, world-top-20-memorials, world-top-20-markets, world-top-5-orangutan-sites, world-top-20-cetacean-sites, world-top-10-whale-shark-watching, world-top-10-ray-watching, world-top-10-turtle-sites, world-top-10-bioluminescence-sites, world-top-10-unusual-water-colour, world-top-20-ancient-greece, world-top-10-khmer, world-top-5-nubia, world-top-10-mountain-ridges, world-top-20-cliffs, world-top-10-lighthouses, world-top-10-scientific-facilities. Candidate counts include possible aliases, duplicate experiences and unresolved evidence or scope; they are not approvals. Shortlist expansion requires independent editorial comparison, canonical overlap checks and source evidence. All rankings remain unpublished. The separate source and scoring gates remain unchanged.

## Second full-pool classification sweep (December 16)

Classified 1825 previously blank nominations and refined 49 already classified nominations, including 2 changes on the existing shortlist. Added ten controlled types for bays, rivers, peninsulas, historic villages, city walls, stepwells, stupas, obelisks, historic cemeteries and polar geography. No new collection definitions. Used contextual name/category rules and explicit identity-based assignments; the full batch is provisional editorial classification, not new individual source verification. Avoid equating a protected area with a wildlife encounter or a reef with a dive, and retain ambiguous nominations blank. Broad natural/urban features still require visit-scope review. Existing overlapping IDs and potential synonyms are not resolved by assigning a tag. Do not treat tags as access, activity completion, or publication approval.

Total classified: 8245/10535; shortlist: 3160/3160. Remaining blank outside shortlist: 2290. Of 103 shortlist deficits excluding capacity-only World Top 5000, 58 have sufficient known pool matches and 45 still do not. Newly numerically covered themes: world-top-50-engineering, world-top-25-scenic-roads, world-top-20-statues, world-top-10-shinto-shrines, world-top-20-iconic-streets, world-top-10-urban-parks, world-top-20-history-museums, world-top-25-monuments, world-top-10-libraries, world-top-10-pinniped-sites, world-top-10-conservation-centres, world-top-10-wreck-dives, world-top-25-natural-phenomena, world-top-20-megalithic-sites, world-top-10-necropolises, world-top-10-pyramids, world-top-20-ancient-egypt, world-top-5-indus, world-top-5-achaemenid-persia, world-top-20-mountain-passes, world-top-10-glacial-valleys, world-top-10-plateaus, world-top-10-sea-stacks, world-top-20-karst, world-top-10-volcanic-craters, world-top-10-rice-terraces, world-top-20-rail-infrastructure, world-top-25-industrial-heritage, world-top-10-mines, world-top-25-modern-architecture, world-top-10-modernist-architecture, world-top-20-historic-towers. No new or removed nominations, changes to shortlist membership, source references or scoring. Structural validation is separate from semantic audit and evidence review. Rankings remain unpublished.

## Third full-pool classification sweep (December 16)

Classified 925 additional blank nominations and refined 40 existing assignments. Reviewed additional name-based candidates for historic residences, civic structures, rail stations, gardens, archaeology, religious monuments, islands, reefs and water features. Added ten precise controlled types; city walls now inherit defensive-wall, and hot springs inherit spring in addition to geothermal-feature. Distinguish pagodas from stupas, zoo/aquarium visits from wild sightings, sandbars from entire islands and marine passages from mountain passes. Great Wall sections are defensive walls rather than city walls; Wakhan Corridor is explicitly a broad geographic corridor awaiting visit-scope review. All previous shortlist memberships, scores and source fields remain unchanged. No new nominations or collection definitions.

Classified 9170/10535; shortlist 3160/3160. Unclassified outside shortlist 1365. 61 of 103 shortlist deficits have sufficient known pool matches, 42 still do not. Newly numerically covered themes: world-top-10-waterfronts, world-top-10-inca, world-top-10-rail-stations, world-top-10-historic-prisons. Counts are provisional; potential aliases and overlapping experiences remain, and all candidate promotions require separate editorial, source and scope verification. No rankings published. Structural checks do not certify tag meaning, visitor access or experience quality.

### Candidate review queue

Run `python3 docs/research/top-1000/audit_collections.py --review-queue` for the IDs, names, territory codes and existing source references of known outside matches for each underfilled non-capacity collection. References appear before editorial-only nominations, then stable ID order; this is a review queue, not a quality rank or promotion list. The report flags exact normalized display-name pairs with overlapping territories across the pool (not an exhaustive semantic duplicate audit). It preserves all existing raw eligibility counts, so duplicate pairs must be reviewed before interpreting them as distinct experiences. The default audit additionally reports classified pool size and unused effective tags across the entire pool. No automatic shortlist changes or deduplication.

## Fourth full-pool classification sweep (December 16)

Classified 1216 additional blank nominations and refined 10 existing assignments. Added 15 controlled types covering named heritage vessels, battlefields, heritage railways, caravanserais, traditional bathing experiences, reservoirs, meadows, estuaries, basins, lava fields/tubes, tidal phenomena, surf breaks, tea landscapes and viewing walkways. Restored the architectural/cultural library classification for Bibliotheca Alexandrina: the existing tag definition does not require the building itself to be ancient. Distinguished terrestrial mountain passes from marine passages, named sites from broad countries and islands, meteorite specimens from impact craters, and dive wrecks from land wrecks. All additions are provisional name/identity-based editorial annotations; no fresh evidence checks, automatic promotions, scoring or changes to sources or primary categories. Broad areas, uncertain names and duplicates require separate review. No new collection definitions.

Classified 10386/10535; shortlist 3160/3160. Unclassified outside shortlist 149. 67 of 103 shortlist deficits have sufficient known pool matches, 36 still do not. Newly numerically covered themes: world-top-10-observatories, world-top-10-libraries, world-top-10-dolphin-watching, world-top-10-wildlife-migrations, world-top-10-calderas, world-top-10-historic-ports. Counts are provisional and not proof of distinct, suitable or independently sourced visitor experiences.

## Final unresolved-name triage for this classification pass (December 16)

Classified 107 additional blank nominations, refined 21 existing assignments, and added seven precise tags. Kept 42 nominations blank intentionally, including 42 broad geography/umbrella IDs; see `unclassified-review.json` for the complete remaining queue at this commit. Country and large island nominations must not become eligible attractions merely to reach 100% tag coverage. Some already tagged broad areas also remain subject to scope review. Distinguish base camps from trails and summit visits, military tunnels from transport tunnels, dark-sky observation sites from atmospheric phenomena, and geoglyphs from rock art. Exact-name duplicate pairs (Bibliotheca Alexandrina and Churches of Chiloé) are retained for canonical reconciliation; do not promote both IDs into a single shortlist. No new nominations, changes in shortlist membership, primary categories, references, or scores. All classification remains provisional; no independent source review.

Total classified 10493/10535, shortlist 3160/3160. 67 of 103 shortlist deficits have enough known candidate IDs numerically, 36 remain underfilled even with the currently classified pool. The queue is a snapshot, not an admission or publication list; use audit_collections.py --review-queue for the live counts and candidate IDs.

## Targeted gap research and first evidence-backed expansion (December 16)

Added 198 specific thematic nominations to reserve; 44 carry references retrieved from heritage authorities, tourism authorities or operators, and 154 are explicitly editorial-only leads pending individual verification. Promoted 29 concrete, independently interesting references-backed sites into the provisional shortlist (not a ranked edition); no scores assigned. Heritage/tentative-list references establish identity and not current access, safety or independent World Heritage inscription. Iraqi archaeological sites remain reserve pending access/scope assessment. Route candidates and protected/broad properties remain reserve unless individually assessed. Rejected uncertain, redundant and overly broad suggestions. Selection is editorial, not quota-based; counts do not guarantee distinct experiences or suitability. Added 36 provisional same-experience groups to `same-experience-review.json` for conservative counting and canonical reconciliation; no runtime IDs merged or nomination rows deleted. Exact normalization checks on shortlist passed. Current nomination pool 10733, shortlist 3189. Raw thematic shortages 7, shortages after known same-experience grouping 8, shortages after restricting to nominations with references 144. References may still need independent verification. Remaining unclassified queue unchanged.

### Conservative experience coverage and source-backed follow-up

Added 7 referenced reserve nominations, supplied 15 missing references to existing nominations, and promoted 9 selectively reviewed referenced candidates. Bernina Railway is transboundary (CHE|ITA). Corrected specific classifications; a dark-sky site is not itself an atmospheric event, a museum inside a tower is not the entire clock tower, and a wreck in water is not a land wreck. The audit now separates raw IDs, provisional distinct experiences, distinct matches with any reference and distinct matches with direct HTTPS references. No grouping is an actual merge. Review queues mark candidates whose provisional experience is already selected. CI validates review groups and runs the audit. Current totals: 10740 pool, 3198 shortlist. No rankings published and no scoring before calibration. Independent scope, semantic duplicate and evidence verification remain required.

## December 16: direct evidence and scarce-category follow-up

Upgraded 26 existing editorial markers to named official or scientific references (20 selected rows). Added 5 source-linked flood-protection nominations to reserve only, without promoting them or asserting public access. Ramspol's operator explicitly restricts access to its site/building; Lake Borgne access is unverified. These remain engineering discovery candidates, not verified visitor experiences. Abisko Aurora Sky Station and Catatumbo lightning now carry the atmospheric phenomenon tag; sightings are conditional and Catatumbo still needs a bounded visitor-scope/access review. Makkah Clock Tower Museum now carries the clock-tower tag. Source-linked components of broader UNESCO properties are not individually inscribed merely by sharing a reference. Amsterdam canal belt scope remains subject to final concrete-place review. No score or shortlist membership changes.

Source upgrades: 27-charcos-de-damajagua, 9-11-memorial, a-ma-temple, aare-gorge, admont-abbey-library, agar-qim, aiguille-du-midi, ait-benhaddou, ajloun-castle, akaka-falls, aleppo-citadel, aletsch-glacier, al-ain-oasis, american-museum-of-natural-history, amman-citadel, amman-roman-theatre, amsterdam-canal-belt, anne-frank-house, apartheid-museum, abisko-aurora-sky-station, catatumbo-lightning-lake-maracaibo, maeslant-storm-surge-barrier, haringvliet-sluices, k-gari-maheno-shipwreck, zytglogge-bern, l-rdal-tunnel.

Reserve additions: hollandsche-ijssel-barrier, hartel-storm-surge-barrier, ramspol-storm-surge-barrier, boston-tidal-barrier, lake-borgne-surge-barrier.

Snapshot: 3198 selected, 10745 pool, 1756 selected editorial-only, 1226 selected HTTPS references. Full-file JavaScript checks: unique IDs, 12 fields, valid tags, exact selected/pool row equality and no shortlist name or known experience collisions. Python CI pending. No new runtime changes.

## December 16: evidence, duplicate review and calibration pilot

11 existing editorial markers gained direct references (10 on shortlist); 3 existing URLs refined. The pinned UNESCO English-title and territory index (1,273 properties) yielded no remaining exact title matches and two unique containment matches among editorial-only shortlist rows (Bulguksa, Chinguetti); component sources do not imply separate inscriptions. Corrected Ait Benhaddou and Chinguetti to LANDMARK. Dholavira and Dholavira Harappan Site refer to the same archaeology; retained dholavira and removed the redundant selected slot, preserving both pool IDs and recording a provisional same-experience group. Shared URLs alone are not duplicate proof. New reserve entries: teopanzolco-archaeological-site, sallatunturi-nature-observation-point, jasper-pyramid-island-dark-sky. Teopanzolco includes pre-Mexica occupation and later Mexica architecture; the tag describes that layer, not exclusive origin. Ethel wreck visibility varies with sand; Kennedy launch viewing is conditional; ATM cave forbids photography/recording and requires certified guides; Lærdal upgrades involve overnight closures. Pyramid Island is a dark-sky viewpoint, not proof of a distinct atmospheric phenomenon. No new shortlist promotions. See scoring-calibration-pilot.md for 36 unapproved comparison anchors; all TSV scoring fields remain unchanged.

Snapshot: 3197 selected, 10748 pool, 1746 editorial-only selected, 1235 direct HTTPS selected. Full JS structural and pilot checks passed; Python CI pending. No runtime edits.

## December 16: scarce collection discovery and reserve scoring anchors

Added 7 directly referenced nominations to reserve; upgraded 13 existing editorial markers (7 selected). New links were retrieved from national/regional tourism authorities, UNESCO, national parks or transport operators. Reused the existing Takeda Castle, Pico do Arieiro and Phu Chi Fa IDs rather than duplicating viewpoints; kept Nippur Ziggurat and its archaeological umbrella together for conservative experience counting. Nippur is a tentative-list property, not an inscribed World Heritage Site. Seikan is the actual railway passage, distinct from the memorial museum; no assumption of underground station access. Dimitrios is the shore wreck at Selinitsa. Atmospheric tags identify established viewing sites for variable natural phenomena, not guaranteed sightings. No nomination promoted or scored in TSVs. New reserve entries: unkai-terrace-tomamu, cleary-summit-aurora-viewpoint, fjellheisen-storsteinen-viewpoint, aiyoeweng-sea-of-mist-skywalk, nippur-ziggurat, dimitrios-shipwreck, seikan-railway-tunnel.

Distinct pool coverage 192/192; referenced 54/192; HTTPS 49/192. Count coverage is not quality or publication readiness. Remaining gaps: none at nomination-count level. Added 12 lower-range single-editor reserve comparators to scoring-calibration-pilot.md (48 total); not an independent review. Snapshot: 3197 selected, 10755 pool, 1739 selected editorial-only, 1242 selected HTTPS references. Full-file JS structural, known-group and pilot checks passed; Python CI pending. No runtime edits.

## December 16: owner-approved hundredth-resolution scoring

All five criteria now accept exactly 0.00–10.00 inclusive in 0.01 increments. Existing weights unchanged. Full weighted precision is four decimal places; exports and CLI preserve it. Display rounds to two decimals only. Tests cover endpoints, malformed input, partial scores, exact Decimal arithmetic and two totals separated by 0.0005. The 48 provisional calibration proposals were re-evaluated in the finer scale (not mechanically jittered), with 48 distinct weighted totals. No shortlist scores written, no forced unique totals and no published edition. All staging score fields remain blank. Independent calibration remains pending; high resolution is not statistical accuracy.

## December 16: evidence pass and score collision diagnostics

Upgraded 16 selected editorial-only nominations with named official source references: aksu-zhabagly-nature-reserve, akamas-blue-lagoon, avakas-gorge, athabasca-glacier, bathsheba-beach, bam-citadel, basilica-cistern, animal-flower-cave, avila-city-walls, antelope-canyon, arc-de-triomphe, bastei-bridge, atomium, arashiyama-bamboo-grove, azraq-wetland-reserve, anse-georgette. UNESCO sources identify the containing property (Bam and Western Tien-Shan), not a new independent inscription. Aksu-Zhabagly and Azraq remain scope-review candidates; Avakas Gorge is marked temporarily closed by Visit Cyprus; Antelope Canyon is managed by the Navajo Nation. Identity evidence is not a current access guarantee. No shortlist membership, classification or score edits. Selected editorial-only: 1739 -> 1723.

Added `python3 docs/research/top-1000/audit_scores.py` (optionally `--near 0.005`) to distinguish exact weighted ties, two-decimal display collisions, adjacent near-ties and Top N cutoff review. The default 0.0100 threshold is an editorial review signal, not a statistical confidence interval. Stable ID ordering is only a provisional deterministic fallback. No automatic score changes. In the 48-row provisional pilot, 48 distinct exact totals, 1 display collision groups, 2 adjacent pairs within 0.0100. All actual staging score fields remain blank. Dedicated research CI passed on previous scoring commit; full CI failed in unrelated job-selection tests. Full-file JS consistency checks passed; new Python tests pending CI.

Follow-up evidence pass: nine selected entries received official named references (ahsan-manzil, alcazar-de-colon, asa-wright-nature-centre, ayo-rock-formations, bamburgh-castle, aspendos-theatre, argyle-waterfall, balos-lagoon, aitutaki-lagoon). Corrected Argyle Waterfall to WATERFALL; tags and membership unchanged. Aitutaki's source covers a lagoon cruise as a named experience; final geographic scope remains under review. Selected editorial-only: 1723 -> 1714. Added a regression guard to validate non-finite/out-of-range score totals before sorting. Full-file pool equality checks passed; Python CI required for this commit.

## December 16: official regional source sweep (Peru, Canada, Ireland)

41 selected editorial-only entries upgraded via named official tourism or land-management pages, verified against retrieved indexed excerpts. Peru: 16; Canada: 10; Ireland: 15. No new IDs, no promotions, no scores, no runtime changes. Shared references for separate Cusco archaeological sites and the two Banff lakes support identity without implying common visit completion. Colca is a UNESCO Global Geopark, not a World Heritage inscription. Mount Robson and Berg Lake remain separate nominations pending final overlap review; mount refers to the peak, not the entire park. Paracas National Reserve, Ballestas Islands, Dingle Slea Head and Colca Canyon retain scope-review requirements; identity confirmation is not proof of bounded eligibility. Current access, weather, permissions and transport are not asserted. All links obtained from Peru Travel, Parks Canada, BC Parks, Discover Ireland or Heritage Ireland; individual dedicated pages preferred, official named inventories/itineraries accepted for identity when explicitly naming the site. No mass inference from approximate UNESCO names. Updated: maras-salt-mines, moray-terraces, pisac-ruins, ollantaytambo-fortress, sacsayhuaman, coricancha-cusco, kuelap-fortress, huacachina-oasis, ballestas-islands, paracas-national-reserve, sillustani, choquequirao, humantay-lake, vinicunca-rainbow-mountain, huaca-del-sol-y-de-la-luna, colca-canyon, lake-louise, moraine-lake, garibaldi-lake, joffre-lakes, berg-lake, wells-gray-helmcken-falls, maligne-lake, lake-o-hara, peyto-lake, mount-robson, downpatrick-head, dunquin-pier, gap-of-dunloe, dingle-slea-head, glendalough-monastic-site, diamond-hill-connemara, skellig-michael, dun-aonghasa, burren-poulnabrone-dolmen, blarney-castle, slieve-league-cliffs, cliffs-of-moher, mizen-head, inishmore-wormhole, kilmainham-gaol.

Shortlist 3197; pool 10755; editorial-only selected 1714 -> 1673; HTTPS 1308. Full-file JS consistency, tags, known experience groups, sorted IDs and normalized shortlist labels checked. Research Validation passed on previous commit; current CI pending.

## December 16: official institution and named-site evidence sweep

80 selected editorial-only entries upgraded using retrieved UNESCO property descriptions, national/local tourism authorities, official attraction operators, land managers and museum websites. NPL: 7; GBR: 17; JPN: 17; ITA: 11; FRA: 6; USA: 17; CAN: 5. The six Kathmandu Valley components share a property description but are individually named monument zones, not six separate inscriptions. Lumbini source names Maya Devi Temple. London tourism inventory names British Museum and Tate Modern; specific venue sources preferred elsewhere. Benesse Art Site Naoshima identifies an art destination, not a blanket island visit. Broad entries (including Loch Ness, Iya Valley, Columbia River Gorge, Na Pali Coast and Tateyama route) remain scope-review candidates; a source does not establish final shortlist eligibility. No access, photography, current operation, guaranteed wildlife or superiority claims. No new IDs, no membership, tag, or score changes. All links were retrieved as official pages or relevant indexed excerpts, not inferred URL slugs. Updated IDs: bhaktapur-durbar-square, boudhanath-stupa, kathmandu-durbar-square, pashupatinath-temple, patan-durbar-square, swayambhunath, lumbini-maya-devi-temple, british-museum, buckingham-palace, natural-history-museum-london, tate-modern, tower-bridge, st-paul-s-cathedral-london, dunnottar-castle, eilean-donan-castle, wells-cathedral, york-minster, windsor-castle, titanic-belfast, st-michael-s-mount, cambridge-king-s-college-chapel, seven-sisters-cliffs, snowdon-yr-wyddfa, loch-ness, hakone-open-air-museum, takachiho-gorge, tottori-sand-dunes, oirase-gorge, hakone-lake-ashi, ghibli-museum, matsumoto-castle, jigokudani-monkey-park, naoshima-art-island, tateyama-kurobe-alpine-route, aso-nakadake-crater, iya-valley, matsushima-bay, kusatsu-yubatake, hitachi-seaside-park, lake-kawaguchiko, chureito-pagoda, civita-di-bagnoregio, piazza-navona, frasassi-caves, piazza-del-campo, cascate-del-mulino-saturnia, galleria-vittorio-emanuele-ii, milan-cathedral, uffizi-gallery, naples-national-archaeological-museum, verona-arena, seceda, sainte-chapelle, chateau-de-chambord, chateau-de-chenonceau, musee-d-orsay, sacre-c-ur, palais-garnier, graceland, grand-central-terminal, metropolitan-museum-of-art, national-wwii-museum, smithsonian-national-museum-of-natural-history, us-capitol, valley-of-fire, diamond-head, waimea-canyon, watkins-glen-state-park, monument-valley, columbia-river-gorge, multnomah-falls, na-pali-coast, hanauma-bay, mono-lake-tufa, valley-of-the-gods, bay-of-fundy-burntcoat-head, hopewell-rocks, royal-tyrrell-museum, notre-dame-basilica-montreal, fortress-of-louisbourg.

Shortlist 3197; pool 10755; editorial-only 1673 -> 1593; HTTPS 1388. Full-file JS consistency, tags, known experience groups, sorted IDs and normalized shortlist labels checked. Previous Research Validation passed. PR currently has conflicts with updated main; research-only commit does not resolve unrelated conflicts.

## Coordinate reuse and proximity review (owner-approved, December 16)

One principal coordinate per attraction, independent of its familiar display name and editorial extent: physical centre/summit if unambiguous; existing representative point for a coherent complex or landscape; verified signature feature, visitor centre or viewpoint if no suitable existing canonical point is available. Prefer easier access for equally representative new points. Photography spots remain existing sub-places, not extra ranking slots or coordinate records. Retain existing catalogue coordinates even if editorially imperfect; correct genuine data errors in their authoritative source separately. An umbrella may use an existing component point only after explicit scope/territory review; the representative point does not imply that visiting the component completes the whole property, or that the two identities are interchangeable. Reuse first; acquire coordinates only when no suitable existing catalogue point can be resolved.

`audit_coordinates.py` reads the manifest-declared curated World Sets, UNESCO properties, components and existing reviewed curated/UNESCO links directly. No copies, network calls, fuzzy name matching or URL-to-property inference. A curated ID and its explicitly linked UNESCO property share a catalogue identity-review key but retain their respective existing coordinates and territory sets. Exact canonical slugs/UNESCO IDs resolve automatically; `coordinate-mappings.tsv` records explicit alternate IDs (target prefixes curated:, unesco:, component:), evidence and rationale; `new-coordinates.tsv` stores only genuinely missing points with HTTPS evidence. Redundant entries, conflicting identities and country mismatches are rejected. An official UNESCO property URL alone does not establish component identity. The initial 54 mappings use exact normalized official property titles and identical territory sets, not approximate matching; broad property scope still requires review. No runtime merge or visit change.

Run `python3 docs/research/top-1000/audit_coordinates.py` for missing IDs and spatial review queue. Unit-sphere spatial hash checks inclusive 100 m, 1 km and 5 km distances without longitude seam or pole blind spots. Identical catalogue identity is separately flagged even if distance is not useful. No auto-merge. All nearby selected pairs need explicit resolution before publication; selected/reserve pairs are advisory. Resolve duplicates by retaining one selected experience and recording the existing same-experience review group; distinct selected experiences use sorted ID pairs in `approved-proximity-pairs.tsv` with APPROVED_DISTINCT and rationale, not city-wide exemptions. Same identity cannot be approved as distinct. Stale approvals are flagged. The edition CLI invokes the coordinate readiness gate; normal research CI allows missing coordinates and pending reviews but checks file integrity. Existing catalogue changes trigger research CI. No automatic score or shortlist membership edits.

Initial baseline (independent JS cross-check, corrected to preserve source-specific coordinates): 862/10755 pool, 631/3197 shortlist coordinates, 21 selected pairs within 5 km, 6 selected/reserve pairs, 0 repeated selected catalogue identity groups. 20 clearly distinct selected pairs approved with individual rationales; 1 remain pending. No new coordinates copied or invented; 2566 selected IDs remain unresolved in these sources. Missing IDs may still exist in other datasets; establish explicit identity before acquiring new coordinates. Python CI pending on this correction.

Correction after first research CI: four existing curated/UNESCO links have different country sets (Colosseum, Western Wall, Glacier National Park, Everest). Preserve both sources rather than forcing identical countries or overwriting coordinates. Linked catalogue identity conflicts remain review signals regardless of distance; explicit distinct approvals cannot override a linked identity. Existing coordinates and runtime data untouched. The initial approval batch covers independently identifiable monuments, summits and complexes; ambiguous umbrella experiences remain pending.

## December 16: recognition-first shortlist and subattraction reconciliation

Restore 14 recognizable umbrella destinations and demote 19 signature components from the standalone shortlist (3197 -> 3192). Two parents (Quito and Old Québec) were already selected. All child IDs, names, references and tags remain in the original nomination pools; none are deleted. `subattraction-links.tsv` is the explicit research-stage parent/child registry, not a same-identity merge. Its child IDs are excluded from the standalone shortlist. Existing achievement definitions are referenced by parent/achievement slug, never copied. RELATED_ACHIEVEMENT preserves sector or feature specificity without claiming equivalence to a narrower/broader manual achievement. PENDING_COMPONENT_REVIEW marks a preserved child awaiting exact UNESCO component and canonical identity reconciliation: check existing components/achievements first, create a new localized runtime subattraction only if no equivalent exists. A shared UNESCO property is not evidence that the specific child already has a component record. No synthetic UNESCO attractions, no new coordinates, no automatic visit propagation or new awards. Existing independent experiences (Yosemite Falls, Grey Glacier, Angels Landing) remain selected; compare other borderline cases individually. Broad regions such as Patagonia remain ineligible. Scope choices are provisional editorial decisions, not a ranked edition.

The validation gate checks references, disjoint shortlist membership, territory containment and existing achievement keys. Publication must additionally resolve pending component links, retain source identity and localize any genuinely new manual achievements. The research PR does not edit the production catalogue. No claim of complete component-name verification: the local UNESCO component snapshot records IDs and points, not names.

## December 16: coordinate discovery engine, internal sources

The resolver now reads existing achievement points directly, using `achievement:parent/slug` references and the parent territory set. Blank achievement points are not invented. Reusing an achievement point never awards an achievement or changes the parent visit. Added 53 reviewed reference mappings (44 selected), using exact English name/alias and existing UNESCO source or named achievement records, including reviewed subattraction links. No latitude/longitude values copied. `discover_coordinates.py` indexes all checked-in localizations of curated names, UNESCO names and achievement titles, existing UNESCO Wikidata IDs and named component leads from art research. It generates an offline shortlist queue with exact names, source IDs, and ranked token overlap; every proposed match is a review lead, never an implicit identity merge. `--summary` gives counts; default JSON lists unresolved IDs and candidates, including external-search leads. CI runs the summary and regression tests. External Wikidata/OSM retrieval, full named UNESCO component snapshot, GeoNames attraction extract and HTML coordinate extraction remain follow-up work; no live network calls in CI. No coordinate or runtime catalogue changes. Publication continues to require spatial/identity review.

### External discovery (explicit offline/replayable stage)

`discover_external_coordinates.py` consumes only shortlist items with no internal candidate. It uses Wikidata wbsearchentities and batched wbgetentities, caches raw JSON, accepts Earth P625 points with valid ranges and preferred statement rank, reports P17/P298 and P31 evidence, and suppresses copied points for QIDs already linked to UNESCO. All candidates remain REVIEW_REQUIRED; no automatic ingestion, runtime network traffic or CI calls. Country codes may be missing or differ from Tripventory territories and require review. Run manually with a real identifying user agent, e.g. `python3 docs/research/top-1000/discover_external_coordinates.py --cache /tmp/tripventory-coordinate-cache --output /tmp/wikidata-review.json --user-agent 'Tripventory coordinate research (contact: YOUR_CONTACT)' --limit 25 --offset 0`. Use `--offline` to replay cached responses. Use the existing sparse new-coordinate file only for genuinely new, individually reviewed points; prefer existing reference mappings. Do not send bulk queries to the public Nominatim instance; use offline OSM extracts or a suitable self-hosted endpoint. API guide: https://www.mediawiki.org/wiki/Extension:Wikibase/API ; OSM policy: https://operations.osmfoundation.org/policies/nominatim/ . Live Wikidata acquisition and remaining sources have not been executed in this commit.

### December 16: reviewed UNESCO property and named-component recovery

Reviewed 284 unresolved selected nominations carrying a UNESCO property source. Accepted 105 additional selected coordinate references (85 property, 19 named component, 1 curated); all reuse existing pinned coordinates. Property mappings use a recognizable coherent property/representative scope and matching territories; shared source URLs alone do not qualify. Specific monuments in serial properties use the exact named pinned component from existing serial-component research, never the umbrella centroid by default. Existing component identifiers are internal pinned keys, not asserted to be live UNESCO component IDs. Deferred distinct components with no named pinned match. No coordinate copies, new nominations, shortlist changes, or runtime changes. These are editorial scope checks against existing repository data, not independent live verification of every UNESCO page. Proximity and identity gates remain enabled; CI must verify the new mapping set.

### December 16: official UNESCO component-name reconciliation

Checked 19 official WHC maps with component lists, plus property 736 which exposes only a joint point (no fabricated split). 91 names matched a unique existing pinned point within 3 m in their own property; 37 selected nominations gained reference mappings. The stored name index contains internal component key, published source key, reviewed name and URL only; no coordinate values are duplicated. The published suffix alone is never sufficient: newer WHC versions can differ from pinned internal numbering. Discovery now indexes these verified names alongside previous art-research leads. 0 unresolved/mismatching rows were not accepted; no coordinate correction, runtime or visit change. The DataHub API was not accessible through the research browser; this batch uses WHC maps and existing pinned data. CI must verify the new references.

Added `recover_component_names.py`: read-only reconciliation against cached `whc001-*.json` pages produced by the existing UNESCO synchronizer. It recovers names by unique same-property spatial match within 3 m, not suffix or list order; preserves independently reviewed names and rejects ambiguous/conflicting coordinates. Output contains reference keys, names and provenance only. Example: `python3 docs/research/top-1000/recover_component_names.py --cache /path/to/unesco-cache --output /tmp/unesco-component-names-review.tsv`. Review the generated TSV before replacing the research index. No new snapshot download was available in this session; the full recovery has not been run. CI tests use synthetic records without network.

### December 16: second official component map batch

Reviewed 16 official WHC component maps (1670, 250, 870, 275, 335, 1582, 1248, 707, 1501, 1035, 1229, 1011, 1481, 678, 850, 1746). Added 77 unique named pinned component references (168 total in the reviewed index), including 20 selected coordinate mappings. The published 291-* keys are listed under property 275; source numbering never determines internal identity. Five Echmiatsin component labels share coordinates and are not matched automatically. Specific objects such as the Ziggurat of Ur and Mount Nanda Devi summit are not equated with broader components. Wulong and Libo use named representative component points. 5 source rows did not produce a unique match or eligible mapping; no new points or shortlist changes. CI retains all validation gates.

### December 16: third official component-map batch

Inspected 22 official WHC maps (241, 1142, 180, 826, 737, 659, 1000, 1001, 966, 1499, 761, 725, 569, 574, 590, 842, 262, 750, 913, 1242, 1339, 1490). Reconciled 75 additional names against unique pinned points within 3 m, bringing the research index to 243. Added 14 selected mappings (3 property, 11 component). Koyasan uses Kongobu-ji, Kumano Kodo a representative Nakahechi segment, and Nisa Old Nisa; these are representative pins only. Joint property points for Hampi, Newgrange and other individual monuments were not blindly assigned. 0 component rows skipped; no coordinate copies, runtime catalogue changes or shortlist changes. Full DataHub cache still not available here. CI must verify.

### December 16: first external coordinate assignment batch

Added 22 sourced points to the sparse new-coordinate file and 0 existing reference mappings. Each candidate was checked against resolved selected nominations within 5 km and existing curated, UNESCO property/component and achievement points within 100 m. Nearby independent experiences remain separate, with explicit pair decisions only where reviewed; other pairs remain open. The A-Ma Temple is a specific monument within the broader Macao property, not the UNESCO zone centroid. Aare Gorge uses the published visitor access point; other extended sites use the source's representative location. No guessed points or runtime catalogue changes. All URLs are recorded per nomination. New points still require the existing full-pool spatial audit and CI. The remaining unresolved shortlist is not claimed complete.

Aiguille du Midi reuses `achievement:mont-blanc/aiguille-du-midi` rather than storing a duplicate point. Achievement points inherit parent territories; a strict subset is allowed only in an explicit mapping with a reviewed child-territory rationale and HTTPS evidence, never for a territory outside the parent set. Added regression tests. This changes coordinate resolution only, not the visit or achievement criteria.

### December 16: second external coordinate assignment batch

Reviewed 25 candidate locations against the full resolved nomination pool (5 km), existing curated/UNESCO/achievement points (100 m) and exact normalized same-territory names/aliases. Added 25 sourced points; deferred 0 possible identity/scope conflicts without assigning coordinates. Added 3 explicit independent-pair approvals; other nearby pairs remain for review. Sources include UNESCO tentative list, KBA factsheets, Wikidata, Wikipedia and named geographic records. Large natural sites use published representative locations (Abrolhos uses the offshore Parcel dos Abrolhos component; Abraham Lake is a representative lake pin, not a guaranteed ice-bubble viewing spot). Source precision is retained up to seven decimals; not a claim of surveying accuracy. No new shortlist entries, no removals, no runtime changes. CI must verify the batch.

### December 16: third external coordinate assignment batch

Checked 21 sourced candidates against all resolved pool points within 5 km, existing curated/UNESCO/achievement points within 100 m, and normalized names/aliases throughout the pool including unresolved nominations. Added 20 new points, deferred 1 possible conflicts rather than copying or merging. Nearby pairs remain open until individually reviewed; geographic proximity is not proof of duplicate identity. Alishan uses the railway's published representative point at Alishan, not its entire route. Thorong La represents the named mountain pass, not the entire Annapurna circuit. Sources are stored per record. No shortlist or runtime changes. CI must verify the batch.

### December 16: fixed 200-nomination coordinate research batches

Batch 001 freezes 200 unresolved shortlist IDs at 0ae485a6aee67b87cbec91ee2d7f3d4422483198. The initial local pass checks exact normalized same-territory names/aliases across the entire nomination pool and pre-existing same-experience groups for every ID; per-point distance checks are applied only once there is sourced coordinate evidence. Added 23 externally sourced points, deferred 1 manually investigated conflicts. Other batch members are not yet geocoded. The manifest is stable even when earlier IDs are resolved. An explicit research-branch push workflow runs cached Wikidata discovery on the remaining batch IDs, including those with internal leads, with read-only permissions and no automatic publication. It runs only when a new batch manifest changes, not in ordinary PR validation. Candidate evidence is an artifact, not accepted coordinates. All new points still require individual identity/scope checks, duplicate review and validation. Direct API access from this session failed; live acquisition depends on runner connectivity. No claim that all 200 have been researched externally.

Batch 001 follow-up: 18 further source-backed points (41 accepted in this batch so far), 0 additional manual deferrals. The first runner attempt failed with Wikidata cirrussearch-too-busy-error. Bulk acquisition now tries exact enwiki titles in chunks of 40, uses search only for missing titles, stops fallback on provider failure, and preserves available candidate evidence rather than aborting the whole batch. Country/coordinate/name evidence is still not an automatic acceptance. Added synthetic regression tests. No claim of completed external coverage.

Batch 001 follow-up: 10 additional source-backed coordinates, 51 accepted in this batch total. The second Wikidata runner attempt emitted 159 review rows but no coordinates because all direct-title and search requests returned maxlag. Added Wikipedia GeoData API fallback in chunks of 20, following explicit redirects, rejecting disambiguation/secondary/non-Earth coordinates, recording the Wikidata ID and source page ID, and withholding new coordinates when that QID is already in UNESCO. All candidates still require identity, country and duplicate review; missing country metadata is not inferred. Provider errors stop further requests and remain explicit. No automated publication. The fallback's live results are not yet verified.

Batch 001 runner evidence review: successful discovery run 49825361329 returned 149 remaining nomination groups, 39 with Wikidata candidates. Individually screened all 39 groups using source identity, ISO territory, existing QID references and full-pool name/point collision checks. Added 34 new coordinates and 1 existing mappings. Deferred 4 uncertain or close candidates. Batch now has 86/200 resolved nominations; remaining items still require external evidence or identity resolution. No invented coordinates or automatic merges. Evidence: https://github.com/mkordas/tripventory/actions/runs/49825361329 .

### December 16: reviewed data-audit corrections

Applied source, category, label, scope and coordinate corrections to 210 distinct nomination IDs. Upgraded 91 source records; UNESCO property and component links establish named evidence, not automatically a visit or a coordinate. Corrected 76 primary categories, including 25 named volcanic edifices excluded by the existing volcano filter and the tidal Horizontal Falls entry. Shortened 31 long display labels while preserving the original titles as aliases. Corrected Koutammakou's whole-property territories and retained the Santa Cruz Island identity separately from the Galápagos archipelago.

Preserved every pool row and stable ID. Hampi is the recognizable selected visit with three named links; Jiuzhaigou retains its two signature subattractions without extra ranking slots. Chiribiquete, Western Tien-Shan and the Ahwar remain research nominations, not additional visitor-level shortlist entries. These edits do not define runtime visit completion. Added three reviewed coordinate mappings, not copied points: Dobšinská Ice Cave and Stones of Stenness use named existing components, and Mostar Old Bridge uses the corroborated representative point at the bridge without asserting the whole property is the same entity. Ring of Brodgar and Stones of Stenness are separately documented components and visits.

Shortlist 3,185; nomination pool 10,755; no assigned scores. Remaining editorial candidates, unresolved coordinates and publication checks are still open. No runtime catalogue edits or merge.

### December 16: second reviewed data cleanup

Updated 127 distinct shortlist nominations without adding or removing entries. Replaced 82 editorial-only markers with named primary references from operators, site authorities, museums and heritage institutions; tentative-list or geopark sources are context rather than World Heritage status. Normalized 36 explicitly named national parks to `PARK`, corrected Cathedral Cove's natural-arch category, and corrected the scoped names/designations for Ankarana Special Reserve and Bikini Atoll Nuclear Test Site while preserving their IDs. Tubbataha now qualifies through its verified coral-reef tag. Aldabra's wider estate is left for a separate scope decision.

Added 10 coordinate reuses and one directly cited point. Reviewed achieved-location territory subsets where needed; point reuse never carries achievement or visit credit. Use the Spanish archives' monument-specific coordinate for Menga, not the combined Menga/Viera component coordinate. The extra nearby selected pair is Morskie Oko and Rysy, an independently named lake visit and summit. Do not copy the existing Hooker Valley achievement point into this shortlist: it is north of the walking track shown by [DOC](https://www.doc.govt.nz/hooker-valley-track). Leave that row unpinned pending a track-level source rather than borrowing a neighboring campground coordinate.

Remaining identity decisions, unverified pins, and editorial candidates are still open. Shortlist 3,185; pool 10,755; no assigned scores or runtime edits.

### December 16: coordinate batch 002

Frozen 200 previously unresolved shortlist IDs not included in batch 001, with complete normalized-name and same-experience group screening. 3 IDs have a name/group review lead; these are not automatic identity merges. The existing read-only discovery workflow is triggered by the new manifest. No external evidence is claimed yet for batch 002. Batch 001 follow-up adds 5 sourced points and 1 existing component references, after checking names, all resolved nomination points within 5 km, and pinned catalogue points within 100 m. 0 uncertain candidates withheld. Current batch 001 coverage 94/200 original IDs still selected and resolved; excluded shortlist entries are not counted as resolved. No runtime changes.

### December 16: batch 002 recovery and category consistency

The first batch 002 workflow reported zero new Wikipedia points because its request omitted the GeoData `globe` property that the extractor required. Request it explicitly and continue to reject non-Earth or non-primary records. Section redirects are review leads only: their parent article point/QID does not represent the named section (e.g. Copacabana Beach and Cape Cross Seal Reserve). Regression tests cover both issues. The live replay returned 109 point-bearing responses before existing-QID suppression, 89 without a usable primary point, and two section redirects.

Accepted 65 source-linked representative points and reused five pinned UNESCO locations: the Casbah of Algiers property, the named Casa Batlló and Casa Milà components, and the castle points of the named Caernarfon and Conwy components. Recorded the unaccepted suggestions and scope reasons in `coordinate-batches/review-002.json`. Campo de Piedra Pómez was not mapped to the adjacent Cerro Blanco caldera; Cathedral Cove was not mapped to the broader marine reserve's point. Reviewed all new 5 km pairs, explicitly approved 35 as independent visits, and kept three unresolved selected/reserve leads visible. No new point is within 100 m of another resolved nomination. Batch 002 is 70/200 resolved.

Corrected 217 primary categories in mirrored shortlist/pool rows using the already classified named features (parks, waterfalls, caves, canyons and built landmarks). Ambiguous outlooks, combined sites and routes were not blanket-reclassified. Orinduik Falls spans Brazil and Guyana. The documented Caesarea archaeological complex replaced the ambiguous display name without changing the ID. Recorded three conservative overlap groups for Caesarea, Caroni and Buck Island Reef; these do not merge entities or remove nominations.

Still a research draft: 3,185 selected / 10,755 nominations, 1,103 selected points resolved / 2,082 missing, 1,490 selected rows with no reference beyond the editorial marker, 47 selected proximity pairs still open and zero staging rows scored. The remaining coordinate evidence and calibration are publication work, not solved by a green structural check. No runtime catalogue edits or ranking changes.

### December 16: batch 003 and full selected-proximity pass

Froze the next 200 unresolved nominations, excluding both previous batches. Screened all 200 against pool names and aliases and reviewed the live Wikipedia point candidates against the full resolved pool (5 km) and catalogue points (100 m). Accepted 76 for batch 003 and 17 further points for batch 002 (87/200 total). Of the 93 newly resolved points, 92 are sourced coordinates and one, Dujiangyan, reuses the already pinned point at the named installation. No copied catalogue coordinates, automatic merges or runtime edits. The individual review manifests record cases such as the two Củ Chi visitor entrances and the incorrect town result for Dendera.

Separated Bonneville's signed access point from the salt-flat centroid; used the specifically mapped Cathedral Cove arch and the Scottish listing point for Eilean Donan Castle, not the respective reserve or island article point. Corrected whole-feature territories for the Dunajec Gorge to POL|SVK and Epupa Falls to AGO|NAM. Epupa still lacks a suitable precise point; the rounded geographic reference and the nearby settlement are not treated as the falls. Recorded Dragon's Back and Fjaðrárgljúfur duplicate labels as provisional research groups; no nomination deleted. Keep a distinct summit source for Cradle Mountain; do not reuse Dove Lake.

Reviewed all 75 pending selected-coordinate pairs. Added 73 individual independent-visit decisions; only Boiling Lake / Morne Trois Pitons and Bailong Elevator / Wulingyuan remain open because each is a selected experience within a selected umbrella. Distinct visits sharing a UNESCO inscription or an admission ticket are not automatically identical. Shortlist unchanged: 3,185 selected, 1,196 with points and 1,989 without. Candidate proximity and missing evidence remain review work, not permission to publish.

### December 16: coordinate batch 004 (150 nominations)

New coordinate sweeps use 150 nominations per batch. The fixed batch 004 manifest excludes all earlier batch IDs. Screened all 150 against nomination names/aliases, existing catalogue points (100 m) and the resolved pool (5 km where a point was available). The live primary-title search was supplemented by 42 individually chosen alternative titles, adding 29 accepted points that the first pass did not supply. The result is **97/150 resolved**: 88 sourced points and nine reuse mappings. Documented point provenance and scope exclusions in the batch review. The Galápagos National Park visitor-site table supplies Punta Suárez, Punta Espinoza and León Dormido; it does not identify a specific Pinnacle Rock point. The Falklands visitor guide identifies Gypsy Cove independently of neighboring Yorke Bay. Use Ganga Talao for the Mauritius lake, not the French Grand Bassin redirect.

Reused the Hampi and Giant's Causeway property pins, confirmed named UNESCO components such as George Town and Hahoe, and reused the pre-existing Half Dome summit point as a map representative only. The Hashima pinned component differs from the currently published UNESCO coordinates by about 1.4 km; flag the source discrepancy rather than copying the old point or changing runtime data in this PR. No new shortlist entries, no merges, no invented points, and no visit or app changes. Reviewed and approved 31 new selected proximity pairs as distinct; the two previously unresolved umbrella/component decisions still stand. **1,293 of 3,185 selected places have points**; 1,892 still need evidence.

### December 16: coordinate batch 005 (150 nominations)

Reviewed the next fixed 150 IDs, excluding all earlier batches. Accepted 105 representative map points: 101 new source-linked coordinates and four reused named UNESCO components (Horyu-ji, Jerónimos, Jvari and Gebel Barkal). Twenty additions came from manually chosen alternate article titles, and nine from named Wikidata entities whose article lookups supplied no point. The Department of Conservation route geometry provides the Hooker Valley Track start at White Horse Hill; the private achievement point and the campsite are not reused. The Jeju tourism authority's Baengnokdam pin replaces the generalized Hallasan result for the named crater, and NPS supplies the Hall of Mosses visitor start instead of the rainforest centroid. Kept Ipanema Beach and Jerash ruins unresolved rather than copying the surrounding neighborhood or city point. Confirmed the dam's Brazilian and Paraguayan coverage for Itaipu, and grouped the alternate Bermuda Horseshoe Bay nomination conservatively without changing either ID.

Approved 18 newly reviewed selected proximity pairs as distinct destinations. Only the two earlier umbrella/component choices remain open. No shortlist membership, ranking, or runtime changes. **1,398 of 3,185 selected places have points**, 1,787 do not.

### December 16: coordinate batch 006 (150 nominations)

Screened 150 further selected nominations against names/aliases, existing catalogue points and full-pool distance. Accepted **100/150** representative points: 95 new source-linked coordinates and five catalogue reuses. The geographic research record places Remarkable Rocks at the actual granite formation, not the national park centroid. The Azerbaijan nomination dossier gives the Khinalig village point separately from the approximately 200 km transhumance route. Used a specifically mapped Maya Bay feature rather than the parent island and reused the named Gisozi, Kinderdijk and Crac des Chevaliers references. Corrected Khunjerab Pass territory coverage to CHN|PAK; the bilateral document identifies the pass on the border.

Kept Kraków's Rynek Główny on hold: the pinned point of the Historic Centre is in the square, but the existing catalogue links that very UNESCO identity to Wawel Castle. Reusing the property as the square's identity would therefore conflate two selected visits. Also rejected the Antarctic homonym for Phnom Kulen, the broad island point for the Loh Liang visitor area, and the source-title substitution of the entire city for the theatre at Kourion. Eight new selected proximity pairs were reviewed as distinct; the same two earlier parent/component cases remain open. No shortlist membership, ranking, or runtime changes. **1,498 of 3,185 selected places now have a point**, and 1,687 do not.

### December 16: coordinate batch 007 (150 nominations)

Reviewed the next fixed 150 IDs against names/aliases, existing catalogue points and spatial proximity. Accepted **105/150** representative points: 102 documented coordinates and three reuses (Manaus's named Teatro Amazonas component, the Lumbini temple precinct and the Indian Manas wildlife site). The operating venue's Lascaux IV point avoids the misleading original cave redirect; the Montreux Riviera listing gives the exact Lavaux photo spot on Route de Vevey rather than the Chexbres village. Lake Kivu uses a named hydrology database point. Corrected whole-lake territories for Abbé (DJI|ETH), Kivu (COD|RWA) and Natron (KEN|TZA).

Do not copy the village centroid for Luskentyre Beach, the municipality for Lindos Acropolis, or the whole Lednice–Valtice landscape point for Lednice Palace. Held the separately selected Lake Tegano/East Rennell scope decision rather than inheriting the island article point. Approved 17 new selected proximity pairs as distinct; the aqueduct at Mérida and its wider UNESCO ensemble remain open alongside the two earlier umbrella/component choices. No membership, rankings or runtime changes. **1,603 of 3,185 selected places have a point**, and 1,582 do not.

### December 16: coordinate batch 008 (150 nominations)

Reviewed the next fixed 150 IDs against names/aliases, existing catalogue points and spatial proximity. Accepted **118/150** representative points: 111 documented coordinates and seven catalogue reuses. The Peruvian nomination locates the Maras salterns themselves, not Maras town. The Chilean geological survey supplies the Capilla de Mármol point rather than the centre of the transboundary lake. Navajo Nation’s published visitor directions supply the Monument Valley point. Used named UNESCO components for the historical Melaka centre, Awām Temple and Tel Megiddo, and reused Triglav’s existing summit point without awarding visit credit.

Updated the display name to Taranaki Maunga, retaining Mount Taranaki and Mount Egmont as aliases. Grouped the alternate Mount Scenery and Molinière sculpture park nominations without deleting IDs. Left 32 places without an accepted point, including a municipality match for the Moalboal sardine run and a general lake point for the Mono Lake tufa. Approved 21 new selected proximity pairs as distinct; the three earlier umbrella/component choices remain open. No shortlist membership, ranking, or runtime changes. **1,721 of 3,185 selected places have a point**, and 1,464 do not.

### December 16: coordinate batch 009 (150 nominations)

Reviewed the next 150 unresolved nominations not in earlier batches. [Review 009](coordinate-batches/review-009.json) records 125 accepted points: 118 individually sourced additions and seven reuses. The reused points include the Gásadalur waterfall, the representative public start of the Muharraq Pearling Path, and the Naracoorte cave cluster rather than Riversleigh. Independently sourced pins distinguish the Paestum temples from the wider Cilento inscription, the Padar panorama from its harbour, and the mapped Qatar museum from the broad Doha point in the tentative-list submission.

Retained the 25 unverified nominations without guessed pins. Documented that the Newgrange mound shares the representative point of the unselected Brú na Bóinne umbrella; the names and identities remain separate. Reviewed 59 new selected proximity pairs as distinct. The relationship between the Hang Múa lookout and the wider Trang An landscape remains open alongside three earlier questions. **1,846 of 3,185 selected places have a point**, and 1,339 do not. No ranking, shortlist membership, or runtime changes.

### December 16: coordinate batch 010 (150 nominations)

Reviewed the next fixed 150 unresolved nominations, excluding all earlier batches. [Review 010](coordinate-batches/review-010.json) records **140** accepted points: 132 documented coordinates and eight catalogue reuses. The reuse maps Paoay Church, the relocated Philae temples on Agilkia, the Paraty waterfront district and the Port Arthur Historic Site to their named UNESCO components. Verified the Vietnamese Paradise Cave against a conflicting Polish homonym, Pinel and Petite Terre against territory tags, and the Hornocal lookout rather than the whole mountain range. Kept the Pitch Lake alternate under its separate reserve ID without adding a second point.

Left ten nominations without guessed locations, including long routes or mixed scopes such as Transpantaneira, the Amalfi Path of the Gods and the Piva Canyon river-wide redirect. Approved 48 newly identified selected pairs as distinct; four earlier scope questions remain open. **1,986 of 3,185 selected places have a point**, and 1,199 do not. No ranking, shortlist membership, or runtime changes.

### December 16: coordinate batch 011 (150 nominations)

Reviewed the next fixed 150 unresolved nominations, excluding all earlier batches. [Review 011](coordinate-batches/review-011.json) records **125** accepted points: 118 documented coordinates and seven catalogue reuses. The Rano Raraku pin identifies the moai quarry rather than the volcano centre, and the Reims and Ronchamp chapel pins reuse the named heritage components. Confirmed the Anguilla Rendezvous Bay instead of the Antigua homonym, mapped Senado Square without inheriting the whole Historic Centre of Macau marker, and distinguished the Santiaguito domes from the Santa María summit.

Kept 25 nominations without guesses. The San Blas and Zipaquirá alternates remain under their existing reserve IDs, without second pins. Approved 51 selected nearby pairs as distinct; the Kremlin/Red Square and Saint Basil’s scope decision remains open alongside four earlier questions. **2,111 of 3,185 selected places have a point**, and 1,074 do not. No ranking, shortlist membership, or runtime changes.

### December 16: coordinate batch 012 (150 nominations)

Reviewed the next fixed 150 unresolved nominations, excluding all earlier batches. [Review 012](coordinate-batches/review-012.json) records **131** accepted points: 128 documented coordinates and three catalogue reuses. The public Sterkfontein cave-complex marker came from Wits University, independently of the wider Cradle of Humankind designation. The Słowiński dunes use the documented Łącka Dune visitor reference, and the Kyrgyz Skazka canyon and the Icelandic viewpoint at Sigöldugljúfur keep their own feature points rather than nearby localities.

Left 19 nominations without guessed locations. These include the Supertree Grove overlap with the selected Gardens by the Bay marker and conflicting points for Shark Ray Alley. Kept stable browse/alternate IDs for the Shibam towers, Fairy Tale Canyon and Saint Lucia’s Sulphur Springs without second pins. Reviewed 43 newly identified selected pairs as distinct; five earlier selected decisions remain open. **2,242 of 3,185 selected places have a point**, and 943 do not. No ranking, shortlist membership, or runtime changes.

### December 16: coordinate batch 013 (150 nominations)

Reviewed the next fixed 150 unresolved nominations, excluding all earlier batches. [Review 013](coordinate-batches/review-013.json) records **129** accepted points: 124 documented coordinates and five catalogue reuses. Reused the named UNESCO components for the Tombs of the Kings, the King Kongmin tomb, Tuol Sleng, and Jiaohe; the Trogir anchor falls at the cathedral. Located the offshore Teahupoʻo surf break separately from the village, distinguished Banjska Stena’s Serbian viewpoint from the Tara River canyon, and used the Old Library rather than Dublin’s adjacent Long Room Hub.

Left 21 nominations without guessed locations. The Taxila component numbering needs reconciliation before reuse; Templo Mayor and Toledo Cathedral were not assigned unrelated heritage markers. Preserved three existing alternate IDs without a duplicate pin (Tuzbair, Trunk Bay and Kandy’s Temple of the Tooth). Reviewed 49 selected nearby pairs as distinct; eight scope questions remain open, including three newly documented parent–feature cases. **2,371 of 3,185 have a point**, and 814 do not. No ranking, shortlist membership, or runtime changes.

### December 16: coordinate batch 014 (final 146 first-pass nominations)

The [row-level review](coordinate-batches/review-014.json) covers all 146 previously unattempted unresolved shortlist IDs, without padding with nominations in earlier manifests. It accepts **116** points: 114 documented additions and two catalogue reuses (Vat Phou and the Western Wall). Verified the walled Lo Manthang nomination independently of its municipality, the specified public Very Large Array Visitor Center independently of the radio array, and the Verzasca bridge independently of the village. The independently documented Visoki Dečani monastery point differs materially from the existing wider catalogue reference; the catalogue was not changed.

Left 30 without guessed locations, including named buildings whose independently found positions are too close to broader catalogue anchors to classify automatically. Retained the Vardzia alternate without another point. Reviewed 36 selected nearby pairs as distinct; Vihren/Pirin remains an explicit nested-scope question alongside eight earlier questions. **2,487 of 3,185 selected places have a point; 698 do not.** No outstanding shortlist IDs remain outside the batch manifests. Further work is a second evidence pass on the unresolved cases, not a continuation into untouched shortlist rows. No ranking, shortlist membership, or runtime changes.

### Second coordinate evidence pass, batch 001

The first pass reached all 3,185 shortlist IDs. The second pass is deliberately separate: `coordinate-batches/second-pass-NNN.json` freezes up to 150 still-unresolved, previously checked nominations; `review-second-pass-NNN.json` records one decision and its reason per ID. Second-pass cohorts do not overlap each other. Named local-language records, official site and component maps, specific visitor anchors, and building footprints are checked against the prior finding and nearby catalogue identities. Scope and provenance, not just coordinate distance, determine whether to reuse, add or leave a point unresolved.

This batch adds 96 source-backed map points and reuses 10 verified catalogue locations; 44 entries remain without a confirmed point. Hashima now uses the official on-island location rather than the displaced runtime component. The regional tourism authority locates Kraków Main Market Square separately from Wawel Castle; INAH pinpoints the Templo Mayor archaeological enclosure separately from the Zócalo. The review also flags the local 1351-001 Mexico City/Tepotzotlán component mismatch, the repeated Echmiadzin source anchors, and the Fo Guang Shan monastery/museum scope issue. Neither this review nor the coordinate ledger retries or changes the runtime import.

Reviewed 52 new selected proximity pairs. Old San Juan / Castillo San Cristóbal remains an explicit nested-scope question; the fort's confirmed map point does not imply a separately credited visit. **2,593 of 3,185 selected places now have a point; 592 still do not.** No ranking, shortlist membership, runtime catalogue, or visit behavior changed.

### Second coordinate evidence pass, batch 002

Reviewed 150 different previously unresolved nominations, adding 92 source-supported points and recording 58 holds. Examples include the exact Banaue Main Viewpoint, the NT placename for Florence Falls, the public cave entrance at Lanquín, the named Cloud Forest conservatory, and Puerto Rico's DRNA survey point for Gozalandia. Do not treat generic park/town coordinates as specific features or force one marker onto disjoint entries (Jimenoa I and II). Verified locations are staging map representatives, not access or navigation advice.

The Banaue comparison exposed an older staging error outside the 150-record cohort: the existing Batad UNESCO reference was about **7.6 km** west of the actual terrace amphitheatre. The staging shortlist now points to the independently mapped Batad site while retaining the documented UNESCO relationship. Runtime UNESCO data is unchanged.

Of 17 new selected proximity pairs after correcting Batad, 15 were adjudicated as distinct; Cloud Forest/Gardens by the Bay and Middleham Falls/Morne Trois Pitons remain explicit nested-scope questions. **2,685 of 3,185 selected places now have a point; 500 still do not.** No ranking, shortlist membership, runtime catalogue or visit logic changed.

### Second coordinate evidence pass, batch 003

Reviewed 150 more distinct nominations: 106 new source-backed map points, one exact reuse of the existing Nepal-side Kala Patthar viewpoint, and 43 documented holds. Primary evidence includes the Tatra National Park's valley reference for Dolina Pięciu Stawów Polskich, the NT official point for Karlu Karlu, the USGS Dream Lake reference, and the Smithsonian's Chachani and Batur volcano positions. Gauged Dagu's accessible glacier against the DG17 field-study map rather than a generic marker about 13 km away. Located Pinnacle Rock separately from the Bartolomé landing, and the Bunglass cliff lookout separately from the Slieve League summit.

Reviewed 25 new selected proximity pairs. Twenty were verified as distinct, and five remain explicit scope questions for nested experiences. **2,792 of 3,185 selected places now have a point; 393 still do not.** Of those 393, 248 have not yet had a second-pass review and 145 were held during these three second-pass cohorts. No ranking, shortlist membership, runtime catalogue or visit logic changed.

### Second coordinate evidence pass, batches 004 and 005

Batch 004 reviewed 150 records: 73 sourced points, one exact reuse of the existing Kinabalu summit marker, and 76 documented holds. For Laguna Gri-Gri, the Dominican film location registry identified the correct place by name but published a point almost 89 km west of the actual lagoon in Río San Juan. The shoreline polygon resolves it; independent map evidence likewise separates Hoyo Azul from a displaced registry point, Rain Vortex from the general Jewel terminal footprint, and Jerash's archaeological visitor site from the modern city. All nine newly reported selected proximity pairs were independently assessed as distinct.

Batch 005 reviewed the final 98 records: 22 sourced points and 76 documented holds. Examples include the official Norwegian gazetteer for Romsdalseggen, the public entrance to Nyerere National Park, and the named Mangrove Lagoon within Salt River Bay. Corrected the coordinate candidate collection without substituting a peak for a route, a settlement for a water body, or a wildlife observation for a stable place. Two nearby contextual relationships stay open: Champagne Reef / Scotts Head Marine Reserve and Path of the Gods / Positano.

**Second pass complete:** 698 previously unresolved nominations reviewed, 401 now resolved and 297 still without a verified representative point; **2,888 of 3,185 shortlist places have a point**. Remaining holds have per-record reasons. No ranking, shortlist membership, runtime catalogue, artwork or visit logic changed.

### Representative-anchor follow-up

For the unresolved shortlist, a documented location at the named feature is
preferred. A park, archipelago, route, or mobile wildlife experience may instead
use a specifically verified public visitor centre, trailhead, pier, viewpoint,
or representative feature. The `representative-anchor-NNN.json` ledgers record
which kind of location was selected, the source, and why that point fits the
record. A listed coordinate does not imply access, guaranteed wildlife sightings,
the extent of the attraction, or visit credit. No country codes or product
identities are changed by an anchor. A close parent/child reference is a prompt
for editorial review, not permission to award two visits or merge the records.


### Current progress and publication review (December 17)

The 21 representative-anchor ledgers complete map-point assignment for all 3,185 selected IDs. All selected IDs are classified; no scores have been assigned. A point is not a verified visit boundary. For live counts (including sources, explicit verification, proximity and scoring), run:

```sh
python3 docs/research/top-1000/publication_review.py --summary
````

`verified-sources.json` is an explicit identity-evidence review ledger, initially empty rather than retroactively certifying URL references. Each approved ID records `status: VERIFIED_IDENTITY`, exact current `name`, `countries`, `category`, `source` and an individualized `reason`. Changing one of these fields invalidates that review. A catalogue ID must resolve to an existing curated attraction or UNESCO property. The ledger records identity review, not access or comparative merit. The separate `territory-review.json` holds Herodium and Kourion Ancient Theatre pending reconciliation with the product territory model; no visit rules or country codes are silently changed. The edition CLI rejects territory holds and same-experience collisions in addition to the existing coordinate and score gates. Owner decision (2026-12-17): independent per-source verification is optional; missing or stale certification is reported, not a publication blocker. Source presence, syntax and catalogue reference validity remain required. The research CI remains intentionally permissive about incomplete editorial work but validates ledger structure. The summary command is the authoritative current counter; historical batches above describe their own snapshots.


Follow-up: Herodium's staging territory is corrected from ISR to PSE under the existing West Bank geographic attribution policy in `docs/data/UNESCO_SOURCES.md`; UNESCO Tentative List 6951 supplies the named identity. Kourion Ancient Theatre now has the official Visit Cyprus identity source but retains its explicit territory hold pending a supported Sovereign Base Area code. Both identity reviews are recorded individually. No coordinate, runtime catalogue, scoring or visit-rule changes.


### Multi-signal duplicate audit

Run `python3 docs/research/top-1000/audit_duplicates.py --summary` for cumulative 5/10/20 km counts. Use `--pending-only --scope shortlist --min-priority MEDIUM` for the focused queue; omit the filters for the full pool, including nominations without points. Name/alias, shared entity/property references and spatial signals are independent. Shared UNESCO property URLs or proximity do not prove identity. Decisions reuse the existing alias groups, child links and proximity approvals, plus `duplicate-decisions.tsv` for wider or non-spatial reviews. No automatic deletion or merge. Preserve historical nominations and publish only one shortlist slot for a confirmed duplicate or a demoted child.


### Duplicate review and immediate subattraction publication

The initial 20 km scan found 670/1,029/1,697 selected pairs at 5/10/20 km (613 prior proximity approvals). The expanded audit now preserves reviewed distinct decisions beyond 5 km. Removed seven redundant shortlist slots, not nomination IDs: the Chinese-side Changbai Heaven Lake alias (same transboundary crater lake as Mount Paektu), and six named children of existing curated parents. The latter are Supertree Grove and Cloud Forest (Gardens by the Bay), Saint Basil's Cathedral (Kremlin/Red Square), Annapurna Base Camp, Kala Patthar (Everest), and Dolina Pięciu Stawów Polskich (Tatra). Three existing runtime achievements are reused unchanged; three new manual subattractions with coordinates and all seven locales are added to the existing runtime catalogue. No existing visit is transferred or automatically confirmed. The representative-anchor ledgers remain historical evidence even after a shortlist demotion. Wider parent/child cases without a supported runtime parent are not silently demoted.


Follow-up: registered 17 additional conservative same-experience groups for exact alias/property-name matches, without deleting their reserve IDs. Broader/narrower ambiguous scopes remain in review. The original 5 km publication gate consumes the same explicit DISTINCT decisions as the 20 km duplicate audit, while wider decisions do not become stale merely because they are outside 5 km. A high-priority unresolved shortlist duplicate blocks edition generation; proximity alone never does so beyond the existing 5 km gate.


### UNESCO subattractions and second consolidation batch

The existing achievement catalogue now supports explicit `unesco-N` parents, using the actual imported external-ID owner at sync rather than assuming a generated UUID. The sync runs after UNESCO import. No synthetic attraction or automatic visit is created; the existing detail UI and manual confirmation path are reused. Added 14 localized runtime subattractions on nine UNESCO properties, including 10 previously pending links. Four selected children (Bailong Elevator, Los Milagros Aqueduct, Boiling Lake and Middleham Falls) have independently resolved points; the ten previous pending children have no verified exact point and therefore keep blank coordinates, not copied property centroids. Reused the existing Bayon, Ta Prohm, Banteay Srei and Morskie Oko achievements unchanged. Eight shortlist IDs were demoted, all nomination IDs and existing runtime confirmations preserved. Independently exceptional experiences and parent scopes without a safe runtime identity remain separate pending review. References are kept in `subattraction-links.tsv`.


Follow-up: supplied nine previously missing named subattraction points from the cited map records in `new-coordinates.tsv`, mirrored exactly in the runtime achievement catalogue. Yuanjiajie uses the documented Enchanting Terrace visitor viewpoint. Huanglong remains unpinned because the photo coordinates disagree by several kilometres; no guessed point is published. Recorded 88 additional individually reasoned DISTINCT decisions for the 5/10/20 km queue, without merging separate landmarks or overriding prior decisions.


### Consolidation batch 3: canonical UNESCO parents and ranking-scope review

San Juan Historic Fortifications (UNESCO 266) and Qadisha Valley and Cedars of God (UNESCO 850) use the already imported UNESCO property IDs as the two new research parent nominations. La Fortaleza, San Cristóbal, El Morro, Cedars of God and Qadisha Valley retain their historical IDs as named, separately confirmable runtime subattractions. Old San Juan's district walk remains separate from the military fortification property. Titou Gorge, Emerald Pool, Fedchenko (Vanch-Yakh) Glacier, Blue Mountain Peak, Vihren, Milky Way Lagoon and Lake Tegano are published under the corresponding existing UNESCO properties. All seventeen new runtime entries mirror their previously resolved named points and include seven locales. The pool increases by two existing property nominations; the shortlist decreases by fifteen net slots, to 3,155. Runtime catalogue: 354 achievements. Research child links: 55. Great Blue Hole, Half Moon Caye, Paoay Church, Hang Mua and Tam Coc are also retained as separately confirmable achievements under their existing UNESCO properties.

The duplicate ledger now supports SCOPE_OVERLAP: one ranking slot is allowed for the reviewed overlapping nominations, but this never asserts identical legal boundaries, merges runtime entities or deletes research IDs. Sixteen shortlist/pool high-priority cases received this explicit review; 151 additional pairs were reviewed as separate experiences. The structural audit also surfaces explicit achievement-parent and UNESCO-component relations outside the 20 km radius, rather than relying only on distance or names. A legacy geographic distinct-footprint decision can coexist with a later published parent/child relation; explicit ranking decisions must not contradict it.

Exact REUSE_ACHIEVEMENT links now require unique references and exact equality between the resolved research point and the runtime pin (or both unpinned). Edition generation also validates subattraction links and rejects pending component review. Crater Lake Watchman Overlook, Haleakalā Kalahaku Overlook and General Sherman Tree still lack a supported runtime parent in the current closed curated/UNESCO catalogues; no new membership, synthetic attraction, or guessed parent is created. Remaining overlapping research-only destinations (e.g. Shark Ray Alley under Hol Chan, Briksdal under Jostedalsbreen, Devil's Island under Îles du Salut) stay in the shortlist until a supported parent is available. The Hawaii volcano/park, Calakmul forest/city and similar broader scope decisions are ranking holds, not physical identity assertions. Huanglong's unresolved exact representative point remains blank.

This batch uses the existing runtime manual-confirmation semantics and all original achievement IDs, criteria and confirmations unchanged. Newly authored tiers are editorial; no automatic check-ins, migration of historical visits or ranking scores.


### Standalone attraction parents and consolidation batch 4

Published nine explicitly reviewed standalone attraction parents in a separate runtime catalogue, with the same stable curated UUID namespace and seven locale packs. They do not acquire any World Set membership or UNESCO designation. The country relationships, primary representative points, search, map snapshot and existing achievement API are shared with curated attractions. The original source-point ledger is retained and validated against the new runtime parent point. Fann Mountains is a UNESCO tentative nomination only, not a World Heritage inscription. Parent categories use the existing database vocabulary (Fann Mountains uses LANDMARK for a mountain-range visitor destination).

Added twelve separately confirmable achievements, nine formerly selected and three previously pending. All three pending runtime-parent links now resolve, with named points for Watchman Overlook, Kalahaku Overlook and General Sherman Tree. Devil's Island's map point denotes the feature only; landing is prohibited and confirmation requires viewing from a lawful location. No historic visit, rank, existing achievement criterion or fixed World Set membership is modified. Shortlist 3146; runtime achievements 366; child links 64. Added 8 distinct-pair decisions; remaining ambiguous marine management scopes are not approved by proximity alone. New parent and child source references identify the named place, not ranking quality.


### Unified production duplicate review (December 17)

The duplicate audit includes production and research records. Existing canonical mirrors are not duplicate entities; explicit parent/component and non-identity UNESCO associations are reported as related, not automatically merged. Review production conflicts in `duplicate-decisions.tsv` using stable `runtime:...` IDs. New runtime decisions must pin both `left_fingerprint` and `right_fingerprint` (printed in the audit output); existing research-only decisions retain blank fingerprints. Stale or missing production evidence blocks a decision. Unresolved HIGH conflicts involving production or the selected ranking block edition generation; never resolve by distance alone. Independent per-source certification is optional, not permission to fabricate scores, coordinates or source URLs.


Twelve production pairs received explicit scope/identity review against the pinned catalogue: six overlap decisions and six duplicate findings. A duplicate decision is **not** a migration: an active production duplicate remains an edition blocker until canonical reconciliation, and no visit, confirmation, or entity is automatically merged. Yellowstone, Everglades, Serengeti, Kakadu, Virunga and Lalibela need canonical migration that preserves referenced IDs and history. The remaining unresolved review queue is reported by the audit; it must not be hidden or declared complete merely because structural CI passes.


### Identity, anchor and historical succession correction (December 17)

The reviewed Yellowstone (28), Everglades (76), Serengeti (156), Kakadu (147), Virunga (63), Lalibela (18), and Sagarmatha National Park (120) identity bindings and the Everest geographic association are recorded in `pending-canonical-migrations.tsv`. They are **not active production bindings**. Existing art-key ownership, published artwork, and historical UUIDs are pinned until an explicit coordinated migration can be verified; the seven duplicate decisions remain publication blockers. Do not silently relocate or retire an artwork, or transfer personal evidence.

`identity-relations.tsv` records the separately reviewed exact-property identities from the existing coordinate evidence. Reusing an anchor does not imply identity unless this ledger explicitly says SAME_ENTITY. The audit propagates production scope decisions through these explicit aliases as well as direct canonical mirrors. Unreviewed anchors remain candidates. Use `--publication-only` for all publication blockers regardless of severity, `--min-priority LOW` without other options for a complete baseline, and `--baseline <full-report.json>` for changes including removed pair IDs. Keep Champagne Reef and West Bay Reef as the selected underwater experiences; retain their broader reserve/park nominations without a second ranking slot. Kourion remains outside the shortlist pending territory policy. Independent source certification remains optional; missing sources and scores are not fabricated.


### Final publication contract (December 17)

`publication_review.py --summary` reports every blocking category, including missing actual source references, classification and scores, territory and identity conflicts, coordinate review, production duplicate findings, pending subattractions and the explicit canonical migration ledger. `--require-ready` and the edition generator use the same complete gate. Independent per-source certification is optional as requested; a blank score or editorial-only nomination is still not publication evidence. The research framework can be reviewed independently of ranking publication, but neither a green structural workflow nor a draft research merge makes a ranked edition ready. Do not remove pending migrations merely to pass the gate: preserve existing UUIDs, evidence and artwork ownership, and reconcile them in a separately verified change.


### Source recovery and scoring pilot (December 17)

Corrected the Sagarmatha/UNESCO 120 production review to DUPLICATE, consistent with the separate SAME_ENTITY migration hold. Everest remains a RELATED_ONLY migration hold; no art binding, existing UUID, user visit or confirmation is moved. The publication validator now rejects conflicting migration/duplicate decisions, including a missing same-entity duplicate decision. The research CI prints the actual publication-conflict queue, with pinned evidence, instead of only its count.

Recovered 1376 missing source references (1346 from previously accepted individually sourced coordinate records, 12 from explicitly reviewed mappings, 18 replacement references located in this pass). The earlier coordinate-batch reviews establish the named point or scope and are reused as reference provenance, not independent source certification, an access guarantee, or proof of ranking merit. The 18 additional URL candidates required a later targeted source check; see the subsequent correction below. Source references are identical in the selected rows and their nomination-pool records. Generic or ambiguous anchor-only sources remain editorial holds; independently verified source ledger unchanged. Remaining editorial-only selected IDs (7): `dark-view-falls`, `el-tatio-geysers`, `indian-river-dominica`, `omo-valley`, `raa-atoll-manta-reef`, `shirley-heights-lookout`, `trogir-cathedral`.

The later 42 proposed judgments have been consolidated into `scoring-calibration-pilot.md`: preserve the existing 16 overlapping anchors, add 26 new anchors, and correct the Giant’s Causeway proposal. All 42 unapproved staging scores were withdrawn. The pilot is the sole current proposed anchor set; the alternate judgments remain in Git history. All 3,143 selected rows remain unscored pending calibration. Wildlife/seasonal experiences do not imply sightings or access. The pending canonical migrations still require a separately verified history-preserving implementation; no publication guard was waived.

### Production representation review and migration preflight (December 17)

Reviewed all 74 PENDING runtime/research pairs reported by CI on `7d5289c`. Each now has an individually named SCOPE_OVERLAP decision with both exact record fingerprints. Most reuse an already reviewed named coordinate anchor. Four exceptions (Batad, Hooker Valley, Samaria Gorge and Wineglass Bay) have an explicitly documented point discrepancy or unpinned achievement; no pin is silently copied. Sanganeb is the named atoll visitor scope, not a legal boundary equivalence. These are research-to-existing-representation decisions, not runtime identity merges, automatic confirmations, or new attractions. The seven actual runtime duplicates and their four inherited shortlist representations remain blocked pending the coordinated production migrations. The current art assignment ledger requires preserving each existing reservation; no published art or historical UUID is changed here.

Corrected Hong Kong UNESCO Global Geopark's identity reference to the official UNESCO geopark page, not the Volcano Discovery Centre. Its representative pin now identifies the named S-shaped hexagonal rock columns near High Island Reservoir East Dam (AFCD country-park attraction dataset, HK1980 easting 856600 / northing 825042 transformed from EPSG:2326 to WGS84 EPSG:4326; 22.3644145, 114.3742792). This is a signature visitor feature, not the legal geopark boundary or a guaranteed access claim. The former centre point is retained in Git history. The specific High Island/hexagonal-columns nominations remain unselected; no additional ranking slot is created.

The actual canonical migrations require a database/reference preflight and coordinated art ownership changes. See `canonical-migration-plan.md` for the pinned current art keys and proposed targets. Existing fail-closed startup and publication checks remain enabled. Do not clear the migration ledger merely because a research representation is reviewed.

### Everest flagship hierarchy (owner decision, December 17)

Mount Everest is the only selected ranking destination for the mountain/park pair. Sagarmatha National Park remains in the nomination pool and is explicitly linked as a separately confirmable manual subattraction (`everest/sagarmatha-national-park`) in all seven locales. The hierarchy is editorial, not geographical containment. The manual criterion is a ground visit to the Nepalese park; no summit requirement, no artificial point, and no new canonical attraction or automatic visit propagation. The park's actual UNESCO 120 identity remains distinct; its current production ownership correction is still explicitly pending alongside the other canonical migrations. Existing Everest summit and base-camp criteria are unchanged.

### Canonical identity corrections and final source-reference recovery (December 17)

Implemented the seven reviewed property bindings in `unesco-curated-map.tsv` and the separate Everest/120 geographic association in `unesco-curated-related.tsv`. The current static roster is in `canonical-migrations.tsv`; the pending roster is empty, with the applied mappings independently checked by the edition gate. Six redundant active UNESCO artwork keys become aliases of their curated keys. All original art assignments remain reserved; eight exact, reviewed classification transitions keep the original physical shard and pack ownership. Affected briefs are DRAFT, not approved drawings. The art catalogue now has 1,474 canonical places and 100 aliases. The importer explicitly corrects the former Everest owner and fails closed on referenced or unexpected legacy identities. Fresh and legacy-owner regression tests are included; do not claim a live database migration or completed visual review from these changes alone.

Everest remains the flagship ranked destination, and the park remains an independently confirmable subattraction and a separate genuine UNESCO/national-park catalogue identity. The existing read-time parent progress rule counts a manual subattraction confirmation toward the Everest experience, not a summit confirmation, a synthetic visit or a UNESCO park visit. The integration test checks this distinction. Criteria now consistently require an on-ground visit in all seven locales.

Opened or retrieved destination-specific evidence for all 18 replacement URL candidates from the earlier recovery. Jacmel's general country page is replaced with the specific tentative-list historic-centre record. Recovered references for Dark View Falls (St Vincent national parks authority), El Tatio (Chile Travel), Indian River (Discover Dominica), Omo Valley (Visit Ethiopia), Raa Atoll manta encounters (PADI atoll dive guide), Shirley Heights (Antigua National Parks) and Trogir Cathedral (Split-Dalmatia tourist board). All seven selected editorial-only rows now have external references; the Raa and Omo references support the broader experience, not a claim that the representative pin proves an exact reef or village. Source-reference coverage is not independent per-place certification, exact visit-boundary validation, or proof of quality. All 3,143 selected rows still await comparative scoring and approval; the publication gate remains enabled.

### Five researched additions to the unranked Explore preview

Five new independently visitable destinations extend the #350 preview from 3,179 to 3,184 entries, 41 net additions against its original 3,143-entry base. No scores, visit behavior, or existing candidate rows changed. Operator links confirm the place and visitor scope; the coordinate ledger separately names the mapped point source.

- **Fram Museum (NOR):** Original polar expedition vessel you can board; different ticket/museum from neighboring Kon-Tiki and Maritime Museum. The preview proximity check found oslo-opera-house 3.042 km; v-ringfossen 199.421 km. [Visitor source](https://frammuseum.no/en/plan-your-visit/); [coordinate source](https://www.openstreetmap.org/way/128980495).
- **Nikola Tesla Museum (SRB):** Original inventor archive and public working-model demonstrations. The preview proximity check found church-of-saint-sava 0.803 km; belgrade-fortress 2.588 km. [Visitor source](https://tesla-museum.org/en/visit/plan-your-visit/); [coordinate source](https://www.openstreetmap.org/node/12845103007).
- **Brunel’s SS Great Britain (GBR):** Original iron steamship museum in dry dock; not ferry/station or Brunel’s bridge. The preview proximity check found bath-roman-baths 18.855 km; wells-cathedral 26.661 km. [Visitor source](https://www.ssgreatbritain.org/your-visit/opening-times/); [coordinate source](https://mapcarta.com/28376524).
- **Nobel Prize Museum (SWE):** Specific separately ticketed institution in Gamla Stan, not the Nobel award venue or Old Town attraction as a whole. The preview proximity check found stockholm-city-hall 0.985 km; vasa-museum 1.191 km. [Visitor source](https://www.nobelprizemuseum.se/en/plan-your-visit/find-us/); [coordinate source](https://en.wikipedia.org/wiki/Nobel_Prize_Museum).
- **Cité de l’espace (FRA):** Major Toulouse space visitor destination; distinguish Géant satellite facilities and a general city marker. The preview proximity check found albi-cathedral 64.488 km; carcassonne-cite 81.976 km. [Visitor source](https://www.cite-espace.com/); [coordinate source](https://www.toulouse-tournages.fr/decor/la-cite-de-lespace/).

### Rating coverage and publication gaps

Run `python3 docs/research/top-1000/validate_ratings.py --coverage > coverage.json` offline.
The same structural validator runs first. Invalid inputs return nonzero with JSON diagnostics.
Missing future batches and review signals alone do not fail this report.

- Use `summary.shortlist` for current selection coverage. The `shortlist` map resolves each ID to its frozen key, including direct candidate seeds. Follow that key in `records` to see the batch, decision, alias target, identity and issues. An alias of an unknown seed settles a decision without supplying a number.
- Manifest totals count keys. The attraction group excludes reseeds and includes deltas, also shown separately. Groups overlap. Never add their totals. `unique_score_targets_by_namespace` groups direct scores by explicit target, excluding aliases. It cannot settle disputed identities or certify a count of distinct visits.
- Preview identity and coordinate provenance are separate. Missing identity affects visit capability (TV-1095). `active_catalogue` counts curated, standalone and UNESCO property identities after reviewed bindings, excluding components. Unscored members do not automatically enter the selection.
- Publication means matching repository seed key and five values, including shards, before any live deployment check. Alias rows report their target's status. `published_keys` also includes independent anchors. Review blocked rows, subject-wide waits and score mismatches separately. Ready for review means the checked structural prerequisites pass. Editorial review, public copy, final identity reconciliation and the atomic publication PR still apply.
