#!/usr/bin/env python3
"""The one-way UNESCO identity cutover (OP-08) of the existing Cloud Run service.

check <image>         ask the real database server, through a revision without traffic, whether the cutover can work
activate <image>      check, close the service, stop it, copy the database, activate once, restart without approval, open
ordinary              before an ordinary deployment: stop if an earlier step did not end
recover               after a failed, cancelled or lost activation: open again with the version the database proves
restore-backup        after a finished cutover: ask first whether the copy can come back, then put the copy and the previous version back; later writes are set aside
drop-backup           remove the private copy of the database, which stays on the database server until then

The service itself keeps the state, so a lost runner loses nothing: PREVIOUS names the image to return to from the
first start that may change the database until one outcome is proved. BEFORE names it as long as the copy exists.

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
INSTANCES = "run.googleapis.com/manualInstanceCount"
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


def ask(mode, image, run, sleep, read):
    """One answer of the real database server. The service stays open: the revision gets no traffic and goes again."""
    print("Cutover: checking the database server", flush=True)
    try:
        update(run, "--no-traffic", f"--tag={TAG}", f"--image={image}", PLAIN,
               f"--update-env-vars={BACKUP}={mode},{PREVIOUS}={container(describe(run))['image']}")
        url = next(t["url"] for t in describe(run)["status"]["traffic"] if t.get("tag") == TAG)
        return read(url + "/actuator/health")
    finally:
        end_check(describe(run), run, sleep)


def kept(image, run):
    """The way back needs this image, and a check while the service is open shows that this identity can find it."""
    try:
        run("artifacts", "docker", "images", "describe", image, "--format=value(image_summary.digest)", output=True)
    except subprocess.CalledProcessError:
        raise ValueError("The image of the previous version is not found in the registry. The service was open all the time") from None


def check(image, run=gcloud, sleep=time.sleep, read=fetch):
    service = describe(run)
    closable(service)
    kept(container(service)["image"], run)
    report = ask("check", image, run, sleep, read)
    for name in ("neon", "missing", "databaseMb", "usedMb", "limitMb", "otherSessions", "blockers"):
        print(f"  {name}: {json.dumps(report[name])}", flush=True)
    if report["neon"] is not True:
        raise ValueError("The database is not on the documented server")
    if report["missing"]:
        raise ValueError("The copy or its way back would not work: " + ", ".join(report["missing"]))
    if report["limitMb"] and report["usedMb"] + 1.1 * report["databaseMb"] > report["limitMb"]:
        raise ValueError("There is no room for the copy")
    if report["blockers"]:
        raise ValueError("The guard would refuse: " + ", ".join(report["blockers"]))


def end_check(service, run, sleep):
    previous = setting(service, PREVIOUS)
    if previous:
        attempt(run, sleep, "--no-traffic", f"--image={previous}", f"--remove-env-vars={BACKUP},{PREVIOUS}", READY if activated(service) else PLAIN)
    settle(run, sleep, "--to-latest", lambda s: any(t.get("latestRevision") and t.get("percent") == 100 for t in s["status"]["traffic"]), "update-traffic")
    settle(run, sleep, f"--remove-tags={TAG}", newest_has_traffic, "update-traffic")


def settle(run, sleep, flag, reached, command="update"):
    """A change that makes no revision. gcloud also fails when the change is there but the newest revision is a broken one,
    as after a refused cutover. So the service itself decides."""
    for left in reversed(range(3)):
        try:
            return run("run", "services", command, SERVICE, region(), flag, "--quiet")
        except subprocess.CalledProcessError:
            service = describe(run)
            if reached(service) and service["status"].get("observedGeneration") == service["metadata"]["generation"]:
                return None
            if not left:
                raise
            sleep(15)


def close(run, sleep):
    settle(run, sleep, "--ingress=internal", lambda s: outer(s).get(INGRESS) == "internal")
    settle(run, sleep, "--scaling=0", lambda s: outer(s).get(SCALING) == "manual" and str(outer(s).get(INSTANCES)) == "0")


def reopen(run, sleep):
    settle(run, sleep, "--scaling=auto", lambda s: outer(s).get(SCALING, "automatic") == "automatic")
    settle(run, sleep, "--ingress=all", is_open)


def activate(image, run=gcloud, sleep=time.sleep, read=fetch):
    check(image, run, sleep, read)
    service = describe(run)
    timeout = closable(service)
    print("Cutover: closing", flush=True)
    close(run, sleep)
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
    attempt(run, sleep, f"--remove-env-vars={PREVIOUS},{BACKUP}", f"--update-env-vars={BEFORE}={previous}", f"--update-labels={LABEL}={EDITION}", READY)
    reopen(run, sleep)


def starts(run, *flags):
    try:
        update(run, *flags)
        return True
    except subprocess.CalledProcessError:
        return False


def recover(run=gcloud, sleep=time.sleep):
    """True when the version after the cutover is open. An image is chosen only on proof from the database, never on a failure."""
    service = describe(run)
    previous, image = setting(service, PREVIOUS), container(service)["image"]
    if (setting(service, BACKUP) or "").startswith("check") or (is_open(service) and not previous and not newest_has_traffic(service)):
        end_check(service, run, sleep)
        print("Only a check was running. The service was open all the time")
        return activated(service)
    if not previous:
        # The cutover is complete, or never started, or the previous version is back already.
        if setting(service, BACKUP):
            # Only an interrupted drop-backup leaves it here.
            attempt(run, sleep, f"--remove-env-vars={BACKUP}")
        if not is_open(service):
            reopen(run, sleep)
        print(f"The {'version after the cutover' if activated(service) else 'previous version'} is open")
        return activated(service)
    if image != previous:
        explain(run)
        # A cancelled workflow does not cancel an instance that may still change the database. Stop it before asking.
        close(run, sleep)
        sleep(60)
        if proved_complete(run, sleep, image):
            complete(run, sleep, previous)
            print("The database has the cutover. The version after it is open")
            return True
    go_back(run, sleep, previous)
    print("The database is as before the cutover. The previous version is open")
    return False


def go_back(run, sleep, previous):
    """Only after the proof that the database does not have the cutover."""
    attempt(run, sleep, f"--image={previous}", "--scaling=auto", ORDINARY, PLAIN)
    attempt(run, sleep, f"--remove-env-vars={PREVIOUS},{BEFORE}", f"--remove-labels={LABEL}")
    reopen(run, sleep)


def proved_complete(run, sleep, image):
    """Two starts that exclude each other: one needs the completed cutover, the other needs that nothing was committed.
    Both decide before Flyway, so a wrong guess never migrates a database that the previous version still has to open."""
    for _ in range(3):
        if starts(run, f"--image={image}", "--scaling=auto", f"--remove-env-vars={APPROVED}", f"--update-env-vars={BACKUP}=prove-pending", PLAIN):
            return False
        if starts(run, f"--image={image}", "--scaling=auto", f"--remove-env-vars={APPROVED}", f"--update-env-vars={BACKUP}=prove-complete", STEADY):
            return True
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


def restore_backup(run=gcloud, sleep=time.sleep, read=fetch):
    service = describe(run)
    before, image = setting(service, BEFORE), container(service)["image"]
    if not activated(service) or not before or setting(service, PREVIOUS) or not is_open(service) or not newest_has_traffic(service):
        raise ValueError("There is no finished cutover with a copy to go back to")
    kept(before, run)
    missing = ask("check-restore", image, run, sleep, read)["missing"]
    if missing:
        raise ValueError("The copy cannot come back: " + ", ".join(missing) + ". The service was open all the time")
    close(run, sleep)
    sleep(min(int(service["spec"]["template"]["spec"].get("timeoutSeconds", 300)), LONGEST_REQUEST) + 30)
    if starts(run, f"--image={image}", "--scaling=auto", f"--update-env-vars={BACKUP}=restore,{PREVIOUS}={before}", PLAIN):
        go_back(run, sleep, before)
    elif recover(run, sleep):
        raise ValueError("The copy did not come back. The version after the cutover is open again and nothing was lost")
    print("The database and the version from before the cutover are back")


def drop_backup(run=gcloud, sleep=time.sleep):
    service = describe(run)
    if not activated(service) or setting(service, PREVIOUS) or not is_open(service):
        raise ValueError("There is no finished cutover, so the copy of the database stays")
    # The way back ends first. Otherwise a later way back could find no copy.
    attempt(run, sleep, f"--remove-env-vars={BEFORE}")
    try:
        update(run, f"--update-env-vars={BACKUP}=drop")
    finally:
        attempt(run, sleep, f"--remove-env-vars={BACKUP}")


def ordinary(run=gcloud):
    """An ordinary deployment would keep the settings of an interrupted run."""
    service = describe(run)
    if setting(service, BACKUP) or setting(service, PREVIOUS):
        raise ValueError("An earlier cutover step did not end. Start this workflow with identity_cutover=recover")


def main(args):
    if len(args) == 2 and args[0] in ("check", "activate"):
        {"check": check, "activate": activate}[args[0]](args[1])
    elif len(args) == 1 and args[0] in ("ordinary", "recover", "restore-backup", "drop-backup"):
        {"ordinary": ordinary, "recover": recover, "restore-backup": restore_backup, "drop-backup": drop_backup}[args[0]]()
    else:
        raise ValueError("use check <image>, activate <image>, ordinary, recover, restore-backup or drop-backup")


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except (ValueError, KeyError, subprocess.CalledProcessError) as error:
        sys.exit(f"Identity cutover stopped: {error}")
