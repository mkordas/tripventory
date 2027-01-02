# Tripventory production runbook

This runbook covers the owner-controlled Google Cloud infrastructure described by
`deploy/gcp`. The existing live service behind tripventory.app is production
under OP-07; its normal qualified green-main delivery is documented in
[RELEASE_RUNBOOK.md](RELEASE_RUNBOOK.md). TV-1071 supplies operational source
files only and does not prove that the proposed monitoring, backups or recovery
targets are configured. TV-275 remains the gate for separate infrastructure,
store and recovery qualification; TV-1070 records recovery-target acceptance.

## Operating targets

| Target | Value | Status | Evidence |
|---|---|---|---|
| Recovery point objective (RPO) | 24 hours | Proposed | TV-1070 records owner acceptance |
| Recovery time objective (RTO) | 4 hours | Proposed | TV-1070 records owner acceptance |
| Restore verification | Fixed local PostGIS drill | Required | `scripts/ops/restore-drill.sh` |

The proposed RPO assumes the automated Cloud SQL backup and PITR settings from
the IaC are enabled in the owner's project. The proposed RTO includes triage,
owner authorization, restore, smoke verification, and traffic cutover; it does
not promise automatic failover.

## Deploy

<a id="deployment"></a>
### Deployment procedure

1. Confirm the owner-approved production project, billing budget, image, OAuth
   values, and cutover from TV-275. Do not improvise missing owner decisions.
2. Record the exact Git commit, image digest, Terraform plan, database backup
   state, and approver in the incident or release log.
3. Run the credential-free IaC and monitoring checks from the exact release
   commit, then review the Terraform plan against the previous applied state.
4. Apply the approved Terraform state with the owner's authorized environment.
   The backend starts with forward-only Flyway migrations; never use a down
   migration to reverse a production schema change.
5. Route a small test share of traffic to the new Cloud Run revision, then
   verify `/actuator/health`, sign-in, a signed-in read, and one database write.
6. Confirm the selected monitoring policies are present in the owner's project
   with the values in `deploy/gcp/monitoring/alert-policies.yaml`, and that the
   alert channel routes to the current on-call owner.
7. Increase traffic only while the health, 5xx, and p95 alerts remain green.
   Record the final revision and traffic split.

Deployment is blocked by: an unreviewed plan, a red exact-commit gate, a failed
health or authenticated smoke check, an unreachable alert channel, or an
unresolved owner decision. A synthetic or local check is not production
evidence.

## Rollback

<a id="rollback"></a>
### Application and infrastructure rollback

1. Declare an incident and record the triggering deploy, time, symptom, and
   exact revision.
2. For a bad image or configuration, move 100% of traffic to the last revision
   that passed the release checks. Use the owner's authorized Cloud Run tooling;
   do not delete the bad revision before its logs and metrics are captured.
3. Verify `/actuator/health`, sign-in, and one signed-in read/write. Keep the
   bad revision available for diagnosis until the incident is closed.
4. If Terraform itself is faulty, stop changes, capture `terraform plan`, and
   restore the previous reviewed Terraform state with the owner's authorized
   pipeline. Do not run exploratory `apply` commands.
5. If a forward-only migration has already changed production data, do not run a
   reverse migration. Use the restore procedure and owner decision below.

Database rollback is not an application rollback. Only restore the database
when data corruption, unrecoverable migration failure, or an owner-approved
data-loss decision makes the backup strictly better than current state.

## Restore

<a id="restore"></a>
### Database restore procedure

1. Declare a severity-1 incident, record the current UTC time, and ask the
   owner for explicit restore authorization. Do not restore a production
   database “to see what happens.”
2. Identify the last usable backup and the acceptable data-loss point. Check
   backup status, PITR availability, and the incident's evidence before choosing
   a target time.
3. Prefer an isolated clone or new instance for validation. Never point a
   candidate restore at live application traffic.
4. Restore with the owner's authorized Cloud SQL workflow, run the fixed
   smoke queries, and record the start/end UTC timestamps. For a custom-format
   `pg_dump`, the repository drill is:

   ```bash
   bash scripts/ops/restore-drill.sh \
     --dump /path/to/tripventory.dump \
     --record /path/to/restore-record.json
   ```

5. The drill must report a completed PostGIS restore, bounded reads of the restored application tables, a working PostGIS geometry operation, and a nonnegative duration. A missing duration, failed
   smoke query, or container cleanup failure is a failed drill.
6. Obtain owner approval, reconfigure the application connection to the restored
   database, deploy/roll back the compatible application revision, and verify a
   signed-in read/write.
7. Record the actual RPO and RTO, the selected backup, the smoke results, the
   exact application revision, and any data loss. Compare the result with the
   proposed 24-hour RPO and 4-hour RTO and file the owner decision.

The workflow creates a synthetic source database, exports a custom-format
`pg_dump`, and executes both application-schema and explicit `--synthetic` probe checks. The restore container uses the Cloud SQL PostgreSQL major version (17). The synthetic result does not prove a real backup or production extension-version parity. No production data, credentials, or network-facing database is used.

## Incident response

<a id="incident-response"></a>
### Severity and response

| Severity | Definition | Response |
|---|---|---|
| SEV1 | Confirmed data loss/corruption, unauthorized access, privacy exposure, or complete outage | Owner on-call immediately; contain, preserve evidence, revoke live links if relevant, and start restore/rotation |
| SEV2 | A release gate failed, a required alert is unresolved, or a major flow is impaired | Respond within one hour; decide rollback/hold; keep the draft or release blocked |
| SEV3 | Cost, warning, or noncritical operational drift | Open a bounded ticket with evidence and the smallest owner decision needed |

1. Record the UTC start time, reporter, symptoms, affected revision, alerts, and
   initial hypothesis before making a production change.
2. Prefer containment to diagnosis under pressure: roll back the last known-good
   revision, stop billable resources after budget breach, or isolate the database.
3. Keep evidence in the incident record, not in application logs. Do not copy
   user data, raw tokens, coordinates, or credentials into tickets or messages.
4. Update the owner with current state, evidence, the next action, and the exact
   decision needed. Keep unknowns explicit.
5. Before closing, verify the alert that detected the issue, document the root
   cause and prevention, and rerun the applicable exact-commit gate.

<a id="revoke-live-links"></a>
### Revoke all live links

Use this immediately for suspected token leakage, privacy exposure, unauthorized
access, or a compromise of a share-token signing/pepper secret. Run it with the
production database owner's authorized SQL tool and record the row count.

```sql
BEGIN;
UPDATE redacted_share_snapshot
SET revoked_at = now()
WHERE revoked_at IS NULL;
COMMIT;
```

When TV-1052's `live_link` table exists in the deployed schema, run this as a
separate transaction after the snapshot revocation:

```sql
BEGIN;
UPDATE live_link
SET revoked_at = now()
WHERE revoked_at IS NULL;
COMMIT;
```

Afterward verify with:

```sql
SELECT
  (SELECT count(*) FROM redacted_share_snapshot WHERE revoked_at IS NULL) AS active_snapshots,
  CASE WHEN to_regclass('public.live_link') IS NULL
       THEN 0
       ELSE (SELECT count(*) FROM live_link WHERE revoked_at IS NULL)
  END AS active_live_links;
```

The expected result is `0` for both columns. Application caches may hide a link
briefly; the database state is authoritative and the incident stays open until a
fresh request returns 404.

## Key rotation

<a id="oauth-rotation"></a>
### OAuth credentials and identifiers

1. Rotate the owner-managed OAuth client secret in the identity provider using
   its supported console/API. The backend validates Google issuer, subject, and
   client ID; it does not require or store a Google client secret.
2. Add or remove an approved client ID in the owner's authorized configuration
   for `GOOGLE_OAUTH_CLIENT_IDS`. Never guess or broaden the accepted client ID.
3. Deploy the new configuration, then verify sign-in with an approved account
   and confirm rejected sign-in for an unapproved client.
4. Keep `GOOGLE_OAUTH_ISSUERS` and `GOOGLE_OAUTH_JWKS_URI` aligned with the
   provider's documented issuer and key set. If a provider rotation changes
   either value, treat it as a release gate, not a silent edit.
5. Record the UTC rotation time, operator, exact client IDs, and verification.
   Never record a client secret.

<a id="vapid-rotation"></a>
### VAPID key pair

1. Generate a fresh ES256 P-256 VAPID key pair with the reviewed push library
   or provider-approved tool. Do not hand-write cryptography.
2. Store the new `TRIPVENTORY_VAPID_PUBLIC_KEY` and
   `TRIPVENTORY_VAPID_PRIVATE_KEY` through the owner's approved secret workflow.
   Both values must change together.
3. Deploy the new key pair, then verify that push is on, a test subscription
   receives an empty VAPID-authenticated notification, and push remains off if
   either key is absent.
4. If the private key may have leaked, first revoke affected live links, remove
   the compromised secret version, deploy the replacement, and only then reissue
   user-visible links.
5. Record the UTC rotation time, new public key fingerprint, test subscription
   result, and secret version. Never log the private key.

<a id="share-token-pepper-rotation"></a>
### Share-token pepper

1. Before rotating, revoke all live links and redacted snapshots using the
   procedure above. A pepper change can invalidate lookups and must never be
   attempted as an in-place compatibility experiment.
2. Generate a new high-entropy value with the owner-approved secret tool and
   store it as `TRIPVENTORY_SHARE_TOKEN_PEPPER`. Do not reuse, prefix, or derive
   it from another secret.
3. Deploy the application revision that consumes the pepper in the reviewed
   share-token codec. Verify that old revoked links return 404 and a newly
   created test link resolves only while authorized.
4. Remove the old pepper secret version only after the new revision is stable and
   the owner confirms that no rollback will need the old value.
5. Record the UTC rotation time, link revocation count, deployment revision, and
   404/success verification. Never record the pepper itself.

## Alerts and actions

The source policy list is `deploy/gcp/monitoring/alert-policies.yaml`.
`scripts/test-gcp-monitoring.sh` rejects a policy whose anchor is missing here.

| Policy | Trigger | First action |
|---|---|---|
| [Health endpoint unavailable](#uptime-health-endpoint) | `/actuator/health` fails | Treat as an outage and start [incident response](#incident-response) |
| [HTTP 5xx rate high](#http-5xx-rate) | More than 2% for 5 minutes | [Roll back](#rollback) or stop the rollout, then diagnose |
| [p95 latency high](#p95-latency) | Above 1.5 seconds for 5 minutes | Check revision and database pressure; [roll back](#rollback) if user impact |
| [Cloud SQL CPU high](#cloud-sql-cpu) | Above 80% for 5 minutes | Inspect query load and block risky imports; require owner approval for paid capacity |
| [Cloud SQL storage high](#cloud-sql-storage) | Above 80% for 5 minutes | Inspect growth and exports; arrange approved capacity before saturation |
| [Budget 50%](#budget-50) | 50% of approved budget | Open a cost ticket and obtain an owner decision before more spending |
| [Budget 90%](#budget-90) | 90% of approved budget | Freeze nonessential work and request an explicit budget/shutdown decision |
| [Budget 100%](#budget-100) | 100% of approved budget | Stop billable resources unless the owner explicitly approves continued spend |

<a id="uptime-health-endpoint"></a>
### Health endpoint unavailable

Confirm whether Cloud Run is unavailable or only the health route is failing.
Compare the revision, 5xx rate, and latency. If traffic cannot reach a healthy
revision, treat it as SEV1. If only a new revision is unhealthy, move traffic to
the last known-good revision. Never remove the alert to make a deploy green.

<a id="http-5xx-rate"></a>
### HTTP 5xx rate above 2%

Capture the affected route, revision, status distribution, and recent deploy.
If the rate began with the release, immediately move traffic to the last
known-good revision. Do not retry user-visible requests in a loop. Investigate
database and dependency failures only after user impact is contained.

<a id="p95-latency"></a>
### p95 latency above 1.5 seconds

Check whether the increase is global or concentrated in one route, revision, or
region. Inspect Cloud SQL CPU/storage and the exact release's query changes.
If latency makes a core flow unusable, roll back first and investigate after.
Otherwise hold the rollout, collect bounded evidence, and require an owner
decision before adding paid capacity.

<a id="cloud-sql-cpu"></a>
### Cloud SQL CPU above 80%

Identify long-running or repeated queries and any import/batch traffic. Stop or
pause nonessential owner-controlled work. Do not run broad catalog imports or
unbounded graph queries. Paid tier or storage scaling requires the owner's
explicit cost approval, especially because the current approved budget is EUR 0.

<a id="cloud-sql-storage"></a>
### Cloud SQL storage above 80%

Check database size, backup/export artifacts, and unusual log or row growth.
Do not delete production data without the deletion procedure and owner decision.
Ask the owner for approved capacity if storage remains above 80% after bounded
cleanup of non-user artifacts. Keep the restore drill current while investigating.

<a id="budget-50"></a>
### Budget at 50%

Open a cost incident immediately. Compare current spend by service against the
last reviewed dossier and identify the smallest change that caused it. No
additional billable work is allowed without an explicit owner budget decision.

<a id="budget-90"></a>
### Budget at 90%

Freeze nonessential billable work and require the owner to choose one of:
increase the approved budget, reduce resources, or shut down. Record the
projected monthly cost and remaining runway. Do not continue work by silently
changing the approved EUR 0 target.

<a id="budget-100"></a>
### Budget at 100%

Stop billable resources unless the owner explicitly approves continued spending.
Preserve incident evidence in an already-approved location, revoke public
traffic if needed, and keep required legal or owner-requested data available.
Do not delete user data as a cost-control action.

## On-call checklist

Before taking call:

- Confirm access to the owner-approved deployment channel, project dashboard,
  incident log, and authorized restore/secret workflows.
- Verify the latest exact-commit release gates, monitoring policy set, and the
  date/result of the last restore drill.
- Know the current approved budget and the fact that spending changes need an
  owner decision.

On every page:

1. Record UTC start time and evidence.
2. Check `/actuator/health`, current revision, 5xx rate, p95 latency, and Cloud
   SQL CPU/storage in that order.
3. Classify severity and choose containment, rollback, restore, link revocation,
   or key rotation from this runbook.
4. State the exact owner decision when one is needed; do not guess.
5. Record actions, timestamps, verification, and the actual recovery time.

After the incident:

- Confirm every applicable alert fired or explain why it did not.
- Rerun the affected exact-commit gate and restore drill when recovery changed
  the database path or procedure.
- Record the root cause, prevention, owner decision, and remaining unknowns.
