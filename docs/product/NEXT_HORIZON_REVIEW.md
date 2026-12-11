# Next Horizon: product review and delivery gates

**Review scope:** PR #140, all four concept documents and seven original SVG sheets, against the branch's Product Vision, AGENTS.md and Owner Decision Register. This is a design/requirements review, not a review of shipped application code. The resulting corrections and proposed labels live in the concept documents and [The Tripventory voice](NEXT_HORIZON_VOICE.md). No change to locked owner decisions, production strings, active TV backlog or runtime behavior.

## Product judgment: make the magic discoverable, not the roadmap visible

The strongest differentiator is a travel-history engine that reveals *why* one's world looks the way it does. The weakest aspect of the original proposal was the proliferation of polished names for substantially the same interaction. A collector should not need to memorize a glossary to use the app.

**Hero experience:** one confirmed memory can illuminate the footprint, explain its evidence, show the collections it advances and reveal one surprising relationship. The first screen needs a clear action and one compelling discovery, not 63 cards. Do not equate time spent, distance flown or collection size with travel quality.

### Findings and dispositions

| Severity | Finding | Correction / launch gate |
|---|---|---|
| P0 | A trip-exclusion simulation was treated as if removing evidence could only reduce collection counts. Onward-flight removal can alter transit qualification (OD-03/RV-02). | PI-01 recomputes affected timeline classification, signed gains and losses and changed identities, including equal net totals. Never subtract cached totals; no write. |
| P0 | Greedy trip coverage could be mistaken for rebuilding a valid standalone travel history. | PI-09 measures coverage of baseline evidence only; it is not replay of selected trips or counterfactual. Display unassigned facts and conditional support. |
| P0 | Geographic insight examples could mistake catalogue PRIMARY pins or summit elevations for physical coordinates/elevation of the user. | OD-12 gate: require evidence of sufficient positional precision for the predicate. A seen peak or representative park pin is not a GPS fix; skip unsupported personal extremes/near-antipodal claims. |
| P0 | Privacy copy suggested an opt-in might permit raw locations or detailed flight rows in shared snapshots. | OD-07 applies even after opt-in: zero raw flight rows, exact timestamps, booking codes, GPS coordinates. A private per-flight preview is separate; public Memory Ticket is deferred unless approved aggregate redaction is possible. |
| P0 | UN lens fixture used 195 despite OD-04's UN-193 canonical achievement baseline. | Corrected the labelled UN-193 example; personal lens definitions and denominators must come from catalogue, never hardcode. Keep ISO-249 and Extended Atlas distinct from personal ISO/expanded toggles. |
| P1 | H3.1 promoted an arbitrary-looking 0–100 DNA graphic while the Field Guide correctly deferred scores. | Factual counts first; normalized versioned rubric and optional archetype only after evidence thresholds and owner review. No cross-domain comparisons or false population ranking. |
| P1 | The Vault collided with existing Rarity Vault and generalized VAULTED beyond the locked airport rule. | Lost to Time is a shelf/annotation, not a new navigation surface or enum extension. Use current airport availability first; new historical facts require curated sources and approval. |
| P1 | Multiple labels for similar feature; “First Stamp” could imply duplicate TP; Four Corners referred to both view and trophy. | Preferred multilingual label table; stable proposal IDs. First Stamp is an onboarding moment, World in Quadrants a distribution, Four Corners an optional reviewed trophy. |
| P1 | Several names were poetic but opaque (“Keystone”, “Latitude Loom”, “Atlas Archaeologist”, “Serendipity”). | The Missing Link, North to South, Memory Hunt, Travel Echoes. Pair each branded label with plain-language hook and evidence state. |
| P1 | “Edges of Civilization” implies a cultural hierarchy, and “Seven Seas” did not define seven seas. | Far Corners and Ocean Shores are neutral editorial names; membership still requires curation and canonical IDs. |
| P1 | Earliest-recorded quiz can be ambiguous if history is undated or date intervals overlap; distractors can be correct. | PI-05 question scope explicit, ties/overlaps/uncertain dates suppressed, unique-answer tests. No quiz score changes history. |
| P1 | Guest migration, video export, airframe identity, historical era manifests and time capsule persistence are not necessarily cheap. | Sample-only first release, static cards, calendar echoes, existing historical airports; storage/identity/encoding reviewed separately. Missing data suppresses card. |
| P1 | Product engagement metrics could be mistaken for permission to ship client tracking. | OP-02 remains default backend PII-free operations metrics. Moderated research for activation; production funnel analytics needs explicit owner decision. |
| P1 | City-related views could count all internal cities or ask for unnecessary backfill. | OD-11 curated capitals + Top Cities 250 only for visible city progress; optional recall, no city-by-city task list. |
| P1 | Recall browsing might become a suggestive prompt that users blindly confirm. | Memory Hunt user-initiated, neutral candidates, clear not-collected state, skip/reject, explicit individual confirmation; no inferred date or trip association. |
| P2 | SVG and docs had diverging labels and synthetic figures; decorative bars risk suggesting comparable DNA scores. | Preferred names synchronized in key sheets; separate count tiles for DNA; mark all sheets as synthetic illustrations; no production pixels inferred. |
| P2 | 63 labels do not imply 63 engineering projects; multiple cards could become separate caches and screens. | Merge implementation families below; one evidence and one rendering path, no new tabs, bounded cards per surface. |
| P2 | Translation proposals were missing across locales; literal metaphors could confuse readers. | 63 preferred label rows in all seven locales, EN/PL hooks, trophy/series/facet names, explicit state lexicon and language review gate. Other five locales are drafts, not native QA. |

The [Country Seals proposal](NEXT_HORIZON_COUNTRY_SEALS.md) extends the collection-intelligence family with 40 explicit, versioned group definitions and a shared compact vector tile. It does not create 40 engines or alter canonical TP; the visual completion state can ship before owner-approved trophy scoring.

## Seven reusable implementation families

All proposed features remain in the documents. This mapping consolidates implementation, not user value. Do not claim a new TV ticket until owner approves sequencing and current active work is checked.

| Family | Existing destination | Consolidated concepts | MVP |
|---|---|---|---|
| Confirmation & reveal | Overview / import review | First Stamp, World Reveal, Cabinet, milestone seals, catalogue update | one static reveal and evidence drawer; demo separate |
| Collection intelligence | Explore / Overview | Within Reach, The Missing Link, Many Worlds One Place, Stamp Album, Collection Compare, Rarity Spectrum, Atlas Series, Unexplored World | set difference and existing entity links; no separate graph |
| Personal discovery | Overview / Logbook | Travel Echoes, Surprise Me, Did You Know?, Know Your World, On This Day, Book of Firsts, Field Notes | two coincidence rules, three quiz templates, existing timeline query |
| Aviation & geography | Flights / Achievements | Flight Constellation, Route Collection, Flight Spectrum, fleet, records, North to South, longitude/quadrant views, Worldmark | endpoint grouping, confirmed evidence, simple bars; no network map provider |
| Comparative intelligence | Overview / Trip detail | Atlas Multiverse, Butterfly Effect, Defining Journeys, Then & Now, Trip Compare, Future Unlocks | lens diff first; one scoped counterfactual only once timeline policy is reusable |
| Honest recall | Discovery Inbox / Explore | The Almost World, Memory Hunt, What We Know, Next Step | reason codes and existing quick capture; no new producer by default |
| Collector Studio & historical memory | Achievements / Logbook | Lost to Time, Before It Became History, Why It Counts, Atlas Cover, Memory Ticket, Book of Firsts export, Collector's Edition, Letter to Future Me | two static aggregate templates, existing historical statuses and evidence; capsule storage later |

NH/LW/PI are editorial references. A single reusable typed card presentation contract is acceptable **only** if current components cannot express it; no universal “insight engine” database, JSON schema language, event bus or microservice. Preserve the existing five navigation destinations and canonical point/rarity rules. Actual TV slices must be visible-or-ticketed under AGENTS.md.

## What the first-session experience should actually feel like

### A coherent 60–90 second design hypothesis

1. **Landing:** “Your travels have more stories to tell.” / “Twoje podróże kryją więcej, niż myślisz.” One line explains history import and personal atlas. Sample CTA below import and manual capture.
2. **Preview:** clear sample watermark, or real confirmed fact. Never show a demo user's collection as the visitor's. Guest persistence/migration only after approved identity design.
3. **Reveal:** actual count changes, rarest eligible item if known, one next useful collection. If no delta, show a calm status and direct review link.
4. **Surprise:** one high-confidence discovery; for a single visit show its existing reviewed memberships, not quiz or speculative rarity. For an aviation-heavy history show a real flight echo or route constellation if available. For collectors show the Missing Link.
5. **Trust:** “Why it counts / Dlaczego się liczy” opens existing evidence. One tap to correct. Public aggregate preview optional, no share gate.
6. **Return:** one relevant next step, save/persist only through supported flow. Never force creating a user account just to understand sample value.

Target times are hypotheses, not a promised SLA. Existing data import/review may require longer; no timer or pressure in UI.

### Card-level copy formula

**Eyebrow (concept)** → **human headline (one surprising fact)** → **evidence qualifier** → **one action**. The brand is the frame, the user's fact is the headline.

| Card | English | Polski |
|---|---|---|
| Missing Link | One place. Two collections within reach. | Jedno miejsce. Dwie kolekcje o krok od ukończenia. |
| Travel Echoes | The same aircraft, eight years apart. | Ten sam samolot, osiem lat później. |
| Butterfly Effect | Without this trip, your atlas would look different. | Bez tej podróży Twój atlas wyglądałby inaczej. |
| Memory Hunt | There may be more to this story. | Może pamiętasz coś jeszcze? |
| Worldmark | Your world, in one design. | Twój świat w jednym wzorze. |
| Lost to Time | A memory from a different era. | Wspomnienie z innej epoki. |
| Why It Counts | Every stamp has a story. | Za każdą pieczątką kryje się historia. |
| Know Your World | Which of these airports came first in your log? | Które z tych lotnisk pojawiło się w Twojej historii jako pierwsze? |

Use only if computed predicate is true. An exact elapsed duration requires appropriate precision; calendar-year differences use “eight calendar years apart / osiem lat kalendarzowych różnicy.” Avoid implying collection progress equals a real-world recommendation. A static accessible list must communicate the same data as any illustration.

## Decision matrix: scope down rather than cancel

| Candidate | Cheap, worthwhile first release | Do not build until validated |
|---|---|---|
| World Reveal | static diff or truthful current summary | replay persistence, complex animation |
| Travel Echoes | Calendar Echo from exact day; same verified aircraft only if identity exists | global coincidence search or odds |
| The Missing Link | intersection of N−1 eligible collections | route planning or optimization |
| Atlas Multiverse | actual supported lens diff | alternate sovereignty catalogues or custom scoring |
| Butterfly Effect | one trip, one domain, signed changes with transit classification | per-trip ranking or full history simulation |
| Defining Journeys | greedy baseline-evidence coverage, bounded | optimizer claiming minimal solution |
| Know Your World | three local templates, skip | scoring, push, social ranking |
| Memory Hunt | explicit confirmed context and catalogue browsing | inference of actual visits, new AI producer |
| Lost to Time | existing historical airports | universal historical catalogue or new VAULTED enum semantics |
| Travel DNA | independent factual counts | scores, archetypes, population rankings |
| Worldmark | deterministic aggregate rings | unique identity or account hash |
| Time Machine | year stepper / list | video codec or 3D globe |
| Letter to Future Me | private snapshot if existing storage supports lifecycle | mandatory lock, notifications, goals tracker |

Recommended priority after the active foundations: **World Reveal + The Missing Link + Atlas Multiverse**, then **Travel Echoes + Know Your World + Memory Hunt**, then **Butterfly Effect / Defining Journeys** if evidence attribution and timeline policy are ready. Worldmark/Collector Studio can run in parallel with approved existing renderer. This is qualitative prioritization, not measured development effort or product-market fit.

## Visual review gate

The SVG sheets are conceptual assets, not production components. They must use the preferred EN labels, synthetic numbers clearly marked, no fictitious rarity/percentile, no unexplained color meanings and no exact user data. Avoid fake maps (schematic networks labelled), misleading progress (use exact ratios), inappropriate historical glamour and oversized localized titles. Use text labels plus color; ensure all semantic content survives monochrome, narrow layout, 200% font and reduced motion. Do not use the dark concept palette as a mandated production theme. The EN/PL preview below illustrates the same card model with natural copy rather than two separate designs.

![English and Polish signature card concepts](next-horizon-art/08-voice-en-pl.svg)

## Review verification and next decisions

- Review checks are documentation consistency checks only. Runtime feasibility depends on actual current code, data coverage and ticket status at promotion time. All seven locales need existing-pack reconciliation; DE/ES/FR/IT/PT require native validation. No brand-name legal clearance or exhaustive competitor audit is asserted.
- Before implementing: verify explicit trip/activity attribution and the timeline reclassification API; approved lens mapping, curated city filter, existing evidence DTOs and physical-coordinate provenance; approved snapshot storage and share redaction; availability of airframe identity and source rights. If absent, narrow or defer the affected card.
- Test each visible slice using real confirmed/unknown/planned/deleted/diverted fixtures, alternate evidence, historical cutoff uncertainty, locale grammar and responsive layout, property tests for deterministic grouping and unique answers, real PostGIS/API budgets where relevant. Follow scripts/check-changed.sh and browser smoke gates at implementation time.
- Product research: ask representative EN/PL readers what each card means, what is actual vs hypothetical, whether they can find evidence, and which one they would reopen. Compare preferred labels against plain-language alternatives; do not ask leading “is this cool?” questions. Measure time to meaningful discovery and trust through moderated tests, not automatic client surveillance.

**Ready for owner review as product proposals, not a blanket implementation mandate.** No new feature gets priority just because its name is catchy. The winner is a small, truthful interaction that makes the user's own world feel bigger.
