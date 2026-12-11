# Collector’s Moment — World Reveal (NH-03/04)

[Shared contract](NEXT_HORIZON.md) · [Storyboard](next-horizon-art/11-collectors-moment.svg). One celebration per explicit foreground confirmation batch; all results accessible immediately. Reuse TV-255.

| Situation | Motion target |
|---|---|
| Single entity, no trophy | Inline 120–180 ms |
| Single trophy/seal | 280–350 ms, 2–3 stars |
| 2–5 unlocks | 450–550 ms, ≤3 preview emblems |
| 6–100+ unlocks | 600–700 ms, ≤5 preview emblems |
| No delta, silent sync, startup, correction, restore, catalogue migration, reduced motion | Static factual state |

## Constellation Bloom

| Time | Visual |
|---|---|
| 0 ms | Final counts/text/CTA/close enabled; reserve art space. |
| 0–120 | Local halo fades in. |
| 80–300 | Up to five existing emblems scale .88→1, translate 8–12 dp, stagger ≤35 ms. |
| 180–420 | Six small four-point vector stars move 12–24 dp, shrink/fade; optional one local ring. |
| 300–550 | Optional hero settle 1.03→1, no moving text. |
| 550–700 | End all decorative motion; static summary stays. |

Hero by approved rarity where comparable, editorial priority/stable ID; unknown not low. One optional supported haptic per batch, honor preference; no sound, loops, fullscreen confetti, fake counter, blocked actions, per-trophy popups. Cancel on exit. Use Compose scale/alpha/translation + bounded Canvas paths, no Lottie/GIF/physics engine. Static fallback if motion preference unsupported or frame budget missed.

## Batch and review

Example 100 accepted flights, 20 new discoveries (12 trophies + 8 visual seals): “Unlocked from your history” / “Odblokowane dzięki historii podróży”; “Explore all 20 discoveries” / “Zobacz wszystkie 20 odkryć”. Distinguish accepted/updated/duplicate/unresolved and exact actual delta; no original completion date invented. If all real achievements use achievement label, mixed use discoveries. No overlapping alias double count; one logical award represented as both a seal and trophy counts once.

Primary opens exact new IDs in existing cabinet filter, responsive 3–4 columns (5–8 wide), compact emblems, category filters, actual rarity/state. Tap any detail, evidence, optional Previous/Next and accessible swipe with buttons. No claim, no forced viewing. Quiet optional New marker and session Viewed count only if useful; no unread pressure. Back restores scroll; no replay on return. Persist review only through supported existing import-result storage/lifecycle; otherwise current session and ordinary cabinet. Review errors independently.

## Contract and tests

Compare coherent confirmed before/after same rules/catalogue; stable operation ID/revision and dedup stable achievement kind/ID, genuine incomplete→complete (or canonical approved tier transition), actual outcome. Compute attributable delta inside the existing coherent import/confirmation boundary; unrelated concurrent changes must not appear as this batch's reward. If attribution is unavailable, show current state without claiming batch unlocks. If no comparable baseline, current summary; if operation dedup unavailable static. No animation per committed row or grants in animation callbacks. Background result does not steal focus; explicit later confirmation may form separate batch. Retry/recomposition/rotation/reconnect/double import no duplicate celebration. Resolve current eligibility on reopen; remove or label revoked items and update count, without replay. No new grant/persistence table. Lazy render visible items; announce summary once, preserve focus. Test 100→20, zero, duplicates, mixed 100+, errors, corrections, background, reduced motion, narrow font/low-end/Wasm. Static summary + scoped review first, then motion. Controls usable from first frame; target ≤700ms regardless of count.
