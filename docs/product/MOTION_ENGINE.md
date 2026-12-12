# Tripventory Motion Studio — product specification

> **Current owner decision (2026-12-12):** [Local motion export contract](../architecture/MOTION_LOCAL_EXPORT.md) and OD-16–24 supersede older proposals below for server rendering, mobile export, 1080p/30 output, retention, internal AI, audio and editorial role. Android/iOS are vector playback only; desktop local 4K/60 silent MP4; optional browser encoding separately qualified. No cloud rendering or paid Motion AI. Historical design details not in conflict remain applicable.

Status: proposed roadmap (TV-500); no new runtime functionality is shipped by this document. See [architecture](../architecture/MOTION_ENGINE.md) and [execution backlog E8](../implementation/NEXT_BACKLOG.md#e8---motion-engine-video-wrapped-and-ai-directed-editorial-stories).

For topic-only external AI authoring, see [Motion Creator contract](../architecture/MOTION_CREATOR_CONTRACT.md) (TV-525–533). Editors can import a complete script, review source-backed claims, play live vectors and explicitly export MP4 without enabling the in-app AI provider or MCP. No new consumer navigation. Motion Doctor (TV-532–533) checks imported scripts, layout, readability, timing and export readiness, shows actionable findings and offers a machine-readable repair report for external AI. The editor reviews and applies corrections explicitly; no automatic AI calls or export.

## Product promise

**Collect the world. Tell its story.** A verified travel fact becomes footprint, collection progress, rarity, trophy, insight and eventually a shareable story without duplicate data entry. Motion Studio turns Tripventory's own maps, figures and design into polished short films. It is not a general video editor or a generative video model. AI directs existing scenes; Tripventory owns the facts, layout, motion, brand and rendering. Existing Wrapped still cards stay free and intact (OD-10); do not introduce pricing or change locked domain rules here.

One collector experience and a separate internal production use of the same engine (not two consumer products):
- **Traveller:** a year/lifetime Wrapped, a selected journey recap, new country, collection completion, personal record, rare airport or trophy, optionally as a video. A user with ten flights deserves a compelling story just as much as one with 1,000.
- **Tripventory editorial team:** geography/aviation explainers, country sets, challenges, maps, comparisons, product walkthroughs and multilingual social reels based on verified public catalogue data. Never mix private traveller records into editorial mode.

Reference inspiration: a vertical airport-information reel with a short text hook, animated visual comparison, successive map pins, explanatory cards and a final engagement question. Recreate the storytelling grammar, not another app's artwork, brand or time-sensitive claims. No need for generated images or footage. Public educational reels may be made without a personal account history; access to authoring is editor-only initially.

## Experience and entry points

Keep **Achievements > Travel Wrapped** as the single consumer home; `WrappedOpenBanner` already opens `WrappedStudioScreen` inside Achievements (no separate route). TV-270/285 provide period, 9:16/4:5, privacy and PNG/ZIP/share. Add Cards / Video using the existing Material 3 control vocabulary; Cards remains default. Retain one year/lifetime and format selection, one preview, one set of privacy controls with explicit stricter video defaults. First video is generated deterministically from the selected scope with no prompt, theme picker, or setup wizard. Default 15s for a short story, 30s where evidence supports it; no invented filler. Play/pause/scrub, scene summary, optional safe-area overlay, and Save video / Share video only once export is available. Additional style/length options remain secondary. A compact render progress panel supports cancel/retry and saving/sharing; it never blocks normal navigation. Web downloads, Android/iOS native share sheets. Offline: retain existing cards and locally available preview; server export clearly requires connection. No claim that saved MP4 can be revoked.

Later add an optional **Create a story** action inside the existing Wrapped/Collector Studio (NH-24 proposal, not a second destination or a compulsory rename). Use a few travel-specific suggestions (My year, My world, A collection, A journey), current selection, a prompt and a compact ordered story outline (reorder/delete/replace, bounded copy edits, localize, undo). No empty generic chat page, asset bin, multitrack editor, or style/animation catalogue exposed to users. AI is optional and user-initiated per generation; deterministic templates remain when provider fails. Scope/consent shown before sending anything. No arbitrary timeline editor, keyframe UI, camera controls or new top-level route at MVP. A future editorial entry is role-gated; public-facing videos don't require AI or login to view a downloaded MP4.

Contextual entry points after export is stable: collection completion, entity card, achievement cabinet, post-import World Reveal, personal records. They invoke the same project template with explicit share action. No automatic social posting, no recording of real app screenshots containing private data, no mandatory Trip parent. A recap can select a date range and existing independent activities; unknown dates never get a fake order. Every entered date uses existing tap-only `WhenPicker`/`StepDateRangeField` (OD-15), not typed dates, a new date dialog or a compulsory Trip parent.

### Native entry points and story presets

All entry points open the same Wrapped/Collector Studio in context with a typed preset and the existing back navigation. Do not scatter export buttons across every tile; add a secondary Share/Create video action only on useful, populated surfaces, never on a planned/unconfirmed result. Preserve origin selection, scroll and filters when returning. Core MVP uses the first row; TV-519 adds only the supported contextual rows with canonical read adapters. Future NH proposals are adapters, not dependencies or implied shipped features.

| Current surface / existing source | Natural story | Behaviour |
| --- | --- | --- |
| Achievements → `WrappedOpenBanner` / `WrappedStudioScreen` | My year / My world | Selected year or lifetime; reuse deck, statistic order, labels and formats; no separate login, editing page or video history gallery. |
| Overview → `DashboardOverviewPanel`, `OverviewEraScrubber` (TV-278) | My world / Time Machine (NH-17/18) | Share the same country lens and selected scope. Time Machine is a later cumulative atlas adapter, NOT a single-year Wrapped: known years in order, undated separate, no import-date chronology. No new map or scrubber. |
| Explore → `EntityDetailPage`, collection/set progress (TV-213/234/284) | A place / A collection | Entity already collected or approved set progress; use current status, actual category, flag/emblem and evidence. No fictional completion. Public unvisited topic stays editorial, not personal. |
| Explore → `AttractionAchievementChecklist` (TV-238) | A confirmed experience | Separate confirmed checklist item from a visit, e.g. Matterhorn seen/visited versus summit achieved; never imply summit, observed altitude, route or side from catalogue pin. Undo/withdrawal removes eligibility; optional observation date remains unknown unless recorded. |
| Achievements → `TrophyCard`, Rarity Vault / personal records (TV-242/243/280) | A trophy / A personal record | Confirmed canonical state, TP/rank only as exposed by existing policy; evidence not a new award. Unknown trophy date means current/lifetime, not this year. |
| Flights / Road Trips → existing detail / `LifeLogbookPanel` | A journey | Explicit completed selection/period, separate air / estimated stop / GPS distances with their own methods; no exact personal itinerary, no new route planner, no GPS trace in shared video. |
| Import → `WorldRevealModal` (TV-255) | Your world, reconstructed | Only after existing confirmation and coherent attributed delta; quiet secondary share action after result, never autoplay, force a modal or queue a render. If no comparable baseline, current summary only. |
| Internal authorized editorial entry | Atlas story / Airport story | Reuse Explore's canonical catalogue and localized names; separate public-only fact scope and editorial approval. Hidden from normal consumer navigation; never read user's travel log. |

Later only if their own proposals ship: Field Notes (NH-21) uses a known-month recap, distinguishing travel date from newly added historical memories; Travel DNA (NH-13/14) uses approved factual facets, not LLM personality classification; Country Seals, Worldmark and Lost to Time reuse their actual canonical approved results. No new points, collection definitions, awards or onboarding requirements introduced by Motion.

## Motion language

Visual direction is the existing Tripventory design, with an explicit distinction between app chrome and exported art. `TripventoryTheme` owns Material 3 controls, typography/shapes and light/dark (primary #315CFF / #9AAEFF, secondary #008F7A / #65DCC5); `WrappedFilterCard` uses 18dp rounded surface and outline, `WrappedChip` uses pill controls, `WrappedOpenBanner` already has teal-to-blue gradient. Keep these; don't introduce a parallel video-editor theme. Export uses bundled Inter Medium/Bold/ExtraBold, tabular figures, `WrappedPalette` per slide, existing brand and reusable `StatIcons`/`TripventoryIcons`, flags and emblems. Existing neutral Wrapped palettes intentionally exclude pink/magenta and omit tier labels: preserve that for public statistics. In actual collector-specific in-app/reveal visuals, use `RarityTier.accent()` exactly (Common slate, Uncommon green, Rare blue, Epic purple, Legendary gold, Mythic magenta); no new colors or fabricated tier ranks. Existing light/dark UI setting does not silently recolor an already selected export palette. Collector moments can feel premium, but public captions explain the accomplishment in everyday language rather than assuming familiarity with internal tier names. Use six rarity levels Common, Uncommon, Rare, Epic, Legendary, Mythic; Vaulted is a distinct historic airport status, not a seventh tier. Do not equate danger with rarity. No glows over every element, no invented neon palette unrelated to the app, no fireworks for routine events.

Each video should look like the current passport, flag shelf, map, Wrapped card or collector emblem has come to life, not a stock Reels template. Use the same asset IDs, hierarchy, localization and map conventions; no new logo or flag emoji substitute where a bundled vector exists. One dominant visual idea per scene; readable headline, meaningful hierarchy, short units, clear transitions and a strong first two seconds. Use map continuity across scenes, purposeful motion, responsive labels and sufficient hold time. Default no sound in app; optional licensed audio in exported films later. Reduced motion disables particles, zoom and large movement in previews and can produce a gentle fade/static variant. Avoid flashing, excessive zoom, motion sickness and rapid unreadable text.

### In-app reward versus video reward

Share visual tokens and deterministic motion math, not a heavyweight video renderer in the app's celebration flow. Align with the merged [Collector’s Moment proposal](NEXT_HORIZON_COLLECTORS_MOMENT.md): inline 120–180 ms for single entity, 280–350 ms for one trophy, 450–550 ms for 2–5 unlocks, 600–700 ms for larger batches; controls usable immediately, static for background sync/correction/restore/reduced motion. On historical import with 20 attributable discoveries, show ONE dismissible summary, up to five preview emblems, and a user-driven browse-all grid. No delta claim without comparable before/after state and attributable operation ID. No twenty sequential pop-ups, no sound, no replay after recomposition/restart, no automatic video render. Confirmed facts only; unconfirmed imports do not silently become achievements. If changes invalidate progress, reflect current data without presenting a new reward. TV-255 remains the authority for import semantics. Motion work must not alter achievement rules (owner approval required for any rule change).

## Scene grammar and roadmap catalogue

MVP types: Hook (short kinetic headline); Stat (count-up, comparison); WrappedCard (existing card bridge); MapSequence (world/region fit, fill, pin, route trace); RankedList/Chart (existing rank/bar data); FlagGrid; CollectionProgress/Reveal; AchievementReveal; EndCard/CTA. Some share implementation primitives; each has a typed prop schema, duration limits, supported formats, privacy classification, localization contract, empty/overflow fallback and preview sample.

Later: globe rotation (only if renderer benchmark supports it), editorial before/after, distance perspective, timeline/era, rarity vault, airport/aircraft shelf, place gallery using licensed assets only, record reveal, compass/extremes, geographic comparison, product feature illustration, map morph, multi-scene continuous camera, optional music/caption sync. Build 10 excellent core types before adding 30 mediocre templates. All scene types must be independently reusable; no hardcoded Benelux or airport-specific movie.

Motion primitives: fixed frame easing, spring/pop, stagger, glow, count-up, path trace, fill, pan/zoom, text reveal, crossfade, shimmer, seeded starburst. User cannot inject arbitrary code, CSS, shaders, remote images or fonts. Layout and accessibility are renderer-owned.

## Reference storyboards

### 30-second Wrapped (illustrative values, not real user data)
| Seconds | Scene | Data and direction |
| --- | --- | --- |
| 0–3 | Hook | "Your year in motion" over a subtle map |
| 3–7 | Stat | 124 completed flight segments, not planned/import-pending |
| 7–13 | MapSequence | 18 countries only if qualifying period facts and geometry are provable; otherwise use a supported annual flight/landmark chart. `lastVisitedOn` is not first visit or complete annual history. |
| 13–19 | Collector | Rarest qualifying airport from canonical tier; explain category or trait, not an invented percentile |
| 19–25 | Collection/record | Best proven period highlight; fall back to distance or current lifetime progress clearly labeled |
| 25–30 | EndCard | World progress with explicitly named country definition and brand |

A lifetime deck can show current collection progress or trophies without acquisition dates; annual decks cannot silently present those as earned that year. The existing Wrapped country/set/trophy slides are lifetime-only; keep that fallback until an authoritative period projection actually supports the statement. A local cache miss is unknown, not zero. Avoid claiming all travel is recorded. Do not count Explorer Rank if the existing feature flag is disabled (OD-14 proposed); TP and its breakdown come only from the canonical response. Never equate flight count with country visits. Data scarcity yields a shorter coherent story rather than filler or fabricated figures.

### 20-second editorial: Benelux
0–2.5 hook "Three countries. One collection."; 2.5–11.5 zoom Europe, fit Belgium/Netherlands/Luxembourg, reveal canonical shapes and localized labels; 11.5–16.5 show set membership and illustrative progress explicitly marked as example (or simply 3 countries); 16.5–20 CTA "How many have you visited?" and brand. If a curated Benelux set is absent, use verified public entity references rather than inventing a system set or user achievement.

### 15-second contextual milestone
0–2 hook, 2–7 relevant map/collection, 7–12 verified trophy or record, 12–15 end card. No exact travel dates by default. A user with no eligible trophy gets a truthful progress story, not a pretend unlock.

### Editorial comparison fixture
Compare two sourced airport attributes (e.g., elevation), with labels, unit and source as of date. Map pins arrive sequentially; comparison card; question CTA. Do not use the reference reel's liquid/security rules unless independently verified from current official sources and manually approved. Current rules, records and rankings require explicit source/date/scope, not LLM recall.

## Outputs and editorial operations

MVP video 1080x1920 (9:16), 1080x1350 (4:5), 30 fps MP4 H.264; 1:1 and 16:9 later once responsive layouts are verified. Preview can use lower resolution without changing composition. Export poster PNG and optionally caption/credits text; later licensed music/SFX, caption track/SRT and cover customization. Social platform overlays vary: use versioned conservative safe-zone presets, user-previewable, not guaranteed platform pixel rules. Maintain high contrast and 7 locales (en/pl/de/es/fr/it/pt); use existing UiStrings and locale formatting. Don't put mandatory attribution under social controls.

Editorial workflow: choose public topic → fetch source-backed facts → choose storyboard → validate → preview → human review facts, copy, license and pronunciation if applicable → export video, poster and description → human publishes. AI may suggest hooks/copy and translate, but never invent geography, counts, current rules, or affiliations. No auto publishing or Instagram login in roadmap. Reuse one validated story with localized copy, preserving facts and source references.

## Acceptance and success measures

Release A (TV-502–511; TV-501 feasibility independent): within existing Studio, 15/30s preview from actual local/demo Wrapped; scrub to any frame; same redaction and stable visible stats; empty/small/large histories, dateline/islands, seven locales; original cards unchanged.
Release B (TV-501 approval, TV-512–518): owner-scoped MP4 end-to-end from Studio, poster/download/share, reliable cancellation and erasure; editorial Benelux and airport comparison reels with source/credit proof, no private inputs.
Release C (TV-519–524): contextual highlights, optional AI drafts/revisions, caption/audio options, tool adapter and production hardening. Do not gate deterministic Wrapped on external AI or editorial access.

Measure preview latency in local benchmark/usability tests, server render success/cancel/failure, queue/encode latency and resource cost through existing backend-only PII-free Micrometer metrics (OP-02). No client analytics, share tracking, repeat-user tracking, telemetry SDK or user/destination labels without a separate owner decision. No logging raw prompts, routes, precise dates, GPS or film contents. Set launch targets using TV-501 measurements; see architecture for provisional budgets. User satisfaction matters more than number of animations. Never claim growth, virality or render performance until measured.

## Non-goals / owner decisions required

No generative video/image dependency, CapCut competitor, sixth navigation destination, separate consumer Studio app, public gallery, generic chatbot, auto social publication, location-based surveillance, new travel mutation semantics, new city visibility policy, new pricing, third-party uploads by default or broad public sharing. Kotlin-only product workflow stays mandatory; renderer/encoder dependencies, codec/license and infrastructure decisions require owner review. Public hosted video links are deferred; existing revocable aggregate snapshots (TV-271) are not a permission to serve arbitrary MP4s.
