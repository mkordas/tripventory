#!/usr/bin/env python3
"""Exercise the private preview controller adapter with a fake GitHub transport."""
import base64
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
NEW = {"run_id": RUN, "reserved_at": NOW, "expires_at": NOW + 900, "calls": 2}


class FakeGitHub:
    def __init__(self, ledger=None, fail=None):
        self.raw = ledger if ledger is not None else '{"schema": 1,"reservations":[]}\n'
        self.fail = fail
        self.calls = []

    def __call__(self, method, path, body=None):
        self.calls.append((method, path, body))
        if self.fail == method or self.fail == path:
            raise adapter.Refused("ambiguous request")
        if path == f"git/ref/heads/{adapter.BRANCH}":
            return {"object": {"sha": PARENT}}
        if path == f"git/commits/{PARENT}":
            return {"tree": {"sha": TREE}}
        if path == f"contents/{adapter.LEDGER}?ref={PARENT}":
            return {"type": "file", "encoding": "base64", "size": len(self.raw),
                    "content": base64.encodebytes(self.raw.encode()).decode()}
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
        self.assertEqual(["GET"] * 3 + ["POST", "POST", "PATCH"], [x[0] for x in repo.calls])
        tree = repo.calls[3][2]
        self.assertEqual(TREE, tree["base_tree"])
        self.assertEqual(1, len(tree["tree"]))
        self.assertEqual(adapter.LEDGER, tree["tree"][0]["path"])
        self.assertEqual({"schema": 1, "reservations": [NEW]}, json.loads(tree["tree"][0]["content"]))
        self.assertEqual([PARENT], repo.calls[4][2]["parents"])
        self.assertEqual({"sha": CANDIDATE, "force": False}, repo.calls[5][2])

    def test_missing_ledger_does_not_initialize(self):
        repo = FakeGitHub(fail=f"contents/{adapter.LEDGER}?ref={PARENT}")
        with self.assertRaises(adapter.Refused):
            adapter.reserve(RUN, repo, self.calculate, lambda: NOW)
        self.assertEqual(["GET"] * 3, [x[0] for x in repo.calls])

    def test_malformed_and_duplicate_ledgers_have_no_writes(self):
        for ledger in ("{", '{"schema":true,"reservations":[]}',
                       json.dumps({"schema": 1, "reservations": [NEW]})):
            with self.subTest(ledger=ledger):
                repo = FakeGitHub(ledger)
                def must_not_propose(*_):
                    self.fail("proposal reached for an invalid ledger")
                with self.assertRaises((adapter.Refused, ValueError)):
                    adapter.reserve(RUN, repo, must_not_propose, lambda: NOW)
                self.assertEqual(["GET"] * 3, [x[0] for x in repo.calls])

    def test_budget_denial_and_wrong_lifetime_have_no_writes(self):
        for expiry in (NOW, NOW + 901):
            repo = FakeGitHub()
            bad = {"schema": 1, "reservations": [{"run_id": RUN, "reserved_at": NOW, "expires_at": expiry, "calls": 2}]}
            with self.assertRaises(adapter.Refused):
                adapter.reserve(RUN, repo, lambda *_: json.dumps(bad), lambda: NOW)
            self.assertEqual(["GET"] * 3, [x[0] for x in repo.calls])

    def test_proposal_cannot_remove_reservation_history(self):
        old = {"run_id": "67890", "reserved_at": NOW - 1000, "expires_at": NOW - 100, "calls": 2}
        repo = FakeGitHub(json.dumps({"schema": 1, "reservations": [old]}))
        with self.assertRaises(adapter.Refused):
            adapter.reserve(RUN, repo, lambda *_: json.dumps({"schema": 1, "reservations": [NEW]}), lambda: NOW)
        self.assertEqual(["GET"] * 3, [x[0] for x in repo.calls])

    def test_conflict_or_lost_reply_is_not_retried(self):
        repo = FakeGitHub(fail="PATCH")
        with self.assertRaises(adapter.Refused):
            adapter.reserve(RUN, repo, self.calculate, lambda: NOW)
        self.assertEqual(["GET"] * 3 + ["POST", "POST", "PATCH"], [x[0] for x in repo.calls])


if __name__ == "__main__":
    unittest.main()
