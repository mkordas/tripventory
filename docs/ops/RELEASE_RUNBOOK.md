# Release runbook

Status: the existing Web and direct Android production channels are enabled for formal manual delivery under OP-07. TV-275 still requires explicit owner approval and evidence for new infrastructure, staging, store distribution, iOS and separate cutover.
Related: [Owner decisions OP-03](../architecture/OWNER_DECISIONS.md), [backlog](../implementation/NEXT_BACKLOG.md), [release workflow](../../.github/workflows/release.yml).

## 1. Safety contract

- The one-way UNESCO identity cutover (OP-08) is pending. Ordinary Web deployments stay blocked until the live exact catalogue identity receipt is verified; Release cannot finish its Web part before that. Use the separate protected [Catalogue identity one-shot cutover](../../.github/workflows/catalogue-identity-cutover.yml), defaulting to read-only admission, following the [cutover runbook](../../deploy/test/catalogue-cutover-runbook.md). Activation requires actual existing provider, exclusive writer and recovery proof. No automatic old-binary rollback or backup deletion is allowed.
- The formal Release workflow is manual only. The existing hourly Web and green-main Android delivery triggers are unchanged.
- Dry run is the default. It runs Gradle configuration and resolves the task graph; dependency/toolchain downloads and ordinary CI usage are possible, but no Gradle task action, signing, publication or cloud provisioning is intended or enabled.
- The current production origin is `https://tripventory.app`, backed by the existing `tripventory-test` service. Existing protected environments are `tripventory-test` and `android-phone`; their names are retained to preserve identity and signing. A future separate staging environment must not use production data or signing material.
- Real production requests must select main, production and dry_run=false. Existing channel enablement variables, exact green main CI with deployable artifacts, airline asset gates, and actual Web/APK receipts are mandatory; missing evidence fails closed. The separate staging/store provisioning path remains blocked.
- No cloud resources or commercial plans may be purchased under TV-715. Normal GitHub Actions usage is subject to repository allowances.
- Production delivery dispatches the existing protected workflows rather than executing GCP or signing operations itself. It has no cloud or signing secrets and does not change environment protection rules. Additional environments, reviewers and provisioning for the broader TV-275 cutover require separate owner approval.

## 2. Environment configuration

For existing production, keep repository variables `TEST_DEPLOY_ENABLED=true` and `PHONE_APK_ENABLED=true`, and the already configured environment-specific values in `tripventory-test` and `android-phone`. The current manual Release must not duplicate or rotate these credentials.

The table below is the still-blocked provisional staging/store signing contract for the broader TV-275 cutover. Do not populate it merely to release the existing channels.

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

For a real release, select main, production, and disable dry_run. The workflow qualifies the most recent green main with deployable CI artifacts, validates the selected asset pack, and only dispatches the existing hourly Web or Android phone workflow if that channel is behind. It reuses active runs rather than duplicating them, observes exact run IDs, and reports success only after both public Web origins show a qualified revision with health UP and a public phone release has a matching green CI run number, commit tag and APK SHA-256 digest. If either is newer than the selected minimum, it must independently have green main provenance. Web retains the established 02:00–09:00 Warsaw maintenance window. Neither a skipped job nor a fake environment deployment record is proof.

A non-dry-run staging request still fails closed at the legacy TV-275 gate. Do not add secrets to test this negative path.

## 4. Preconditions for additional infrastructure and store cutover (TV-275)

These are mandatory future gates for the broader infrastructure, separate staging and store/iOS cutover, not claims about the existing live channels:

1. Record owner approval for TV-275, budgets, provider rights, privacy and mobile signing. Verify environment protections, identity bindings and separate resources.
2. Select an immutable commit on main. Require successful CI and release qualification for that exact SHA: JVM/PostGIS integration, Android, iOS and full Chromium/Firefox/WebKit matrix. A successful smoke run alone is insufficient.
3. Build once; record commit, artifact digests/checksums, build provenance, schema version, mobile versions and verification evidence. Promote the same qualified backend/web artifact from staging to production; environment-specific runtime config is external. Where mobile signing/configuration requires distinct artifacts, record and qualify the exact production artifact separately.
4. Verify staging using isolated test accounts, a restore drill, and the health checks below. Require recorded staging evidence for the same release candidate.
5. Establish a last-known-good compatible artifact and encrypted recovery point, test migration compatibility, agree on RPO/RTO and monitoring thresholds, then obtain explicit production approval.
6. The separate staging/store provisioning gate remains blocked until all these preconditions are met. OP-07 only authorizes the existing production delivery paths; no arbitrary branch/tag release.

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

Owner explicitly approved production delivery through the current channels under OP-07. Owner approval is still required for broader TV-275 budgets, provider rights, new infrastructure, store accounts and cutover. The operator gathers evidence without claiming unverified recovery, native device or store gates passed.
