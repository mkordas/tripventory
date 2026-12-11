# Tripventory Motion Studio — product specification

Status: proposed roadmap (TV-299); no new runtime functionality is shipped by this document. See [architecture](../architecture/MOTION_ENGINE.md) and [execution backlog E8](../implementation/NEXT_BACKLOG.md#e8---motion-engine-video-wrapped-and-ai-directed-editorial-stories).

## Product promise

**Collect the world. Tell its story.** A verified travel fact becomes footprint, collection progress, rarity, trophy, insight and eventually a shareable story without duplicate data entry. Motion Studio turns Tripventory's own maps, figures and design into polished short films. It is not a general video editor or a generative video model. AI directs existing scenes; Tripventory owns the facts, layout, motion, brand and rendering. Existing Wrapped still cards stay free and intact (OD-10); do not introduce pricing or change locked domain rules here.

Two equally important audiences:
- **Traveller:** a year/lifetime Wrapped, a selected journey recap, new country, collection completion, personal record, rare airport or trophy, optionally as a video. A user with ten flights deserves a compelling story just as much as one with 1,000.
- **Tripventory editorial team:** geography/aviation explainers, country sets, challenges, maps, comparisons, product walkthroughs and multilingual social reels based on verified public catalogue data. Never mix private traveller records into editorial mode.

Reference inspiration: a vertical airport-information reel with a short text hook, animated visual comparison, successive map pins, explanatory cards and a final engagement question. Recreate the storytelling grammar, not another app's artwork, brand or time-sensitive claims. No need for generated images or footage. Public educational reels may be made without a personal account history; access to authoring is editor-only initially.

## Experience and entry points

Keep Achievements > Wrapped Studio as the initial home; TV-270 and TV-285 already provide period, 9:16/4:5 cards, redaction and PNG/ZIP/share. Add Video beside Cards; default to a curated deterministic template (no AI, no prompt needed). User chooses year/lifetime, format, theme, length, privacy and optional highlights. Preview immediately, play/pause/scrub, inspect all scenes, switch redaction, then explicitly export. A compact render progress panel supports cancel/retry and saving/sharing; it never blocks normal navigation. Web downloads, Android/iOS native share sheets. Offline: retain existing cards and locally available preview; server export clearly requires connection. No claim that saved MP4 can be revoked.

Later add Create a story inside Studio: presets plus a prompt, period or explicit selection, safe-area preview and editable storyboard (reorder/delete/replace scene, edit copy, localize, undo). AI is optional and user-initiated per generation; deterministic templates remain when provider fails. Scope/consent shown before sending anything. No arbitrary timeline editor, keyframe UI, camera controls or new top-level route at MVP. A future editorial entry is role-gated; public-facing videos don't require AI or login to view a downloaded MP4.

Contextual entry points after export is stable: collection completion, entity card, achievement cabinet, post-import World Reveal, personal records. They invoke the same project template with explicit share action. No automatic social posting, no recording of real app screenshots containing private data, no mandatory Trip parent. A recap can select a date range and existing independent activities; unknown dates never get a fake order.

## Motion language

Visual direction is the existing Tripventory design: bundled Inter, existing Wrapped palettes, shared rarity and emblems, consistent map geography, refined dark/light variants where suitable. Collector moments can feel premium, but public captions explain the accomplishment in everyday language rather than assuming familiarity with internal tier names. Use six rarity levels Common, Uncommon, Rare, Epic, Legendary, Mythic; Vaulted is a distinct historic airport status, not a seventh tier. Do not equate danger with rarity. No glows over every element, no invented neon palette unrelated to the app, no fireworks for routine events.

One dominant visual idea per scene; readable headline, meaningful hierarchy, short units, clear transitions and a strong first two seconds. Use map continuity across scenes, purposeful motion, responsive labels and sufficient hold time. Default no sound in app; optional licensed audio in exported films later. Reduced motion disables particles, zoom and large movement in previews and can produce a gentle fade/static variant. Avoid flashing, excessive zoom, motion sickness and rapid unreadable text.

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
| 7–13 | MapSequence | 18 new countries only if first qualifying visits are provable; otherwise countries visited in period |
| 13–19 | Collector | Rarest qualifying airport from canonical tier; explain category or trait, not an invented percentile |
| 19–25 | Collection/record | Best proven period highlight; fall back to distance or current lifetime progress clearly labeled |
| 25–30 | EndCard | World progress with explicitly named country definition and brand |

A lifetime deck can show current collection progress or trophies without acquisition dates; annual decks cannot silently present those as earned that year. Never equate flight count with country visits. Data scarcity yields a shorter coherent story rather than filler or fabricated figures.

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

Release A (TV-301–306, TV-312, TV-321–323; TV-300 feasibility independent): within existing Studio, 15/30s preview from actual local/demo Wrapped; scrub to any frame; same redaction and stable visible stats; empty/small/large histories, dateline/islands, seven locales; original cards unchanged.
Release B (TV-300 approval, TV-320, TV-307–311, TV-318 core gate): owner-scoped MP4 end-to-end from Studio, poster/download/share, reliable cancellation and erasure; editorial Benelux and airport comparison reels with source/credit proof, no private inputs.
Release C (TV-313–317, TV-319 advanced gate): contextual highlights, optional AI drafts/revisions, caption/audio options, tool adapter and production hardening. Do not gate deterministic Wrapped on external AI or editorial access.

Measure time to first preview, render success/cancel/failure, export completion, latency/cost, voluntary share action (not actual posting), repeat creation and opt-in aggregate usage. No tracking raw prompts, destinations, precise dates, GPS or private film contents in analytics. Set launch targets using TV-300 measurements; see architecture for provisional budgets. User satisfaction matters more than number of animations. Never claim growth, virality or render performance until measured.

## Non-goals / owner decisions required

No generative video/image dependency, CapCut competitor, public gallery, auto social publication, location-based surveillance, new travel mutation semantics, new city visibility policy, new pricing, third-party uploads by default or broad public sharing. Kotlin-only product workflow stays mandatory; renderer/encoder dependencies, codec/license and infrastructure decisions require owner review. Public hosted video links are deferred; existing revocable aggregate snapshots (TV-271) are not a permission to serve arbitrary MP4s.
