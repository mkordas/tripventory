# One-shot public catalogue identity cutover (OP-08, #1293)

This is an operationally gated one-way migration, **not an automatic hourly update**.
The existing deployment is Cloud Run service `tripventory-test`, project
`tripventory-test`, region `europe-west3`. The Terraform example is a dry plan
and does not establish the live database provider. The automation intentionally
supports only an independently matched private-IP Cloud SQL PostgreSQL instance
with the existing deployer's already-authorized credentials, direct TLS
connectivity, a pinned per-instance CA, no unreviewed writer roles/resources, and
verified standard backup/recovery metadata. Any other provider or unavailable
permission/connectivity stops before service interruption. Do not create a new
credential, role, instance, network, service, or paid recovery clone to satisfy
the check.

## Admission

Use the protected main-only **Catalogue identity one-shot cutover** workflow.
Its default `check` makes read-only queries (including IAM testIamPermissions
POSTs, which do not change IAM). No image push, backup creation, Cloud Run
mutation or database writes occur in this mode. It must succeed before
`activate` and the activation confirmation can be selected. The exact current
main SHA must have a successful push Tripventory CI with unique deployable web
and backend artifacts.

An existing administrator must establish the complete writer topology,
including clients outside Cloud Run and exclusive custody of the runtime DB
credential. A zero session count alone is not proof that an external writer
cannot reconnect. An independently inspected prior successful restore operation
of the actual DB instance (within 90 days) and a recent successful backup
(within 7 days) are required. Backup metadata does not prove a new restore was
performed. The workflow verifies these with the actual provider; no restore
is invoked. Restore to the existing instance overwrites its data/PITR and is
never an automated rollback.

Protected environment variable `TEST_CUTOVER_PROOF` must be populated only
from the actual verified topology and prior recovery evidence, never a guessed
configuration or unchecked checkbox. The shape is:

```json
{
  "edition": "unesco-primary-v1",
  "targetSha": "<exact green current main SHA>",
  "liveSha": "<exact currently served SHA>",
  "service": "projects/tripventory-test/locations/europe-west3/services/tripventory-test",
  "databaseConnection": "<actual Cloud SQL connectionName>",
  "database": "<actual DB name>",
  "databaseRole": "<actual dedicated runtime role>",
  "verifiedAt": "<actual UTC observation, no more than one hour old>",
  "writerInventorySha256": "<SHA-256 of compact JSON sorted complete Cloud Run resource-name array>",
  "exclusiveCredential": true,
  "externalWritersStopped": true,
  "restoreOperation": "<existing verified provider operation ID>",
  "recoverySource": "verified-cloud-sql-restore-operation"
}
```

The automation independently inventories all Cloud Run regions, services, jobs,
and worker pools; it rejects other resources or incomplete visibility. It also
verifies DB role identity, other login write privileges, sessions and prepared
transactions, exact provider instance, verified TLS and required authorization.
A protected declaration alone cannot override any failed check. If the actual
database is outside this supported profile, direct access is unavailable, a
managed admin role exists with writes, previous rehearsal is not established,
or another external writer can reconnect, stop and establish a separately
reviewed operational plan. This variable is not a secret; do not put passwords,
tokens, signed URLs or personal data in it. The actual DB credential must
already be the pinned same-project runtime secret, accessible under the
existing WIF identity; the script never prints it. No credential permission
expansion is made.

## Activation and recovery

Activation repeats preflight, uses the exact registry image digest (checked
against the current artifact push), and shares the ordinary deployment's
`tripventory-test` concurrency group. Cloud Run changes are ETag-guarded
partial updates, not whole-service replacements. Expected phase receipts:

1. Pin the actual old untagged revision, manually disable at zero, and wait
   the configured old request timeout plus shutdown grace. Confirm zero DB
   sessions in successive reads, unchanged inventory and service ETag.
2. Take the single final on-demand backup on the existing provider, require
   successful operation, exact unique backup ID, successful state and a
   start timestamp after drain. Recheck zero sessions.
3. Stage only the approved exact image, no tags or old traffic, while manual
   scale is zero. Start one candidate with temporary
   `TRIPVENTORY_CATALOGUE_IDENTITY_CUTOVER_APPROVED=true`, using readiness
   gated by committed catalogue identity. Verify both public origins, exact
   revision, readiness and catalogue marker receipt (the temporary candidate
   does not admit ordinary delivery). Create a forward steady-state revision
   from the *same* digest with the approval removed, restore the previous
   autoscaling profile and require the distinct
   /actuator/health/catalogueIdentitySteady receipt on both public origins.
   A committed identity alone is not a completed deployment while approval
   remains enabled; ordinary delivery stays blocked until the steady receipt.

Every phase writes a sanitized durable workflow receipt and the service carries
phase/target/backup labels. Partial/uncertain phases require reconciliation
against actual provider, service and database state before any new action.
The workflow never routes traffic to the old binary, deletes a backup, restores
data, creates an instance or changes IAM. If verification fails after candidate
start, it attempts to disable only that exact candidate and records whether the
stop was verified; otherwise the service state is explicitly unknown. Never
interpret an unsuccessful workflow as evidence the old state is safe or
automatically retry the one-way mutation. Existing ordinary deployments stay
blocked by the separate live catalogue identity admission gate.

References: [Cloud Run manual scaling](https://docs.cloud.google.com/run/docs/configuring/services/manual-scaling),
[service update](https://docs.cloud.google.com/run/docs/reference/rest/v2/projects.locations.services/patch),
[Cloud SQL IAM](https://docs.cloud.google.com/sql/docs/postgres/iam-permissions),
[standard backups](https://docs.cloud.google.com/sql/docs/postgres/backup-recovery/manage-standard-backups),
[restore](https://docs.cloud.google.com/sql/docs/postgres/backup-recovery/restoring).
