<!-- Title: <type>(<scope>): <summary> (TV-xxx) -->
## What you can try
<!-- Plain language, from the user's side, no jargon. What can I click / see / do now, and where? What changed on existing screens? What is NOT visible yet, and which TV-xxx items add the missing UI? Quick manual test steps. If nothing is user-visible, say so and name the ticket that will expose it. -->

## Screenshots / visual preview
<!-- Required for every UI change. Embed actual rendered images directly in the PR body (not just artifact links). Put the main user-facing change first; use synthetic/demo data only. Replace commented examples with real evidence; remove irrelevant sections. For backend-only PRs explain N/A. -->
<!--
**Before / After** (same viewport, theme, locale and fixture)
| Before | After |
| --- | --- |
| ![Existing UI, light theme, desktop](BEFORE_IMAGE_URL) | ![Updated UI, light theme, desktop](AFTER_IMAGE_URL) |

**Mobile / Desktop** (new or substantially changed layouts)
| Mobile | Desktop |
| --- | --- |
| ![Updated phone UI](MOBILE_IMAGE_URL) | ![Updated wide UI](DESKTOP_IMAGE_URL) |

<details>
<summary>Dark mode, interaction states, localization and motion</summary>

![Dark mode and relevant state](DARK_IMAGE_URL)

</details>
-->
- Rendered from commit / fixture:
- Full-resolution screenshots, traces or motion clip (optional supplementary links):
- Missing or unverified captures (visual gate remains pending):

## Summary

## Changed files / areas

## Tests
```bash
scripts/check.sh <module> [filter]
```

## Cross-feature regression evidence
<!-- Required for applicable behavior changes, even Low-tier tickets. See docs/architecture/PRODUCT_PRINCIPLES.md §4 and docs/testing/TEST_STRATEGY.md#cross-feature-regression-gate. For N/A, give a short reason; do not tick unverified items. -->
- Canonical owners reused (footprint, sets, rarity, art, check-in, refresh) / no competing predicates:
- Identity and facets (multiple categories/designations/sets, one canonical row/pin/TP; localized labels):
- Eligibility and evidence parity (API/UI, scope, lifecycle, transit, country sides, delete/restore):
- Atomic mutation and retry (transaction, idempotency, concurrency, offline payload):
- UI state and invalidation (stale responses, failed request retry, skip vs empty, affected local/global projections):
- Regression tests (names, commands, actual pass/fail/skipped; browser journey for UI changes):
- Remaining applicable gates / blockers (must be resolved before approval):

## Visual quality (required for user-visible changes)
<!-- See docs/architecture/PRODUCT_PRINCIPLES.md §5. Use N/A only for genuinely non-visual changes and explain. -->
- Existing screen/design reference and shared components/tokens reused:
- Embedded rendered screenshots above (responsive, light/dark, relevant states, localized/long content); verified that images actually load in the PR:
- Visual review (hierarchy, spacing/alignment, typography, theme, illustration/icons, accessibility, responsive layout, states; pass / needs work / unverified):
- UI interaction tests and any visual regression checks (actual results):
- Remaining visual blockers (must be resolved before approval):

## Limitations / follow-ups
