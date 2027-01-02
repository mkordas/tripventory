#!/usr/bin/env python3
"""One-way production catalogue activation. Default check is read-only; no automatic rollback."""
import argparse
import datetime as dt
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import re
import subprocess
import time
import tempfile
import urllib.error
import urllib.parse
import urllib.request

import revision

PROJECT = "tripventory-test"
REGION = "europe-west3"
SERVICE = f"projects/{PROJECT}/locations/{REGION}/services/{PROJECT}"
ORIGIN = revision.ORIGIN
CANONICAL = "https://tripventory.app"
RUN = "https://run.googleapis.com/v2/"
RUN_LOCATIONS = "https://run.googleapis.com/v1/"
PROJECT_NUMBER = "424715901681"
SQL = f"https://sqladmin.googleapis.com/v1/projects/{PROJECT}/"
RM = f"https://cloudresourcemanager.googleapis.com/v1/projects/{PROJECT}"
EDITION = "unesco-primary-v1"
APPROVAL = "TRIPVENTORY_CATALOGUE_IDENTITY_CUTOVER_APPROVED"
SHA = re.compile(r"[0-9a-f]{40}")
DIGEST = re.compile(r"sha256:[0-9a-f]{64}")
NAME = re.compile(r"[a-z][a-z0-9-]{0,62}")
OPERATION_ID = re.compile(r"[a-zA-Z0-9_-]{1,128}")
IMAGE_PREFIX = f"{REGION}-docker.pkg.dev/{PROJECT}/{PROJECT}/app@"
WORKFLOW = f"{revision.REPO}/.github/workflows/catalogue-identity-cutover.yml@refs/heads/main"
MAX_JSON = 4_000_000


class Blocked(ValueError):
    pass


def require(condition, message):
    if not condition:
        raise Blocked(message)


def environment(env, activate=False):
    require(env.get("GITHUB_ACTIONS") == "true" and env.get("GITHUB_REPOSITORY") == revision.REPO
            and env.get("GITHUB_REF") == "refs/heads/main" and env.get("GITHUB_EVENT_NAME") == "workflow_dispatch"
            and env.get("GITHUB_WORKFLOW_REF") == WORKFLOW and env.get("PROJECT") == PROJECT
            and env.get("REGION") == REGION and env.get("URL") == ORIGIN,
            "Not the protected canonical one-shot workflow")
    if activate:
        require(env.get("CATALOGUE_CUTOVER_ACTIVATE") == "true", "Explicit activation is required")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def command(args, env=None, timeout=30):
    try:
        return subprocess.run(args, env=env, timeout=timeout, capture_output=True, check=True, text=True).stdout
    except (OSError, subprocess.SubprocessError):
        raise Blocked("An existing authenticated cloud/database command failed; no credentials or raw output logged") from None


def request(url, method="GET", body=None, authorized=True):
    # Fixed Google endpoints/public origins only; no caller-provided host, redirect or raw errors.
    allowed = (RUN, RUN_LOCATIONS, SQL, RM, "https://iam.googleapis.com/v1/projects/",
               "https://secretmanager.googleapis.com/v1/projects/", ORIGIN + "/", CANONICAL + "/")
    require(any(url.startswith(p) for p in allowed), "Unexpected network destination")
    headers = {"Accept": "application/json"}
    if authorized:
        headers["Authorization"] = "Bearer " + command(["gcloud", "auth", "print-access-token"]).strip()
    data = None if body is None else json.dumps(body, separators=(",", ":")).encode()
    if data is not None:
        headers["Content-Type"] = "application/json"
    try:
        with urllib.request.build_opener(NoRedirect()).open(
                urllib.request.Request(url, data=data, method=method, headers=headers), timeout=20) as response:
            raw = response.read(MAX_JSON + 1)
            require(len(raw) <= MAX_JSON, "Cloud response exceeded safe bound")
            return raw
    except (urllib.error.URLError, TimeoutError):
        raise Blocked("Cloud or live verification request failed; do not retry an ambiguous mutation") from None


def api(url, method="GET", body=None):
    return json.loads(request(url, method, body))


def pages(url, key, max_pages=100):
    results = []
    token = None
    for _ in range(max_pages):
        target = url if token is None else url + ("&" if "?" in url else "?") + urllib.parse.urlencode({"pageToken": token})
        response = api(target)
        entries = response.get(key, [])
        require(isinstance(entries, list) and not response.get("unreachable"), "Cloud inventory incomplete")
        results.extend(entries)
        previous, token = token, response.get("nextPageToken")
        if not token:
            return results
        require(isinstance(token, str) and token != previous, "Cloud inventory pagination did not advance")
    raise Blocked("Cloud inventory exceeded bounded complete listing")


def permissions(url, needed):
    actual = api(url + ":testIamPermissions", "POST", {"permissions": sorted(needed)}).get("permissions", [])
    require(set(needed) <= set(actual), "Existing deploy identity lacks required evidence or activation permissions")


def live_sha(origin=ORIGIN):
    return revision.sha(request(origin + "/revision.txt", authorized=False).decode().strip())


def health(origin, path):
    return json.loads(request(origin + path, authorized=False)).get("status") == "UP"


def utc(value):
    return dt.datetime.fromisoformat(value.replace("Z", "+00:00"))


def proof_input(raw, target, now):
    # This is a protected environment attestation about external writers and prior recovery rehearsal,
    # not a boolean workaround. Bind it to exact target, DB and live revision, and verify independent
    # provider/DB/inventory facts below. Missing or unverifiable evidence blocks the entire cutover.
    require(bool(raw), "No protected exclusive-writer and recovery evidence supplied")
    data = json.loads(raw)
    require(set(data) == {"edition", "targetSha", "liveSha", "service", "databaseConnection", "database",
                          "databaseRole", "verifiedAt", "writerInventorySha256", "exclusiveCredential",
                          "externalWritersStopped", "restoreOperation", "recoverySource"}
            and data["edition"] == EDITION and data["targetSha"] == target and data["service"] == SERVICE
            and SHA.fullmatch(data["liveSha"]) and re.fullmatch(r"[0-9a-f]{64}", data["writerInventorySha256"])
            and data["exclusiveCredential"] is True and data["externalWritersStopped"] is True
            and data["recoverySource"] == "verified-cloud-sql-restore-operation",
            "Protected evidence shape, identity or exclusive-writer declaration is invalid")
    age = now - utc(data["verifiedAt"])
    require(dt.timedelta(0) <= age <= dt.timedelta(hours=1), "Protected writer evidence is not fresh")
    require(OPERATION_ID.fullmatch(data["restoreOperation"]), "Invalid previous restore-operation identity")
    return data


def canonical_resource(name):
    return name.replace(f"projects/{PROJECT_NUMBER}/", f"projects/{PROJECT}/", 1) if isinstance(name, str) else name


def service_state(s):
    require(canonical_resource(s.get("name")) == SERVICE and s.get("etag") and not s.get("reconciling")
            and str(s.get("generation")) == str(s.get("observedGeneration"))
            and s.get("terminalCondition", {}).get("state") == "CONDITION_SUCCEEDED",
            "Cloud Run service is not stable or exact")
    return s


def current_revision(s):
    traffic = s.get("trafficStatuses", [])
    require(len(traffic) == 1 and traffic[0].get("percent") == 100 and not traffic[0].get("tag")
            and traffic[0].get("revision") == s.get("latestReadyRevision")
            and s.get("latestCreatedRevision") == s.get("latestReadyRevision")
            and all(not t.get("tag") for t in s.get("traffic", [])),
            "Unexpected traffic split, tags or stale revision; cannot prove old writers unreachable")
    return traffic[0]["revision"]


def writer_inventory():
    # Explicit all-region scan. Worker pool API does not support wildcard locations.
    # Reject inaccessible regions/unknown services/jobs/pools; never assume no writers.
    regions = pages(f"{RUN_LOCATIONS}projects/{PROJECT}/locations", "locations")
    keys = sorted({r["locationId"] for r in regions})
    require(REGION in keys and all(NAME.fullmatch(k) for k in keys), "Incomplete Cloud Run regions inventory")
    inventory = []
    for region in keys:
        base = f"{RUN}projects/{PROJECT}/locations/{region}/"
        for resource in ("services", "jobs", "workerPools"):
            for item in pages(base + resource, resource):
                name = canonical_resource(item.get("name"))
                require(isinstance(name, str) and name.startswith(f"projects/{PROJECT}/locations/{region}/"), "Unreviewed writer resource")
                inventory.append(name)
    require(inventory == [SERVICE], "Another Cloud Run service, job or worker pool exists; writer isolation not proved")
    return hashlib.sha256(json.dumps(sorted(inventory), separators=(",", ":")).encode()).hexdigest()


class Cloud:
    def __init__(self, env):
        self.env = env
        self.db_args = None
        self.instance = None
        self.proof = None
        self.ca_file = None

    def close(self):
        if self.ca_file is not None:
            self.ca_file.unlink(missing_ok=True)
            self.ca_file = None
        self.db_args = None

    def get_service(self):
        return service_state(api(RUN + SERVICE))

    def inspect_identity(self, s, proof):
        permissions(RUN + SERVICE, {"run.services.get", "run.services.update"})
        permissions(RM, {"run.locations.list", "run.services.list", "run.jobs.list", "run.workerpools.list",
                         "cloudsql.instances.list", "cloudsql.instances.get", "cloudsql.databases.get", "cloudsql.backupRuns.create",
                         "cloudsql.backupRuns.get", "cloudsql.backupRuns.list", "cloudsql.instances.restoreBackup"})
        account = s["template"].get("serviceAccount", "")
        require(re.fullmatch(r"[a-z0-9-]+@[a-z0-9-]+\.iam\.gserviceaccount\.com", account),
                "Actual Cloud Run runtime identity is not explicit")
        permissions(f"https://iam.googleapis.com/v1/projects/{PROJECT}/serviceAccounts/{account}", {"iam.serviceAccounts.actAs"})
        require(writer_inventory() == proof["writerInventorySha256"], "Protected inventory digest differs from actual complete inventory")
        # Do not log the service template. Require a single known runtime container and exact JDBC target.
        containers = s["template"].get("containers", [])
        require(len(containers) == 1, "Unexpected writer container topology")
        env = {e["name"]: e for e in containers[0].get("env", [])}
        require(len(env) == len(containers[0].get("env", [])), "Duplicate runtime environment")
        jdbc = env.get("DB_URL", {}).get("value", "")
        username = env.get("DB_USERNAME", {}).get("value", "")
        match = re.fullmatch(r"jdbc:postgresql://([0-9.]+):5432/([a-zA-Z0-9_]+)(?:\?sslmode=require)?", jdbc)
        require(match and re.fullmatch(r"[a-zA-Z0-9_]+", username), "Actual database source is not a supported exact Cloud SQL target")
        address, database = match.groups()
        require(ipaddress.ip_address(address).is_private, "Database is not the verified private Cloud SQL target")
        require(database == proof["database"] and username == proof["databaseRole"], "Database evidence does not match runtime")
        matches = [i for i in pages(SQL + "instances", "items") if any(
            a.get("type") == "PRIVATE" and a.get("ipAddress") == address for a in i.get("ipAddresses", []))]
        require(len(matches) == 1, "Actual Cloud SQL instance could not be uniquely bound to runtime JDBC host")
        name = matches[0]["name"]
        require(NAME.fullmatch(name), "Invalid actual Cloud SQL instance identity")
        instance = api(SQL + f"instances/{name}")
        require(any(a.get("type") == "PRIVATE" and a.get("ipAddress") == address for a in instance.get("ipAddresses", []))
                and instance.get("connectionName") == proof["databaseConnection"] and instance.get("project") == PROJECT
                and instance.get("state") == "RUNNABLE" and instance.get("databaseVersion", "").startswith("POSTGRES_")
                and instance.get("instanceType") == "CLOUD_SQL_INSTANCE"
                and not instance.get("replicaNames") and not instance.get("masterInstanceName")
                and instance.get("settings", {}).get("backupConfiguration", {}).get("enabled") is True
                and not instance.get("diskEncryptionConfiguration")
                and int(instance.get("settings", {}).get("backupConfiguration", {}).get("backupRetentionSettings", {}).get("retainedBackups", 0)) > 0
                and instance.get("settings", {}).get("ipConfiguration", {}).get("serverCaMode", "GOOGLE_MANAGED_INTERNAL_CA") == "GOOGLE_MANAGED_INTERNAL_CA",
                "Unsupported Cloud SQL backup/encryption/replica topology")
        require(instance["name"] == name, "Cloud SQL instance identity changed")
        provider_db = api(SQL + f"instances/{name}/databases/{database}")
        require(provider_db.get("name") == database and provider_db.get("instance") == name, "Cloud SQL database identity not verified")
        # Existing secret access only; no IAM mutation or new credentials. Require a pinned secret version.
        ref = env.get("DB_PASSWORD", {}).get("valueSource", {}).get("secretKeyRef", {})
        secret, version = ref.get("secret", ""), ref.get("version", "")
        require(re.fullmatch(r"[A-Za-z0-9_-]{1,255}", secret) and re.fullmatch(r"[1-9][0-9]*", version),
                "Runtime DB password is not an existing pinned same-project secret")
        secret_base = f"https://secretmanager.googleapis.com/v1/projects/{PROJECT}/secrets/{secret}"
        permissions(secret_base, {"secretmanager.versions.access"})
        import base64
        password = base64.b64decode(api(secret_base + f"/versions/{version}:access")["payload"]["data"], validate=True).decode()
        require(bool(password) and "\0" not in password, "Existing runtime credential is unavailable")
        # Per-instance CA binds the encrypted control connection to the provider identity.
        ca = instance.get("serverCaCert", {}).get("cert", "")
        require(ca.startswith("-----BEGIN CERTIFICATE-----") and ca.rstrip().endswith("-----END CERTIFICATE-----"),
                "Actual Cloud SQL per-instance CA was not supplied")
        with tempfile.NamedTemporaryFile(mode="w", prefix="catalogue-db-ca-", delete=False) as file:
            file.write(ca)
            self.ca_file = Path(file.name)
        self.db_args = dict(PGHOST=address, PGPORT="5432", PGDATABASE=database, PGUSER=username, PGPASSWORD=password,
                            PGSSLMODE="verify-ca", PGSSLROOTCERT=str(self.ca_file), PGCONNECT_TIMEOUT="8",
                            PGAPPNAME="tripventory-catalogue-cutover")
        self.instance, self.proof = name, proof
        self.db_major = int(instance["databaseVersion"].removeprefix("POSTGRES_"))
        # Prior restore readiness is not inferred from a successful backup upload alone.
        op = api(SQL + f"operations/{proof['restoreOperation']}")
        require(op.get("operationType") == "RESTORE_BACKUP" and op.get("status") == "DONE" and not op.get("error")
                and op.get("targetId") == name and op.get("targetProject") == PROJECT
                and dt.timedelta(0) <= dt.datetime.now(dt.UTC) - utc(op["endTime"]) <= dt.timedelta(days=90),
                "No independently verifiable recent restore rehearsal of the actual instance")
        prior = pages(SQL + f"instances/{name}/backupRuns", "items")
        require(any(b.get("status") == "SUCCESSFUL" and str(b.get("id", "")).isdigit()
                    and b.get("instance") == name and dt.timedelta(0) <= dt.datetime.now(dt.UTC) - utc(b["endTime"]) <= dt.timedelta(days=7)
                    for b in prior), "No recent successful provider backup metadata")

    def db_read(self):
        require(self.db_args is not None, "No verified database connection")
        # Failed role/DB/topology checks never print query output, usernames, secrets or any user row.
        sql = """BEGIN READ ONLY;
        SELECT json_build_object(
          'database', current_database(), 'role', current_user,
          'address', host(inet_server_addr()), 'major', current_setting('server_version_num')::int / 10000,
          'other_roles', (SELECT count(*) FROM pg_roles r WHERE rolcanlogin AND rolname <> current_user
            AND EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
              WHERE n.nspname=current_schema() AND c.relkind IN ('r','p') AND
              has_table_privilege(r.oid,c.oid,'INSERT,UPDATE,DELETE,TRUNCATE'))),
          'sessions', (SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
            AND backend_type='client backend' AND pid<>pg_backend_pid()),
          'other_sessions', (SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
            AND backend_type='client backend' AND pid<>pg_backend_pid() AND usename IS DISTINCT FROM current_user),
          'prepared', (SELECT count(*) FROM pg_prepared_xacts WHERE database=current_database()),
          'marker_table', to_regclass('catalogue_identity_cutover') IS NOT NULL);
        COMMIT;"""
        env = {**os.environ, **self.db_args, "PGOPTIONS": "-c default_transaction_read_only=on -c statement_timeout=10000"}
        lines = command(["psql", "-X", "--no-password", "-qAt", "-v", "ON_ERROR_STOP=1", "-c", sql], env, timeout=20).splitlines()
        require(len(lines) == 1, "Database witness was not unambiguous")
        facts = json.loads(lines[0])
        require(facts["database"] == self.db_args["PGDATABASE"] and facts["role"] == self.db_args["PGUSER"]
                and facts["address"] == self.db_args["PGHOST"] and facts["major"] == self.db_major and facts["other_roles"] == 0
                and facts["other_sessions"] == 0 and facts["prepared"] == 0,
                "Unreviewed DB writer role/session/prepared transaction or server identity")
        return facts

    def patch(self, s, mask, changes):
        # CAS exact ETag; no full service replace, no IAM, no implicit --to-latest.
        operation = api(RUN + SERVICE + "?" + urllib.parse.urlencode({"updateMask": mask}), "PATCH",
                        {"name": SERVICE, "etag": s["etag"], **changes})
        name = operation.get("name", "")
        require(re.fullmatch(rf"projects/(?:{PROJECT}|{PROJECT_NUMBER})/locations/{REGION}/operations/[a-zA-Z0-9_-]+", name),
                "No exact Cloud Run mutation receipt; service state is uncertain")
        for _ in range(180):
            op = api(RUN + name)
            if op.get("done"):
                require(not op.get("error"), "Cloud Run mutation failed; inspect actual service before any further action")
                return self.get_service()
            time.sleep(2)
        raise Blocked("Cloud Run reconciliation timed out; no automatic rollback")

    def wait_drain(self, s, original_timeout):
        require(s.get("scaling", {}).get("scalingMode") == "MANUAL" and s["scaling"].get("manualInstanceCount", 0) == 0,
                "Service did not disable")
        # Google lets in-flight requests complete. Wait the actual previous request maximum plus
        # shutdown grace, then require repeated zero DB sessions; no 503/metric-only proof.
        time.sleep(original_timeout + 15)
        for _ in range(3):
            require(self.db_read()["sessions"] == 0, "Old database writer remains connected")
            time.sleep(5)
        require(writer_inventory() == self.proof["writerInventorySha256"], "Writer inventory changed during drain")
        require(self.get_service()["etag"] == s["etag"], "Service changed during drain")

    def backup(self):
        parent = SQL + f"instances/{self.instance}/backupRuns"
        label = f"tripventory-{EDITION}-{self.proof['targetSha']}"
        before = {str(b["id"]) for b in pages(parent, "items")}
        require(self.db_read()["sessions"] == 0, "Old DB writer reappeared before backup")
        started = dt.datetime.now(dt.UTC)
        operation = api(parent, "POST", {"description": label})
        name = operation.get("name", "")
        require(OPERATION_ID.fullmatch(name), "No exact provider backup operation receipt")
        for _ in range(180):
            op = api(SQL + "operations/" + name)
            if op.get("status") == "DONE":
                require(not op.get("error") and op.get("targetId") == self.instance, "Provider backup failed")
                break
            time.sleep(5)
        else:
            raise Blocked("Provider backup timed out; do not activate")
        candidates = [b for b in pages(parent, "items") if str(b["id"]) not in before and b.get("description") == label]
        require(len(candidates) == 1 and str(candidates[0]["id"]).isdigit(), "Backup identity not unique")
        backup = api(parent + "/" + str(candidates[0]["id"]))
        require(backup.get("status") == "SUCCESSFUL" and backup.get("instance") == self.instance
                and backup.get("type") == "ON_DEMAND" and backup.get("id") == candidates[0]["id"]
                and utc(backup["startTime"]) >= started - dt.timedelta(seconds=2)
                and utc(backup["endTime"]) >= utc(backup["startTime"]),
                "New exact on-demand backup is not verified successful")
        require(self.db_read()["sessions"] == 0, "Old DB writer reappeared after backup")
        return str(backup["id"])

    def public_receipt(self, target, *, steady):
        for origin in (ORIGIN, CANONICAL):
            require(live_sha(origin) == target and health(origin, "/actuator/health/readiness")
                    and health(origin, "/actuator/health/catalogueIdentity"),
                    "Live exact new revision/catalogue readiness receipt not verified")
            # The temporary approved candidate can have a committed identity, but
            # only the steady revision with approval removed admits ordinary delivery.
            if steady:
                require(health(origin, "/actuator/health/catalogueIdentitySteady"),
                        "Steady catalogue identity receipt not verified after approval removal")
            require(live_sha(origin) == target, "Live revision changed while verifying catalogue receipt")


def preflight(cloud, target, run_id, proof):
    s = cloud.get_service()
    current_revision(s)
    require(not s.get("labels", {}).get("catalogue-cutover-phase"), "A prior cutover phase exists; manual state reconciliation required")
    live = live_sha()
    require(live == proof["liveSha"] and live != target and live_sha(CANONICAL) == live, "Live revision differs from protected writer evidence")
    revision.validate(target, run_id, live)
    require(revision.has_artifacts(int(run_id)), "Exact qualified CI artifacts unavailable")
    require(revision.ancestor(live, target), "Candidate must advance from the actual live revision")
    cloud.inspect_identity(s, proof)
    facts = cloud.db_read()
    require(not facts["marker_table"], "Catalogue migration table already exists; unknown prior phase, no blind retry")
    require(cloud.get_service()["etag"] == s["etag"], "Service changed during preflight")
    return s


def activate(cloud, s, target, image, receipt):
    require(image.startswith(IMAGE_PREFIX) and DIGEST.fullmatch(image.removeprefix(IMAGE_PREFIX)), "Candidate image must be an exact pinned registry digest")
    original_scaling = s.get("scaling", {"scalingMode": "AUTOMATIC"})
    require(original_scaling.get("scalingMode", "AUTOMATIC") == "AUTOMATIC", "Unexpected existing service scaling profile")
    timeout = s["template"].get("timeout", "")
    require(re.fullmatch(r"[1-9][0-9]*s", timeout) and int(timeout[:-1]) <= 600, "Unbounded old request timeout")
    labels = dict(s.get("labels", {}), **{"catalogue-cutover-phase": "draining", "catalogue-cutover-sha": target})
    receipt("before-drain", previousRevision=current_revision(s), previousScaling=original_scaling)
    # Pin old exact revision at 100% while disabling. Tags are absent by preflight.
    s = cloud.patch(s, "scaling,traffic,labels", {"scaling": {"scalingMode": "MANUAL", "manualInstanceCount": 0},
        "traffic": [{"type": "TRAFFIC_TARGET_ALLOCATION_TYPE_REVISION", "revision": current_revision(s), "percent": 100}],
        "labels": labels})
    receipt("draining")
    cloud.wait_drain(s, int(timeout[:-1]))
    backup = cloud.backup()
    receipt("backup-verified", backup=backup)
    # Do not use a tag: tag traffic bypasses manual scale-to-zero.
    require(cloud.get_service()["etag"] == s["etag"], "Service changed since disable")
    require(cloud.db_read()["sessions"] == 0, "Old DB writer returned before activation")
    template = s["template"].copy()
    template.pop("revision", None)
    template["containers"] = [template["containers"][0].copy()]
    container = template["containers"][0]
    container["image"] = image
    container["env"] = [e for e in container.get("env", []) if e["name"] != APPROVAL] + [{"name": APPROVAL, "value": "true"}]
    container["startupProbe"] = {"httpGet": {"path": "/actuator/health/readiness", "port": 8080},
                                 "periodSeconds": 10, "timeoutSeconds": 5, "failureThreshold": 24}
    labels.update({"catalogue-cutover-phase": "activating", "catalogue-cutover-backup": backup})
    # Create candidate while disabled. Only latest candidate is reachable when restarted.
    s = cloud.patch(s, "template,traffic,labels", {"template": template, "traffic": [
        {"type": "TRAFFIC_TARGET_ALLOCATION_TYPE_LATEST", "percent": 100}], "labels": labels})
    require(s.get("scaling", {}).get("scalingMode") == "MANUAL" and s["scaling"].get("manualInstanceCount", 0) == 0,
            "Candidate was not staged disabled")
    require(s.get("latestCreatedRevision") and not any(t.get("tag") for t in s.get("traffic", [])),
            "Candidate revision not isolated")
    receipt("candidate-staged", backup=backup)
    try:
        s = cloud.patch(s, "scaling", {"scaling": {"scalingMode": "MANUAL", "manualInstanceCount": 1}})
        receipt("activation-started", backup=backup)
        cloud.public_receipt(target, steady=False)
        current_revision(s)
        finish_activation(cloud, s, target, image, receipt, backup, original_scaling, labels)
    except Exception:
        # Never route to an old binary or restore data. If the exact candidate can
        # still be identified, close ingress by scaling it to zero. An ambiguous
        # Cloud API failure still requires operator reconciliation.
        receipt("activation-unverified", backup=backup)
        try:
            found = cloud.get_service()
            require(found.get("labels", {}).get("catalogue-cutover-sha") == target
                    and found["template"]["containers"][0]["image"] == image
                    and not any(t.get("tag") for t in found.get("traffic", [])),
                    "Cannot identify exact candidate for safety stop")
            stopped = cloud.patch(found, "scaling", {"scaling": {"scalingMode": "MANUAL", "manualInstanceCount": 0}})
            require(stopped.get("scaling", {}).get("scalingMode") == "MANUAL"
                    and stopped["scaling"].get("manualInstanceCount", 0) == 0, "Safety stop not verified")
            receipt("activation-unverified-disabled", backup=backup)
        except Exception:
            receipt("activation-unverified-service-state-unknown", backup=backup)
        raise


def finish_activation(cloud, s, target, image, receipt, backup, original_scaling, labels):
    # Same digest, new forward revision, explicit approval removed. No old image rollback.
    template = s["template"].copy()
    template.pop("revision", None)
    template["containers"] = [template["containers"][0].copy()]
    container = template["containers"][0]
    require(container["image"] == image, "Activated image digest differs")
    container["env"] = [e for e in container.get("env", []) if e["name"] != APPROVAL]
    labels.update({"catalogue-cutover-phase": "activated"})
    s = cloud.patch(s, "template,traffic,scaling,labels", {"template": template, "traffic": [
        {"type": "TRAFFIC_TARGET_ALLOCATION_TYPE_LATEST", "percent": 100}], "scaling": original_scaling, "labels": labels})
    cloud.public_receipt(target, steady=True)
    current_revision(s)
    require(not any(e["name"] == APPROVAL for e in s["template"]["containers"][0].get("env", [])),
            "Transient approval was not removed")
    receipt("verified", backup=backup)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("check", "activate"), nargs="?", default="check")
    parser.add_argument("--sha", required=True)
    parser.add_argument("--run-id", type=int, required=True)
    parser.add_argument("--image", default="")
    parser.add_argument("--receipt", type=Path, required=True)
    args = parser.parse_args()
    cloud = None
    try:
        environment(os.environ, args.action == "activate")
        target = revision.sha(args.sha)
        require(args.run_id > 0 and (args.action == "activate" or not args.image), "Invalid invocation")
        proof = proof_input(os.environ.get("TEST_CUTOVER_PROOF"), target, dt.datetime.now(dt.UTC))
        cloud = Cloud(os.environ)
        progress = {}
        def receipt(phase, **facts):
            # Safe operational metadata only, never service env, DB values or credentials.
            progress.update(facts)
            progress.update(edition=EDITION, targetSha=target, ciRun=args.run_id, phase=phase,
                            observedAt=dt.datetime.now(dt.UTC).isoformat())
            temp = args.receipt.with_suffix(".tmp")
            temp.write_text(json.dumps(progress) + "\n")
            temp.replace(args.receipt)
            print(f"Catalogue cutover phase: {phase}", flush=True)
        s = preflight(cloud, target, args.run_id, proof)
        receipt("preflight-passed")
        if args.action == "activate":
            # Protected exact command keeps special admission out of ordinary hourly deployments.
            command(["python3", "deploy/test/revision.py", "validate-cutover", target, str(args.run_id)])
            activate(cloud, s, target, args.image, receipt)
    except Blocked as e:
        raise SystemExit(f"Catalogue cutover blocked: {e}. No automatic rollback or restore.")
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as e:
        raise SystemExit(f"Catalogue cutover blocked: {type(e).__name__}. No automatic rollback or restore.")
    finally:
        if cloud is not None:
            cloud.close()


if __name__ == "__main__":
    main()
