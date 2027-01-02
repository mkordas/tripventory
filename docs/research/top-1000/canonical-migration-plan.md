# Canonical migration implementation and verification

Reviewed against the current pinned ownership at `7d5289c`. The reviewed identity bindings are implemented in the source catalogue and importer. The live database has not been inspected or migrated in this session; the acceptance checks below remain necessary. Seven same-place findings and one separate Everest association must be reconciled together with the art edition. Do not activate `unesco-curated-map.tsv` in isolation; a green research audit is not proof of database safety.

| Curated slug | UNESCO ref | Relation | Curated art reservation | Current property art reservation | Required disposition |
|---|---:|---|---|---|---|
| `yellowstone` | 28 | SAME_ENTITY | `sight-yellowstone` (non-unesco/07) | `unesco-28` (unesco-natural/05) | Keep the curated UUID; the importer retires only an unreferenced legacy UNESCO owner. Both artwork reservations remain. |
| `everglades` | 76 | SAME_ENTITY | `sight-everglades` (non-unesco/07) | `unesco-76` (unesco-natural/05) | Keep the curated UUID; the importer retires only an unreferenced legacy UNESCO owner. Both artwork reservations remain. |
| `serengeti` | 156 | SAME_ENTITY | `sight-serengeti` (non-unesco/01) | `unesco-156` (unesco-natural/01) | Keep the curated UUID; the importer retires only an unreferenced legacy UNESCO owner. Both artwork reservations remain. |
| `kakadu` | 147 | SAME_ENTITY | `sight-kakadu` (non-unesco/02) | `unesco-147` (unesco-cultural/05) | Keep the curated UUID; the importer retires only an unreferenced legacy UNESCO owner. Both artwork reservations remain. |
| `virunga` | 63 | SAME_ENTITY | `sight-virunga` (non-unesco/01) | `unesco-63` (unesco-natural/01) | Keep the curated UUID; the importer retires only an unreferenced legacy UNESCO owner. Both artwork reservations remain. |
| `lalibela` | 18 | SAME_ENTITY | `sight-lalibela` (non-unesco/01) | `unesco-18` (unesco-cultural/01) | Keep the curated UUID; the importer retires only an unreferenced legacy UNESCO owner. Both artwork reservations remain. |
| `sagarmatha` | 120 | SAME_ENTITY | `sight-sagarmatha` (non-unesco/03) | `sight-everest` (unesco-natural/03) | Keep the curated UUID; the importer retires only an unreferenced legacy UNESCO owner. Both artwork reservations remain. |
| `everest` | 120 | RELATED_ONLY | `sight-everest` (unesco-natural/03) | `sight-everest` (unesco-natural/03) | Keep Everest's summit identity, primary curated point and art key. The importer removes the incorrect UNESCO designation from the exact unreferenced legacy owner and links the park. |

## Pre-release implementation direction (owner clarification, December 17)

The owner confirmed the application has no users yet and delegated the implementation choice to maximize product quality. Prefer the clean pre-release catalogue over a new permanent historical alias/projection subsystem built for these eight corrections.

- Each of the seven same-place pairs has one active canonical ID. Attach the correct UNESCO designation to that place. Reuse an existing deterministic ID rather than introducing a third ID. Sagarmatha is a subordinate visitor experience in the flagship ranking, not a second flagship card; preserve the real park identity for the UNESCO catalogue.
- Owner clarification: show Mount Everest as the only flagship/ranked attraction for this pair; Sagarmatha National Park belongs in its detail view as a separately confirmable subattraction. This is editorial navigation, not geographical containment. The actual park retains the distinct UNESCO 120 identity in the complete UNESCO catalogue; never attach the designation to the summit or automatically award either visit. The curated park is now the canonical UNESCO 120 owner, without a second flagship card.
- Choose one factually accurate, visually strongest illustration per canonical place using the existing art review criteria. Keep protected signature assets and existing retired art reservations; correct the registry and compiled pack together. Do not retain duplicate active catalogue cards to preserve art ownership.
- Fresh installs must contain the corrected catalogue. Upgraded development databases must reconcile empty/unreferenced legacy records idempotently; if actual referenced records exist, fail closed for those records rather than silently deleting or reassigning them. No production or personal data reset is authorized by the absence of launched users. Do not build a speculative migration subsystem for hypothetical historical data; retain the existing safe guards and investigate any actual reference conflicts.
- These product decisions are settled. The remaining work is implementation and verification, not further owner selection between UUID or artwork techniques.

## Required execution contract

1. Inventory the actual `UNESCO_WHC` external-ID owner and deterministic curated UUID for each row on a representative existing database. Compare both against the pinned source record; do not assume the generated UNESCO UUID still owns the property. Inventory references from visits (including archived/restored), collection memberships, achievement definitions and confirmations, Want history, and all other foreign keys; inspect raw export and erasure paths as well as read-time projections. No production database access was available for this review.
2. Reconcile unreferenced legacy catalogue identities through the existing importer and retirement path. If the preflight reveals actual history or offline references, preserve original evidence IDs and attribution and stop on ambiguity rather than inventing a permanent alias subsystem for hypothetical records. Do not move Everest summit visits to Sagarmatha National Park: these are different destinations. Preserve any user evidence recorded against the old owner, and do not infer which experience it meant from an ID or proximity. Resolve ambiguity explicitly rather than inventing a historical visit.
3. Reconcile art registry/briefs, assignments, aliases, artwork reviews and compiled pack ownership together, following the settled pre-release art policy. Keep existing reservations and protected assets; do not silently move a claimed shard or reuse stale visual approvals. Review the chosen canonical illustration for factual and visual quality; a retired unreferenced duplicate does not require historical artwork equivalence.
4. Exercise fresh and upgraded PostgreSQL/PostGIS installations: existing referenced and unreferenced identities, archived history, repeated imports, explicit confirmations, Want conflicts, country sides, collection progress, snapshot/map/search/footprint, export/erasure and offline reconciliation. Verify unchanged actual user evidence (if any is found), exactly one active place per approved identity, the chosen illustration's quality and preservation of pinned reservations. Require stable historical lookup only for legacy IDs with actual references identified by the preflight; unreferenced retired duplicate IDs need no new lookup subsystem. Only after these checks may the ledger entries be removed and the production duplicate decisions retired. Never bypass the publication gate.

## Read-only database preflight

From the repository checkout, with PostgreSQL connection settings supplied securely through the usual psql environment (do not put credentials in the repository or PR), run against a representative upgraded database:

```sh
set -o pipefail
python3 docs/research/top-1000/canonical_migration_preflight.py | psql -X -v ON_ERROR_STOP=1
```

The generator consumes the reviewed canonical migration roster, computes the two distinct deterministic UUID formats, and lists actual external-ID and place-detail owners. It inventories aggregate counts across direct canonical foreign keys, achievement-parent foreign keys and conventional UUID columns. It runs in a read-only repeatable-read transaction with a statement timeout and reports no personal identifiers. It is not a complete scan of opaque JSON, archives, offline payloads or external clients; those require separate verification. No counts have been collected from a live or staging database in this session. A zero count is not migration authorization.

After the inventory the script fails closed. Any visit (archived included), achievement confirmation (revoked included), Want record or collection membership (user-owned, or a system set other than `WORLD_UNESCO`) on an identity that the roster retires, or any confirmation of an achievement that moved to a surviving UNESCO parent, raises `Canonical migration blocked by existing references` with counts only and a non-zero `psql` exit. Only exit 0 together with the final `PREFLIGHT PASSED` line is a pass; without `pipefail` a failed generator looks like success. A database without an imported UNESCO catalogue also fails, so an empty or wrong target cannot pass.

Run it before the first import of a new catalogue edition. A block is a request for review, not an instruction to delete anything:

- **Evidence on a retired identity:** stop. The importer refuses this case for the seven reviewed properties. Resolve ownership explicitly first.
- **Confirmations of a replaced achievement:** the succession roster keeps their IDs and credit, so nothing needs rewriting. Record the counts and the owner's acceptance in the release notes, then import. Later runs keep reporting these confirmations by design.

The gate does not cover `auto_visit_suppression`, live moments, opaque JSON or offline payloads. The inventory lists the first two if they reference a roster identity.

## Everest flagship decision

The owner explicitly prefers Everest over the larger, less recognizable park as the ranked destination. The selected shortlist already contains `everest`, not `sagarmatha`. The latter now has an explicit `RELATED_ACHIEVEMENT` link to `everest/sagarmatha-national-park`, a manual criterion in seven languages with no artificial point coordinate. The corrected map assigns 120 to Sagarmatha; Everest has a non-identity heritage association. The importer and test cover the legacy owner correction, not a transfer of evidence. A visit to the park does not prove a summit ascent, and an ascent from Tibet does not prove a Nepal-side park visit.

## Implemented catalogue edition

The seven same-entity rows and Everest RELATED_ONLY row are now in `canonical-migrations.tsv`; the publication gate validates the actual catalogue identities and separate relation. `pending-canonical-migrations.tsv` is empty. The importer fails closed if an affected legacy owner has user evidence or an unexpected identity; no existing user data is deleted. Fresh and legacy-owner regression tests cover ownership and the Everest/Sagarmatha distinction, including an explicit Want-revision conflict. The art registry uses 1,474 active canonical keys, 100 aliases, unchanged reserved shard ownership and draft briefs for the affected subjects. No reviewed artwork or compiled signature pack was replaced. Tests and live deployment must be verified before calling the operational migration complete.

## Curated places with the id of their UNESCO property

The owner decided on 2027-01-01 that every place exists once in the app and that the UNESCO id is the primary one (OP-08). `unesco-primary.tsv` lists the curated places that are a UNESCO property and have its id: Lake Baikal (754), West Lake (1334), the Great Wall (438), Vatnajökull (1604) and the Galápagos Islands (1). The name, category, country, point and drawing come from the curated row.

The full OP-08 catalogue edition is delivered in one change, with a guarded one-way identity cutover. It does not silently rewrite history or choose between competing user records. On 2027-01-02 the owner requested the entire edition together and stated that production has no users; activation still verifies the actual database, rather than treating that statement as evidence that old references do not exist.

- V1293 is additive schema preparation only. The first catalogue transaction locks and rechecks the affected data, requires the reviewed catalogue ownership, and fails closed if any obsolete identifier has a user, opaque or otherwise unreviewed reference.
- It rebuilds only the approved public catalogue rows, retaining the UNESCO UUID. Existing visits, wishes, receipts, confirmations and personal collection data on the kept IDs are unchanged. If old user evidence exists, stop; a separate reversible and verified history-preserving migration is required instead of deduplication, deletion or guessing.
- The retired identity stays as a permanent `MERGED` alias. Old client requests resolve through the existing canonical resolver; the epoch receipt prevents accidental reruns. A fresh database can activate in its ordinary initial import.

### Existing-database activation

On 2027-01-02 the owner chose to run the cutover as a step of the deployment workflow. The database is Neon in Frankfurt (#1153), so there is no provider backup that this workflow could order. Start `hourly.yml` on `main` with `identity_cutover=check`, then with `activate`.

`check` leaves the service open. A revision without traffic asks the real server and is removed again. It fails in these cases:

- The server is not Neon.
- The registry does not show the image of the running version, which the way back needs.
- The service does not own the database, or may not read every table.
- Copying a database, or exchanging two names in one transaction, does not work. This is tried on empty databases.
- The database has settings of its own, which a copy does not take along.
- There is no room for a second copy, or the name for the way back is taken.
- A retired id has a reference.

It prints only these answers, sizes, the number of sessions of other roles, and table names. While it runs, its address is public and shows the same.

`activate` does this in order:

1. Repeats `check`. Then it makes sure that one revision has all traffic and that no instance is kept running. Otherwise nothing changes.
2. Closes the service to the public, scales it to zero and waits until a running request can no longer write.
3. Starts the new version with approval. Before Flyway runs, `CatalogueCutoverBackup` copies the whole database inside the same server (`<database>_before_unesco_primary`) and compares the number and the content of the rows of every table. PostgreSQL refuses the copy while anyone else is connected.
4. Runs the guarded cutover in one transaction.
5. Starts the same version without approval and waits for `/actuator/health/catalogueIdentitySteady`. That answer is UP only if the receipt is committed in the database and the approval is gone. Then the service is marked with the label `identity-cutover` and opened.

If a step fails, or the run is cancelled or lost, the job `identity` tries to open the service again. It first stops an instance that may still change the database. Then it asks the database: with `prove-pending` the new version answers only if the cutover was not committed, and with `prove-complete` only if it was. Both decide before Flyway changes anything. It chooses an image only on one of these proofs. Without a proof the service stays closed and nothing is guessed; start `identity_cutover=recover` when the server answers again. The service itself keeps the state, in an environment variable with the previous image. Do not retry by weakening the guard or deleting old records.

The guard refuses any visit, wish, achievement or collection entry on one of the old ids, also a closed one. It also refuses private binary content that it cannot read: a connected mailbox and a story draft, which expires after seven days. The workflow prints the table name if it may read the log. A local database of a developer needs `TRIPVENTORY_CATALOGUE_IDENTITY_CUTOVER_APPROVED=true` once, or a fresh volume.

Rehearsed on 2027-01-02 on PostGIS with a database that `main` created, plus 30,000 synthetic places: the check while the previous version served, copy and cutover on a quarter of one processor (114 seconds of the 240 that the startup probe allows), the receipt without approval, the refused `prove-pending`, the copy put back, and the previous version on it. The rehearsal ran on plain PostgreSQL. It proves nothing about the real Neon and Cloud Run. `check` tries the steps there, but not the copy of the real database and not the time it takes.

Until the public receipt is there, `revision.py` holds every ordinary Web deployment. The migration has the highest number, so that an older version still starts after it. A lower number would make Flyway refuse the older version.

The copy holds private data and is for this cutover only. Remove it within seven days with `identity_cutover=drop-backup`. To go back while it exists, the owner can start `identity_cutover=restore-backup`. It first asks, with the service open, whether the copy can come back. Then it closes and stops the service, exchanges the two databases in one transaction, and starts the previous version. If the exchange fails, the version after the cutover opens again with all data. After a way back, writes made since the cutover are no longer in the app. They stay in `<database>_after_unesco_primary` until the owner removes it, and until then a new cutover is refused. Grants of the database to other roles are not in the copy. Do not put a binary from before the cutover on the new database: it recreates retired rows or does not start.

The exact fresh/legacy PostGIS integration tests, concurrent/rollback behavior, native/web CI and current visual evidence are release prerequisites; no production migration is claimed until these and operational verification actually pass.

The reviewed drawings of the three UNESCO records stay in the edition but are no longer shown. `everest` with 120 and `iguazu-falls` with 303 and 355 are different places and stay apart. The places of `unesco-curated-map.tsv` already are one record each and keep their id, because a change would only rename it.

## Le Morne Brabant and UNESCO 1259 (TV-1270)

The owner decided on 2026-12-26 that the UNESCO identity survives. This is the reverse of the seven rows above: no curated sight ever existed for Le Morne, so nothing takes over the property and nothing is added to `unesco-curated-map.tsv`. The roster relation is `UNESCO_CANONICAL`.

| Input | Before | After |
|---|---|---|
| Active place | `UNESCO_WHC` 1259, generated ID `92f2ad7c-5506-3f20-9539-e20af7149f09` | Unchanged. The only Le Morne place |
| Research key | `le-morne-brabant`, resolved through the achievement's coordinate | `unesco-1259`, alias “Le Morne Cultural Landscape”, on the property's own point. The coordinate mapping is redundant and removed |
| Achievement | `mauritius/le-morne-brabant`, version 2 (`le-morne-brabant-v2`) | `unesco-1259/le-morne-brabant`, version 1. Same seven-locale copy, point, tier and drawing |
| Succession | `le-morne-brabant` → `le-morne-brabant-v2` | Extended with `mauritius/le-morne-brabant-v2` → `unesco-1259/le-morne-brabant` |
| Art | `unesco-1259` reserved in `unesco-cultural/02` | Unchanged. No curated reservation existed. `sight-mauritius` stays with the island |

- An achievement has no ID of its own. Its key is the parent UUID plus the slug, so a new parent means a new key, exactly as for Blue Mountain Peak (UNESCO 1356). Earlier definitions, confirmation IDs and their credit stay under the island parent. Credit moves only when the traveller confirms the new milestone, and returns if they revoke it.
- Drawings are keyed by the current parent, so an earlier confirmation still shown under the island has the status badge instead of its drawing. Blue Mountain Peak and Jungfraujoch already behave this way.
- The publication gate rejects a curated twin for the slug, a second curated owner of 1259, a returning `le-morne-brabant` research key and any catalogue where the `le-morne-brabant` achievement is missing or belongs to another parent. It matches that exact slug, not a renamed achievement.
- `ratings/manifest.tsv` is frozen. Its single `attractions-23` key was replaced in place as a documented exception; batch ownership, order and the rating itself did not change.
