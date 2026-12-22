#!/usr/bin/env python3
"""Exercise the private preview controller adapter with a fake GitHub transport."""
import base64
import copy
import hashlib
import importlib.util
import json
from pathlib import Path
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "preview-live-reserve.py"
SPEC = importlib.util.spec_from_file_location("preview_live_reserve", SCRIPT)
adapter = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(adapter)
NOW = 1_800_000_000
RUN = "12345"
PARENT, TREE, CANDIDATE_TREE, CANDIDATE = [letter * 40 for letter in "abcd"]
NEW = {"run_id": RUN, "reserved_at": NOW, "expires_at": NOW + 900, "calls": 1}


class FakeGitHub:
    def __init__(self, ledger=None, fail=None, mode="100644", mismatch=False):
        self.raw = ledger if ledger is not None else '{"schema": 1,"reservations":[]}\n'
        self.fail = fail
        self.mode = mode
        self.mismatch = mismatch
        data = self.raw.encode()
        self.blob_sha = hashlib.sha1(b"blob " + str(len(data)).encode() + b"\0" + data, usedforsecurity=False).hexdigest()
        self.calls = []

    def __call__(self, method, path, body=None):
        self.calls.append((method, path, body))
        if self.fail == method or self.fail == path:
            raise adapter.Refused("ambiguous request")
        if path == f"git/ref/heads/{adapter.BRANCH}":
            return {"object": {"sha": PARENT}}
        if path == f"git/commits/{PARENT}":
            return {"tree": {"sha": TREE}}
        if path == f"git/trees/{TREE}":
            return {"sha": TREE, "truncated": False, "tree": [{"path": adapter.LEDGER, "type": "blob", "mode": self.mode, "sha": self.blob_sha}]}
        if path == f"git/blobs/{self.blob_sha}":
            ledger = self.raw + (" " if self.mismatch else "")
            return {"sha": self.blob_sha, "encoding": "base64", "size": len(ledger),
                    "content": base64.encodebytes(ledger.encode()).decode()}
        if path == "git/trees":
            return {"sha": CANDIDATE_TREE}
        if path == "git/commits":
            return {"sha": CANDIDATE}
        if path == f"git/refs/heads/{adapter.BRANCH}":
            return {"object": {"sha": CANDIDATE}}
        self.fail = path
        raise AssertionError(path)


class PreviewLiveReserveTest(unittest.TestCase):
    def calculate(self, raw, run_id):
        self.assertEqual(RUN, run_id)
        ledger = json.loads(raw)
        ledger["reservations"].append(NEW.copy())
        return json.dumps(ledger)

    def test_exact_parent_and_single_ledger_delta(self):
        repo = FakeGitHub()
        def proposal(raw, run_id):
            self.assertEqual(repo.raw, raw)
            return self.calculate(raw, run_id)
        self.assertEqual(NOW + 900, adapter.reserve(RUN, repo, proposal, lambda: NOW))
        self.assertEqual(["GET"] * 4 + ["POST", "POST", "PATCH"], [x[0] for x in repo.calls])
        tree = repo.calls[4][2]
        self.assertEqual(TREE, tree["base_tree"])
        self.assertEqual(1, len(tree["tree"]))
        self.assertEqual(adapter.LEDGER, tree["tree"][0]["path"])
        self.assertEqual({"schema": 1, "reservations": [NEW]}, json.loads(tree["tree"][0]["content"]))
        self.assertEqual([PARENT], repo.calls[5][2]["parents"])
        self.assertEqual({"sha": CANDIDATE, "force": False}, repo.calls[6][2])

    def test_missing_ledger_does_not_initialize(self):
        repo = FakeGitHub()
        repo.fail = f"git/blobs/{repo.blob_sha}"
        with self.assertRaises(adapter.Refused):
            adapter.reserve(RUN, repo, self.calculate, lambda: NOW)
        self.assertEqual(["GET"] * 4, [x[0] for x in repo.calls])

    def test_malformed_and_duplicate_ledgers_have_no_writes(self):
        for ledger in ("{", '{"schema":true,"reservations":[]}',
                       '{"schema":1,"schema":1,"reservations":[]}',
                       '{"schema":1,"reservations":[],"unknown":true}',
                       json.dumps({"schema": 1, "reservations": [NEW]})):
            with self.subTest(ledger=ledger):
                repo = FakeGitHub(ledger)
                def must_not_propose(*_):
                    self.fail("proposal reached for an invalid ledger")
                with self.assertRaises((adapter.Refused, ValueError)):
                    adapter.reserve(RUN, repo, must_not_propose, lambda: NOW)
                self.assertEqual(["GET"] * 4, [x[0] for x in repo.calls])

    def test_budget_denial_and_wrong_lifetime_have_no_writes(self):
        for expiry in (NOW, NOW + 901):
            repo = FakeGitHub()
            bad = {"schema": 1, "reservations": [{"run_id": RUN, "reserved_at": NOW, "expires_at": expiry, "calls": 1}]}
            with self.assertRaises(adapter.Refused):
                adapter.reserve(RUN, repo, lambda *_: json.dumps(bad), lambda: NOW)
            self.assertEqual(["GET"] * 4, [x[0] for x in repo.calls])

    def test_controller_protections_are_required(self):
        def policy(kind, ruleset=adapter.CONTROLLER_RULESET):
            return {"type": kind, "ruleset_id": ruleset,
                    "ruleset_source_type": "Repository", "ruleset_source": adapter.REPO}
        rules = [policy("deletion"), policy("non_fast_forward")]
        def transport(method, path):
            self.assertEqual(("GET", "rules/branches/automation%2Fpr-coordination"), (method, path))
            return rules
        adapter.require_controller_rules(transport)
        for incomplete in ([], [policy("deletion")], [policy("deletion"), policy("non_fast_forward", 1)]):
            rules = incomplete
            with self.assertRaises(adapter.Refused):
                adapter.require_controller_rules(transport)

    def test_bad_tree_mode_or_corrupted_blob_never_proposes(self):
        for repo, count in ((FakeGitHub(mode="120000"), 3), (FakeGitHub(mismatch=True), 4)):
            with self.assertRaises(adapter.Refused):
                adapter.reserve(RUN, repo, self.calculate, lambda: NOW)
            self.assertEqual(["GET"] * count, [x[0] for x in repo.calls])

    def test_exact_owner_event_and_live_pr_are_required(self):
        head = "e" * 40
        repo = {"full_name": adapter.REPO}
        event = {"action": "labeled", "sender": {"login": "mkordas"}, "repository": repo,
                 "label": {"name": "preview-live"},
                 "pull_request": {"number": 123, "state": "open", "labels": [{"name": "preview-live"}],
                                  "head": {"sha": head, "repo": repo}, "base": {"ref": "main", "repo": repo}}}
        env = {"GITHUB_REPOSITORY": adapter.REPO, "GITHUB_EVENT_NAME": "pull_request_target",
               "GITHUB_REF": "refs/heads/main", "GITHUB_REF_PROTECTED": "true", "GITHUB_RUN_ID": RUN,
               "GITHUB_ACTOR": "mkordas", "GITHUB_TRIGGERING_ACTOR": "mkordas", "GITHUB_RUN_ATTEMPT": "1",
               "GITHUB_EVENT_PATH": "fixture"}
        calls = []
        def check_live(method, path):
            calls.append((method, path))
            return event["pull_request"]
        adapter.admit(RUN, 123, head, env, check_live, lambda _: json.dumps(event))
        self.assertEqual([("GET", "pulls/123")], calls)
        for key, value in (("GITHUB_ACTOR", "other"), ("GITHUB_TRIGGERING_ACTOR", "other"),
                           ("GITHUB_REF", "refs/heads/topic"), ("GITHUB_REF_PROTECTED", "false"),
                           ("GITHUB_EVENT_NAME", "workflow_dispatch"), ("GITHUB_RUN_ATTEMPT", "2")):
            calls.clear()
            with self.subTest(key=key), self.assertRaises(adapter.Refused):
                adapter.admit(RUN, 123, head, env | {key: value}, check_live, lambda _: json.dumps(event))
            self.assertEqual([], calls)

        for change in ("fork", "label", "action", "sender"):
            fake = copy.deepcopy(event)
            if change == "fork":
                fake["pull_request"]["head"]["repo"] = {"full_name": "other/tripventory"}
            if change == "label":
                fake["label"]["name"] = "preview"
            if change == "action":
                fake["action"] = "synchronize"
            if change == "sender":
                fake["sender"]["login"] = "other"
            with self.subTest(change=change), self.assertRaises(adapter.Refused):
                adapter.admit(RUN, 123, head, env, check_live, lambda _: json.dumps(fake))
            self.assertEqual([], calls)

        for change in ({"labels": []}, {"head": {"sha": "f" * 40, "repo": repo}}, {"state": "closed"}):
            with self.subTest(change=change), self.assertRaises(adapter.Refused):
                adapter.admit(RUN, 123, head, env, lambda *_: event["pull_request"] | change,
                              lambda _: json.dumps(event))

    def test_proposal_cannot_remove_reservation_history(self):
        old = {"run_id": "67890", "reserved_at": NOW - 1000, "expires_at": NOW - 100, "calls": 1}
        repo = FakeGitHub(json.dumps({"schema": 1, "reservations": [old]}))
        with self.assertRaises(adapter.Refused):
            adapter.reserve(RUN, repo, lambda *_: json.dumps({"schema": 1, "reservations": [NEW]}), lambda: NOW)
        self.assertEqual(["GET"] * 4, [x[0] for x in repo.calls])

    def test_unconfirmed_or_expired_publication_cannot_authorize_provisioning(self):
        for mismatch in (True, False):
            repo = FakeGitHub()
            checks = iter((NOW, NOW if mismatch else NOW + 900))
            def transport(method, path, body=None):
                response = repo(method, path, body)
                if method == "PATCH" and mismatch:
                    return {"object": {"sha": "f" * 40}}
                return response
            with self.assertRaises(adapter.Refused):
                adapter.reserve(RUN, transport, self.calculate, lambda: next(checks))
            self.assertEqual(["GET"] * 4 + ["POST", "POST", "PATCH"], [x[0] for x in repo.calls])

    def test_two_call_new_reservation_is_rejected(self):
        repo = FakeGitHub()
        record = {**NEW, "calls": 2}
        proposed = {"schema": 1, "reservations": [record]}
        with self.assertRaises(adapter.Refused):
            adapter.reserve(RUN, repo, lambda *_: json.dumps(proposed), lambda: NOW)
        self.assertEqual(["GET"] * 4, [x[0] for x in repo.calls])

    def test_duplicate_keys_in_proposal_never_write(self):
        repo = FakeGitHub()
        with self.assertRaises(adapter.Refused):
            adapter.reserve(RUN, repo, lambda *_: '{"schema":1,"schema":1,"reservations":[]}', lambda: NOW)
        self.assertEqual(["GET"] * 4, [x[0] for x in repo.calls])

    def test_conflict_or_lost_reply_is_not_retried(self):
        repo = FakeGitHub(fail="PATCH")
        with self.assertRaises(adapter.Refused):
            adapter.reserve(RUN, repo, self.calculate, lambda: NOW)
        self.assertEqual(["GET"] * 4 + ["POST", "POST", "PATCH"], [x[0] for x in repo.calls])


if __name__ == "__main__":
    unittest.main()
