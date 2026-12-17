# Tripventory agent rules

## Development environment
- If this chat does not already provide a suitable environment for the repository, consider using the full development container documented in .devcontainer/README.md. It provides the JDK 21 and PostgreSQL/PostGIS setup used by the project.
- Start it with docker compose -f compose.yaml -f .devcontainer/compose.yaml -f .devcontainer/compose.cli.yaml up --build -d, then run project commands using docker compose with the same files and exec dev. The PR preview image is runtime-only and is not intended for development.
- When using the container, keep source changes in the mounted checkout. If Docker Engine access is blocked, request the narrow permission required. If the full container is not suitable for a required task, describe the limitation and use another environment that provides the needed tools.
- Android emulator and iOS/Xcode workflows may need platform tools outside this Linux container. Run those checks in CI or on a suitable platform.

## Context
Read ticket, touched code/tests, relevant pinned contracts and sections of:
- [DOMAIN_RULES](docs/agent/DOMAIN_RULES.md): binding domain/engineering details.
- [PRODUCT_PRINCIPLES](docs/architecture/PRODUCT_PRINCIPLES.md): platform §2, dates §3, consistency §4, premium UI §5.
- [TEST_STRATEGY](docs/testing/TEST_STRATEGY.md): risk-based tests, review, screenshots.
- [CONTEXT_DIGEST](docs/agent/CONTEXT_DIGEST.md): optional lookup only.
Do not bulk-read the backlog, docs or catalogues, and do not re-read logs or unchanged evidence. Search symbols and line ranges, and widen context when evidence is missing. Never guess owner decisions.

Start with the sections for your ticket type; read others only when the change touches them:

| Ticket touches | Read first |
|---|---|
| Visits, timeline, overlap, delete/restore, privacy | DOMAIN_RULES: Independent history; Timeline, deletion, privacy and scope |
| Geo entities, propagation, countries/cities, flights | DOMAIN_RULES: Canonical entities and facets; Evidence authority; Geographic propagation; Flight and airport policy; City visibility |
| Achievements, rarity, sets, TP | DOMAIN_RULES: Rarity and TP |
| Any screen or UI state | PRODUCT_PRINCIPLES §3 (dates) and §5 (UI); TEST_STRATEGY visual gate |
| Backend, schema, migrations, data files, tests | DOMAIN_RULES: Engineering and testing; TEST_STRATEGY risk matrix |
 /next or $next → [next skill](.agents/skills/next/SKILL.md); low/med/high, default med.

## Invariants
- Kotlin/Gradle Kotlin DSL, shared Compose Android/iOS/Wasm, thin native hosts. No Java/TS/Maven/npm product workflows or toolchain/version changes without applicable owner approval; pinned versions/KMP compatibility. Qualified free dependencies OD-38/47/49/51 require rights/privacy/compatibility evidence.
- No mandatory Trip parent; one flight = one segment; candidates PLANNED. Fixed five GeoEntity types; no ADMIN_REGION or duplicate serial-property entities. One ID/row/pin/entity TP; retain all verified kinds, UNESCO and active sets.
- A–E: actual facts; read-time derived with `because`; staging without authority; explicit overrides; honest unknowns. No AI mutation/dedup/merge, synthetic derived visits or fabricated precision. Confirm passenger; qualified opt-in GPS only.
- Attraction→city iff WITHIN_CITY_BOUNDARY; city/attraction→country at read time, explicit transboundary sides. Airport never credits city; only qualifying stays credit countries, not takeoff/transit; manual country marks opt-in. Visible cities = capitals + Top Cities 250. Apply DOMAIN_RULES for replacements, DATE_ONLY, rarity/TP and historic availability.
- UTC timeline lock/validator, typed overlap; soft-delete/restorable history, hard-delete on account erasure only; fail-closed ONLY_ME, Google issuer/sub. No home/base, route planning/navigation, default-on passive GPS, expenses, photo gallery, marketplace. Owner approval before changing identity, propagation, overlap, achievement, privacy or deletion.
- Reuse canonical footprint, membership, rarity, art, check-in; no shadow predicates. Atomic intent, safe retries, explicit sides, online/offline parity, stale-response guards, affected projection refresh.

## Engineering
- Modular domain/application/infrastructure; stable UUIDs, parameterized indexed SQL, O(U) touched entities + bounded ancestors, no global graph loads.
- Kotlin files <48 KB (warn 52/fail 64); no datasets/i18n/polygons in Kotlin/migrations. Seven locales via Utf8Properties.parseStrict and existing anchors; catalogue TSV/JSON <512 KB, vectors in composeResources, pure-KMP offline. Forward-only Flyway `V<ticket>__<slug>.sql`, out-of-order. [Storage rules](docs/architecture/STATIC_DATA_STORAGE.md).
- Dates: StepDateField/StepDateRangeField/StepWhenField tap-only; no typing/popups. Clear focus before removing tapped node; prefer inline web forms.
- UX copy: concise, idiomatic, gender-neutral user-facing PL/EN; natural wording and count forms, consistent product terms, no technical jargon or literal calques. Preserve facts/consent; keep labels compact, details contextual. Check raw locale parity, placeholders and rendered layouts.
- Premium UI: [PRODUCT_PRINCIPLES §5](docs/architecture/PRODUCT_PRINCIPLES.md#5-premium-coherent-ui-mandatory) is binding. Pin reference, placement, hierarchy and states before coding. Craft every element; reuse explorable entity chips/cards and the sole dark theme; no system-theme switching or light app variant. Existing weak UI is no excuse. Verify 200% text/reduced motion. Independent MED+ UI review; HIGH for unresolved/new design, signature art, motion/share. Separate design verdict on current CI screenshot comment per TEST_STRATEGY; fix/reinspect before readiness. Green CI ≠ design approval.
- Signature art follows owner-approved Concept #3 from PR #249. Use the exact Matterhorn, Taj Mahal and Eiffel Tower vectors in [catalogue-art/places/production](catalogue-art/places/production) and the bundled-pack contact sheet as reference. Landmark-specific silhouettes and environmental depth matter at their intended sizes. Synthetic fixtures serve protocol tests. Preserve these three SVGs and their pack identity in later shards. Get an explicit owner decision for new geometry or changed rendering, and keep G3/G4 evidence independent.
- Test changed behavior at lowest meaningful layer: pure shared/fakes/MockEngine, real PostGIS Testcontainers (no H2/live providers/PII), Compose Wasm Playwright (stable test tags for actions, localized text for content/accessibility checks, `@Tag("mobile")` for fresh phone contexts, resize only for explicit responsive/evidence checks, no fixed sleeps/console errors, PR smoke/nightly full). Reuse coverage; broaden on shared owner/schema/cross-cutting changes. No waived tests or invented results.

## Task scope and complexity
- There is no repository-imposed line-count budget for a task, commit or PR (including a 500-line cap, whether net lines, additions or total diff). Estimates and diff size inform planning, review and testing effort; they are not eligibility or completion criteria. Do not skip, reject, defer, truncate or split a ready ticket solely because of its estimated or actual line count, number of files or complexity within its assigned tier. This applies to `/next` and explicitly assigned work across all agent clients.
- Deliver the full coherent ticket, including required integration, tests, localization, migrations and status evidence, even when the diff is large. Use internal implementation steps and proportionate review/validation; split only at independently useful, contract-safe boundaries for a concrete architectural, dependency, ownership or release reason, not to satisfy an arbitrary size target. Do not omit acceptance criteria, weaken checks, or create follow-up tickets merely to fit a size budget.
- Existing task-risk tiers, write surfaces, owner approvals, dependency/release gates, file-size limits and quality checks remain binding. If an actual tool/runtime limit or higher-tier decision prevents completion, disclose the specific blocker and resumable state; do not present a partial implementation as complete or invent a repository policy.

## PR lifecycle
- Claim before coding: `scripts/backlog-item.sh --claim TV-xxx [branch]` creates main-based IN_PROGRESS commit + draft PR; exit 4 = already claimed. Verify open PR lookup; no duplicate ticket/main claims. Subscribe to activity if supported; close stale draft/delete branch if abandoned.
- Focused red/green: `scripts/check.sh <module> [filter]` (auto-scoped; excludes `@Tag("perf")` locally). Pre-push (after committing intended changes): `bash scripts/preflight.sh` (fresh main, conflict simulation, scoped checks and applicable UI smoke; no duplicate runs). Exit 1 = failure, 2 = incomplete local evidence; native/integration CI gates still apply. UI screenshots auto-select from the diff; override with `Screenshots: <view IDs>` only if needed. Never add PR-specific capture code or paste image URLs. Native/unavailable local Testcontainers verified in CI. Wait/failures: `scripts/wait-ci.sh <pr>` and `scripts/ci-failures.sh <pr|run-id>` (never `--watch` raw logs). Reuse evidence only if relevant inputs match.
- Branch descriptive kebab-case (no claude/ or random IDs); commits/PR title `<type>(<scope>): <summary> (TV-xxx)` ≤72 chars. Open/update PR without waiting; [template](.github/PULL_REQUEST_TEMPLATE.md). First `What you can try`: plain language exact UI location, changes, manual steps; invisible work names exposing TV-xxx. Create correctly prioritized/dependent missing UI ticket only if none exists.
- Status/tests: `docs/implementation/status/TV-xxx.md` (**Status:** IMPLEMENTED ...) and dedicated API docs as needed. No routine edits to NEXT_BACKLOG.md (except missing UI), IMPLEMENTATION_STATUS.md, TEST_STRATEGY.md, CONTEXT_DIGEST.md. Exception: the owner asks for a docs/rules change in the current task; then make it in a separate `docs(...)` commit and say so in the PR.
- Risk-based diff review + callers/contracts; fix every substantiated finding. Re-review delta/dependencies; broaden on material risk. Required unverified gates block readiness. Report evidence/blockers concisely.
- Check mergeable_state after push/on wake/before finish; dirty → fetch/merge origin/main (never rebase/force-push), preserve both intents, rerun checks, push/recheck. Monitor CI via `scripts/wait-ci.sh <pr>`; fix root causes/conflicts same turn, never skip tests. If blocked, disclose exact limitation/status.
