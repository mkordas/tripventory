# Release runbook

Status: dry-run only (TV-715). TV-275 requires explicit owner approval before any cloud provisioning, signing or cutover.
Related: [Owner decisions OP-03](../architecture/OWNER_DECISIONS.md), [backlog](../implementation/NEXT_BACKLOG.md), [release workflow](../../.github/workflows/release.yml).

## 1. Safety contract

- Release is manual only; merging, pushing or scheduling never deploys.
- Dry run is the default. It runs Gradle configuration and resolves the task graph; dependency/toolchain downloads and ordinary CI usage are possible, but no Gradle task action, signing, publication or cloud provisioning is intended or enabled.
- Staging and production have separate environments, projects, identities, credentials, data and endpoints. Never use production data or signing material in staging.
- Real requests must select main and the target environment; missing or blank provisional configuration fails closed. Even complete configuration cannot bypass the unconditional TV-275 gate.
- No cloud resources or commercial plans may be purchased under TV-715. Normal GitHub Actions usage is subject to repository allowances.
- The owner must create both environments, restrict deployment branches to main and configure required production reviewers, prevent self-review where supported and disable administrator bypass where supported. Verify these protections actually exist before enabling TV-275; environment names in YAML do not create protection rules.

## 2. Environment configuration

Use these same names in each GitHub environment, with different values. This is a provisional manual-signing contract; TV-275 must finalize the exact signing/distribution approach and verify the full configuration rather than just presence.

| Name | Kind | Purpose |
| --- | --- | --- |
| ANDROID_KEYSTORE_B64 | secret | Android signing key store |
| ANDROID_KEY_ALIAS | secret | Android signing alias |
| ANDROID_KEYSTORE_PASSWORD | secret | Key store password |
| ANDROID_KEY_PASSWORD | secret | Key password |
| IOS_SIGNING_CERT_P12 | secret | iOS signing certificate |
| IOS_SIGNING_CERT_PASSWORD | secret | Certificate password |
| IOS_PROVISIONING_PROFILE_B64 | secret | Manual provisioning profile |
| GCP_WORKLOAD_IDENTITY_PROVIDER | variable | Workload identity provider resource |
| GCP_RELEASE_SERVICE_ACCOUNT | variable | Least-privilege release service account |
| RELEASE_HEALTH_URL | variable | Target-specific HTTPS health base/endpoint |

The disabled hosted preflight only checks the presence of `ANDROID_KEYSTORE_B64`. A future authorized signing step must decode it to a restricted temporary file, pass `ANDROID_KEYSTORE_FILE` to Gradle, and clean it up; do not materialize signing material for the current preflight. Never put secret values in Git, chat, logs or job summaries. TV-275 must configure project/region, Artifact Registry, Cloud Run, Cloud SQL, database secrets, OAuth client audiences and issuers, CORS origins, application URLs, monitoring, budget alerts and store publishing authorization. Use keyless workload identity; do not introduce service-account JSON keys. Scope OIDC token permission to the deployment job only when approved.

## 3. Dry run and verification

For affected pull requests and pushes to main, the PR checks workflow runs the release validation action. It checks workflow and shell syntax, tests both environments with synthetic inputs and verifies the Gradle graph with a dry run. The job has read-only permissions and no release environment, signing credentials or cloud credentials.

After the release workflow is present on the default branch, open Actions → Release (manual, dry run by default) → Run workflow. Choose staging or production and leave dry_run enabled. Verify the summary names the target and SHA, the graph checks passed and Deploy: none is shown. Both targets use the same secret-free plan.

Graph checks cover verifyJvm, backend bootJar, production Web/Wasm webpack and Android bundleRelease. They do not execute tests, builds, signing or publication. iOS archive and final Web packaging are explicitly unverified placeholders; iOS requires the pinned Xcode 27.2/macOS runner. TV-275 must validate the exact packaging and signing commands. No paid resources or environment approval are required for dry run.

For a non-dry-run request, use main. Expect the protected environment preflight to fail on missing configuration, or on the unconditional gate when configuration is complete. A GitHub environment deployment record is not proof of actual deployment. Do not create real secrets merely to test this negative path; the CI test exercises it with synthetic values.

## 4. Preconditions to enable real releases (TV-275)

These are mandatory future gates, not claims about the current workflow:

1. Record owner approval for TV-275, budgets, provider rights, privacy and mobile signing. Verify environment protections, identity bindings and separate resources.
2. Select an immutable commit on main. Require successful CI and release qualification for that exact SHA: JVM/PostGIS integration, Android, iOS and full Chromium/Firefox/WebKit matrix. A successful smoke run alone is insufficient.
3. Build once; record commit, artifact digests/checksums, build provenance, schema version, mobile versions and verification evidence. Promote the same qualified backend/web artifact from staging to production; environment-specific runtime config is external. Where mobile signing/configuration requires distinct artifacts, record and qualify the exact production artifact separately.
4. Verify staging using isolated test accounts, a restore drill, and the health checks below. Require recorded staging evidence for the same release candidate.
5. Establish a last-known-good compatible artifact and encrypted recovery point, test migration compatibility, agree on RPO/RTO and monitoring thresholds, then obtain explicit production approval.
6. Only TV-275 may replace the unconditional gate with a real pipeline enforcing these preconditions. No release without passing gates; no direct deployment from an arbitrary branch/tag.

## 5. Health and promotion checks

Use target-specific HTTPS endpoints, never production credentials in staging. Record timestamps and outcomes without user data.

- Liveness: check the configured endpoint (normally /actuator/health/liveness). Readiness: check /actuator/health/readiness and independently verify DB connectivity/schema and a known synthetic trip. Verify the actual configured readiness group includes required dependencies; a successful liveness response is not a DB check.
- Use bounded requests (suggested connect timeout 5s, total 15s) and retry only transient readiness failures within a bounded rollout window. Require HTTP success and expected health status; do not log sensitive response bodies.
- OAuth: test a valid target account and reject invalid/expired tokens, wrong issuer and wrong audience. Verify target-specific GOOGLE_OAUTH_CLIENT_IDS and GOOGLE_OAUTH_ISSUERS.
- CORS: preflight from the configured TRIPVENTORY_WEB_ALLOWED_ORIGINS; verify the allowed origin and credentials policy, and reject an unapproved origin. Never use wildcard origin with credentials.
- DB: verify the expected Flyway schema version, create/read a synthetic trip, and confirm isolation from another test account. Clean up synthetic data.
- Monitoring: compare error rate, latency and availability with baseline during the first 30 minutes. Use TV-275-approved thresholds and alert destinations; never record PII, routes or raw tokens.

Stop promotion on failed health/security/schema checks, missing monitoring evidence or threshold breaches. Roll back only to a compatible known-good artifact; otherwise halt and invoke incident recovery. Repeat checks after rollback.

## 6. Staging rehearsal

Run the staging dry run and, after TV-275 approval, deploy the qualified candidate to staging. Use synthetic data only. Verify sign-in, trip creation, migrations, negative checks, rollback and restore. Record immutable artifact identities and results; do not promote if evidence is missing or stale.

## 7. Rollback

Backend and web: use the current trusted, approved rollback procedure, not a workflow from an old tag. Select a previously qualified immutable image digest/web artifact checksum from release evidence. Confirm configuration and schema compatibility before switching traffic or restoring the web artifact. Never rebuild a tag as a substitute for the original artifact. Record the incident, previous/current digests and approval, then repeat health checks.

Database: migrations are forward-only (V<ticket>__<slug>.sql). Never edit an applied migration or blindly deploy older code against a newer incompatible schema. Prefer a compatible forward fix. If data recovery is necessary, use the separate procedure below; restoring can lose writes.

Mobile: halt staged rollout where supported; published builds cannot be remotely reverted on user devices. Publish a qualified corrected build with a higher version, maintaining API compatibility.

## 8. Restore drill and production recovery

Before first production release and at least quarterly, take a fresh encrypted staging backup and restore into a separate empty staging database. Verify schema, read/write a synthetic trip, measure recovery time and recovery-point age, record backup ID, timestamps, integrity and failures, then securely remove the drill database. Never touch production data in a drill. Keep encryption keys outside Git and limit recovery access.

TV-275 must approve RPO (maximum acceptable lost writes), RTO (maximum outage), backup retention, encryption/key access, point-in-time recovery and on-call escalation before production. Until then no numeric service-level commitment is established.

For production recovery after approval: declare incident, stop affected writes/traffic, preserve current data and incident evidence, identify an approved recovery point and quantify potential data loss. Restore into an isolated recovery database using the approved operator identity, verify integrity/schema and business checks, obtain owner approval before switching traffic, reconcile any lost writes under the incident plan, and monitor. Do not overwrite the original database or delete evidence prematurely. Record actual RPO/RTO, access and disposition. Concrete cloud commands and resource IDs belong to TV-275.

## 9. Ownership

Owner approves TV-275, budgets, provider rights, production protections and cutover. Release operator starts the workflow, gathers evidence and executes approved procedures. Production reviewer independently approves each real release. No current owner approval or real environment configuration is implied by this runbook.
