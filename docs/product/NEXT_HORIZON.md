# The Next Horizon — From Travel History to Personal Discovery

**Status:** Proposed follow-on product vision, 2026-12-11. Not shipped, not a replacement for [Product Vision v2.0](PRODUCT_VISION.md), and not an active execution backlog. Owner approval is required for changes to locked domain decisions.

## Companion UX and MVP catalogue

See [The Collector's Field Guide](NEXT_HORIZON_FIELD_GUIDE.md) for detailed naming, editorial concepts, 24 screen mockups, six share-card designs, example trophies and collections, low-cost implementation recipes and release sequencing. This guide deliberately narrows expensive concepts to a static, deterministic MVP before proposing richer versions. Its examples are proposals, not new authoritative domain rules.

See also [The Atlas of Little Wonders](NEXT_HORIZON_LITTLE_WONDERS.md): 36 additional low-complexity concepts and nine vector screen mockups, grouped by existing product surface. They extend the NH slices rather than creating a parallel backlog.

See also [The Discovery Lab: Personal Travel Intelligence](NEXT_HORIZON_DISCOVERY_LAB.md) for ten proposed differentiators, with read-only counterfactuals, coincidence rules, a personal quiz, historical annotations, explainable receipts, greedy trip coverage and retrospective recall. These proposals reuse the existing NH/LW integration points and do not change the active backlog.

**Naming and product review:** [The Tripventory voice](NEXT_HORIZON_VOICE.md) defines proposed seven-locale labels, English/Polish hooks and state vocabulary. [Product review and delivery gates](NEXT_HORIZON_REVIEW.md) consolidates overlapping concepts and resolves MVP, evidence, privacy and scope ambiguities. The canonical owner decision register takes precedence; stable proposal IDs are unchanged.

See also [Country Seals / Pieczęcie świata](NEXT_HORIZON_COUNTRY_SEALS.md): 40 compact regional country-group completion seals, original Material-inspired vector emblems, explicit dated membership proposals, [all seven locale tile-label drafts](NEXT_HORIZON_COUNTRY_SEALS_VOICE.md), and a mobile album. Reuse Atlas Series, existing country footprint and Trophy Cabinet; no new points policy is implied.

[The Collector's Moment](NEXT_HORIZON_COLLECTORS_MOMENT.md) specifies one optional, bounded celebration per confirmed import batch, a 700 ms maximum motion target, and direct access to every new discovery. It extends World Reveal rather than introducing a new surface.

[The Almost World](NEXT_HORIZON_ALMOST_WORLD.md) expands PI-04 into an evidence-based airport-only country shelf, collector-aware missing-member hints and optional route-context review; never a second visited-country count.

## North star

Collect the world. History is the input; discovery is the reward. Make a person surprised by their own past, proud of their collection, curious about what remains, and excited about their next journey. Deliver single-player value even with exactly one account in the system. No friend matching, compatibility scoring, shared collections, social graph or community-dependent mechanics in this horizon. Existing social plans are not changed by this proposal.

The core loop is **capture/import → confirm → reveal → understand → collect → anticipate → repeat**. No duplicate data entry, no fabricated visits, no engagement streaks, no incentive to travel unsafely. Preserve the existing five GeoEntity types, Tier A–E epistemic rules, canonical TP baseline, privacy defaults, date precision and transit rules. All numerical examples below are synthetic wireframes, not measured population statistics. The canonical UN-193, ISO-249 and Extended Atlas achievement baselines are not interchangeable with personal country lenses (OD-04). Never render progress for cities outside OD-11. A catalogue PRIMARY coordinate is not proof of actual physical presence at that coordinate (OD-12).

## H1 — The First Magic

### H1.1 Guest experience and first-session onboarding

[The First 90 Seconds](NEXT_HORIZON_FIRST_90_SECONDS.md) supersedes the earlier equal-path timing sketch below: source-first CSV/ICS import, quick factual starter, gated text/voice/boarding-pass channels and later mailbox integration. No promise of guest server imports before identity review. Actual reveal follows confirmation; demo is isolated.

**User story:** I can understand what Tripventory offers before committing to an account or reconstructing my entire life.

Target journey (design hypothesis, not a performance promise): 0–15s landing; 15–45s sample or quick capture; 45–75s first reveal; 75–90s save/export invitation. Offer three equal paths: import existing history, add a few memories, explore clearly labelled sample data. Support first-time travelers with one meaningful place rather than shaming a small collection.

```text
┌─────────────────────────────────────┐
│ TRIPVENTORY         Collect the world│
│ Discover the world you've collected. │
│ [ Import my travel history ]         │
│ [ Add a few memories ]               │
│ [ Explore a sample world ]           │
│ No account needed to explore         │
└─────────────────────────────────────┘
```

Guest quick capture: search canonical countries/cities/attractions or enter a historical flight with partial date; reuse existing validation. Country-only entry must explicitly opt into manual marking under current policy. Never infer cities or landmarks from country selection. Offer undo and an honest unknown date. Use local, isolated guest storage; sample data is never merged. Account creation is optional until cloud persistence is requested. Present an explicit merge preview, deduplicate deterministically using existing import rules, preserve provenance, never silently overwrite an account. Clear guest data on request; do not send private guest history to analytics or AI by default. Storage failures must be visible. A guest architecture is a proposal requiring identity/privacy review.

Acceptance: new user can reach a meaningful reveal without login; sample and personal histories cannot mix; sign-in cancellation preserves local work; retries are idempotent; keyboard and screen-reader paths work; all seven locales; empty, offline, storage-full and returning-user states tested.

### H1.2 World Reveal as a recurring product moment

Extend TV-255 rather than duplicate it. After confirmed import or completed travel, show a deterministic before/after footprint diff: new countries, flown airports, curated cities, places, set progress, rarest new item, trophies and records. Distinguish newly discovered historical facts from new travel. Pending records remain pending. A reimport must not manufacture a second unlock. Show why each result counts; allow review, undo, skip animation, replay and export. Use reduced-motion alternative and accessible static summary. Large imports show a bounded top highlights list and expandable totals; no full world graph in memory.

```text
YOUR WORLD, RECONSTRUCTED
       [ animated atlas ]
 +12 countries    +24 airports
 + 3 rare finds   + 2 trophies
 ★ First polar airport
 [ Why these count ] [ Explore my world ]
 [ Save my collector card ]
```

Acceptance: same confirmed input yields same result; transit-only flight unlocks airport but not country; deletion/correction reconciles totals; empty diff explains no changes; no duplicate rewards; reveal works with one visit and with large imports. Reuse TV-210–213, TV-255, TV-270.

## H2 — Collector intelligence

### H2.1 Secret Trophies (Hidden Achievements)

Extend TV-240–242 with curated surprise trophies. Hidden means criteria are not advertised before discovery, not secret scoring. After unlocking show exact rule, evidence and date precision. Examples: Four Corners (qualified physical-presence evidence resolving the applicable quadrant; catalogue pins alone are insufficient); Antipodal Explorer (two confirmed physical visit points with sufficient positional precision within a documented tolerance of antipodes); Time Traveller (confirmed timed segment crossing the date line with local calendar reversal, not a timezone guess); Around the World (confirmed ordered continuous itinerary with documented longitude winding and closure, not disconnected lifetime flights); From Below to Above (confirmed physical presence at locations with verified elevation below sea level and above 4,000 m, not merely seeing a mountain). Thresholds and eligibility require owner review; no population rarity claims without evidence. Hidden trophies do not introduce separate TP double-counting.

```text
A SECRET TROPHY HAS BEEN DISCOVERED
        [ compass emblem ]
        ANTIPODAL EXPLORER
Two of your visits were nearly opposite on Earth.
[ See the two places ] [ How this was calculated ]
```

Acceptance: antimeridian, poles, equator, unknown dates, partial itineraries, corrections and boundary tolerances covered by property tests; no fabricated evidence; trophies can be revoked with explanation; no unsafe challenge prompts.

### H2.2 Within Reach (Collection Radar)

Across eligible curated sets, surface near-completions without asking the user to browse every set. Rank by missing count, completion fraction, curated significance and explicit interests, with diversity and deterministic tie-breaks. Suppress trivial, already-completed, unavailable and dismissed sets; avoid tiny sets dominating by percentage alone. Show missing members, denominator, catalogue version and why suggested. Filters: nature, heritage, aviation, geography; no routing, booking or safety-based incentives. Optional watchlist and dismissal; never imply that missing places are safe or accessible.

```text
YOU'RE CLOSER THAN YOU THINK
New 7 Wonders       ██████░ 6/7  Petra
Baltic States       ██░     2/3  Estonia
European Microstates █████░ 5/6  Liechtenstein
[ All near-completions ] [ Hide this suggestion ]
```

Acceptance: set changes recalculate; overlapping membership does not duplicate entities; missing count exact; no suggestions for zero-history users unless explicitly browsing; offline snapshot indicates freshness; bounded indexed evaluation. Depends on TV-213, TV-231–235.

### H2.3 Future Unlocks

See [the detailed Future Unlocks specification](NEXT_HORIZON_FUTURE_UNLOCKS.md) for conditional airport/country forecasts, actual versus possible set progress, one-flight and selected-plan scenarios, signed timeline-aware differences, and reconciliation with World Reveal.

Extend existing flight country-impact preview into a read-only counterfactual footprint for planned flights and, where supported, planned travel facts. Compare confirmed baseline with hypothetical eligible completion. Show conditional country entry, airport, set progress and trophies; no landmark/city inference from airport arrivals. Distinguish certain under stated assumptions, conditional on stay, and unknown. Multiple planned legs are evaluated as a union, with transit threshold and actual destination assumptions visible. No writes, TP grants, or completed badges. Cancelled/diverted flights invalidate the forecast. Avoid implying an unconfirmed aircraft assignment is guaranteed.

```text
TPE ─ ─ ─ ✈ ─ ─ ─ ROR
POTENTIAL UNLOCKS
🔒 Palau — if qualifying stay
🔒 ROR — if flight completed as planned
🔒 Pacific Islands — potential set progress
[ Assumptions ]     Not collected yet
```

Acceptance: preview never mutates history; planned/cancelled excluded from actual totals; overlapping forecasts do not double count; compare actual outcome after completion; offline stale preview labelled. Reuse existing country-impact API and footprint rules.

### H2.4 Signature Experiences (Achievement Layers)

Extend TV-238 and PR #123, not a second implementation. Distinguish collecting a place from exceptional experiences within it. Curated examples: Matterhorn seen / Hörnli Hut reached / summit reached; Dead Sea visited / floated; Panama Canal visited / transited by ship; Death Valley visited / Badwater Basin reached. These are independent semantic achievements, not mandatory levels or synthetic GeoEntity children. A summit does not require checking off a particular hut. Use explicit manual confirmation, optional date and evidence provenance; no inference from GPS proximity, airport arrival or photographs alone. Use precise names and physical criteria; no invented elevations. Preserve the canonical place visit and avoid duplicate TP. Review each curated entry for significance and safety; do not advertise hazardous feats as required completion.

```text
MATTERHORN                  [ collected ]
✓ Seen the Matterhorn
○ Reached Hörnli Hut       [ Confirm ]
○ Reached the summit       [ Confirm ]
Optional experiences · not required to collect
```

Acceptance: manual confirmation reversible; independent feats; ordinary visit remains collected; no forced hierarchy or fake sub-attractions; existing TV-238 behavior preserved. Owner review of curated manifest and scoring.

### H2.5 Atlas Series (Combination Collections)

Small editorial sets with meaningful geographic, cultural or historical relationships, e.g. Far Corners (Longyearbyen, Ushuaia, Easter Island; exact canonical entities and semantics reviewed), Atlantic island groups, iconic historic aviation gateways. Use existing World Set membership, not synthetic places. Require a clear editorial rationale, finite membership, sources, version and eligibility. No random AI-generated sets, no claim of statistical rarity from multiplying visitor counts. A set's rarity uses the approved methodology or unknown; a combination is not a second TP source for its members.

```text
EDGES OF CIVILIZATION
[ Arctic ] [ Patagonia ] [ Pacific ]
    ✓           ✓             ○
2/3 collected · Why these belong together
```

Acceptance: deterministic progress, stable IDs, correct handling of removed members, localized titles and rationales, no duplicated geography. Depends on World Sets.

### H2.6 The Unexplored World

Show per-domain collected/eligible totals, remaining counts and optional rarity breakdown. Use exact canonical denominators and selected country lens; never invent a global percentage of Earth explored. Distinguish unknown catalogue coverage, unavailable historic items and active collectible universe. Tap a row to browse missing members. Provide inverse map layer where useful without downloading full graphs.

```text
YOUR UNEXPLORED WORLD
Countries (UN-193 lens)    116/193  60%
World Icons             89/250  36%
UNESCO                  184/N   —
Airports                215/N   —
N = current eligible catalogue size
```

Acceptance: no hardcoded mutable denominators; zero/unknown denominators handled; lens changes update only applicable statistics; no inflated double-counting; version and methodology available.

## H3 — Personal identity and memory

### H3.1 Travel DNA

[Detailed Travel DNA proposal](NEXT_HORIZON_TRAVEL_DNA.md): 19 candidate archetypes, independent evidence domains, versioned count/share gates, deterministic composition, bilingual profile designs and 20 synthetic threshold fixtures. Count-only MVP remains first; named identities require reviewed evidence and owner-approved rubric.

MVP: show independent factual facet counts only; no scores or primary archetype until a reviewed rubric and evidence minimum exist. The later optional extension derives an interpretable travel identity from confirmed history, not a personality test. Candidate axes: remote destinations, aviation diversity, island exploration, natural wonders, urban exploration, heritage, polar/geographic breadth. Define each axis as a versioned deterministic rubric over canonical eligible evidence with saturation and minimum sample size. Do not equate missing history with lack of interest. Scores are rubric scores, not population percentiles. Use a primary and optional secondary archetype: Frontier Explorer, Island Hunter, Polar Explorer, Aviation Nomad, Urban Explorer, Heritage Hunter, Mountain Seeker, Ocean Wanderer. Avoid prestige hierarchy; tie-break deterministically, expose why and allow hiding. No inference of sensitive traits. Recompute after corrections and catalogue changes; distinguish real travel evolution from methodology changes.

```text
TRAVEL DNA
Your travels have many stories.
8 island-set members
14 heritage sites
23 recorded airports
Independent counts · not comparative scores
[ Explore my history ] [ Share card ]
```

Acceptance: sparse history displays insufficient evidence; equivalent facts yield identical facet counts; no ungrounded visitor estimates; transparent evidence links; accessible count list. If the optional rubric is approved, add versioned golden fixtures and accessible scores; shared snapshot contains no raw GPS coordinates, exact timestamps or flight rows, even with opt-in (OD-07). Evolution view compares like-for-like rubric versions.

### H3.2 Lost to Time

MVP: display the existing VAULTED commercial airport status. A later owner-approved extension may annotate eligible historical experiences: closed commercial airports (Kai Tak, Tempelhof), vanished natural landmarks (Azure Window), retired passenger aircraft experiences (Concorde). Existing airport VAULTED status is orthogonal to rarity; do not extend the enum to other domains without an owner decision. distinguish permanently unavailable from temporary closure, relocated site or uncertain status. Curated dated source manifest; exact cutoff semantics per experience. A post-collapse visit to the location is not a pre-collapse visit. A museum visit is not a flown aircraft. Partial dates overlapping cutoff require explicit historical confirmation or remain unresolved. No automatic retroactive grants from ambiguous dates. Do not encourage visiting unsafe closed sites. Historical artifacts remain meaningful without requiring impossible completion.

```text
THE UNREPEATABLE COLLECTION
Kai Tak Airport   VAULTED · 1998   ✓
Azure Window      VAULTED · 2017   ?
Concorde          VAULTED · 2003   ○
[ Historical evidence ] [ My memories ]
```

Acceptance: date precision boundary tests; closure/reopening correction; historic airport code lineage respected; no new GeoEntity type; aircraft references use fleet domain; no vaulted items in active completion denominator unless explicitly historical set. Depends on TV-220–225.

### H3.3 Time Machine

Extend TV-244/278 and Wrapped: cumulative atlas scrubber, play/pause, year/era navigation, milestone chapters, first intercontinental journey, first qualifying visit to continent, milestone country count, first Mythic, busiest year. Use historical event date rather than import date. Undated memories appear in a separate undated layer; no invented order. Distinguish historical facts from present-day catalogue classification. Later, only after feasibility and demand are established, render a 15/30-second portrait story with title, year transitions, map, milestone cards and final summary; local export where feasible, static fallback, no mandatory audio, privacy redaction before rendering. Keep platform-specific encoding behind a KMP interface; feasibility spike for Wasm/iOS/Android, no npm workflow.

```text
2010 ───────●────────── 2026  [▶]
          [ atlas ]
2018: First journey to Asia
35 countries | 96 flights
[ Replay ] [ Export 9:16 story ]
```

Acceptance: monotonic cumulative counts for unchanged confirmed facts; date uncertainty preserved; no fake coordinates; reduced motion; export preview and redaction; cancellation and resource limits; deterministic frames and locale-aware text.

### H3.4 Worldmark

Generate a distinctive visual signature from a versioned canonical aggregate vector: geographic distribution, travel modes, rarity distribution and collection domains. Use deterministic radial geometry with stable palette and normalization; avoid hashing private raw itinerary into a public identifier. No claim of mathematical uniqueness or identity verification. Show legend and accessible text alternative; update on confirmed history change. Export 9:16 and 4:5 cards with optional display name and counts; privacy preview, public snapshot contains no exact timestamps, GPS coordinates or flight rows (OD-07); local private preview is separate.

```text
TRAVEL FINGERPRINT
       ╲ │ ╱
     ── ◉ ──
       ╱ │ ╲
   YOUR WORLD. YOUR SIGNATURE.
[ Explain pattern ] [ Export ]
```

Acceptance: same aggregate/version yields same graphic; different meaningful aggregate can change it; empty state; contrast and color-blind palette; no raw location leaks; reproducible export. Reuse TV-270 rendering.

### H3.5 Personal Records and narrative

Extend TV-243/280: longest estimated flown segment, most active year, first and latest discoveries, northernmost/southernmost confirmed physical visits, elevation extremes with reliable evidence, rarest collected items and milestones. Label great-circle estimates, date precision and ties. Do not infer physical altitude from aircraft cruise or landmark summit elevation. Provide a why chain and compare to prior personal record, never to an invented global percentile. Narrative templates localized in seven languages; no AI paraphrase in this horizon; deterministic templates suffice under OD-09.

## H4 — Sustainable return and share loop

### H4.1 Field Notes and post-journey reveal

Generate a calendar-month summary from confirmed events in the user's selected timezone: new places, flights, modes, set progress, personal records and highlights. Separate historical backfills from actual travel that month. Quiet months show an optional memory rather than guilt or streak loss. In-app first; opt-in reminders only after value is demonstrated. Reuse Wrapped cards and World Reveal; export preview, no automatic posting. Post-journey reveal is triggered by explicit completed activities, not passive tracking.

### H4.2 On This Day

Surface meaningful confirmed memories on their anniversary: first flight, first visit, notable achievement, optionally chosen personal milestone. Exact-day dates support anniversary; month/year precision supports only month/year memory, never a fake day. Handle leap days with explicit policy; dismiss, mute and disable. No sensitive location notifications on lock screen by default. No daily pressure. Test timezone, partial dates, deletions and opt-out.

### H4.3 Discovery Inbox as a return surface

Extend TV-256/264: prioritize high-confidence actionable proposals, show source and reason, allow confirm/edit/reject/snooze, deduplicate repeated suggestions and remember dismissals. No auto-confirmation, no AI mutation of core records. Distinguish incomplete historical data from newly completed travel. Empty inbox is a success state. Batch review must preserve explicit confirmation and passenger identity requirements.

### H4.4 Collector Studio

Extend TV-270/285 with coherent visual system: Travel DNA, Worldmark, Lost to Time, hidden trophy, near-completion, monthly recap, World Reveal and Time Machine story. Portrait 9:16, feed 4:5, safe text areas, typography, rarity emblems with non-color labels, optional branding, seven locales, no external photo dependency. Use original vectors or licensed assets with attribution. Preview exactly what is exported; private by default; public share links contain no raw flight rows, booking codes, exact timestamps, GPS coordinates or account identifiers (OD-07). Existing snapshot sharing rules apply. Static export works without community features.

## Proposed follow-on execution backlog

IDs below are proposal-local, not TV ticket claims. Allocate unused TV IDs and explicit dependencies only when promoted to NEXT_BACKLOG.md. Existing TV tickets are extended or reused rather than duplicated. Each slice must ship visible UI or identify its real follow-up UI ticket.

| Slice | Deliverable | Prerequisite | Priority |
|---|---|---|---|
| NH-01 | Guest/sample UX and isolated local state | identity/privacy review, TV-260 | P0 |
| NH-02 | Guest capture and explicit account migration | NH-01, import rules | P0 |
| NH-03 | Confirmed footprint delta and reveal UI | TV-210–213, TV-255 | P0 |
| NH-04 | First-session collector card and save flow | NH-03, TV-270 | P0 |
| NH-05 | Hidden trophy rule manifest/evaluator | TV-240–242 | P1 |
| NH-06 | Hidden trophy reveal and provenance | NH-05, NH-03 | P1 |
| NH-07 | Near-completion query and Radar UI | TV-213, TV-234 | P1 |
| NH-08 | Counterfactual planned-travel projection | TV-210–213 | P1 |
| NH-09 | Future Unlocks UI and outcome reconciliation | NH-08 | P1 |
| NH-10 | Curated achievement-layer expansion | TV-238 | P1 |
| NH-11 | Editorial combination sets | TV-233 | P2 |
| NH-12 | Unexplored domain totals and inverse browsing | TV-213, TV-234 | P1 |
| NH-13 | DNA rubric, archetypes and explanation | TV-210–213 | P1 |
| NH-14 | DNA UI, evolution and card | NH-13, TV-270 | P1 |
| NH-15 | Historical availability manifest and rules | TV-220–225 | P2 |
| NH-16 | Lost to Time UI | NH-15 | P2 |
| NH-17 | Time Machine chapters and playback | TV-244, TV-278 | P2 |
| NH-18 | Portrait video feasibility spike and export | NH-17, TV-270 | P2 |
| NH-19 | Fingerprint renderer and export | TV-270 | P2 |
| NH-20 | Personal record narrative and provenance | TV-243, TV-280 | P2 |
| NH-21 | Monthly recap and post-travel reveal | NH-03, TV-270 | P2 |
| NH-22 | Anniversary memory surface and preferences | TV-244 | P2 |
| NH-23 | Discovery Inbox prioritization and review UX | TV-256, TV-264 | P1 |
| NH-24 | Unified Collector Studio templates | NH-04, TV-270/285 | P2 |
| NH-25 | First-session usability, privacy and accessibility audit | NH-01–04 | P0 |

## Design and engineering contract

Use Kotlin/KMP, existing Compose navigation and shared components. No new primary tab unless usability evidence supports it. Overview is the personal world; Explore is collection discovery; Flights/Trips retain capture; Achievements is identity, trophies and records. Reuse existing domain projections, query only user-touched entities and indexed membership; cache versioned aggregates with invalidation on correction/deletion. No full GeoEntity graph. No synthetic visit rows. Follow existing API budgets and offline policy. Version catalogue/rules separately; use stable IDs and localized resource packs. Test deterministic rules, real PostGIS queries, Ktor contracts, Compose states and browser smoke flows. Follow OP-02: backend-only PII-free operational metrics by default. Product funnel measurements are moderated usability tests or local opt-in research until the owner explicitly approves a production telemetry scope; no client analytics SDKs, identifiers, travel routes or history. Do not introduce paid gates for core collector/import/offline features.

## Validation and launch gates

Measure time to first meaningful reveal, proportion reaching it, guest-to-save conversion, first confirmed capture, repeat confirmed capture, reveal replay/export, Radar engagement and 7/30-day return. These are hypotheses, not current measurements; set targets after baseline and consent review. Qualitative tests: first-time traveler, casual traveler, frequent flyer, country collector, incomplete historical records, offline traveler, screen-reader user. Ask what surprised them, whether they trust the results, and what they would return for. Guardrails: correction rate, false unlocks, duplicate rewards, abandoned imports, accessibility failures, privacy incidents and performance regressions. Never optimize retention at the expense of truth or user autonomy.

## Explicit non-goals

No friend discovery, compatibility, shared collections, social matching, feed, marketplace, navigation, POI routing, passive GPS, expense tracker, photo gallery, generic AI chatbot, daily streaks or risk-seeking challenges. Single-player first. This proposal does not silently alter existing locked decisions or remove existing backlog items. All wireframes are illustrative, not implemented screens.
