# Release runbook

Status: dry-run only (TV-715). Real provisioning, deployment and cutover stay gated on owner approval of TV-275.
Related: [Owner decisions OP-03](../architecture/OWNER_DECISIONS.md) · workflow `.github/workflows/release.yml`.

## 1. Principles

- **Manual only.** The release workflow runs from `workflow_dispatch`. Pushes, pull requests and schedules never deploy.
- **Dry run by default.** `dry_run` is `true` unless a person sets it to `false`. A dry run validates the Gradle verification task graph and writes a plan. It never signs, publishes or calls a cloud API.
- **Staging and production are separate.** Each has its own GitHub environment, secrets and variables. The `production` environment must have required reviewers configured in repository settings.
- **Fail closed.** A non-dry-run release stops before any build or signing step if a required secret or variable is missing. No default values are substituted.
- **No paid resources.** Nothing in this runbook provisions Cloud Run, Cloud SQL, budgets or paid API plans. That happens only under TV-275 after explicit approval.

## 2. Environments and configuration

| Name | Kind | Where | Notes |
| --- | --- | --- | --- |
| `staging` | GitHub environment | Repository settings → Environments | Optional reviewers. Used for rehearsal. |
| `production` | GitHub environment | Repository settings → Environments | **Required reviewers.** Owner approval is the release gate. |
| `ANDROID_KEYSTORE_B64`, `ANDROID_KEY_ALIAS` | environment secrets | per environment | Android signing. Never committed. |
| `IOS_SIGNING_CERT_P12` | environment secret | per environment | iOS signing. Never committed. |
| `GCP_WORKLOAD_IDENTITY_PROVIDER` | environment secret | per environment | Keyless GCP auth. Provisioned under TV-275. |
| `PRODUCTION_HEALTH_URL` | environment variable | `production` | Health endpoint checked after release. |

Rules:

- Secrets are referenced by name only. Do not paste values into the workflow, the runbook, a PR or a chat.
- Keep staging and production signing material separate. A staging key must never sign a production build.
- OAuth client IDs and issuers for each environment are supplied as configuration (`GOOGLE_OAUTH_CLIENT_IDS`, `GOOGLE_OAUTH_ISSUERS`). The backend refuses to start without them.

## 3. Running a dry run

1. Open **Actions → Release (manual, dry run by default) → Run workflow**.
2. Choose `target` (`staging` or `production`). Leave `dry_run` on `true`.
3. Confirm the job summary shows the plan and `Deploy: none`.

A dry run needs no secrets and no environment approval, because the `release` job is skipped.

## 4. Running a real release (blocked until TV-275)

Preconditions, all required:

1. TV-275 is approved by the owner and its cloud resources exist.
2. The target environment has every secret and variable listed in section 2.
3. A staging rehearsal of the same commit has passed (section 6).
4. The release commit is on `main` and CI is green for that commit.

Steps:

1. Run the workflow with `target` set and `dry_run` set to `false`.
2. The `release` job waits for a `production` reviewer to approve (or the `staging` reviewer, if configured).
3. The fail-closed check runs first. If anything is missing, the job stops and nothing is built or signed.
4. The release gate currently exits with an error on purpose. Replacing that gate is part of TV-275, not this change.
5. After a successful release, run the health checks in section 5 and record the release in the release notes.

## 5. Health checks

Run these after every release and after every rollback.

- **Backend liveness:** request the health endpoint for the target. It must return success within the timeout. Use `PRODUCTION_HEALTH_URL` for production.
- **OAuth:** sign in with a test account on the target. The backend must accept the configured Google issuer and client ID. A rejected token from an allowed issuer is a failure.
- **CORS:** a preflight request from the web origin for the target must return the allowed origin and no others. Check against the configured origins, not a wildcard.
- **Database:** the app loads a known trip for a test user. Migrations are forward-only, so confirm the schema version matches the release.
- **Monitoring:** error rate and latency dashboards for the target show no new error class in the first 30 minutes.

Stop the rollout and roll back if any check fails.

## 6. Staging rehearsal

- Run the full dry-run plan for `staging`, then the real `staging` release once TV-275 is approved.
- Use staging data only. Never use production user data in staging.
- Confirm sign-in, trip creation and the health checks in section 5 before promoting.

## 7. Rollback

Backend and web:

1. Identify the last known-good release tag.
2. Re-run the release workflow for that tag with `target` set and `dry_run` set to `false`, after the same approval.
3. Run the health checks in section 5.

Database:

- Migrations are forward-only (`V<ticket>__<slug>.sql`). Do not edit an applied migration.
- To undo a bad migration, ship a new forward migration. If data is damaged, restore from backup (section 8), not by hand-editing rows.

Android and iOS:

- Stores do not allow reverting a published build. Halt the staged rollout, and ship a fixed build with a higher version number.

## 8. Restore drill

Run before the first production release and then at least quarterly.

1. Take a fresh encrypted backup of staging.
2. Restore it into a separate, empty staging database.
3. Run the schema check and a read of a known trip.
4. Record the time taken, the backup ID and any failure in the release notes.
5. Delete the restored database when the drill ends.

The drill must not touch production data. Backup encryption keys are held outside the repository.

## 9. Ownership and approvals

- **Owner:** approves TV-275, budgets, cloud provisioning and the production cutover.
- **Release operator:** starts the workflow and runs health checks.
- **Reviewer:** the `production` environment reviewer approves each real release.

## 10. Open items (external config required)

These are intentionally not done in TV-715:

- Cloud project, IAM and workload identity pool (TV-275)
- Real Android and iOS signing material (TV-275)
- Monitoring and alerting destinations and budgets (TV-275)
- The production release gate itself (TV-275)
