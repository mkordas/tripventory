# Tripventory semantic design system

Binding supplement to [Product Principles §5](PRODUCT_PRINCIPLES.md#5-premium-coherent-ui-mandatory). One dark-only Material 3 design system across Android, iOS and Web. Reuse the theme and established components; do not build a parallel UI toolkit.

| Role | Token | Meaning |
|---|---|---|
| Background | `#101522` | App canvas |
| Surface | `#202A3C` | Cards and meaningful content groups |
| Brand | `#879CF3` | Navigation, primary actions, links and selection |
| Success | `#48B591` | Confirmed visit, completed operation or confirmed observation |
| Achievement | `#DEB878` | Earned milestones and exceptional accomplishments |
| Warning | `#FFB96D` | Caution or incomplete/uncertain result |
| Error | Material error | Failure or destructive action |
| Metadata | onSurfaceVariant | Supporting facts and inactive information |

Use `TripventoryTheme.kt` and `TripventorySemanticColors`. Secondary is a quiet blue-neutral interaction role, not success. Keep action color blue before confirmation (including Mark visited); green only for authoritative confirmed state, never for a prediction, filter selection or pending write. Use an icon or text as well as color. Gold is not a default filter, rank or membership color. Existing map/data visualization and independent export palettes have their own legitimate semantics. `RarityTier.accent()` remains independent; never remap its six colors to success or achievement or change TP.

## Component vocabulary

- App icon: the location pin framing an alpine sunrise. The master is [app-icon.svg](app-icon.svg); Android, iOS and web icons derive from it. The favicon is a simplified cut for small sizes, so update every platform together.
- Cards: default theme medium (16 dp), large hero (22 dp), neutral surfaces. Use elevation/container roles and 4/8 dp rhythm; avoid gratuitous nested cards, color floods, gradients and borders. Rarity is a restrained accent, not the entire background.
- Actions: reuse ActionPill and Material buttons, one clear primary action; disabled, focus, hover and pressed states remain discernible. Filter selection uses brand or tonal blue, with explicit selected semantics.
- References: reuse PromptSentence, PlaceChip, AirportChipDialog, SightChipDialog and canonical entity identity. Rounded clickable IATA codes and known place names open the corresponding entity; rarity tint may be secondary. Never infer identity from text. Preserve localized wrapping and keyboard behavior.
- Headings and labels: theme typography; one clear title, smaller section headings, muted metadata, tabular metrics; don't give every fact a colored pill.
- Icons: shared TripventoryIcons/StatIcons and collectible art; no feature-specific icon family. Informational icons are neutral by default.
- All changed components retain functionality, 48 dp default targets, AA contrast, non-color cues, 200% text and seven-locale layout. Inspect actual current mobile and desktop CI captures; green functional CI is not visual approval.

## Viewport, dp budget and text scaling

- **Modern phone target (`390–412 dp`):** Design mobile-first at **`390 dp`** (iPhone 14/15/16 `390–393 pt`, 16 Pro `402 pt`, Pixel 8/9 & Galaxy S24/S25 `412 dp`; large phones `430–440 dp`).
- **Minimum supported phone floor (`360 dp`):** Verify **`360 dp`** (compact Androids, Material 3 Compact `< 600 dp`, foldable cover screens, iOS Display Zoom). Do **not** design or compromise layouts for obsolete `< 320 dp` screens.
- **Wide/desktop recomposition (`>= 600 dp` / `>= 840 dp`):** Recompose intentionally into multi-column bento grids or side panels; never stretch a phone column or shrink desktop.
- **Inner container width & `fontScale` budget (Compose `BoxWithConstraints`):**
  - Nested horizontal padding shrinks available component width sharply: e.g. page padding (`32 dp`) + section card (`32 dp`) + inner chart card (`24 dp`) = `88 dp`, leaving only **`302 dp`** inside a `390 dp` phone (and **`272 dp`** on `360 dp`).
  - Keep nested horizontal chrome lean on mobile (avoid 3+ nested padded surfaces; keep total horizontal chrome tight around charts and dense grids).
  - Drive layout density from `effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)`. This lets a `390 dp` phone with modest OS text scaling (`1.2–1.3×`, ~`230–250 dp` effective inner width) retain sleek primary charts (e.g. a single-row 12-month strip), while **`200%` (`2.0×`) accessibility zoom** cleanly drops to a multi-row fallback (`6×2` or stacked rows) without clipping or horizontal overflow.
- **Touch targets vs. visual chrome:** Preserve **`48 dp`** accessible touch ergonomics and clearance above fixed bottom nav/action bars on phones, while keeping visual pills/controls slim (e.g. `32–36 dp` visual height with comfortable hit area/spacing) so mobile screens don't look bloated.

## Minimum look bar (rejection criteria)

A screen fails visual review (even when functional CI is green) if it exhibits any of these:

- **Raw data / CRUD dumps:** Unformatted key-value lists, repeated text headings, or wall-of-text summaries where a visual chart, scale, or icon-led tile communicates faster.
- **ASCII pseudo-markers:** Text glyphs like `+`, `-`, `–`, `!`, `•`, `[OK]`, or `***` used as status/polarity indicators. Communicate state via semantic color + icon, bar height/fill, diagonal hatch, or discrete signal pips instead.
- **Free-text boxes for coarse display/filters:** Manual `OutlinedTextField` inputs (e.g. numeric budget + currency text boxes) where a read-only visual marker/barometer (`$0`, `<$10`, `$10–30`, `$30+`) or compact selector is clearer, faster, and immune to wrapped-label border-notch bugs. Do not add budget/time-limit input forms or affordability judgments when a screen only needs to present verified cost and duration clearly.
- **Bloated mobile chrome:** Oversized `FilterChip` walls, giant buttons, or 4–5 stacked separate bordered accordion cards on phones.
- **Layout & Compose Web defects:** Clipped or colliding text, bottom-bar occlusion on phones, missing `LocalFocusManager.current.clearFocus(force = true)` before removing/collapsing tapped nodes, or wrapping `BoxWithConstraints` inside `IntrinsicSize.Min` (Compose runtime crash).
- **Fabricated precision or palette drift:** Invented scores/probabilities/clock hours, light-theme regressions, neon color floods, or per-feature color/icon systems.

## Premium craft and visualization patterns

Reference techniques proven in Place Experience Intelligence ([`ExperienceVisitVisuals.kt`](../../composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/ExperienceVisitVisuals.kt), [`ExperienceTelemetryCharts.kt`](../../composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/ExperienceTelemetryCharts.kt), [`SightScoreProfile.kt`](../../composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/SightScoreProfile.kt), [`ExperiencePlanningTools.kt`](../../composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/ExperiencePlanningTools.kt)):

- **Custom Compose `Canvas` charts over text tables:**
  - *12-Month Spectrum:* Single-row 12-pillar chart on both phone and desktop (1-letter month initials below `360 dp` inner width, 3-letter names on wide), subtle calibration gridlines, vertical gradient fills, diagonal hatch on caution/avoid bars (non-color cue), and compact header range micro-pills (`Apr–Jun`).
  - *Diurnal Solar Arc:* Smooth horizon curve with soft atmospheric fill underneath, baseline, glowing phase nodes (dawn → morning → golden hour → night), and a luminous pointed wayfinder at every recommended qualitative phase (including a glowing early-morning rising slope band for `OPENING`, without implying a fixed clock hour); `ANY` highlights the whole arc.
  - *24-Hour Chronograph Ruler:* Continuous twilight → daylight → dusk → night gradient rail with crisp tick marks (`00 / 06 / 12 / 18 / 24`) and glowing verified time-window pills (only for real clock intervals; never fabricate hours for `OPENING`/`ANY`).
  - *Multi-Axis Radar & Sparklines:* Prominent translucent, faceted 5-axis radar polygon with softly luminous color-matched vertices and dimension bars; numbered axes and adjacent labeled rows retain a non-color mapping. On detail screens it is a shallow cut crystal ([`ScoreRadar.kt`](../../composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/ScoreRadar.kt)) drawn as a small projected mesh on the normal `Canvas`: the exact values lie in the grid plane, height is decoration only, the camera is read only while drawing, and nothing runs at rest. It turns, magnifies and resets inline without taking vertical scrolling; click-to-focus and tab focus support arrows, +/− and Home; do not capture browser shortcuts. Fit the full mesh and outer vertex halos, not just the grid. Reuse the shared foreground lifecycle to cancel settling when backgrounded; cache projection across zoom-only frames. Very small layouts keep the flat drawing without interactive listeners or a graphics layer. Interactive 3D surfaces share the existing platform reduced-motion preference and foreground lifecycle, focus and input ownership conventions; use a feature-specific camera and renderer (tiny radar mesh vs geographic globe/shaders), never a second generic graphics engine. Give the radar the full compact width, with criteria below, and align chart and criteria side by side on wide layouts; ultra-compact mini sparklines inside list cards.
  - *Bento Telemetry Tiles:* Pair exact tabular numbers with calibrated duration gauges (hour ticks, soft halo, gradient span, bright endpoint caps), qualitative reliability tiles (no synthetic numeric score), 4-bar severity indicators with explicit tier text, and a custom `Canvas` exact-USD price barometer (4 tier segments `$0 · <$10 · $10–30 · $30+` with luminous exact position dot/range).
- **Compact, cohesive controls:**
  - *Slim capsule pills* (`RoundedCornerShape(50)`, `10–12 dp` horizontal / `6–7 dp` vertical padding, `14 dp` icon, `labelMedium` text, subtle hairline border) for multi-select tags/interests instead of heavy Material chips.
  - *Segmented control bars* (one `surfaceContainerHigh` pill container, brand-tinted active segment) for genuine mutually exclusive view/mode switches — not for unnecessary price/time limit inputs.
  - *Unified collapsible drawer groups* (one `Surface` container with `HorizontalDivider` rows: icon + label + summary chip + chevron) instead of stacked separate expander cards.
- **Discipline & maintainability:**
  - Layered dark depth (`#101522` canvas → `surfaceContainerLow` → `surfaceContainer` → `surfaceContainerHigh`) with restrained semantic accents.
  - Keep every `.kt` file `< 48 KB` by splitting chart/telemetry/control primitives cleanly; use whole-token matching (`split('_')`) for semantic icon mapping; preserve concise gender-neutral 7-locale parity (`de, en, es, fr, it, pl, pt`).
  - Always verify actual mobile (`390 px`) and desktop CI screenshots for every changed UI state, not just static builds.

When touching an existing feature, migrate conflicting color roles and reuse existing components within scope. The initial palette migration is not a claim that every legacy component has been visually audited.

## Interactive 3D surfaces — shared rendering contract

- **One Compose rendering policy, specialist renderers.** Reuse the platform's Canvas/Skia path and existing lifecycle; the inline score radar uses a small projected mesh and the globe uses geographic geometry, optional shaders and imagery. Do not copy meshes, camera models or introduce a generic second graphics engine just to share policy.
- **Motion and lifecycle.** Use `rememberMotionAppLifecycle()` / `MotionForegroundState` (including sticky pause generation) and one `platformPrefersReducedMotion()` probe plus Compose motion scale. Read the non-observable preference when automatic motion starts. Retire active motion, inertia and in-flight gestures on backgrounding/detach, including background/resume between frames. Do not run idle or hidden frame clocks. On return, preserve free pose, use the latest legitimate live target and keep explicit replay paused until the user plays it again.
- **Input/accessibility.** Keep visible keyboard focus and click-to-focus, usable touch/keyboard alternatives, and native Ctrl/Cmd/Alt keyboard shortcuts. Inline surfaces must preserve parent scrolling; a dedicated map/globe may own its normal wheel/drag gestures. Reduced motion must not prevent deliberate manual orientation or factual data updates.
- **Invalidation and resources.** Read transient camera/pose in the drawing layer; do not recompose neighbouring content for camera-only motion. Cache geometry/film calculations by their true input keys and suppress unnecessary idle work. A deterministic replay may update its timeline and telemetry. Release surface-owned imagery/graphics resources with the surface; bounded immutable shared geometry may be cached. Do not introduce a full offscreen render target merely to share an interface.
- **Adaptive detail and evidence.** Sample actual positive foreground frame intervals (including slow frames); reset partial timing windows at real lifecycle discontinuities. Never degrade truthful data or the resting detail. Test idle/no-neighbour recomposition, foreground transitions, interaction, reduced motion and resource lifetime. Report warmed p50/p95/p99, sample counts, viewport, rendering path and comparison baseline; keep CPU diagnostic, browser frame pacing and physical-device GPU evidence distinct. Feature-specific budgets and fallbacks remain separate and must not be inferred from another renderer.
