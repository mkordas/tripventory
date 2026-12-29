# Tripventory rating guide v0.4: intrinsic appeal and realistic experience

Status: **v0.4 is active.** It amends the v0.3 scoring contract of TV-902 (PR #344, `scoring-calibration-v03.md`). Use the [pinned anchors](rating-anchors-v04.tsv) for ongoing batches and corrections. The comparison examples below add no new anchors, approval step or prerequisite for dispatch.

TV-899 (the private 48-place calibration) is complete and is not repeated. This guide reuses the existing five-dimension architecture, so the schema does not change.

## What changes from v0.3

v0.3 kept every form of friction (ticket wait, access, visitor numbers) out of the score and let crowding touch only Vibe. The owner's 2026-12-19 brief asks for **intrinsic appeal separated from realistic experience**. A traveller needs to know both how extraordinary a place is and how a well-planned, realistically achievable visit goes.

v0.4 keeps the keys, weights, scale and storage. The criteria below apply to attractions. For airports use the [airport dimensions and walking boundary](#airports).

| Key (display) | Weight | v0.4 criterion | Intrinsic? |
|---|---:|---|---|
| `wow` (WOW) | 30 % | Visual and multisensory impact of the place at its signature moment. Not photo popularity. | Yes |
| `uniqueness` (Unique) | 25 % | Scarcity of genuinely comparable experiences worldwide | Yes |
| `significance` (Story) | 20 % | Natural, scientific, cultural or historical importance | Yes |
| `atmosphere` (Vibe) | 15 % | Emotional character **in typical visiting conditions**, including how the conditions in a realistic good visit change the feel | Realistic |
| `experience` (proposed display "Visit", was "Adventure") | 10 % | **What a well-planned, feasible visit actually delivers.** The four inputs are listed below. | Realistic |

The four inputs to `experience`:

1. **Delivery:** the signature experience actually included and normally available in a feasible visit. Count real constraints, not ordinary weather variability.
2. **Structural access:** real opening conditions, avoidable versus unavoidable queues, what the chosen ticket includes, and whether a guide helps or restricts the visit.
3. **On-site quality:** upkeep, usable paths, interpretation, freedom to explore and usable time at the highlight.
4. **Value:** price relative to the experience.

### No double counting

Each friction source lands in exactly one dimension:

- **Crowding that changes the feel** (noise, jostling, no quiet moment) goes to `atmosphere`.
- **Crowding that blocks access** (sell-outs, queues, caps) goes to `experience`.
- **Normal weather risk** is planning context, not a deduction. A recurring access constraint, such as boat landings routinely cancelled by the operator, affects `experience` only when it materially limits the feasible visit. Do not rely on rare weather, exclusive light or one-off events for WOW.
- Intrinsic dimensions are **never** reduced for friction.

### Calibrate the optimal, realistic visit

- Set an achievable baseline first: exact place, ordinary bookable entry, and a sensible time, open season or route that a typical traveller can actually choose. Do not average in a predictably bad arrival, rely on an exceptional empty slot, or assume VIP access, a rare event or a perfect day.
- Credit what makes the visit better: useful guidance or independent pacing, clean and well-kept facilities, quiet, room for personal space or reflection, and a price that buys substantial access. Note the opposite only when supported. Classify experienced noise, visible litter or lack of privacy in **Vibe**; classify unusable facilities, restricted pacing or inadequate interpretation in **Visit**. Do not deduct the same concrete problem twice.
- Consider the paid option that is genuinely worth choosing, not automatically the cheapest or the most expensive. Explain what the visitor receives at that price. An included guide may add interpretation and unlock access, or shorten time, inhibit photography or interfere with independent exploration. Say which is true, not just that a guide is mandatory.
- A short verified stop at the main sight matters more than a short tour elsewhere. Permanently, currently or routinely inaccessible highlights cannot raise any score. If a substantial accessible alternative exists, name and score that exact encounter; if no defensible visit remains, leave it unrated rather than awarding points for the inaccessible experience. Put dated access status separately in the explanation.

- Score the signature view or sensory encounter in its own right. Photographic potential means the real composition, scale and setting visible to the visitor, not social-media popularity, drone-only angles or an edited promotional image.
- A rewarding approach **inside the attraction's defined visitor experience** (a walk between viewpoints or a climb to a shrine) can contribute to WOW and Vibe through the views and emotional character. Do not reward danger, athletic difficulty or the journey to the region; do not deduct points simply because a visitor has to walk uphill.
- Assess delivery, access, on-site quality and value independently. Ordinary timed entry, a dress code or reasonable queuing does not on its own turn an excellent visit into a mediocre one. A severe restriction on the time spent at the actual highlight, a photography prohibition, a replica instead of the original, or a normally inaccessible interior can materially reduce what the visitor receives. Do not rate an inaccessible component as though it were part of the ordinary visit.
- The same queue cannot be a second atmosphere penalty unless separate evidence shows crowding changes the on-site atmosphere. Distinguish total tour length from time in front of the highlight; do not infer a stop duration from a route duration. Compare comparable limits on independent viewing and photography, not a blanket penalty for guides. Ordinary weather variability goes in planning information; an actually closed or routinely omitted highlight cannot be credited. A documented, recurring access limitation that materially changes the feasible visit can affect Visit.
- A UNESCO inscription is evidence of significance, not automatic evidence of WOW or global uniqueness. Compare the exact visitor experience against similar experiences (palace to palace, cave to cave, observation deck to observation deck); a broader property or dispersed group is not evidence for the entire experience of a single component.
- Use the existing same-subject anchors as numerical guardrails and cite comparable real places in the note when no close anchor exists. Do not compare an attraction with airport anchors, even as a proxy for an adventurous arrival. Maintain the existing anchors and formula in every batch; do not target a fixed distribution or promote every famous site.
- Explain material dimension changes with concrete observable facts and the comparison, not a generic crowd/heat/remote-location note. If a claim or visit scope cannot be substantiated, leave it out or use UNKNOWN for insufficient evidence.

### Coherent complexes and nested attractions

A named attraction can be a coherent complex, archaeological park, historic district, garden, or publicly accessible landscape, not only an individual building. Rate the exact named parent independently when a normal, bounded visitor itinerary delivers a coherent encounter. A parent and its separately rated components are distinct subjects, not aliases; never copy a component's vector to its parent or sum component scores. Describe the ordinary route and exclude optional or separately accessed experiences unless explicitly within the defined scope. Compare complexes with comparable complexes, districts with districts, and individual monuments with individual monuments.

Do not mark a coherent parent UNKNOWN merely because it contains several attractions or has a separately rated child. A geographically dispersed serial collection without a coherent visitor itinerary still requires separately identified components. Unverified access, actual closure, unresolved identity and insufficient evidence remain legitimate UNKNOWN reasons. Do not silently rename a broad catalogue identity to a narrower component.

### Editorial calibration for standout experiences

Write down the one scene, spatial encounter or sequence the visitor actually gets. Compare it with a strong same-type peer and with a more ordinary example. Then score the five dimensions separately, before looking at the weighted total. Their jobs differ:

- **WOW:** the direct visual, spatial, auditory or sensory impact. Reward scale, composition and a real vantage point; do not reward recognition, generic beauty, someone else’s access or an edited image.
- **Unique:** whether a comparably good substitute exists with the same combination of elements. A gorge-integrated sanctuary may beat a grander city church here without being more important.
- **Story:** what this site can substantiate historically, culturally, scientifically or naturally. A monument can change a city without being world-defining; a modest-looking site can tell a world-class story.
- **Vibe:** what it feels like to stay, not what the photograph looks like. Give credit for sustained reveals, sound, atmosphere or room for reflection where the visit actually provides them. Do not assume solitude, cleanliness or quiet from the subject category.
- **Visit:** what named, publicly available access delivers, how long the main moment lasts, whether interpretation or free pacing improves it, and value for what is included. This is not a second WOW score.

Use the same comparison both ways: a large photogenic dune can score above a celebrated building on WOW without catching it on Story, and an iconic tower does not automatically beat a cliffside sanctuary for Unique or Vibe. If the scene requires a private track, a rare event, dangerous access or an unavailable interior, take it out of the rated encounter. Prefer unchanged scores to small speculative changes. Numerical values are editorial judgments; operating and on-site claims require evidence.

### Global pinnacle, coherent scope, and structural constraints

1. **10/10 pinnacle & cross-category fairness:** `10.0` represents the absolute pinnacle worldwide across all experience categories (natural wonders, wildlife encounters, caves, peaks, monuments, museums, living sacred sites, and urban ensembles). Popularity, marketing hype, European familiarity, or UNESCO status never confer `WOW`, `Unique`, `Vibe`, or `Visit` credit.
2. **Coherent optimal-visit scope (no "free forecourt" loophole):** Score the attraction's defining, publicly bookable optimal visit (for example, Mont-Saint-Michel includes the ordinary self-guided Abbey visit alongside the approach, not just the free commercial lane). If an entry explicitly excludes a paid highlight (for example, Dubrovnik's ground-level old town without the paid wall walk), `WOW` and `Vibe` must reflect only what that ground circuit actually delivers.
3. **Inherent structural constraints vs avoidable timing mistakes:** Avoidable mistakes (arriving at midday in peak August without booking, or visiting during a predictable off-season closure) belong in **Place Experience Intelligence** planning guidance, not as double-counted score penalties. Conversely, constraints that bind *even an optimally planned visit* — persistent touting or commercial souvenir corridors (`atmosphere`), poor value of the actual chosen visit (never an unrelated destination fee) or mandatory group guides that restrict independent pacing (`experience`), strict interior photography or camera bans (`experience`), or exterior-only standard tickets (`experience`) — must be reflected once in their owning realistic dimension (`atmosphere` or `experience`), never masked by intrinsic awe (`wow`/`uniqueness`/`significance`). A verified avoidable crowd peak is a planning warning, not a deduction for an otherwise quiet optimal window. Seasonal or temporary architecture can have world-class WOW and Unique; permanence is not a criterion. Recalibrate upward or downward only against same-scope peers and verified material evidence. Do not prescribe a minimum Vibe for a high weighted total or infer on-site facts from popularity.

### Never scored

These stay out of every dimension, as in v0.3:

- the distance or effort to reach the region
- personal fitness, danger or thrill
- catalogue Rarity, TP, fame and visitor counts as proxies for quality. Unique measures the scarcity of comparable encounters worldwide.
- entrance fees, except as price relative to the experience inside `experience`

### Two read-time views, no new storage

The UI can derive two views at read time:

- **Intrinsic** = (30·wow + 25·uniqueness + 20·significance) / 75
- **Realistic** = (15·atmosphere + 10·experience) / 25

The weighted formula and scale stay the same. The anchor table displays exact weighted totals rounded half-up to two decimal places. A v0.3 rank is not directly comparable to a v0.4 rank until the affected places have been recalibrated under the same definitions. Rarity and WOW stay independent; this guide never changes rarity.

## Anti-inflation anchors

On the scale, 10 is the world benchmark for that dimension, and few places reach it. The v0.3 seed has a median total of 8.57 and a maximum of 9.84, and its `atmosphere` never falls below 7.1 (mean 8.88). That pattern shows realistic experience was under-weighted, not that every famous place feels magical in practice.

Before giving 9.5 or more in any dimension, name the comparable places and explain why this one stands alongside or exceeds them.

The [anchor set](rating-anchors-v04.tsv) fixes reference points, each with sources. Each row carries:

- all five values and the computed total
- the v0.3 values where a seed existed
- a note on what changed and why

| Anchor | Kind | v0.4 total | v0.3 total | ID | Teaches |
|---|---|---:|---:|---|---|
| Victoria Falls | attraction | 9.40 | 9.57 | `victoria-falls` | World-benchmark nature; select a feasible season and actually operating viewpoints |
| Sagrada Família | attraction | 9.32 | 9.55 | `sagrada-familia` | Managed timed entry still delivers; midday crowds lower Vibe |
| Acropolis | attraction | 9.22 | 9.54 | `acropolis` | Significance benchmark; caps and heat closures lower Visit |
| Matterhorn | attraction | 9.12 | 9.33 | `matterhorn` | Legacy numeric anchor; use visibility for planning, not as a penalty for new ratings |
| Škocjan Caves | attraction | 9.07 | 9.60 | `skocjan-caves` | Separate the chamber’s sensory impact from time, guiding and photography limits on the route |
| Upper Antelope Canyon | attraction | 8.22 | 9.33 | `upper-antelope-canyon` | Comparable slot canyons; assess guide, pace and canyon itself without relying on a beam |
| Jungfraujoch | attraction | 8.15 | 8.97 | `jungfraujoch` | Compare ticket value against what standard entry delivers; ordinary cloud is planning context |
| Dholavira | attraction | 7.84 | — | `dholavira` | High significance with modest visual impact. Remoteness is irrelevant |
| Trevi Fountain | attraction | 7.13 | — | `trevi-fountain` | A famous icon whose reality is crowded |
| Four Corners Monument | attraction | 4.30 | — | `four-corners` | Low anchor: a marker, not an experience |
| Singapore Changi | airport | 9.45 | — | `changi` | Discover benchmark for the landside Jewel and accessible terminal gardens |
| Lukla (Tenzing-Hillary) | airport | 9.23 | — | `lukla` | Mountain arrival, public runway views and immediate village access. Weather disruption limits Comfort |

Do not transfer a legacy anchor’s weather penalty into a new row. Numerical anchor migrations must update exact re-score rows together; until then the pinned reference values preserve cross-batch validation.

Reuse the official exact subject ID when it exists (for example, `candidate:sagrada-familia` is the reviewed seed key for the basilica, not the serial Gaudí property). Place keys for anchors without an existing published identity are provisional references (`candidate:`, `airport:`). TV-1030 and TV-1033 bind them to canonical IDs. The anchors are not imported as seeds.

### What each number means globally

Read the anchors **per dimension**. A 5 is a solid result, 8 is a strong endorsement, 9 is world-class, and 10 denotes the finest known examples anywhere. For Story, "pinnacle" means scope and significance, never approval of what happened. Judge the overall display only after scoring the dimensions; a world benchmark in one dimension does not have to rank first overall.

| Score | Meaning for the dimension being rated |
|---:|---|
| 10.0 | World pinnacle: one of Earth's strongest documented examples, not merely the best in this batch or a famous landmark. Ties at the pinnacle are valid. |
| 9.5 | Extraordinary even among world-class peers; difficult to surpass. |
| 9.0 | World-class on the evidence of the exact encounter or historical contribution. |
| 8.5 | Outstanding; memorable even after extensive international travel. |
| 8.0 | Clearly distinguished globally; a strong recommendation in this dimension. |
| 7.5 | Excellent; a strong highlight of its destination. |
| 7.0 | Very good, distinctive and rewarding. |
| 6.0 | Good and worthwhile, without exceptional strength. |
| 5.0 | Solid and reasonably rewarding, without special distinction. |
| 4.0 | Modest but with meaningful appeal. |
| 3.0 | Ordinary for this dimension; chiefly of local or specialist interest. |
| 2.0 | Weak; only a little compelling value in this dimension. |
| 1.0 | Minimal; nearly absent. |
| 0.0 | Confirmed absence, where the dimension can actually be absent. Unknown evidence, an unverified closure, and an unresolved identity are not zero. |

Use the scale continuously. Start with a defensible half-point band; refine only when evidence and the comparator justify it. The storage and weighted total still use existing rounding; a one-hundredth lead is not necessarily a meaningful quality difference. Do not assign new numbers to force a normal distribution or reserve a percentage for any band. A curated shortlist can naturally skew high. Below 4, document what little remains rather than using the basement as shorthand for a closure, unsafe travel, or a gap in research.

#### Outside benchmarks (editorial comparison, not seeded rows)

These examples are outside the attraction batches reviewed in #587–594. They explain dimension bands, not an all-dimension score sheet or a second published ranking. Where an example also exists in the catalogue, use its exact subject and cite the current matching entry; a legacy number is not a v0.4 score migration.

| Dimension | World-class / pinnacle reference | Strong or middle reference | Lower contrast |
|---|---|---|---|
| WOW | **Argentine Iguazú, Devil's Throat: 10 benchmark.** The public walkway reaches the edge of a concentrated wall of water; scale, noise and spray do not depend on a drone or promotional image. **Yosemite Tunnel View: 9.5+** from one public overlook with El Capitan, Bridalveil Fall and Half Dome in the same composition. [Argentina parks](https://www.argentina.gob.ar/parquesnacionales/nea/parque-nacional-iguazu/actividades), [NPS Yosemite](https://www.nps.gov/places/000/tunnel-view.htm) | **The Iron Bridge, outdoors: 6–7.** Its arch, gorge and water compose a rewarding scene; being the first cast-iron bridge makes it important, not automatically a visual 9. [English Heritage](https://www.english-heritage.org.uk/visit/places/iron-bridge/history/) | **Manneken Pis street fountain: 3–4.** A small figure in a street corner. Its local symbolism and fame cannot add physical spectacle. [Brussels museums](https://musea.brussels/mobile/index.php/en/17-manneken-pis-uk) |
| Unique | **Great Pyramid of Khufu: 10 benchmark.** The exact monumental stone pyramid and surviving internal arrangement have serious Egyptian peers, but their scale-and-survival combination remains a world reference. **Waitomo Glowworm Cave: 9–9.5**, a dark boat passage beneath bioluminescence; compare actual glowworm caves before invoking absolute singularity. [Egyptian Ministry of Tourism and Antiquities](https://egymonuments.gov.eg/archaeological-sites/giza-plateau/), [Waitomo operator](https://www.waitomo.com/glowworms-and-caves) | **Museum of Broken Relationships, Zagreb: 7–8.** Donated objects with personal accounts form an unusually consistent concept; the model has travelling exhibitions and is not physically unrepeatable. [Museum](https://brokenships.com/visit/museum-details/zagreb) | A reliable arcaded shopping passage can still be **4–6** here when the same spatial experience is readily available in many cities. Compare its substance, not the name of its tenant or neighbourhood. |
| Story | **Auschwitz I Memorial and Museum: 10 benchmark** for its role as preserved evidence and a site of memory within the wider historical record; do not score structures at Birkenau as if they were at Auschwitz I. **Iron Bridge: 9–9.5** for the material engineering precedent. [Memorial](https://www.auschwitz.org/en/visiting/plan-your-visit/), [English Heritage](https://www.english-heritage.org.uk/visit/places/iron-bridge/history/) | **Liberty Bell Center: 8–9** for the bell's change from a civic object into a durable symbol used by social movements. It is not a substitute for the wider Independence Hall story. [NPS](https://www.nps.gov/inde/learn/historyculture/stories-libertybell.htm) | **Manneken Pis street fountain: 5–6** for documented local folklore and changing costume traditions; differentiate the public replica from the original in the museum. [Brussels city museum](https://www.mannekenpis.brussels/en/the-ketje-in-all-his-guises) |
| Vibe | **Fushimi Inari, Senbon Torii: 9–9.5.** The repeated gates, ascending route and living shrine form an enveloping sequence. An ordinary well-timed visit need not include solitude on the most popular lower stretch. [Shrine](https://inari.jp/en/map/spot_07/) | **New York High Line: 7–8** for the repeated shift between planting, elevated tracks and surrounding streets on a normal public walk. Not every section has the same exposure or feel. [NYCEDC](https://edc.nyc/project/high-line) | **Manneken Pis street fountain: 4–5** as a small live street stop, not the atmosphere of the wider historic squares. [Visit Brussels](https://www.visit.brussels/en/visitors/venue-details.Manneken-Pis.250486.html) |
| Visit | **Argentine Iguazú public waterfall circuit: 9.5+** when the primary circuits are operating: ordinary access gives distinct upper, lower and Devil's Throat encounters at one's own pace. **Boulders, Foxy Beach boardwalk: about 8.5** for regular close observation of a living penguin colony without handling or relying on a separate boat trip. [Argentina parks](https://www.argentina.gob.ar/parquesnacionales/nea/parque-nacional-iguazu/actividades), [SANParks](https://www.sanparks.org/parks/table-mountain/what-to-do/attractions/boulders-penguin-colony) | **Waitomo Glowworm Cave: 7–8** for a guided boat encounter that genuinely delivers its highlight, with managed pacing and an explicit photo restriction. Neither fact changes Unique. [Operator FAQ](https://www.waitomo.com/discover/more/frequently-asked-questions) | **Manneken Pis street fountain: 5–6.** The no-ticket stop delivers the exact subject dependably, but there is little visitor offer beyond the encounter. Nearby museums are separate. [Visit Brussels](https://www.visit.brussels/en/visitors/venue-details.Manneken-Pis.250486.html) |

For a new score at 9.5+, name a world peer, not the best nearby analogue. At 10 document multiple credible peers, ordinary access if it affects the dimension, and the actual quality that makes this a benchmark. For a lower band choose a known ordinary or locally meaningful example, not a closed world-class site. Free entry is neither a Visit bonus by itself nor a penalty; a short visit can excel if it delivers a genuinely complete encounter. Apply a concrete limitation in Vibe **or** Visit according to what it does; the separate experience-modifiers lane owns structured operational metadata, not a second score adjustment. Travel effort, novelty from remoteness, and the reviewer's personal itinerary stay out of the formula.

## Airports

Airport v0.4 measures the **best routinely available passenger visit**. The airport profile uses these labels in the existing five storage slots. Attraction labels and scoring stay unchanged.

| Airport label | Stored key | Weight | What earns points |
|---|---|---:|---|
| WOW | `wow` | 30% | Direct impact of the approach, departure, setting, architecture and views a passenger can actually get |
| Unique | `uniqueness` | 25% | How few comparable passenger experiences exist worldwide |
| Discover | `significance` | 20% | What a passenger can actively see or do on site or within a 15-minute walk, including watching the next flights |
| Vibe | `atmosphere` | 15% | Sense of place, calm, character and immersion. A tiny remote terminal can excel |
| Comfort | `experience` | 10% | Actual ease of the journey, including queues, wayfinding, transfers, essential facilities and recovery from disruption |

History, traffic, network prestige and age earn no points. Keep historical facts as context. A HISTORY nomination remains eligible for screening, with the same passenger thresholds as all other reasons. A museum earns Discover for what visitors can experience there. Flight alternatives matter to Comfort only when they materially help a disrupted traveller. A small terminal that meets ordinary needs with little waiting can merit 7/10 even with few shops.

### Passenger access and the 15-minute walk

- Include the whole airport available to ordinary travellers, including normal ticketed airside areas, public landside attractions and regular internal airport transport. Identify the relevant terminal, itinerary and access conditions. Use a feasible visit with enough time for immigration and security. Do not combine mutually exclusive routes or assume airline status, staff access or a hotel stay.
- Beyond the airport, allow **at most 15 minutes on foot one way** at a normal pace from a public passenger terminal exit. Use the actual legal pedestrian route including crossings and stairs. A straight-line radius, a shuttle, a taxi or a boat cannot establish eligibility. Cite walk times or direct adjacency. Exclude an uncertain route until supported. Price, opening hours, season, daylight, tide and immigration requirements belong in planning notes. Identify ordinary paid access. Exclude closed or unconfirmed features.
- Count the safe public viewpoint above Saint Barth’s junction, the permitted Gibraltar runway crossing when signals allow, and the volcanic terrain visible immediately at Saba. Cove Bay is about five minutes from Saba's terminal and the Flat Point bluff is at the 15-minute limit. Exclude standing in a flight path, descending to the tide pools, the Everest trek from Lukla and the distant lake served by Juliaca.
- Score the scene in WOW and the opportunity to explore or watch a sequence in Discover. A spectacular approach alone does not guarantee a high Discover score. As a guide, 3 means little beyond the journey, 5 a worthwhile pause, 7 a distinctive stop, 9 a destination-worthy activity or sequence and 10 the global benchmark. Compare the visit with Changi and Lukla and name closer peers for exceptional scores. Avoid deducting limited amenities again in Vibe.

Airports rank only against airports (TV-1033), and they feed the Crown Jewels edition criteria ([travel intelligence](../../product/TRAVEL_INTELLIGENCE.md#crown-jewels)).

## Research rules for batches

These apply to TV-1030 onward:

- One cited source per changed value, from official sources first. The source supports the facts; the number is editorial.
- Record the same-subject anchor each changed row was compared with. For a distant anchor, explain the closer real-world comparator in the note; compare individual dimensions as well as the total.
- Unknown stays unknown: never extrapolate, and never fill a collection with provisional scores.
- Preserve established, reviewed intrinsic values unless a concrete comparison shows clear inflation or underestimation. First-pass candidate corrections are not established scores: reassess all dimensions against the anchors and explain material changes in either direction.
- The reviewer spot-checks five random rows per batch against the anchors and their sources, or all rows if fewer than five are available. For targeted corrections, review the changed claims directly.
- A row whose place is an anchor copies the anchor's values exactly. The validator enforces this.

### Working through an attraction batch

TV-1101 applies to each assigned attraction batch. Complete coverage means one decision per frozen manifest key. A gap for one place does not block work on the others.

1. Enumerate the assigned keys, resolve seed aliases and identify pinned anchors first. Work in small groups. Save reviewed rows incrementally in the assigned local TSV and compare saved keys with the manifest when resuming.
2. Use broad results and catalogue URLs as leads. For each unresolved place, target the exact site, local name, operator or park authority and ordinary visitor route. Open relevant records through the permitted tools within quota. Record which facts each checked source supports.
3. Score supported visits. If targeted checks still leave no defensible typical visit, use `UNKNOWN` with blank scores and total. Explain what you checked and the specific missing fact in English. For example, a park map may show the reserve boundary but no public route to the named waterfall. Never use this fallback to bypass anchor or alias rules.
4. Unattempted rows, quota exhaustion and loss of research access are unfinished work. Continue independent checks, preserve progress, list outstanding keys and the actual blocker, and keep the draft incomplete. Never commit a partial batch or invent source checks.
5. Reconcile status counts and keys against the manifest. Run `python3 docs/research/top-1000/validate_ratings.py --batch <batch>` and the ticket tests. Carry the complete batch through the usual push, independent sample and CI checks on the pushed revision.

#### Evidence and scoring checks for each group

- **Research the decision.** Open the primary visitor record for the exact route. For claims that could change the score, check a second independent authority where available. For example, pair the operator’s itinerary with the park authority’s access rules or a geological survey’s account of the formation. Search local names and local-language records within quota. A syndicated copy adds no corroboration. Record the fact, checked URL and date. Cite supporting URLs in `source` separated by `|`. If a single source covers the relevant facts, explain any remaining uncertainty without padding the citation list.
- **Test Visit at the entrance.** Imagine the visitor is already there. Remove any penalty for reaching the region, remoteness, altitude alone or fitness. A remote reserve can offer excellent viewing. A documented ten-minute viewing limit can constrain Visit. Assess the chosen ticket price against what it delivers. Count each verified effect once.
- **Test Story in context.** For a beach, investigate sediment origin, reef ecology or conservation significance. Little recorded human history alone cannot justify a low Story. Verify the importance of this exact site before giving credit for regional features.
- **Check the comparison in reverse.** Name a specific comparable place and describe both ordinary encounters. Replace “a dedicated museum” with a verified gallery route and explain which dimension differs. Keep valid anchor IDs in `compared_with`. Check that the scores agree with the prose.
- Before moving on, revisit single-source rows with unsupported claims, extreme scores and proposed UNKNOWNs. Correct the reasoning and affected dimensions, recompute totals and save progress. Keep unattempted checks outstanding when access or quota runs out.

### How to review an attraction or correct a batch

1. **Define the visit before reading the old total.** Identify the exact public route, ticket, best routinely available month or season and time of day where material. State what a traveller can actually see, how long they can stay at the highlight if known, and which separately booked experiences are excluded. Check the existing identity and any seed alias first. A view of a summit, a station visit and a summit ascent are different encounters.
2. **Compare like with like.** Use `compared_with` for one or more distinct same-subject IDs from the anchor table, separated by `|`. A numerical reference can be a poor physical match. In that case name a closer real peer in `note`, including the route on both sides and the dimension where they differ. Check the reverse comparison across batches. Would the order still make sense with the names, countries, visitor counts and designations hidden?
3. **Check the claim that could change the decision.** Prefer operator access rules, ticket inclusions and route maps for Visit. A heritage listing can establish Story. A ceremony notice alone cannot establish ordinary courtyard access. Verify the peer too when the distinction depends on its ticket or route. Separate dated first-hand observations from current operating facts. One source can support several claims. Put supporting HTTPS links in `source` separated by `|` for rated rows. If evidence conflicts, narrow the claim or use `UNKNOWN` for an ordinary unresolved row and name the missing fact. Keep confirmed aliases `SEEDED` and the canonical anchor rows `RATED`. Flag conflicting evidence for an anchor in the PR for coordinated review. Revisit temporary closures when access changes.
4. **Score each dimension before computing the total.** Compare against a stronger and an ordinary peer where available. Keep the existing vector when better evidence only clarifies the note. For changes, identify the observation behind each material shift. Never tune inputs to a suggested total, a desired ranking, a geographic quota or a threshold. Use the validator's half-up total and allow ties.
5. **Resolve disagreement with evidence.** For a disputed or extreme rating, have a reviewer assess the route and peers before seeing the proposed numbers where feasible. Recheck any dimension gap of at least 1.0 or total gap of at least 0.5 on the ten-point scale, plus the 9.5+ cases described above. Reconcile the underlying assumptions instead of averaging. Record the decisive comparison and unresolved evidence in the PR. These are review prompts, not automatic score changes.

#### Worked decisions for future batches

| Case | What to verify | Scoring consequence |
|---|---|---|
| Tiger’s Nest and Datong’s Hanging Temple | Compare the forest, gorge and steps with the ticketed cliffside route in Datong, including the halls. | A single distant lookout understates the alternative. Compare the sequence for Vibe and the availability of substitutes for Unique. |
| Burj Khalifa | Check the outdoor terrace included with levels 124–125 separately from level 148. | Count the available perspectives in Visit. Keep the tower’s exterior scale in WOW. |
| Sheikh Zayed Grand Mosque and Rain Room | Separate personal photo stops from commercial permits. Distinguish an optional tour duration from time allowed inside an installation. | Only a limit that applies to the actual visit constrains it. Apply a real time cap once. |
| Warner Bros. World | Compare Metropolis with Marvel Super Hero Island at the land level, then evaluate the whole park’s continuity between rides. | A land cannot stand in for the whole park. Keep film fame out of Story. |
| Hallstatt and Hallerbos | Compare the village walk with St Wolfgang’s Malersteig and the woodland with Badbury Clump respectively. | Explain the difference in the walk itself. The mine, a drone view or an empty forest cannot inflate the visit. |

For the underlying research see [batch 01](ratings/attractions-01.tsv), [batch 02](ratings/attractions-02.tsv) and the [route comparison review](https://github.com/mkordas/tripventory/pull/744). Verify current access before reusing a comparison. The examples describe reasoning, not target scores.

**Planning details stay separate.** Best windows, duration, weather reliability, price bands, crowd levels, guide requirements and photo rules can help a traveller plan. Keep them in the experience metadata where supported. A tag never subtracts points by itself. If a material effect persists on the chosen visit, explain the effect once in Vibe or Visit. Do not apply a second penalty at display or ranking time.

#### Optional comparison pool

Pick relevant examples as needed. Verify the exact named encounter and current access before use. These are search suggestions, not additional TSV IDs, assigned scores or a list to research in full. Compare memorials on their significance and the space for reflection, independently of entertainment value.

| Family | Reference candidates |
|---|---|
| Waterfalls and ice | Victoria Falls, Iguazú Falls, Niagara Falls, Perito Moreno Glacier, Jökulsárlón glacier lagoon |
| Mountains and viewpoints | Matterhorn (view, not summit), Jungfraujoch, Torres del Paine (Base Torres viewpoint), Grand Canyon (South Rim), Mount Fuji (standard Lake Kawaguchi view) |
| Caves and rock | Škocjan Caves, Upper Antelope Canyon, Sơn Đoòng, Waitomo Glowworm Caves, Zhangjiajie (Yuanjiajie sandstone pillars) |
| Deserts and geology | Salar de Uyuni, Sossusvlei (Deadvlei), Wadi Rum, Bromo (standard sunrise viewpoint), Yellowstone (Grand Prismatic Spring) |
| Marine and wildlife | Great Barrier Reef (standard reef excursion), Palau Jellyfish Lake, Galápagos (Tortuga Bay), Serengeti (standard game drive), Boulders Beach penguin colony |
| Landscapes and gardens | Banaue rice terraces (standard viewpoint), Ilulissat Icefjord (shore viewpoint), Plitvice Lakes, Keukenhof, Singapore Botanic Gardens |
| Monumental architecture | Sagrada Família, Taj Mahal, Sheikh Zayed Grand Mosque, Sydney Opera House, Burj Khalifa (public observation deck) |
| Archaeology | Acropolis, Dholavira, Petra (Treasury and standard approach), Machu Picchu (standard citadel circuit), Angkor Wat (main temple) |
| Heritage and significance | Auschwitz-Birkenau memorial, Hiroshima Peace Memorial, Robben Island, Independence Hall, Great Zimbabwe |
| Urban icons | Trevi Fountain, Eiffel Tower, Colosseum, Charles Bridge, Times Square |
| Castles and built heritage | Neuschwanstein, Himeji Castle, Dubrovnik city walls, Mont-Saint-Michel, Lalibela rock-hewn churches |
| Lower and ordinary contrasts | Four Corners Monument, Manneken Pis, Plymouth Rock, Blarney Stone, Hollywood Walk of Fame |

#### Cross-batch check before publication

Alongside the existing batch sample, inspect close peers split across files, changed scope and status, top-ranked and unusually low entries, ties and large reversals. Include different regions and attraction types to expose blind spots without imposing quotas. Check that the same restriction has comparable effects on equivalent visits and that parent routes do not inherit separately ticketed highlights. Recheck the affected rows after corrections. Record which rows were sampled and why, with the evidence actually checked. A successful validator run establishes structural consistency, not factual accuracy or editorial agreement.

#### Optional user-facing judgements (EN/PL)

Keep research `note` text separate from user-facing copy. Optional companion files `ratings/judgements-en.tsv` and `ratings/judgements-pl.tsv` (`place_key`, `judgement`) hold concise, publishable judgements (at most 1,200 characters per row, aligned with `public-rationale-i18n` in PR #745).

- Research batches can omit both files. Publishing seeds requires one English judgement per RATED seed. The generator never publishes research notes. Polish remains optional. Existing rating batch TSV schemas do not change.
- Keys must exist in `manifest.tsv` and stay unique per file; `judgements-pl.tsv` keys must be a subset of `judgements-en.tsv`.
- Never put URLs, raw score vectors, `v0.3 seed` deltas or recalibration history in judgement text. Write idiomatic, gender-neutral Polish.
- When PR #745's offline translation pipeline is enabled for score explanations, EN and PL serve as editorial sources while the remaining five locales can be generated through the persistent cache.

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

- `ratings/manifest.tsv` (`batch`, `place_key`) freezes which batch owns each place. It was generated once by `generate_rating_manifest.py --seeds <TV-902 seed file>` from PR #344's head. Later shortlist additions go into a new delta batch and never reshuffle frozen batches. The only key change since the freeze is TV-1270: `candidate:le-morne-brabant` became `candidate:unesco-1259` in place in `attractions-23`, because the owner kept the UNESCO identity. Do not regenerate the file. If PR #344 changes its seed list before merging, TV-1030 to TV-1032 correct their own `reseed-*` rows.
- A shortlist place that is one of the seeds under another key (`sight:`, `unesco:` or `curated:`) is marked `SEEDED` in its attraction batch, with its `seed:<seed key>` named in the note. Where the reviewed seed catalogue is present, the validator enforces explicit preview ID overrides, canonical curated slugs, exact same candidate keys and exact UNESCO-ID shortlist keys. These are reviewed identity matches, not fuzzy matches; other aliases still need scope review.
- Each batch writes one file, `ratings/<batch>.tsv`, with this exact header:
  `place_key	subject	rubric	status	wow	uniqueness	significance	atmosphere	experience	total	compared_with	source	note`
  - `rubric` is `v0.4`.
  - `status` is one of:
    - `RATED`: all five values and the half-up total are filled.
    - `SEEDED`: the place is one of the 321 seeds. The note names exactly one existing manifest reseed key and the scores stay empty, so no place is rated twice.
    - `UNKNOWN`: the evidence is insufficient. The note gives the reason and the scores stay empty.
  - For `RATED`, `compared_with` names distinct anchors of the same subject. Use the `note` for closer peers outside the anchor set.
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
- **No new versioning machinery.** There is no version column, no staging table and no feature flag. Keep review evidence in the PR and revision history in Git. Date time-sensitive access claims in the note.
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
