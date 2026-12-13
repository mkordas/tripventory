# Six-tier execution migration (quality-first review)

Low = Haiku Medium; Med = Sonnet Medium; High = Sol/Neon Medium; High+ = Sol/Neon High/XHigh where available; Expert = Carbon/Astra Low; Ultra = Carbon/Astra High/XHigh where available. Expert is a frontier-model execution tier, not a larger reasoning budget. Prefer the cheaper adequate model, not Astra by default. Aliases `ultra-`, `-ultra`, `minus-ultra`, `ultra-low` remain accepted for compatibility only.

Earlier structural review passes: (1) compare all 355 IDs, statuses, hard/release edges, lanes, priority and titles against the base; verify completed/status-file records and active PRs; (2) reevaluate bundle cohesion and model economics, splitting different approval phases, unrelated UI, separate platforms and release qualifications. No acceptance criterion is replaced. A bundle permits session reuse when a sibling is independently ready; it is not a single PR or a guaranteed number of sessions. Do not retain context across an owner approval or external qualification wait just to finish a bundle. Existing PRs and completed work are untouched. TV-540 alone is explicitly reopened to finish its documented missing qualification, with evidence retained.

## Quality-first classification

**Quality First, Cost Second.** Classify by the hardest of creative/product judgment, domain correctness (including privacy, provenance and adversarial cases), and implementation/integration complexity. LOW requires all three to be low, a proven example, deterministic acceptance, and no new semantic or visual design decisions. MED covers bounded ordinary implementation. HIGH covers original visual work or meaningful correctness. HIGH+ covers demanding creativity, algorithms or integration. EXPERT is frontier-model Low effort for large but well-specified execution; use HIGH+/ULTRA instead if deep reasoning is still necessary. ULTRA covers exceptional design/architecture or critical cross-boundary correctness. No quotas, no automatic demotion due to size or batching. Mechanical substeps may use Haiku only inside the approved scope, with the assigned model retaining end-to-end review and acceptance; do not invent sub-tickets solely to hit a target. If a model cannot meet the quality bar, stop and explicitly escalate; never silently change scope or tier.

Visual/creative work must be inspected at actual target sizes, in representative states, against the reference and for distinctiveness; screenshots/contact sheets and substantive review, not only passing tests. Domain-sensitive work needs independent derivation or counterexample/adversarial tests for invariants, uncertainty, failure, retry and privacy. Verify only evidence actually observed. A passing build is necessary but not sufficient. If independent review, required devices, references or approvals are unavailable, disclose the gap and do not claim qualification.

This pass classifies all 195 remaining planned tickets (including resumed TV-540), retains 134 implemented, six active claims, 18 externally gated and two postponed. Model names are owner-selected routing labels, not benchmark claims. A tier is a minimum recommended capability profile, not a guarantee of success.

## Reviewed bundles

| Bundle | Tier | Members | Transitive external hard gates (snapshot) | Reason |
|---|---|---|---|---|
| import-confirm | Ultra | TV-331, TV-356 | None identified | Atomic attribution and actual-flown confirmation are core fact mutations; independently review idempotency, overlaps, privacy and rollback. |
| import-reveal | High+ | TV-332, TV-357 | None identified | First Stamp and confirm-all interaction must be delightful, accessible and consistent with actual evidence. |
| motion-project-editor | Ultra | TV-513, TV-517 | None identified | Authorized immutable revisions and owner-only editor share privacy, identity, authorization and deletion invariants. |
| desktop-encoder | Ultra | TV-514, TV-540 | None identified | Resume isolated 4K60 qualification before using adapter; high-risk process contract. |
| motion-export-controls | High+ | TV-515, TV-549 | None identified | Exact authorized revision, controls and artifact lifecycle. |
| motion-external-authoring | Ultra | TV-520, TV-523, TV-530 | None identified | Bounded owner-only authoring API and MCP; activation separately gated. |
| motion-vector-authoring | High+ | TV-528, TV-529 | None identified | Reusable visual language and script import/preview require creative composition, validation and deterministic frame parity. |
| motion-doctor | High+ | TV-532, TV-533 | None identified | Preflight and report integration. |
| flight-scenarios | High+ | TV-337, TV-338, TV-388, TV-398 | None identified | Read-only flight scenario API, brief UI and conditional curiosities. |
| airport-contact | High | TV-341, TV-342 | None identified | Airport-only evidence UI. |
| airport-detail | High | TV-347, TV-358 | None identified | Existing airport details, historic identity and frequent connections. |
| country-seals | High+ | TV-349, TV-405 | None identified | Approved seal scoring and attribution. |
| curiosities | High+ | TV-363, TV-380, TV-381 | None identified | Originality and mathematically correct feats are equally important; independently challenge geodesy, chronology, duplicates, unknowns and whether each insight is genuinely surprising. |
| travel-dna | High+ | TV-360, TV-382, TV-379 | None identified | Shared traveller-trait engine and cabinet. |

| footprint-comparisons | High+ | TV-350, TV-367 | None identified | Bounded footprint read model and comparison semantics. |
| regional-catalogue | High+ | TV-600, TV-603 | None identified | Sourced regional catalogue curation, stage only. |
| regional-pilot | High+ | TV-601, TV-602 | None identified | Evidence projection and publication UI. |
| screen-state-migration | Low | TV-402, TV-404 | None identified | Mechanical migration to the implemented TV-391 primitives and TV-400/401/403 examples; preserve passenger, privacy, award and import logic. Escalate before changing a contract. |
| motion-browser | High+ | TV-543, TV-546 | TV-547 | Optional WebCodecs proof and adapter; no capability assumed. |
| collection-proposals | High+ | TV-605, TV-606, TV-607 | None identified | Catalogue proposal template, no owner approvals included. |
| collection-publication | High+ | TV-611, TV-612, TV-613 | TV-608, TV-609, TV-610 | Shared trophy integration only after each distinct approval. |
| gmail-sync | Ultra | TV-703, TV-704 | None identified | OAuth/sync/dedup contract and UI; disabled flag. |
| boarding-pass-contract | High+ | TV-708, TV-709, TV-710 | None identified | Bounded parser contracts, fake capture and confirmation UI. |

| gmail-expansion | Ultra | TV-721, TV-722 | None identified | Sensitive mailbox discovery limits and attachment handling. |
| boarding-pass-rights | High | TV-725, TV-726, TV-727, TV-728 | None identified | Exact SDK artifacts separately reviewed using shared dossier. |
| android-boarding-recognition | High+ | TV-730, TV-731 | TV-724 | Common Android capture; distinct rights. |
| ios-boarding-recognition | High+ | TV-732, TV-733 | TV-724 | Common iOS capture; distinct rights. |
| explore-map-core | Expert | TV-801, TV-804, TV-808 | None identified | Map/index contract and synchronized shell. |
| explore-map-controls | High+ | TV-809, TV-810, TV-811 | None identified | Interactive Explore map/list and entity workflow. |
| explore-osm-style | High+ | TV-802, TV-803 | None identified | Qualified map stack and quiet style. |
| art-pilot | High+ | TV-870, TV-869 | None identified | Validator plus pilot contact sheets before owner approval. |
| art-consumers | High+ | TV-818, TV-881, TV-828 | None identified | Miniatures, ink-in moment and album are signature UI; assess legibility and coherence at actual sizes, accessibility and performance. |
| gps-core | Ultra | TV-819, TV-820, TV-821 | None identified | Profiles, detector and consent receipts share safety invariants. |
| gps-android-controls | Ultra | TV-822, TV-824 | None identified | Android engine and consent/undo controls. |
| around-me | High+ | TV-827, TV-830, TV-832, TV-891 | None identified | Nearby/impact index; conditional semantics. |
| explore-posters | High+ | TV-835, TV-892 | None identified | Flagship visual compositions, narrative, large-set pagination and true redaction; evaluate actual exports. |

| gps-followups | High+ | TV-884, TV-883 | None identified | Consent separation, expiry, quiet hours, privacy and deletion provenance need adversarial review; escalate if any core rule changes. |
| art-non-unesco-1 | High | TV-837, TV-838 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-non-unesco-2 | High | TV-839, TV-840 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-non-unesco-3 | High | TV-841, TV-842 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-non-unesco-4 | High | TV-843, TV-844 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-1 | High | TV-845, TV-846 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-2 | High | TV-847, TV-848 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-3 | High | TV-849, TV-850 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-4 | High | TV-851, TV-852 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-5 | High | TV-853, TV-854 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-6 | High | TV-855, TV-856 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-7 | High | TV-857, TV-858 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-8 | High | TV-859, TV-860 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-9 | High | TV-861, TV-862 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-natural-1 | High | TV-863, TV-864 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-natural-2 | High | TV-865, TV-866 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-natural-3 | High | TV-867, TV-868 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-10 | High | TV-872, TV-873 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-11 | High | TV-874, TV-875 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-12 | High | TV-876, TV-877 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |
| art-unesco-cultural-13 | High | TV-878, TV-879 | TV-871 | Creative per-place illustration after golden approval. Identify from reliable reference, make silhouette distinctive at GLYPH/ICON/PLATE, review look-alikes and contact sheet. Haiku only for mechanical non-semantic validation/fixes. |

## Independent execution decisions

- TV-882 (High+): Animate the miniatures in motion scenes. Keep assigned capability and separate scope; former sibling is now a bounded cheaper execution ticket.
- TV-712 (Ultra): Implement private notes and future-self capsules lifecycle. Keep assigned capability and separate scope; former sibling is now a bounded cheaper execution ticket.
- TV-387 (Expert): Redraw your Mappa Mundi for any year and share it. Keep assigned capability and separate scope; former sibling is now a bounded cheaper execution ticket.
- TV-374 (High+): Leave one margin note on Overview each day. Keep assigned capability and separate scope; former sibling is now a bounded cheaper execution ticket.
- TV-893 (High): Add reusable animated discovery compositions to Motion Studio. Compose already implemented scenes/presets via existing registry; retain visual quality, deterministic frames, redaction and reduced motion. No new scene engine.
- TV-713 (High+): Add private memory and capsule controls. Private memory UI over implemented lifecycle and ownership API; retain archive/delete/account switching and date precision; escalate for lifecycle/security design changes.
- TV-705 (High+): Review synchronized bookings and account connection controls. Consent/review UI over previously implemented secure OAuth/sync APIs; retain privacy review, disabled production and disconnect/delete tests; escalate if backend authorization or data handling changes.
- TV-604 (High): Publish reviewed regional editions after pilot verification. Publish previously reviewed editions after pilot, with exact denominator, rights, authorization and regression evidence; no new geography or scoring.
- TV-406 (Med): Complete the daily Margin Note provider collection. Three adapters to the already implemented selector/provider pattern; retain privacy, bounded queries and ordering; escalate if selector contract must change.
- TV-399 (High): Connect Mappa Mundi to reveal, journeys and Almanac. Reuse existing Mappa Mundi layouts/renderer and already implemented reveal/Almanac; maintain beautiful motion, actual evidence, cap and preview/export parity.
- TV-370 (Ultra): Show the first confirmed stamp after a single manual memory. Manual fact creation crosses visit/flight writes and reveal; independently verify first-time attribution, ownership and timeline rules.
- TV-355 (Med): Exercise first-session discovery and accessible recovery. Deterministic E2E coverage of already implemented first-session behavior using existing support, including accessibility/negative paths; no product redesign or invented observations.
- TV-354 (Ultra): Match pasted bookings to your first name before confirming. Passenger identity, name privacy and server-side confirmation gate require deep negative-case review.
- TV-508 (High): Render flags and public visual comparisons. Flag scenes follow a pinned contract but visual hierarchy, comparison honesty and typography still matter.
- TV-511 (High+): Preview animated Wrapped in the existing Studio. Core Wrapped preview interaction and storytelling, performance and reduced motion need creative design and careful integration.
- TV-518 (Ultra): Qualify local desktop 4K/60 motion export for first release. Actual desktop 4K/60 measurements and release gates; no simulated qualification.
- TV-519 (High+): Offer Trip Recap and achievement share videos. Trip Recap is a flagship storytelling feature, not a mechanical template.
- TV-521 (High+): Add manual owner storyboard revision controls. Owner storyboard controls require intentional editing UX and immutable-revision correctness, after the permission contract is implemented.
- TV-522 (High): Add silent captions cover and share packaging. Caption timing and share packaging have a pinned contract but legibility, locale and silence must be verified.
- TV-524 (High): Release contextual motion and external creation capabilities. Release integration after actual qualification; preserve exact flags, redaction, rollback and independent MCP gate, no new renderer or protocol.
- TV-531 (Ultra): Qualify owner prompt-to-vector-to-local-video creator workflow. Actual creator workflow qualification, immutable revision, redaction and local export; no fake SLA.
- TV-373 (Med): Open every Logbook memory and the places inside it. Existing routing and state restoration: MED with regression for missing/foreign IDs and accessibility.
- TV-376 (High+): Open a shared link as a beautiful read-only card. Public read-only card must be beautiful and fail closed across account, revocation and expiry.
- TV-333 (High+): Animate one foreground collector moment. Foreground animation is a signature moment; review composition, reduced motion, accessibility and frame-time budget.
- TV-334 (High): Explain a collected member from its source in Explore. Owner-scoped bounded evidence, no N+1, alternate evidence and deletion correctness.
- TV-339 (High+): Reveal the actual result of explicitly completing a saved flight. Actual flight transition and reveal require exact attribution, versioning, retry and diversion regressions.
- TV-346 (High+): Make the Record Book distinguish site metadata from personal records. Distinguish observed altitude from catalogue facts, unknown values and tied records; no invented personal achievement.
- TV-352 (Med): Review existing discovery prompts in their travel context. Existing prompt producers and actions are fixed; MED with dismissal and no-write-on-render regression.
- TV-361 (Med): Count your countries by another list. Read-only comparison reuses authoritative flags; MED with replacement and incomplete-cache fixtures.
- TV-362 (Med): Stage a pasted airport route without AI. Bounded IATA grammar uses existing server preview; MED with invalid input, no fabricated dates and retry fixtures.
- TV-364 (High+): Connect existing UNESCO trophies to actual World Heritage membership. Real UNESCO membership affects trophy correctness; verify serial properties, unavailable states and undo.
- TV-377 (Med): Make every destination's empty, loading, error and offline states consistent. Cross-destination integration and accessibility gate, separate from mechanical migration; no false zero or hidden errors.
- TV-386 (High+): Draw your Mappa Mundi: the world resized by your travels. Signature map metaphor needs creative cartography and correct projection/geometry for sparse and extreme inputs.
- TV-384 (High+): Add Marginalia about places, people and the centre of your world. Geographic mean, population denominators and evidence-backed surprising facts require numeric edge-case review.
- TV-385 (High): Show Marginalia beside your records and share any of them. Rendering and sharing Marginalia needs excellent visual hierarchy, truthful evidence and redaction, not just wiring.
- TV-389 (High+): Turn Wrapped into Almanac, Chapter and Chronicle with their own titles. Almanac, Chapter and Chronicle titles and narrative are central to perceived product quality; verify evidence and period semantics.
- TV-369 (High+): Preview a small selection of compatible planned flights together. Combined conditional scenario must remain read-only, compatible, bounded and honest about uncertainty.
- TV-392 (High): Define confirmed-change DTO and pure discovery diff. Pinned pure DTO/diff contract over already-resolved inputs; retain idempotency, unknown attribution, cap and serialization counterexamples; no transaction or rule design.
- TV-397 (Low): Offer a journey Wrapped after an actual flight reveal. Only wire existing actual-flight Wrapped action; no new scoring, dates or navigation contract.
- TV-541 (High): Qualify initial mobile vector playback independently of video export. Device vector playback needs cross-platform evidence, accessibility and lifecycle; HIGH, no untested claims.
- TV-410 (Ultra): Calibrate the chosen twenty-stage Atlas Odyssey on real TP data. Calibrate all 19 promotion gaps using reproducible feasible histories, uncertainty and real catalogue evidence; no invented attainable rank.
- TV-409 (High): Enable approved Explorer Rank progression. Implement only approved calibrated threshold table and existing TP read contract; independently verify boundaries/revocation, no scoring redesign.
- TV-701 (Med): Review and confirm bulk country memories in onboarding. Existing onboarding flow, ambiguity and explicit confirmation; MED, no automatic or invented visits.
- TV-714 (Ultra): Prepare cost-free GCP deployment infrastructure. Infrastructure, secrets, cost and deployment security demand deep reasoning and actual dry-run evidence.
- TV-717 (Ultra): Implement allowlisted anonymous aggregate funnel metrics. Anonymous telemetry privacy, low-count protections, retention and default-off require deep correctness.
- TV-729 (Ultra): Implement approved production BCBP decoder. Production BCBP parsing has sensitive passenger data, truncation, year ambiguity and adversarial inputs; verify rights and no raw retention.
- TV-550 (Ultra): Qualify and implement Android local Wrapped encoder. Android native 4K encoder, lifecycle, rights and performance; physical qualification required.
- TV-551 (Ultra): Qualify and implement iOS local Wrapped encoder. iOS native 4K encoder, lifecycle, rights and performance; physical qualification required.
- TV-552 (High+): Add mobile Wrapped save and share controls for Instagram. Mobile save/share experience needs excellent capability-aware UX, cancellation, privacy and lifecycle handling.
- TV-553 (High): Release qualified Android personal Wrapped video sharing. Actual Android release qualification and rollback; model cannot substitute for measured evidence.
- TV-554 (High): Release qualified iOS personal Wrapped video sharing. Actual iOS release qualification and rollback; model cannot substitute for measured evidence.
- TV-800 (High+): Qualify the OSM basemap stack and tile source. Cross-platform measured map-stack choice; no model can substitute for device evidence.
- TV-888 (High): Record qualified zero-cost OSM stack and provider evidence. Record exact approved zero-cost stack and terms based on real qualification; unresolved rights/fees go to owner.
- TV-890 (Ultra): Draw the golden set and freeze the style guide. Golden 24 define the entire illustration system; require distinct silhouette, reference fidelity, three LODs, cross-style coherence and a reproducible style guide.
- TV-817 (High+): Audit the finished art and gate release on full coverage. Full-catalogue art audit must catch mistaken identities, duplicates and placeholders visually as well as structurally.
- TV-823 (Ultra): Add iOS Travel Mode with region monitoring. iOS background consent, geofence limits, revocation and receipts are correctness-critical.
- TV-825 (Ultra): Qualify automatic visits in the field on Android and iOS. Field calibration with held-out evidence and false-auto prevention; keep owner gate.
- TV-826 (High+): Open the Dream Map of everything you want. Dream Map is a signature aspirational UI; preserve private state and honest duration while designing an excellent map/list.
- TV-829 (Low): Show existing hunts on the map. Existing exact IDs and navigation only; no new query, evaluation or private-state change.
- TV-833 (Ultra): Share an area, export your Dream Map and open a place in maps. Private export/public link separation, location consent and injection-resistant serializers require deep correctness; keep separate from creative map UI.
- TV-834 (High+): Download offline map regions. Offline regions need rights-aware caching, storage and failure semantics; use approved provider only.
- TV-887 (Expert): Show the Atlas ledger and scrub the atlas through time. Large bounded ledger integration over approved chronology and statistics contract; escalate if temporal semantics are unresolved.
- TV-831 (High+): Count the places under your flight paths. Flyover geodesy must handle dateline, sampling, duplicate places and no false visit credit.
- TV-880 (High+): Raise the hundred best-known places to hero plates. Hero plates need unmistakable landmarks and editorial-quality compositions at poster size.
- TV-836 (Ultra): Release the Living Atlas after cross-platform qualification. Cross-platform atlas release, coverage, rights, privacy and measured qualification.

## Tier summary

| Tier | Previous | Quality-first |
|---|---:|---:|
| Low | 2 | 4 |
| Med | 52 | 8 |
| High | 37 | 62 |
| High+ | 61 | 82 |
| Expert | 17 | 5 |
| Ultra | 26 | 34 |

## Cost-efficient execution

Cost pass: ten tickets have narrower, independently specified implementation work and are re-routed accordingly. No reduction in original creative, safety or evidence requirements. Detached siblings must not retain an unnecessary higher tier merely to share a session. The final distribution is a routing hypothesis, not a measured model-quality claim.

[Execution economics](EXECUTION_ECONOMICS.md) defines safe per-family delegation, the controlled Sonnet art-drafting pilot after golden approval, focused context reuse and inclusive cost accounting. No ticket is demoted automatically; the original assigned tier retains design, review and acceptance. All prior gates remain.

## Measurement

Record fresh input, cached input, output/reasoning, retries, review cost and accepted quality per completed criterion; compare after at least 20 real sessions. No target distribution or guaranteed savings. Art sharding remains optional context reuse, never a production quota; stop after a shard if independent visual review fails or the remaining budget cannot support another full shard. Maintain all original PR size, owner approval, release and validation gates.
