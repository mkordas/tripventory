import json
import os
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import identity_cutover as c


def service(**over):
    value = {
        "metadata": {"labels": {}, "annotations": {"run.googleapis.com/ingress": "all"}},
        "spec": {"template": {"metadata": {}, "spec": {"containers": [{"image": "old"}], "timeoutSeconds": 300}}},
        "status": {"traffic": [{"percent": 100, "latestRevision": True}]},
    }
    value["metadata"].update(over)
    return value


class Cloud:
    """Records every change; fails where the test says so."""
    def __init__(self, live=None, fail=()):
        self.live, self.fail, self.changes = live or service(), list(fail), []

    def __call__(self, *args, output=False):
        if args[:3] == ("run", "services", "describe"):
            return json.dumps(self.live)
        if args[0] == "logging":
            return "x IllegalStateException: Catalogue cutover blocked: reference in visit_episode\nsecret line\n"
        flags = [a for a in args if a.startswith("--") and not a.startswith(("--region", "--quiet", "--startup"))]
        self.changes.append(flags)
        if self.fail and self.fail[0] in flags:
            self.fail.pop(0)
            raise subprocess.CalledProcessError(1, "gcloud")


class CutoverTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.state = self.folder / "state.json"
        environment = patch.dict(os.environ, {"REGION": "r", "PROJECT": "p"})
        environment.start()
        self.addCleanup(environment.stop)

    def jar(self, *names):
        path = self.folder / "backend.jar"
        with zipfile.ZipFile(path, "w") as archive:
            for name in names:
                archive.writestr(name, "")
        return path

    def test_an_ordinary_deployment_waits_for_the_cutover_without_a_change(self):
        new, cloud = self.jar("BOOT-INF/classes/" + c.MIGRATION), Cloud()
        with self.assertRaisesRegex(ValueError, "pending"):
            c.ready(new, cloud)
        self.assertEqual([], cloud.changes)
        c.ready(new, Cloud(service(labels={c.LABEL: c.EDITION})))
        c.ready(self.jar("BOOT-INF/classes/other.sql"), Cloud())

    def test_the_migration_it_looks_for_exists(self):
        root = Path(__file__).resolve().parents[2] / "backend/src/main/resources"
        self.assertTrue((root / c.MIGRATION).is_file())

    def test_the_service_is_closed_and_stopped_before_approval_and_opens_last(self):
        cloud, waits = Cloud(), []
        c.activate("new", self.state, cloud, waits.append)
        self.assertEqual([
            ["--ingress=internal"], ["--scaling=0"],
            ["--image=new", "--scaling=auto", f"--update-env-vars={c.APPROVED}=true,{c.BACKUP}=create"],
            [c.ORDINARY], [f"--update-labels={c.LABEL}={c.EDITION}"], ["--ingress=all"]], cloud.changes)
        self.assertEqual([330], waits)
        self.assertTrue(c.recover(self.state, cloud))
        self.assertEqual(6, len(cloud.changes))

    def test_a_refused_cutover_brings_the_previous_version_back(self):
        cloud = Cloud(fail=["--image=new", "--image=new"])
        with self.assertRaises(subprocess.CalledProcessError):
            c.activate("new", self.state, cloud, lambda _: None)
        self.assertFalse(c.recover(self.state, cloud))
        self.assertEqual([["--image=old", "--scaling=auto", c.ORDINARY], ["--ingress=all"]], cloud.changes[-2:])
        self.assertFalse(any("labels" in flag for change in cloud.changes for flag in change))

    def test_a_completed_cutover_never_goes_back_to_the_previous_version(self):
        cloud = Cloud(fail=[c.ORDINARY])
        with self.assertRaises(subprocess.CalledProcessError):
            c.activate("new", self.state, cloud, lambda _: None)
        self.assertTrue(c.recover(self.state, cloud))
        self.assertFalse(any("--image=old" in change for change in cloud.changes))
        self.assertEqual(["--ingress=all"], cloud.changes[-1])

    def test_a_failure_while_closing_only_opens_the_service_again(self):
        cloud = Cloud(fail=["--scaling=0"])
        with self.assertRaises(subprocess.CalledProcessError):
            c.activate("new", self.state, cloud, lambda _: None)
        self.assertFalse(c.recover(self.state, cloud))
        self.assertFalse(any("--image=new" in change for change in cloud.changes))
        self.assertEqual(["--ingress=all"], cloud.changes[-1])

    def test_nothing_changes_when_closing_would_not_stop_every_writer(self):
        busy = service(annotations={"run.googleapis.com/minScale": "1"})
        split = service()
        split["status"]["traffic"] = [{"percent": 50, "latestRevision": True}, {"percent": 50}]
        for live in (busy, split, service(labels={c.LABEL: c.EDITION})):
            cloud = Cloud(live)
            with self.assertRaises(ValueError):
                c.activate("new", self.state, cloud, lambda _: None)
            self.assertEqual([], cloud.changes)
            self.assertFalse(c.recover(self.state, cloud))

    def test_the_copy_is_removed_only_after_the_cutover(self):
        cloud = Cloud()
        with self.assertRaises(ValueError):
            c.drop_backup(cloud)
        self.assertEqual([], cloud.changes)
        cloud = Cloud(service(labels={c.LABEL: c.EDITION}))
        c.drop_backup(cloud)
        self.assertEqual([[f"--update-env-vars={c.BACKUP}=drop"], [c.ORDINARY]], cloud.changes)


if __name__ == "__main__":
    unittest.main()
