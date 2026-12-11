# Motion Engine — proposed architecture

Status: TV-299 design, not implemented. Product requirements: [Motion Studio](../product/MOTION_ENGINE.md). Execution: [E8 backlog](../implementation/NEXT_BACKLOG.md#e8---motion-engine-video-wrapped-and-ai-directed-editorial-stories). Locked decisions: [OWNER_DECISIONS](OWNER_DECISIONS.md), [AGENTS.md](../../AGENTS.md). Names below are proposed unless identified as existing.

## 1. Architecture decision and repository fit

Do not start a parallel TypeScript/React/Remotion product or npm workflow: AGENTS.md requires Kotlin and Gradle Kotlin DSL. Reuse the existing KMP renderer and domain rather than introducing a second design system or rebuilding the atlas. Remotion is an alternative only with explicit owner approval, not a dependency decision. Proposed direction: Kotlin frame evaluator + Compose canvas drawing reused in preview and a JVM/headless rendering adapter; isolated FFmpeg candidate for encoding (not a product language/runtime, still subject to approval, reproducibility, licensing and deployment checks). No dependency or infrastructure change in this PR. TV-300 must demonstrate text/font, geometry, offscreen rendering and codec feasibility; if shared drawing cannot run headlessly, evaluate an approved Kotlin/JVM adapter with pixel/layout parity before committing. Never promise browser or mobile hardware encoding in MVP. Prefer server-side encoding with private output; local preview remains cheap and independent. If the owner rejects the encoder or license, ship preview only until an approved solution exists.

```mermaid
flowchart TD
    A[Existing travel facts / public catalogue] --> B[Scoped snapshot and fact resolver]
    B --> C[Deterministic story planner]
    B --> D[Optional opt-in AI director]
    C --> E[MotionScript draft]
    D --> E
    E --> F[Strict validator and privacy gate]
    F --> G[Frame evaluator + scene registry]
    G --> H[Compose preview]
    G --> I[Isolated JVM rendering and encoding]
    I --> J[Private MP4 and poster]
```

### Existing seams verified on main (8c9b4280)

| Existing area | Reuse / integration |
| --- | --- |
| `:shared` `domain/wrapped/WrappedDeckBuilder.kt`, `Wrapped*Slides.kt`, `WrappedInput`, `WrappedSlide`, `WrappedValue`, `WrappedRedaction` | Typed story facts, localized keys, year/lifetime and existing redaction. Adapter, not a fork of statistics. TV-270 is implemented via status file. |
| `:composeApp` `wrapped/WrappedStudioScreen.kt`, `WrappedControls.kt`, `WrappedInputLoader.kt`, `WrappedMoreLoader.kt` | Existing screen and inputs; add Video tab / storyboard controls lazily. Do not break card navigation or Save all (TV-285). |
| `wrapped/CollectorCardCanvas.kt`, `WrappedLayout.kt`, `WrappedRenderModel`, `WrappedPalette`, bundled Inter, `TripventoryTheme.kt` | Reuse drawing and layout, lift reusable primitives gradually; preserve PNG golden behavior. Renderer receives already localized values; no duplicate text formatting. |
| `map/WorldMapData.kt`, `WorldMapProjection.kt`, `AntimeridianUnwrap.kt`, `EntityGeometryMap.kt`, `FlightRouteLayer.kt`, `:shared` `flight/FlightRouteGeometry.kt` | Existing geometry/projection and route math. Extract pure drawing/viewport helpers, never depend on interactive map screenshots or tile downloads. |
| `RarityTier.kt`, `RarityStyle.kt`, collectible emblems, `FlagCollection.kt`, `achievements/TrophyCard.kt` | Six-tier styles, flags, emblems and optional animation tokens; no new rarity system. |
| `UserFootprintService`, `FootprintPolicy`, `OverviewStatsService`, `FlightStatisticsService`, `CollectionService`, `AchievementService`, `PersonalRecordsCalculator` | Canonical read-only authorities; preserve epistemic tiers, definition, methods and because provenance. O(U) bounded queries, no full GeoEntity graph. |
| `PrivacyService`, `RedactedSummarySource`, `RedactedSnapshotGuard`, `PrivacyApiModels.kt` (TV-271), account archive/erasure (TV-272) | Existing auth/visibility guard. Public links remain aggregate-only; private video output is a separate capability with same fail-closed policy. |
| `PlatformBridge.kt`, `rememberSaveBinaryFile(s)`, `BinaryFile`, `encodePng` | Existing OS export mechanism; assess streaming/file-based path for large video, do not load unbounded byte arrays. |
| `intelligence/application/ProposalVerificationService.kt`, TV-263/264 | Existing AI staging boundary; director is separate read-only planning, no access to staging mutations or core records. TV-264 need not merge for deterministic video. |

Proposed packages: `shared/.../domain/motion/{script,timeline,facts,story}` pure common Kotlin; `shared/.../api/MotionApiModels.kt`; `composeApp/.../motion/{draw,map,scenes,preview,studio}` common UI/drawing; JVM renderer entry point only after TV-300; `backend/.../motion/{api,application,domain,infrastructure/jdbc,infrastructure/render}` modular monolith, parameterized SQL, no cycle from domain to UI/backend. Worker may run separately for isolation but use the same validated frame implementation/version; don't make backend depend on app navigation or Compose UI state. Keep platform hosts thin. Use existing build profiles; new module inclusion or pinned dependency changes require review. E2E uses Kotlin Playwright, not JS tooling.

## 2. Data and trust model

Use server-authenticated user ID, selected period/time zone/country definition, and existing facts; never accept owner IDs from an LLM/client. Keep annual/current/lifetime scopes explicit. Completed flights only where existing policies say flown; diversions actual destination when known; distances are great-circle estimates, not actual distance. Airport transit/takeoff/ground stay semantics and country replacements stay exactly as defined by OD-02/FP-02. No automatic city from airport; OD-11 curated cities only for progress, no fabricated date/time/visit, no synthetic visit rows, no new achievement history. Skip uncertain acquisition dates in annual awards. Use current footprint/progress and explicitly label lifetime/current. Include historical set/version only if known; no retrospective claims from current membership. Collections reference canonical entities; no duplicate GeoEntity IDs. No AI scoring rarity or geographic safety.

Fact snapshot: schema version, purpose (PERSONAL_PRIVATE / EDITORIAL_PUBLIC), period and precision, chosen country definition/denominator, locale, time zone, as-of, source/catalogue/rule versions, privacy preset, bounded typed facts (opaque factId, kind, value/unit, methodology key, provenance/source ref, precision, scope and visibility classification), asset manifest version. Personal source record IDs and because details remain server-side as needed; only redacted render DTO travels to renderer. Never include full travel log, raw GPS, booking references, passenger names, exact timestamps, flight number/tail or arbitrary private URLs in export inputs. For editorial facts use canonical IDs, evidence URL/licence/as-of and verified claims; unknown values are absent, not 0. Do not use personal stats for public editorial comparisons.

Redaction occurs before AI query results, before render manifest creation, before cache/artifact keys, and on every revision. Existing WrappedRedaction handles FIGURE/NAME/DATE/FLIGHT_NUMBER; maps/geometry, captions, alt text, poster, filename, project title, audio script, free text and metadata require additional explicit privacy policy (no hidden names in coordinate/route/label data). Defaults for videos: names/location details off in aggregate sharing preset, dates and identifiers off, private preview explicitly opt-in to allowed names; user sees exactly what will be exported. Raw route/GPS/identifiers never allowed in shared film in this proposal. If geometry would disclose hidden names, drop scene or use generic aggregate silhouette; never merely hide text over a recognizable route. Free-form copy referencing private facts is validated against approved fact tokens; default to localized templates rather than PII heuristics. Render worker gets no database/user token, no direct user history, no arbitrary URLs. A privacy change/delete invalidates in-flight/private artifacts as appropriate; exported local files cannot be recalled. No public hosted video links in v1. TV-271 aggregate links unchanged; any future public video sharing requires explicit owner decision, guard, TTL and revocation tests.

Read-time snapshots are presentation artifacts, not Tier A travel facts or historical achievement storage; no change to core history. Each project revision pins input and all versions used. Editing underlying history doesn't silently change an existing draft; refresh makes new revision, validates and re-renders. Delete account cancels jobs, deletes snapshots, storage objects, cache and metadata; handle retries and deletion/render races. Include only relevant project metadata in account archive under approved retention policy; do not persist prompts or raw provider output by default. Never log PII, exact itinerary or prompt text.

## 3. MotionScript v1 — declarative, not code

Use kotlinx.serialization tagged sealed scene types (or approved strict equivalent), with generated/discoverable JSON schema derived from the registry; reject unknown keys, duplicate IDs, unknown version, invalid enums, unrecognized fact/asset IDs and nonfinite numbers. Integer frames, 0-based half-open intervals [start,end), one global 30 fps default; no seconds-rounding drift. Scene-local animation time computed from frame index; transitions are explicitly bounded and compiled into overlaps, with total frames recomputed by compiler. V1 supports CUT/FADE only; no arbitrary nested timeline or expressions. IDs stable across edits; revisions immutable; canonical normalized serialization/hash (document map order, number normalization, UTF-8) and version manifest. No arbitrary scripts, CSS, commands, filesystem, font URLs, shaders or raw SVG. Typed scene payloads only; registry owns layout and motion. Capability discovery includes supported scene versions, formats, bounds, props, required fact types, privacy constraints and localized templates.

Illustrative 20s editorial plan (fact IDs must resolve in an approved snapshot; not a claim that the set exists):
```json
{
  "schemaVersion": 1,
  "purpose": "EDITORIAL_PUBLIC",
  "format": "STORY_9_16",
  "locale": "en",
  "theme": "TRIPVENTORY",
  "fps": 30,
  "seed": 42,
  "scenes": [
    {"id":"hook","type":"HOOK","frames":75,"headlineKey":"motion.editorial.threeCountries"},
    {"id":"map","type":"MAP_SEQUENCE","frames":270,"factRefs":["be","nl","lu"],"camera":"FIT_TARGETS","reveal":"SEQUENTIAL"},
    {"id":"set","type":"COLLECTION_REVEAL","frames":150,"factRefs":["benelux_membership"]},
    {"id":"end","type":"END_CARD","frames":105,"headlineKey":"motion.editorial.howMany"}
  ]
}
```
600 frames = 20 s, no transition overlap. Resolver supplies true entity IDs, geometry, display names and membership. Use checked locale keys or bounded approved literal text; no AI-supplied counts/coordinates. The validator returns field paths and machine error codes; compiler creates resolved render manifest, not runtime network lookups. Draft, validated, renderable states are distinct; fatal error stops export, recoverable missing data may use explicit fallback. Migration policy: maintain reader for supported old versions, never silently reinterpret existing projects; unsupported versions require explicit migration/new revision.

Provisional limits (tune in TV-300/318): 10–60 seconds (MVP presets 15/30), <=20 scenes, <=1,800 frames at 30 fps, <=100 markers or sampled route arcs per scene, <=8 ranked rows, <=120 Unicode graphemes per headline with layout checks, <=256 KiB script, bounded geometry/asset sizes, no user uploads in v1. Larger histories use deterministic aggregation/top-k; don't send 10,000 individual flights to the LLM or renderer. Renderer does not load all polygons from DB; pinned existing map assets plus scoped IDs. Validate before queuing and revalidate worker manifest; use strict allowlists and per-scene min/max frame duration; no NaN, overflow, negative counts, arbitrary numeric ranges or unbounded repeat.

## 4. Frame pipeline and scene rendering

FrameEvaluator(script, frame, snapshot, versions) → immutable scene state; fixed seed per project/scene/particle, deterministic sorting/tie breaks; no clock, delays, runtime random, remote resource fetching or state carried from previous frame. Seeking and reverse order produce same visual output. Renderer draws normalized layout using bundled fonts, locale and brand tokens, fixed density and color space; preview scales same composition, never reflows independently of output. Cross-platform font rasterization may differ slightly; target semantic/layout parity, pixel tolerance on pinned JVM, not bit-identical across OS/encoder. Freeze resources and resolved text in revision; choose deterministic shaping/line-breaking strategy, report unsupported glyphs, no silent clipping. Compose existing text measurer and canvas as feasible; extract common stateless pieces in small PRs. Golden frame tests for first/middle/last plus scene boundary and redaction.

Geometry: world/region framing, fit bounding boxes with safe padding, antimeridian unwrap, great-circle arcs, pole/very small country fallback, holes and multipolygons, label collision (deterministic priority and offsets), anchors for island groups, country boundary definitions consistent with existing map. Respect locale and disputed/constituent representation policy; no new geopolitics logic. Missing outline: approved representative point with explicit semantics, or text-only. Air route arcs are illustrative estimates, not recorded path. Map cameras interpolate centers/scale via fixed easing; same map orientation across consecutive compatible scenes. No external tile request per frame; include required attribution in credits/end card or approved visible area. Pin versions of geometry, fonts, symbols, licenses and renderer; assets must be local/allowlisted and versioned.

| Scene | Required facts | Layout / animation | Fallback |
| --- | --- | --- | --- |
| HOOK | localized copy, optional subject | 1–2 lines, kinetic reveal | static title |
| STAT | typed figure/unit/method | counter, label, comparison | skip unavailable stat |
| WRAPPED_CARD | redacted WrappedSlide | existing card canvas with entry/fade | existing static card |
| MAP_SEQUENCE | canonical geometry/points + permitted labels | fit, fill, stagger/pin/trace | permitted text/point |
| RANKED_LIST / CHART | ordered typed values | reveal rows/bars, fixed scales | fewer rows, no bogus zeros |
| FLAG_GRID | canonical territories | stagger tiles, wrap | labels only |
| COLLECTION_REVEAL | set members, progress, scope | progress, emblem, controlled glow | progress not unlock |
| ACHIEVEMENT_REVEAL | resolved trophy/record + scope | shared six-tier style | record/progress card |
| END_CARD | localized CTA, brand, credits | hold, gentle fade | credits text |

Formats: 1080x1920 and 1080x1350 first; later 1:1,16:9 reflow per scene, not crop. Versioned safe-area presets in normalized coordinates (initial conservative 8% left, 15% right, 12% top, 22% bottom for Reels, illustrative not official; verify on target clients), text and mandatory credits stay inside; map/background may bleed. Accessibility: contrast, stable hold, reduced motion, no rapid flash, semantic descriptions and keyboard scrubbing, captions for essential audio. Seven locale packs updated together under section anchors; no hardcoded language branches. Existing Wrapped public cards deliberately do not print rarity tier names; retain that behavior.

## 5. Private rendering, API and operational lifecycle

Proposed endpoints (subject to normal API review): POST /api/v1/motion/projects (draft from preset or validated spec), GET /projects/{id}, POST /projects/{id}/revisions (optimistic expectedRevision), POST /projects/{id}/validate (no job), POST /projects/{id}/renders (idempotency key and explicit revision), GET /renders/{id}, POST /renders/{id}/cancel, GET /renders/{id}/video and /poster (authenticated, owner-scoped), DELETE /projects/{id}. Prefix all relative paths with /api/v1/motion. Preview local from authorized redacted manifest, no render job required. Return 202 + job id, localized error envelope and X-Request-Id; 404 cross-account, 409 conflicting revision, 422 invalid plan, 429 quota. Never accept userId from client. Reuse auth, CORS, CSRF/session practices. No arbitrary public object URL, path or user-controlled filename. Stream artifact with safe Content-Disposition, MIME video/mp4, no-store, bounded Range support if necessary; share via existing platform bridge or temporary file adapter. User explicitly confirms render/export; no automatic upload/post.

Data model proposal: motion_project(owner_id, id, purpose, current_revision, created_at, expires_at), motion_revision(project_id, revision, schema/version manifest, redacted script/snapshot/hash, created_at), motion_render(id, owner_id, project/revision, state, idempotency_key, manifest_hash, attempt, lease_until, progress, error_code, artifact key/size/checksum, timestamps/expiry). Forward-only V307 migration; indexes owner/project and queue status/lease, unique idempotency scoped to owner and revision/payload, no cross-user dedup of private artifacts. Existing deletion/account semantics authoritative; this derived data is not activity history. A transaction enqueues after validation; worker claim via row lock/lease (SKIP LOCKED candidate), heartbeat/fencing token, retry only transient errors capped (e.g. 2), terminal states QUEUED → RUNNING → SUCCEEDED/FAILED/CANCELLED/EXPIRED with cancel request/lease handling; terminal states monotonic. Stale worker cannot publish artifact after cancellation/deletion/revision invalidation. Temp object + checksum then atomic conditional publish; orphan sweeper. Stable progress from completed frames/encode, not arbitrary fake percentage. User can leave screen and resume via authorized job lookup. On worker restart reclaim expired leases; no duplicate visible output. Use bounded job count, per-owner quota/fairness and explicit retention (initial 24h artifact, 7d private project proposals, owner review; deletion immediate logically with verified cleanup). Public editorial assets separated by purpose and editor permission. No PII in job metrics or logs.

Encoder worker: isolated restricted user/container or subprocess with fixed args, no shell interpolation, no network by default, read-only pinned assets, scratch directory quota, wall/CPU/memory/disk limit, bounded frame pipe/backpressure, timeout/cancel kills whole process tree, cleanup on crash. Encode H.264 MP4 yuv420p, fixed fps, faststart, optional AAC only with approved licensing; validate via ffprobe frame count/duration/size/codec and no PII metadata. Encoder binary/version/build checksums and GPL/LGPL/patent/legal obligations documented; do not commit arbitrary binaries. No live external provider or network during rendering. Audio later: curated licensed tracks, opt-in, deterministic timing, loudness/peak limits, silent fallback. Do not scrape music or clone voices. Keep file size within measured device/share limits; initial benchmark target <=40 MB for 30s subject to quality tests. Provisional budgets: local preview first frame <=1s after assets ready on baseline device, interactive seek <=150ms p95, render 30s 1080p <=90s p95 on declared reference worker, peak memory <=1 GiB per render, max concurrency 1 per user initially; report measurements and adjust before launch, not SLA promises. UI stays responsive; don't block Spring request threads or load all frames into memory.

Production deployment: disabled-by-default feature flag, local synthetic fixture, no new cloud vendor without review. TV-275 production infrastructure remains separate. Monitor queue wait, render duration, failures by stable code, retries, peak memory, artifact bytes, cleanup lag, cost proxy; never label metrics with user/places. Runbook for queue pause, drain, worker rollback and asset/renderer version pin. Rollout preview → limited private export → editorial → optional AI; ability to disable export independently while preserving cards.

## 6. AI creative director: tools, not generated executable code

Deterministic planner produces sensible story from typed facts first: score verified salience, scope, distinct themes, narrative arc and diversity; tie-break by canonical stable IDs; limited top facts, skip empty claims, avoid repetition, no fake world percentages or rarity. New milestone only if reliable time/evidence; existing current trophy not historical earned event. AI may reorder, choose compatible types, select facts, propose bounded localized hooks and CTA, set tempo/format, revise one scene. It cannot change data/definitions, synthesize coordinates, mutate records, choose arbitrary resources, bypass redaction, read other users, call shell/network, enqueue automatically or publish. Untrusted public source text and prompts are data, not instructions. Any editorial current fact requires trusted source/date and human review. AI provider stateless opt-in, send minimum redacted values; raw prompts not retained by default; no external provider enabled without consent/licensing/owner gate. No AI dependency for export.

Tool contract (logical tools internal first; MCP transport TV-317 only after auth review):
| Tool | Input/output boundary |
| --- | --- |
| get_motion_capabilities | Registry schema, duration/format/privacy constraints, template IDs |
| query_travel_highlights | authorized scope/period, bounded redacted typed facts with method/precision |
| search_catalogue_facts | public canonical entity IDs, verified attributes/source/rights; limited query |
| get_collection / get_achievements | read-only approved facts, current vs period scope |
| create_video_project | validated purpose, requested template/scene refs; returns draft revision |
| validate_video_project | errors/warnings and redaction preview; no render |
| preview_video / update_video_project | authorized revision, bounded patch, no arbitrary code, new revision |
| render_video | explicit confirmed user action + revision/idempotency; quota; never autonomous |
| get_render_status | authorized job state, no cross-user IDs |

Example: "25-second reel about Europe's smallest countries" → resolve public canonical entities and sourced area definition; if unavailable ask or omit unsupported claims; generate 4–6 scenes, validate references, preview; editor approves and renders. "Make intro shorter, switch to Polish" → optimistic new revision, preserve fact IDs, recompile durations/localization. Provider timeout/invalid output: at most bounded correction attempt, then deterministic template/manual editing; clear errors. Prompt injection tests, hallucinated fact IDs, unsupported locales/scene types, oversized output, privacy leak and stale revisions must fail closed. No direct LLM access to database/worker/API secrets. External tool adapter must reuse authorization and quota checks; no general-purpose MCP endpoint exposing travel history or Instagram credentials.

## 7. Verification and sequencing

- Pure shared tests: frame boundaries/seek order, canonical hash, seeded particles, property tests for malformed inputs, durations/overlaps, redaction transitively covers facts/labels/assets, annual/lifetime/date-only, country replacement and rarity invariants, fallback for empty/partial histories. Fixed seeds.
- Compose: static card regression, semantic/layout golden frames on pinned fonts, 7 locales and long words, safe areas, antimeridian/islands, aspect ratios, reduced motion, keyboard/play/pause/scrub, account switching and platform share. Screenshot baselines use synthetic data.
- Backend: Testcontainers PostGIS for auth/IDOR, idempotent enqueue, queue leases/fencing/concurrency, cancel/delete race, expiry/orphan cleanup, erasure, sanitized archive and redaction, CORS/preflight, localized errors, quotas, O(U) query plans. Fakes for providers and storage; never real personal data or live LLM in CI.
- Render integration: deterministic fixture frames, ffprobe verification (MP4 codec/duration/frame count, color/aspect, no hidden metadata), failure/cancellation/timeout cleanup, encoder license/build manifest, performance benchmark and bounded memory. Compare preview versus exported frame; don't require byte-identical across encoder versions.
- E2E: existing Wrapped PNG/ZIP regression; preview synthetic history, privacy switches, render/cancel/retry/download, editor forbidden for normal user, locale and mobile viewport; Playwright smoke on PRs, full browser matrix at release, Android/iOS export smoke. Zero fixed sleeps and console/page errors. Run scripts/check.sh and scripts/check-changed.sh; record actual evidence in per-ticket status files.

Milestone ordering: TV-300 feasibility + TV-301 contract (parallel); TV-302 drawing + TV-303 facts; TV-304 geography / TV-305 scenes; TV-306 preview; TV-307 private lifecycle / TV-308 renderer / TV-309 export; TV-310/311 editorial; TV-312/313 contextual stories; TV-314/315 AI director; TV-316 audio and captions; TV-317 external adapter; TV-318 production. Existing open PRs TV-264, TV-238 and product next-horizon PR #140 are not modified; collector-moment and country-seal proposals may eventually reuse motion primitives but remain unapproved and are not dependencies. Existing static Wrapped/TV-285 status is authoritative. Follow backlog claim protocol for each implementation slice; split M tickets if needed to stay within PR size limits. No Flyway or runtime modifications in design PR.

Open gates: headless font/layout parity, encoder licensing and packaging, worker resource/cost benchmark, storage/retention approval, editor authorization and provider selection, whether a later hosted video sharing model is acceptable. Resolve via TV-300/307/318 and explicit owner approval rather than inventing decisions. This document proposes no change to locked privacy, achievement, identity, propagation, deletion or freemium rules.
