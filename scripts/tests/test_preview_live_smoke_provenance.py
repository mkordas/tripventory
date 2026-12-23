"""Offline regression for the exact secretless smoke admission predicate."""
import copy
import datetime
import json
from pathlib import Path
import subprocess
import unittest


class PreviewLiveSmokeProvenanceTest(unittest.TestCase):
    def test_owner_run_binds_exact_pr_head_and_same_repository(self):
        workflow = Path(__file__).resolve().parents[2] / ".github/workflows/preview-live-secretless-smoke.yml"
        step = workflow.read_text(encoding="utf-8")
        f=step.split('--argjson pr "$PR" --arg head "$HEAD_SHA" ')[1].split("'")[1]
        h="a"*40; repo="owner/repo"; owner={"login":"owner"}
        x=dict(path=".github/workflows/preview-live.yml",event="pull_request_target",actor=owner,triggering_actor=owner,repository={"id":1,"full_name":repo},head_repository={"full_name":repo},run_attempt=1,status="completed",conclusion="success",created_at=datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),pull_requests=[{"number":42,"base":{"ref":"main","repo":{"id":1}},"head":{"sha":h,"repo":{"id":1}}}])
        def run(o): return subprocess.run(["jq","-e","--arg","head",h,"--arg","owner","owner","--arg","repo",repo,"--argjson","pr","42",f],input=json.dumps(o),text=True,capture_output=True).returncode
        self.assertEqual(run(x), 0)
        for k,v in [("sha","b"*40),("repo",{"id":2}),("sha",None),("repo",None)]:
         z=copy.deepcopy(x);z["pull_requests"][0]["head"][k]=v;self.assertNotEqual(run(z), 0)
        for k,v in [("run_attempt",2),("triggering_actor",{"login":"bot"}),("created_at","2011-01-01T00:00:00Z"),("pull_requests",[])]:
         z=copy.deepcopy(x);z[k]=v;self.assertNotEqual(run(z), 0)

    def test_publisher_extracts_raw_exact_head_from_canonical_owner_run(self):
        workflow = Path(__file__).resolve().parents[2] / ".github/workflows/preview-live-secretless-smoke.yml"
        step = workflow.read_text(encoding="utf-8").split("publisher_head=", 1)[1]
        flags, predicate = step.split("jq ", 1)[1].split("'", 2)[:2]
        head = "b" * 40
        owner = {"login": "owner"}
        repo = {"full_name": "owner/repo"}
        run = dict(path=".github/workflows/preview-runtime-image.yml", head_branch="main",
                   event="workflow_dispatch", run_attempt=1, actor=owner, triggering_actor=owner,
                   repository=repo, head_repository=repo, status="completed", conclusion="success",
                   head_sha=head)

        def extract(value):
            return subprocess.run(
                ["jq", flags.split()[0], "--arg", "owner", "owner", "--arg", "repo", "owner/repo", predicate],
                input=json.dumps(value), text=True, capture_output=True,
            )

        accepted = extract(run)
        self.assertEqual(accepted.returncode, 0)
        self.assertEqual(accepted.stdout.strip(), head)
        for key, value in (("path", ".github/workflows/other.yml"), ("head_branch", "wrong"),
                           ("actor", {"login": "other"}), ("head_sha", None)):
            with self.subTest(key=key):
                self.assertNotEqual(extract(dict(run, **{key: value})).returncode, 0)
