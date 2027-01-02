import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import identity_cutover as c


def service(**over):
    value = {
        "metadata": {"labels": {}, "annotations": {c.INGRESS: "all"}, "generation": 7},
        "spec": {"template": {"metadata": {}, "spec": {"containers": [{"image": "old"}], "timeoutSeconds": 300}}},
        "status": {"traffic": [{"percent": 100, "latestRevision": True}], "observedGeneration": 7},
    }
    value["metadata"].update(over)
    return value


class Cloud:
    """The service, the database behind it and the rules of a start. `fail` lists the numbers of the changes that break, with
    `late` after they took effect. gcloud also reports an error for every change while the newest revision is a broken one."""
    def __init__(self, live=None, fail=(), commits=True, late=False, copy=True):
        self.late, self.ready, self.copy = late, True, copy
        self.later_migration, self.migrated, self.images = False, False, {"old", "new"}
        self.live, self.fail, self.commits = live or service(), set(fail), commits
        self.changes, self.committed, self.serving, self.newest = [], False, "old", "old"

    def image(self):
        return c.container(self.live)["image"]

    def env(self):
        return {e["name"]: e["value"] for e in c.container(self.live).get("env", [])}

    def open(self):
        return c.is_open(self.live)

    def __call__(self, *args, output=False):
        if args[:3] == ("run", "services", "describe"):
            return json.dumps(self.live)
        if args[0] == "artifacts":
            if args[4] not in self.images:
                raise subprocess.CalledProcessError(1, "gcloud")
            return "digest"
        if args[0] == "logging":
            return "x IllegalStateException: Catalogue cutover blocked: reference in visit_episode\nIllegalStateException: secret\n"
        flags = [a for a in args if a.startswith("--") and not a.startswith(("--region", "--quiet", "--startup"))]
        self.changes.append(flags)
        broken = len(self.changes) in self.fail
        if broken and not self.late:
            raise subprocess.CalledProcessError(1, "gcloud")
        self.apply(flags)
        if broken or not self.ready:
            raise subprocess.CalledProcessError(1, "gcloud")

    def apply(self, flags):
        env, starts = self.env(), False
        for flag in flags:
            name, _, value = flag[2:].partition("=")
            if name == "to-latest":
                tags = [t for t in self.live["status"]["traffic"] if t.get("tag")]
                self.live["status"]["traffic"] = [{"percent": 100, "latestRevision": True}] + tags
                self.serving = self.newest
            elif name == "remove-tags":
                self.live["status"]["traffic"] = [t for t in self.live["status"]["traffic"] if not t.get("tag")]
            elif name == "no-traffic":
                self.live["status"]["traffic"] = [{"percent": 100}] + [t for t in self.live["status"]["traffic"] if t.get("tag")]
            elif name == "tag":
                self.live["status"]["traffic"].append({"tag": value, "url": "https://check"})
            elif name == "remove-labels":
                self.live["metadata"]["labels"].pop(value, None)
            elif name == "ingress":
                self.live["metadata"]["annotations"][c.INGRESS] = value
            elif name == "scaling":
                self.live["metadata"]["annotations"][c.SCALING] = "automatic" if value == "auto" else "manual"
                self.live["metadata"]["annotations"][c.INSTANCES] = value
            elif name == "image":
                c.container(self.live)["image"], starts = value, True
            elif name == "update-labels":
                self.live["metadata"]["labels"].update([value.split("=")])
                starts = True
            elif name == "remove-env-vars":
                env, starts = {k: v for k, v in env.items() if k not in value.split(",")}, True
            elif name == "update-env-vars":
                env.update(v.split("=", 1) for v in value.split(","))
                starts = True
        c.container(self.live)["env"] = [{"name": k, "value": v} for k, v in env.items()]
        if starts:
            self.ready = self.start(env)

    def start(self, env):
        if self.image() == "old":
            # The live version cannot start on a database after the cutover.
            works = not self.committed and not self.migrated
        elif env.get(c.BACKUP) == "prove-pending":
            works = not self.committed
        elif env.get(c.BACKUP) in ("check", "check-restore"):
            works = True
        elif env.get(c.BACKUP) == "restore":
            works = self.copy
            self.committed = self.committed and not self.copy
        elif env.get(c.BACKUP) == "prove-complete" and not self.committed:
            works = False
        else:
            # Flyway runs before the guard. A later version may bring a migration that the previous one refuses.
            self.migrated = self.migrated or (self.later_migration and not self.committed)
            self.committed = self.committed or (env.get(c.APPROVED) == "true" and self.commits)
            works = self.committed
        if works:
            self.newest = "proof" if env.get(c.BACKUP) in ("prove-pending", "check", "check-restore", "restore") else self.image()
            if any(t.get("latestRevision") for t in self.live["status"]["traffic"]):
                self.serving = self.newest
        return works


GOOD = {"neon": True, "missing": [], "databaseMb": 90, "usedMb": 100, "limitMb": 512, "otherSessions": 0, "blockers": []}
CHECK = 4  # changes of the check before the closing


class CutoverTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        environment = patch.dict(os.environ, {"REGION": "r", "PROJECT": "p"})
        environment.start()
        self.addCleanup(environment.stop)
        silent = patch("builtins.print")
        self.printed = silent.start()
        self.addCleanup(silent.stop)

    def activate(self, cloud):
        try:
            c.activate("new", cloud, lambda _: None, lambda _: GOOD)
            return True
        except subprocess.CalledProcessError:
            return False

    def finished(self, **rules):
        cloud = Cloud(**rules)
        self.assertTrue(self.activate(cloud))
        cloud.changes.clear()
        return cloud

    def test_the_service_is_closed_and_stopped_before_approval_and_opens_last(self):
        cloud, waits = Cloud(), []
        c.activate("new", cloud, waits.append, lambda _: GOOD)
        self.assertEqual([
            ["--no-traffic", f"--tag={c.TAG}", "--image=new", f"--update-env-vars={c.BACKUP}=check,{c.PREVIOUS}=old"],
            ["--no-traffic", "--image=old", f"--remove-env-vars={c.BACKUP},{c.PREVIOUS}"],
            ["--to-latest"], [f"--remove-tags={c.TAG}"],
            ["--ingress=internal"], ["--scaling=0"],
            ["--image=new", "--scaling=auto", f"--update-env-vars={c.APPROVED}=true,{c.BACKUP}=create,{c.PREVIOUS}=old"],
            [c.ORDINARY], [f"--remove-env-vars={c.PREVIOUS},{c.BACKUP}", f"--update-env-vars={c.BEFORE}=old", f"--update-labels={c.LABEL}={c.EDITION}"],
            ["--scaling=auto"], ["--ingress=all"]], cloud.changes)
        self.assertEqual([330], waits)
        self.assertTrue(cloud.open() and cloud.serving == "new")
        self.assertEqual({c.BEFORE: "old"}, cloud.env())

    def test_any_one_or_two_failures_end_open_with_the_version_that_fits_the_database(self):
        """Every pair of failed changes, in the activation or in the recovery, for a cutover that commits and one that is refused."""
        for commits, late in ((True, False), (False, False), (True, True), (False, True)):
            for first in range(1, 20):
                for second in range(first, 20):
                    with self.subTest(commits=commits, late=late, fail=(first, second)):
                        cloud = Cloud(fail=(first, second), commits=commits, late=late)
                        if not self.activate(cloud):
                            try:
                                c.recover(cloud, lambda _: None)
                            except (ValueError, subprocess.CalledProcessError):
                                c.recover(cloud, lambda _: None)
                        self.assertTrue(cloud.open())
                        self.assertEqual("new" if cloud.committed else "old", cloud.serving)
                        self.assertEqual(cloud.committed, c.activated(cloud.live))
                        self.assertEqual({c.BEFORE: "old"} if cloud.committed else {}, cloud.env())
                        self.assertTrue(c.newest_has_traffic(cloud.live))

    def test_the_old_version_never_starts_after_a_commit(self):
        for broken in range(CHECK + 3, 34):
            cloud = Cloud(fail=range(broken, 60))
            self.activate(cloud)
            with self.subTest(broken=broken):
                try:
                    c.recover(cloud, lambda _: None)
                except (ValueError, subprocess.CalledProcessError):
                    pass
                if cloud.committed:
                    self.assertFalse(any("--image=old" in change for change in cloud.changes[CHECK:]))

    def test_a_runner_that_is_lost_at_any_moment_leaves_enough_to_recover(self):
        for last in range(0, 12):
            cloud, calls = Cloud(), []

            def runner(*args, output=False):
                if args[2] in ("update", "update-traffic"):
                    calls.append(args)
                    if len(calls) > last:
                        raise KeyboardInterrupt
                return cloud(*args, output=output)
            with self.subTest(last=last):
                try:
                    c.activate("new", runner, lambda _: None, lambda _: GOOD)
                except KeyboardInterrupt:
                    pass
                c.recover(cloud, lambda _: None)
                self.assertTrue(cloud.open() and c.newest_has_traffic(cloud.live))
                self.assertEqual("new" if cloud.committed else "old", cloud.serving)

    def test_a_check_that_finds_a_problem_leaves_the_service_open_and_as_it_was(self):
        for problem in ({"neon": False}, {"missing": ["ownership of the database"]}, {"limitMb": 190}, {"blockers": ["visit_episode.geo_entity_id"]}):
            cloud, live = Cloud(), []

            def read(_):
                live.append((cloud.open(), cloud.serving))
                return {**GOOD, **problem}
            with self.subTest(problem=problem), self.assertRaises(ValueError):
                c.activate("new", cloud, lambda _: None, read)
            self.assertEqual([(True, "old")], live)
            self.assertEqual(CHECK, len(cloud.changes))
            self.assertTrue(cloud.open() and cloud.serving == "old" and not cloud.env() and c.newest_has_traffic(cloud.live))

    def test_a_refused_cutover_opens_again_although_every_change_reports_the_broken_revision(self):
        cloud = Cloud(commits=False)
        self.assertFalse(self.activate(cloud))
        self.assertFalse(cloud.open() or cloud.ready)
        self.assertFalse(c.recover(cloud, lambda _: None))
        self.assertTrue(cloud.open() and cloud.serving == "old" and not cloud.env())

    def test_the_way_back_ends_open_with_the_version_that_fits_after_any_two_failures(self):
        for copy, late in ((True, False), (True, True), (False, False), (False, True)):
            for first in range(0, 18):
                for second in range(first, 18):
                    with self.subTest(copy=copy, late=late, fail=(first, second)):
                        cloud = self.finished(copy=copy)
                        cloud.fail, cloud.late, cloud.later_migration = {first, second}, late, True
                        try:
                            c.restore_backup(cloud, lambda _: None, lambda _: {"missing": []})
                        except (ValueError, subprocess.CalledProcessError):
                            try:
                                c.recover(cloud, lambda _: None)
                            except (ValueError, subprocess.CalledProcessError):
                                c.recover(cloud, lambda _: None)
                        self.assertTrue(cloud.open() and c.newest_has_traffic(cloud.live))
                        self.assertTrue(cloud.committed or copy)
                        self.assertEqual("new" if cloud.committed else "old", cloud.serving)
                        self.assertEqual(cloud.committed, c.activated(cloud.live))
                        self.assertEqual({c.BEFORE: "old"} if cloud.committed else {}, cloud.env())

    def test_a_lost_runner_on_the_way_back_leaves_enough_to_recover(self):
        for last in range(0, 12):
            cloud, calls = self.finished(), []

            def runner(*args, output=False):
                if args[2] in ("update", "update-traffic"):
                    calls.append(args)
                    if len(calls) > last:
                        raise KeyboardInterrupt
                return cloud(*args, output=output)
            with self.subTest(last=last):
                try:
                    c.restore_backup(runner, lambda _: None, lambda _: {"missing": []})
                except KeyboardInterrupt:
                    pass
                c.recover(cloud, lambda _: None)
                self.assertTrue(cloud.open() and c.newest_has_traffic(cloud.live))
                self.assertEqual("new" if cloud.committed else "old", cloud.serving)

    def test_a_copy_that_cannot_come_back_never_closes_the_service(self):
        cloud = self.finished()
        with self.assertRaises(ValueError):
            c.restore_backup(cloud, lambda _: None, lambda _: {"missing": ["the copy"]})
        self.assertFalse(any("--ingress=internal" in change for change in cloud.changes))
        self.assertTrue(cloud.open() and cloud.serving == "new" and c.newest_has_traffic(cloud.live))
        cloud = self.finished()
        cloud.images = {"new"}
        for live in (cloud, Cloud()):
            live.changes.clear()
            with self.assertRaises(ValueError):
                c.restore_backup(live, lambda _: None, lambda _: {"missing": []})
            self.assertEqual([], live.changes)

    def test_an_ordinary_deployment_waits_until_an_interrupted_step_is_cleaned_up(self):
        cloud = self.finished()
        c.ordinary(cloud)
        c.ordinary(Cloud())
        cloud.apply([f"--update-env-vars={c.BACKUP}=check-restore,{c.PREVIOUS}=new"])
        with self.assertRaises(ValueError):
            c.ordinary(cloud)
        cloud = self.finished()
        cloud.apply([f"--update-env-vars={c.BACKUP}=drop"])
        with self.assertRaises(ValueError):
            c.ordinary(cloud)
        self.assertTrue(c.recover(cloud, lambda _: None))
        c.ordinary(cloud)
        self.assertTrue(cloud.open() and cloud.serving == "new")

    def test_the_check_needs_the_image_of_the_previous_version(self):
        cloud = Cloud()
        cloud.images = {"new"}
        with self.assertRaises(ValueError):
            c.check("new", cloud, lambda _: None, lambda _: GOOD)
        self.assertEqual([], cloud.changes)

    def test_nothing_changes_when_closing_would_not_stop_every_writer_or_an_earlier_run_is_open(self):
        busy = service(annotations={"run.googleapis.com/minScale": "1"})
        split, slow = service(), service()
        split["status"]["traffic"] = [{"percent": 50, "latestRevision": True}, {"percent": 50}]
        slow["spec"]["template"]["spec"]["timeoutSeconds"] = 3600
        closed = service(annotations={c.INGRESS: "internal"})
        for live in (busy, split, slow, closed, service(labels={c.LABEL: c.EDITION})):
            cloud = Cloud(live)
            with self.assertRaises(ValueError):
                c.activate("new", cloud, lambda _: None, lambda _: GOOD)
            self.assertEqual([], cloud.changes)
        cloud = Cloud()
        self.assertFalse(c.recover(cloud))
        self.assertEqual([], cloud.changes)

    def test_the_public_log_shows_only_messages_of_the_cutover(self):
        c.explain(Cloud())
        text = " ".join(str(call) for call in self.printed.call_args_list)
        self.assertIn("reference in visit_episode", text)
        self.assertNotIn("secret", text)

    def test_the_copy_is_removed_only_after_the_cutover(self):
        cloud = Cloud()
        with self.assertRaises(ValueError):
            c.drop_backup(cloud)
        self.assertEqual([], cloud.changes)
        cloud = self.finished()
        c.drop_backup(cloud)
        self.assertEqual([[f"--remove-env-vars={c.BEFORE}"], [f"--update-env-vars={c.BACKUP}=drop"], [f"--remove-env-vars={c.BACKUP}"]], cloud.changes)
        with self.assertRaises(ValueError):
            c.restore_backup(cloud, lambda _: None)


if __name__ == "__main__":
    unittest.main()
