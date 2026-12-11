# Next Horizon — Collect the world.

Single-player travel intelligence: reconstruct history → reveal collections → discover personal insights → preview future unlocks. Proposal backlog, not active TV tickets. Read this index first; open only the linked specification relevant to the task. Do not load raw SVG, all locale packs or fixtures for unrelated work.

## Shared contract

- Use Kotlin/KMP, shared Compose Material 3, five existing destinations, Quick Capture, footprint, catalogue, import staging and evaluator; share renderer only when TV-270 is available. One bounded user-touched projection per request; indexed membership, no global graph, duplicate policy, new engine or storage unless justified. Follow AGENTS.md, PRODUCT_VISION.md, OWNER_DECISIONS.md, current NEXT_BACKLOG.md; verify actual implementation before promoting proposal IDs.
- Confirmed facts only for actual collections/TP; canonical policy controls airport transit, territorial lenses, transboundary sides and date precision. Planned/unconfirmed proposals never count as completed travel; canonical read-time derivation from confirmed facts is allowed (Tier B, provenance required). Unknown optional fields are not disqualifying unless the rule needs them. Manual country marking is opt-in (default off). No fabricated dates, airport-to-city inference, catalogue pin/summit treated as physical presence, or duplicate entity TP. OD-11 curated city scope. Use existing rarity/TP; new trophy rules and baseline/identity changes require approval.
- Private by default; OD-07 aggregate share snapshots, zero raw flight rows, booking codes, exact timestamps or GPS. OD-09 opt-in AI stages proposals only. OP-02 no client analytics. OD-10 core imports/atlas/sets/rarity/offline/standard Wrapped remain free. No friend matching/social discovery, feed, bookings, routing, passive GPS, expenses, photo gallery, generic chatbot, streaks or risk incentives.
- EN/PL first; seven existing locale packs on implementation, localized plurals, no new locale store. Reuse existing UI or a small shared card/tile/progress/evidence component; names in mockups are conceptual, not existing classes. Responsive, keyboard/screen reader, reduced motion, 200% font, light/dark. Validate idempotency, corrections/deletion, unknowns, privacy, real performance and smoke tests. Mockups and fixture data are illustrative; native language/source/asset QA before shipping.

## Feature catalogue and order

| ID | Feature | Delivery | Details |
|---|---|---|---|
| NH-01/02 | First 90 Seconds / First Stamp | P0 source chooser, CSV/ICS, manual capture; guest migration later | [Onboarding](NEXT_HORIZON_FIRST_90_SECONDS.md) |
| NH-03/04 | World Reveal / Collector’s Moment | P0 actual delta, batch shelf; bounded motion | [Reward](NEXT_HORIZON_COLLECTORS_MOMENT.md) |
| NH-05/06 | Secret Trophies | P1 approved catalogue and reveal | [Catalogue](#secret-trophies-approved-catalogue) |
| NH-07 | Within Reach | P1 exact missing members, near-complete shelf | Below, LW-14 |
| NH-08/09 | Future Unlocks | P1 conditional read-only forecast, actual reconciliation | [Forecast](NEXT_HORIZON_FUTURE_UNLOCKS.md) |
| NH-10 | Signature Experiences | P1 curated manual subplaces | Below |
| NH-11 | Atlas Series / Country Seals | P1 country groups; P2 editorial sets | [Seals](NEXT_HORIZON_COUNTRY_SEALS.md), below |
| NH-12 | Unexplored World | P1 inverse collection browsing by domain | Below |
| NH-13/14 | Travel DNA | P1 factual facets then approved archetypes | [DNA](NEXT_HORIZON_TRAVEL_DNA.md) |
| NH-15/16 | Lost to Time | P2 existing historical airports first | PI-06, below |
| NH-17/18 | Time Machine | P2 year scrubber, optional portrait video | Below |
| NH-19 | Worldmark | P2 decorative aggregate graphic | Below |
| NH-20 | Record Book | P1 actual personal records | Below |
| NH-21 | Field Notes | P2 monthly recap on demand | Below |
| NH-22 | On This Day | P2 anniversary from exact dates | Below |
| NH-23 | Discovery Inbox | P1 existing proposals, context and review | PI-10, Almost World |
| NH-24 | Collector Studio | P2 share templates | Below |
| NH-25 | First-session usability / accessibility | P0 actual flow tests; no new tracking | Onboarding |
| PI-01–10 | Discovery Lab | P1/P2 personal insights | [10 ideas](NEXT_HORIZON_DISCOVERY_LAB.md) |
| AW-01–12 | The Almost World | P1 airport shelf + set intersection, later spatial context | [Almost World](NEXT_HORIZON_ALMOST_WORLD.md) |
| LW-01–36 | Little Wonders | XS/S cards and filters, selected by value | [36 ideas](NEXT_HORIZON_LITTLE_WONDERS.md) |

Use NH/LW/PI/AW/CS/FS as proposal-local references only; allocate TV IDs on promotion. P0 first meaningful discovery, P1 collector/recall/identity, P2 optional polish. Existing implementation/status is authoritative; extend equivalent TV work rather than create duplicate tickets. Each promoted slice ships UI or identifies a real UI follow-up.

**Reuse before expansion:** TV-255 import reveal; TV-213/234 sets and Explore; TV-238 attraction checklist; TV-240–242/290/292 achievements; TV-243/280 records; TV-278 era scrubber; TV-256 inbox; TV-264 opt-in text parser; TV-270/285 static exports. Check current status before promotion, especially the planned dependencies. One collection projection powers Radar, Missing Link, Country Seals, inverse browsing and set comparison; one evidence drawer, one reveal and one static export renderer. Prioritize existing gaps over new generic infrastructure.

## Secret trophies: approved catalogue

Owner-approved 2026-12-11 ([register](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)). Hidden until unlocked: a locked trophy shows "?" and its hint. Each is a one-shot award paying the OD-05 trophy bonus of its tier, revoked when its evidence goes. Evidence comes from `JourneyFacts` (TV-363). Flights are completed or diverted under TV-371. Counted countries are TV-325 qualifying countries (never transit). A presence point is a flown takeoff or landing airport, a confirmed visit or a road-trip stop. Timed rules need actual times (Tier A, or Tier D affirmed by TV-356). Same-date rules need a known local date. Catalogue pins and peaks are not presence.

| ID | Name | Rule | Tier | Ticket | Locked hint |
|---|---|---|---|---|---|
| FIRST_STAMP | First Stamp | First eligible confirmed place ever (the TV-332 transition) | COMMON | TV-363 | Every atlas starts somewhere. |
| FINAL_STAMP | Final Stamp | First incomplete→complete transition of any set or seal | UNCOMMON | TV-363 | Finish what you started. |
| RED_EYE | Red-Eye | Completed flight with actual local departure 23:00–04:59 that lands on a later local date | COMMON | TV-363 | Some journeys begin at night. |
| TIME_CAPSULE | Time Capsule | Confirmed activity in a known year at least 25 years before today | COMMON | TV-363 | Old memories count too. |
| UPPER_DECK | Upper Deck | Completed flight on a resolved A380 or 747 type | UNCOMMON | TV-363 | Some planes have stairs inside. |
| LINE_CROSSER | Line Crosser | Completed flight between airports on opposite sides of the equator | UNCOMMON | TV-363 | Cross an invisible line. |
| PUDDLE_JUMPER | Puddle Jumper | Completed flight under 50 km great-circle | RARE | TV-363 | Blink and you'll miss it. |
| ULTRA_LONG_HAUL | Ultra Long Haul | Completed flight of at least 12,000 km great-circle | RARE | TV-363 | Bring a very long book. |
| NEW_YEAR_AIRBORNE | Airborne at New Year | Timed completed flight in the air at 1 January 00:00 in the departure airport's zone | RARE | TV-363 | Celebrate somewhere unusual. |
| DAY_CAME_TWICE | The Day That Came Twice | Timed completed flight whose local arrival date is before its local departure date | RARE | TV-363 | Live one date twice. |
| LOST_DAY | The Lost Day | Timed completed flight under 24 h whose local arrival date is at least two days after departure | RARE | TV-363 | A date that never happened for you. |
| AIRPORT_ALPHABET | Airport Alphabet | Flown airports whose IATA codes start with all 26 letters | LEGENDARY | TV-363 | From A to Z. |
| THREE_CONTINENTS | Three Continents | Counted countries on 3 continents | COMMON | TV-380 | Further than one landmass. |
| SIX_CONTINENTS | All Inhabited Continents | Counted countries on AF, AS, EU, NA, SA and OC | EPIC | TV-380 | Six of seven. |
| SEVEN_CONTINENTS | Seven Continents | All six plus Antarctica (ATA) | MYTHIC | TV-380 | The whole set. |
| WORLD_IN_ONE_YEAR | A World in One Year | 4 continents within one known calendar year | EPIC | TV-380 | One busy year. |
| CONTINENTAL_BREAKFAST | Continental Breakfast | 2 continents on one known local date | UNCOMMON | TV-380 | Breakfast here, dinner there. |
| BACK_AGAIN | Back Again | Same country, city or attraction in two different known years | COMMON | TV-380 | Some places call you back. |
| TEN_YEARS_LATER | Ten Years Later | Same country in known years at least 10 apart | RARE | TV-380 | A long time between visits. |
| THREE_COUNTRIES_ONE_DAY | Three Countries in One Day | 3 counted countries on one known local date | RARE | TV-380 | A very full day. |
| CAPITAL_DOUBLE | Capital Double | 2 national capitals on one known local date | UNCOMMON | TV-380 | Two capitals, one day. |
| INSIDE_OUT | Inside Out | Lesotho, San Marino and Vatican City (countries inside one other country) | RARE | TV-380 | Countries inside countries. |
| DOUBLY_LOCKED | Doubly Locked | Liechtenstein and Uzbekistan (doubly landlocked) | EPIC | TV-380 | Far, far from the sea. |
| DEEP_DOWN | Deep Down | Confirmed visit to a place at or below −100 m | UNCOMMON | TV-380 | Go below the sea. |
| LOW_TO_HIGH | From Low to High | Deep Down plus presence at 4,000 m or more (airport elevation or observed elevation) | EPIC | TV-380 | The lowest and the highest. |
| ACROSS_LONGITUDES | Across All Longitudes | Presence points in all six 60° longitude bands | RARE | TV-381 | Every slice of the globe. |
| ANTIPODES | Opposite Ends of Earth | Two presence points within 500 km of each other's antipode | LEGENDARY | TV-381 | Dig straight through. |
| AROUND_THE_WORLD | Around the World | Completed flights within 365 days, starting and ending in one country, whose signed longitude deltas sum to ±360° | LEGENDARY | TV-381 | Keep going the same way. |

Removed candidates: A Hundred Discoveries is a vanity count; Four Corners and Both Sides of the Equator duplicate `polar_hemispheres`; Island Chapter duplicates `remote_islands`; Takeoff & Touchdown is true for every return trip; Lost Gateway is a name on the existing vaulted first tier.

## Collector intelligence (NH-07/10/11/12)

**Within Reach:** optional Watchlist for selected sets if supported by existing preferences; compute missing = approved members minus actual collected members. Exclude completed/empty/unavailable sets; rank exact N−1 sets first, then remaining count, editorial order and stable ID; suppress unstarted sets by default; link to missing members and evidence. No booking/risk advice. Empty/complete states clear. LW-14 groups one missing member across multiple sets.

**Signature Experiences:** explicitly confirmed curated optional subplaces/feats; main attraction can be collected without completing a feat. Reuse TV-238 where supported. No summit from a seen peak, no inferred activities. Candidate list for source/owner review:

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

**Atlas Series:** start with three reviewed sets of 5–12 existing IDs; source, stable membership version, localized names; no new entity type. Country Seals has 40 separate proposed definitions in its manifest.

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

**Unexplored World:** separate collected/total/missing for each eligible named domain, actual catalogue denominator and lens, inverse filters (not collected / near completion / rarity). Unknown/unavailable and historical items excluded according to existing rules. No global percentage or denominator mixing.

## Personal identity and memory

- **Lost to Time:** existing VAULTED commercial airports first (Kai Tak, Tempelhof). Later reviewed era annotations for Azure Window/Concorde etc. with PI-06 cutoff rules. No VAULTED enum expansion or impossible active completion denominator; museum visit is not a flown aircraft.
- **Time Machine:** known-year cumulative atlas scrubber/list, milestones, earliest known continental visit, earliest known currently Mythic find, busiest recorded year; undated layer separate. Compare same lens/rule version; no import-date chronology. Later 15/30s 9:16 video feasibility spike, static fallback, no mandatory audio; reuse existing KMP renderer/export.
- **Worldmark:** deterministic decorative vector from actual aggregate counts, stable order, palette and version; Atlas Rings, Compass Bloom, Passport Mosaic, Orbit Lines. No unique-ID claim, raw coordinates or fake score. Render one variant first, legend, share preview.
- **Record Book:** reuse personal records and evidence; ties/unknowns explicit. No physical extremes from catalogue points or airport transit; separate aviation records if supported.

| Record | Evidence guard |
|---|---|
| Farthest North / South | actual qualifying physical-presence coordinate with sufficient precision; not catalogue pin, overflight or airport transit |
| Longest Flight | estimated great-circle segment length, not measured route |
| Most Active Year | known-year confirmed activity count, named metric |
| First Recorded Country | ordered known dates; ambiguity/ties shown |
| Largest Collection (within a domain) | comparable eligible set counts within a named domain; no cross-domain rank |
| Most Revisited Place | supported confirmed distinct visit records, no duplicate imports |
| Rarest Find | approved rarity, ties disclosed |
| Biggest Collection Chapter | eligible set progress in a known time bucket, if historical state derivable |
| Highest / Lowest Physical Visit | reliable actual physical elevation; otherwise omit |
| Most Used Airport | qualifying flight endpoints, label departures/arrivals and count |

## Return and share

- **Field Notes:** on-demand month recap: actual travel dated to the selected month, separately labelled newly added historical memories, trips/highlights/rare finds/records; undated separate, quiet month neutral; no scheduler. Post-journey reveal uses NH-03.
- **On This Day:** exact known local day/month across years, leap-day/timezone semantics; no invented anniversary for month/year-only or undated facts; hide if none. No push by default.
- **Discovery Inbox:** prioritize existing Tier C proposals by clear evidence and actionable review; Confirm/Edit/Dismiss, dedup and suppression, no bulk blind confirmation. Memory Hunt and Almost World add context, not facts.
- **Collector Studio:** reuse static aggregate 4:5 / 9:16 / square exports, existing privacy preview, optional display name and localization. Two templates first; no public per-flight card. No new gallery/editor.

| Template | Big focal point | Small secondary line | Motif |
|---|---|---|---|
| Atlas Cover | 42 countries | selected lens | orbit rings |
| First Stamp | First collected place | aggregate-safe date precision only | stamp outline |
| Rare Find | Mythic | item name, approved tier | faceted seal |
| Secret Trophy | Four Corners | exact rule summary | compass |
| Final Piece | 6 / 7 | one missing | segmented strip |
| Lost to Time | Collected before closure | historical status | archive ticket |
| DNA | Island Hopper | evidence facets | stacked bars |
| Worldmark | personal ring | legend | vector rings |
| Record Book | longest recorded flight | estimated distance | arc |
| Time Machine | 2018 → 2026 | chapter count | timeline |
| Monthly Edition | month/year | confirmed highlights | magazine typography |
| World Reveal | +8 places | confirmed change | delta grid |

## Small moments (optional XS/S)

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

## Assets and data

- [EN/PL + seven-locale labels](NEXT_HORIZON_VOICE.md): authoritative proposed vocabulary; use specific feature spec for later additions.
- [Country group definitions](country-seals-proposal.json), [tile labels](NEXT_HORIZON_COUNTRY_SEALS_VOICE.md); [DNA rules](travel-dna-proposal.json), [DNA fixtures](travel-dna-fixtures.json), [Almost World fixtures](almost-world-fixtures.json). Proposal data only.
- SVG concept gallery (open only needed image): [01 Onboarding](next-horizon-art/01-first-magic.svg), [02 Collector](next-horizon-art/02-collector.svg), [03 Identity](next-horizon-art/03-identity.svg), [04 Return](next-horizon-art/04-return.svg), [05 Postcards](next-horizon-art/05-postcards.svg), [06 Little Wonders](next-horizon-art/06-little-wonders.svg), [07 Discovery Lab](next-horizon-art/07-discovery-lab.svg), [08 EN/PL](next-horizon-art/08-voice-en-pl.svg). Later feature specs link to their own sheets; written spec takes precedence over older illustrative copy.

## Execution coverage

Use [the canonical E9 tickets](../implementation/NEXT_BACKLOG.md#e9---next-horizon) for work, the [architecture contracts](../architecture/ROADMAP_ARCHITECTURE.md#5-next-horizon-implementation-contracts) for shared semantics and the [owner register](../architecture/OWNER_DECISIONS.md#next-horizon-approvals) for release gates. Proposal fixtures, art, timing examples and labels remain design inputs until validated by their ticket.

| Proposal | Disposition and boundary |
|---|---|
| NH-01, NH-02, NH-25 | Promoted to TV-326/328/329/331/332/355–357/370. Start with one real memory or a reviewed file. First Stamp is a verified first transition. |
| NH-03, NH-04 | TV-255 shipped CSV/ICS reveal. TV-371/325/330/331/372 repair landing classification, eligibility, score parity and attribution; TV-332/333 add scoped review/motion; TV-339 handles actual flight completion. No persistent award ledger. |
| NH-05, NH-06 | Cabinet/evaluator already shipped TV-240–242/290. TV-364 connects a remaining reviewed family. The approved 28-trophy [catalogue](#secret-trophies-approved-catalogue) ships in TV-363 (flights and milestones), TV-380 (continents, returns, big days, elevation) and TV-381 (longitudes, antipodes, around the world). |
| NH-07, NH-12 | Promoted TV-327/334–336/365. Use selected domain/edition, exact missing IDs. Optional watchlist deferred pending a demonstrated need for stored set preferences. |
| NH-08, NH-09 | Promoted TV-325/337–339/369. Single plan first, then selected union. Projected equipment, records, TP/rank deferred for insufficient stable inputs or scoring mandate. |
| NH-10 | TV-238 implemented manual feat confirmation, 34 published entries, parent-only credit and undo. Reuse matching criteria including Matterhorn, Badwater Basin, Grand Canyon and Fuji. Other candidate subplaces require approved canonical parent, criterion, rights and seven locales before adding rows through that loader. |
| NH-11 | TV-348 resolves all 40 candidate groups. TV-349 publishes every group resolved without exception and awards seal points by member-count tier (owner decision 2026-12-11). Other Atlas Series deferred for authoritative existing IDs and reviewed scope; start with three 5–12 member editions, reuse system-set sync. |
| NH-13, NH-14 | Existing airport/fleet statistics are the factual layer (a separate facet screen dropped as duplicate stats). Approved `dna-v1.0` (19 proposed + 22 new labels) ships in TV-360 (flight labels), TV-382 (places, stays, years) and TV-379 (classified places); labels without data stay hidden. Era comparison and named-DNA export deferred until a signed, version-comparable rubric exists. |
| NH-15, NH-16 | TV-220/222/223 shipped vaulted facts/code lineage. TV-347 adds qualified historical shelf. Non-airport PI-06 epochs deferred for curation. |
| NH-17, NH-18 | TV-278 shipped cumulative atlas; TV-350 adds paired eras. MotionScript v1 shipped in TV-502. Video is covered by the [Motion Engine roadmap](../architecture/MOTION_ENGINE.md) through TV-501/505/510/511/515. An era clip consumes verified comparable aggregates once those prerequisites ship. |
| NH-19, NH-24 | Static Studio, redaction, PNG/share and batch ZIP shipped TV-270/285. TV-351 adds the Worldmark (also on the Overview header) and Atlas Cover; TV-375 wraps any date range as a journey; TV-376 renders share links as a read-only card. Additional formats/templates deferred until a real layout/consumer needs them; public snapshots stay TV-271. |
| NH-20 | TV-243/280 shipped records from catalogue pins, flights and trips. TV-346 distinguishes catalogue extrema from actual physical records with evidence. Biggest historical collection chapter deferred without edition history. |
| NH-21, NH-22 | TV-344 On This Day (also fed to TV-374's daily Overview note). Field Notes dropped: the shipped Overview monthly chart covers month buckets. No scheduler or push. |
| NH-23 | TV-256/279 implemented prompt/GPX review, TV-289 covers the pending open-jaw action. TV-352/353 add context and opt-in recall. TV-264 shipped opt-in text staging and web dictation; TV-328 offers it in the chooser; TV-354 (owner-gated) adds booking identity affirmation. |

| Linked slices | Disposition |
|---|---|
| FS-01, FS-02, FS-03 | Existing TV-250–253/257/272/279 cover manual flight, adapters, separate archive and GPX. TV-326/328/329/356/357 add compact review, entry, file selection and grouped actual confirmation. One country via explicit opt-in; multi-country starter deferred until a transactional multi-visit command is justified. No unsupported byAir/TripIt/FlightMemory format promises. |
| FS-04, FS-05 | TV-362 deterministic airport paste. Free-form notes and booking paste shipped in TV-264. TV-297/298 own native dictation and provider options respectively. TV-378 stores the first name and TV-354 matches pasted bookings to it with the shipped parser. Country-list paste deferred until canonical disambiguation and multi-visit support. |
| FS-06, FS-07, FS-08, FS-10 | Deferred respectively for a licensed local BCBP decoder/ownership review, platform share/OCR permission and file limits, mailbox OAuth scope/retention approval, and an approved guest identity/erase/merge model. None gates existing imports. |
| FS-09 | Promoted TV-331/332/370, bounded scoped discoveries and one next action. |
| Cohesion (no proposal ID) | TV-373 opens every Logbook memory and the places in it; TV-374 one daily "From your atlas" note on Overview drawing on On This Day, Future Unlocks, Within Reach, Almost World, Lost to Time and memories; TV-376 renders share links as a card; TV-377 consistent empty/loading/error/offline states. |
| CS-A, CS-B, CS-C, CS-D | TV-348 source/identity validation; TV-327/335 membership; TV-349 edition/grid/detail; TV-331–333 shared actual reveal. Seal points per TV-349; Final Stamp per TV-363. Applies to every slug in the linked edition. |
| PI-01, PI-02, PI-03 | TV-367 shows what one road trip uniquely added; TV-361 lens comparison; TV-344 calendar/airport echoes. Verified airframe identity, latitude twins and mirror-earth predicates deferred for missing identity/physical evidence and thresholds. |
| PI-04, PI-05, PI-06 | Almost World below; quiz dropped (low value, no reliable loaded scope); TV-347 archived airports. Further quiz templates need comparable intervals. Non-airport historical events need reviewed cutoffs/rights. |
| PI-07, PI-08, PI-09, PI-10 | Private letters deferred pending note/snapshot lifecycle approval. TV-334 implements qualifying evidence receipts, trip-coverage optimisation dropped (only road-trip stops attribute to trips), TV-353 adds explicit memory browsing. |
| AW-01, AW-02, AW-03, AW-04, AW-10 | TV-340/341 share one contact read across shelf, legend, reasons and known-date detail. |
| AW-05, AW-06, AW-07, AW-08, AW-09, AW-11 | TV-342 annotates missing country members once TV-349 publishes country sets; TV-352 contextualizes existing prompts. Annotating a newly collected country's earlier airport contact deferred (no retained comparable before-side). |
| AW-12 | Deferred. Lawful associated actual flight tracks, coverage/quality and reviewed geometry are absent. Great-circle estimates cannot stand in for overflight evidence. |
| LW-01, LW-02, LW-03, LW-04, LW-05, LW-06 | TV-350 paired eras; TV-346 supports evidenced extrema only. Quadrant and longitude distributions deferred for verified location coverage. TV-207/278 cover rarity/era controls; new source map colors deferred until complete source mapping. TV-344 covers independent return episodes; cross-domain new/repeat ratios deferred for incomparable units. |
| LW-07, LW-08, LW-09, LW-10, LW-11, LW-12 | TV-358 direct neighbors and directed pairs (undirected browse deferred). TV-224/225 shipped known fleet types; parent-family albums and carrier epochs deferred until curated lineage/operating identity exists. TV-270 ships flight-length bands and Earth-distance equivalence; alternative bin edges deferred to keep one histogram. |
| LW-13, LW-14, LW-15, LW-16, LW-17, LW-18 | TV-336 entity memberships/sourced notes/album; TV-335 groups last pieces; two-set comparison dropped (entity card shows overlapping sets); set rarity distribution deferred (sight sets have no catalogued tiers). |
| LW-19, LW-20, LW-21, LW-22, LW-23, LW-24 | TV-350 known country firsts; additional domains deferred until event-bound evidence exists. TV-344 returns, TV-367 trip-unique contribution; month buckets are the shipped Overview chart. Existing visit notes stay with the visit (TV-214/216); a separate general trip journal deferred to avoid new private storage. |
| LW-25, LW-26, LW-27, LW-28, LW-29, LW-30 | TV-374 daily memory note and TV-373 Logbook links, TV-346/329 evidence/unknown and edit paths. Edition-change diff deferred without historical version/ID baseline. TV-332 one next action. TV-245 implemented fixed Overview visibility. |
| LW-31, LW-32, LW-33, LW-34, LW-35, LW-36 | TV-351 Atlas Cover and aggregate sentence. Rarity, firsts and album posters deferred until TV-350/336 supply complete, redacted inputs. Private per-flight ticket deferred for separate private redaction review; public per-flight sharing rejected under OD-07. |
