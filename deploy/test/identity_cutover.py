#!/usr/bin/env python3
"""The one-way UNESCO identity cutover (OP-08) of the existing Cloud Run service.

ready <backend.jar>   an ordinary deployment stops before it touches the service while the cutover is pending
activate <image>      close the service, stop it, copy the database, activate once, restart without approval, open
recover               after a failed or cancelled activation: open again with the newest version that can start
drop-backup           remove the private copy of the database, which stays on the database server until then

This repository and its logs are public: print no configuration value and no log line other than the cutover's own.
"""
import json
import os
import subprocess
import sys
import time
import zipfile
from pathlib import Path

SERVICE = "tripventory-test"
LABEL, EDITION = "identity-cutover", "unesco-primary-v1"
MIGRATION = "db/migration/V1293__split_nature_set_and_add_waters.sql"
APPROVED = "TRIPVENTORY_CATALOGUE_IDENTITY_CUTOVER_APPROVED"
BACKUP = "TRIPVENTORY_CATALOGUE_IDENTITY_CUTOVER_BACKUP"
ORDINARY = f"--remove-env-vars={APPROVED},{BACKUP}"
PROBE = "--startup-probe=httpGet.path=/actuator/health,httpGet.port=8080,periodSeconds=10,timeoutSeconds=5,failureThreshold=24"


def gcloud(*args, output=False):
    command = ["gcloud", *args, f"--project={os.environ['PROJECT']}"]
    if output:
        return subprocess.check_output(command, text=True)
    subprocess.run(command, check=True)
    return None


def region():
    return f"--region={os.environ['REGION']}"


def describe(run=gcloud):
    return json.loads(run("run", "services", "describe", SERVICE, region(), "--format=json", output=True))


def update(run, *flags):
    run("run", "services", "update", SERVICE, region(), *flags, "--quiet")


def activated(service):
    return service["metadata"].get("labels", {}).get(LABEL) == EDITION


def needs_cutover(jar):
    with zipfile.ZipFile(jar) as archive:
        return any(name.endswith(MIGRATION) for name in archive.namelist())


def ready(jar, run=gcloud):
    if needs_cutover(jar) and not activated(describe(run)):
        raise ValueError("The identity cutover is pending. Nothing was changed. Start this workflow with identity_cutover=activate")


def snapshot(service):
    """What has to come back, after checking that closing this service really stops every instance that can write."""
    if activated(service):
        raise ValueError("The identity cutover is already active")
    outer, template = service["metadata"].get("annotations", {}), service["spec"]["template"]
    inner = template["metadata"].get("annotations", {})
    if outer.get("run.googleapis.com/scalingMode", "automatic") != "automatic":
        raise ValueError("Unexpected scaling mode")
    if any(int(value or 0) for value in (outer.get("run.googleapis.com/minScale"), inner.get("autoscaling.knative.dev/minScale"))):
        raise ValueError("The service keeps instances running")
    traffic = [t for t in service["status"]["traffic"] if t.get("percent")]
    if len(traffic) != 1 or traffic[0].get("percent") != 100 or not traffic[0].get("latestRevision"):
        raise ValueError("The newest revision must have all traffic")
    return {
        "image": template["spec"]["containers"][0]["image"],
        "ingress": outer.get("run.googleapis.com/ingress", "all"),
        "timeout": int(template["spec"].get("timeoutSeconds", 300)),
    }


def activate(image, state_file, run=gcloud, sleep=time.sleep):
    state = snapshot(describe(run))
    state["next"] = image

    def reached(stage):
        state["stage"] = stage
        state_file.write_text(json.dumps(state))
        print(f"Cutover: {stage}", flush=True)

    reached("closing")
    update(run, "--ingress=internal")
    update(run, "--scaling=0")
    # A request that was already running may still write until it times out.
    sleep(state["timeout"] + 30)
    reached("activating")
    update(run, f"--image={image}", "--scaling=auto", f"--update-env-vars={APPROVED}=true,{BACKUP}=create", PROBE)
    # Without approval this version starts only on a completed cutover, so this start is the proof.
    reached("restarting")
    update(run, ORDINARY)
    finish(state, run)
    reached("done")


def finish(state, run):
    update(run, f"--update-labels={LABEL}={EDITION}")
    update(run, f"--ingress={state['ingress']}")


def recover(state_file, run=gcloud):
    """True when the cutover turned out to be complete."""
    if not state_file.exists():
        print("The service was not changed")
        return False
    state = json.loads(state_file.read_text())
    if state["stage"] == "done":
        return True
    if state["stage"] != "closing":
        explain(run)
        try:
            # Once the cutover is committed an older version must not come back. This version refuses to start before it.
            update(run, f"--image={state['next']}", "--scaling=auto", ORDINARY, PROBE)
            finish(state, run)
            print("The cutover was complete. The new version is open")
            return True
        except subprocess.CalledProcessError:
            print("The cutover did not complete. The previous version returns")
    update(run, f"--image={state['image']}", "--scaling=auto", ORDINARY, PROBE)
    update(run, f"--ingress={state['ingress']}")
    return False


def explain(run):
    """Only the fixed messages of the cutover. They name tables, never rows or addresses."""
    try:
        query = (f'resource.type="cloud_run_revision" AND resource.labels.service_name="{SERVICE}" '
                 'AND (textPayload:"catalogue-cutover:" OR textPayload:"IllegalStateException: ")')
        lines = run("logging", "read", query, "--freshness=30m", "--limit=40", "--format=value(textPayload)", output=True)
    except subprocess.CalledProcessError:
        print("The reason is in the log of the service; this identity may not read it")
        return
    for line in lines.splitlines():
        for mark in ("catalogue-cutover:", "IllegalStateException: "):
            if mark in line:
                print("  " + line[line.index(mark):][:200])


def drop_backup(run=gcloud):
    if not activated(describe(run)):
        raise ValueError("The identity cutover is not active, so the copy of the database stays")
    try:
        update(run, f"--update-env-vars={BACKUP}=drop")
    finally:
        update(run, ORDINARY)


def main(args):
    state_file = Path(os.environ.get("RUNNER_TEMP", ".")) / "identity-cutover.json"
    if args[:1] == ["ready"] and len(args) == 2:
        ready(args[1])
    elif args[:1] == ["activate"] and len(args) == 2:
        activate(args[1], state_file)
    elif args == ["recover"]:
        recover(state_file)
    elif args == ["drop-backup"]:
        drop_backup()
    else:
        raise ValueError("use ready <jar>, activate <image>, recover or drop-backup")


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except (ValueError, KeyError, subprocess.CalledProcessError) as error:
        sys.exit(f"Identity cutover stopped: {error}")
