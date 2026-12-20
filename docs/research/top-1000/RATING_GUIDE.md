# Tripventory rating guide v0.4: intrinsic appeal and realistic experience

Status: v0.4 amends the v0.3 scoring contract of TV-902 (PR #344, `scoring-calibration-v03.md`). **Merging the PR that adds this file is the owner's approval of v0.4 and its anchors.** There is no separate approval step or tooling. No worldwide rating batch starts before that merge.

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
3. **On-site quality:** paths, interpretation, time allowed.
4. **Value:** price relative to the experience.

### No double counting

Each friction source lands in exactly one dimension:

- **Crowding that changes the feel** (noise, jostling, no quiet moment) goes to `atmosphere`.
- **Crowding that blocks access** (sell-outs, queues, caps) goes to `experience`.
- **Weather, season or light that removes the signature moment** goes to `experience` only. `wow` scores the moment itself.
- Intrinsic dimensions are **never** reduced for friction.

### Calibrate the actual visit, not convenience or prestige

- Score the signature view or sensory encounter in its own right. Photographic potential means the real composition, scale and setting visible to the visitor, not social-media popularity, drone-only angles or an edited promotional image.
- A rewarding approach **inside the attraction's defined visitor experience** (a walk between viewpoints or a climb to a shrine) can contribute to WOW and Vibe through the views and emotional character. Do not reward danger, athletic difficulty or the journey to the region; do not deduct points simply because a visitor has to walk uphill.
- Assess delivery, access, on-site quality and value independently. Ordinary timed entry, a dress code or reasonable queuing does not on its own turn an excellent visit into a mediocre one. A severe restriction on the time spent at the actual highlight, a photography prohibition, a replica instead of the original, or a normally inaccessible interior can materially reduce what the visitor receives. Do not rate an inaccessible component as though it were part of the ordinary visit.
- The same queue cannot be a second atmosphere penalty unless separate evidence shows crowding changes the on-site atmosphere. Distinguish total tour length from time in front of the highlight; do not infer a stop duration from a route duration. Compare comparable limits on independent viewing and photography, not a blanket penalty for guides. Ordinary weather variability or a dated closure goes in planning information, not the durable score. A documented, recurring limitation that materially changes the normal experience can affect Visit, not intrinsic WOW.
- A UNESCO inscription is evidence of significance, not automatic evidence of WOW or global uniqueness. Compare the exact visitor experience against similar experiences (palace to palace, cave to cave, observation deck to observation deck); a broader property or dispersed group is not evidence for the entire experience of a single component.
- Use the existing same-subject anchors as numerical guardrails and cite comparable real places in the note when no close anchor exists. Do not compare an attraction with airport anchors, even as a proxy for an adventurous arrival. Maintain the existing anchors and formula in every batch; do not target a fixed distribution or promote every famous site.
- Explain material dimension changes with concrete observable facts and the comparison, not a generic crowd/heat/remote-location note. If a claim or visit scope cannot be substantiated, leave it out or use UNKNOWN for insufficient evidence.

### Never scored

These stay out of every dimension, as in v0.3:

- the distance or effort to reach the region
- personal fitness, danger or thrill
- rarity, TP, visitor counts as popularity
- entrance fees, except as price relative to the experience inside `experience`

### Two read-time views, no new storage

The UI can derive two views at read time:

- **Intrinsic** = (30·wow + 25·uniqueness + 20·significance) / 75
- **Realistic** = (15·atmosphere + 10·experience) / 25

The weighted formula and scale stay the same. The anchor table displays exact weighted totals rounded half-up to two decimal places. A v0.3 rank is not directly comparable to a v0.4 rank until the affected places have been recalibrated under the same definitions. Rarity and WOW stay independent; this guide never changes rarity.

## Anti-inflation anchors

On the scale, 10 is the world benchmark for that dimension, and few places reach it. The v0.3 seed has a median total of 8.57 and a maximum of 9.84, and its `atmosphere` never falls below 7.1 (mean 8.88). That pattern shows realistic experience was under-weighted, not that every famous place feels magical in practice.

Before giving 9.5 or more in any dimension, name the comparable places and say why this one beats them.

The [anchor set](rating-anchors-v04.tsv) fixes reference points, each with sources. Each row carries:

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
| Dholavira | attraction | 7.84 | — | High significance with modest visual impact; remote |
| Trevi Fountain | attraction | 7.13 | — | A famous icon whose reality is crowded |
| Four Corners Monument | attraction | 4.30 | — | Low anchor: a marker, not an experience |
| Singapore Changi | airport | 8.24 | — | A typical passenger includes night transfers: Jewel is landside and the signature attractions close or go inactive at night |
| Lukla (Tenzing-Hillary) | airport | 8.34 | — | Airport benchmark for uniqueness; weather makes Visit unreliable |

Reuse the official exact subject ID when it exists (for example, `candidate:sagrada-familia` is the reviewed seed key for the basilica, not the serial Gaudí property). Place keys for anchors without an existing published identity are provisional references (`candidate:`, `airport:`). TV-1030 and TV-1033 bind them to canonical IDs. The anchors are not imported as seeds.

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
- Record the same-subject anchor each changed row was compared with. For a distant anchor, explain the closer real-world comparator in the note; compare individual dimensions as well as the total.
- Unknown stays unknown: never extrapolate, and never fill a collection with provisional scores.
- Preserve established, reviewed intrinsic values unless a concrete comparison shows clear inflation or underestimation. First-pass candidate corrections are not established scores: reassess all dimensions against the anchors and explain material changes in either direction.
- The reviewer spot-checks five random rows per batch against the anchors and their sources.
- A row whose place is an anchor copies the anchor's values exactly. The validator enforces this.

## Worldwide rating roadmap

Merging this guide is the only approval. The batch tickets below depend on TV-1000 and become dispatchable on that merge. TV-1030 to TV-1032 also depend on implemented TV-902 (PR #344), which supplies their seed file; TV-1033 depends on its score schema. Closing #344 without merging the implementation does not satisfy either dependency.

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
- A shortlist place that is one of the seeds under another key (`sight:`, `unesco:` or `curated:`) is marked `SEEDED` in its attraction batch, with its `seed:<seed key>` named in the note. Where the reviewed seed catalogue is present, the validator enforces explicit preview ID overrides, canonical curated slugs, exact same candidate keys and exact UNESCO-ID shortlist keys. These are reviewed identity matches, not fuzzy matches; other aliases still need scope review.
- Each batch writes one file, `ratings/<batch>.tsv`, with this exact header:
  `place_key	subject	rubric	status	wow	uniqueness	significance	atmosphere	experience	total	compared_with	source	note`
  - `rubric` is `v0.4`.
  - `status` is one of:
    - `RATED`: all five values and the half-up total are filled.
    - `SEEDED`: the place is one of the 321 seeds. The note names exactly one existing manifest reseed key and the scores stay empty, so no place is rated twice.
    - `UNKNOWN`: the evidence is insufficient. The note gives the reason and the scores stay empty.
  - `compared_with` names one or more anchors.
- `python3 docs/research/top-1000/validate_ratings.py` checks every file:
  - the header and allowed values
  - ranges 0–1000 and the exact total
  - `https://` sources
  - batch ownership from the manifest
  - unique keys across all files
  - exact anchor values (an anchor alias must point to its own anchor re-score)
  - exactly one valid manifest reseed target for each SEEDED shortlist row
  - one rubric version across all files
  Use `--batch attractions-02` (or the delivered batch name) to additionally require every manifest row owned by that batch. Missing other, not-yet-delivered batches do not fail this check.
  The Top 1000 research workflow runs it through its unit tests, including complete coverage of every committed batch file.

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
