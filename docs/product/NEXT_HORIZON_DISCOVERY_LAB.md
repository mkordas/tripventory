# Personal Travel Intelligence: The Discovery Lab

A companion to [The Next Horizon](NEXT_HORIZON.md), [The Collector's Field Guide](NEXT_HORIZON_FIELD_GUIDE.md) and [The Atlas of Little Wonders](NEXT_HORIZON_LITTLE_WONDERS.md). Ten proposed differentiators that turn a travel log into a tool for understanding one's own history. These are product hypotheses, not a claim that no competing app has ever implemented them. All examples and mockups are synthetic. No community, social matching, external paid API, AI dependency, new rarity economy or automatic confirmation is required for the proposed MVPs.

![Discovery Lab: ten concept screens](next-horizon-art/07-discovery-lab.svg)

**Naming and product review:** [The Tripventory voice](NEXT_HORIZON_VOICE.md) defines proposed seven-locale labels, English/Polish hooks and state vocabulary. [Product review and delivery gates](NEXT_HORIZON_REVIEW.md) consolidates overlapping concepts and resolves MVP, evidence, privacy and scope ambiguities. The canonical owner decision register takes precedence; stable proposal IDs are unchanged.

## PI-01. The Butterfly Effect — what if this journey never happened?

**Promise:** discover the unique contribution of a journey to the current recorded world. This is a counterfactual about recorded collection evidence, not a claim about how the user's life would have unfolded.

```text
THE BUTTERFLY EFFECT                 SIMULATION
Palau Expedition
What would your atlas look like without this trip?

                       ACTUAL     WITHOUT TRIP
Countries                 42           41   −1
Recorded airports         87           84   −3
World Icons               16           14   −2
Completed collections      5            4   −1

[ See affected discoveries ]   [ Close simulation ]
Your history has not changed.
```

**MVP:** select one completed trip with explicit activity associations. Reuse the authoritative footprint policy with an exclusion scope or filter an existing per-fact provenance projection when equivalence is demonstrable. Evaluate eligible facts after exclusion, not subtracting cached totals. Exclusion is not monotonic: removing an onward flight may change another landing from transit to qualifying stay under RV-02/OD-03. Re-run the affected timeline classification with overrides preserved. Show both newly absent and newly eligible simulated items, signed deltas and the reason for any gain; do not label them actual discoveries. Independent visits, alternate evidence and facts not belonging to that trip remain. Do not remove a record solely because its date falls within the trip. If a trip association is ambiguous or shared, retain evidence and state scope; defer where accurate exclusion is impossible. Compare identical catalogue/rule versions and country lens. Return signed nonzero deltas and changed member identities even when a net count is zero, with evidence and an expandable affected-item list. Start with one domain (countries or flown airports); extend collections/trophies only where the existing evaluator can run read-only. Expose a trip's unique contribution as a sortable metric only after query-budget validation; no repeated expensive evaluation for every trip.

**Acceptance:** no database mutations, deletion or points grants; independent evidence preserves collected status; removing same-day onward flight can create a simulated gain; removing landing can change another interval; equal net counts with changed IDs still show changes; duplicate imports do not inflate loss; unknown association yields unavailable, not zero; planned/cancelled events excluded; same result after correction/reload; simulation clearly labelled and never replaces actual Overview. Use bounded user-touched queries. No causal claim about what the person would have done instead. **Reuse:** TV-210–213, TV-243/280, NH-03/08; S/M.

## PI-02. Atlas Multiverse — one history, multiple world definitions

**Promise:** understand how country counting systems change the interpretation of the same travel history. Make transparent what collectors often debate.

```text
ATLAS MULTIVERSE
[ UN-193 ]  [ ISO-249 ]  [ Other supported lens ]

             108       119       124
             UN-193    ISO-249   Other lens
Same recorded history · different eligible units

WHY THE NUMBERS DIFFER
Bonaire / Saba / Sint Eustatius
  [ View actual grouping under each lens ]
[ Compare definitions ]      [ My underlying evidence ]
```

Numbers and territorial examples are illustrative, not assertions about current ISO codes or the implemented membership of any lens.

**MVP:** render two or three supported existing personal country-lens projections side by side, with more supported lenses available through existing selector. UN-193, ISO-249 and Extended Atlas are canonical achievement baselines under OD-04, not invented or renamed lens definitions; resolve actual display labels and denominators from catalogue. Group explanation rows by actual canonical mapping: counted separately, grouped, not eligible for selected lens, unresolved. Use same confirmed underlying facts and versioned catalogue. Do not invent a lens, denominator, territorial sovereignty position or alternate canonical TP calculation. Switching comparison lens must not change user preference unless explicitly requested through existing settings. Existing locale names and source links explain each difference; no political judgement.

**Acceptance:** known split/group fixtures from approved lens mapping, zero-history, missing mapping, ambiguous territory, historical changes and equal totals but different member sets. Show unknown rather than guessing. Canonical baseline rank and actual collection unaffected. **Reuse:** current country lenses, TV-203/210–213, NH-12; XS/S.

## PI-03. Travel Echoes — the coincidences hidden in your history

**Promise:** discover surprising connections between independently confirmed memories. No achievements to chase, no probability claims, no daily reward.

```text
TRAVEL SERENDIPITY
You've met this aircraft before.
2018  ───────────────  2026
Recorded flight A       Recorded flight B
Same confirmed airframe · eight calendar years apart
[ See both records ]      [ Another discovery ]
```

Start with two or three cheap, deterministic rules; each produces a template key, two evidence references, a typed explanation, stable dedup key and rule version.

| Rule name | Actual predicate | Guard |
|---|---|---|
| Familiar Wings | same verified airframe identity, distinct completed flights, distinct known years | registration alone is insufficient if reused/reassigned; do not infer from model |
| Calendar Echo | same local month/day on two confirmed exact-day travel events in different years | use existing date semantics; no fabricated timezone/day |
| Full Circle | repeat qualified airport use exactly N known calendar years apart, on same month/day | no exact-duration claim unless dates support it; distinguish airport from country |
| Latitude Twins | two distinct qualified physical places within reviewed latitude tolerance, on different canonical continents | indexed/bucketed candidates; no centroids/overflight |
| Mirror Earth | near-antipodal confirmed physical points with sufficient positional precision | reuse NH-05 reviewed tolerance and spatial search; never imply direct travel |

**MVP:** group by verified identity or calendar key, emit a bounded number of representative pairs with stable sorting. Avoid all-pairs scans; later spatial rules use indexed or bucketed search over user-touched coordinates. Use “a surprising connection” rather than “one in a million” or “what are the odds?” as a numeric claim. A coincidence is not extra TP or a trophy. A dismissible card on Overview or user-triggered “Another discovery” reuses Surprise Me; no new tab or scheduler. If none qualify, hide.

**Acceptance:** reused registrations, duplicate flights, month/year-only dates, Feb 29, timezone/date-line uncertainty, coordinate thresholds, same place duplicates and soft-deleted inputs. Correction removes invalid insight; no private data exported by default. **Reuse:** TV-224/243/244, NH-05/20, LW-25/26; XS/S, spatial M.

## PI-04. The Almost World — encountered, not collected

[Expanded specification](NEXT_HORIZON_ALMOST_WORLD.md): twelve implementation ideas, six static UI concepts, canonical airport-only projection, optional map layer, collection intersections, existing GPX/Discovery Inbox proximity and actual reveal transition. Flight-track geography is a separate deferred experiment.

**Promise:** make airport-only contact and unresolved travel geography visible without inflating the visited-country count.

```text
THE ALMOST WORLD                     NOT COLLECTED
Qatar       Airport transit only
Singapore   Qualifying stay not confirmed
Türkiye     Recorded connection only

[ See relevant flights ]   [ Review eligible evidence ]
These are not counted as visited countries.
```

**MVP:** select territories with confirmed qualifying airport endpoints that are not collected under the current country lens; separate transit, insufficient/unknown qualifying evidence, and other supported non-collection reasons. Only use existing policy reason codes, not inferred layovers from incomplete routes. Suppress a territory if an independent qualifying visit already counts. Show reason and source; open existing country detail or Discovery Inbox review where an actual proposal exists. Do not create a “confirm all” control or encourage going landside merely to collect countries. The user may leave every item uncollected.

Later: for already imported GPX, display existing approved landmark proximity proposals as a distinct “Near a recorded route” section only if TV-279 evidence rules apply. Proximity is not a visit, do not treat overflight as contact, and no new passive tracking.

**Acceptance:** confirmed transit counts airport only; selected lens grouping; missing timestamps and qualifying-stay uncertainty; corrected or independently confirmed visits update shelf; no auto-grants. **Reuse:** TV-210–213/222/256/279, NH-23; XS/S.

## PI-05. Know Your World — a quiz about your own life

**Promise:** rediscover memories through a private, lightweight game generated from one's own history. It should work offline when the relevant projection is available.

```text
ATLAS MEMORY GAME                          1 / 3
Which of these airports has your earliest recorded flight?
  ( ) ZRH
  ( ) FRA
  ( ) LHR
[ Reveal answer ]

Answer: ZRH · earliest known record: 2016
[ Open the memory ]      [ Next question ]
```

**MVP:** three local questions per on-demand session, generated from safe template families:
- earliest recorded airport among three eligible candidates, only when the question explicitly says “of these airports” and date intervals do not overlap;
- known year of an earliest recorded eligible visit to a named canonical place, only if unique at that precision and undated records do not undermine the claim;
- most frequently used airport, only with a unique highest confirmed endpoint count;
- which of three already collected items belongs to a named approved set, only if exactly one does;
- which of two known completed flights has greater estimated distance, only if both estimates valid and unequal.

Generate distractors from the same semantic domain; no false factual statement outside question options. Dedup candidates, avoid distractors that are also correct under ties or alternate lens/date precision, shuffle deterministically per session, preserve answer on rotation. Show source and qualifier after reveal; allow skip. If fewer eligible questions, offer fewer; for no history use clearly marked sample with synthetic answers. No leaderboards, daily streaks, points, monetized hints, speed pressure or persistent score needed. Quiz answer never edits travel evidence.

**Acceptance:** every generated question has exactly one valid answer (property tests); missing date, tied counts, unknown items, deleted facts, duplicate candidates, locale formatting and small history. Correct answer linked to evidence; no exact location/date export, no network request solely for quiz. **Reuse:** TV-215/243/244, NH-20, LW-25; XS/S.

## PI-06. Before It Became History — collect moments in a place's lifetime

**Promise:** remember visiting a place during a historically significant era, even if it still exists today. Complements Lost to Time (availability) with a temporal annotation, not a new rarity tier.

```text
BEFORE IT BECAME HISTORY
Notre-Dame de Paris
Before the 2019 fire
[ Recorded visit date ]     [ Historical event source ]
Historical chapter · not a separate place visit
```

**MVP:** curated manifest of a small number of historical events for existing canonical IDs, with stable event key, authoritative citation, date precision, applicable experience kind, before/after interval rule and localized neutral caption. Candidate examples requiring source verification before production: Notre-Dame before the 2019 fire; Berlin Tegel before the end of regular service; a specific UNESCO site before its inscription (not “before UNESCO existed”); historical airport eras using existing dated lineage. Do not create facts from example names. A physical-place visit and a flown-airport experience use distinct approved eligibility. For a known date interval, assign an era only if the entire interval satisfies the reviewed cutoff rule; ambiguous interval shows “Date needs review”, not a grant. For exact cutoff day, respect event precision; date-only may be ambiguous when time matters.

No claim a visit witnessed an event, a building state or a particular flight unless evidence establishes it. Sensitive events presented respectfully, not gamified catastrophe. No extra TP or duplicate entity. Before/after cards can coexist if independently confirmed. Reuse existing Vault cards and evidence drawer; no global history timeline service.

**Acceptance:** verified sources and versioned boundaries, exact/partial/undated cases, reopenings, corrections, overlapping epochs, localized neutral captions. Missing source means omit. Owner approval for new eligibility/achievement policy. **Reuse:** TV-220–223/238, NH-15/16; S plus curation.

## PI-07. Letter to Future Me — a personal atlas time capsule

**Promise:** preserve a snapshot of today's atlas and a voluntary note or hopes for the future; reopen later and compare the recorded world with the old snapshot. Avoid “Atlas Vault” as a shipped label because the existing Rarity Vault names a different surface.

```text
LETTER TO FUTURE ME
SEALED · December 2026
42 countries · 87 airports · 16 World Icons

My hopes for next year:
[ Optional private note ]
Reopen: [ December 2027 ]

[ Save capsule ]     [ Edit / delete anytime ]
```

**MVP:** one private, user-created snapshot of approved aggregate counts, selected lens, catalogue/rule version, capture date, optional text, optional reopen date. Reuse existing snapshot/preferences storage only if suitable for user content and account lifecycle; otherwise a small explicitly approved persistence slice is needed. No false promise of cloud persistence or tamper-proof sealing. Reopening is an in-app date comparison or manual action, no scheduler/push. Show old values as historical snapshot, current values under current methodology; if versions differ, label comparison non-equivalent or recompute only if historical evidence is available. Goals are free text, not travel facts, predictions or compulsory challenges. Do not grade failure or infer trips from hopes. User may reopen early, edit note or delete; no lock-in.

**Acceptance:** privacy default ONLY_ME, timezone/reopen-date boundaries, offline availability, account deletion/export and restore handling, catalogue drift, no new visits from snapshot; private note omitted from sharing. **Reuse:** TV-270/271/272, NH-21/24; S/M depending on storage.

## PI-08. Why It Counts — an explainable collection receipt

**Promise:** turn provenance into a user-facing, beautiful “why this counts” receipt. It documents the app's reasoning, not legal proof of travel, independent certification, identity or a verified external credential.

```text
PROOF OF ADVENTURE
Baltic States · 3 / 3 collected

Estonia     qualifying recorded visit
Latvia      explicit user confirmation
Lithuania   qualifying recorded visit

[ View source records ]    [ Preview redacted receipt ]
Collection rule version · country lens
```

**MVP:** for a completed existing collection, select one valid qualifying evidence chain per member using deterministic stable order. Prefer already provided provenance; never discard alternative supporting evidence from authoritative facts. Include the collection version, lens, rule explanation and source category. Multiple members may share an evidence record; group it for clarity. This is a compact sufficient explanation of current app data, not a guarantee of mathematically minimum proof. If evidence incomplete, show incomplete explanation and do not issue a complete-looking receipt. Provide existing evidence detail links and optional Studio static export with explicit redaction preview. No blockchain, signatures, third-party verification, account identifier or raw itinerary export.

**Acceptance:** all required members represented, overlapping evidence not double-counted, revoked facts recompute, unknown provenance visible, public export contains no source record IDs, flight rows, exact timestamps, booking codes or GPS coordinates (OD-07). No exposure of other users' data. **Reuse:** TV-210–213/240–242/270–271, NH-24; XS/S.

## PI-09. Defining Journeys — the journeys that define your collection

**Promise:** find a compact subset of recorded journeys whose union covers a large proportion of a chosen collection domain, not a ranking of life value.

```text
THE BACKBONE OF YOUR WORLD
12 selected journeys cover 80% of your collected countries
[ Countries ]  [ Airports ]  [ World Icons ]
████████████████░░░░  80% · illustrative

1  South America       +18 previously uncovered
2  Pacific islands     +14 previously uncovered
3  African road trip   +12 previously uncovered
[ View selected journeys ]
Greedy approximation · recorded trip associations only
```

**MVP:** choose a single domain and an explicit coverage target (e.g. 80%). For each eligible completed trip, use existing explicit trip-to-fact attribution to derive a set of canonically collected members supported by that trip in the full confirmed baseline; no date overlap inference. This is a coverage of baseline evidence, not proof that the same members would remain eligible if the trips alone were replayed: transit/timeline dependencies can change under exclusion. Do not equate Backbone coverage with Butterfly Effect. Universe is all currently collected members in chosen lens/domain, including independent unassigned facts. Repeatedly select trip adding most currently uncovered members, stable tie-break by trip ID, stop at target, no positive gain or bounded iteration cap. Display achieved coverage, number of selected trips, ordered marginal additions, and uncovered/unassigned count. If target impossible, show achieved coverage and explain why. Empty universe: no percentage. Do not call selection globally optimal/minimal or claim these are user's favorite trips. Avoid ranking by mixed rarity/TP or monetary value.

```text
covered = empty set
while coverage(covered) < target and within budget:
    best = trip with maximum size(members(trip) minus covered)
    if no positive gain: break
    covered = covered union members(best)
    append best and marginal gain
```

Use bounded sets/bitsets over user-touched members; cap candidate size or paginate with explicit incomplete result if necessary. No full GeoEntity graph; no N×N recomputation of footprint. If per-trip contribution cannot be computed reliably from available associations, defer rather than create fake attribution. **Acceptance:** overlaps, ties, unassigned facts, unreachable target, single-trip case, zero history, corrections, deterministic union size and no changes to actual history. **Reuse:** TV-210–213/244, LW-20; S/M.

## PI-10. Memory Hunt — recover memories, not invent them

**Promise:** a guided retrospective exploration of a journey already recorded. Ask “Do you remember any of these?” rather than suggest a place was probably visited.

```text
ATLAS ARCHAEOLOGIST
Rediscover your Cambodia chapter
Confirmed country visit · recorded trip

Places from the existing regional catalogue
○ Angkor Wat    [ I remember visiting ] [ Not now ]
○ Bayon Temple  [ I remember visiting ] [ Not now ]
○ Ta Prohm      [ I remember visiting ] [ Not now ]

Not collected until individually confirmed.
[ Browse other places ]   [ Done ]
```

**MVP:** user explicitly selects a confirmed trip/country/known city; use existing curated catalogue membership and available qualified context to show a bounded page of not-yet-collected places, ordered by reviewed editorial significance or stable catalogue order, not a fabricated likelihood score. For trip context, make the associated date range optional and user-confirmed; do not copy exact dates automatically. Country visit alone does not establish city/attraction visit. Airport-only contact does not qualify as a confirmed country stay. This is a browse-and-recall UI, not a new AI proposal producer; open existing Quick Capture/explicit confirmation on each positive memory. Allow “not visited”, skip and dismiss; no bulk confirm, no repeated pressure. If persistent dismissal not supported, keep session-local. Use existing evidence and provenance policies for any recorded visit.

Later, existing approved GPX/Discovery Inbox proposals may be shown in a separate evidence-based section, never mixed with generic catalogue prompts. No image recognition, scraping photos or calendar, live itinerary reconstruction or unsupported inference. Do not silently add trip association or new GeoEntity.

**Acceptance:** no suggestions treated as facts; already-collected excluded from default collection-recall shelf; optional repeat-visit recording remains existing manual flow; airport-only and unknown eligibility handled; each confirmation uses existing rules, date precision and reversible provenance; no raw user history sent to external service; dismissal respected. **Reuse:** TV-213/234/235/236/256/279, NH-23; XS/S.

## Proposed integration sequence

PI labels are proposal-local, not assigned TV tickets. Integrate with earlier NH/LW slices where possible; check current backlog and active PRs before promotion.

| Slice | First deliverable | Relative complexity | Existing integration |
|---|---|---|---|
| PI-02 | read-only lens comparison | XS/S | NH-12, country lens |
| PI-04 | encountered-but-uncollected shelf | XS/S | NH-23 |
| PI-05 | three deterministic quiz templates | XS/S | LW-25, NH-20 |
| PI-10 | guided catalogue recall from confirmed context | XS/S | NH-23, Quick Capture |
| PI-03 | calendar echo and verified-airframe pairs | XS/S if fields available | LW-25/26 |
| PI-08 | one collection receipt with existing evidence | XS/S | NH-24 |
| PI-01 | single-trip, single-domain counterfactual | S/M | NH-03/08 |
| PI-09 | greedy coverage of one domain | S/M | LW-20 |
| PI-06 | reviewed historical event manifest + card | S + curation | NH-15/16 |
| PI-07 | private capsule, one snapshot | S/M | NH-21/24 |

Do not build ten separate engines. Reuse the existing Atlas Card, Evidence Drawer, collection projection, timeline, preview, export and confirmation components. Suggested shared pure functions (names illustrative): evidence-preserving exclusion, canonical lens diff, bounded coincidence rules, eligible quiz template selection, coverage union. Use existing KMP conventions, typed models and localized keys. Add new tables only if a real requirement (e.g. private capsule persistence) cannot be met with approved storage. No new top-level navigation, scheduler or external API.

## Cross-feature acceptance

All concepts respect the existing five GeoEntity types, Tier A–E epistemic rules, canonical TP, privacy, date precision, soft-delete, lens and transit policy. Use confirmed records only for facts; comparison/forecast states explicit; do not promote generic catalogue suggestions to Tier A/D automatically. Source evidence links, undo through existing workflows, no synthetic visit rows. Test user-touched bounded reads, correction/deletion, offline stale states, empty/partial data, deterministic outputs, all seven locales and accessible static alternatives. New historical or scoring rules require owner review. No feature is considered shipped without a visible UI or a real existing/planned TV follow-up per repository contract.

**Product thesis:** the app should not merely remember where you went. It should help you discover what your own journeys mean, while showing exactly what it knows and what it does not.
