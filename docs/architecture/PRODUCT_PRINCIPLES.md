# Tripventory product and architecture principles

**Product-owner direction recorded: 2026-12-04**  
**Applies to:** Android, iOS, web, shared Kotlin domain/UI, backend APIs and future feature work.

> Canonical product direction: [Product Vision](../product/PRODUCT_VISION.md), Architect Vision v1.0 (2026-12-05). This file records implementation constraints and engineering principles; it is not a narrower replacement for the complete product vision. Long-term pillars that are not implemented belong in the backlog, not in an "out of scope" list.

## Product identity
Tripventory is first and foremost a personal travel-history product. Its primary value is collecting, preserving and explaining the user's travel footprint: flights, visited places, countries/territories and useful statistics over time.

The product should answer: where have I been, how many places/countries have I visited, how much have I travelled by air this year and over my lifetime, and what does my travel history look like over time?

## Dashboard hierarchy
First-class information:
- Visited countries and territories.
- Visited places and the travel timeline.
- Flight history and flight activity.
- Air-distance statistics, separately for the current calendar year and all time.

Air-distance values must use a documented deterministic methodology. If based on airport coordinates, label them as estimates, not actual flown GPS distance. Never silently mix air distance with road, ferry, walking or GPS-track distance. Cancelled flights do not count as completed travel; planned and unconfirmed flights are visibly distinguished. Diverted flights use actual route data when available while preserving scheduled route for audit. Define and test the timezone policy for current-year aggregation.

## Multi-mode transport activity capture
Transport activities cover the ways a person moves through the world: car, motorcycle, campervan, train, bus, ferry, bicycle, walking, hiking and other supported modes. They are valuable independent timeline entries, not the primary product identity and not a mandatory container for flights or visits.

Many users will install Tripventory after years of travelling and will not reconstruct every historical transport activity or import old GPX files. Missing historical transport data is normal:
- Never make zero recorded non-flight distance the primary travel statistic or imply that the user has barely travelled.
- Do not require users to record every journey or make GPS recording mandatory.
- Transport-activity metrics belong in a secondary dashboard section or dedicated destination.
- Retrospective entry of the main cities/stops in visited order is the simple historical flow; GPX import/export is an optional advanced path.
- Keep non-flight transport distance separate from air-distance totals and distinguish straight-line city-stop estimates from GPS-recorded distance.

## Capture scope
Two optional transport-activity capture flows:
1. Retrospective entry of a completed activity by entering the main cities/stops in visited order and selecting its transport mode.
2. Explicit user-started GPS recording of a current activity on Android/iOS, with a selected mode.

There is no route planner, navigation, route optimization, route search or POI recommendation flow. GPS collection is never passive or always-on. Recording starts only after explicit user action and has a visible state.

## Visual design and platform strategy
Use the latest **stable** Android Material Design / Material 3 guidance and components supported by the pinned Compose Multiplatform toolchain as the primary visual language. Do not adopt unreleased design previews merely because they are newer; check stable APIs and compatibility before changing pinned Kotlin, Compose, Gradle or AGP versions.

The shared Compose UI and design tokens are the default on Android, iOS and web. Keep a coherent identity through centralized color roles/light-dark schemes, typography, shapes/spacing, component states, navigation, responsive layout and accessibility semantics.

Use native platform-specific UI only when:
- implementation is low-complexity and supported cleanly by the current architecture,
- it meaningfully improves platform experience,
- it does not duplicate core screens/business logic,
- it does not create substantial visual/behavioral divergence or maintenance burden.

System-owned UI (permissions, OS account pickers, share sheets) naturally remains native. Ordinary product screens and controls should use shared Compose.

## Domain and data integrity
- Flights, visits and trips are independent timeline activities; no mandatory parent Trip.
- A flight is one segment; multi-leg itineraries are multiple records.
- Candidate selection creates PLANNED, never implicitly completed.
- Canonical geographic identity belongs to the catalogue, not collections or visit records.
- Collection membership never creates a visit; airport transit does not imply city/country visit.
- GPS tracks alone do not infer visits or country crossings.
- Collection progress is dynamic and may change with membership/classification.
- Manual corrections take precedence over imported values while preserving provenance.
- No AI deduplication, invented records, merging or silent mutation of core travel facts.
- Temporal overlaps require explicit semantic relationships; never auto-shift timestamps.
- Offline operation is first-class; persist local edits before network I/O and preserve FIFO/idempotency.

## Backend and API design
- Keep a Kotlin modular monolith unless measured evidence justifies splitting it.
- Reuse domain/application services and repositories; do not duplicate business rules in controllers.
- Every personal statistic is user-scoped.
- Prefer bounded aggregate queries and indexes over N+1 loads.
- APIs document units, timezone policy, status eligibility, partial-data semantics and methodology.
- API failure is not a legitimate zero.
- Use forward-only Flyway migrations and PostgreSQL/PostGIS integration tests.
- Follow [Static Data Storage Policy](STATIC_DATA_STORAGE.md): keep UI translations and flat lookup maps in UTF-8 `.properties` (`Utf8Properties`), structured curated catalogues in versioned `.tsv`/`.json` manifests seeded into PostGIS (not inline Kotlin literals or numbered Flyway SQL dumps), compact client map geometry in binary `composeResources`, and bulk gazetteer dumps out of git.
- Do not activate external flight data until commercial rights and credentials are confirmed.

## Definition of done
1. Acceptance criteria are clear and satisfied.
2. Appropriate automated tests pass.
3. Shared UI behavior/localization is covered where applicable.
4. Relevant CI jobs pass on their target runners.
5. No tests were disabled, weakened or made non-blocking.
6. API, architecture and user-facing docs are updated.
7. A focused PR lists changed files, tests, CI evidence, limitations and follow-up work.

## Autonomous backlog execution
Each run may select one highest-priority actionable item. It must inspect open PRs and CI, avoid duplicate work and protected product decisions, use a dedicated branch and focused PR, add tests, and update status only after genuine completion. If required CI is failing, fix CI before feature work. Never merge automatically or push directly to main.
