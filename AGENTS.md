# Tripventory agent rules

## Context
Read ticket, diff, touched code/tests and relevant sections only:
- [DOMAIN_RULES](docs/agent/DOMAIN_RULES.md): identity/facets/evidence/propagation/flight/city, history/privacy, rarity/TP, engineering.
- [PRODUCT_PRINCIPLES](docs/architecture/PRODUCT_PRINCIPLES.md): platform §2, dates §3, consistency §4, premium UI §5.
- [TEST_STRATEGY](docs/testing/TEST_STRATEGY.md): risk-based tests/review; visual gate.
- [CONTEXT_DIGEST](docs/agent/CONTEXT_DIGEST.md): optional lookup. /next or $next → [skill](.agents/skills/next/SKILL.md), low/med/high (default med).
Search symbols/ranges; no bulk backlog, catalogue, docs, repeated logs or unchanged evidence. Never guess owner decisions.

## Screenshots
V0: skip. V1–V3: CI auto-selects/publishes; review actual current evidence. No vision: mark pending, don't download. CLI: `scripts/screenshots.sh PR`; API/browser: CI bot comment. Need view IDs? `scripts/screenshots.sh --registry FILTER`. [Access contract](docs/architecture/SCREENSHOT_REGISTRY.md#reviewer-quick-path): one primary attempt + one supported fallback; no polling, Base64 in model text, artifact/branch hunts or builds to retrieve CI evidence. Unavailable → pending with actual blocker; continue other work. Review distinct relevant images once; fix/reinspect affected views. Never claim pass without inspection.

## Invariants
- Kotlin/Gradle Kotlin DSL, shared Compose Android/iOS/Wasm, thin hosts. No Java/TS/Maven/npm product workflows or toolchain/version changes without owner approval; pinned KMP versions. Qualified free dependencies OD-38/47/49/51 require rights/privacy/compatibility evidence.
- No mandatory Trip parent; one flight = one segment; candidates PLANNED. Fixed five GeoEntity types; no ADMIN_REGION or duplicate serial-property entities. One ID/row/pin/entity TP; retain verified kinds, UNESCO and active sets.
- A–E facts; read-time derived with `because`; staging without authority; explicit overrides; honest unknowns. No AI mutation/dedup/merge, synthetic derived visits or fabricated precision. Confirm passenger; qualified opt-in GPS only.
- Attraction→city iff WITHIN_CITY_BOUNDARY; city/attraction→country at read time, explicit transboundary sides. Airport never credits city; only qualifying stays credit countries, not takeoff/transit; manual country marks opt-in. Visible cities = capitals + Top Cities 250. DOMAIN_RULES for replacements, DATE_ONLY, rarity/TP, historic availability.
- UTC timeline lock/validator, typed overlap; soft-delete/restorable history, hard-delete on account erasure only; fail-closed ONLY_ME, Google issuer/sub. No home/base, route planning/navigation, default-on passive GPS, expenses, photo gallery, marketplace. Owner approval before identity, propagation, overlap, achievement, privacy or deletion changes.
- Reuse canonical footprint, membership, rarity, art, check-in; no shadow predicates. Atomic intent, safe retries, explicit sides, online/offline parity, stale-response guards, affected projection refresh.

## Engineering
- Modular domain/application/infrastructure; stable UUIDs, parameterized indexed SQL, O(U) touched entities + bounded ancestors, no global graph loads.
- Kotlin files <48 KB (warn 52/fail 64); no datasets/i18n/polygons in Kotlin/migrations. Seven locales, Utf8Properties.parseStrict, existing anchors; TSV/JSON <512 KB, vectors in composeResources, pure-KMP offline. Forward-only Flyway `V<ticket>__<slug>.sql`, out-of-order. [Storage rules](docs/architecture/STATIC_DATA_STORAGE.md).
- Dates: StepDateField/StepDateRangeField/StepWhenField tap-only; no typing/popups. Clear focus before removing tapped node; inline web forms preferred.
- UX: concise idiomatic gender-neutral PL/EN, consistent terms/count forms; no jargon/calques. Preserve facts/consent, compact labels/contextual detail. Check locale parity, placeholders and layouts.
- Premium UI: §5 binding; pin reference, placement, hierarchy/states first; reuse explorable entity chips/cards and sole dark theme, no system switching/light variant. Weak existing UI no excuse. Verify 200% text/reduced motion. Independent MED+ UI review (HIGH unresolved/new design, signature art, motion/share); separate design verdict + 1–2 concrete observations and interaction evidence; green CI ≠ design pass.
- Signature art: approved Concept #3 (PR #249); exact Matterhorn/Taj Mahal/Eiffel Tower SVGs and pack identity, [production vectors](catalogue-art/places/production) + bundled contact sheet. Landmark silhouettes/depth at intended size; synthetic fixtures for protocol tests. Owner approval for new geometry/rendering; independent G3/G4 evidence.
- Lowest meaningful tests: pure shared/fakes/MockEngine, real PostGIS Testcontainers (no H2/live providers/PII), Compose Wasm Playwright (stable test tags for actions, localized content/accessibility assertions, fresh `@Tag("mobile")` phone context; resize only for explicit responsive/evidence; no fixed sleeps/console errors). PR smoke/nightly full. Reuse coverage; broaden for owner/schema/cross-cutting changes. No waived tests or invented results.

## PR lifecycle
- No task/commit/PR line or file cap. Complete all acceptance criteria; split only for technical/ownership/release reasons; preserve risk, write surfaces, approvals and gates.
- Claim ticket: `scripts/backlog-item.sh --claim TV-xxx [branch]` → main-based IN_PROGRESS + draft PR; exit 4 = claimed. Verify open PR lookup; no duplicate ticket/main claims. Subscribe if supported; close stale draft/delete abandoned branch.
- If needed, use full dev container ([README](.devcontainer/README.md), JDK 21/PostGIS): `docker compose -f compose.yaml -f .devcontainer/compose.yaml -f .devcontainer/compose.cli.yaml up --build -d`; same files + `exec dev`. Keep mounted checkout; runtime PR image isn't dev. Request narrow Docker permission if blocked; report limitations, use suitable environment. Native tools in CI/appropriate platform.
- Focused red/green: `scripts/check.sh <module> [filter]` (auto-scoped, excludes perf); after committing before push `bash scripts/preflight.sh` (fresh main, conflict simulation, scoped checks/UI smoke; exit 1 failed, 2 incomplete). Avoid duplicates; reuse only matching inputs. UI selector override `Screenshots: <view IDs>` only if needed; no PR-specific capture code/manual links. Native/unavailable Testcontainers in CI.
- Descriptive kebab branch (no claude/ or random IDs); title/commit `<type>(<scope>): <summary> (TV-xxx)` ≤72 chars. Open/update without waiting; [template](.github/PULL_REQUEST_TEMPLATE.md). First What you can try: exact location, behavior/manual steps; invisible work names exposing TV-xxx. Create prioritized/dependent missing UI ticket only if absent.
- Status `docs/implementation/status/TV-xxx.md` (**Status:** IMPLEMENTED ...), API docs if needed. No routine edits to NEXT_BACKLOG.md (except missing UI), IMPLEMENTATION_STATUS.md, TEST_STRATEGY.md, CONTEXT_DIGEST.md. Owner-requested docs/rules change: separate docs commit unless explicitly requested otherwise; disclose in PR.
- Risk-based diff + callers/contracts; fix substantiated findings, re-review delta/dependencies; broaden on material risk. Unverified required gates block readiness. Report evidence/blockers.
- Check mergeable_state after push/on wake/before finish; dirty → fetch/merge origin/main (no rebase/force-push), preserve both intents, rerun/push/recheck. CI: `scripts/wait-ci.sh <pr>`, failures `scripts/ci-failures.sh <pr|run-id>`; never raw --watch. Fix roots/conflicts same turn; if blocked report exact limitation/status.
