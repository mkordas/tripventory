# TV-890 golden-set execution

## Start with one bounded packet

After the usual main refresh, run this once before research or drawing:

```sh
python3 scripts/golden-art-packet.py \
  sight-colosseum sight-dubrovnik-old-town sight-iguazu-falls sight-victoria-falls
```

Select at most six canonical keys. Read only their named brief rows; the packet
separates draft-only sketching, reusable owner-accepted pilot designs, unchanged
approved production controls and existing work that needs evidence. Keep an
accepted design as-is before spending on variants; it is not production evidence. Use `--intent evidence` for review follow-up. It reads a
local cached `origin/main` (or explicitly supplied `--base`) and stops if Golden
Art policy changed there since the branch fork. It cannot tell whether that
local ref is still current on GitHub and never fetches or starts Gradle.
If a workflow-file edit is planned, pass `--planned-workflow-change` to see the
publishing requirement before work; existing changed or untracked workflow
files are also flagged. Confirm authorized workflow-write access with the
publisher rather than inspecting credentials. This is not a release validator:
file presence is not approval; `--intent promote` points to the existing gates.

Every planning packet also includes the full owner-accepted reference index from
the merged production manifest and the pilot review table, checking blob hashes
against the reviewed base. Use `--references-only` for the index alone, or
`--references-only --with-reference-svg` to read all approved SVG sources in
one go at the start of an art session. Do not pass full sources again for
each batch. Historical previews, draft PRs and synthetic fixtures are excluded.

## Reference hierarchy

- **Production anchors, unchanged.** Use the exact [Matterhorn, Eiffel Tower and Taj Mahal](../../catalogue-art/places/production/owner-approved.json) for broad light/shadow planes, open negative spaces and optical centering. Reuse these three files byte-for-byte; Taj Mahal's canonical key and UNESCO pack aliases stay unchanged. Do not redraw them or regenerate the protected pack.
- **Owner-accepted Brugge pilot.** Use [the exact accepted study](https://github.com/mkordas/tripventory/blob/e19b148/catalogue-art/pilot/concept-3/unesco-996.svg) (Git blob `8a1351a39f1f791caaef40e9d93f1aa53d31cda5`) for layered urban scenes, especially Dubrovnik or Prague. Start with one commanding silhouette; use overlapping foreground planes for depth, with the willow, window rhythms and reflections only where the scale supports them. Brugge's composition and material use were approved as a design, not as production art or independent G3/G4 evidence. It is not in the golden 24.
- **Other owner-accepted Concept #3 pilot studies.** [Colosseum](../../catalogue-art/pilot/concept-3/sight-colosseum.svg) is a starting point for the broken ring and broad arcade voids. [Iguazú](../../catalogue-art/pilot/concept-3/sight-iguazu-falls.svg) is a study for the asymmetric gorge and separated curtains; verify it distinguishes Iguazú from Victoria Falls. [Chartres](../../catalogue-art/pilot/concept-3/unesco-81.svg) illustrates unequal spires, and [Honghe](../../catalogue-art/pilot/concept-3/unesco-1111.svg) illustrates broad terraces. The owner accepted the exact pilot designs for reference, not for shipping; they do not substitute for the actual golden subjects or G1–G4 evidence. Use the [pilot record](../../catalogue-art/pilot/COMPARISON.md) to distinguish current SVGs from historical screenshots and recognition attempts.

## Execution order

1. **Start from the merged brief, not an approval ceremony.** Use exactly the [canonical 24 and existing palette](SHARD_PLAN.md#tokens-12-hue-atlas-palette--golden-set) and [composition defaults](../../scripts/golden-icon-compositions.json). A choice explicitly reviewed or merged by the owner is accepted for that scope; do not ask for it again. A merged `DRAFT` brief is sufficient to start original sketches. It does not assert that every suggested detail is correct, and a claim/metadata merge is not acceptance of new artwork.
2. **Sketch without writing to production.** Start with Colosseum, Dubrovnik Old Town, Iguazú and Victoria Falls. Start locally in `build/place-art/golden-drafts/pilot/golden/`; if the reviewer or cloud renderer needs the sources, put the draft-only SVGs under `docs/explore-art/golden-drafts/pilot/golden/` in the draft PR. Render with `scripts/place-art.sh sheet --shard pilot --art-root docs/explore-art/golden-drafts --out build/place-art/review/golden-drafts.png` on a cloud runner, not on a CI-only Mac. Attach the resulting sheet to the PR. Unpromoted SVGs stay outside the production source tree, registry and packs; remove the duplicate draft files when promoting. Reuse the protected originals unchanged as visual controls. Do not copy, trace, embed or vectorize someone else's art. Keep a clear silhouette at 24 dp, distinguishing detail at 48 dp, and setting at 128 dp. If uncertain about an invented detail, simplify it or flag it in the PR rather than presenting it as fact.
3. **One owner PR review for the whole batch.** Show actual-size labelled renders for fidelity, and shuffled unlabelled crops first for recognition where the owner has not already seen the answers. Ask the owner only about specific unresolved visual choices, not again about previously merged references. The owner is the independent reviewer if they did not author the SVG. Keep individual failures visible and revise those subjects only. Then finish the remaining 24 in batches of 4–6 without changing the direction, palette or renderer.
4. **Freeze and promote only what was genuinely accepted.** Write `catalogue-art/STYLE.md` with the existing construction rules, palette and budgets, and render-backed do/don't pairs. A separate authoring session draws a control using only the style guide (plus its factual brief); the control does not become a 25th golden key. Keep the existing production files, pack aliases and canonical shard ownership.

## Evidence and completion

- For an **original AI/manual SVG**, blank the brief's `references` field when promoting it to `READY`. The golden-only review template records `ORIGINAL_GOLDEN`, exact verified features, distinct author and owner reviewer, date and PR link. After actual review, use `reviewer: "mkordas"`, attest `originalWork: true`, list the features the owner confirmed and link their review or the PR that the owner merged for that exact scope. The offline check validates the declared identity and link shape; it cannot establish who reviewed or merged the PR. No mandatory two-source/licence dossier for original designs. Do not fabricate a review from a pending PR. If a third-party asset is used, do not use this route; the existing rights/evidence gate still applies.
- Run `python3 scripts/generate-art-registry.py --check --require-ready --shard golden` before production promotion. Only the canonical 24 need `READY`; do not prepare unrelated rows. Run `scripts/place-art.sh validate --shard golden` and render the final sheet with the actual renderer on CI or a cloud runner. Record current G1–G4 evidence; merged artwork approval is not a measurement, and no new renderer evidence is silently inherited. TV-817 gates the first release on these exact 24 reviewed originals. The whole-edition TV-901 audit still uses `validate --final`.
