# Canonical migration preflight (not applied)

Reviewed against the current pinned ownership at `7d5289c`. This is a proposed operational plan, not an executed migration or approval to alter user evidence. Seven same-place findings and one separate Everest association must be reconciled together with the art edition. Do not activate `unesco-curated-map.tsv` in isolation; a green research audit is not proof of database safety.

| Curated slug | UNESCO ref | Relation | Curated art reservation | Current property art reservation | Required disposition |
|---|---:|---|---|---|---|
| `yellowstone` | 28 | SAME_ENTITY | `sight-yellowstone` (non-unesco/07) | `unesco-28` (unesco-natural/05) | Keep curated canonical UUID and reconcile the distinct UNESCO-owned record only after references are safely projected/preserved; retain both art reservations. |
| `everglades` | 76 | SAME_ENTITY | `sight-everglades` (non-unesco/07) | `unesco-76` (unesco-natural/05) | Keep curated canonical UUID and reconcile the distinct UNESCO-owned record only after references are safely projected/preserved; retain both art reservations. |
| `serengeti` | 156 | SAME_ENTITY | `sight-serengeti` (non-unesco/01) | `unesco-156` (unesco-natural/01) | Keep curated canonical UUID and reconcile the distinct UNESCO-owned record only after references are safely projected/preserved; retain both art reservations. |
| `kakadu` | 147 | SAME_ENTITY | `sight-kakadu` (non-unesco/02) | `unesco-147` (unesco-cultural/05) | Keep curated canonical UUID and reconcile the distinct UNESCO-owned record only after references are safely projected/preserved; retain both art reservations. |
| `virunga` | 63 | SAME_ENTITY | `sight-virunga` (non-unesco/01) | `unesco-63` (unesco-natural/01) | Keep curated canonical UUID and reconcile the distinct UNESCO-owned record only after references are safely projected/preserved; retain both art reservations. |
| `lalibela` | 18 | SAME_ENTITY | `sight-lalibela` (non-unesco/01) | `unesco-18` (unesco-cultural/01) | Keep curated canonical UUID and reconcile the distinct UNESCO-owned record only after references are safely projected/preserved; retain both art reservations. |
| `sagarmatha` | 120 | SAME_ENTITY | `sight-sagarmatha` (non-unesco/03) | `sight-everest` (unesco-natural/03) | Keep curated canonical UUID and reconcile the distinct UNESCO-owned record only after references are safely projected/preserved; retain both art reservations. |
| `everest` | 120 | RELATED_ONLY | `sight-everest` (unesco-natural/03) | `sight-everest` (unesco-natural/03) | Keep Everest summit identity, geometry, art and history; remove only the incorrect UNESCO ownership after the park owner is reconciled. |

## Pre-release implementation direction (owner clarification, December 17)

The owner confirmed the application has no users yet and delegated the implementation choice to maximize product quality. Prefer the clean pre-release catalogue over a new permanent historical alias/projection subsystem built for these eight corrections.

- Each of the seven same-place pairs has one active curated canonical ID, one place card and one map location. Attach the correct UNESCO designation to that place. Keep the existing deterministic curated ID rather than introducing a third ID.
- Everest is the mountain; Sagarmatha National Park is a distinct attraction carrying UNESCO 120. Keep a non-identity relationship only; visiting one must not automatically mark the other visited.
- Choose one factually accurate, visually strongest illustration per canonical place using the existing art review criteria. Keep protected signature assets and existing retired art reservations; correct the registry and compiled pack together. Do not retain duplicate active catalogue cards to preserve art ownership.
- Fresh installs must contain the corrected catalogue. Upgraded development databases must reconcile empty/unreferenced legacy records idempotently; if actual referenced records exist, fail closed for those records rather than silently deleting or reassigning them. No production or personal data reset is authorized by the absence of launched users. Do not build a speculative migration subsystem for hypothetical historical data; retain the existing safe guards and investigate any actual reference conflicts.
- These product decisions are settled. The remaining work is implementation and verification, not further owner selection between UUID or artwork techniques.

## Required execution contract

1. Inventory the actual `UNESCO_WHC` external-ID owner and deterministic curated UUID for each row on a representative existing database. Compare both against the pinned source record; do not assume the generated UNESCO UUID still owns the property. Inventory references from visits (including archived/restored), collection memberships, achievement definitions and confirmations, Want history, and all other foreign keys; inspect raw export and erasure paths as well as read-time projections. No production database access was available for this review.
2. Reconcile unreferenced legacy catalogue identities through the existing importer and retirement path. If the preflight reveals actual history or offline references, preserve original evidence IDs and attribution and stop on ambiguity rather than inventing a permanent alias subsystem for hypothetical records. Do not move Everest summit visits to Sagarmatha National Park: these are different destinations. Preserve any user evidence recorded against the old owner, and do not infer which experience it meant from an ID or proximity. Resolve ambiguity explicitly rather than inventing a historical visit.
3. Reconcile art registry/briefs, assignments, aliases, artwork reviews and compiled pack ownership in a coordinated owner-reviewed edition. Keep existing reservations and protected assets; do not silently move a claimed shard or reuse stale visual approvals. The six old UNESCO keys and the Everest/Sagarmatha key separation need explicit historical art resolution.
4. Exercise fresh and upgraded PostgreSQL/PostGIS installations: existing referenced and unreferenced identities, archived history, repeated imports, explicit confirmations, Want conflicts, country sides, collection progress, snapshot/map/search/footprint, export/erasure and offline reconciliation. Verify identical raw historical evidence and exactly one active place per approved identity; verify art equivalence and stable historical lookup. Only after these checks may the ledger entries be removed and the production duplicate decisions retired. Never bypass the publication gate.

## Read-only database preflight

From the repository checkout, with PostgreSQL connection settings supplied securely through the usual psql environment (do not put credentials in the repository or PR), run against a representative upgraded database:

```sh
python3 docs/research/top-1000/canonical_migration_preflight.py | psql -X -v ON_ERROR_STOP=1
```

The generator consumes the pending migration roster, computes the two distinct deterministic UUID formats, and lists actual external-ID and place-detail owners. It inventories aggregate counts across direct canonical foreign keys, achievement-parent foreign keys and conventional UUID columns. It runs in a read-only repeatable-read transaction with a statement timeout and reports no personal identifiers. It is not a complete scan of opaque JSON, archives, offline payloads or external clients; those require separate verification. No counts have been collected from a live or staging database in this session. A zero count is not migration authorization.
