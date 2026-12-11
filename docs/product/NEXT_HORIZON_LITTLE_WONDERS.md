# The Atlas of Little Wonders

Companion to [The Next Horizon](NEXT_HORIZON.md) and [The Collector's Field Guide](NEXT_HORIZON_FIELD_GUIDE.md). A second wave of **36 small, distinct product concepts**. These are optional presentation slices, not new canonical scoring rules or approved TV tickets. Each is useful with one account, no community, no live external data and no AI. All examples are synthetic. Implement only if the prerequisite is actually available; an absent field is a reason to omit a card, not invent data.

See also [The Discovery Lab: Personal Travel Intelligence](NEXT_HORIZON_DISCOVERY_LAB.md) for ten proposed differentiators, with read-only counterfactuals, coincidence rules, a personal quiz, historical annotations, explainable receipts, greedy trip coverage and retrospective recall. These proposals reuse the existing NH/LW integration points and do not change the active backlog.

**Naming and product review:** [The Tripventory voice](NEXT_HORIZON_VOICE.md) defines proposed seven-locale labels, English/Polish hooks and state vocabulary. [Product review and delivery gates](NEXT_HORIZON_REVIEW.md) consolidates overlapping concepts and resolves MVP, evidence, privacy and scope ambiguities. The canonical owner decision register takes precedence; stable proposal IDs are unchanged.

## The second wave in one picture

![Nine additional concept screens](next-horizon-art/06-little-wonders.svg)

The objective is to let people look at their recorded world from surprising angles. A user should be able to open the app with no new travel and still learn something. No new top-level tab: place a small number of these cards on the existing Overview, Explore, Flights, Trips, Achievements or Logbook screens. A card is not a new domain entity, trophy, rarity tier or points source.

Complexity: XS = existing projection plus template; S = a bounded query/grouping or component; M = optional later when more foundations are needed. These are hypotheses, not calendar estimates. TV references are integration points, not statements of shipped availability.

## A. The world in a different light (Overview)

### LW-01. Then & Now — how much has changed since your first chapter?
Compare two known-year cumulative footprint snapshots, with “then / now” side by side. Example: “2018: 12 countries / 2026: 42 countries.” Show both years and lens, highlight additions, not a fictional loss caused by catalogue updates. **MVP S:** existing TV-278 era projection twice; reuse two stat cards, no map animation. If undated records exist label “dated history only”. No before/after if either period cannot be reconstructed.

### LW-02. North to South — see your north–south spread
A vertical strip with pins at northernmost, southernmost and optionally equator-nearest confirmed physical locations. Example: “79° N / 54° S”; use actual qualifying physical-presence evidence with sufficient positional precision, not catalogue PRIMARY pins, territorial centroids, aircraft overflights or airport transit as physical place visits. **MVP S:** TV-243/280 extremes projection and a simple line. Separate aviation variant if supported. Show unknown coordinate exclusions; no geolocation permission.

### LW-03. World in Quadrants — a geography portrait without a world map
Four tiles NW/NE/SW/SE, showing counts of distinct qualifying physical locations, with equator/prime meridian boundary items in a separate count. Example: “NE 18 · NW 12 · SE 4 · SW 2.” **MVP S:** group confirmed physical-presence points with sufficient positional precision, normalize longitude convention, reuse 2×2 grid. Unlike Four Corners trophy, this is continuous distribution, not unlock or TP. No claim about area covered.

### LW-04. Longitude Rings — a circular longitude portrait
Plot six fixed 60° bands around a ring, labels at band boundaries and one largest empty band if any. Example: “Your recorded places span five of six longitude bands.” **MVP S:** group confirmed physical-presence points with sufficient positional precision; draw six sectors. Boundary assignment and wrap at ±180° deterministic; never imply that the user crossed an ocean or travelled continuously. No new scoring.

### LW-05. Atlas Kaleidoscope — switch how the same world is colored
On an existing eligible map/list, switch collected items between approved rarity, domain, first recorded year, or source category. Example: “View by era” colors known-year entries; undated entries use neutral pattern. **MVP S:** use one existing layer and a legend/filter, not separate maps. A switch must not change visit eligibility, lens, or count. Skip unsupported dimensions.

### LW-06. New & Familiar — breadth versus depth
Two independent columns: distinct collected places and repeated recorded visits. Example: “42 distinct places · 17 additional confirmed visits.” **MVP XS/S:** group by canonical ID, count distinct confirmed visit episodes only where existing semantics allow repeat counting; do not infer a repeat from multiple import records. No composite breadth/depth score, no claim of travel quality. Useful for travelers who revisit favorite places.

## B. A personal aviation museum (Flights)

### LW-07. Flight Constellation — the airport network you actually flew
A hub-and-spoke view for one selected airport: five most frequent direct recorded neighbors, inbound/outbound counts, “+N more” link. Example: “KRK: 14 recorded connections to 8 distinct airports.” **MVP S:** group actual eligible recorded endpoints; show a horizontal list first, optionally a schematic with equal radial spacing. No route search, live network, presumed home airport or exact flight tracks. See the underlying flights.

### LW-08. Route Collection — collect distinct flown airport pairs
Shelf of recorded direct pairs, grouped directionally by default; optional undirected toggle explains the denominator. Example: “KRK → ZRH, 3 recorded flights; ZRH → KRK, 1.” **MVP S:** canonical endpoint aggregation, link existing filtered flight list. Exclude planned/cancelled and incomplete endpoints. Historical airport identity uses dated lineage, not code string alone. No new GeoEntity or TP.

### LW-09. Aircraft Family Album — your fleet across generations
Tiles by existing aircraft family, type and variant when actually known. Example: “A320 family · 24 known flights; aircraft unknown · 9 flights.” **MVP S:** reuse TV-224/225 catalogue and fleet projection; parent rollup only where approved type relationships exist. Do not infer variant from airline or route. Unknown stays unknown; no new aircraft rarity formula.

### LW-10. Airline Time Capsule — the carriers in your own logbook
Show first and latest known recorded flights per canonical airline, counts, and optionally historically retired carriers only if an approved dated manifest exists. Example: “First recorded flight with Airline A: 2016.” **MVP S:** airline grouping and dates, ordinary list. Distinguish operating vs marketing carrier where stored, do not merge brands on name similarity. No historical status inferred from inactivity.

### LW-11. Flight Spectrum — short hops to long arcs
A histogram of existing estimated segment distances with fixed bands (0–499, 500–1499, 1500–3999, 4000–7999, 8000+ km). Example: “18 short hops · 6 long-haul-distance segments.” **MVP S:** aggregate existing great-circle estimates; explicit distance bands are display buckets, not commercial definitions or actual miles flown. Unknown distances separate; boundaries tested. Link filtered flights.

### LW-12. Around Earth, in Distance — a comprehensible distance story
Convert the sum of qualifying estimated great-circle distances into equivalent Earth equatorial circumferences, using a documented reference constant (approximately 40,075 km, verify before production). Example: “80,150 km estimated ≈ 2 Earth circumferences in distance.” **MVP XS:** arithmetic plus localized label. Never imply actual circumnavigation or reconstruct tracked routes. Missing distances and estimate qualification visible. No reward for accumulating emissions or distance.

## C. A more interesting way to browse collections (Explore)

### LW-13. Many Worlds, One Place — one place, many stories
On an entity card, show every applicable reviewed set membership and which of those sets is collected. Example: “This place belongs to World Icons, Volcanoes and a regional series.” **MVP XS/S:** TV-213/235 membership query; existing links/chips. All status uses same footprint; one canonical item, no double TP. Empty membership simply omitted. Do not suggest set membership from name or image.

### LW-14. The Missing Link — one missing item, several nearly complete sets
Among missing members of a bounded set of relevant, approved near-complete collections, group by canonical entity. Example: “This one place would complete two collections, if qualified.” **MVP S:** use Collection Radar candidates only, count exact N−1 memberships. Label as hypothetical, not travel recommendation. Do not scan global catalogue; never imply eligibility or accessibility. If only one result, ordinary Within Reach card wins.

### LW-15. Rarity Spectrum — the texture of a collection
A compact six-segment count distribution for collected members of a chosen set, plus “unclassified” for unknown rarity. Example: “2 Common · 3 Rare · 1 Epic.” **MVP XS/S:** reuse approved rarity values, legend and accessible count list. Never average ordinal tiers or derive new set rarity. Separate denominator for missing members.

### LW-16. Curator’s Note — why a place belongs here
An editorial sentence on a set/entity card using existing sourced catalogue rationale and approved taxonomy. Example: “A volcanic landscape included in the curated Volcanoes series.” **MVP XS:** display reviewed localized text if present; omit if absent. No LLM-generated facts, stock-image requirement or extra data curation task hidden in UI ticket. Larger editorial manifest is separate work.

### LW-17. Stamp Album — visual checklist rather than another table
Grid of generic vector stamps for a small existing set, with filled/outline states, accessible labels, exact N/M and link to item. Example: Baltic States, three stamps. **MVP S:** reusable set progress component, cap first 12 tiles with “+N” and list fallback; no per-place artwork. No new semantics, localizable names and keyboard navigation.

### LW-18. Collection Compare — compare two sets, never two people
Show shared canonical members, members exclusive to each set and personal collection status. Example: “World Icons ∩ Volcanoes: 4 shared catalogue items, 2 collected.” **MVP S/M:** set membership intersection for two explicitly chosen bounded/paginated sets, no graph loading. Use count bars or 3 columns instead of a Venn diagram that falsely implies area proportionality. No cross-user data.

## D. Moments in your own story (Life Logbook / Trips)

### LW-19. The Book of Firsts — only the milestones where your world expanded
Timeline filter for known first recorded qualifying visits or flown airports, grouped by date precision. Example: “2018 · First recorded qualifying visit to Japan.” **MVP XS/S:** reuse TV-215 and Logbook TV-244; earliest-known is not necessarily first-ever. Ties grouped; undated firsts shown only where the existing projection can establish them. No synthetic entries.

### LW-20. Trip Compare — compare two of your own recorded trips
Two trip summaries showing actual associated confirmed places, airports or activities, with one shared/unique count per domain. Example: “Trip A: 3 countries / Trip B: 2; 1 in common.” **MVP S:** only explicit trip/activity associations, select two existing trips. No inference from date overlap, no winner, no trip planner. If associations unsupported, defer.

### LW-21. Return Ticket — how long between confirmed returns?
Detail on a revisited place or airport: first and latest recorded dates and interval only at valid precision. Example: “Recorded in 2018 and 2025” when only years are known; seven calendar years apart is not an exact elapsed duration. Exact duration requires sufficient date precision. **MVP S:** existing eligible repeated events, group by entity. Airport use not confused with place visit. No motivational guilt if time since last visit is long.

### LW-22. Month Mosaic — your recorded travel calendar
Twelve columns with counts of confirmed dated activities for a selected year; each opens filtered history. Example: 0 in February means “No dated records,” not “Stayed home.” **MVP S:** month grouping of eligible date precision, year-only and undated records separate; no inferred travel days. Use simple bars/tiles and count legend; no external calendar integration.

### LW-23. Trip in Three Cards — replay a recorded trip in three cards
A lightweight trip recap: one eligible departure or first known event, up to three recorded highlights, one return or last known event. Example: “A chapter of islands · 4 recorded stops.” **MVP XS/S:** existing trip log, evidence links; actual duration never inferred from missing dates. The title does not imply a weekend or duration. No generated narrative or photos.

### LW-24. My Memory Note — a personal caption for one memory
Optional short private annotation on a confirmed record if existing note field is available. Example: “The sunrise I still remember.” Show alongside objective record, explicitly “My note.” **MVP XS:** reuse existing notes and edit flow; no note schema or AI if not present. Personal note cannot establish new places, dates or achievements. Never include in share by default.

## E. Meaningful return without more data entry (Overview / Inbox)

### LW-25. Surprise Me — open a memory from my own atlas
A user-triggered picker of an eligible confirmed record, optionally filtered to domain. Example: “Rediscover a memory: first recorded visit to a city.” **MVP XS/S:** bounded paginated candidate query, stable per-session sequence or explicit next, avoid repeats in current session. No prize, scarcity, auto-push, streak or weighted loot mechanic. Respect hidden/deleted items. If no eligible memory, open sample or capture.

### LW-26. Did You Know? — factual insight of the moment
Select one useful template from existing confirmed aggregates. Example: “You have recorded more distinct airports than curated cities: 87 vs 24.” Counts may differ by domain and completeness; no ranking. **MVP XS:** pure template priority with minimum evidence; expose exact counts, skip stale/unsupported cards. No AI, daily scheduler or external fact engine.

### LW-27. What We Know — show what is known, not what is missing
In Inbox or record detail, display date precision and known/unknown optional fields as a calm summary. Example: “Date: 2018 · Flight number: unknown · Route: confirmed.” **MVP XS:** existing data quality indicators and edit link. Do not ask for needless data; unknown is valid. No completeness percentage, quality shame or automatic correction.

### LW-28. New Eyes on Your Atlas — reveal useful new collection membership after a catalogue update
If a trusted previous catalogue/version snapshot and membership diff exist, show existing confirmed facts newly recognized by an updated set. Example: “Your previously recorded place now belongs to a new collection.” **MVP M:** compare versioned memberships for user-touched entities only; otherwise omit change claim and show current membership. Separate data update from new trip, no duplicate unlock/TP, no reintroducing dismissed proposals. Never silently change eligibility.

### LW-29. Next Step — a context-aware entry point
One action selected from existing state: review a pending proposal, import history, view a nearly complete set, revisit a memory. Example: “2 proposals ready to review” or “Explore the missing pieces.” **MVP XS:** deterministic priority with dismiss/hide; no personalized ML, no new notifications. Empty history invites first capture; full history with no pending work offers browsing. No pressure to travel or complete optional fields.

### LW-30. My Atlas Desk — a configurable home shelf
Allow user to show/hide existing cards (collection, aviation, memories) using TV-245 preferences. Example: a casual traveler can prioritize countries and collections while an aviation enthusiast opens Fleet and Routes. **MVP S:** existing visibility switches, fixed ordering initially; no drag/drop, new dashboard builder or cross-account preference inference. Default small selection. Keep the primary capture action visible.

## F. Delight worth sharing (Collector Studio)

### LW-31. Atlas Cover — cover page for a personal collection
Static portrait title card with user-approved display name or generic “My Atlas”, three safe aggregate counts and decorative motif. **MVP XS/S:** reuse Studio template; label lens/unknown exclusions, public snapshot has no raw route map, exact timestamps, flight rows or GPS coordinates (OD-07). Display name optional, no fabricated title/rank.

### LW-32. Rarity Portrait — rarity as collectible art
Six color-and-text labeled strips sized by eligible collected rarity counts for one named domain. Example: “Airport collection · 2 Mythic, 6 Legendary…” **MVP XS:** reuse Rarity Spectrum projection and export renderer. Include unknown bucket; no percentile or claim to be more elite than others. Do not aggregate unrelated domains unless existing methodology supports it.

### LW-33. Memory Ticket — a commemorative record card
A stylized non-functional private memory card for a single chosen completed flight; example shows route, aircraft family only if known, and estimated segment distance. This is a private local preview, not a public share snapshot. **MVP S:** vector template from existing flight detail. Public share links must use only approved aggregated non-flight-row content under OD-07; do not expose this per-flight card as a public snapshot. Private local display/export requires separate approved policy; omit raw details otherwise. Label “Memory card · not a boarding pass”; no usable barcode, booking code, security or official airline branding.

### LW-34. The Book of Firsts — export a four-panel memory strip
Select up to four earliest-known records in different supported domains. Example: first known country, airport, attraction and aircraft. **MVP S:** existing earliest-known projection and 2×2 export template. Missing domain omitted rather than made up, date precision clear, export only user-selected content. No extra trophy.

### LW-35. My World in One Line — a copyable, honest travel bio
Example: “My atlas: 42 countries (UN-193 lens), 87 recorded airports and 16 World Icons.” **MVP XS:** localized template from confirmed counts; choose included domains and copy existing text share action. No claim of global percentile or public profile. Useful even where image export unsupported.

### LW-36. Collector's Edition — export a selected set as a small poster
Example: a completed three-member set rendered as generic stamps, or a partial set with explicitly outlined missing items. **MVP S:** reuse Stamp Album and Studio renderer; no new photo library or PDF engine. Cap poster at 12 members plus accurate total; missing items not disguised as collected. Redaction preview required; use established export/privacy rules.

## Wireframe sketch: what the existing Overview could become

```text
MY ATLAS                                     [ + Capture ]
42 countries     87 recorded airports     16 World Icons

THE KEYSTONE                        ATLAS ECLIPSE
1 missing place                     2018        2026
2 sets could complete               12   →       42
[ See collections ]                 [ Compare eras ]

DID YOU KNOW?                       SURPRISE ME
One memory, many stories.           Rediscover a recorded moment.
[ Open evidence ]                   [ Open a memory ]

YOUR DESK · Show / hide cards
```

This is a menu of alternatives, not an instruction to render every card simultaneously. Prefer a single primary reveal and at most two contextual secondary cards on narrow screens. Show useful, trustworthy information before decorative elements. A zero-history user gets First Stamp/sample, not empty charts. Returning users get one contextual novelty and direct capture.

## The inexpensive five to ship first

| Candidate | Why it feels new | Reuse / dependency | MVP |
|---|---|---|---|
| LW-13 Many Worlds, One Place | One place suddenly has many stories | TV-213/235 | XS/S |
| LW-14 The Missing Link | A single missing place ties several sets together | NH-07 / TV-213 | S |
| LW-07 Flight Constellation | A personal flight network becomes visible | confirmed flight endpoints | S |
| LW-25 Surprise Me | An old record becomes a new moment | Logbook TV-244 | XS/S |
| LW-35 My World in One Line | Immediate, portable pride without image export | TV-210–213 / Studio | XS |

After those, favor Stamp Album, Then & Now, Flight Spectrum, The Book of Firsts and Month Mosaic. These are small extensions to the earlier NH slices, not 36 mandatory implementation tickets. Fold into matching NH slices when promoted; check active TV work first. Defer catalogue-diff, advanced map switching and cross-trip comparisons if required projections are absent.

## Acceptance matrix for every little wonder

1. **Truth:** qualifying confirmed facts only; pending, deleted, planned, hypothetical and unknown never masquerade as collected. Source link on every factual claim.
2. **Identity:** canonical IDs; current approved lens; dated code lineage for aviation; no synthetic visits, new rarity tiers, duplicate TP or invented social benchmarks.
3. **Correction:** a corrected or removed source changes all affected cards; one deduplication path. No persistent decorative truth store.
4. **Dates:** distinguish exact date, known month, known year and undated; known-first is not first-ever; import time not travel time.
5. **Scale:** bounded user-touched reads, SQL grouping/pagination, no full graph, no background scheduler or new external service. Respect TV-291/273 budgets.
6. **Access:** existing Compose/KMP layout; text alternative to every diagram, keyboard and screen-reader access, high contrast, seven locales, reduced motion. No npm dependency.
7. **Privacy:** ONLY_ME, no other users, redaction preview and optional export, no personal data in demo. No notifications by default.
8. **Implementation:** no production schema changes for XS/S unless separately justified and approved. Existing UI visibility or real follow-up TV ticket; follow repository checks and ticket workflow.

The magical feeling should come from **a different view of the same truthful facts**, not from 36 new databases.
