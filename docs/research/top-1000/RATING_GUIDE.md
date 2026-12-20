# Tripventory rating guide v0.4: intrinsic appeal and realistic experience

Status: v0.4 amends the v0.3 scoring contract of TV-902 (PR #344, `scoring-calibration-v03.md`). **Merging the PR that adds this file is the owner's approval of the v0.4 scoring contract and the initial anchors.** No worldwide rating batch starts before that merge. Attraction and reseed batches additionally require the reviewed, merged calibration freeze described below. The initial attraction anchors remain provisional reference points until that freeze; existing draft work must be revalidated against the final anchors before publication.

TV-899 (the private 48-place calibration) is complete and is not repeated. This guide reuses the existing five-dimension architecture, so the schema does not change.

## What changes from v0.3

v0.3 kept every form of friction (ticket wait, access, visitor numbers) out of the score and let crowding touch only Vibe. The owner's 2026-12-19 brief asks for **intrinsic appeal separated from realistic experience**. A traveller needs to know both how extraordinary a place is and how a typical visit actually goes.

v0.4 keeps the keys, weights, scale and storage. It changes only what `atmosphere` and `experience` measure.

| Key (display) | Weight | v0.4 criterion | Intrinsic? |
|---|---:|---|---|
| `wow` (WOW) | 30 % | Visual and multisensory impact of the place at its signature moment. Not photo popularity. | Yes |
| `uniqueness` (Unique) | 25 % | Scarcity of genuinely comparable experiences worldwide | Yes |
| `significance` (Story) | 20 % | Natural, scientific, cultural or historical importance | Yes |
| `atmosphere` (Vibe) | 15 % | Emotional character **in typical visiting conditions**, including how typical crowding changes the feel | Realistic |
| `experience` (proposed display "Visit", was "Adventure") | 10 % | **How a typical visit actually goes.** The four inputs are listed below. | Realistic |

The four inputs to `experience`:

1. **Delivery:** the chance of getting the signature experience, given season, weather and light.
2. **Structural access friction:** timed-entry sell-outs, queues, closures, heat closures and guided-only rules.
3. **On-site quality:** paths, interpretation, time allowed, freedom to explore and photography restrictions where material.
4. **Value:** price relative to the experience.

### No double counting

Each friction source lands in exactly one dimension:

- **Crowding that changes the feel** (noise, jostling, no quiet moment) goes to `atmosphere`.
- **Crowding that blocks access** (sell-outs, queues, caps) goes to `experience`.
- **Weather, season or light that removes the signature moment** goes to `experience` only. `wow` scores the moment itself.
- Intrinsic dimensions are **never** reduced for friction.

### Never scored

These stay out of every dimension, as in v0.3:

- the distance or effort to reach the region
- personal fitness, danger or thrill
- the catalogue's separate Rarity classification, TP, fame and visitor counts as measures of popularity; the worldwide scarcity of genuinely comparable visitor experiences is still scored in `uniqueness`
- entrance fees, except as price relative to the experience inside `experience`

### Two read-time views, no new storage

The UI can derive two views at read time:

- **Intrinsic** = (30·wow + 25·uniqueness + 20·significance) / 75
- **Realistic** = (15·atmosphere + 10·experience) / 25

The weighted formula and scale stay the same. The anchor table displays exact weighted totals rounded half-up to two decimal places. A v0.3 rank is not directly comparable to a v0.4 rank until the affected places have been recalibrated under the same definitions. The catalogue's separate Rarity classification and WOW stay independent; this guide never changes that classification. The `uniqueness` dimension measures scarcity of comparable visitor experiences, not the catalogue label.

## Anti-inflation anchors

On the scale, 10 is the world benchmark for that dimension, and few places reach it. The v0.3 seed has a median total of 8.57 and a maximum of 9.84, and its `atmosphere` never falls below 7.1 (mean 8.88). That pattern shows realistic visiting conditions were inadequately reflected in the scores, not that every famous place feels magical in practice.

Before giving 9.5 or more in any dimension, name the comparable places and explain why this one beats or legitimately ties them.

The [anchor set](rating-anchors-v04.tsv) supplies the initial reference points, each with sources. Airport anchors stay unchanged; the attraction values remain interim until the expanded calibration is frozen. Each row carries:

- all five values and the computed total
- the v0.3 values where a seed existed
- a note on what changed and why

| Anchor | Kind | v0.4 total | v0.3 total | Teaches |
|---|---|---:|---:|---|
| Victoria Falls | attraction | 9.40 | 9.57 | World-benchmark nature; seasonal delivery lowers Visit, not WOW |
| Sagrada Família | attraction | 9.32 | 9.55 | Managed timed entry still delivers; midday crowds lower Vibe |
| Acropolis | attraction | 9.22 | 9.54 | Significance benchmark; caps and heat closures lower Visit |
| Matterhorn | attraction | 9.12 | 9.33 | The signature view is weather-dependent; allow several days |
| Škocjan Caves | attraction | 9.07 | 9.60 | Uniqueness inflation corrected against other great caves |
| Upper Antelope Canyon | attraction | 8.22 | 9.33 | Comparable slot canyons nearby; guided-only and seasonal beams |
| Jungfraujoch | attraction | 7.95 | 8.97 | A commercial high-alpine viewpoint with a high price and weather risk |
| Dholavira | attraction | 7.84 | — | High significance with modest visual impact |
| Trevi Fountain | attraction | 7.13 | — | A famous icon whose reality is crowded |
| Four Corners Monument | attraction | 4.30 | — | Low anchor: a marker, not an experience |
| Singapore Changi | airport | 8.24 | — | A typical passenger includes night transfers: Jewel is landside and the signature attractions close or go inactive at night |
| Lukla (Tenzing-Hillary) | airport | 8.34 | — | Airport benchmark for uniqueness; weather makes Visit unreliable |

Reuse the official exact subject ID when it exists (for example, `sight:sagrada-familia` refers only to the basilica). Place keys for anchors without an existing published identity are provisional references (`candidate:`, `airport:`). TV-1030 and TV-1033 bind them to canonical IDs. The anchors are not imported as seeds.

## Attraction calibration before worldwide dispatch

The existing ten attraction anchors are the initial calibration, not sufficient evidence of global consistency. Before starting any new attraction rating batch (including reseeds), complete the bounded calibration below in a single reviewed PR. If work already exists, preserve it but revalidate its scores against the final anchors before publication. Do not repeat TV-899 or change the five weights, schema, airport anchors or airport scope.

### Candidate reference panel (60 attractions, including the ten existing anchors)

These are comparison candidates, not approved scores or new catalogue entities. Resolve exact existing identities and visitor experiences before scoring; do not substitute a whole region for a specific sight. Replace a candidate only with a documented equivalent when identity or evidence is inadequate.

| Family | Reference candidates |
|---|---|
| Waterfalls and ice | Victoria Falls; Iguazú Falls; Niagara Falls; Perito Moreno Glacier; Jökulsárlón glacier lagoon |
| Mountains and viewpoints | Matterhorn (view, not summit); Jungfraujoch; Torres del Paine (Base Torres viewpoint); Grand Canyon (South Rim); Mount Fuji (standard Lake Kawaguchi view) |
| Caves and rock | Škocjan Caves; Upper Antelope Canyon; Sơn Đoòng; Waitomo Glowworm Caves; Zhangjiajie (Yuanjiajie sandstone pillars) |
| Deserts and geology | Salar de Uyuni; Sossusvlei (Deadvlei); Wadi Rum; Bromo (standard sunrise viewpoint); Yellowstone (Grand Prismatic Spring) |
| Marine and wildlife | Great Barrier Reef (standard reef excursion); Palau Jellyfish Lake; Galápagos (Tortuga Bay); Serengeti (standard game drive); Boulders Beach penguin colony |
| Landscapes and gardens | Banaue rice terraces (standard viewpoint); Ilulissat Icefjord (shore viewpoint); Plitvice Lakes; Keukenhof; Singapore Botanic Gardens |
| Monumental architecture | Sagrada Família; Taj Mahal; Sheikh Zayed Grand Mosque; Sydney Opera House; Burj Khalifa (public observation deck) |
| Archaeology | Acropolis; Dholavira; Petra (Treasury and standard approach); Machu Picchu (standard citadel circuit); Angkor Wat (main temple) |
| Heritage and significance | Auschwitz-Birkenau memorial; Hiroshima Peace Memorial; Robben Island; Independence Hall; Great Zimbabwe |
| Urban icons | Trevi Fountain; Eiffel Tower; Colosseum; Charles Bridge; Times Square |
| Castles and built heritage | Neuschwanstein; Himeji Castle; Dubrovnik city walls; Mont-Saint-Michel; Lalibela rock-hewn churches |
| Lower and ordinary contrasts | Four Corners Monument; Manneken Pis; Plymouth Rock; Blarney Stone; Hollywood Walk of Fame |

The panel intentionally contains comparable rivals, low-impact icons and historically important places with very different visual impact. Memorials are scored for respectful emotional and historical impact, never entertainment or spectacle of suffering. Do not assume a candidate belongs to a particular score band based on fame or this grouping.

### Dimension-specific calibration

Use these verbal anchors independently for each dimension; the weighted total is an output, never a target.

| Dimension | Around 3 | Around 5 | Around 7 | Around 9 | 10 |
|---|---|---|---|---|---|
| WOW | limited sensory impact | pleasant but ordinary | striking | exceptional worldwide | defensible world benchmark |
| Unique | many close substitutes | familiar type | distinctive combination | very few genuine peers | virtually unmatched experience |
| Story | limited documented importance | local importance | substantial regional or wider importance | exceptional global importance | world-defining significance |
| Vibe | strongly degraded typical setting | neutral or mixed | engaging typical atmosphere | unusually powerful typical atmosphere | benchmark typical atmosphere |
| Visit | major delivery/access/quality problems | mixed delivery and value | generally rewarding | exceptionally reliable and rewarding | benchmark realistic delivery |

WOW uses a genuinely attainable signature moment from a normal permitted visitor perspective, not a drone-only composition, edited photograph, private access, or a once-in-a-lifetime coincidence. Seasonal phenomena may qualify when genuinely characteristic; their likelihood belongs only in Visit. Compare like-for-like scope and avoid rating an entire country, park or city against a single building without specifying the visitor experience. Do not count remoteness, personal fitness, danger, fame, visitor counts, or the catalogue's separate Rarity classification as merit or penalty. In `uniqueness`, score the worldwide scarcity of genuinely comparable visitor experiences, not scarcity of access or remoteness alone. A rewarding feature on a permitted approach inside the defined attraction may contribute through its actual visual or sensory impact; difficulty itself does not score. In particular remove remoteness as a rationale for Dholavira's Visit; assess only documented on-site delivery, structural access, quality and value. Reconsider all five dimensions of the existing anchors, including Acropolis WOW, Matterhorn uniqueness, Škocjan versus other caves, Antelope Canyon and Trevi, without assuming their previous totals are wrong or forcing an increase.

### Scale resolution and difficult cases

WOW bands: 0–4.99 limited impact (0 means none); 5–5.99 ordinary; 6–6.99 pleasant; 7–7.99 striking; 8–8.49 impressive; 8.5–8.99 very impressive; 9–9.49 exceptional worldwide; 9.5–9.74 extraordinarily spectacular; 9.75–9.99 among Earth's most spectacular; 10 defensible world benchmark. Multiple places may earn 10; ties are valid. Normally judge each dimension in 0.1 increments; finer distinctions require explicit comparative evidence. Preserve existing storage precision and exact frozen anchor values; calculate totals deterministically to two decimals.

| Case | Treatment |
|---|---|
| Scale, beauty, multisensory intensity | WOW; not fame or photographic popularity |
| Comparable experiences | Unique; compare actual substitutes worldwide, not just nearby |
| UNESCO designation | Evidence for Story, never an automatic bonus |
| Authenticity, intrusive commercialization, crowd noise | Vibe, when they affect typical atmosphere |
| Photography restrictions, guided-only rules, rushed viewing, limited exploration | Visit, proportional to actual impact; a good guide can improve delivery |
| Queues, closures, weather-dependent delivery | Visit; do not reduce intrinsic WOW |
| High price | Visit only if poor value relative to the experience |
| Drone-only views, remote location, personal fitness | No bonus or penalty; use the permitted visitor perspective |

Owner firsthand observations are useful editorial evidence of real visitor conditions; distinguish observation date and scope from current verified facts. Do not extrapolate personal preferences to all visitors or count a single impact twice.

### Pairwise comparisons and blind validation

Split the 60 reference candidates into 20 cross-category Golden Anchors and 40 category anchors during reconciliation. Select 20 additional disjoint holdout attractions across categories and score ranges before rating starts; avoid aliases and near-duplicate experiences. Holdout results are validation evidence, not published anchors. No new catalogue entities are required.

For each dimension compare a candidate with relevant weaker/stronger peers (or justified ties or one-sided comparisons at endpoints). Include cross-category bridges for extremes. Record direction and reason before choosing a number; do not require all-pairs comparisons. Investigate contradictory comparisons and unsupported rank inversions; never force a strict order or normalize scores to a distribution.

After reconciliation, qualify each materially distinct rating workflow/model configuration on the same held-out panel with reference scores and owner targets withheld from its scoring context. A separate reviewer computes metrics against reconciled holdout references. Initial pilot thresholds (not scientifically established):

- Mean absolute total error ≤ 0.25.
- Mean absolute error ≤ 0.40 for each dimension.
- Absolute mean signed error ≤ 0.15 for the total and each dimension.
- ≥ 90% agreement on preselected unambiguous pairwise orders; exclude reference ties and report denominator.
- Every rated row has verified factual evidence; unknowns remain unknown.

Freeze thresholds before the qualification run; any pilot-driven adjustment needs a documented rationale and a fresh holdout, never tuning to a failed test. Failed workflows must correct their approach and requalify on unseen cases before rating. Reuse qualification for unchanged workflows, not a costly full test for every batch; each batch retains the existing five-row independent spot check and includes cross-batch bridge comparisons. Keep holdout answers out of agent inputs (separate reviewer context; do not claim secrecy from agents with unrestricted repository access).

### Final worldwide attraction audit

Before atomic publication, independently review the deduplicated union of top 100 overall, top 30 per category, top 10 per represented continent, all totals above 9.5, all dimension scores of 10, and a reproducible stratified random sample of up to 150 remaining rated places. Inspect comparable peers, per-batch and per-dimension signed differences on common calibration cases, and material rank inversions. Category mix alone is not evidence of bias. Correct supported discrepancies in owning batch files, rerun validation and recheck affected rankings. No quotas, blanket normalization or forced geographic balance. Record scope, sample seed, findings, fixes and exact revision in the publication review.

### Owner calibration feedback

The owner supports raising Sagrada Família and lowering Acropolis, and rejects an excessive reduction or increase for Škocjan Caves: its spectacular main underground chamber and canyon merit high WOW, but the owner subsequently clarified that the guided-only visit, brief time in the main chamber and reported photography prohibition materially reduce Visit. Verify these restrictions against current official sources. The owner rejects an excessively high overall score; a proposed profile is WOW 9.60, Unique 9.00, Story 9.00, Vibe 9.00, Visit 7.20 (weighted total 9.00). Compare caves on uniqueness separately; the existence of other great caves does not diminish visual impact. The following editorial targets guide reconciliation, not exact validator anchors until the five dimensions and evidence have been reconciled.

| Attraction | Initial total | Proposed total |
|---|---:|---:|
| Victoria Falls | 9.40 | 9.55 |
| Sagrada Família | 9.32 | 9.45 |
| Matterhorn | 9.12 | 9.45 |
| Škocjan Caves | 9.07 | 9.00 |
| Acropolis | 9.22 | 8.85 |
| Upper Antelope Canyon | 8.22 | 8.80 |
| Jungfraujoch | 7.95 | 8.30 |
| Trevi Fountain | 7.13 | 7.85 |
| Dholavira | 7.84 | 7.10 |
| Four Corners Monument | 4.30 | 4.30 |

Only the explicitly named owner directions above are binding; other targets are editorial proposals. Keep these targets hidden during independent scoring. Never reverse-engineer dimension scores to hit a target total; explain material deviations during reconciliation.

### Bounded evidence and freeze

1. Use agents with working web access for factual research and at least one vision-capable reviewer for visual comparisons. Record official sources first, representative visitor-perspective images where available, exact scope and comparable peers. Never fabricate sources or use image popularity as evidence. Lack of access is not a negative score.
2. Two independent rating passes over the same panel, using different model families where available, without seeing each other's numbers or existing anchor scores. Record five scores and concise evidence per candidate. Existing anchors are revealed only during reconciliation. Keep intermediate scores out of published seeds.
3. Reconcile any dimension disagreement of 1.0 or more or total disagreement of 0.5 or more, and every proposed dimension score of 9.5 or more, with a named comparison and evidence. Resolve disagreements editorially, not by blind averaging. Review coverage of low/middle/high values in each dimension; do not force a distribution or invent low scores. If evidence is insufficient, replace the candidate or leave it out with a reason; never freeze an unsupported numeric anchor.
4. Complete the holdout qualification and freeze the final attraction anchors in the existing TSV, recompute half-up totals, update the guide's anchor summary, and validate canonical/alias identity, source links, exact anchor enforcement and existing validator tests. Keep airport rows unchanged. Record the independent review and reconciliation evidence in the calibration PR. The merge of that PR is the sole approval; no separate owner confirmation.
5. Every subsequent attraction batch compares each rated row with relevant frozen peers, including a cross-category anchor when assigning an extreme score. Before atomic publication, audit cross-batch nearest peers and extreme values across all categories, resolving material inconsistencies rather than applying a blanket normalization. Existing five-row spot checks remain the minimum, not a substitute for this audit.

## Airports

Airports use the same five keys, read for an airport:

| Key | Reading for an airport |
|---|---|
| `wow` | The spaces a typical passenger sees, and the approach or setting |
| `uniqueness` | Scarcity of comparable airports |
| `significance` | Aviation-historical or network importance |
| `atmosphere` | Calm, comfort and sense of place |
| `experience` | The typical passenger journey: immigration and transfer speed, amenities, reliability |

Rate the airside and standard journey of a typical passenger. A landside highlight that transit passengers cannot reach without immigration (Changi Jewel) counts only for the share of passengers who can reach it.

A typical passenger includes the night. Many hubs run their transfer banks late in the evening and overnight. A signature attraction with opening hours (Changi's Rain Vortex runs 10:00–22:00, and its butterflies are active only in daylight) counts for `atmosphere` and `experience` only in proportion to the passengers who can see it working. An attraction that is closed, under renovation or unconfirmed counts as unavailable until an official source says it is open. `wow`, `uniqueness` and `significance` still score the airport at its best, so this rule never moves rarity or the intrinsic view.

Airports rank only against airports (TV-1033), and they feed the Crown Jewels edition criteria ([travel intelligence](../../product/TRAVEL_INTELLIGENCE.md#crown-jewels)).

## Research rules for batches

These apply to TV-1030 onward:

- One cited source per changed value, from official sources first. The source supports the facts; the number is editorial.
- Record one or more distinct same-subject anchors each changed row was compared with: attraction anchors for attractions, airport anchors for airports. If the nearest official anchor is distant in type, explain a closer real-world comparator in the note; compare individual dimensions as well as the total.
- Unknown stays unknown: never extrapolate, and never fill a collection with provisional scores.
- Preserve established, reviewed intrinsic values unless comparative evidence supports inflation or deflation; explain any change. First-pass candidate corrections are not established scores: reassess all dimensions against the anchors and explain material changes in either direction.
- The reviewer spot-checks five random rows per batch against the anchors and their sources.
- A row whose place is an anchor copies the applicable anchor's values exactly. The validator enforces this. Any existing draft attraction rows must be revalidated against the frozen attraction anchors before publication.

## Worldwide rating roadmap

Merging this guide approves the rubric. The batch tickets below depend on TV-1000; attraction and reseed batches additionally require the merged expanded attraction calibration PR described above. Airport dispatch is unchanged. TV-1030 to TV-1032 also depend on implemented TV-902 (PR #344), which supplies their seed file; TV-1033 depends on its score schema. Closing #344 without merging the implementation does not satisfy either dependency.

### Scope

| Subject | Population | Batches | Tickets |
|---|---|---|---|
| Existing seeds | The 321 rows of `approved-sight-score-seeds.tsv` (TV-902), keyed `seed:<seed key>` | `reseed-01` to `reseed-03`, 107 each, in seed-file order | TV-1030–TV-1032; TV-1034 publishes them together |
| Attractions | Every `shortlist.tsv` row at manifest freeze, except the 112 already seeded under their own `candidate:` key: 3,231 places | `attractions-01` to `attractions-34`, 90–98 each, grouped by category and country so that comparable places are rated side by side | TV-1101–TV-1134 |
| Airport benchmarks | The 100 airports with the most passengers in `airport-passengers.tsv` | 1 | TV-1048 |
| Airport Crown Jewels candidates | RARE-or-rarer airports with scheduled service and an aviation trait or special approach (pool from TV-1045), screened by TV-1046 | 1 (nominated only) | TV-1047 |

Other airports stay unrated and are shown as "not rated", never as a low score. Rating thousands of small airports that cannot reach the Crown Jewels gates would add cost without changing any decision. A later nomination can add one through a new batch.

### Files

- `ratings/manifest.tsv` (`batch`, `place_key`) freezes which batch owns each place. It was generated once by `generate_rating_manifest.py --seeds <TV-902 seed file>` from PR #344's head. Later shortlist additions go into a new delta batch and never reshuffle frozen batches. If PR #344 changes its seed list before merging, TV-1030 to TV-1032 correct their own `reseed-*` rows.
- A shortlist place that is one of the seeds under another key (`sight:`, `unesco:` or `curated:`) is marked `SEEDED` in its attraction batch, with its `seed:<seed key>` named in the note.
- Each batch writes one file, `ratings/<batch>.tsv`, with this exact header:
  `place_key	subject	rubric	status	wow	uniqueness	significance	atmosphere	experience	total	compared_with	source	note`
  - `rubric` is `v0.4`.
  - `status` is one of:
    - `RATED`: all five values and the half-up total are filled.
    - `SEEDED`: the place is one of the 321 seeds. The note names its seed key and the scores stay empty, so no place is rated twice.
    - `UNKNOWN`: the evidence is insufficient. The note gives the reason and the scores stay empty.
  - `compared_with` names one or more anchors.
- `python3 docs/research/top-1000/validate_ratings.py` checks every file:
  - the header and allowed values
  - ranges 0–1000 and the exact total
  - `https://` sources
  - batch ownership from the manifest
  - unique keys across all files
  - exact anchor values
  - one rubric version across all files
  The Top 1000 research workflow runs it through its unit tests.

### Consistent rankings while recalibration is underway

The product shows **one ranking per subject, from one source and one rubric**. Nothing else is published.

- **One rubric at a time.** The validator rejects a mix of rubric versions across batch files. A rubric change re-scores every file before any of them merges.
- **One published source: the repository seed files.** From TV-1092 on, `current_sight_score` ranks only rows that the seed runner manages (`repository_managed IS TRUE`). Operator rows and legacy rows without an origin stay stored, untouched, but are never shown or ranked. A seed is never hidden by one: if a seed binds an entity that holds an operator row, or a legacy row with different values, startup fails and names the key, and `data-doctor.py` reports it as an error. `scripts/import-reviewed-sight-scores.sql` is removed. A rating reaches the product only through a reviewed seed-file PR that passes `validate_ratings.py`.
- **No stale leftovers.** The seed runner deletes a repository row whose key left the seed files, in the same transaction as the upserts. Removing a row from a seed file therefore unpublishes it on the next start.
- **UNKNOWN is never published.** An `UNKNOWN` batch row keeps no old value. TV-1034 removes such a seed row, so the place reads "Not rated yet" rather than showing a v0.3 score next to v0.4 scores.
- **Atomic product switch, per subject.**
  - The existing seeds switch to v0.4 together in TV-1034.
  - The worldwide attractions join that ranking together in TV-1094, after every attraction batch is complete.
  - Airports publish together in TV-1096.
  Each switch is one commit, applied by the seed runner in one transaction; if any row fails validation, the runner rolls back and the previous ranking stays whole. The offline place snapshot is replaced as a whole by its ETag, so a device never mixes two versions.
- **One generator.** `docs/research/top-1000/publish_ratings.py --subject seed|attraction|airport` turns validated batch files into seed rows. TV-1034 adds it with the `seed` subject; TV-1094 and TV-1096 add the other two. It refuses partial coverage and a mixed rubric. It writes only `RATED` rows: `UNKNOWN` rows and `SEEDED` aliases are listed in its output and never written.
- **The label follows the data.** Every published score carries the methodology label `0.4`. A test fails if any published row carries another label. Clients accept `0.3` and `0.4` from TV-1092 on, before any server emits `0.4` (TV-1034), so neither a cached snapshot nor a released client fails to decode.
- **No partial edition.** `validate_ratings.py --rank` refuses to print a ranking for a subject while any manifest row of that subject has no row in its batch file, or while a `SEEDED` alias points at a seed with no `RATED` or `UNKNOWN` re-score. A documented `UNKNOWN` settles coverage without being ranked, so one unknown place never blocks a ranking. An anchor is always `RATED`. Collections and editions are generated only from complete coverage (TV-1091).
- **No new versioning machinery.** There is no version column, no staging table and no feature flag. The review reference and the date on each row record which pass produced it; Git history records the rest.
- **Airports and attractions never share a ranking.** TV-1033 keeps separate tables and views.

### From research rows to product features

| Step | Attractions | Airports |
|---|---|---|
| Rate | TV-1030–TV-1032 (seeds), TV-1101–TV-1134 (worldwide) | TV-1048 (busiest 100), TV-1045–TV-1047 (Crown Jewels nominees) |
| Store and read | TV-902 schema; TV-1092 one source; TV-1093 sharded seed files | TV-1033 |
| Publish in one commit | TV-1034 (seeds), TV-1094 (worldwide) | TV-1096 |
| Catalogue identity | TV-1095 makes published world sights visit-capable canonical attractions | existing airport entities |
| API and offline | the existing place snapshot and entity cards (TV-902) | TV-1097 adds the score to the offline airport snapshot |
| UI | the existing score profile, sort and Top N filters (TV-902); editions TV-1091 | Airport Passport TV-1043 and TV-1097; Crown Jewels TV-1044 and TV-1098 |
