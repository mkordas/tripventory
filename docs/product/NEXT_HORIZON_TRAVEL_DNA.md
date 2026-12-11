# Travel DNA — Your journeys tell a story

**Polish:** Podróżnicze DNA. Detailed proposal for NH-13/14; extends [The Next Horizon](NEXT_HORIZON.md), [The Tripventory voice](NEXT_HORIZON_VOICE.md) and existing footprint, collections, flight and trip projections. This is a descriptive identity based on **recorded travel**, not personality, genetic data, a psychological assessment, a global leaderboard or an achievement. No new TP, rarity, mandatory quiz, external AI or paid API.

![Travel DNA profile and archetype designs](next-horizon-art/13-travel-dna.svg)

## 1. What the user actually gets

A beautiful personal profile created automatically after confirmed history changes. The app answers three independent questions: **where does your atlas reach, what places appear in it, and how do you travel?** A fourth optional rhythm facet describes repeated visits where recorded episode evidence is reliable.

The product's promise is “Your travels tell a story” / “Twoje podróże opowiadają historię”. The primary label is a readable combination of observed motifs, not a title earned by spending more money. Onboarding shows factual facets even with one qualifying memory. A named profile appears only after enough evidence for the relevant rules. No zero-score radar for an empty or flight-only history.

```text
TRAVEL DNA                          Based on recorded history
WILD ATLAS · ISLAND HOPPER
Zew natury · Wyspiarska dusza

Where you go       9 island states / 18 recorded states
What you collect   14 natural wonders / 20 classified attractions
How you travel     24 recorded flown airports
[ Why this is my DNA ]    [ Preview my card ]

Explore the other chapters:
  Nature 14/20 · Mountains 8/20 · Heritage 6/20
  Aviation 24 airports · 6 aircraft types (known)
```

All counts are illustrative, not the owner's history. The percentages describe overlap-prone sets, not proportions of time, trips, motives or the person. A neutral alternative is available for any gender (“Wyspiarska dusza”, “Zew natury”, “Świat w ruchu”). Gendered Polish collector names may be shown as editorial archetype names or user-selected wording; avoid inferring gender. Default Polish sentence forms are neutral.

## 2. Evidence contract

Create a bounded read-only aggregate over confirmed eligible records and stable canonical IDs using current footprint/projection services. One visit can legitimately appear in multiple semantic facets (a volcanic national park is nature, volcano and park); within a facet deduplicate canonical identity. Never add overlapping shares to 100%, combine unlike raw counts into a single score, or compare quantity of flights directly to quantity of attractions. Classifying a visit to a mountain as a mountain landscape is not proof of summiting it. No airport → city, no flight route → ocean/land visits, no home/base inference, no travel days, no assumed transport mode or trip association. Exclude planned/cancelled/soft-deleted and unconfirmed proposals; actual diverted endpoint only.

### Denominators and eligibility

- **C:** unique qualified canonical UN-193 country memberships as an initial fixed rubric baseline, not the user's current personal lens. Proposed choice for stable comparisons, pending review. Island-state numerator is a reviewed explicit subset of this same universe, not all island attractions or every territory. Do not mix parent and dependent territory IDs; later separately labelled territory edition only with owner-approved mapping. Record total and classification availability; if subset incomplete/ambiguous, do not classify missing labels as false.
- **A:** unique qualified canonical attractions for which relevant tag membership is known and reviewed. Use explicit supported category/set mapping and complete classification for each predicate; unknown classification is excluded and counted separately. A multi-geometry/serial attraction counts once. Nature/heritage/mountain/volcano/waterfall/park overlap, but each numerator is a subset of its predicate's A. All percentages on the same display must state the denominator or show count only if denominators differ. Do not infer city visit from nearby POI or flight; OD-11 curated capital/Top Cities only.
- **Premote:** qualifying distinct physical place entities with complete reviewed remote classification; no general low rarity = remote shortcut, no danger/safety tags. Exclude airports flown in transit unless a separate explicitly aviation-only facet is defined. If no approved remote set exists, hide rule.
- **M:** distinct completed transport segments with known mode in existing flight/trip model; one segment once across imports/explicit linked activity. Normalize approved mode categories; include eligible flights, road, rail, sea as supported, exclude unknown. If heterogeneous segment granularity or overlap cannot be reconciled, show separate factual mode counts and suppress ratio/multimode labels. No travel-time/distance assumption. Use only a consistent canonical leg definition; never turn each GPX point into a leg.
- **R:** distinct qualifying place entities whose recorded visit episodes can establish separate visits (not duplicate check-ins or imports). Require comparable episode semantics; missing dates/ambiguous repeat status excluded. If unsupported, defer RETURN and show no negative inference.
- **regions:** distinct approved macroregions represented by qualified C, using explicit versioned mapping (no guessed continent for transcontinental state); total C as support. Geographic breadth is about recorded country coverage, not physical coordinates. 
- **groups:** unique completed, approved, distinct Country Seals/World Sets memberships, aliases deduplicated; require completed groups spanning >=2 region families for supported and >=3 for strong, based on approved family mapping. No TP or new award. If group manifest not approved, defer.
- **cities:** distinct qualifying capitals and Top Cities 250 union, no double count, total support = qualified canonical countries C, with >=3 represented countries among these cities for supported and >=5 for strong. No city stats outside OD-11.
- **airports:** distinct eligible flown airports using current collector status (transit can count airport), support = completed qualifying flight segments. Ground visits not evidence for flight pattern. Do not award rare airport label based on risk.
- **types:** distinct known canonical aircraft types flown, support = distinct completed segments with known type, not guessed assignment. Require >=60% known aircraft coverage among eligible completed flights for a named fleet profile. Show observed type count even if coverage insufficient, with unknown count.
- **modes:** number of distinct known mode families each supported by >=3 distinct eligible completed legs, support = M. Requires coverage >=70% known modes among relevant recorded transport segments and non-overlapping leg identity. Do not infer walking from GPS without supported mode.
- **polar:** distinct actual qualifying physical-presence locations resolving the approved polar latitude predicate; support = count of distinct recorded physical visit locations with adequate spatial evidence. Catalogue PRIMARY pins, summit elevation and overflight are not user coordinates (OD-12). Requires reviewed predicate, sufficient precision and distinct stable identities; defer if unavailable.

For each ratio, show numerator, denominator and unknown count; if known classification among the relevant recorded domain is <70%, withhold named profile for that ratio even when count threshold is met. Classification coverage is only coverage of recorded data, not completeness of lifetime history. No inference of religion, ethnicity, politics, income, risk appetite, health, age, relationship status or nationality. Visiting heritage sites is not evidence of personal beliefs.

## 3. Algorithm: independent motifs and explainable gates

A simple deterministic rules engine, not trained ML. All thresholds below are **initial product hypotheses** for owner review and fixture/user testing; not scientific measurements. The app displays factual evidence, not a 0–100 DNA score. A “strong” internal match is merely a more selective rule, never a higher human status or rarity.

Use two bands per archetype: SUPPORTED and STRONG. Require a minimum evidence base and any additional availability guard before evaluating; fail closed to UNKNOWN when unavailable, not zero. If enough evidence but predicate is below threshold, do not name that archetype; this is not evidence that the user dislikes that style. For ratio facets apply both distinct numerator count and share; this avoids 1/1 yielding an archetype, and a single category can still be visible as a factual facet.

```text
if !sourceAvailable || !coverageSufficient || base < minBase:
    return UNKNOWN
if distinctCount >= strongMin && share >= strongShare && extraStrongGate:
    return STRONG
if distinctCount >= supportedMin && share >= supportedShare && extraSupportedGate:
    return SUPPORTED
return NOT_MATCHED
```

Absolute-only rules omit share. Use integer cross multiplication (100*n >= percent*d) rather than floating-point rounding; no divide-by-zero. Require n<=d for ratio predicates. For non-ratio rules, support base may be a different count (e.g. completed flights for distinct airport count); never display n/base as a share. For all named motifs show “Why it fits” with numerator, denominator where applicable, explicit threshold and 1–3 examples from existing evidence links (private). No raw user facts sent elsewhere.

### Proposed archetype catalogue: 19 names

Names are positive, evocative descriptions of *recorded* patterns. The machine-readable [rule proposal](travel-dna-proposal.json) contains the same thresholds and minimum bases. Not runtime data; no new canonical IDs or approved achievement manifest implied.

| Stable rule ID | English | Polski | Axis | Supported (count/share) | Strong (count/share) |
|---|---|---|---|---|---|
| ISLAND_HOPPER | Island Hopper | Wyspiarska dusza | geography | 4 & ≥30% | 8 & ≥50% |
| WORLD_WEAVER | World Weaver | Odkrywca kontynentów | geography | 3 | 5 |
| REGION_COLLECTOR | Region Collector | Kolekcjoner krain | geography | 3 | 6 |
| FAR_CORNERS | Far Corners Explorer | Odkrywca krańców świata | geography | 4 & ≥25% | 8 & ≥45% |
| NATURE | Wild Atlas | Zew natury | places | 5 & ≥40% | 10 & ≥65% |
| HERITAGE | Time Wanderer | Wędrowiec przez wieki | places | 5 & ≥35% | 10 & ≥60% |
| MOUNTAIN | Mountain Soul | Górska dusza | places | 4 & ≥30% | 8 & ≥50% |
| VOLCANO | Volcano Hunter | Łowca wulkanów | places | 3 & ≥20% | 6 & ≥35% |
| WATER | Waterfall Wanderer | Łowca wodospadów | places | 3 & ≥20% | 6 & ≥35% |
| WILD_PARKS | Park Explorer | Odkrywca dzikiej przyrody | places | 4 & ≥30% | 8 & ≥50% |
| URBAN | City Collector | Kolekcjoner miast | places | 5 | 12 |
| AVIATION | Runway Nomad | Nomada lotniczy | movement | 8 | 20 |
| FLEET | Sky Collector | Kolekcjoner skrzydeł | movement | 4 | 8 |
| OVERLAND | Road & Rail Explorer | Odkrywca lądowych szlaków | movement | 5 & ≥50% | 12 & ≥70% |
| RAIL | Rail Nomad | Nomada kolejowy | movement | 5 & ≥35% | 12 & ≥60% |
| SEA | Ocean Voyager | Wędrowiec mórz | movement | 4 & ≥25% | 8 & ≥45% |
| RETURN | The Returner | Dusza powrotów | rhythm | 4 & ≥25% | 8 & ≥45% |
| MULTIMODE | The Wayfinder | Odkrywca wielu szlaków | movement | 2 | 3 |
| POLAR | Polar Wanderer | Wędrowiec polarny | geography | 2 | 4 |

Rule-specific minimum bases are in the manifest; extra gates above are required. For REGION_COLLECTOR, the minimum base is eight canonical countries (not eight completed groups); for WORLD_WEAVER and URBAN it is also eight canonical countries. For ISLAND, C >=10; for NATURE/HERITAGE, A >=12; for small specialist categories, A >=8–10; for aircraft, at least 10 known-type flights plus coverage. Counts may overlap among archetypes. Named profile is not a badge or achievement, no rarity tiers, no claim of uniqueness or “top X%”.

### Stable composition without arbitrary cross-domain ranking

Compute one candidate per rule with its independent evidence. For each axis, choose at most one headline motif and up to two supporting motifs. Use STRONG before SUPPORTED *within the same axis*, then the manifest array order as the initial stable editorial order (not a numerical comparison of unlike counts). Avoid claiming a single winning type when multiple strong distinct themes are equally supported. Use editorial priority to pick a display order only, and label other strong themes as also fitting. Within places, if a supported specialist is nested in an equal-or-weaker broad motif (e.g. volcanoes within nature), use the specialist as the axis headline and broad motif as supporting evidence; do not hide the rest of the atlas. Explicit containment is from approved mapping, not inferred from names. Never compare the numeric strength of two different domain scales.

Primary profile headline: combine at most two available **different-axis** motifs, with deterministic axis order places → geography → movement → rhythm, only from matched rules. Prefer STRONG motifs for inclusion when available; this is a display policy, not a ranking of the user's interests. If three or four qualify, show remaining motifs as separate chips. If only one qualifies, use it; if none, show factual “Your DNA is taking shape” / “Twój profil podróżniczy nabiera kształtu”. Do not manufacture a generalist from sparse data. Optional later label **Atlas Mosaic / Mozaika podróży** when at least three axes have independently matched motifs; it describes breadth across recorded domains, not a superior class. User can hide a facet or choose one of matched motifs as a presentation preference only, never alter evidence or algorithm. No preference persistence needed for MVP.

Example combinations:
- **Wild Atlas · Island Hopper / Zew natury · Wyspiarska dusza**
- **Mountain Soul · Road & Rail Explorer / Górska dusza · Odkrywca lądowych szlaków**
- **Time Wanderer · City Collector** is not a two-axis identity because both are places; show the second as supporting motif.
- **Runway Nomad · World Weaver / Nomada lotniczy · Odkrywca kontynentów** (display axis order may put geography first; copy card can use whichever eligible motif user selects later).
- **Volcano Hunter · Ocean Voyager / Łowca wulkanów · Wędrowiec mórz**
- **Atlas Mosaic / Mozaika podróży**, with geography, places and movement chips, only when independent evidence exists.

Avoid a single global numeric Travel DNA meter, forced ranking, roulette-style archetype change, “unlock your true personality”, or rare/mythic traveler titles. Do not use XP/TP for classification. Presentation should make clear the profile reflects the records currently available.

## 4. Worked examples and algorithm checks

The [reference fixture file](travel-dna-fixtures.json) uses synthetic aggregates and deliberately tests missing evidence, minimum support, thresholds, overlap and incomplete imports. Fixtures are not production data. Expected outcomes are from the gates above, not a model's opinions.

| Example | Input | Result |
|---|---|---|
| First recorded island state | 1 island / 1 country | factual count, no named type |
| Island-heavy history | 9 island states / 18 countries, known classification | STRONG Island Hopper |
| Many countries, little island emphasis | 9/80 | no island motif; nine states still shown as factual facet |
| Nature + heritage overlap | 14/20 nature, 12/20 heritage, 8/20 mountains | strong nature and heritage; supported mountain; display other matches, do not add shares |
| Flight-only import | 24 flown airports, 60 flights; no attraction records | Runway Nomad where supported; no conclusions about nature/heritage or cities |
| Partial aircraft history | 8 types, 10 known flights of 100 | factual 8 types, fleet archetype withheld |
| Unknown attraction tags | 10/12 known nature, 12 classified of 30 relevant attractions | 40% coverage; withhold nature archetype |
| Road & rail mix | 12 overland / 18 known legs; 18/30 known overall is only 60% | insufficient ratio coverage; show known counts without label |
| Repeat log duplicates | multiple imported copies of same flight/visit | identical aggregate and profile |
| New confirmed visit | actual new ID in approved set | recompute from actual current facts; no score/reward |
| User edits old date/visit | supported membership removed | derived identity updates quietly, explain changed facts |
| Catalogue update | same history, updated tags | label “methodology/catalogue updated” if comparable version info exists; no fake new journey |

Boundary tests: equal exact percentages; n>d invalid; zero denominator; unknown vs known zero; count and share both required; group family minimum; city union and country support; mode coverage and duplicated/linked legs; transboundary scope, user lens switches, actual diverted airports, unapproved set/tag, undated confirmed facts where dates unnecessary; no synthetic facts; no political/sensitive inference.

## 5. Design: a beautiful personal signature

Use existing Material 3 surfaces and original compact vectors. One 4:5 portrait or wide adaptive profile card: headline label(s), three separate motif chips with icons, 2–3 factual evidence rows and “Why this is my DNA”. No fake radar axes. A visual Worldmark can be paired with Travel DNA as decorative aggregate art, but never a numerical chart comparing unlike units. For factual ratios use individual horizontal bars with exact label and denominator; counts-only facets use icons and text. Empty/unknown represented as text “Not enough recorded evidence”, not a zero bar. Use 48 dp minimum touch targets, responsive width, localized wrapping, high contrast, no color-only states. No maps or extra images necessary.

Archetype visual grammar: circle/rounded square in 48×48 viewBox; distinctive single motif (islands, mountain, arch, plane, rail, wave, constellation, path). Two or three flat theme colors, no rarity border, no gradient or image provider. Icons may reuse Country Seals or existing CollectibleEmblems where semantic match is clear; prototype art is illustrative not production assets. Stable icon per rule; display in both light and dark. On first sufficient profile, show static identity card with optional 150–250 ms fade; never animate every recomputation. No achievement or haptic for archetype change. Share card uses existing Collector Studio 4:5 / 9:16 with approved aggregate snapshot, explicit preview, optional name, no raw flight rows, exact timestamps, GPS or detailed itinerary (OD-07). No public inference of home or future plans.

## 6. Travel DNA over time — optional second chapter

Separate lifetime profile from selected recorded year/era. Only compare like-for-like canonical lens, classifier/rubric version and supported period selection. Undated or interval-overlapping records excluded from year slices, counted separately. Require minimum evidence per period; no false claim of change when past data was only imported later. Use current confirmed activity date, not import date, and distinguish retrospective record additions from actual recent travel. Do not introduce persistent snapshots until existing storage and account deletion semantics are reviewed. No “you became more adventurous” or value judgement; use “More of your recorded discoveries were nature places in this period.” For incomplete years show factual independent counts. No automatic annual message or push.

## 7. Copywriting and localization

| Surface | EN | PL |
|---|---|---|
| Header | Travel DNA | Podróżnicze DNA |
| Lead | Your journeys tell a story. | Twoje podróże opowiadają historię. |
| Evidence | Based on your recorded travels | Na podstawie zapisanych podróży |
| Geography | Where your world reaches | Dokąd sięga Twój świat |
| Places | What you discover | Co odkrywasz |
| Movement | How you travel | Jak podróżujesz |
| Rhythm | Places you return to | Miejsca, do których wracasz |
| Detail | Why this fits your history | Skąd taki profil? |
| Mixed | Many sides of your atlas | Wiele oblicz Twojego atlasu |
| Sparse | Your DNA is taking shape. | Twój profil podróżniczy nabiera kształtu. |
| Unknown | More recorded evidence needed | Potrzeba więcej zapisanych danych |
| Known example | 14 of 20 classified attractions are natural wonders. | 14 z 20 sklasyfikowanych atrakcji to cuda natury. |
| Share | My world, my story. | Mój świat, moja historia. |

English and Polish labels supplied in the catalogue; other five locales need natural equivalents and review against actual packs before release. Localize full sentences and numerals; no concatenation of masculine/feminine words or guessing gender. User can dismiss or hide Travel DNA. Existing navigation stays unchanged; Overview highlights one card, Achievements/Collector Studio can present detail and export. No new tabs.

## 8. Implementation and delivery

- **NH-13a factual facets (XS/S):** existing confirmed footprint and set/flight counts; one aggregate DTO or extend existing projection only if necessary. Show counts and evidence; no named labels. 
- **NH-13b reviewed rule manifest (S/M):** typed Kotlin pure evaluator, static versioned rules in existing resource conventions, thresholds and approved sets mapped to existing IDs. Start with ISLAND only if classification reviewed, NATURE/HERITAGE only if complete classification, AIRPORT/FLEET if reliable. Add specialist rules only when their data contracts exist. No rule DSL or new database. Validate manifest references and locale keys. 
- **NH-14a profile UI (S):** one responsive card + evidence drawer, existing icon resources, stable headline composition and hide option. Use a single existing projection per request, no full GeoEntity graph; aggregate over user-touched entities with bounded lookups. 
- **NH-14b optional period view and Studio template (S/M):** date precision, privacy, existing renderer, no new timeline subsystem.
- **NH-14c conditional expansion:** remote/polar/mode/return rules only after verified evidence and canonical semantics. All 19 are proposed candidates, not required for initial release.

Cache only existing versioned projection infrastructure if needed; invalidate on confirmed edits/deletion, rule/classification/lens (if explicitly relevant) changes. Never store a user's archetype as a canonical fact or claim a score. No raw user history in analytics (OP-02); evaluate with moderated EN/PL research and synthetic fixtures. Profile should render even if a facet is unavailable, no network/AI dependency. Benchmark existing TV-291 budgets and static-data guardrails; use all seven locale packs atomically at implementation.

**Owner decision required before production named profiles:** approve fixed baseline, tag definitions, thresholds, extra gates, editorial order, wording, and privacy/export treatment. Factual count-first MVP remains independently useful. Do not modify locked OD/FP rules. Acceptance: deterministic repeatable output, transparent why chain, no profile from unknown/unsupported data, no artificial scoring or pressure, no change to TP/achievement/footprint, no inferred interest from missing facts. This is a proposed identity feature, not a personality test.
