# Little Wonders (LW-01–36)

Small independent UI slices; reuse projections/components and shared contract in [Next Horizon](NEXT_HORIZON.md). [Mockups](next-horizon-art/06-little-wonders.svg). All examples illustrative; labels in [Voice](NEXT_HORIZON_VOICE.md).

| ID | Feature | MVP and eligibility |
|---|---|---|
| LW-01 | Then & Now | Two cumulative known-year footprint snapshots; same lens/rule version; undated excluded and labelled. |
| LW-02 | North to South | Northern/southern extremes and optional equator-nearest actual qualifying physical locations; no catalogue pins or overflight. |
| LW-03 | World in Quadrants | Distinct physical visit locations NW/NE/SW/SE; boundary points separate. Distribution, not trophy. |
| LW-04 | Longitude Rings | Six fixed 60° bands, deterministic ±180° wrap, largest empty band; no claim of continuous travel. |
| LW-05 | Atlas Kaleidoscope | Existing map color/filter by approved rarity, domain, first known year or source, legend and unknown state; counts unchanged. |
| LW-06 | New & Familiar | Distinct collected entities vs additional confirmed repeat episodes; dedup, no composite score. |
| LW-07 | Flight Constellation | Selected airport's five most frequent actual direct neighbors, inbound/outbound counts, +N; schematic, not route network/tracks or home inference. |
| LW-08 | Route Collection | Distinct completed directed canonical airport pairs + frequency; optional undirected toggle, historical code lineage, filtered flights. |
| LW-09 | Aircraft Family Album | Known canonical family/type/variant counts, explicit unknown; approved parent mapping only. |
| LW-10 | Airline Time Capsule | First/latest known recorded dates and count per canonical carrier; operating vs marketing distinct; retired status only sourced. |
| LW-11 | Flight Spectrum | Estimated great-circle km histogram 0–499, 500–1499, 1500–3999, 4000–7999, 8000+; unknown separate; not commercial classes or flown tracks. |
| LW-12 | Around Earth, in Distance | Sum known estimated segment km / ~40,075 km (verify equatorial circumference reference); distance equivalent, not actual circumnavigation. |
| LW-13 | Many Worlds, One Place | All reviewed set memberships and actual progress on an entity card; one entity TP. |
| LW-14 | The Missing Link | In bounded N−1 sets group missing canonical member by number of sets it could complete; hypothetical, not travel recommendation. |
| LW-15 | Rarity Spectrum | Six approved rarity tier counts plus unclassified, selected domain/set; no ordinal mean. |
| LW-16 | Curator’s Note | Existing sourced localized membership rationale; omit if missing. |
| LW-17 | Stamp Album | Compact filled/outline stamps, exact k/N, first 12 plus remaining count/list and evidence links. |
| LW-18 | Collection Compare | Two selected sets' intersection/exclusive members and actual collected status, bounded queries. |
| LW-19 | The Book of Firsts | Earliest known qualified events by domain/date precision, tied/undated separate; not first-ever claim. |
| LW-20 | Trip Compare | Two own trips, explicit associated confirmed facts only; shared/unique counts per domain; no winner. |
| LW-21 | Return Ticket | Distinct eligible repeats, earliest/latest recorded dates; exact duration only with exact precision; calendar years labelled. |
| LW-22 | Month Mosaic | 12 monthly buckets of confirmed dated activities; unknown/year-only separate; zero means no dated records, not stayed home. |
| LW-23 | Trip in Three Cards | First known event, up to three highlights, last known event; explicit trip associations, no inferred duration. |
| LW-24 | My Memory Note | Existing private notes field; note is not a travel fact; excluded from sharing by default. |
| LW-25 | Surprise Me | User-triggered eligible memory picker, bounded stable session sequence, avoid repeats; no loot/push. |
| LW-26 | Did You Know? | One deterministic aggregate template with enough evidence; hide unsupported; no AI or scheduler. |
| LW-27 | What We Know | Known/unknown optional fields and date precision, edit link; no completion score. |
| LW-28 | New Eyes on Your Atlas | Versioned approved membership diff for existing user facts; catalogue recognition, not new travel; omit delta if no baseline. |
| LW-29 | Next Step | One dismissible action: review, import, near-complete set or memory; no pressure or notification. |
| LW-30 | My Atlas Desk | Existing visibility preferences, fixed card order, keep capture visible; no dashboard builder. |
| LW-31 | Atlas Cover | Studio title card, optional name, three safe aggregates with lens and unknown exclusions. |
| LW-32 | Rarity Portrait | LW-15 distribution as static share strip, named domain and unknown bucket. |
| LW-33 | Memory Ticket | Private non-functional flight memory card; no usable barcode, PNR or official branding; no public per-flight snapshot. |
| LW-34 | The Book of Firsts export | LW-19 up to four known domains, 2×2 template, date precision and redaction. |
| LW-35 | My World in One Line | Copy localized aggregate bio with explicit lens; no ranking. |
| LW-36 | Collector’s Edition | LW-17 poster, up to 12 set members + accurate total, outline missing, approved aggregate export. |

Priority: LW-14, 13, 07, 25, 35 first; remaining on demand. Most XS/S; LW-18/28 S/M if versioned membership/query support. Test each predicate with empty/unknown/duplicate/corrected data, actual links and accessible fallback. No separate cache per card.
