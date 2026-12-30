# Owner-approved signature artwork restoration

## What changed

Both the approved merge `f07bd49a` (PR #249) and latest main at the start of the investigation (`620c3055`) contained the same three approved SVGs and the same index and pack chunk. The production files are now in [places/production](../../../../catalogue-art/places/production). Their bytes are preserved. [Approval and Git blob hashes](../../../../catalogue-art/places/production/owner-approved.json)

PR #282 (`25c95a87`) changed the Matterhorn and Taj Mahal SVGs in `catalogue-art/fixtures/places/fixtures/01`. The two changed fixture blobs were `d0e6ddf420cf5e57925bb62e8c6b3bfdfee00e04` and `c7dc8fdf3e6e66e2c2a455e08dee1336d1be8933`. Even the unchanged Eiffel fixture has a different blob from production. The fixture artifact was labelled as a place-art contact sheet for visual review. It read that fixture manifest and rendered the alternate geometry. The compiler read the separate `catalogue-art/places` tree, and the app loaded Compose resources, so the review and runtime pipelines gave different visual answers.

PR #275 (`e03557bc`) changed index retry and concurrency behavior and added fixture equivalence checks. It preserved the compiled index and chunk. The current store resolves the legacy Taj key and falls back between padded and unpadded forms, then caches under the decoded entry key. With the verified packaged files it returned the approved artwork for all three variants in cold sync and async loads and shared the same Taj glyph cache entry. Neither PR reproduced a runtime substitution with the approved bundle.

## Pipeline and protection

- The catalogue registry owns `sight-taj-mahal`, with `unesco-252` listed in its alias table. The packed key remains `unesco-0252`. Canonical review sheets use the production SVG path from the approval record. The production sheet decodes the index and chunk used by the app. A duplicated canonical shard SVG fails validation.
- The pack compiler can write the bundled directory only from the canonical production directory. CI verifies original SVG and pack Git blobs, exact baseline files from trusted main, and synchronized pack bytes reconstructed by the JVM compiler. The packed-art tests check cold loads, cache identity, and 24 dark renders. Those renders cover ghost and inked at 24, 36, 48, and 128 dp. The 36 dp test uses the map glyph. CI publishes the production sheet and labels historical protocol artifacts as synthetic.
- The protected record points back to PR #249 and CODEOWNERS names the owner. GitHub reported that main has no active branch protection. The CI guard rejects checksum-only changes, while mandatory reviewer enforcement at merge depends on repository rules.

## Browser evidence

Chromium loaded the real Compose Wasm demo and the verified packaged resources at 390 and 1440 px. The before capture used the existing main demo bundle. The after capture served the byte-identical packs freshly compiled from the migrated production sources. The Wasm UI was unchanged by this PR and reused for the paired capture. All three map markers opened the actual entity page. Both response bodies matched the original approved pack blobs.

An independent design reviewer inspected all 12 before/after screenshots. The 24 inspected artwork and marker regions matched pixel for pixel. Ten full screenshots were identical. Two Matterhorn Explore captures had differences outside the artwork. The production sheet also shows both palettes and ink states. The design review assesses preservation of the approved render. It creates no G3/G4 evidence.

A second responsive browser sweep supplied demo visited-state data and loaded the same verified pack. The independent reviewer confirmed the three inked markers and larger colored scenes at both widths. The World Icons roster showed all three published drawings at both widths. These checks use the real app and production artwork, with demo data to exercise both states.

The approved Taj Mahal measures 92.8% bounding-box occupancy in the current G1 pilot validator. New artwork still uses its 92% cap. The protected production drawing retains its original geometry. On 2026-12-30 the owner accepted this one exception for the golden set. Both the live and recorded checks require the canonical key `sight-taj-mahal`, SHA-256 `26f3139a9096feb8503b48c3d0dc28bf0c1bd85cf0d27b52fa054215b90187a1` and the measured span of 82 pixels in the 96-pixel G1 render with 4% padding per side. The ordinary 70–92% range applies to all other files, including all other production controls. The exception changes no other gate.

![Before and after, desktop Explore and detail screenshots for all three approved landmarks](1440-before-after.png)

![Before and after, phone Explore and detail screenshots for all three approved landmarks](390-before-after.png)
