# The Collector's Field Guide

**Companion to [The Next Horizon](NEXT_HORIZON.md).** Proposed UX concepts and implementation menu; not an approved change to canonical domain policy. All cards below use invented example histories, not actual user data or real visitor percentiles. All names are working UI copy; the voice catalogue is the preferred label source, and earlier names are aliases. Internal ticket names are not navigation labels.

See also [The Atlas of Little Wonders](NEXT_HORIZON_LITTLE_WONDERS.md): 36 additional low-complexity concepts and nine vector screen mockups, grouped by existing product surface. They extend the NH slices rather than creating a parallel backlog.

See also [The Discovery Lab: Personal Travel Intelligence](NEXT_HORIZON_DISCOVERY_LAB.md) for ten proposed differentiators, with read-only counterfactuals, coincidence rules, a personal quiz, historical annotations, explainable receipts, greedy trip coverage and retrospective recall. These proposals reuse the existing NH/LW integration points and do not change the active backlog.

**Naming and product review:** [The Tripventory voice](NEXT_HORIZON_VOICE.md) defines proposed seven-locale labels, English/Polish hooks and state vocabulary. [Product review and delivery gates](NEXT_HORIZON_REVIEW.md) consolidates overlapping concepts and resolves MVP, evidence, privacy and scope ambiguities. The canonical owner decision register takes precedence; stable proposal IDs are unchanged.

[The First 90 Seconds](NEXT_HORIZON_FIRST_90_SECONDS.md) defines the detailed onboarding flow and launch capability gates, including CSV/ICS, manual starter, proposed AI/voice and barcode input, later mailbox reconstruction, and post-reveal journey.

## Creative direction: a museum of your own adventures

Tripventory should feel like a personal atlas, a cabinet of curiosities and a collection of extraordinary stamps, not a spreadsheet wearing a map costume. The product's signature interaction is finding something remarkable inside history already entered. Make every confirmed fact travel through several existing lenses without asking the user to enter it twice.

**Design mantra: expensive-looking, inexpensive to build.** One projection, a handful of reusable components, many editorial stories. Default to existing database fields, set intersections, stable sorting, basic date grouping, vector shapes and localized templates. If a concept requires a new catalogue, a network service, an AI call or a schema change, it is not a quick win. Ship an honest smaller version first. Never infer a country, city, place, elevation, aircraft, or experience without the applicable confirmed evidence. OD-11 limits visible city progress; OD-12 PRIMARY pins and summit elevations are catalogue facts, not personal coordinates or elevations. OD-07 prohibits raw flight rows, exact timestamps, booking codes and GPS coordinates in public snapshots even if opted in.

### A coherent vocabulary

| Product concept | Recommended user-facing name | Alternative labels | Tone |
|---|---|---|---|
| First import outcome | World Reveal | The Great Reveal, Your World Unfolds | wonder |
| First personal history | First Stamp | First Footprint, Your Atlas Begins | welcoming |
| Rare collected item | Rare Find | Cabinet Piece, Crown Jewel | collectible |
| Set nearing completion | Within Reach | One Away, Final Piece | curiosity, not pressure |
| Optional goal | Watchlist | Next Chapter, On My Radar | agency |
| Anticipated unlock | Future Unlocks | What Awaits, Next Unlocks | explicitly hypothetical |
| Hidden achievement | Secret Trophy | Hidden Chapter, Unexpected Discovery | mystery |
| Manual place experience | Signature Experiences | Beyond the Visit, Deeper Discovery | precise |
| Curated themed set | World Collection | Atlas Series, Themed Collection | editorial |
| Retired historical experience | Lost to Time | Unrepeatable, historical shelf | historical |
| Geographic overview | My Atlas | My World, World Cabinet | ownership |
| Uncollected eligible items | Unexplored World | Beyond Your Footprint | possibility |
| Personal style | Travel DNA | Explorer Profile, Travel Signature | descriptive |
| Personal record | Personal Best | Record Book, Atlas Record | personal |
| History replay | Time Machine | Atlas Through Time, My Chapters | nostalgic |
| Decorative personal graphic | Worldmark | Atlas Signature, Worldmark | expressive |
| Recap | Field Notes | The Monthly Edition, This Month in Travel | magazine |
| Memory | On This Day | From the Archive, A Year Ago | warm |
| Pending correction | Discovery Inbox | Missing Pieces, Unfinished History | truthful |
| Export | Collector Studio | Postcard Studio, Share My World | creative |

Avoid multiple names for the same feature. Choose one shipped label after usability testing. Keep Common, Uncommon, Rare, Epic, Legendary, Mythic as the established rarity vocabulary; VAULTED is a separate historical availability status, not a seventh tier. Do not invent a parallel XP, rank, level or prestige economy. An ordinary first visit deserves the same visual care as a rare find.

## Visual concept gallery

These scalable SVG sheets are original, editable vector wireframes. Their maps, orbit lines and geometry are decorative schematics; no geographic coordinates, rarity rules or new product requirements should be inferred from them. They illustrate component hierarchy, copy and state transitions rather than final production styling.

![First Magic: six concept screens](next-horizon-art/01-first-magic.svg)

![Collector Intelligence: six concept screens](next-horizon-art/02-collector.svg)

![Personal Identity: six concept screens](next-horizon-art/03-identity.svg)

![Return and sharing: six concept screens](next-horizon-art/04-return.svg)

![Collector Studio: six portrait postcard templates](next-horizon-art/05-postcards.svg)

### Design kit: reuse, do not build twenty-four different screens

- **Atlas Card:** overline, title, focal number or emblem, short explanation, one action. Existing theme tokens and surface components, no new navigation.
- **Collection Strip:** count, segmented meter, up to three missing/collected labels, view collection. A compact list item on Overview and Explore.
- **Evidence Drawer:** why it counts, source category, relevant confirmed entities, rule version where relevant, edit/review link. Reused across trophies, DNA, records, preview and reveals.
- **Seal:** rarity label and icon plus optional VAULTED chip. Do not rely on color alone. Illustrative palette: slate/common, teal/uncommon, azure/rare, violet/epic, amber/legendary, rose/mythic. Production palette must pass contrast in both themes.
- **Story Tile:** text and vector motif, interchangeable 4:5, 9:16 or in-app rectangle. One rendering model, no screenshots of private UI.
- **Timeline Row:** date precision, event type, label, contextual count. One existing list renderer, reused for memories and chapters.
- **State Pill:** confirmed, hypothetical, needs review, unavailable, unknown. Text mandatory, icons supplementary. Never style a preview as a completed achievement.
- **Action hierarchy:** open evidence, view collection, review, export; no fake buttons or mandatory share.
- **Motion budget:** optional short scale/fade when existing animation infrastructure supports it; no 3D globe, particles or custom animation engine in MVP. Reduced-motion mode gives identical information.
- **Responsive layout:** single-column narrow, two-column tablet, grid desktop; large localized labels wrap. Do not truncate dates, qualifiers or evidence state. Default to static Compose vector/Canvas and standard layouts.

## 1. First Magic: make the first minute memorable

### 1.1 First Stamp

**MVP:** a guest/sample landing panel using a prebuilt fixture and the same Atlas Card used for real history. If guest migration is not approved, ship a non-persistent, clearly marked sample preview first; do not make identity architecture a launch blocker.

- Start with three choices: Import my history / Add a memory / Explore a sample. No 12-step onboarding questionnaire.
- Quick capture suggests existing supported facts, never inferred ones. One confirmed place or flight can be enough; a sample account may show a richer reveal.
- For a real one-visit user: “Your atlas begins here.” Show the actual collected item, its associated eligible collections, and an invitation to add another memory. For a flight-only user: “Your flight collection begins here.” Avoid suggesting they visited the destination unless policy supports it.
- Large importer: show review queue and safe counts; don't force immediate resolution of every ambiguous entry before viewing confirmed results.
- Empty sample can be reset. Sample preview always labelled, share disabled or permanently watermarked SAMPLE. No silent merge or upload.
- Return after sign-in interruption: resume review where local persistence is permitted. Preserve cancel and undo. If unsupported, state it before beginning.

### 1.2 World Reveal: one engine, many moments

An editorial stack of up to five evidence-backed highlights, with a compact all-changes list. Reuse the same rendering for imports, manual additions and completed trips. Do not award extra credit for replaying.

| Moment | Example copy | Projection |
|---|---|---|
| First confirmed place | “Your atlas has its first stamp.” | first eligible place |
| Added multiple items | “Your world just grew by 8 places.” | before/after set difference |
| Historical import | “12 memories rediscovered.” | confirmed backfill delta |
| Rarity | “A Mythic find joins your collection.” | highest approved rarity in delta |
| Set completion | “The Baltic chapter is complete.” | approved set complete after, not before |
| Near completion | “Only one piece remains.” | exact missing count |
| Record | “A new northernmost visit.” | validated physical visit latitude |
| Return | “A familiar place, a new memory.” | confirmed repeat activity; no second place collection |
| No change | “Your atlas is up to date.” | zero delta |

**MVP:** static reveal with existing counts; no animation required. A saved replay is optional later; first version may build from the current confirmation transaction only. If old snapshot unavailable, show an honest current-state recap instead of a fabricated diff. Dedup against authoritative evidence and baseline. Respect event vs import date.

**Motion and bulk rewards:** [The Collector's Moment](NEXT_HORIZON_COLLECTORS_MOMENT.md) specifies a static-first summary, bounded star/emblem animation and scoped all-new discoveries view. One foreground confirmation batch, one optional celebration; no per-trophy popups.

### 1.3 Cabinet preview

Place a single rotating editorial card on Overview, selected deterministically from useful confirmed facts (not random daily rewards). User can skip, hide, or view evidence. Examples: “Your first island collection,” “Your longest recorded flight,” “A place with a story,” “One away from a complete set.” A small library of template keys and existing facts is sufficient. No cron, no AI, no push.

## 2. Collector Intelligence: turn facts into things worth collecting

### 2.1 Secret Trophies / Hidden Achievements

A reveal should explain the discovery after it is confirmed. Hidden trophies are absent from discovery hints until unlocked; show ordinary trophies normally. Use the existing evaluator and approved rule manifest. Criteria are examples pending owner review, not changes to production eligibility or scoring.

| Proposed trophy | Evidence / simple rule | MVP complexity |
|---|---|---|
| First Stamp | first eligible place (onboarding moment, not a separate MVP trophy or TP award) | XS |
| Lost Gateway | first qualifying historically retired airport | S, if availability manifest exists |
| Airport Alphabet | distinct recorded airport-code initials cover all A–Z; catalogue/code validity must be checked, no expectation all letters are feasible | S, feasibility gate |
| Three Continents | confirmed qualified visits in three distinct canonical continents | XS |
| Four Corners | confirmed physical presence evidence resolves four non-boundary lat/lon quadrants; no catalogue-pin inference | S |
| Across All Longitudes | at least one confirmed physical presence resolving each of six fixed 60° longitude bands; no implied continuous path | S |
| Both Sides of the Equator | confirmed physical presence north and south of equator | XS |
| Back Again | two independently confirmed visits to the same eligible place in different known calendar years | S |
| A Hundred Discoveries | 100 distinct confirmed collectible items within a named domain | XS |
| Island Chapter | complete an approved island set | XS |
| The Final Stamp | first transition from N−1 to N on an eligible set | S |
| A World in One Year | confirmed visits in multiple canonical continents in a single known year, threshold curated | S |
| Takeoff & Touchdown | same canonical airport used as qualifying departure and arrival, when supported | S |
| Opposite Ends of Earth | two qualified physical points within approved antipodal tolerance | M, spatial index |
| The Day That Came Twice | confirmed timed segment and local calendar reversal across date line | M, skip if data absent |
| Around the World | ordered continuous eligible itinerary with documented winding and closure | L, later |
| From Low to High | verified physical elevation extremes; no summit inference | M/L, later |

Do not ship trophies with unattainable or ambiguous criteria just because names sound good. Airport Alphabet is a design experiment: if all initials are not realistically present, omit it or choose a reviewed attainable subset with transparent label. No trophy for unsafe destinations, risky airport landings, political status, number of expensive trips, or unverified social ranking.

**MVP:** start with five or fewer XS/S rules using existing evaluator primitives. The rest are optional backlog candidates, not an instruction to create a bespoke engine. Trophies must have immutable keys, versions, localized explanation, test fixture, and reversible grant semantics consistent with existing rules. Recomputed historical trophies need not claim an exact unlock date if data is coarse.

### 2.2 Within Reach / Collection Radar

Offer a small shelf of collections with informative and attainable missing counts:

- One Away: N−1 of N in a curated set, complete name of missing member.
- Final Pieces: two or three missing members; show all if short.
- New Chapter: early progress in a nontrivial collection; opt-in browsing, not default ranking.
- Your Watchlist: explicitly saved existing collections only if preferences infrastructure exists; otherwise ordinary filter/dismiss.
- Completed shelf: complete collections with collection seal, count, evidence, optional share.
- “Explore missing places” opens existing Explore filters. No route planner, fares, or safety prediction.

**MVP algorithm:** eligible sets with >=2 members and some confirmed coverage, sort by missing count then completion ratio then stable set ID; limit to e.g. three with existing category diversity if easy. Optional editorial priority later. Compute membership using approved eligibility; do not load global entity graph. Empty state: “Every collection starts somewhere. Browse the world.” If catalogue adds a member, explain updated denominator without treating history as lost. No global rarity claims.

### 2.3 Future Unlocks / What Awaits

[Detailed specification and four-panel mockup](NEXT_HORIZON_FUTURE_UNLOCKS.md): preview only on saved planned travel, clearly labelled transit/stay scenarios, conditional collection completion and actual reward only after confirmed eligible travel. No projected TP in MVP.

Reuse planned flight impact projection. Show one hypothetical card per planned trip or flight with airport, conditional country eligibility and set delta, only if supported by authoritative inputs. A small upcoming list may aggregate a union. Distinguish forecast vs actual using dashed outlines plus explicit label.

- “If this flight completes as planned, ROR could join your airport collection.”
- “Country collection depends on a qualifying stay.”
- “Aircraft not yet confirmed.”
- “Already collected: this flight would not add a new airport.”
- “Plan changed. Forecast refreshed.” / “Flight cancelled. No unlocks granted.”

**MVP:** single planned flight preview, existing projection, no global simulation. Set/trophy forecasting later only where rules are pure and inexpensive. If planned date absent, display uncertainty. No planned trip becomes an achievement through this UI; compare when confirmed. No new itinerary planner.

### 2.4 Signature Experiences / Beyond the Visit

Turn a place detail into a tiny cabinet of editorially curated, independently optional experiences. A main visit is already complete without them. Never require a particular path to another experience.

| Place | Candidate experiences (curation/source review required) |
|---|---|
| Matterhorn | seen (main collection under owner policy); reached Hörnli Hut; reached summit |
| Death Valley | visited; reached Badwater Basin |
| Dead Sea | visited; floated in the water |
| Panama Canal | visited; transited the canal by vessel |
| Grand Canyon | visited; reached the Colorado River within the canyon |
| Eiffel Tower | visited; reached the summit observation level |
| Great Barrier Reef | visited under canonical rule; snorkelled; scuba-dived |
| Niagara Falls | visited; viewed from both national sides where qualified evidence exists |
| Table Mountain | visited; reached the summit plateau |
| Mount Fuji | visited/seen under approved policy; reached summit |

These are optional memories, not challenges or travel recommendations. No new GeoEntity children invented to make checkboxes. No automated experience grant from flight, view, altitude or GPS. Curate a small initial set of globally recognizable cases, with precise semantic descriptions and authoritative sources. Avoid mundane variants and risky checklist pressure. User explicitly confirms experience; unknown date permitted if existing policy allows. Revocation does not erase the main visit.

**MVP:** extend TV-238 manifest and existing confirmation UI; one reusable row with title, eligibility explanation, confirmation state. No new experience editor or user-generated global catalogue.

### 2.5 Atlas Series / Combination Collections

**Country-group specialization:** [Country Seals](NEXT_HORIZON_COUNTRY_SEALS.md) provides 40 country-group sets and individual small vector emblems, with a [localized compact label catalogue](NEXT_HORIZON_COUNTRY_SEALS_VOICE.md). Reuse the same World Sets and collection-completion projection; no separate point economy.

Make Explore feel curated, not generated. Reuse existing World Set infrastructure. Every set needs a clear membership rule, canonical references, editorial explanation, sources, version and manageable size. These are candidate names, not researched final membership.

| Name | Theme | Candidate examples |
|---|---|---|
| Far Corners | geographically separated remote settlements | Longyearbyen, Ushuaia, Hanga Roa; review definition |
| Cities at the Crossroads | cities shaped by continental/cultural crossroads | Istanbul, Tangier, Panama City |
| Atlantic Outposts | selected Atlantic islands | Madeira, Azores, Cape Verde; exact entity lens reviewed |
| The Great Straits | iconic strait viewpoints or existing canonical places | Gibraltar, Bosphorus; no implicit crossing |
| Island Capitals | selected capitals on islands | Reykjavík, Valletta, Victoria |
| Crown of the Alps | iconic existing Alpine places | Matterhorn, Mont Blanc, Dolomites sites |
| The Volcanic Atlas | selected iconic volcanic landscapes | Etna, Teide, Kīlauea; safe ordinary visits |
| Ocean Gateways | curated historic port cities | Singapore, Cape Town, Lisbon |
| Silk Road Chapter | curated heritage sites along historic routes | Samarkand, Bukhara; sourced membership |
| Aviation Icons | approved commercial aviation gateways | use existing airport rarity data |
| Lost Gateways | retired airports with valid historical rules | Kai Tak, Tempelhof |
| Ocean Shores | curated existing eligible coastal places; editorial subset | no new ocean GeoEntity type |
| The Great Rifts | curated existing Rift landscapes | source and canonical IDs required |
| Land of the Midnight Sun | selected places with documented seasonal phenomenon | not a claim user observed it |

**MVP:** three reviewed sets of 5–12 existing entities, localized title and rationale, no UI beyond existing set cards. No feature-specific tables or per-set bespoke rendering. Do not claim arbitrary set definitions are exhaustive, objective rankings or actual rarity. If an example is absent from canonical catalogue, omit or resolve through existing catalogue workflow rather than create fake entity.

### 2.6 Unexplored World / Beyond Your Footprint

Show separate bars for eligible countries by selected lens, curated city catalogue, UNESCO, World Icons, airports and other supported domains. Show catalogue version where material, current denominator, missing count and browse link. Separate historical/vaulted collections. “Your atlas contains 89 of 250 World Icons” is meaningful; “You have explored 0.0007% of Earth” is not. Do not combine incompatible denominators or assign unknown countries to a region. A domain with no supported denominator displays collected count and hides percent.

**MVP:** reuse existing list/filter and summary count; no giant unvisited map. Add a “Not collected” filter before inverse map layers. For large catalogues query pages rather than all entries.

## 3. Personal Identity: a portrait made of travel

### 3.1 Travel DNA / Explorer Profile

The [detailed Travel DNA design](NEXT_HORIZON_TRAVEL_DNA.md) supersedes the earlier candidate archetype names below. It defines exact proposed thresholds, evidence availability, a deterministic multi-axis headline, EN/PL copy and static mockups. Earlier labels are brainstorming aliases, not separate rule IDs.

Begin with descriptive, evidence-based archetypes, not invented scores. Choose a few clear facets from existing counts and curated tags. Examples:

| Archetype | Candidate evidence | Example microcopy |
|---|---|---|
| Island Hunter | confirmed visits to approved island-related set members | “Your atlas has an island-shaped streak.” |
| Aviation Nomad | recorded aviation diversity | “Your collection is rich in airports and aircraft.” |
| Heritage Hunter | confirmed heritage set members | “History leaves a strong mark on your atlas.” |
| Urban Explorer | confirmed curated cities | “Cities are a prominent chapter of your travels.” |
| Nature Seeker | confirmed curated nature places | “Natural wonders stand out in your collection.” |
| Frontier Explorer | approved remote-place tags, if available | “Remote places feature in your recorded history.” |
| Polar Explorer | confirmed qualifying polar geography | “Your recorded footprint reaches polar latitudes.” |
| Mountain Seeker | confirmed curated mountain-place visits | “Mountains are a recurring theme in your atlas.” |
| Ocean Wanderer | confirmed eligible ocean/island-related collections | “Coastal and island places feature prominently.” |
| Atlas Generalist | sufficient evidence across several comparable facets | “Your atlas spans several kinds of discovery.” |

**MVP:** show up to three factual facets with counts, e.g. 8 island-set members, 14 heritage sites, 23 airports. Do not rank unlike units against each other. Only add primary archetype after a reviewed normalized rubric and adequate sample; allow “Your DNA is still taking shape.” No population percentile, personality judgment, self-esteem ranking or implicit claim about motivations. Hide if user prefers. A later radar chart uses versioned rubric scores, not raw counts pretending comparable.

### 3.2 Lost to Time

A historical shelf with availability seals: collected, not collected, date needs review, historical status unknown. Start with existing VAULTED airports if supported, then extend only after source curation and owner approval.

- “A gateway to another era.” / “Collected before it closed.”
- “This place changed forever. Your recorded memory remains.”
- “The year is known, but the closure boundary falls inside it. Review date.”
- “Historical item; no longer collectible in the ordinary way.”
- “Not collected” is neutral, never a permanent failure. Do not show impossible items as missing in active completion.

**MVP:** filter existing historical airport records; card reuses existing rarity and availability. Azure Window and Concorde are expansion concepts requiring explicit dated evidence rules and supported domain. No generic historical entity table until needed. Do not turn a modern location visit into a historic experience.

### 3.3 Time Machine / My Chapters

Use existing timeline and known dates. Start with a static year list, then a lightweight stepper.

- Chapter title from one supported milestone: “First recorded visit to Asia,” “A new personal record,” “First recorded Mythic find,” “A chapter of islands.”
- Year summary: distinct collected places up to year, confirmed flight count that year, one highlighted milestone. Label cumulative vs annual.
- Undated history: separate “Memories without a date.”
- Year ranges/partial dates: no fictional exact order. Use aggregate bucket only where supported.
- Year with no known records: skip or label “No dated records,” not “You did not travel.”
- Historical classification: explain current catalogue may differ from classification at time of trip.

**MVP:** year list and previous/next buttons with existing map view optionally filtered by year. No video, encoding, full globe, animation engine or reconstructing nonexistent historical routes. Later portrait slideshow export can reuse still cards; video remains a feasibility spike.

### 3.4 Worldmark

A deterministic decorative graphic from a privacy-safe aggregate vector, not a unique identifier or biometric. Four simple variants, choose one shipped first:

- **Atlas Rings:** concentric segmented rings for continents or supported domains, with legend; missing/unknown differentiated.
- **Compass Bloom:** radial petals representing normalized approved facets, optional later.
- **Passport Mosaic:** colored squares from approved rarity distribution, labeled counts.
- **Orbit Lines:** arcs from broad region counts, explicitly decorative and never a flight map.

**MVP:** vector donut/segmented ring using standard drawing primitives and 6–8 aggregate buckets. Zero or unknown counts use clear empty state. Stable colors, deterministic layout, no exact locations or dates in exported graphic unless expressly chosen. No hash of account IDs/history, no claim of uniqueness. Add accessible table alternative. Reuse Collector Studio export.

### 3.5 The Record Book / Personal Bests

Each personal record is an evidence-backed title, value, unit, date precision and view-source action. Use existing record projection; skip unavailable metrics.

| Record | Evidence guard |
|---|---|
| Farthest North / South | qualified physical place coordinate, not overflight or airport transit unless record explicitly aviation |
| Longest Flight | estimated great-circle segment length, not measured route |
| Most Active Year | known-year confirmed activity count, named metric |
| First Recorded Country | ordered known dates; ambiguity/ties shown |
| Largest Collection (within a domain) | comparable eligible set counts within a named domain; no cross-domain rank |
| Most Revisited Place | supported confirmed distinct visit records, no duplicate imports |
| Rarest Find | approved rarity, ties disclosed |
| Biggest Collection Chapter | eligible set progress in a known time bucket, if historical state derivable |
| Highest / Lowest Physical Visit | reliable actual physical elevation; otherwise omit |
| Most Used Airport | qualifying flight endpoints, label departures/arrivals and count |

**MVP:** three records using reliable existing data, one compact card with link to existing detail. Avoid bespoke prose generation. Template examples: “Your longest recorded flight: 10,420 km estimated.” “Three places share your rarest collected tier.” “Your northernmost confirmed visit.” No personal information in sample templates.

## 4. Return and Share: reasons to come back without addiction mechanics

### 4.1 Field Notes / Monthly Edition

A small issue of the user's travel magazine. Show confirmed trips/visits/flights in selected month, new collectible count, one highlight, set progress and historical imports separately. Use existing timeline queries, no background scheduler in MVP. Access from Overview or existing recap screen.

- “December in your atlas” / “3 new places · 4 recorded flights.”
- “Two older memories were added this month” only if import dates available; don't confuse them with travel date.
- Quiet month: “No dated travel recorded this month. Browse a past chapter.”
- Month incomplete: “So far this month” with snapshot date.
- Date ambiguity: exclude from exact-month metrics or explain separate unresolved bucket.

MVP is a static monthly card rendered on demand. No email, push, video, or remote jobs. Annual Wrapped remains its own existing feature.

### 4.2 On This Day / From the Archive

Revisit a confirmed exact-date memory using month/day matching in appropriate user timezone, with source and year. Partial dates support month/year archive, not fake anniversaries. Handle leap day explicitly (show only exact date in leap years for MVP). Dismiss and opt out; avoid exposing private trips on lock screen. No daily notification service. If none today, hide card.

### 4.3 Discovery Inbox / Missing Pieces

A purposeful queue with three distinct states: ready for review, needs more evidence, resolved. Use existing proposal IDs and review mechanism.

- “A flight may match an existing record. Review duplicate.”
- “This date is incomplete. Keep it as a year or add detail.”
- “An airport code changed. Review suggested historical match.”
- “This arrival may qualify for a country visit under the existing stay rule. Confirm required details.”
- “No unresolved proposals. Your atlas is up to date.”

**MVP:** existing queue sorted by actionability, one reason line and buttons for existing confirm/edit/reject. Don't introduce suggestions requiring inference beyond approved producers; no AI mutation; hide already dismissed. Avoid treating unknown fields as errors. Batch review only if existing confirmation semantics remain explicit per item.

### 4.4 Collector Studio / Postcards from your atlas

A reusable vector card family, not a social network. User chooses a card, sees redaction preview and exports locally where supported. No account discovery, rankings or shared collections. Every card carries truthful qualifiers (SAMPLE, HYPOTHETICAL, ESTIMATED, historical period) when needed. Never export sensitive dates/locations by default.

| Template | Big focal point | Small secondary line | Motif |
|---|---|---|---|
| Atlas Cover | 42 countries | selected lens | orbit rings |
| First Stamp | First collected place | confirmed date precision | stamp outline |
| Rare Find | Mythic | item name, approved tier | faceted seal |
| Secret Trophy | Four Corners | exact rule summary | compass |
| Final Piece | 6 / 7 | one missing | segmented strip |
| Lost to Time | Collected before closure | historical status | archive ticket |
| DNA | Island Hunter | evidence facets | stacked bars |
| Worldmark | personal ring | legend | vector rings |
| Record Book | longest recorded flight | estimated distance | arc |
| Time Machine | 2018 → 2026 | chapter count | timeline |
| Monthly Edition | month/year | confirmed highlights | magazine typography |
| World Reveal | +8 places | confirmed change | delta grid |

**MVP:** render a single 4:5 static card using existing export stack and two templates. Reuse same model for 9:16 when supported. If image export absent, first ship in-app preview and accessible copy/share text; no promise of native video. No external fonts or stock photos, no server image generation. Export is optional, never a retention requirement.

### 4.5 Little moments of magic (optional XS/S polish)

These micro-experiences deliberately reuse the same components. Ship selectively rather than treating them as fifteen new features.

| Moment | Copy / visual treatment | Data and limitation |
|---|---|---|
| Milestone seal | “Your 25th collected country.” | selected lens, known ordering or confirmation transition; not a fabricated historical date |
| A rarity shelf | “Your cabinet of rare finds.” | filter current approved tier, no new rarity system |
| The missing tile | an outlined final collection tile | approved set difference; neutral wording |
| A familiar face | “You've recorded this airport before.” | existing qualified endpoint; not a second unlock |
| My first chapter | first known year header | known year; no implied first-ever travel |
| The longest arc | simple decorative curved line | estimated flight distance, not tracked path |
| A new branch | “Your first collected member of this series.” | exact set membership transition |
| A double discovery | “One memory, two collections.” | one canonical fact qualifies for two existing sets, no duplicate TP |
| A quiet victory | “All proposals reviewed.” | resolved queue, not a reward or badge |
| The Atlas Index | alphabetical filter of collected items | existing sorted list |
| A rarity mosaic | colored tiles grouped by tier | aggregate counts; label each tier, cap displayed tiles |
| A timeline bookmark | “Return to this chapter.” | existing screen state/preferences if supported, otherwise skip |
| The next chapter | “See what this planned flight could unlock.” | existing read-only preview; never a confirmed trophy |
| Your last addition | “Latest confirmed memory added.” | confirmation timestamp, not travel chronology |
| A collection certificate | simple optional completion postcard | reviewed set version and exact denominator; no blockchain or credential claims |

### 4.6 Small-screen copy and empty states

Use clear language before poetic language. “Collected”, “Not collected”, “Needs review”, “Hypothetical”, “Unknown”, and “Historical” always beat metaphor when communicating state. Let headers carry the poetry and supporting text carry the evidence. Examples: “A world waiting to be collected” (empty set); “Your memories are safe here” only if persistence is actually guaranteed; “Saved on this device” for local-only guest state; “No new unlocks, but your flight is recorded” for a return to a familiar airport. Avoid “You missed out”, “Only today”, “Almost legendary”, or “Beat other travelers”.

## 5. Implementation recipe: build a small toolkit, not a giant roadmap

Complexity labels are relative hypotheses, not calendar estimates. XS = template or existing projection reuse; S = small query/component or existing rule extension; M = cross-surface/projection change; L = defer until foundations. Verify actual code and active TV tickets before promotion; avoid duplicate PRs.

| Quick-win candidate | Existing input | UI primitive | Cost | Ticket relationship |
|---|---|---|---|---|
| First Stamp card | confirmed first item | Atlas Card | XS | NH-03/04 |
| Sample reveal | isolated demo fixture | Atlas Card | S | NH-01 |
| Static World Reveal | confirmation delta | Atlas Card + list | S/M | TV-255 / NH-03 |
| Cabinet highlight | existing records/sets | Atlas Card | XS/S | NH-03/20 |
| One Away shelf | set membership and visits | Collection Strip | S | NH-07 |
| Missing collection filter | existing set query | filter | XS/S | NH-12 |
| Five simple trophies | approved evaluator inputs | Seal + evidence | S | NH-05/06 |
| Single flight potential | existing preview | State Pill + card | S | NH-08/09 |
| Experience row | TV-238 data | list row | XS/S | NH-10 |
| Three editorial sets | existing canonical entities | existing set card | S, curation | NH-11 |
| Unexplored counts | domain totals | Collection Strip | XS/S | NH-12 |
| DNA facets without scores | existing approved counts | list + labels | S | NH-13/14 |
| Vault filter | existing availability | Seal + list | S | NH-15/16 |
| Year chapter list | dated timeline | Timeline Row | S | NH-17 |
| Atlas Rings | aggregate vector | simple Canvas | S | NH-19 |
| Record highlights | existing records | Atlas Card | XS/S | NH-20 |
| Monthly card on demand | timeline month query | Story Tile | S | NH-21 |
| Anniversary memory | exact dates | Timeline Row | S | NH-22 |
| Inbox reason labels | existing proposals | list + State Pill | XS/S | NH-23 |
| Two static share cards | existing export if available | Story Tile | S/M | NH-24 |

### Suggested first release order

1. **Proof of magic:** sample preview, static reveal, First Stamp, One Away shelf, existing personal record highlight. No guest account migration or new scoring needed for sample-only release.
2. **Collector depth:** simple approved hidden trophies, existing achievement layers, three reviewed editorial sets, uncollected filters, preview of one planned flight.
3. **Identity:** factual DNA facets, existing Vault filter, year chapters, Atlas Rings and two share cards.
4. **Return:** monthly card, on-this-day card, useful inbox reasons, additional template variants.
5. **Only after evidence:** guest persistence/migration, normalized DNA rubric, historical expansion, multi-plan forecasts, sophisticated spatial trophies and video. Require actual user feedback and architecture review.

### A single projection contract (conceptual, not a schema mandate)

Prefer existing DTOs and UI state. If reusable presentation model is needed, keep it derived and typed, not a new domain store:

```kotlin
// Illustrative shape only; adapt to existing KMP conventions.
data class DiscoveryCard(
    val templateKey: String,
    val evidence: List<EvidenceRef>,
    val state: DiscoveryState,
    val arguments: Map<String, DisplayValue>,
    val action: ExistingNavigationTarget?
)
```

Typed existing equivalents preferable to a generic map if available. Template keys are stable; localized strings never assembled by concatenating grammar fragments. Build cards from confirmed projections and existing proposal/preview models; no writes to core visit tables. Do not store decorative cards as achievements. Card generation deterministic and bounded; no unbounded global traversal. Evaluate only on relevant changes or screen request; skip background jobs. If data absent omit the card rather than fill it with AI. Caches, if needed, follow existing invalidation and ownership.

### Shared fixture and release checks

Create a synthetic fixture with one confirmed place, flight-only transit, repeated visit, 2/3 completed set, planned flight, historical airport with precise date, ambiguous historic date, unknown date, and empty history. Extend existing test fixtures rather than seed production. Assert every projection agrees across Overview/Explore/Achievements; one correction recomputes all affected cards; offline state clearly marked; redaction does not leak through exports; sample never becomes personal history; no hypothetical facts counted. Test seven locales, narrow screen, large font, dark/light, reduced motion and keyboard. Measure rendering/API budgets before adding caching. Each MVP must have a usable static state with no animation.

### What NOT to build

No matching, friend finder, social comparison, leaderboard, community-dependent rewards, generic AI agent, gamified danger, routing, passive GPS, multiplayer, marketplace, live weather, external image dependency, paid mystery packs or loot mechanics. No new tab for each concept. No daily streak, urgency timer, guilt messaging or fake scarcity. No new canonical place types or rarity tiers. The intent is a collector experience that works with one user and existing history.

**Success test:** a first-time user can find one truthful surprise, understand why it is true, and see a clear reason to return. They should never need to believe an invented statistic or fill a second travel database to get the magic.
