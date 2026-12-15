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
- Validate the selected snapshot with `python3 docs/research/top-1000/validate.py --file docs/research/top-1000/shortlist.tsv --coverage`. Require exactly 3,000 unique IDs, matching rows in the nomination pool, no unresolved exact name/alias collisions and explicit review of semantic overlaps. Coverage counts are informational, not targets.
- December 15 editorial correction: 167 replacements versus the first 3,000-row shortlist, including omitted icons, duplicate and scope corrections, and weaker entries moved out of the selection. This is a targeted review, not independent source verification or a final ranking. The remaining unverified nominations must be checked before scoring.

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
