# Living Atlas Place-Art Review Procedure (G1–G5)

Authoritative workflow for validating place artwork, generating contact sheets, and running independent G3/G4 visual reviews under [`docs/architecture/EXPLORE_ARCHITECTURE.md#quality-gates`](../docs/architecture/EXPLORE_ARCHITECTURE.md#quality-gates).

## Owner-approved artistic references

Concept #3 from [PR #249](https://github.com/mkordas/tripventory/pull/249) is the art direction. Use the SVGs in [places/production](places/production) and run `scripts/place-art.sh sheet --shard production` to see the same packaged artwork used by the app. The map uses the 36 dp glyph. Compare the 24 dp silhouette, the 48 dp distinguishing features, and the plate's full composition at 128 dp.

Matterhorn preserves its naturally asymmetric summit, snow and rock faces, layered Alps, and cobalt/pine palette. Taj Mahal uses a frontal axis, four distinct minarets, a bulbous dome, a pointed entrance, and teal/pine gardens and reflecting pool. The Eiffel Tower keeps its lattice, leg flare and open base arch. These three approved palettes travel with the original vectors. The existing atlas accent palette applies to new artwork, with the optional fixed foliage and fired-brick tokens defined in the current asset-format contract. The historical synthetic fixture STYLE.md is intentionally frozen for its review bindings, not the normative current token list.

Keep the same geometry in ghost and inked states. Judge whether each place reads as a small collectible miniature with meaningful spatial depth and context. G1 and deterministic pixels establish technical checks. Each new artwork still needs factual and blind visual review. Record only reviews that occurred.

`fixtures/` contains historical synthetic protocol inputs for testing strict validation, blind packets and renderer equivalence. Its legacy real-looking keys are retained for the historical proof. Its contact sheets and blind packets are labelled synthetic in CI. The three real landmark references and all production contact sheets come from the approved production edition.

Any edit that changes one of the three protected drawings or its rendered pixels requires a fresh explicit owner decision. Record that decision against the new exact bytes and retain the prior provenance. Updating a checksum, regenerating a pack, or rewriting a fixture review cannot grant approval.

## Original golden artwork (TV-890)

The [golden execution guide](../docs/explore-art/GOLDEN_SET_EXECUTION.md) permits original draft sketches before the factual gate. For a golden SVG authored from scratch without third-party assets, the owner can verify required features and accept the design in the PR instead of preparing a two-source licence dossier. Use the original golden record only once the owner actually reviewed or merged the relevant scope. The owner can also be the independent visual reviewer when not the author; a blind recognition result is still recorded only if it actually happened. Other artwork follows the standard workflow below.

## 1. Roles and independence

Three distinct responsibilities keep factual and visual gates honest:
- **Artwork author (`author`):** draws the SVG against a `READY` brief and `STYLE.md`. May never self-approve G2 sibling pairs, G3, or G4.
- **Factual brief reviewer (`reviews/<shard>/<artKey>.json`):** verifies `must_show_features`, visual references, licences, and serial component selection (`brief_review_status = READY`) before drawing starts.
- **Independent visual reviewer (`G2 sibling` / `G3` / `G4`):** a separate person or separate isolated review session who has not authored the SVG (and for G4, did not author the brief or artwork) and inspects rendered outputs without seeing filenames, `artKey`s, or answer keys. Automated placeholders (`auto`, `validator`, `bot`, `system`) are rejected.

## 2. Quality gates

| Gate | Owner | Requirement |
|---|---|---|
| **G1** Structure & 24 dp legibility | `scripts/place-art.sh validate` | Valid SVG subset (`viewBox="0 0 96 96"`, ordered `backdrop`/`subject`/`detail`/`accent` layers, token classes only, stroke widths `1.5`/`2`/`3`, `<= 60` paths, `<= 1,200` commands, `<= 8 KiB` in all JVM authoring commands), accents matching the brief and 12-hue palette, `96x96` `GLYPH` bounding-box occupancy **70–92 %**, and legible crisp `24 dp` essential silhouette on both dark and light backgrounds (fine `detail`/`backdrop` plate elements are exempt). |
| **G2** Distinctness | `scripts/place-art.sh validate` + independent reviewer | `32x32` `GLYPH` silhouette IoU > `0.85` against **any** drawn SVG in the whole edition blocks unreviewed near-duplicates. Genuine architectural/natural siblings must declare `sibling_of` in `registry/<shard>.tsv`, show distinct `48 dp` `ICON` features on dark and light renders, and record an approved independent entry in `g2.siblingReviews`. |
| **G3** Factual fidelity | Independent reviewer | Inspects the rendered `ICON` and `PLATE` contact sheet against the `READY` brief's `must_show_features` and licensed references or original-golden owner evidence, then records `g3` (`passed`, `reviewer`, `reviewedOn`, `verifiedFeatures`) in `catalogue-art/artwork-reviews/<shard>/<artKey>.json`. |
| **G4** Blind recognition | Independent reviewer (separate session) | Receives **only** the `ICON` render (`48 dp` dark + light, no filenames/briefs) and five shuffled candidate names/motifs (true item + 4 nearest peers by category and country). Every attempt (including failed attempts) is appended to `g4.attempts` before a `REVIEWED` promotion is permitted. |
| **G5** Art direction | Owner | `TV-871` approves `STYLE.md` and `TV-890` freezes the golden 24; subsequent shard PRs embed contact sheets for sampling. |

## 3. Shard workflow

1. **Confirm factual readiness first:**
   ```bash
   python3 scripts/generate-art-registry.py --check --require-ready --shard <group>/<nn>
   ```
2. **Draw SVGs and render a contact sheet** (`24 / 48 / 128 dp` x `ghost / inked` x `dark / light`):
   ```bash
   scripts/place-art.sh sheet --shard <group>/<nn> --out build/place-art/sheets/<group>-<nn>.png
   ```
   Embed the generated PNG in every shard PR, including a full-shard PR.
3. **Run G1 + whole-edition G2 automated checks (`DRAWN` status):**
   ```bash
   scripts/place-art.sh validate --shard <group>/<nn>
   ```
   - Fix any G1 legibility or occupancy failure (`70–92 %`, legible at `24 dp`).
   - If G2 flags a pair with `IoU > 0.85`: either differentiate the silhouette, or (for genuinely similar siblings) set `sibling_of`, differentiate `48 dp` `ICON` detail, and obtain independent `siblingReviews` sign-off.
   - If a place cannot be made recognizable, set its registry status to `REJECTED` with a reason rather than shipping weak art.
4. **Perform G3 factual review:**
   The independent G3 reviewer verifies every `must_show_feature` in `PLATE` and `ICON` renders against the factual review JSON and updates `g3` in `catalogue-art/artwork-reviews/<shard>/<artKey>.json`.
5. **Run G4 blind recognition test in a separate session:**
   Generate the blind packet and separate answer key:
   ```bash
   scripts/place-art.sh recognize prepare --shard <group>/<nn> --out /tmp/g4-<group>-<nn>
   ```
   - Give the independent reviewer **only** `/tmp/g4-<group>-<nn>/blind-packet.json` and `/tmp/g4-<group>-<nn>/images/*.png`. Never share `answer-key.json`, file paths, or briefs.
   - For multi-component serial properties and abstract motifs (`promptMode = "MOTIF"`), the reviewer picks the matching motif description rather than the property name.
   - Record the reviewer's submitted choices back into `artwork-reviews`:
     ```bash
     scripts/place-art.sh recognize record \
       --key /tmp/g4-<group>-<nn>/answer-key.json \
       --answers /tmp/g4-<group>-<nn>/reviewer-answers.json \
       --reviewer "<independent-reviewer-id>" \
       --author "<artwork-author-id>" \
       --update-registry
     ```
   - **Failed attempts are preserved:** a wrong choice appends `correct: false` to `g4.attempts` and refuses to mark the registry row `REVIEWED`. After redrawing (and refreshing G1/G2/G3), prepare a fresh blind packet with a new independent reviewer who has not seen the failed test's answers. A used test ID cannot be recorded twice for the same artwork; the SVG and its rendered ICON must change after failure. Prior failed attempts retain their original expected answer, reviewer, test ID and six input bindings.
6. **Final shard & release gate:**
   ```bash
   scripts/place-art.sh validate --shard <group>/<nn>
   scripts/place-art.sh validate --featured   # first-release gate (TV-817): exact golden 24 REVIEWED
   scripts/place-art.sh validate --final   # full-edition audit (TV-901): requires 100% REVIEWED
   ```

## 4. Bound evidence schema (`artwork-reviews/<shard>/<artKey>.json`)

Every `REVIEWED` row requires `catalogue-art/artwork-reviews/<shard>/<artKey>.json` (`schemaVersion: 1`) bound to **all six** inputs plus the active production renderer identity:
- `svgSha256` — SHA-256 of `<artRoot>/places/<shard>/<artKey>.svg` bytes (must also match `source_hash` in `registry/<shard>.tsv`)
- `placeSha256` — canonical SHA-256 of the place record (including all pinned component points)
- `briefSha256` — canonical SHA-256 of the `READY` brief row
- `directionSha256` — SHA-256 of `STYLE.md` bytes
- `factualReviewSha256` — SHA-256 of `reviews/<shard>/<artKey>.json` bytes
- `rendererVersion` — deterministic identity emitted by `PlaceArtRendererIdentity.currentVersion()`

`g3.inputBinding` and each `g4.attempts[].inputBinding` store the six values above in that exact order. G3 approval is never carried across changed bindings by G4. Each G2 sibling review records `ownerSvgSha256`, `peerSvgSha256` and `rendererVersion` for both drawings. Existing artwork authors cannot be overridden by `recognize record`. Renderer identity automatically fingerprints working-tree renderer/parser/pack sources and the dependency version catalogue.

Changing **any** SVG byte (even with an updated registry `source_hash`), place metadata, brief row, `STYLE.md`, factual review JSON, or renderer version immediately invalidates `REVIEWED` until the artwork is re-reviewed and re-bound. The sole exception is the strictly verified, non-release fixture regression transition described below; canonical artwork and `--final` remain unchanged.

## 5. Renderer-only regression diagnostics

When the fixture validation fails on a pull request, CI may also generate the `place-art-render-equivalence` artifact. It validates the exact tested base before comparing its fixture contact sheet with the tested merge revision (all 12 size/state/theme columns). The report records both commit SHAs, the baseline validation log, both PNGs and their SHA-256 hashes. Identical PNG bytes are evidence for the sampled renders only, not a G3/G4 approval or a substitute for the active renderer binding. The validator remains authoritative; different output or an invalid baseline fails the diagnostic comparison. Only the independently verified per-artwork migration below permits intended differences. A changed but missing proof also fails explicitly.

### Exact fixture-only transition

For the checked-in regression fixture edition only, `validate --shard fixtures/01` may retain the original reviewed renderer binding when `fixtures/renderer-equivalence.json` records a validated baseline and an exact active source identity. The validator requires the original review JSON blobs, the same reviewed rows, and a freshly rendered contact sheet with the exact recorded SHA-256. All other G1–G4 checks still execute; no human approval is rewritten. Any changed source identity, review blob or rendered byte invalidates this evidence. The exception never applies to canonical art, another shard, or `--final`.

The initial proof is [CI run 49767519576, equivalence artifact](https://github.com/mkordas/tripventory/actions/runs/49767519576/artifacts/16984382284). It compares the validated base with the tested merge revision and records identical PNG bytes. A PR that changes the proof must also rerun the independent baseline comparison. This is continuity of existing fixture test evidence, not a new factual or blind review. Existing illustration quality concerns require separate art corrections and independent G3/G4 review.

### Per-artwork fixture proof migration

The existing immutable proof may be extended once with SHA-256 values of its original contact-sheet rows (complete row, 140 pixels high, full sheet width, RGBA scanline bytes). CI reproduces the original whole-sheet SHA-256 against the validated base, verifies original review Git blobs and independently derives every row hash with a Python standard-library PNG decoder. It checks all retained REVIEWED rows against the current sheet. A changed DRAWN row is not a review and may differ. The validator grants the old renderer identity only to a particular REVIEWED row with its original review blob and exact pixel hash, while still checking all other inputs and G1–G4 requirements. No effect on canonical artwork or --final. A missing or changed hash, renderer identity, review blob or SVG binding cannot inherit approval. Existing per-row proof values cannot be rewritten through this migration. A future renderer transition requires its own independently verified process.

### Subsequent renderer transitions

An existing per-row fixture proof may append exactly one renderer transition per PR. CI reproduces the complete validated baseline sheet, verifies the original reviewed row hashes and review Git blobs, and checks historical commit and artifact provenance. The original proof and earlier transitions remain immutable. The current exact renderer source identity is still required. This exception is strictly fixture-only and does not approve any new catalogue art.
