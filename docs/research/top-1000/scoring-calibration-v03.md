# Tripventory Score v0.3 — reviewed editorial ratings (TV-902)

The owner chose youthful names and a five-dimensional model. Retain the v0.2
calibration and staging schema as historical, not as v0.3 data. Never copy Appeal
to Atmosphere or Iconic to Experience. All five values need new judgments.

| Key | Weight | Criterion |
|---|---:|---|
| wow | 30% | Visual/multisensory impact of the actual place, not photograph popularity |
| uniqueness | 25% | Scarcity of genuinely comparable experiences worldwide |
| significance | 20% | Natural, scientific, cultural or historical importance |
| atmosphere | 15% | Distinctive emotional character, including quiet or solemn places |
| experience | 10% | Depth and quality of the coherent visit; not danger, difficulty or fun |

Scale: 0 none, 2 weak, 4 ordinary, 6 notable, 8 exceptional internationally,
10 world benchmark. All five or unknown. Scores are editorial judgments, not
measurements. Zero is not missing. Source and rationale required per row.
Weighted numerator uses integers, 0..100000 (score * 10000). Compare exact
values; round half-up to one visible decimal for the locale only. Filters compare unrounded scores. Exact ties remain legitimate and use canonical ID for stable ordering; never adjust scores merely to break ties. Do not rank using rounded values,
number of visitors, entrance fees, accessibility, rarity or travel points.

Keep raw TV-899 calibration judgments, worksheets and optional personal TSVs
outside Git, the candidate-preview API and the geometry cache. TV-902 ships the
[reviewed editorial seed](../../../backend/src/main/resources/catalogue/approved-sight-score-seeds.tsv)
in Git from the first implementation. Every signed-in app account can view
these scores without owner entitlement or a manual import; owner-only access
applies to personal TSVs, not editorial ratings. Startup seeds eligible exact
canonical identities without overwriting existing operator edits. Candidate-only
ratings cannot establish canonical rank, membership, visits or TP. Re-score
missing candidates in batches and review factual anchors; never extrapolate.
Crowd density can modestly affect only Vibe when typical on-site crowding changes
the immediate atmosphere; do not score popularity, ticket wait, access, or the
visitor count, and do not deduct a second time from another dimension. For
Acropolis, the architectural and historical criteria stay fixed; the Vibe
adjustment reflects the busier approach, with [official timed-entry context](https://www.culture.gov.gr/el/Information/SitePages/view.aspx?nID=4696).

Source identifiers refer to the existing audited nominee catalogue; do not infer
independent factual verification from them. Rationale is currently English and
labelled as such.

The approved seed stores one `place_key`: `unesco:<ref>` for an exact property,
`curated:<slug>` for a verified local identity, or `candidate:<slug>` when only
the preview subject is established. The second column, `preview_id_override`,
is empty unless an existing UNESCO candidate uses a different preview ID (for
example `acropolis`). A blank override keeps the established default:
`unesco-<ref>` for UNESCO and the literal slug otherwise. Guessing by name or
pin proximity is not allowed.

After review, prefer `unesco:<ref>` for an exact UNESCO property. Resolve the
external reference to the existing canonical UUID, including a reviewed shared
curated/UNESCO identity. Use a curated key only without exact UNESCO identity.
Never substitute a wider property, component, name match or neighbouring pin;
update the single current score for the resolved UUID. Top 10/100/500/1000/5000
are eligible prefixes of the current ranking; insufficient coverage must not be
filled with provisional or fabricated scores. No historical score editions.
No manufactured scores to fill a collection. Exact ties remain ties; order
exact ties by canonical UUID rather than jitter. The official rank is shared;
ordinal is a deterministic display position.

## Current scores: operational publication

Owner-authorized calibrated additions use the same five dimensions and named experiences. Athens Acropolis prioritizes historical significance over visit breadth (compare Petra); Yellowstone prioritizes geothermal scarcity (compare the reef's natural uniqueness); Serengeti separates ecological significance from unpredictable encounters; Yosemite benchmarks scenic impact against Torres del Paine without scoring peak waterfall flow. The source supports the facts, not the editorial numbers.

The owner explicitly rejected score editions. The one current row in
`sight_score` is keyed by the existing canonical attraction UUID. The
database computes exact weighted totals. The read-only `current_sight_score`
view ranks only active, published attractions. No write route is exposed to
clients. An editorial operator inserts or updates reviewed scores in a
transaction after independent review and canonical binding; the review
reference must identify that review and the source and rationale must
substantiate the judgment. Do not copy pilot rows into this table by default.
Updates use `INSERT ... ON CONFLICT (geo_entity_id) DO UPDATE` and replace
all five criteria and supporting review metadata together. Withdrawal of a
score is a controlled deletion; no score history is required.

Repository seed-file PRs are the only publication path (TV-1092 removed the operator-only SQL import). Use an
independent reviewer has approved the actual evidence. Run in a directory
with the reviewed `reviewed-sight-scores.tsv` (header followed by UTF-8 TSV
rows, no provisional candidates):

```text
geo_entity_id  wow  uniqueness  significance  atmosphere  experience  rationale  source  reviewed_on  review_reference
```

Fields are tab-separated, in that exact order. Use the existing secure database
reviewed seed change in `backend/src/main/resources/catalogue/approved-sight-score-seeds.tsv` instead.
The whole batch rolls back on malformed/duplicate rows or unpublished IDs.
Never execute in production without editorial approval. Upserts update current
values; omitted rows are retained. The importer does not verify factual claims,
so approval is a human prerequisite, not a side effect of running SQL.
