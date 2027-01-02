#!/usr/bin/env python3
"""The one-way UNESCO identity cutover (OP-08) of the existing Cloud Run service.

check <image>         ask the real database server, through a revision without traffic, whether the cutover can work
activate <image>      check, close the service, stop it, copy the database, activate once, restart without approval, open
recover               after a failed, cancelled or lost activation: open again with the version the database proves
restore-backup        after a finished cutover: put the copy and the previous version back; later writes are set aside
drop-backup           remove the private copy of the database, which stays on the database server until then

The service itself keeps the state, so a lost runner loses nothing: PREVIOUS names the image to return to from the
first approved start until one outcome is proved.

This repository and its logs are public: print no configuration value and no log line other than the cutover's own.
"""
import json
import os
import subprocess
import sys
import time

SERVICE = "tripventory-test"
TAG = "cutover-check"
LABEL, EDITION = "identity-cutover", "unesco-primary-v1"
APPROVED = "TRIPVENTORY_CATALOGUE_IDENTITY_CUTOVER_APPROVED"
BACKUP = "TRIPVENTORY_CATALOGUE_IDENTITY_CUTOVER_BACKUP"
PREVIOUS = "TRIPVENTORY_CATALOGUE_IDENTITY_CUTOVER_PREVIOUS_IMAGE"
BEFORE = "TRIPVENTORY_CATALOGUE_IDENTITY_CUTOVER_BEFORE_IMAGE"
ORDINARY = f"--remove-env-vars={APPROVED},{BACKUP}"
INGRESS, SCALING = "run.googleapis.com/ingress", "run.googleapis.com/scalingMode"
LONGEST_REQUEST = 900
MESSAGES = ("catalogue-cutover:", "Catalogue cutover blocked:", "Existing catalogue requires", "Existing curated identity is",
            "An existing catalogue appeared", "Catalogue identity reference scan", "Old active identity has",
            "Prior application recreated", "Another session", "The copy differs")


def probe(path=""):
    return f"--startup-probe=httpGet.path=/actuator/health{path},httpGet.port=8080,periodSeconds=10,timeoutSeconds=5,failureThreshold=24"


# Versions before the cutover answer only the first address. A reply at STEADY means: the receipt is committed in the
# database and the approval is gone. READY is what ordinary deployments ask.
PLAIN, READY, STEADY = probe(), probe("/readiness"), probe("/catalogueIdentitySteady")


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


def outer(service):
    return service["metadata"].get("annotations", {})


def container(service):
    return service["spec"]["template"]["spec"]["containers"][0]


def setting(service, name):
    return next((e.get("value") for e in container(service).get("env", []) if e["name"] == name), None)


def newest_has_traffic(service):
    traffic = [t for t in service["status"]["traffic"] if t.get("percent") or t.get("tag")]
    return len(traffic) == 1 and traffic[0].get("percent") == 100 and not traffic[0].get("tag") and bool(traffic[0].get("latestRevision"))


def is_open(service):
    return outer(service).get(INGRESS, "all") == "all" and outer(service).get(SCALING, "automatic") == "automatic"


def closable(service):
    """Checks that closing this service really stops every instance that can write. Gives the longest request in seconds."""
    if activated(service):
        raise ValueError("The identity cutover is already active")
    if setting(service, PREVIOUS) or not is_open(service):
        raise ValueError("An earlier cutover did not end. Start this workflow with identity_cutover=recover")
    template = service["spec"]["template"]
    inner = template["metadata"].get("annotations", {})
    if any(int(value or 0) for value in (outer(service).get("run.googleapis.com/minScale"), inner.get("autoscaling.knative.dev/minScale"))):
        raise ValueError("The service keeps instances running")
    if not newest_has_traffic(service):
        raise ValueError("The newest revision must have all traffic")
    timeout = int(template["spec"].get("timeoutSeconds", 300))
    if timeout > LONGEST_REQUEST:
        raise ValueError("A request may run too long to wait for it")
    return timeout


def fetch(url):
    return json.loads(subprocess.check_output(
        ["curl", "-fsS", "--retry", "5", "--retry-all-errors", "--retry-delay", "5", "--max-time", "60", "--max-filesize", "8192", url], text=True))


def check(image, run=gcloud, sleep=time.sleep, read=fetch):
    """The service stays open. The revision gets no traffic, changes nothing in the data and goes again."""
    service = describe(run)
    closable(service)
    print("Cutover: checking the database server", flush=True)
    try:
        update(run, "--no-traffic", f"--tag={TAG}", f"--image={image}", PLAIN,
               f"--update-env-vars={BACKUP}=check,{PREVIOUS}={container(service)['image']}")
        url = next(t["url"] for t in describe(run)["status"]["traffic"] if t.get("tag") == TAG)
        report = read(url + "/actuator/health")
    finally:
        end_check(describe(run), run, sleep)
    for name in ("neon", "copies", "databaseMb", "usedMb", "limitMb", "blockers"):
        print(f"  {name}: {json.dumps(report[name])}", flush=True)
    if report["neon"] is not True:
        raise ValueError("The database is not on the documented server")
    if report["copies"] is not True:
        raise ValueError("The database server does not let this service make, rename and remove a copy")
    if report["limitMb"] and report["usedMb"] + 1.1 * report["databaseMb"] > report["limitMb"]:
        raise ValueError("There is no room for the copy")
    if report["blockers"]:
        raise ValueError("The guard would refuse: " + ", ".join(report["blockers"]))


def end_check(service, run, sleep):
    previous = setting(service, PREVIOUS)
    if previous:
        attempt(run, sleep, "--no-traffic", f"--image={previous}", f"--remove-env-vars={BACKUP},{PREVIOUS}", PLAIN)
    newest_gets_traffic(run, sleep)


def newest_gets_traffic(run, sleep):
    for flags in (["--to-latest"], [f"--remove-tags={TAG}"]):
        attempt(lambda *args, **_: run("run", "services", "update-traffic", *args[3:]), sleep, *flags)


def activate(image, run=gcloud, sleep=time.sleep, read=fetch):
    check(image, run, sleep, read)
    service = describe(run)
    timeout = closable(service)
    print("Cutover: closing", flush=True)
    update(run, "--ingress=internal")
    update(run, "--scaling=0")
    # A request that was already running may still write until it times out.
    sleep(timeout + 30)
    print("Cutover: copying and activating", flush=True)
    update(run, f"--image={image}", "--scaling=auto", READY,
           f"--update-env-vars={APPROVED}=true,{BACKUP}=create,{PREVIOUS}={container(service)['image']}")
    print("Cutover: proving", flush=True)
    update(run, ORDINARY, STEADY)
    complete(run, sleep, container(service)["image"])
    print("Cutover: done", flush=True)


def attempt(run, sleep, *flags, times=3):
    """One change, tried again after a passing error of the platform."""
    for left in reversed(range(times)):
        try:
            return update(run, *flags)
        except subprocess.CalledProcessError:
            if not left:
                raise
            sleep(15)


def complete(run, sleep, previous):
    attempt(run, sleep, f"--remove-env-vars={PREVIOUS}", f"--update-env-vars={BEFORE}={previous}", f"--update-labels={LABEL}={EDITION}", READY)
    reopen(run, sleep)


def reopen(run, sleep):
    attempt(run, sleep, "--scaling=auto")
    attempt(run, sleep, "--ingress=all")


def starts(run, *flags):
    try:
        update(run, *flags)
        return True
    except subprocess.CalledProcessError:
        return False


def recover(run=gcloud, sleep=time.sleep):
    """True when the cutover is complete. An image is chosen only on proof from the database, never on a failure."""
    service = describe(run)
    if setting(service, BACKUP) == "restore" or setting(service, BEFORE) == container(service)["image"]:
        finish_restore(service, run, sleep)
        return False
    if activated(service):
        reopen(run, sleep)
        print("The cutover was complete. The new version is open")
        return True
    previous, image = setting(service, PREVIOUS), container(service)["image"]
    if setting(service, BACKUP) == "check" or (is_open(service) and not previous and not newest_has_traffic(service)):
        end_check(service, run, sleep)
        print("Only the check was running. The service was open all the time")
        return False
    if not previous:
        # The approved version never started, or the previous one is back already.
        if is_open(service):
            print("The service was not changed")
        else:
            reopen(run, sleep)
            print("The cutover did not start. The previous version is open")
        return False
    if image != previous:
        explain(run)
        # A cancelled workflow does not cancel an approved instance. Stop it before asking the database.
        attempt(run, sleep, "--ingress=internal")
        attempt(run, sleep, "--scaling=0")
        sleep(60)
        if proved_complete(run, sleep, image):
            complete(run, sleep, previous)
            print("The cutover was complete. The new version is open")
            return True
    attempt(run, sleep, f"--image={previous}", "--scaling=auto", ORDINARY, PLAIN)
    attempt(run, sleep, f"--remove-env-vars={PREVIOUS}")
    reopen(run, sleep)
    print("The cutover did not complete. The previous version is open")
    return False


def proved_complete(run, sleep, image):
    """Two starts that exclude each other: one needs the completed cutover, the other needs that nothing was committed."""
    for _ in range(3):
        if starts(run, f"--image={image}", "--scaling=auto", ORDINARY, STEADY):
            return True
        if starts(run, f"--image={image}", "--scaling=auto", f"--remove-env-vars={APPROVED}", f"--update-env-vars={BACKUP}=prove-pending", PLAIN):
            return False
        sleep(30)
    raise ValueError("The state of the database is not proved. The service stays closed. Start this workflow with identity_cutover=recover")


def explain(run):
    """Only the fixed messages of the cutover. They name tables, never rows or addresses."""
    try:
        wanted = " OR ".join(f'textPayload:"{message}"' for message in MESSAGES)
        query = f'resource.type="cloud_run_revision" AND resource.labels.service_name="{SERVICE}" AND ({wanted})'
        lines = run("logging", "read", query, "--freshness=30m", "--limit=40", "--format=value(textPayload)", output=True)
    except subprocess.CalledProcessError:
        print("The reason is in the log of the service; this identity may not read it")
        return
    for line in lines.splitlines():
        for message in MESSAGES:
            if message in line:
                print("  " + line[line.index(message):][:160])


def restore_backup(run=gcloud, sleep=time.sleep):
    service = describe(run)
    if not activated(service) or not setting(service, BEFORE) or not is_open(service) or not newest_has_traffic(service):
        raise ValueError("There is no finished cutover with a copy to go back to")
    attempt(run, sleep, "--ingress=internal")
    attempt(run, sleep, "--scaling=0")
    sleep(min(int(service["spec"]["template"]["spec"].get("timeoutSeconds", 300)), LONGEST_REQUEST) + 30)
    finish_restore(service, run, sleep)


def finish_restore(service, run, sleep):
    before, image = setting(service, BEFORE), container(service)["image"]
    if image != before:
        attempt(run, sleep, f"--image={image}", "--scaling=auto", f"--update-env-vars={BACKUP}=restore", PLAIN)
    attempt(run, sleep, f"--image={before}", "--scaling=auto", f"--remove-env-vars={BACKUP}", f"--remove-labels={LABEL}", PLAIN)
    attempt(run, sleep, f"--remove-env-vars={BEFORE}")
    reopen(run, sleep)
    print("The database and the version from before the cutover are back")


def drop_backup(run=gcloud):
    if not activated(describe(run)):
        raise ValueError("The identity cutover is not active, so the copy of the database stays")
    try:
        update(run, f"--update-env-vars={BACKUP}=drop")
    finally:
        attempt(run, time.sleep, f"--remove-env-vars={BACKUP}")
    # The way back ends with the copy.
    attempt(run, time.sleep, f"--remove-env-vars={BEFORE}")


def main(args):
    if len(args) == 2 and args[0] in ("check", "activate"):
        {"check": check, "activate": activate}[args[0]](args[1])
    elif len(args) == 1 and args[0] in ("recover", "restore-backup", "drop-backup"):
        {"recover": recover, "restore-backup": restore_backup, "drop-backup": drop_backup}[args[0]]()
    else:
        raise ValueError("use check <image>, activate <image>, recover, restore-backup or drop-backup")


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except (ValueError, KeyError, subprocess.CalledProcessError) as error:
        sys.exit(f"Identity cutover stopped: {error}")
