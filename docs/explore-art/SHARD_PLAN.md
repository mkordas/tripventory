# Living Atlas Place-Art Registry, Briefs & Shard Plan (TV-812)

**Active edition** · See the [campaign ledger](campaign/README.md) for all 1,474 canonical places, current storage shard sizes and approvals. The [manifest](../../catalogue-art/manifest.json) defines the edition. Six former UNESCO rows are aliases. TV-890 and TV-837 together account for 50 READY briefs and REVIEWED drawings at campaign start.

**Historical TV-812 concept coverage: 1,480 / 1,480 individual editorial drafts across 40 shards.** The visual and factual readiness gate is separate: all remain DRAFT. All 487 serial-property drafts now have named representative proposals; 277 are recorded in the source research ledger. Bosra's stale pinned Area 1 coordinate has been corrected against the current WHC table; the full two-component sequence now reconciles. All proposals still require visual and rights verification; none is READY. The historical editorial-pass counts below describe intermediate milestones, not the current remaining concept backlog.

Contract: [`docs/architecture/EXPLORE_ARCHITECTURE.md#registry-and-briefs`](../architecture/EXPLORE_ARCHITECTURE.md#registry-and-briefs).

## Original pinned edition (historical)

- **Edition SHA-256:** `dc4d0c65641c9718d7aa1da9184332cff10dfd25e2abb2d521aa418a173bf94b`
- **Generator & offline verifier:** `python3 scripts/generate-art-registry.py --check`
- **Active canonical attractions:** **1,480**
  - `non-unesco` (8 shards): **207** curated sights not mapped in `unesco-curated-map.tsv` (25–26 per shard)
  - `unesco-natural` (6 shards): **240** UNESCO Natural properties, including 21 mapped curated sights (40 per shard)
  - `unesco-cultural` (26 shards): **1,033** UNESCO Cultural (991) + Mixed (42) properties, including 73 mapped curated sights (39–40 per shard)
- **Reviewed aliases (`catalogue-art/aliases.tsv`):** **94** (`unesco-<ref>` → `sight-<slug>` from `backend/src/main/resources/catalogue/sets/unesco-curated-map.tsv`)
- **Preserved existing `illustration_key`s:** **15 / 15** verbatim (`sight-machu-picchu`, `sight-petra`, `sight-taj-mahal`, `sight-angkor-wat`, `sight-colosseum`, `sight-iguazu-falls`, `sight-victoria-falls`, `sight-grand-canyon`, `sight-great-wall`, `sight-sagrada-familia`, `sight-acropolis`, `sight-pyramids-giza`, `sight-matterhorn`, `sight-torres-del-paine`, `sight-ha-long-bay`)
- **Hero rows (`hero = true`):** **106** (all 100 World Icons rank ≤ 100 plus 6 golden-set places outside rank 100)
- **Max shard size:** **40** (target limit ≤ 45; no shard requires splitting before claim)

## Identity & Alias Resolution Audit

1. **Exact bijection:** Every active canonical attraction in the pinned edition appears once across `catalogue-art/registry/<group>-<nn>.tsv` and once in `catalogue-art/briefs/<group>-<nn>.tsv` in identical order.
2. **Canonical key rule:**
   - All 301 curated sights (207 non-UNESCO + 94 mapped in `unesco-curated-map.tsv`) use `art_key = sight-<slug>` and `canonical_id = <slug>`, matching `UnescoCatalogImporter` entity reuse and preserving all 15 existing `illustration_key`s.
   - All 1,179 unmapped UNESCO properties use `art_key = unesco-<unesco_ref>` and `canonical_id = <unesco_ref>`.
3. **Aliases without duplication:** The 94 mapped UNESCO IDs (`unesco-<ref>`) are recorded in `catalogue-art/aliases.tsv` pointing to their canonical `sight-<slug>` row and shard. No alias ID exists as a standalone registry row.
4. **No silent deduplication (Tier C):** Unmapped curated sights that are components of larger UNESCO properties (e.g. `doges-palace` vs Venice `unesco-394`, `louvre` / `eiffel-tower` / `notre-dame-paris` vs Paris Seine `unesco-600`, `st-peters-basilica` vs Vatican City `unesco-286`, `iguazu-falls` spanning two separate UNESCO properties `303` and `355`) intentionally remain separate canonical entries per `unesco-curated-map.tsv` and `OWNER_DECISIONS.md`. Any future merge requires an explicit owner-reviewed update to `unesco-curated-map.tsv`.

## Disjoint Ownership & Parallel-Safety

Each of the 40 shard tickets (`TV-837`–`TV-868`, `TV-872`–`TV-879`) owns disjoint files with zero shared write contention:

- SVG sources: `catalogue-art/places/<group>/<nn>/<art_key>.svg`
- Registry rows: `catalogue-art/registry/<group>-<nn>.tsv` (`status`, `source_hash`, `sibling_of`)
- Per-place briefs: `catalogue-art/briefs/<group>-<nn>.tsv` (refinements allowed in the shard PR)
- Compiled pack chunk: `composeApp/src/commonMain/composeResources/files/art/places-<01..40>.bin` (1:1 per shard, < 512 KB)

The authoritative `catalogue-art/assignments.tsv` pins ownership and row order. Append new keys explicitly to unclaimed capacity or create an explicit new shard ticket; retain retired keys as reservations. Regeneration refuses moved existing keys and retirement of drawn artwork, preserves hand-edited briefs and validates a staged edition before writing. The edition fingerprint includes the regional M49 input and the complete pinned UNESCO component geometry; historical audit files retain their original edition labels. CI compares stable assignments (including retired reservations), order and pack ownership against the PR base.

## Tokens, 12-Hue Atlas Palette & Golden Set

- **SVG token classes (`EXPLORE_ARCHITECTURE.md#asset-format`):** `t-ink`, `t-shade`, `t-mid`, `t-light`, `t-paper`, `t-a1`, `t-a2`, `t-foliage`, `t-brick` (optional fixed natural material colors)
- **Fixed 12-hue atlas accent palette (mapped to `t-a1` / `t-a2`, frozen by TV-890):**
  `ochre`, `terracotta`, `crimson`, `amber`, `olive`, `forest`, `teal`, `cobalt`, `slate`, `plum`, `copper`, `ice`
- **Golden set (24 places, `hero = true`, confirmed in TV-871 & drawn in TV-890):**
  `sight-eiffel-tower`, `sight-cologne-cathedral`, `sight-notre-dame-paris`, `sight-sagrada-familia`, `sight-colosseum`, `sight-acropolis`, `sight-machu-picchu`, `sight-petra`, `sight-taj-mahal`, `sight-angkor-wat`, `sight-dubrovnik-old-town`, `sight-prague-castle`, `sight-matterhorn`, `sight-fuji`, `sight-iguazu-falls`, `sight-victoria-falls`, `sight-grand-canyon`, `sight-ha-long-bay`, `sight-uluru`, `sight-skocjan-caves`, `sight-yosemite`, `sight-santorini`, `unesco-1363`, `unesco-1194`.

## Research leads and rights verification

- **UNESCO properties (1,273 places):** every draft lists ≥ 2 factual research leads; visual rights and relevance remain to be verified:
  - UNESCO World Heritage Centre listing (`https://whc.unesco.org/en/list/<ref>`, visual asset licence unverified)
  - UNESCO DataHub `whc001` record (`https://data.unesco.org/explore/dataset/whc001/table/?q=id_no:<ref>`, CC BY-SA 4.0)
  - Wikidata entity (`https://www.wikidata.org/wiki/<QID>`, CC0 1.0) for all 1,173 properties with a pinned QID
- **Non-UNESCO curated sights (207 places):** every draft lists ≥ 2 factual research leads; visual rights and relevance remain to be verified:
  - OpenStreetMap pinned coordinate link (`https://www.openstreetmap.org/?mlat=...&mlon=...`, ODbL 1.0)
  - Wikimedia Commons factual reference search (`https://commons.wikimedia.org/w/index.php?search=...`, individual file and licence must be selected)
- **Originality rule:** references establish architectural/geographic facts only; no tracing, no copying of photos/logos/UNESCO emblems, no template recolours.

## Shard Table (40 Disjoint Shards)

Within each group, places are ordered deterministically by `UNESCO region → primary country ISO3 → English name → art_key` and cut into contiguous shards ≤ 45 places.

| Shard | Ticket | Places | Heroes | Golden | Pack Chunk | Coverage |
|---|---|---:|---:|---:|---|---|
| `non-unesco/01` | TV-837 | 26 | 3 | 0 | `places-01.bin` | Africa, Arab States (AGO–ZAF) |
| `non-unesco/02` | TV-838 | 26 | 3 | 0 | `places-02.bin` | Arab States, Asia and the Pacific (AUS–SAU) |
| `non-unesco/03` | TV-839 | 26 | 7 | 0 | `places-03.bin` | Asia and the Pacific (IRN–NZL) |
| `non-unesco/04` | TV-840 | 26 | 5 | 0 | `places-04.bin` | Asia and the Pacific, Europe and North America (AUT–VNM) |
| `non-unesco/05` | TV-841 | 26 | 9 | 4 | `places-05.bin` | Europe and North America (CHE–GRL) |
| `non-unesco/06` | TV-842 | 26 | 3 | 0 | `places-06.bin` | Europe and North America (HRV–SVN) |
| `non-unesco/07` | TV-843 | 26 | 10 | 0 | `places-07.bin` | Europe and North America (SWE–VAT) |
| `non-unesco/08` | TV-844 | 25 | 2 | 1 | `places-08.bin` | Latin America and the Caribbean, Antarctica (ARG–VEN) |
| `unesco-natural/01` | TV-863 | 40 | 0 | 0 | `places-09.bin` | Africa (BEN–UGA) |
| `unesco-natural/02` | TV-864 | 40 | 2 | 1 | `places-10.bin` | Africa, Arab States, Asia and the Pacific (ARE–ZWE) |
| `unesco-natural/03` | TV-865 | 40 | 0 | 0 | `places-11.bin` | Asia and the Pacific (HMD–THA) |
| `unesco-natural/04` | TV-866 | 40 | 1 | 1 | `places-12.bin` | Asia and the Pacific, Europe and North America (ALB–VNM) |
| `unesco-natural/05` | TV-867 | 40 | 3 | 3 | `places-13.bin` | Europe and North America (HRV–USA) |
| `unesco-natural/06` | TV-868 | 40 | 0 | 0 | `places-14.bin` | Latin America and the Caribbean (ARG–VEN) |
| `unesco-cultural/01` | TV-845 | 40 | 0 | 0 | `places-15.bin` | Africa (AGO–MOZ) |
| `unesco-cultural/02` | TV-846 | 40 | 0 | 0 | `places-16.bin` | Africa, Arab States (ARE–ZWE) |
| `unesco-cultural/03` | TV-847 | 40 | 5 | 1 | `places-17.bin` | Arab States (DZA–MAR) |
| `unesco-cultural/04` | TV-848 | 40 | 0 | 0 | `places-18.bin` | Arab States (MAR–TUN) |
| `unesco-cultural/05` | TV-849 | 40 | 3 | 1 | `places-19.bin` | Arab States, Asia and the Pacific (AFG–YEM) |
| `unesco-cultural/06` | TV-850 | 40 | 5 | 1 | `places-20.bin` | Asia and the Pacific (CHN–IND) |
| `unesco-cultural/07` | TV-851 | 40 | 1 | 1 | `places-21.bin` | Asia and the Pacific (IND–IRN) |
| `unesco-cultural/08` | TV-852 | 40 | 4 | 1 | `places-22.bin` | Asia and the Pacific (IRN–KGZ) |
| `unesco-cultural/09` | TV-853 | 40 | 2 | 1 | `places-23.bin` | Asia and the Pacific (KHM–MYS) |
| `unesco-cultural/10` | TV-854 | 40 | 0 | 0 | `places-24.bin` | Asia and the Pacific (MYS–VNM) |
| `unesco-cultural/11` | TV-855 | 40 | 2 | 1 | `places-25.bin` | Asia and the Pacific, Europe and North America (ALB–VUT) |
| `unesco-cultural/12` | TV-856 | 40 | 0 | 0 | `places-26.bin` | Europe and North America (BGR–CZE) |
| `unesco-cultural/13` | TV-857 | 40 | 2 | 2 | `places-27.bin` | Europe and North America (CZE–DEU) |
| `unesco-cultural/14` | TV-858 | 40 | 2 | 0 | `places-28.bin` | Europe and North America (DEU–ESP) |
| `unesco-cultural/15` | TV-859 | 40 | 2 | 1 | `places-29.bin` | Europe and North America (ESP–FRA) |
| `unesco-cultural/16` | TV-860 | 40 | 3 | 0 | `places-30.bin` | Europe and North America (FRA–GBR) |
| `unesco-cultural/17` | TV-861 | 40 | 4 | 1 | `places-31.bin` | Europe and North America (GBR–GRC) |
| `unesco-cultural/18` | TV-862 | 40 | 3 | 1 | `places-32.bin` | Europe and North America (GRC–ITA) |
| `unesco-cultural/19` | TV-872 | 40 | 4 | 1 | `places-33.bin` | Europe and North America (ITA–ITA) |
| `unesco-cultural/20` | TV-873 | 39 | 1 | 0 | `places-34.bin` | Europe and North America (ITA–POL) |
| `unesco-cultural/21` | TV-874 | 39 | 4 | 0 | `places-35.bin` | Europe and North America (POL–RUS) |
| `unesco-cultural/22` | TV-875 | 39 | 2 | 0 | `places-36.bin` | Europe and North America (RUS–SWE) |
| `unesco-cultural/23` | TV-876 | 39 | 4 | 0 | `places-37.bin` | Europe and North America (SWE–USA) |
| `unesco-cultural/24` | TV-877 | 39 | 1 | 0 | `places-38.bin` | Europe and North America, Latin America and the Caribbean (ARG–VAT) |
| `unesco-cultural/25` | TV-878 | 39 | 2 | 0 | `places-39.bin` | Latin America and the Caribbean (COL–MEX) |
| `unesco-cultural/26` | TV-879 | 39 | 2 | 1 | `places-40.bin` | Latin America and the Caribbean (MEX–VEN) |

## Brief readiness gate (required before drawing)

All 1,480 briefs begin as **DRAFT**, including the golden set. All have individual candidate compositions; proposed features belong in `candidate_features`, not `must_show_features` until READY. The drawing owner must research the actual subject, select two specific and rights-checked references, name the representative component for serial properties, complete the signature/composition/story/avoid/lookalike/distinction/sensitivity fields and record an independent factual reviewer. Only then change `brief_review_status` to `READY`. A DRAWN or REVIEWED registry entry without a READY brief fails validation. `--check --require-ready` is the all-catalogue readiness gate; normal CI allows explicitly unfinished drafts. For a single shard use `--check --require-ready --shard <group>/<nn>`. No claim is made that any draft's visual references have been verified.

The 24-place golden set remains the planned pilot scope, pending TV-871 confirmation; before production, propose an additional recognition stress set covering geoglyphs, industrial works, memorials, underwater sites, caves and serial properties. Do not silently change the approved golden set or hero identities.

## Individual concept pass

All 1399 formerly heuristic-only rows now carry individual concept guidance: 241 additional editorial compositions and 1158 source-grounded research briefs using the full pinned catalogue description rather than truncated generic feature pairs. The latter include literal evidence excerpts, proposed viewpoint, composition, visual story, avoid-list, comparison candidates, distinguishing-feature guidance and sensitivity checks. Text similarity suggests comparison candidates only, not verified visual look-alikes. 180 evidence-poor or unclassified drafts are explicitly research-dependent. Named serial components are supplied only where specifically identified; otherwise component selection remains pending. These concepts are edited drafts, not independently verified factual checklists; do not mark READY without actual visual references and reviewer. Existing 81 editorial concepts remain unchanged. The regenerated defaults are intentionally less detailed than the editorial files; normal regeneration preserves edits and `--strict-briefs` is only a comparison against untouched generated defaults.

A second editorial pass replaces 45 previously research-dependent concepts with specific candidate compositions, including 33 proposed representative subjects. The proposed components still require verification against the inscription and local cultural guidance; sensitive sites may need landscape-only treatment or an approved alternative. Total individually authored concepts: 367; remaining source-grounded research briefs: 1113.

Natural-property editorial pass: 214 further site-specific candidate scenes, including 88 proposed representative subjects. All six natural shards now have specific candidate motifs rather than generic research prompts. Verify exact species, geological form, component identity, viewpoint and visual references before READY. Running total: 581 individually authored concepts; 899 source-grounded research briefs remain.

Cultural editorial pass 01–07: 227 further site-specific candidate scenes, 53 proposed representative subjects. These are drafts awaiting source and sensitivity verification. Running total: 808 individually authored concepts; 672 research briefs remain.

Cultural editorial pass 08–14: 242 further site-specific candidate scenes, 55 proposed representative subjects. These are drafts awaiting source and sensitivity verification. Running total: 1050 individually authored concepts; 430 research briefs remain.

Cultural editorial pass 15–20: 218 further site-specific candidate scenes, 38 proposed representative subjects. These are drafts awaiting source and sensitivity verification. Running total: 1268 individually authored concepts; 212 research briefs remain.

Cultural editorial pass 21–26: 212 further site-specific candidate scenes, 21 proposed representative subjects. These are drafts awaiting source and sensitivity verification. Running total: 1480 individually authored concepts; 0 research briefs remain. All 1,480 canonical places now have explicit candidate visual features. These are not verified must-show features until factual review; all remain DRAFT. No artwork is represented as production-ready.

## Review evidence and lifecycle integrity

Promote only verified features into `must_show_features`, set READY, select concrete licensed visual references, and set the independent reviewer's identity. Generate an unsigned template with `python3 scripts/generate-art-registry.py --review-template <art_key>` and save under `catalogue-art/reviews/<group>/<nn>/<art_key>.json`. Complete author, independent reviewer, ISO review date, source title, creator, licence, attribution (including required credit/link), and exact approved features supported by each source. Serial properties must use review schema v2: `componentSelection.scope` is `COMPONENT` with an actual pinned `componentRef`, or `PROPERTY_SYMBOLIC` with an empty `componentRef` and explicit rationale. Both require rationale and a source attesting the same scope, ID and representative motif. A symbolic property-wide motif cannot stand in for a specific unverified physical component. The offline validator binds the attestation to the exact brief and canonical place inputs (including all of that property’s component points); changes require renewed review only for affected places. It checks declared identities and evidence structure, not the real-world truth or independence of an attestation; a human reviewer must verify these. DRAWN and REVIEWED require the SVG and its actual SHA-256. REVIEWED additionally requires an artwork review JSON bound to the exact SVG, place, brief, factual review and STYLE.md hashes plus the renderer version. TV-870 still owns actual structural SVG and visual gates G1–G4 and must verify the renderer identity and independent recognition evidence before granting REVIEWED; TV-817 enforces the same gate for release.

Normal CI uses `--check`, not `--strict-briefs` (which compares generated defaults, not curated drafts).

All 40 shards now store draft visual features only in `candidate_features`; historical research clues remain in notes. Draft look-alikes are unverified motif-token research suggestions generated within production batches, not recognition-test answers; where no meaningful candidate was found, choose actual visual peers during review. At 24 dp prioritize silhouette, at 48 dp distinguishing feature, at 128 dp supporting detail. `--icon-audit` resolves effective guidance for every brief using explicit size instructions where present and shared defaults based on its active primary and secondary features otherwise. The existing site-specific composition remains authoritative context. Do not invent distinctive elements.

- [Per-place offline audit](../explore-art/audit/README.md) records catalogue checks and unresolved visual verification for every canonical place.

## Icon-first concept gate

See [editorial concept review](audit/ICON_CONCEPT_REVIEW.md). One primary silhouette at 24 dp, one optional distinguishing clue at 48 dp and additional context at PLATE; do not require a photographic scene. HIGH-confidence familiar associations may be editorially accepted from general knowledge, MEDIUM need refinement and LOW require research. This is separate from factual READY, SVG integrity, independent recognition and rights review. Hollywood Sign may depict its physical letter shapes as original path outlines only; SVG text, fonts and unrelated labels remain forbidden.

The [complete icon concept pass](audit/ICON_REVIEW_COMPLETE.md) covers all 1,480 canonical places, with 1,109 HIGH, 352 MEDIUM and 19 LOW editorial confidence records, 53 total refined briefs, and a targeted LOW research queue. These remain draft concepts, not verified READY checklists.

## Pre-release canonical identity correction (PR #263)

The current edition supersedes the earlier numerical snapshots above: 1,474 canonical places (201 non-UNESCO, 240 UNESCO natural, 1,033 UNESCO cultural/mixed), 100 aliases and 40 reserved shards. The six retired duplicate UNESCO keys remain reserved, not active registry rows. Everest is independent of Sagarmatha National Park (UNESCO 120). Seven canonical curated keys acquired a UNESCO designation and Everest lost the incorrect designation. Their exact eight classification changes preserve each existing storage shard and pack assignment, as required by the trusted-base ownership check. For these explicit exceptions, a physical storage shard's group need not match the current semantic UNESCO group; the manifest's `countsByGroup` counts semantic classification. No protected approved illustration is changed. Consult the current brief rows for readiness. Each draft must pass the factual gate before drawing.
