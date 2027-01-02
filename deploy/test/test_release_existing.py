import os
import tempfile
import unittest
from datetime import datetime
from pathlib import Path
from unittest.mock import patch
from zoneinfo import ZoneInfo
import release_existing as r

TARGET = "a" * 40
NEW = "b" * 40
OLD = "c" * 40
DIGEST = "d" * 64
CI = 123
NUMBER = 42
ENV = {
    "GITHUB_REPOSITORY": r.REPO, "GITHUB_REF": "refs/heads/main",
    "GITHUB_EVENT_NAME": "workflow_dispatch", "RELEASE_TARGET": "production",
    "DRY_RUN": "false", "TEST_DEPLOY_ENABLED": "true", "PHONE_APK_ENABLED": "true",
}


def run(sha=TARGET, number=NUMBER):
    return {"id": CI, "run_number": number, "head_sha": sha, "path": ".github/workflows/ci.yml",
            "head_branch": "main", "event": "push", "status": "completed", "conclusion": "success",
            "head_repository": {"full_name": r.REPO}}


class Fixture:
    def __init__(self):
        self.web = TARGET
        self.direct = TARGET
        self.phone = TARGET
        self.phone_number = NUMBER
        self.health = "UP"
        self.digest = DIGEST
        self.public = True
        self.releases = True
        self.ci = "success"
        self.tag_sha = None
        self.dispatched = []
        self.waited = []
        self.active = None
        self.make_current = True

    def get(self, path):
        if path == "commits/main":
            return {"sha": NEW}
        if path == f"commits?sha={NEW}&per_page=100":
            return [{"sha": NEW}, {"sha": TARGET}]
        if path == f"actions/runs/{CI}/artifacts?per_page=100":
            return {"artifacts": [{"name": n, "expired": False, "size_in_bytes": 1}
                    for n in ("web-e2e-revision", "web-e2e-backend-jar", "web-e2e-wasm-dist")]}
        if path == f"actions/runs/{CI}":
            return dict(run(), conclusion=self.ci)
        if path.startswith("compare/"):
            old, new = path[len("compare/"):].split("...")
            order = {OLD: 0, TARGET: 1, NEW: 2}
            return {"status": "ahead" if order[old] < order[new] else "behind",
                    "merge_base_commit": {"sha": old if order[old] < order[new] else new}}
        if path.startswith("actions/workflows/ci.yml/runs?"):
            if "head_sha=" in path:
                requested = path.split("head_sha=")[1].split("&")[0]
                return {"workflow_runs": [run(requested, self.phone_number if requested == self.phone else NUMBER)]}
            return {"workflow_runs": [run()]}
        if path == "releases?per_page=100":
            if not self.releases:
                return []
            tag = f"phone-{self.phone_number}"
            return [{"tag_name": tag, "target_commitish": self.phone, "draft": False, "prerelease": True,
                     "assets": [
                        {"name": "Tripventory.apk", "state": "uploaded", "size": 20,
                         "digest": "sha256:" + self.digest,
                         "browser_download_url": f"{r.RELEASE_URL}{tag}/Tripventory.apk"},
                        {"name": "SHA256SUMS", "state": "uploaded", "size": 70,
                         "browser_download_url": f"{r.RELEASE_URL}{tag}/SHA256SUMS"},
                    ]}]
        if path == f"git/ref/tags/phone-{self.phone_number}":
            return {"object": {"type": "commit", "sha": self.tag_sha or self.phone}}
        if path.startswith("actions/workflows/"):
            if self.active and "/hourly.yml/" in path and "status=in_progress" in path:
                return {"workflow_runs": [{"id": self.active, "head_branch": "main",
                    "path": ".github/workflows/hourly.yml", "head_repository": {"full_name": r.REPO}}]}
            return {"workflow_runs": []}
        raise AssertionError(path)

    def fetch(self, url, head=False):
        if url == r.WEB + "/revision.txt":
            return self.web
        if url == r.ORIGIN + "/revision.txt":
            return self.direct
        if url.endswith("/actuator/health"):
            return '{"status":"' + self.health + '"}'
        if url.endswith("/SHA256SUMS"):
            return f"{DIGEST}  Tripventory.apk"
        if url.endswith("/Tripventory.apk") and head:
            return "200" if self.public else "404"
        raise AssertionError(url)

    def send(self, channel):
        self.dispatched.append(channel)
        return 101 + len(self.dispatched)

    def wait(self, channel, number, get):
        self.waited.append((channel, number))
        if self.make_current and number != self.active:
            if channel == "web":
                self.web = self.direct = TARGET
            else:
                self.phone = TARGET
                self.phone_number = NUMBER

    def release(self, env=ENV, hour=12):
        return r.release(env, TARGET, CI, self.get, self.fetch, self.send, self.wait,
            datetime(2027, 1, 1, hour, tzinfo=ZoneInfo("Europe/Warsaw")))


class ExistingProductionReleaseTest(unittest.TestCase):
    def test_explicit_canonical_production_only(self):
        for key in ENV:
            with self.subTest(key=key):
                altered = dict(ENV, **{key: "invalid"})
                f = Fixture()
                with self.assertRaises(ValueError):
                    f.release(altered)
                self.assertEqual([], f.dispatched)

    def test_all_current_produces_receipt_without_dispatch(self):
        f = Fixture()
        f.release()
        self.assertEqual([], f.dispatched)
        self.assertEqual([], f.waited)

    def test_dispatch_only_old_channel_and_recheck(self):
        f = Fixture()
        f.web = f.direct = OLD
        f.release()
        self.assertEqual(["web"], f.dispatched)
        f = Fixture()
        f.phone = OLD
        f.release()
        self.assertEqual(["android"], f.dispatched)

    def test_both_channels_outdated(self):
        f = Fixture()
        f.web = f.direct = f.phone = OLD
        f.release()
        self.assertEqual(["web", "android"], f.dispatched)

    def test_existing_active_run_gets_one_chance_then_only_one_dispatch(self):
        f = Fixture()
        f.web = f.direct = OLD
        f.active = 500
        f.release()
        self.assertEqual([("web", 500), ("web", 102)], f.waited)
        self.assertEqual(["web"], f.dispatched)

    def test_skipped_or_noop_cannot_claim_success(self):
        f = Fixture()
        f.web = f.direct = OLD
        f.make_current = False
        with self.assertRaisesRegex(ValueError, "without the required live production receipts"):
            f.release()
        self.assertEqual(["web"], f.dispatched)

    def test_newer_green_revision_is_accepted_without_downgrade(self):
        f = Fixture()
        f.web = f.direct = f.phone = NEW
        f.phone_number = NUMBER + 1
        f.release()
        self.assertEqual([], f.dispatched)

    def test_unhealthy_or_invalid_release_fail_closed(self):
        for field, value in (("health", "DOWN"), ("digest", "e"*64), ("public", False),
                             ("tag_sha", OLD), ("ci", "failure")):
            with self.subTest(field=field):
                f = Fixture()
                setattr(f, field, value)
                with self.assertRaises(ValueError):
                    f.release()
                self.assertEqual([], f.dispatched)

    def test_night_hours_and_divergent_domains(self):
        f = Fixture()
        f.web = f.direct = OLD
        with self.assertRaisesRegex(ValueError, "outside"):
            f.release(hour=4)
        self.assertEqual([], f.dispatched)
        f = Fixture()
        f.web = OLD
        f.release()
        self.assertEqual(["web"], f.dispatched)

    def test_plan_selects_exact_green_and_exports_outputs(self):
        f = Fixture()
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp)/"outputs"
            r.plan(dict(ENV, GITHUB_OUTPUT=str(path)), f.get)
            self.assertEqual(f"target_sha={TARGET}\nrun_id={CI}\n", path.read_text())

    def test_dispatch_is_exact_and_does_not_retry_missing_receipt(self):
        with patch.object(r.subprocess, "check_output", return_value='{"workflow_run_id":123}') as command:
            self.assertEqual(123, r.dispatch("android"))
            args = command.call_args.args[0]
            self.assertIn(f"repos/{r.REPO}/actions/workflows/android-sideload.yml/dispatches", args)
            self.assertIn("ref=main", args)
        with patch.object(r.subprocess, "check_output", return_value='{}') as command:
            with self.assertRaises(ValueError):
                r.dispatch("web")
            command.assert_called_once()

    def test_failed_or_wrong_dispatch_cannot_be_success(self):
        job = {"id": 13, "head_branch": "main", "path": ".github/workflows/hourly.yml",
               "head_repository": {"full_name": r.REPO}, "status": "completed", "conclusion": "failure"}
        with self.assertRaisesRegex(ValueError, "failure"):
            r.wait_run("web", 13, lambda _: job)
        with self.assertRaisesRegex(ValueError, "identity"):
            r.wait_run("android", 13, lambda _: job)


if __name__ == "__main__":
    unittest.main()
