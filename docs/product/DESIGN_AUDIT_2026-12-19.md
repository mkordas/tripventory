# Premium design audit (2026-12-19)

**Evidence.** Rendered CI screenshots:

- PR #474 head `4131ff03`, which is current `main`: 12 views at phone and wide sizes.
- PR #466 (TV-802 draft): 12 Explore views.

**Scope and limits:**

- Settings has no registered view. Its audit comes from code, and TV-1002 adds the captures.
- Scores are reviewer judgement against PRODUCT_PRINCIPLES §5 and a target of 10/10. They are not measurements.
- Fixture data differs between views. Contradictions across views are not product bugs. For example, Overview shows 0 flights while the flight list shows 3.

## Scorecard

| Destination | Now | Main gap | Ticket |
|---|---|---|---|
| Settings | 3 (code) | Small modal holding five heavy groups | TV-1021 |
| Explore root (phone) | 5 | About five rows of chrome above the map; the map gets about 25 % of the viewport | TV-1022 |
| Airport card | 5 | A text list without hierarchy for a collectible | TV-1043 |
| Collections | 5 | Duplicate heading, jargon, zero grids | TV-1003 |
| Overview | 6 | Marketing headline for returning users, rainbow tiles, configuration chips in content | TV-1023 |
| Personal records | 6 | Fourteen equal cards; repeated place names | TV-1025 |
| Wrapped Studio | 6 | Keyboard tip on phone, four equal actions | TV-1003, TV-1025 |
| Trips | 6 | Disabled primary control on web, "0 known km" | TV-1003 |
| Rarest finds | 6 | Loading copy visible in a settled state ("Airport sets appear once the offline catalogue loads.") | Verify in TV-377 |
| Flights list | 7 | Unlabelled hero count "3"; `ARRIVED` chip on 2020 history | TV-894 follow-up |
| Flight detail | 7 | Global chrome competes with content | TV-894 |
| Logbook | 8 | Strong. Keep as the reference for timeline cards. | — |
| Quick capture sheet | 8 | Strong. Keep as the reference for action lists. | — |

## Settings

The code is `App.kt` `showOptionsDialog`: an `AlertDialog` with `heightIn(max = 560.dp)` and a vertical scroll. In order, it holds:

- `LanguagePicker`
- a Trash text button
- `CountryCountingPreferencesSection`, a 27.6 KB composable
- `PrivacySettingsSection`
- `AccountDataSection`, including sign-out and deletion

Dividers separate the sections.

Problems:

1. **Wrong container.** A modal cannot hold five groups and a destructive zone at premium quality. It has no route, so there is no deep link and no back target, and the content is cramped on phone.
2. **No information scent.** Groups have no purpose line or current value. Country counting, the densest control, sits mid-scroll with no summary.
3. **Destructive actions share space with language.** Account deletion needs its own clearly separated zone.
4. **Required pieces are missing.** There is no account header (who is signed in), no About or licences (a legal requirement, R2), and no live-sharing controls (TV-1054).

The target is TV-1021: a full-screen `#/settings` destination, two-pane on wide screens. Groups, in this order:

1. Account
2. Travel counting
3. Privacy & sharing
4. Language
5. Your data
6. About
7. Danger zone

Each row shows its current value. The existing sections are reused unchanged inside the new shell.

## Explore

Phone evidence is PR #466.

1. Chrome stack above the map:
   - the title row with Add and settings
   - the Map / Collections / Visits tabs
   - search with locate and shuffle
   - Sort, Filters and Full list
   - UNESCO, Cities and **"World sights preview"** chips

   That leaves the map about a quarter of the first viewport.
2. "World sights preview" is a research preview: "English place names, representative pins only". It appears as a primary chip, and production builds must not show it.
3. A filter with no match says "Nothing here yet.", which reads as empty data rather than "no match".
4. Place detail shows a raw coordinate link, "Location: -13.1631, -72.545".
5. "Log another visit" and "Go again" compete as near-duplicate actions. TV-1022 folds them into one.

The target is TV-1022, which gives the map at least 55 % of the first viewport. TV-894 owns detail screens; TV-1022 owns the root.

## Overview

1. "Collect the world." is a marketing headline. A returning traveller should see their state first.
2. Five stat tiles each have a different tinted background: blue, teal, orange, purple and pink. The result reads as a template, not as a crafted surface. Use one tonal surface with coloured icons only.
3. "Sections 4/4" chips with checkmarks expose configuration inside the content. Move them behind Edit.
4. An empty account shows a row of zeros ("0 km", "0h 0m") and "0.0 % of the world visited". Replace that with one invitation and the capture action (TV-1023), plus honest-number rules (TV-1024).
5. On wide screens the content column leaves large unused margins, and the map sits small inside the card.

## Copy and small fixes

These are the C1–C5 items of TV-1003:

- **C1** Collections shows "Countries" as both the section heading and the card title.
- **C2** "Countries counted with your definitions" is jargon.
- **C3** "0.0 %" shows false precision.
- **C4** Trips shows "0 known km".
- **C5** The Wrapped Studio keyboard tip appears on phones.

Terminology note: the phone navigation bar uses `nav.achievements_compact` ("Awards"), while the wide rail uses "Achievements". The difference is intentional for width, but one destination should carry one name per locale. Decide this when TV-1021 touches the shell. It is a copy decision, not a bug.

## Checked and not bugs

- "Naoero" for Nauru in EN/DE/FR/ES follows the UN change of 26 June 2026, documented in `docs/data/STATIC_DATA_AUDIT_2026-12-15.md`. Search should still accept "Nauru"; verify that in TV-377.
- "Inked 12 of 87 here" is intentional product language (EXPLORE_LIVING_ATLAS).

## Reusable references

The Logbook timeline cards and the Quick Capture action list are the strongest current patterns. They show:

- clear hierarchy
- one accent
- generous targets
- explorable chips

New work should match them before inventing new components.
