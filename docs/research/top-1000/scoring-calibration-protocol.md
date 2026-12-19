# Private 48-place calibration protocol (TV-899)

This protocol records the frozen cohort and review controls only. It intentionally contains no new criterion scores, totals, rankings, reviewer worksheets, or owner recommendations. The private evidence packet is kept outside the repository and is not copied to staging, production, CI artifacts, or deployed builds.

This protocol is historical evidence, not a dispatchable task. Its older criteria are not the published TV-902 rubric. Do not rerun the cohort or open a separate PR merely to restate a decision or score already covered by the product implementation.

## Frozen cohort

The 48 canonical, non-ambiguous identities are:

`machu-picchu`, `pyramids-giza`, `angkor-wat`, `petra`, `taj-mahal`, `iguazu-falls`, `victoria-falls`, `sagrada-familia`, `uluru`, `alhambra`, `colosseum`, `mont-saint-michel`, `borobudur`, `chichen-itza`, `eiffel-tower`, `fushimi-inari`, `golden-gate-bridge`, `sydney-opera-house`, `admont-abbey-library`, `falkirk-wheel`, `white-pocket-vermilion-cliffs`, `dholavira`, `menga-dolmen`, `bochnia-salt-mine`, `abu-simbel`, `antelope-canyon`, `bagan-temples`, `batu-caves`, `giant-s-causeway`, `great-wall`, `meteora`, `perito-moreno-glacier`, `plitvice-lakes`, `skocjan-caves`, `stonehenge`, `torres-del-paine`, `takeda-castle-ruins`, `k-gari-maheno-shipwreck`, `nippur-ziggurat`, `seikan-railway-tunnel`, `phu-chi-fa`, `drammen-spiral-tunnel`, `unkai-terrace-tomamu`, `dimitrios-shipwreck`, `aiyoeweng-sea-of-mist-skywalk`, `eisenhower-johnson-memorial-tunnel`, `cleary-summit-aurora-viewpoint`, and `ethel-beach-shipwreck`.

The cohort spans strong, middle, and reserve anchors across cultural landmarks, natural sites, engineering, and archaeology. Broad or scope-pending identities from the earlier single-editor dossier are excluded. A park or named viewpoint is evaluated as its coherent onsite experience, not as an arbitrary park-wide boundary; a named landscape phenomenon is evaluated without assuming perfect weather or a guaranteed sighting.

## Blinded review

1. Give both reviewers the same frozen case ordering, canonical identity, country/category binding, identity source, and anchor date. Neither reviewer receives the prior single-editor scores, the other reviewer's judgments, or this repository's provisional totals.
2. Each reviewer independently records a scoped onsite experience, dated factual anchors, five 0.01-resolution scores, and a distinct concise reason for each criterion. Unknowns and access/season constraints are recorded rather than inferred.
3. Use the existing provisional weights: Wow 30%, Unique 25%, Significance 20%, Appeal 15%, and Iconic 10%. Do not force unique totals or ranks.
4. Compare criterion disagreement, overlap, top-10 membership, rank sensitivity under provisional weight options, duplicate reasons, and possible confounding by fame, access, or season. Report unresolved disagreements to the owner.
5. The owner receives the complete private packet and recommendation. Any final rubric, weights, scores, publication, ranking, UI, schema/API, catalogue, pins, visit credit, or achievement change requires separate owner approval and is outside TV-899.
