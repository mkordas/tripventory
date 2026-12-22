#!/usr/bin/env python3
"""Verify trusted owner label, current PR and unchanged reviewed AeroDataBox guard."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys

SHA = re.compile(r"[a-f0-9]{40}")
LABEL = "preview-live"
# Source blobs pin #802 guards and #816 single-flight revision da5543e7. Updates to this
# allowlist must be reviewed on the protected control branch, not in a PR preview.
PREFIX = "backend/src/main/"
AERO = PREFIX + "kotlin/io/tripventory/aviation/infrastructure/aerodatabox/"
RES = PREFIX + "resources/"
GUARD = {
    AERO + "AeroDataBoxClient.kt": "3f0682da50364972be0593c28bf2bcafd3613d48",
    AERO + "AeroDataBoxConfiguration.kt": "59087c0297bd53ae0550f1077ccef055fc4f283b",
    AERO + "AeroDataBoxLiveFlightTrackingProvider.kt": "3c2d553561a5c8949b8f07da178e24103dfe6ce7",
    AERO + "JdbcAeroDataBoxJourneyBudget.kt": "a919f41b45fd814d2f82382e2c51e10ad9896ece",
    PREFIX + "kotlin/io/tripventory/aviation/application/LiveFlightJourneyService.kt": "a719cd975c131696a754983aec711222675c72a3",
    PREFIX + "kotlin/io/tripventory/aviation/application/LivePreviewFlightSelection.kt": "8995696ff0293d3163c68c211ab90a2df77048ff",
    PREFIX + "kotlin/io/tripventory/backend/LivePreviewFlightConfiguration.kt": "662839efcc008e3dbcc757c6ea9f3e6c40e8cb36",
    PREFIX + "kotlin/io/tripventory/backend/LocalDemoDataSeeder.kt": "4de95e77dbbe43fa3a448731e05161ee36f996d0",
    RES + "application.yml": "6a59ae425176b9472e2ec133c0bacf4f0619fcd6",
    RES + "db/migration/V1093__live_flight_journey.sql": "fc2206ddbcb12ffd47260994f64fce7484358894",
    RES + "db/migration/V1093_1__bind_live_flight_track_to_scheduled_departure.sql": "c39aa2b3e5b7b4c1afd3daa912232770eebaf439",
    RES + "db/migration/V1093_2__persist_aerodatabox_journey_budget.sql": "5fe891c22b6000942982ac793b474d1251b56ed0",
    RES + "db/migration/V1093_3__expire_aerodatabox_tracking_and_bind_leg_cooldown.sql": "7b6d86a08ad10216d5a1850733be8e8222505906",
    RES + "db/migration/V1093_4__isolate_live_tracking_by_provider.sql": "4f5325643dbb769d89b3eed423558484c65607f4",
}


def owner_event(env, event):
    owner = env["GITHUB_REPOSITORY_OWNER"]
    repo = env["GITHUB_REPOSITORY"]
    event_repo = event["repository"]
    if (env["GITHUB_EVENT_NAME"] != "pull_request_target" or env["GITHUB_REF_PROTECTED"] != "true"
            or env["GITHUB_REF"] != "refs/heads/main" or env["GITHUB_RUN_ATTEMPT"] != "1"
            or not owner or env["GITHUB_ACTOR"] != owner or env["GITHUB_TRIGGERING_ACTOR"] != owner
            or event["sender"]["login"] != owner or event["action"] != "labeled"
            or event["label"]["name"] != LABEL or event_repo["full_name"] != repo
            or event_repo["default_branch"] != "main"):
        raise ValueError("Not a first-attempt owner live label from protected main.")
    pr = event["pull_request"]
    number, head = pr["number"], pr["head"]["sha"]
    if type(number) is not int or number < 1 or not SHA.fullmatch(head):
        raise ValueError("Invalid live preview PR identity.")
    verify_pr(pr, number, head, repo)
    return number, head


def verify_pr(pr, number, head, repo):
    if (pr["number"] != number or pr["head"]["sha"] != head or pr["state"] != "open"
            or pr["head"]["repo"]["full_name"] != repo or pr["base"]["repo"]["full_name"] != repo
            or pr["base"]["ref"] != "main"
            or LABEL not in {label["name"] for label in pr["labels"]}):
        raise ValueError("Owner live label or exact same-repository PR head changed.")


def git(*args):
    return subprocess.check_output(["git", *args], text=True, stderr=subprocess.DEVNULL).strip()


def verify_guard(head):
    for path, digest in GUARD.items():
        # Insist on ordinary blobs, not symlinks or submodules.
        actual = git("ls-tree", "--full-tree", head, "--", path)
        if actual != f"100644 blob {digest}\t{path}":
            raise ValueError(f"PR changes or lacks reviewed guard source: {path}")


def main():
    try:
        event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
        number, head = owner_event(os.environ, event)
        repo = os.environ["GITHUB_REPOSITORY"]
        main = repo + "/git/ref/heads/main"
        live_main = json.loads(subprocess.check_output(["gh", "api", "repos/" + main]))["object"]["sha"]
        if live_main != os.environ["GITHUB_SHA"] or git("rev-parse", "HEAD") != live_main:
            raise ValueError("Trusted main control checkout changed; reapply the label.")
        live = json.loads(subprocess.check_output(["gh", "api", f"repos/{repo}/pulls/{number}"]))
        verify_pr(live, number, head, repo)
        git("fetch", "--quiet", "--depth=1", "--filter=blob:none", "--no-tags", "--no-recurse-submodules", "origin", f"refs/pull/{number}/head")
        if git("rev-parse", "FETCH_HEAD^{commit}") != head:
            raise ValueError("PR head moved after the owner applied the live label.")
        tree = git("rev-parse", f"{head}^{{tree}}")
        if not SHA.fullmatch(tree):
            raise ValueError("Invalid PR tree.")
        verify_guard(head)
        with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as out:
            out.write(f"pr_number={number}\nhead_sha={head}\nhead_tree={tree}\n")
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as exc:
        sys.exit(str(exc) if type(exc) is ValueError else "Could not verify the trusted owner live preview request.")


if __name__ == "__main__":
    main()
