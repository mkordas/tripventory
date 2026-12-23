import importlib.util
from pathlib import Path
import unittest
import json
import tempfile
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location(
    "expiry", Path(__file__).resolve().parents[1] / "preview-live-expiry.py",
)
EXPIRY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(EXPIRY)


class LivePreviewExpiryTest(unittest.TestCase):
    def test_only_exact_original_owner_control_run(self):
        run = {
            "id": 123, "event": "pull_request_target", "path": ".github/workflows/preview-live.yml",
            "repository": {"full_name": "mkordas/tripventory"}, "actor": {"login": "mkordas"},
            "triggering_actor": {"login": "mkordas"}, "run_attempt": 1, "status": "completed",
        }
        self.assertTrue(EXPIRY.origin(run, "mkordas/tripventory", "mkordas", 123))
        self.assertFalse(EXPIRY.origin(dict(run, run_attempt=2), "mkordas/tripventory", "mkordas", 123))
        self.assertFalse(EXPIRY.origin(dict(run, path=".github/workflows/pr-preview.yml"),
                                       "mkordas/tripventory", "mkordas", 123))

    def test_unarmed_origin_does_not_read_ruleset_or_artifact(self):
        run = {"id": 123, "event": "pull_request_target", "path": ".github/workflows/preview-live.yml",
               "repository": {"full_name": "mkordas/tripventory"}, "actor": {"login": "mkordas"},
               "triggering_actor": {"login": "mkordas"}, "run_attempt": 1, "status": "completed"}
        with tempfile.TemporaryDirectory() as tmp:
            event = Path(tmp) / "event.json"
            event.write_text(json.dumps({"workflow_run": {"id": 123}}))
            out = Path(tmp) / "output"
            env = {"GITHUB_REPOSITORY_OWNER": "mkordas", "GITHUB_REPOSITORY": "mkordas/tripventory",
                   "GITHUB_EVENT_NAME": "workflow_run", "GITHUB_REF": "refs/heads/main",
                   "GITHUB_REF_PROTECTED": "true", "GITHUB_EVENT_PATH": str(event), "GITHUB_OUTPUT": str(out)}
            ref = {"object": {"sha": "b" * 40}}
            unrelated = {"run_id": "122", "reserved_at": 1000, "expires_at": 1900, "calls": 1}
            for ledger, expected_failure in (({"schema": 1, "reservations": []}, False),
                    ({"schema": 1, "reservations": [unrelated]}, False),
                    ({"schema": 1, "reservations": [{"run_id": "123"}]}, True),
                    ({"schema": 1, "reservations": [dict(unrelated, run_id=123)]}, True),
                    ({"schema": 1, "reservations": [dict(unrelated, run_id="0123")]}, True),
                    ({"schema": 1, "reservations": [dict(unrelated, calls=2)]}, True),
                    ({"schema": 1, "reservations": [unrelated, unrelated]}, True),
                    ({"schema": 1, "reservations": [dict(unrelated, run_id="123")]}, True),
                    ({"schema": 2, "reservations": []}, True),
                    ([], True)):
                with self.subTest(ledger=ledger), patch.dict(EXPIRY.os.environ, env, clear=True), \
                        patch.object(EXPIRY, "gh", side_effect=[run, ref, {}]) as gh, \
                        patch.object(EXPIRY.subprocess, "check_output", return_value=json.dumps(ledger).encode()):
                    if expected_failure:
                        with self.assertRaises(SystemExit):
                            EXPIRY.main()
                    else:
                        EXPIRY.main()
                        self.assertEqual(gh.call_count, 2)
                    self.assertFalse(out.exists())

    def test_skipped_workflow_does_not_allocate_expiry_job(self):
        workflow = (Path(__file__).resolve().parents[2] / ".github/workflows/preview-live-expiry.yml").read_text()
        self.assertIn("github.event.workflow_run.conclusion != 'skipped'", workflow)
        self.assertIn("github.ref_protected", workflow)

    def test_exact_reservation_and_unique_bundle_name(self):
        bundle = {"name": "preview-live-bundle-" + "a" * 40, "expired": False}
        row = {"run_id": "123", "reserved_at": 1000, "expires_at": 1900, "calls": 1}
        self.assertEqual(EXPIRY.cleanup_target(123, {"schema": 1, "reservations": [row]}, [bundle], 1400),
                         ("a" * 40, 1900))
        self.assertIsNone(EXPIRY.cleanup_target(122, {"schema": 1, "reservations": [row]}, [bundle], 1400))
        for rows, artifacts in (([row, row], [bundle]), ([row], [bundle, bundle]),
                                ([dict(row, expires_at=2000)], [bundle]), ([row], [dict(bundle, expired=True)])):
            with self.subTest(rows=rows, artifacts=artifacts), self.assertRaises(ValueError):
                EXPIRY.cleanup_target(123, {"schema": 1, "reservations": rows}, artifacts, 1400)


if __name__ == "__main__":
    unittest.main()
