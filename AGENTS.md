# Tripventory agent instructions

## Language and platform

- Kotlin is the required product-code language across backend, shared domain, Android, iOS shared logic/UI, and web.
- Gradle Kotlin DSL only. Do not introduce Java, TypeScript, Maven, or npm product-source workflows without explicit owner approval.
- Keep Kotlin, Compose Multiplatform, Gradle, AGP and Xcode versions pinned in the version catalog/wrapper. Recheck the official Kotlin Multiplatform compatibility table before changing any one of them; never infer that matching version numbers imply compatibility.
- For Android KMP libraries, use the official `com.android.kotlin.multiplatform.library` plugin; keep the installable Android application as a separate thin `com.android.application` host. Account for AGP 9 built-in Kotlin instead of adding a legacy Kotlin Android plugin.
- A minimal Swift iOS/Xcode app bootstrap is permitted only to launch the Kotlin framework; no product logic or duplicate UI in Swift.
- Android, iOS and web should use the same Compose `App()` and shared Kotlin domain/API contracts wherever platform capabilities allow.

## Product vision and scope guard

- Before proposing or implementing product work, read `docs/agent/CONTEXT_DIGEST.md` (compact summary of the three documents below), then only the relevant backlog item via `scripts/backlog-item.sh TV-xxx`. Read the full `docs/product/PRODUCT_VISION.md`, `docs/architecture/PRODUCT_PRINCIPLES.md` and `docs/implementation/NEXT_BACKLOG.md` only when the task is ambiguous, touches a core domain concept, or the digest conflicts with the code. The full documents remain the source of truth; update the digest when they change.
- Run focused tests with `scripts/check.sh <module> [test-filter]` (quiet output); leave the full target matrix to CI.
- Treat the Product Vision as the long-term product direction, not as a claim that every pillar is already implemented.
- Keep implementation status explicit: shipped/verified, implemented but not fully verified, in progress, planned, blocked or requires owner decision.
- Do not label Achievements, AI Travel Intelligence, Travel Wrapped or Community as out of scope; they are future vision pillars. Do not implement them ahead of their backlog priority and required owner decisions.
- Reject scope drift into route planning/navigation, expenses/accounting, passive GPS or a full user photo gallery unless the owner changes direction.
- The latest explicit owner decision wins over older docs. If an ambiguity changes a core domain concept, stop and ask rather than silently reconciling it.

## Accepted domain rules

1. No mandatory parent `Trip` entity. History consists of independent activities and visit episodes.
2. A flight is one segment; multi-leg itineraries are independent flight records. Candidate selection creates `PLANNED`, never implicitly `COMPLETED`.
3. One canonical `GeoEntity` identity (`TERRITORIAL_UNIT`, `CITY`, `ATTRACTION`, `AIRPORT`, `TRANSPORT_HUB`); collections and `place_detail` subcategories point to it without duplicating entities or creating `ADMIN_REGION` rows (FP-04).
4. A visit belongs to an entity, never to a collection membership. Large/serial places use multi-geometry components on one `GeoEntity`; never create synthetic sub-attractions.
5. Propagation is explicit read-time derivation (Epistemic Tier B), never arbitrary containment: `ATTRACTION -> CITY` propagates iff linked via `WITHIN_CITY_BOUNDARY` (official municipal boundary); `CITY` and `ATTRACTION` propagate to confirmed `TERRITORIAL_UNIT`s (transboundary sights use explicit side selection; OD-01). No special airport-to-island propagation mechanism (FP-03).
6. Airport arrival never counts a `CITY` visit. Completed/diverted flights track orthogonal airport counters `(flownTakeoffs, qualifyingStayLandings, transitLandings, groundVisits)` -> `FLOWN_GATEWAY`, `FLOWN_TRANSIT`, or `GROUND_VISITED` (FP-02). Only `qualifyingStayLandings` (stay >= user transit limit, default 6 h, or `COUNT` override; `DATE_ONLY` same-day onward same-airport departure defaults to `TRANSIT`) derive countries; take-off never counts a country by itself (TV-100, OD-02). Manual country marking is opt-in (off by default).
7. Commercial Airport Rarity (`Common..Mythic`) gates out non-commercial GA fields, caps `<250k`-pax airports within `150 km` same-landmass of a `>=1M` hub at `RARE` unless holding a physical extremity trait (`+1` tier promotion), and marks permanently `CLOSED` commercial icons `VAULTED` with historical rarity (FP-01). Reject a flight to a closed airport only when a confirmed closure date and source exist (TV-098).
8. Universal 6-tier Rarity (`Common..Mythic`) and rarity-weighted `TP` evaluate dynamically on canonical baselines without sovereign/constituent double-counting; eligibility may change when catalogues/classifications change (OD-04, OD-05).
9. Preserve local flight time, IANA zone, UTC offset and UTC instant; compare timed intervals in UTC and never auto-shift times or fabricate missing clock hours. Manual/historical flights support optional flight numbers and `DATE_ONLY` precision (`occupied_* = NULL`; OD-02).
10. No unexplained UTC overlaps in one user's timeline; valid overlaps require explicit typed `ActivityRelation`.
11. Separate Epistemic Tiers: primary facts (A), read-time derived projections (B), zero-authority staging/inbox hypotheses (C), user confirmations/overrides (D, winning over imports while preserving provenance), and honest unknowns (E). Never use AI to deduplicate, invent, merge or silently mutate core records; always confirm passenger identity on bookings.
12. Removing any flight, trip or visit is a reversible `activity` soft-delete (`SOFT_DELETED`, `deleted_at` — never hard-delete child trip/stop/GPS rows except on full account erasure; OD-08).
13. No home/base location, days-away-from-home, expenses/budgets/payments, route planning/navigation/POI routing, or passive GPS. GPS tracking starts only on explicit user action.
14. Mobile offline operation is first-class using pure-KMP checksummed chunked local storage (no npm/JS database workers). Transport capture covers car, motorcycle, campervan, train, bus, ferry, bicycle, walking, hiking and other via ordered stops, explicit GPS, or GPX import with user-confirmed stops.

## Testing rules

- Before pushing run `scripts/check-changed.sh` (the `scripts/check.sh` subset that `scripts/ci-changes.sh` selects vs `origin/main`), plus `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh` for UI changes. `run-web-e2e.sh` starts PostGIS without Docker (`scripts/lib/local-postgis.sh`, micromamba) when Docker is unusable, so agent sessions need no push-and-wait. Read CI failures only via `scripts/ci-failures.sh <pr|run-id>`, never raw logs.
- Prefer pure common-domain tests for deterministic business rules; use seeded property-based tests for algebraic/time/footprint invariants.
- Test shared Ktor clients with `MockEngine`, application services with fakes, and repositories/migrations/HTTP/CORS preflight with Testcontainers PostgreSQL/PostGIS (never H2, never wildcard production origins, never live providers or personal travel data).
- Playwright Wasm E2E (`smoke` on PRs, full browser matrix nightly/release): use locators/auto-waiting, fresh contexts, zero fixed sleeps, retain failure artifacts, and assert no uncaught page/console errors. Test concurrent idempotency and overlap race protection.
- Keep Android Compose emulator coverage in `androidTest` and Xcode as a thin SwiftUI host linking `ComposeApp.framework`.

## Engineering rules

- Keep backend a modular monolith with package-by-feature and explicit `domain` / `application` / `infrastructure` boundaries (parameterized SQL in `infrastructure/jdbc`, business rules out of controllers/mappers).
- Scale to millions of catalogue rows: never load full `geo_entity` / `geo_entity_relationship` graphs into memory; resolve only a user's `O(U)` touched entities + 1–2 hop ancestors in indexed SQL and use `pg_trgm`/prefix-first search.
- Keep every product `.kt` file `< 48 KB` (`verifyStaticDataPolicy` hard-fails at `64 KB`); split into feature-scoped files before growing hot files.
- Use forward-only Flyway migrations, stable UUID primary keys, `UserTimelineLock` for interval checks, and `ONLY_ME` fail-closed privacy/OIDC `(issuer, sub)` auth in non-local profiles (never expose local demo identity or commit secrets/dumps/PII).
- Follow `docs/architecture/STATIC_DATA_STORAGE.md`: zero large datasets/i18n/polygons in `.kt` literals or Flyway `V*__.sql` migrations. Use UTF-8 `.properties` (`Utf8Properties.parseStrict`), `.tsv`/`.json` manifests (`< 512 KB`) in `backend/src/main/resources/catalogue/`, binary/vectors in `composeResources`, and out-of-git/scripted importers for bulk data.

## Commit and PR conventions

- Always open a PR for finished, pushed work as part of the normal workflow; do not wait for the owner to ask.
- Follow `CONTRIBUTING.md`: Conventional Commit subjects `<type>(<scope>): <summary> (TV-xxx)` for every commit and for the PR title (CI-enforced), PR body from `.github/PULL_REQUEST_TEMPLATE.md`, merge commits on merge.
- Branch names are human-readable and meaningful kebab-case topics that say what the change is (for example `rarity-tier-shared`), never random ids or tool-generated suffixes. The same rule applies to humans and agents; see `CONTRIBUTING.md`.

## Definition of done

1. Acceptance criteria and product-owner decisions are clear.
2. Implementation is covered by the appropriate test layer(s).
3. Flyway migrations are forward-only and tested against PostgreSQL/PostGIS.
4. KMP common/JVM tests pass; Android/Web/iOS build checks pass when affected.
5. The pinned Gradle distribution checksum is verified by the bootstrapper, and CI runs the relevant target-specific test matrix.
6. API and testing documentation are updated.
7. A PR lists changed files, test commands, artifacts, known limitations and follow-up tasks.

## Autonomy boundaries

Agents may implement approved backlog items. Stop and request owner input before changing canonical entity identity, visit propagation, temporal-overlap semantics, achievement rules, privacy defaults, or deletion semantics.

## Autonomous backlog runs (model-routed)

Each backlog ticket in `docs/implementation/NEXT_BACKLOG.md` carries a model tag (`Sonnet`, `Haiku/Flash`). When the owner asks an agent to "take the next item for <model>":

1. Run `scripts/backlog-item.sh --open` and `gh api repos/mkordas/tripventory/pulls` (open PRs) to skip claimed or `NEEDS OWNER CONFIRMATION` tickets. Pick the **first `PLANNED` ticket in backlog order whose tag matches your model and whose `Depends:` tickets are all `IMPLEMENTED`** (or merged). Sonnet and Haiku agents may work in parallel; they never share a ticket. Haiku-tagged items depending on an unmerged Sonnet item wait.
2. Implement it fully (spec, tests at the right layer, docs), then set its backlog status to `**IMPLEMENTED**` and update `IMPLEMENTATION_STATUS.md` / `TEST_STRATEGY.md` / API docs in the same PR.
3. Run a code review (`/code-review`) on the diff, fix every finding and push the fixes.
4. Always open the PR once the work is committed, pushed and checked, without waiting to be asked (title `<type>(<scope>): <summary> (TV-xxx)`), then `subscribe_pr_activity` and keep the PR green (merge conflicts: merge `origin/main`, never force-push; test failures: `scripts/ci-failures.sh <pr>`) until it is merged.
5. Agent sessions without Docker cannot run Testcontainers integration tests locally (`@Testcontainers(disabledWithoutDocker = true)` skips them); CI is then the verification, so read its result before declaring done.

Routing state is not recorded in docs, so it never conflicts between PRs: run `scripts/backlog-item.sh --open` and list open PRs to see what is claimed.

### Parallel work rules

- One ticket per branch and PR. Do not edit another ticket's shared list entries.
- Record a ticket's implementation status only in its own line in `NEXT_BACKLOG.md` and in `docs/implementation/status/TV-xxx.md`. Do not add numbered items to `IMPLEMENTATION_STATUS.md`, and do not edit "last routed" or "next candidate" lines: those are derived, not stored.
- Keep `docs/agent/CONTEXT_DIGEST.md` changes to the sections your ticket changes.
- Monitor merge conflicts on your PR proactively: whenever you are woken, and before every push, `git fetch origin main` and check whether the PR still merges cleanly (`gh api repos/mkordas/tripventory/pulls/<n> --jq .mergeable_state`; `dirty` means conflict). Do not wait for a reviewer to report it: merge `origin/main` into the branch (never rebase or force-push), resolve conflicts yourself keeping both sides' intent (for docs, prefer main's newer structure and move your content into your ticket's own files), re-run `scripts/check-changed.sh`, and push.
