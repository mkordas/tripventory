import copy
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location(
    "admission", Path(__file__).resolve().parents[1] / "preview-live-admission.py",
)
ADMISSION = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(ADMISSION)

REPO = "mkordas/tripventory"
HEAD = "a" * 40


class LivePreviewAdmissionTest(unittest.TestCase):
    def setUp(self):
        self.env = {
            "GITHUB_EVENT_NAME": "pull_request_target", "GITHUB_REPOSITORY_OWNER": "mkordas",
            "GITHUB_REPOSITORY": REPO, "GITHUB_REF": "refs/heads/main", "GITHUB_REF_PROTECTED": "true",
            "GITHUB_ACTOR": "mkordas", "GITHUB_TRIGGERING_ACTOR": "mkordas", "GITHUB_RUN_ATTEMPT": "1",
        }
        self.event = {
            "sender": {"login": "mkordas"}, "action": "labeled", "label": {"name": "preview-live"},
            "repository": {"full_name": REPO, "default_branch": "main"},
            "pull_request": {
                "number": 802, "state": "open", "labels": [{"name": "preview-live"}],
                "head": {"sha": HEAD, "repo": {"full_name": REPO}},
                "base": {"ref": "main", "repo": {"full_name": REPO}},
            },
        }

    def test_owner_labeled_current_branch_not_main_as_source(self):
        self.assertEqual(ADMISSION.owner_event(self.env, self.event), (802, HEAD))

    def test_rejects_regular_preview_fork_replay_and_unknown_actors(self):
        for env_edit in ({"GITHUB_RUN_ATTEMPT": "2"}, {"GITHUB_REF_PROTECTED": "false"},
                         {"GITHUB_TRIGGERING_ACTOR": "reviewer"}, {"GITHUB_ACTOR": "reviewer"}):
            with self.subTest(env=env_edit), self.assertRaises(ValueError):
                ADMISSION.owner_event(dict(self.env, **env_edit), self.event)
        for group, field, value in (("label", "name", "preview"), ("sender", "login", "reviewer")):
            event = copy.deepcopy(self.event)
            event[group][field] = value
            with self.assertRaises(ValueError):
                ADMISSION.owner_event(self.env, event)
        fork = copy.deepcopy(self.event)
        fork["pull_request"]["head"]["repo"]["full_name"] = "fork/tripventory"
        with self.assertRaises(ValueError):
            ADMISSION.owner_event(self.env, fork)

    def test_rejects_head_movement_and_label_removal_after_request(self):
        pr = self.event["pull_request"]
        for modified in (dict(pr, labels=[]), dict(pr, head=dict(pr["head"], sha="b"*40))):
            with self.assertRaises(ValueError):
                ADMISSION.verify_pr(modified, 802, HEAD, REPO)

    def test_guard_blobs_must_remain_exact_and_regular(self):
        def line(*args):
            path = args[-1]
            return f"100644 blob {ADMISSION.GUARD[path]}\t{path}"
        with patch.object(ADMISSION, "git", side_effect=line):
            ADMISSION.verify_guard(HEAD)
        for replacement in ("", "b"*40, "120000"):
            with (patch.object(ADMISSION, "git", side_effect=lambda *a: line(*a).replace(
                ADMISSION.GUARD[a[-1]], replacement, 1
            )), self.assertRaises(ValueError)):
                ADMISSION.verify_guard(HEAD)


if __name__ == "__main__":
    unittest.main()
