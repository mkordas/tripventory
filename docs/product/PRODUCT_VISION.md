# Tripventory: Product Vision

**Architect Vision v1.0 · 5 December 2026**  
**Status:** Product direction and accepted product principles  
**Owner:** Product Owner / Architect  
**Tagline:** Collect the world.

> This document is the repository's product-level source of truth for the direction described in Architect Vision v1.0. It is intentionally separate from implementation status: a feature can be part of the vision without being implemented or approved for the current delivery slice.

## 1. Product vision

Tripventory is a personal travel operating system that turns a person's entire travel life into an organized, trustworthy and interactive history: visited places, experiences, transport, achievements, statistics and, over time, a global travel community.

It is not merely a trip diary, flight tracker or country counter. It unifies three equally important product identities:

1. **Personal Travel OS** — a private, complete record of travel activities, visits, transport and lifetime statistics.
2. **Global Travel Platform** — a global catalogue, exploration, collections, community, rankings and comparison.
3. **AI Travel Intelligence** — an assistant that helps reconstruct, understand, verify and enrich travel history without inventing facts.

The product must support both large expeditions and small journeys, individual flights, local rides, stops and visits from years ago. It does not need a concept of home/base, distance from home, days away or nights away.

## 2. Core product philosophy

### History first, not mandatory containers

The primary history is a chronological sequence of independent activities and visit episodes, not a mandatory parent `Trip`. Flights, train journeys, car rides, ferries, GPS sessions and visits have their own identities. Related events may be linked for presentation and analysis, but adding one activity must not require creating a larger trip container.

A visit during a transport activity stop is a distinct event linked to that transport activity by an explicit, semantically valid relation. A multi-leg itinerary consists of separate flight segments.

### Trustworthy data

The system must never silently invent flights, move dates, merge uncertain records or count an airport landing as a country visit. When facts are uncertain, it explains what is unknown, offers plausible candidates and asks the user. Deterministic code owns validation, temporal conflicts, deduplication and calculations. AI interprets context and uncertainty; it does not become the source of truth.

Manual user corrections take precedence over imported values and retain provenance. Deletion is reversible by default, with statistics recalculated after restore/delete operations. Original import evidence and an audit trail are retained where appropriate.

### One action, cascading consequences

A confirmed visit should update every relevant derived view without requiring duplicate manual entry: place status, eligible parent city/country visits under explicit propagation rules, collection membership progress, UNESCO/Top 1000 progress, statistics, achievements, points and rankings.

## 3. Product pillars

### 3.1 Personal Travel Logbook

A central personal record of:
- planned and completed flights, including individual segments;
- car, train, bus, ferry, maritime and other transport activities;
- GPS sessions and route traces;
- visits to countries, territories, cities and curated attractions;
- manual check-ins and historical imports.

Transport capture is optional. A user may keep a complete flight log without recording every road journey, or vice versa. Each activity belongs to the user; two passengers on the same flight have separate personal records.

### 3.2 Global Explorer

A global map and curated catalogue of countries, territories, cities, capitals, UNESCO sites, Top 1000, islands, archipelagos, national parks, mountains, volcanoes, waterfalls, caves, glaciers, deserts, canyons and selected cultural, historical and natural attractions. Airports, ports, stations and transport hubs are also catalogue entities.

The catalogue is curated for meaningful traveller destinations, not an attempt to store every POI on Earth. Every real-world place has one canonical identity regardless of how many collections include it. Collections are dynamic: additions, removals and reclassification can change current progress and achievements.

Large UNESCO properties may be represented by one or more points and/or polygons, including disconnected areas or areas spanning cities/countries. Visiting one qualifying component may count the canonical UNESCO item; do not generate artificial sub-attractions for every component.

Country and territory counting supports overlapping classifications, including UN members, UN observers, ISO 3166-1, and the product's extended classification. A unit may belong to multiple definitions. The user chooses which definitions feed the main total; detailed per-definition progress remains available. Geopolitical data distinguishes sovereignty, de facto administration, claims, recognition and classification membership. A geographic parent relationship alone never proves a visit to that parent.

### 3.3 Aviation Ecosystem

A first-class aviation module, not merely a transport subtype:
- detailed flight log and planned, completed, cancelled or changed flight states;
- historical and inactive airports as well as current airports;
- airline/operator history;
- aircraft manufacturers, families, types, variants and registrations where available;
- route, airport and aviation statistics;
- Airport Intelligence for terminals, transfers, city transport, lounges, showers, rest areas and spotting locations;
- connection/transfer analysis and risk;
- historical aviation achievements.

Adding a flight should be simple: origin airport, destination airport and departure date. The app searches candidate flights; the user selects the correct one and available fields are filled. If no candidate exists, manual entry remains possible. A booking is not a prerequisite for a flight record.

### 3.4 AI Travel Intelligence

AI may analyze travel history, identify probable visits, distinguish transit from sightseeing, interpret stops along transport routes, propose candidate places, reconstruct imported history, explain statistics/achievements and identify missing data.

It must show confidence and ask targeted questions when evidence is ambiguous. Users can override interpretations. Structural validation, deduplication, conflict detection and calculations remain deterministic.

### 3.5 Achievements, points and rankings

A data-driven collection/progression system may include World Explorer, UNESCO Hunter, Top 1000 Collector, Aviation Master, Airport Collector, Island Hopper, Capital Hunter, Adventure Seeker, Multi-Mode Traveller, Ocean Explorer, Train Traveller, Ferry Explorer, Border Crosser and Repeat Visitor.

Achievements may have levels, thresholds, rarity, TP points, trophies and rankings. They are retroactive: importing older history may unlock them. Current eligibility is dynamic and may change or disappear when collection membership/classification changes; permanent frozen achievement snapshots are not required.

### 3.6 Travel Wrapped

Shareable summaries for an activity, month, year, lifetime, aviation, countries/territories, UNESCO, Top 1000, transport and achievements. Outputs should support social formats such as 9:16 Stories and 4:5 posts. Users select which slides and data are shared.

### 3.7 Community

Profiles, following, achievement sharing, granular public/private statistics, global/regional/topic/friends rankings and discovery of travellers and collections. Social participation is optional. Sharing one achievement must not expose the full travel history or its evidence.

## 4. Visit semantics

A location is not automatically a visit. The system distinguishes transport activity, airport stay, transit, attraction visit, city visit, country/territory visit, evidence and AI interpretation.

Propagation is explicit and typed. Visiting the Eiffel Tower may imply Paris and France under an enabled rule. Being at CDG does not automatically imply a visit to Paris or France. `located_in`, `part_of` and containment relationships do not independently trigger visit propagation.

Multiple attraction visits during one stay may belong to one parent city/country visit episode. A real return on another date may create another episode. Keep the full episode history, not only a boolean `visited`.

Airport connection duration is a signal, not proof:
- under 2 hours: transit, no automatic country visit;
- 2–6 hours: generally transit;
- over 6 hours: ask whether the user visited the country;
- 12 hours or more: high probability, suggest qualification for confirmation/correction.

The user may confirm remaining airside, in which case the airport may count but the country does not. Airport arrival never automatically counts as a city/country visit. Countries without passenger airports (e.g. Monaco, Andorra, San Marino) can be counted through actual land activity.

## 5. Transport activity capture

Transport activity capture records how the user actually travelled; it is not a navigation or trip-planning product. For retrospective entry, the user enters the main cities/stops in the order actually visited and selects the transport mode (for example car, motorcycle, campervan, train, bus, ferry, bicycle, walking or hiking). The app may draw an explicitly approximate line and identify nearby curated catalogue entries for the user to confirm as truly visited. City names alone must never be presented as an exact route or GPS trace.

For exact recording, the user explicitly starts a Record/Start Tracking session and can Pause, Resume and Stop. GPS is never continuously or passively collected. The same capture model applies across supported transport and movement modes; it must not be named or modelled as a road-only feature.

Out of scope: turn-by-turn navigation, route optimization, automatic stop ordering and a route-planning marketplace.

## 6. Integrity, imports and AI boundaries

- Activities belonging to one user cannot overlap without a semantically valid explicit relation. A visit during a transport stop is a valid example; an arbitrary relation is not.
- Never auto-shift timestamps, fabricate missing times or silently merge uncertain records.
- Deduplication is deterministic: source IDs and type-specific keys identify certain duplicates; ambiguous matches require user review; merges are reversible.
- Preserve original source rows/evidence where legally and technically appropriate.
- Emails/references may describe bookings for family or friends. Confirm passenger identity before adding a flight to the account owner's history.
- Different fields may have different sources; preserve field-level provenance and correction history.
- Offline sync must be idempotent and conflict-aware; queued edits must not be silently lost or overwritten.

## 7. Offline-first mobile experience and visual identity

Offline is a mobile product requirement, not a later convenience. Without a network, users should be able to browse previously downloaded history, add/edit basic activities, record visits/check-ins, run GPS tracking, use a basic world map, browse downloaded catalogues/collections/reference data, view basic statistics and queue changes for later sync.

On reconnection, synchronization detects conflicts and is idempotent. The world map is available offline; detailed regional maps may be separate downloads. Do not require the entire world at maximum resolution on every device.

Use lightweight, consistent vector or optimized illustrations for countries, cities and key places. This is not a user photo gallery.

## 8. UX and navigation

The dashboard is configurable: users arrange widgets, order, content and appearance. Candidate widgets include country/territory count, world map, recent activities, upcoming flights, aviation statistics, UNESCO/Top 1000 progress, achievements, recent visits, AI suggestions and rankings.

The stable navigation areas are Dashboard, Explore, My Travel, Achievements and Profile/Community. Aviation, AI and Wrapped may be substantial modules accessible from primary navigation. Adding flights and other transport activities should remain quick and natural.

A full user photography module (uploads, galleries, RAW, EXIF, portfolio) is not part of the initial scope. Lightweight place illustrations are separate.

## 9. Privacy and business boundaries

Privacy is granular across profile, activities/flights, countries, cities/attractions, statistics, achievements, maps/routes, GPS traces, exact dates and exact locations. Users may share a result without revealing the evidence or exact route behind it.

The intended business model is freemium; detailed tiers, limits and pricing remain undecided. Tripventory is not a travel budgeting/accounting app: no expenses, budgets, payments, group settlement or currency bookkeeping in the current product direction. A full booking marketplace for flights, hotels, car rental or attractions is not required.

## 10. Technology direction

Kotlin-first across backend, shared domain, Android, iOS shared logic/UI and web. Do not introduce Java or TypeScript as primary product languages without explicit owner approval; narrow integration/tooling exceptions need justification.

- Kotlin + Spring Boot backend;
- Kotlin Multiplatform domain and shared logic;
- Compose Multiplatform shared UI, with minimal native bootstrap/bridges only where platform APIs require them;
- PostgreSQL + PostGIS;
- forward-only schema migrations;
- modular monolith initially;
- Google Cloud as target cloud infrastructure;
- local database and synchronization for offline use;
- native platform location, background execution, notifications and sync where needed.

## 11. Non-negotiable product/architecture rules

1. One real-world place has one canonical identity; collections do not duplicate it.
2. A visit belongs to a place, never to collection membership.
3. Activities are independent; no mandatory parent `Trip`.
4. An airport is not automatically a city/country visit.
5. Geography and visit propagation are separate mechanisms.
6. One confirmed fact cascades into all applicable derived views.
7. Imports are validated; uncertain data is reviewed, not guessed.
8. Deduplication and structural integrity are deterministic, not AI-driven.
9. AI interprets uncertainty and asks; it does not invent facts.
10. Manual user corrections take precedence and preserve provenance.
11. Activity overlaps require valid semantic relations.
12. Visit history contains episodes and supports repeat visits.
13. Large UNESCO places may have multiple geometries; one qualifying component may count the item.
14. Collections and achievement eligibility are dynamic.
15. Offline is a first-class mobile requirement.
16. GPS starts only after explicit user action.
17. Privacy is granular; full history is not public by default.
18. No expense/accounting module or full user photo gallery in the current scope.
19. Transport activity capture records history; it does not plan or navigate routes.
20. Kotlin remains the primary product language.
21. Significant product/architecture decisions are recorded in the repository.

## 12. Product roadmap (directional, not a promise of delivery order)

1. **Trustworthy data core:** repository/engineering rules, identity, canonical GeoEntity and airports, flights, deterministic timeline validation, source provenance/imports and activity history.
2. **Places and visits:** cities/countries/territories/attractions, geographic graph, collections, Visit Engine, propagation, UNESCO/Top 1000 and transport activity capture.
3. **Mobility and offline:** local database, sync queue, manual GPS, offline maps/illustrations and land transport modes.
4. **Statistics and gamification:** statistics, achievement engine, points/levels, rankings and retroactive recalculation.
5. **Intelligence and aviation depth:** licensed live data, Airport Intelligence, transfer analysis, AI Travel Intelligence and advanced reconstruction/imports.
6. **Community and Wrapped:** profiles, granular privacy, following/sharing, community rankings, Travel Wrapped and freemium.

The order may change for dependencies and test evidence, but integrity foundations must not be skipped.

## 13. Product decision test

For every proposed feature ask:

**Does this help a user record, understand, discover, verify or share their travel history?**

If not, it probably does not belong in Tripventory's core.

Success means users retain their history, avoid duplicate data entry, trust their statistics, understand why visits count or do not count, control privacy, work offline and see each activity enrich their personal collection of the world.

## 14. Relationship to implementation documentation

This vision defines the intended product, not what is already shipped. The README describes current capabilities; `docs/implementation/IMPLEMENTATION_STATUS.md` records verified implementation and gaps; `docs/implementation/NEXT_BACKLOG.md` translates the vision into delivery work; `docs/architecture/PRODUCT_PRINCIPLES.md` and `AGENTS.md` encode constraints for implementation.

When documents conflict, follow the latest explicit owner decision, then approved ADRs/corrections, then this vision, then older proposals. Never describe a recommendation as an owner decision without approval. Update the vision and record a decision when the owner changes direction.
