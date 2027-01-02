"""Exercise the real controller and publisher with a fake GitHub API (no network)."""
import ast
import hashlib
import json
import os
from pathlib import Path
import subprocess
import struct
import tempfile
import unittest
import zlib

ROOT = Path(__file__).resolve().parents[2]
HEAD, BASE, REV = "a" * 40, "b" * 40, "c" * 40
BUNDLE_IDS = {"web-e2e-revision": 101, "web-e2e-backend-jar": 102, "web-e2e-wasm-dist": 103}
FAKE_GH = r'''#!/usr/bin/env python3
import base64, json, os, subprocess, sys
from pathlib import Path
args = sys.argv[1:]
state_path = Path(os.environ["FAKE_STATE"])
state = json.loads(state_path.read_text())
log = Path(os.environ["FAKE_LOG"])
with log.open("a") as out:
    out.write(json.dumps(args) + "\n")
if args[:2] == ["run", "download"]:
    names = [args[i + 1] for i, arg in enumerate(args) if arg == "--name"]
    root = Path(args[args.index("--dir") + 1])
    for name in names:
        if name == state.get("missing_bundle_artifact"):
            continue
        destination = root / name if len(names) > 1 else root
        destination.mkdir(parents=True, exist_ok=True)
        if state.get("change_attempt_on_download"):
            state["bundle_attempt"] = 3
            state_path.write_text(json.dumps(state))
        if state.get("change_artifact_on_download"):
            state["artifact_ids"] = {"web-e2e-revision": 201, "web-e2e-backend-jar": 102, "web-e2e-wasm-dist": 103}
            state_path.write_text(json.dumps(state))
        if state.get("change_producer_on_download"):
            state["producer_conclusion"] = "failure"
            state_path.write_text(json.dumps(state))
        if name == "web-e2e-revision":
            (destination / "web-e2e-revision.txt").write_text(state["bundle_revision"])
        elif name == "web-e2e-backend-jar":
            (destination / "backend-demo.jar").write_bytes(b"jar")
        elif name == "web-e2e-wasm-dist":
            (destination / "index.html").touch()
            (destination / "preview-web-mode.txt").write_text(state.get("bundle_mode", "production-v1"))
        elif name == "pr-head-plan":
            (destination / "plan.json").write_text(json.dumps(state.get("prior_plan", {"pr": 42, "head": "a" * 40, "revision": "a" * 40, "key": "a" * 16})))
        elif name.startswith("screenshot-head-v1-"):
            (destination / "revision.txt").write_text(state["bundle_revision"])
            (destination / "backend.jar").write_bytes(b"jar")
            (destination / "web").mkdir()
            (destination / "web" / "index.html").touch()
            (destination / "web" / "preview-web-mode.txt").write_text(state.get("bundle_mode", "production-v1"))
        else:
            raise SystemExit(2)
    raise SystemExit(0)
if args == ["auth", "setup-git"]:
    raise SystemExit(0)
if args[0] != "api":
    raise SystemExit(2)
endpoint = next((a for a in args if a.startswith("repos/")), "")
if endpoint.endswith("/dispatches") and "POST" in args:
    state["dispatches"] = state.get("dispatches", []) + [args]
    state_path.write_text(json.dumps(state))
elif "/actions/workflows/" in endpoint:
    print(json.dumps({"workflow_runs": [{"id": 123, "run_attempt": 2, "head_sha": state["pr"]["head"]["sha"], "event": "pull_request", "path": ".github/workflows/ci.yml", "repository": {"full_name": "owner/repo"}, "head_repository": {"full_name": "owner/repo"}, "pull_requests": [{"number": 42, "base": {"sha": state["pr"]["base"]["sha"]}}]}]}))
elif "/actions/artifacts?name=" in endpoint:
    name = endpoint.split("name=")[1].split("&")[0]
    print(json.dumps({"artifacts": [{"name": name, "expired": False, "size_in_bytes": 1, "workflow_run": {"id": 124}}]}))
elif endpoint.endswith("/cancel") and "POST" in args:
    print("{}")
elif endpoint.endswith("/actions/runs/123/attempts/2/jobs?per_page=100"):
    job = {"id": 456, "name": "Build web E2E bundle", "run_id": 123, "run_attempt": 2,
           "status": state.get("producer_status", "completed"), "conclusion": state.get("producer_conclusion", "success"),
           "started_at": "2026-12-25T05:01:00Z", "completed_at": "2026-12-25T05:09:00Z"}
    print(json.dumps({"total_count": 0 if state.get("missing_producer") else 1, "jobs": [] if state.get("missing_producer") else [job]}))
elif endpoint.endswith("/actions/runs/123"):
    print(json.dumps({"id": 123, "run_attempt": state.get("bundle_attempt", 2), "head_sha": state["pr"]["head"]["sha"], "event": "pull_request", "path": ".github/workflows/ci.yml", "repository": {"full_name": "owner/repo"}, "head_repository": {"full_name": "owner/repo"}, "pull_requests": [{"number": 42}]}))
elif "/actions/runs/" in endpoint and "/artifacts" not in endpoint:
    print(json.dumps({"id": int(endpoint.rsplit("/", 1)[-1]), "repository": {"full_name": state.get("prior_run_repo", "owner/repo")}, "path": state.get("prior_run_path", ".github/workflows/pr-screenshots.yml"), "event": state.get("prior_run_event", "pull_request_target"), "status": state.get("prior_run_status", "completed")}))
elif "/actions/runs/" in endpoint and "/artifacts" in endpoint:
    ids = state.get("artifact_ids", {"web-e2e-revision": 101, "web-e2e-backend-jar": 102, "web-e2e-wasm-dist": 103})
    print(json.dumps({"total_count": len(state.get("ready_artifacts", [])), "artifacts": [{"name": n, "id": ids[n], "expired": False, "size_in_bytes": 1,
                                    "created_at": state.get("artifact_created", "2026-12-25T05:08:00Z")}
                                   for n in state.get("ready_artifacts", [])]}))
elif "/contents/.github/workflows/pr-screenshots.yml?ref=" in endpoint:
    source = state.get("retry_workflow", "on:\n  workflow_dispatch:\n    inputs:\n      previous_base:\n").encode()
    print(json.dumps({"encoding": "base64", "type": "file", "size": len(source), "content": base64.b64encode(source).decode()}))
elif "/contents/scripts/pr-screenshots.py?ref=" in endpoint:
    source = Path(os.environ["FAKE_REGISTRY"]).read_bytes()
    if state.get("registry_source"):
        source = state["registry_source"].encode()
    print(json.dumps({"encoding": "base64", "type": "file", "size": len(source), "content": base64.b64encode(source).decode()}))
elif "/contents/PR-" in endpoint:
    path, ref = endpoint.split("/contents/", 1)[1].split("?ref=", 1)
    sys.stdout.buffer.write(subprocess.check_output(
        ["git", "--git-dir", os.environ["FAKE_EVIDENCE_REMOTE"], "show", ref + ":" + path]))
elif "/contents/scripts/screenshot-views" in endpoint:
    directory = Path(os.environ["FAKE_REGISTRY"]).parent / "screenshot-views"
    manifests = {} if state.get("fixture_only") else {
        file.name: file.read_bytes() for file in directory.glob("*.json")
    }
    manifests.update({name: source.encode() for name, source in state.get("manifests", {}).items()})
    name = endpoint.split("?")[0].rsplit("/", 1)[-1]
    if name == "screenshot-views":
        print(json.dumps([{"name": name, "type": "file", "size": len(raw)} for name, raw in manifests.items()]))
    else:
        raw = manifests[name]
        print(json.dumps({"encoding": "base64", "type": "file", "size": len(raw), "content": base64.b64encode(raw).decode()}))
elif "/git/ref/heads/" in endpoint:
    ref = endpoint.rsplit("/", 1)[-1]
    pr = state["pr"]
    sha = state.get("actual_base", pr["base"]["sha"]) if ref == "main" else state.get("actual_head", pr["head"]["sha"])
    print(json.dumps({"ref": "refs/heads/" + ref, "object": {"type": "commit", "sha": sha}}))
elif "/git/commits/" in endpoint:
    rev = endpoint.rsplit("/", 1)[-1]
    pr = state["pr"]
    if state.get("race_base"):
        # Main moves, but the cached PR response keeps the original base SHA.
        state["actual_base"] = state.pop("race_base")
        state_path.write_text(json.dumps(state))
    print(json.dumps({"sha": rev, "parents": [{"sha": state.get("actual_base", pr["base"]["sha"])}, {"sha": pr["head"]["sha"]}]}))
elif "/collaborators/" in endpoint:
    print(state["permission"])
elif "/compare/" in endpoint:
    print(json.dumps({"files": state.get("files", [])}))
elif "/pulls/" in endpoint and endpoint.endswith("/files?per_page=100"):
    print(json.dumps([state.get("files", [])]))
elif "/pulls/" in endpoint:
    if "PATCH" in args:
        state["pr"]["body"] = next(a[5:] for a in args if a.startswith("body="))
        state_path.write_text(json.dumps(state))
        print("{}")
    elif "--jq" in args:
        print(state["pr"]["body"])
    else:
        print(json.dumps(state["pr"]))
elif "/issues/comments/" in endpoint and "PATCH" not in args:
    comment_id = int(endpoint.rsplit("/", 1)[-1])
    comment = next(c for c in state["comments"] if c["id"] == comment_id)
    print(json.dumps(dict(comment, issue_url="https://api.github.com/repos/owner/repo/issues/42")))
elif "/issues/" in endpoint and "/comments" in endpoint:
    if "POST" in args or "PATCH" in args:
        body = next(a[5:] for a in args if a.startswith("body="))
        if "POST" in args:
            state["comments"].append({"id": max([41] + [comment["id"] for comment in state["comments"]]) + 1,
                                      "user": {"login": "github-actions[bot]"}, "body": body})
        else:
            comment_id = int(endpoint.rsplit("/", 1)[-1])
            next(comment for comment in state["comments"] if comment["id"] == comment_id)["body"] = body
        state_path.write_text(json.dumps(state))
        print("{}")
    else:
        print(json.dumps([state["comments"]] if "--slurp" in args else state["comments"]))
else:
    raise SystemExit("unexpected API: " + endpoint)
'''


class ScreenshotWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        gh = self.root / "gh"
        gh.write_text(FAKE_GH)
        gh.chmod(0o755)
        self.state = self.root / "state.json"
        self.event = self.root / "event.json"
        self.log = self.root / "log"
        self.outputs = self.root / "outputs"
        self.data = {"permission": "write", "comments": [],
                     "pr": {"state": "open", "head": {"sha": HEAD, "ref": "feature", "repo": {"full_name": "owner/repo"}},
                            "base": {"sha": BASE, "ref": "main"}, "merge_commit_sha": REV, "mergeable": True,
                            "changed_files": 0, "body": "## What you can try\nScreenshots: none"}}
        self.env = dict(os.environ, PATH=str(self.root) + os.pathsep + os.environ["PATH"],
                        FAKE_STATE=str(self.state), FAKE_LOG=str(self.log),
                        FAKE_REGISTRY=str(ROOT / "scripts/pr-screenshots.py"),
                        GITHUB_REPOSITORY="owner/repo", REPO="owner/repo", PR="42", DEFAULT_BRANCH="main",
                        GITHUB_EVENT_PATH=str(self.event), GITHUB_OUTPUT=str(self.outputs),
                        GITHUB_RUN_ID="1", GITHUB_EVENT_NAME="issue_comment",
                        RUNNER_TEMP=str(self.root), GITHUB_ENV=str(self.root / "env"),
                        HEAD_SHA=HEAD, REVISION=REV)

    def run_script(self, script, *args):
        return subprocess.run(["bash", str(ROOT / "scripts" / script), *args],
                              cwd=ROOT, env=self.env, text=True, capture_output=True)

    def prepare(self, event):
        self.state.write_text(json.dumps(self.data))
        self.event.write_text(json.dumps(event))

    def test_unrelated_or_unauthorized_comments_never_request_or_write(self):
        for command, permission in [("Looks good", "write"), ("/screenshots", "read")]:
            with self.subTest(command=command):
                self.data["permission"] = permission
                self.prepare({"action": "created", "comment": {"user": {"login": "owner"}, "body": command}})
                result = self.run_script("request-pr-screenshots.sh")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertFalse(self.outputs.exists())
                self.assertNotIn('"PATCH"', self.log.read_text())
                self.assertNotIn('"POST"', self.log.read_text())

    def command(self, value="/screenshots"):
        self.prepare({"action": "created", "comment": {"user": {"login": "owner"}, "body": value}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        return self.root / "pr-head-plan"

    def test_command_works_with_conflicts_and_branch_only_registry(self):
        self.data["pr"].update(mergeable=False, merge_commit_sha=None)
        self.data["registry_source"] = 'VIEWS = {"new-group": [("new-phone", "mobile")]}\nraise RuntimeError("must not execute")\n'
        directory = self.command("/screenshots new-group mobile")
        plan = json.loads((directory / "plan.json").read_text())
        self.assertEqual(plan["viewports"], {"new-phone": "mobile"})
        self.assertEqual(plan["revision"], HEAD)
        self.assertIn("head=" + HEAD, self.outputs.read_text())
        self.assertIn("capture=true", self.outputs.read_text())
        self.assertNotIn("/git/commits/", self.log.read_text())
        self.assertNotIn("/git/ref/heads/main", self.log.read_text())

    def test_guarded_command_rejects_moved_head_before_any_write(self):
        self.data["registry_source"] = 'VIEWS = {"new-group": [("new-phone", "mobile")]}'
        self.command("/screenshots --head " + "f" * 40 + " new-phone")
        self.assertFalse(self.outputs.exists())
        self.assertNotIn('"PATCH"', self.log.read_text())
        self.assertNotIn('"POST"', self.log.read_text())
        directory = self.command("/screenshots --head " + HEAD + " new-phone")
        self.assertEqual({"new-phone": "mobile"},
                         json.loads((directory / "plan.json").read_text())["viewports"])

    def test_auto_opened_selects_new_manifest_on_head(self):
        # Synthetic tested revisions do not inherit the growing live registry.
        self.data["fixture_only"] = True
        self.data["manifests"] = {"new-screen.json": '{"checkpoints":[["new-phone","mobile"]],"paths":["composeApp/src/**/NewScreen.kt"]}'}
        self.data["files"] = [{"filename": "composeApp/src/commonMain/kotlin/io/tripventory/NewScreen.kt"}]
        self.data["pr"].update(changed_files=1, body="Screenshots: auto", mergeable=False)
        self.env["GITHUB_EVENT_NAME"] = "pull_request_target"
        self.prepare({"action": "opened", "pull_request": {"head": {"sha": HEAD}}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        plan = json.loads((self.root / "pr-head-plan/plan.json").read_text())
        self.assertIn("new-phone", plan["views"])

    def test_out_of_order_event_reconciles_only_live_head(self):
        # Synthetic tested revisions do not inherit the growing live registry.
        self.data["fixture_only"] = True
        self.data["pr"].update(changed_files=1, body="Screenshots: auto", mergeable=False)
        self.data["files"] = [{"filename": "composeApp/src/commonMain/kotlin/io/tripventory/NewScreen.kt"}]
        self.data["manifests"] = {"new-screen.json": '{"checkpoints":[["new-phone","mobile"]],"paths":["composeApp/src/**/NewScreen.kt"]}'}
        self.env["GITHUB_EVENT_NAME"] = "pull_request_target"
        self.prepare({"action": "synchronize", "pull_request": {"head": {"sha": "d" * 40}}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        plan = json.loads((self.root / "pr-head-plan/plan.json").read_text())
        self.assertEqual(plan["head"], HEAD)
        self.assertIn("new-phone", plan["views"])

    def test_body_edit_can_replace_pending_synchronize_without_losing_capture(self):
        # Synthetic tested revisions do not inherit the growing live registry.
        self.data["fixture_only"] = True
        self.data["pr"].update(changed_files=1, body="Screenshots: auto", mergeable=False)
        self.data["files"] = [{"filename": "composeApp/src/commonMain/kotlin/io/tripventory/NewScreen.kt"}]
        self.data["manifests"] = {"new-screen.json": '{"checkpoints":[["new-phone","mobile"]],"paths":["composeApp/src/**/NewScreen.kt"]}'}
        self.env["GITHUB_EVENT_NAME"] = "pull_request_target"
        self.prepare({"action": "edited", "changes": {"body": {"from": "Screenshots: auto"}}, "pull_request": {"head": {"sha": HEAD}}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("new-phone", json.loads((self.root / "pr-head-plan/plan.json").read_text())["views"])
        self.outputs.unlink(missing_ok=True)
        self.prepare({"action": "edited", "changes": {"title": {"from": "old"}}, "pull_request": {"head": {"sha": HEAD}}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(self.outputs.exists())

    def test_auto_opened_rejects_an_actual_oversized_manifest_directory(self):
        self.data["fixture_only"] = True
        declarations = ast.parse((ROOT / "scripts/pr-screenshots.py").read_text())
        maximum = next(ast.literal_eval(node.value) for node in declarations.body if isinstance(node, ast.Assign)
                       and any(isinstance(target, ast.Name) and target.id == "MAX_GROUPS" for target in node.targets))
        self.data["manifests"] = {
            f"fixture-{i}.json": json.dumps({"checkpoints": [[f"fixture-{i}-phone", "mobile"]], "paths": []})
            for i in range(maximum + 1)
        }
        self.data["pr"].update(changed_files=1, body="Screenshots: auto", mergeable=False)
        self.data["files"] = [{"filename": "composeApp/src/commonMain/kotlin/io/tripventory/NewScreen.kt"}]
        self.env["GITHUB_EVENT_NAME"] = "pull_request_target"
        self.prepare({"action": "opened", "pull_request": {"head": {"sha": HEAD}}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Invalid tested manifest directory", result.stderr)
        self.assertFalse(self.outputs.exists())
        self.assertNotIn('"PATCH"', self.log.read_text())
        self.assertNotIn('"POST"', self.log.read_text())

    def test_automatic_duplicate_preserves_active_reservation_and_allows_failed_retry(self):
        self.data["comments"] = [{"id": 42, "user": {"login": "github-actions[bot]"}, "body": "<!-- pr-evidence -->\nold"}]
        self.command()
        self.data = json.loads(self.state.read_text())
        original = self.data["comments"][0]["body"]
        self.env.update(GITHUB_EVENT_NAME="pull_request_target", GITHUB_RUN_ID="2")
        event = {"action": "synchronize", "pull_request": {"head": {"sha": HEAD}}}
        for status, should_refresh in [("in_progress", False), ("queued", False), ("completed", True)]:
            with self.subTest(status=status):
                self.data["prior_run_status"] = status
                self.prepare(event)
                self.outputs.unlink(missing_ok=True)
                result = self.run_script("request-pr-screenshots.sh")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual("refresh=true" in self.outputs.read_text(), should_refresh)
                comment = json.loads(self.state.read_text())["comments"][0]["body"]
                if not should_refresh:
                    self.assertEqual(comment, original)
                else:
                    self.assertIn("pr-screenshot-run: 2", comment)

    def test_cancel_only_prior_active_automatic_screenshot_run_for_same_pr(self):
        # Simulate a host without GNU timeout even on Linux.
        timeout = self.root / "timeout"
        timeout.write_text("#!/bin/sh\nexit 127\n")
        timeout.chmod(0o755)
        self.env.update(GITHUB_RUN_ID="2", OLD_RUN="1")
        for status, path, repo, event, prior_pr, missing, expected in [
            ("queued", ".github/workflows/pr-screenshots.yml", "owner/repo", "pull_request_target", 42, False, True),
            ("completed", ".github/workflows/pr-screenshots.yml", "owner/repo", "pull_request_target", 42, False, False),
            ("in_progress", ".github/workflows/ci.yml", "owner/repo", "pull_request_target", 42, False, False),
            ("in_progress", ".github/workflows/pr-screenshots.yml", "other/repo", "pull_request_target", 42, False, False),
            ("in_progress", ".github/workflows/pr-screenshots.yml", "owner/repo", "pull_request_target", 43, False, False),
            ("in_progress", ".github/workflows/pr-screenshots.yml", "owner/repo", "issue_comment", 42, False, False),
            ("in_progress", ".github/workflows/pr-screenshots.yml", "owner/repo", "workflow_dispatch", 42, False, False),
            ("in_progress", ".github/workflows/pr-screenshots.yml", "owner/repo", "pull_request_target", 42, True, False),
        ]:
            with self.subTest(status=status, path=path, repo=repo, event=event, prior_pr=prior_pr, missing=missing):
                self.data.update(prior_run_status=status, prior_run_path=path, prior_run_repo=repo,
                                 prior_run_event=event, prior_plan={"pr": prior_pr, "head": HEAD, "revision": HEAD, "key": "a" * 16},
                                 missing_bundle_artifact="pr-head-plan" if missing else "")
                self.prepare({})
                self.log.write_text("")
                result = self.run_script("cancel-superseded-screenshot.sh")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual("/cancel" in self.log.read_text(), expected)
        self.env["OLD_RUN"] = "2"
        self.log.write_text("")
        result = self.run_script("cancel-superseded-screenshot.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.log.read_text(), "")

    def test_automatic_duplicate_preserves_published_but_explicit_refresh_overrides(self):
        self.data["comments"] = [{"id": 42, "user": {"login": "github-actions[bot]"}, "body": "<!-- pr-evidence -->\nold"}]
        self.command()
        self.data = json.loads(self.state.read_text())
        published = self.data["comments"][0]["body"].replace("**Status: Pending**", "**Status: Published**")
        self.data["comments"][0]["body"] = published
        self.env.update(GITHUB_EVENT_NAME="pull_request_target", GITHUB_RUN_ID="2")
        self.prepare({"action": "reopened", "pull_request": {"head": {"sha": HEAD}}})
        self.outputs.unlink(missing_ok=True)
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("refresh=true", self.outputs.read_text())
        self.assertEqual(json.loads(self.state.read_text())["comments"][0]["body"], published)
        self.env["GITHUB_EVENT_NAME"] = "issue_comment"
        self.outputs.unlink(missing_ok=True)
        self.command()
        self.assertIn("refresh=true", self.outputs.read_text())

    def test_publisher_accepts_base_advance_but_rejects_stale_head_selector_and_tampering(self):
        self.data["comments"] = [{"id": 42, "user": {"login": "github-actions[bot]"}, "body": "<!-- pr-evidence -->\nold"}]
        directory = self.command("/screenshots none")
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "true"
        state = json.loads(self.state.read_text())
        state["actual_base"] = "d" * 40
        state["pr"].update(mergeable=False, merge_commit_sha=None, changed_files=99)
        self.state.write_text(json.dumps(state))
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        body = json.loads(self.state.read_text())["comments"][0]["body"]
        self.assertIn("Tested branch HEAD: " + HEAD, body)
        prefix = "<!-- pr-screenshot-manifest: "
        index = json.loads(next(line[len(prefix):-4] for line in body.splitlines() if line.startswith(prefix)))
        self.assertEqual(index, {"schema": 1, "pr": 42, "head": HEAD, "spec": "none",
                                 "key": json.loads((directory / "plan.json").read_text())["key"],
                                 "selection": index["selection"], "source": "head", "revision": HEAD,
                                 "commit": None, "unmapped": 0, "views": []})
        self.assertNotIn("/dispatches", self.log.read_text())
        for field, value in [("body", "Screenshots: flights"), ("state", "closed")]:
            changed = json.loads(json.dumps(state))
            changed["pr"][field] = value
            self.state.write_text(json.dumps(changed))
            self.log.write_text("")
            result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("Obsolete", result.stdout)
            self.assertNotIn('"PATCH"', self.log.read_text())
        changed = json.loads(json.dumps(state))
        changed["actual_head"] = "e" * 40
        self.state.write_text(json.dumps(changed))
        self.log.write_text("")
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("Obsolete", result.stdout)
        self.assertNotIn('"PATCH"', self.log.read_text())
        self.state.write_text(json.dumps(state))
        self.log.write_text("")
        with (directory / "plan.json").open("a") as out:
            out.write(" ")
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("trusted request digest", result.stderr)
        self.assertNotIn('"PATCH"', self.log.read_text())


    def publish_selection(self, groups, count, explicit=False):
        # Actual trusted publisher, real Git objects and PNGs; fake API only.
        remote = self.root / "evidence.git"
        subprocess.run(["git", "init", "--bare", "-q", str(remote)], check=True)
        self.env.update(FAKE_EVIDENCE_REMOTE=str(remote),
                        GIT_CONFIG_COUNT="1",
                        GIT_CONFIG_KEY_0=f"url.{remote.as_uri()}.insteadOf",
                        GIT_CONFIG_VALUE_0="https://github.com/owner/repo.git",
                        GIT_ALLOW_PROTOCOL="file", XDG_CACHE_HOME=str(self.root / "cache"))
        self.data["pr"].update(mergeable=False, merge_commit_sha=None)
        # This fake revision contains only the gallery under test. Adding it to
        # the live catalogue would exhaust MAX_GROUPS as real views are added.
        self.data["fixture_only"] = True
        self.data["manifests"] = {f"overflow-{group}.json": json.dumps({
            "checkpoints": [[f"overflow-{group}-phone-{i}", "mobile"] for i in range(count)],
            "paths": ["composeApp/src/**/OverflowScreen.kt"],
        }) for group in range(groups)}
        self.data["files"] = [{"filename": "composeApp/src/commonMain/kotlin/io/tripventory/OverflowScreen.kt"}]
        self.data["pr"].update(changed_files=1, body="Screenshots: auto")
        expected = [f"overflow-{group}-phone-{i}" for group in range(groups) for i in range(count)]
        spec = ", ".join(expected) if explicit else "auto"
        directory = self.command("/screenshots " + spec)
        plan = json.loads((directory / "plan.json").read_text())
        self.assertEqual(plan["views"], expected)
        self.assertEqual(plan["unmapped"], [])
        for index, view in enumerate(plan["views"]):
            (directory / (view + ".png")).write_bytes(self.fixture_png(390, 844, index))
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "true"
        published = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(published.returncode, 0, published.stderr)
        comment = json.loads(self.state.read_text())["comments"][0]
        self.assertNotIn("Visual coverage incomplete", comment["body"])
        prefix = "<!-- pr-screenshot-manifest: "
        index = json.loads(next(line[len(prefix):-4] for line in comment["body"].splitlines() if line.startswith(prefix)))
        self.assertEqual([v["id"] for v in index["views"]], expected)
        if explicit:
            self.assertEqual(index["spec_sha256"], hashlib.sha256(spec.encode()).hexdigest())
            self.assertNotIn("spec", index)
        return comment["body"], index

    def test_automatic_selection_publishes_all_thirteen_views(self):
        body, index = self.publish_selection(groups=1, count=13)
        for view in index["views"]:
            self.assertIn(f"![{view['id']}]", body)

    def test_large_gallery_links_to_all_originals_at_the_evidence_commit(self):
        body, index = self.publish_selection(groups=7, count=30, explicit=True)
        self.assertLess(len(body), 65536)
        self.assertNotIn("![", body)
        self.assertIn(f"[View all 210 screenshots](https://github.com/owner/repo/tree/{index['commit']}/"
                      f"PR-42/{HEAD}/{index['key']})", body)

    @staticmethod
    def fixture_png(width, height, index):
        def chunk(name, data):
            return struct.pack(">I", len(data)) + name + data + struct.pack(">I", zlib.crc32(name + data))
        raw = (b"\x00" + bytes([index % 256, 20, 40]) * width) * height
        return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
                + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))

    def test_published_png_manifest_locator_and_consumer_round_trip(self):
        # Actual trusted publisher, real Git objects and PNGs; fake API only.
        remote = self.root / "evidence.git"
        subprocess.run(["git", "init", "--bare", "-q", str(remote)], check=True)
        self.env.update(FAKE_EVIDENCE_REMOTE=str(remote),
                        GIT_CONFIG_COUNT="1",
                        GIT_CONFIG_KEY_0=f"url.{remote.as_uri()}.insteadOf",
                        GIT_CONFIG_VALUE_0="https://github.com/owner/repo.git",
                        GIT_ALLOW_PROTOCOL="file", XDG_CACHE_HOME=str(self.root / "cache"))
        self.data["pr"].update(mergeable=False, merge_commit_sha=None)
        directory = self.command("/screenshots flights mobile")
        plan = json.loads((directory / "plan.json").read_text())
        self.assertTrue(plan["views"])
        pngs = {}
        for index, view in enumerate(plan["views"]):
            width, height = {"mobile": (390, 844), "desktop": (1440, 1000), "mobile-3x": (1170, 2532)}[plan["viewports"][view]]
            png = self.fixture_png(width, height, index)
            (directory / (view + ".png")).write_bytes(png)
            pngs[view] = png
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "true"
        published = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(published.returncode, 0, published.stderr)
        state = json.loads(self.state.read_text())
        comment = state["comments"][0]
        self.assertIn("**Status: Published**", comment["body"])
        locator = json.loads(subprocess.check_output(
            ["git", "--git-dir", str(remote), "show", "pr-evidence:PR-42/review.json"]))
        self.assertEqual(locator, {"schema": 1, "pr": 42, "comment_id": comment["id"]})

        def access(*args):
            return self.run_script("screenshots.sh", "42", "--repo", "owner/repo",
                                   "--comment-id", str(locator["comment_id"]), *args)
        metadata = access("--json")
        self.assertEqual(metadata.returncode, 0, metadata.stderr + metadata.stdout)
        manifest = json.loads(metadata.stdout)
        self.assertEqual(manifest["status"], "ready")
        self.assertEqual(manifest["metrics"]["metadata_requests"], 2)
        self.assertEqual(manifest["metrics"]["image_requests"], 0)
        self.assertEqual(manifest["revision"], HEAD)
        self.assertEqual({v["id"]: v["sha256"] for v in manifest["views"]},
                         {view: hashlib.sha256(data).hexdigest() for view, data in pngs.items()})
        first = access()
        self.assertEqual(first.returncode, 0, first.stderr + first.stdout)
        self.assertIn("PUBLICATION=ready ACCESS=ok", first.stdout)
        self.assertIn("FRESHNESS=current", first.stdout)
        self.assertIn("metadata_requests=4", first.stdout)
        self.assertIn(f"image_requests={len(pngs)}", first.stdout)
        for view, data in pngs.items():
            cache_path = self.root / "cache/tripventory/screenshots" / hashlib.sha256(data).hexdigest() / "image.png"
            self.assertEqual(cache_path.read_bytes(), data)
            self.assertIn(f"{view}\t{cache_path}", first.stdout)
        second = access()
        self.assertEqual(second.returncode, 0, second.stderr + second.stdout)
        self.assertIn(f"cache_hits={len(pngs)}", second.stdout)
        self.assertIn("metadata_requests=2 image_requests=0 download_bytes=0", second.stdout)
        self.data = state
        self.env["GITHUB_RUN_ID"] = "2"
        self.command()
        pending = access()
        self.assertEqual(pending.returncode, 2, pending.stdout)
        self.assertIn("PUBLICATION=pending ACCESS=none", pending.stdout)
        previous = access("--previous")
        self.assertEqual(previous.returncode, 2, previous.stdout)
        self.assertIn("PREVIOUS=triage-only", previous.stdout)
        self.assertIn(f"cache_hits={len(pngs)}", previous.stdout)
        self.assertIn("image_requests=0", previous.stdout)

    def test_newer_request_for_same_head_and_selector_supersedes_old_run(self):
        self.data["comments"] = [{"id": 42, "user": {"login": "github-actions[bot]"}, "body": "<!-- pr-evidence -->\nold"}]
        directory = self.command("/screenshots none")
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "true"
        state = json.loads(self.state.read_text())
        state["comments"][0]["body"] = state["comments"][0]["body"].replace("pr-screenshot-run: 1", "pr-screenshot-run: 2")
        self.state.write_text(json.dumps(state))
        self.log.write_text("")
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("newer request superseded", result.stdout)
        self.assertNotIn('"PATCH"', self.log.read_text())

    def test_terminal_failure_reports_without_partial_evidence(self):
        directory = self.command("/screenshots flights mobile")
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "false"
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        body = json.loads(self.state.read_text())["comments"][0]["body"]
        self.assertIn("Status: Failed", body)
        self.assertNotIn("Status: Pending", body)
        self.assertNotIn("![", body)
        self.assertIn("not visual approval", body)
        self.assertIn("count=", self.outputs.read_text())

    def test_failed_same_selection_body_edit_does_not_repeat_render(self):
        directory = self.command("/screenshots flights mobile")
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "false"
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        original = json.loads(self.state.read_text())
        failed = original["comments"][0]["body"]
        self.assertIn("**Status: Failed**", failed)
        old_body = original["pr"]["body"]

        for kind, expected in (
            ("same_body_edit", False), ("changed_selector", True), ("changed_head", True),
            ("synchronize", True), ("reopened", True), ("opened", True),
            ("workflow_dispatch", True), ("issue_comment", True),
            ("pending_active", False), ("pending_completed", True), ("unknown", True),
        ):
            with self.subTest(kind=kind):
                self.data = json.loads(json.dumps(original))
                self.env.update(GITHUB_EVENT_NAME="pull_request_target", GITHUB_RUN_ID="2")
                self.data["pr"]["body"] = old_body + "\nUnrelated note"
                event = {"action": "edited", "changes": {"body": {"from": old_body}},
                         "pull_request": {"head": {"sha": HEAD}}}
                if kind == "changed_selector":
                    self.data["pr"]["body"] = "## What you can try\nScreenshots: flights"
                elif kind == "changed_head":
                    self.data["pr"]["head"]["sha"] = "d" * 40
                elif kind in ("synchronize", "reopened", "opened"):
                    event["action"] = kind
                    event.pop("changes")
                elif kind == "workflow_dispatch":
                    self.env["GITHUB_EVENT_NAME"] = "workflow_dispatch"
                    event = {}
                elif kind == "issue_comment":
                    self.env["GITHUB_EVENT_NAME"] = "issue_comment"
                    event = {"action": "created", "comment": {"user": {"login": "owner"}, "body": "/screenshots"}}
                elif kind.startswith("pending"):
                    self.data["comments"][0]["body"] = failed.replace("**Status: Failed**", "**Status: Pending**")
                    self.data["prior_run_status"] = "in_progress" if kind == "pending_active" else "completed"
                elif kind == "unknown":
                    self.data["comments"][0]["body"] = failed.replace("**Status: Failed**", "**Status: Unknown**")
                prior_comment = self.data["comments"][0]["body"]
                self.prepare(event)
                self.outputs.unlink(missing_ok=True)
                self.log.write_text("")
                result = self.run_script("request-pr-screenshots.sh")
                self.assertEqual(result.returncode, 0, result.stderr)
                outputs = self.outputs.read_text() if self.outputs.exists() else ""
                self.assertEqual("refresh=true" in outputs, expected)
                if not expected:
                    self.assertNotIn("capture=true", outputs)
                    self.assertNotIn("superseded_run=", outputs)
                    self.assertNotIn('"PATCH"', self.log.read_text())
                    self.assertNotIn('"POST"', self.log.read_text())
                    self.assertEqual(json.loads(self.state.read_text())["comments"][0]["body"], prior_comment)

    def test_terminal_failure_preserves_same_plan_images_and_newer_reservation(self):
        directory = self.command("/screenshots flights mobile")
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        key = json.loads((directory / "plan.json").read_text())["key"]
        state = json.loads(self.state.read_text())
        published = (f"<!-- pr-evidence -->\n### UI evidence · PR #42 · {HEAD}\n"
                     f"Tested branch HEAD: {HEAD}\nSelection: {key}\n"
                     f"<!-- pr-screenshot-target: {key} -->\n<!-- pr-screenshot-run: 1 -->\n"
                     "**Status: Published**\n![flight-list-phone](https://example.invalid/old.png)")
        state["comments"][0]["body"] = published
        self.data = state
        self.env["GITHUB_RUN_ID"] = "2"
        directory = self.command()
        body = json.loads(self.state.read_text())["comments"][0]["body"]
        self.assertIn("Status: Pending", body)
        self.assertIn("old.png", body)
        self.assertIn("Previous evidence: Published", body)
        self.assertNotIn("Status: Published", body)
        self.assertIn("pr-screenshot-run: 2", body)
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "false"
        self.env["GITHUB_RUN_ID"] = "1"
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads(self.state.read_text())["comments"][0]["body"], body)
        self.env["GITHUB_RUN_ID"] = "2"
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        failed = json.loads(self.state.read_text())["comments"][0]["body"]
        self.assertIn("Status: Failed", failed)
        self.assertIn("old.png", failed)
        self.assertNotIn("Status: Pending", failed)
        # A different selector must not carry the old images into a new plan.
        self.data = json.loads(self.state.read_text())
        self.env["GITHUB_RUN_ID"] = "3"
        self.command("/screenshots flights")
        self.assertNotIn("old.png", json.loads(self.state.read_text())["comments"][0]["body"])

    def test_refresh_preserves_images_when_merge_bundle_becomes_ready(self):
        directory = self.command("/screenshots flights mobile")
        plan = json.loads((directory / "plan.json").read_text())
        state = json.loads(self.state.read_text())
        pending = state["comments"][0]["body"]
        published = pending.split("\n<!-- pr-screenshot-refresh -->")[0]
        published += f"\nTested branch HEAD: {HEAD}\n**Status: Published**\n![flight-list-phone](https://example.invalid/old.png)"
        state["comments"][0]["body"] = published
        state["ready_artifacts"] = ["web-e2e-revision", "web-e2e-backend-jar", "web-e2e-wasm-dist"]
        self.data = state
        self.env["GITHUB_RUN_ID"] = "2"
        directory = self.command()
        next_plan = json.loads((directory / "plan.json").read_text())
        self.assertNotEqual(plan["key"], next_plan["key"])
        self.assertIn("merge", next_plan)
        body = json.loads(self.state.read_text())["comments"][0]["body"]
        self.assertIn("old.png", body)
        self.assertIn("Tested branch HEAD: " + HEAD, body)
        self.assertIn("pr-screenshot-target: " + next_plan["key"], body)
        self.assertNotIn("pr-screenshot-target: " + plan["key"], body)
        self.assertIn("Previous evidence: Published", body)
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "false"
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        failed = json.loads(self.state.read_text())["comments"][0]["body"]
        self.assertIn("Status: Failed", failed)
        self.assertIn("old.png", failed)
        self.assertNotIn("Status: Published", failed)

    def test_terminal_failure_ignores_changed_selector_and_completed_comment(self):
        directory = self.command("/screenshots flights mobile")
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        state = json.loads(self.state.read_text())
        pending = state["comments"][0]["body"]
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "false"
        state["pr"]["body"] = "Screenshots: none"
        self.state.write_text(json.dumps(state))
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads(self.state.read_text())["comments"][0]["body"], pending)
        state["pr"]["body"] = "Screenshots: flights mobile"
        completed = pending.split("\n<!-- pr-screenshot-refresh -->")[0] + "\n**Status: Published**"
        state["comments"][0]["body"] = completed
        self.state.write_text(json.dumps(state))
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads(self.state.read_text())["comments"][0]["body"], completed)

    def test_ready_merge_candidate_and_branch_fallback_remain_bound_to_same_plan(self):
        self.data["ready_artifacts"] = ["web-e2e-revision", "web-e2e-backend-jar", "web-e2e-wasm-dist"]
        directory = self.command("/screenshots flights mobile")
        plan = json.loads((directory / "plan.json").read_text())
        self.assertEqual(plan["revision"], HEAD)
        self.assertEqual(plan["merge"], {"revision": REV, "base": BASE, "run": 123, "attempt": 2, "job": 456, "artifacts": BUNDLE_IDS})
        self.assertIn("merge_revision=" + REV, self.outputs.read_text())
        self.assertIn("bundle_run=123", self.outputs.read_text())
        state = json.loads(self.state.read_text())
        state["actual_base"] = "d" * 40
        state["pr"].update(mergeable=False, merge_commit_sha=None)
        self.state.write_text(json.dumps(state))
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        # Metadata validation of either authorized source is independent of main.
        for mode in ("head", "merge"):
            result = subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "head-check",
                                     "--metadata-only", "--repo", "owner/repo", "--pr", "42",
                                     "--head", HEAD, "--digest", digest, "--source", mode, "--dir", str(directory)],
                                    cwd=ROOT, env=self.env, text=True, capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)

    def test_stale_pr_payload_base_does_not_hide_exact_live_merge_bundle(self):
        self.data.update(actual_base="d" * 40,
                         ready_artifacts=["web-e2e-revision", "web-e2e-backend-jar", "web-e2e-wasm-dist"])
        directory = self.command("/screenshots flights mobile")
        plan = json.loads((directory / "plan.json").read_text())
        self.assertEqual(plan["revision"], HEAD)
        self.assertEqual(plan["merge"], {"revision": REV, "base": "d" * 40, "run": 123, "attempt": 2, "job": 456, "artifacts": BUNDLE_IDS})
        self.assertIn("merge_base=" + "d" * 40, self.outputs.read_text())

    def prepare_bundle_plan(self):
        self.data["ready_artifacts"] = list(BUNDLE_IDS)
        directory = self.root / "pr-screenshots"
        directory.mkdir(exist_ok=True)
        raw = json.dumps({"pr": 42, "head": HEAD, "revision": HEAD, "views": ["flight-list-phone"],
                          "merge": {"revision": REV, "base": BASE, "run": 123, "attempt": 2,
                                    "job": 456, "artifacts": BUNDLE_IDS}}).encode()
        (directory / "plan.json").write_bytes(raw)
        self.env.update(BUNDLE_RUN="123", REVISION=REV, HEAD_SHA=HEAD, PR="42",
                        PLAN_DIGEST=hashlib.sha256(raw).hexdigest())

    def test_merge_bundle_missing_or_wrong_revision_fails_without_build(self):
        self.prepare_bundle_plan()
        for bundle_revision, mode, missing_artifact, succeeds in [
            ("e" * 40, "production-v1", None, False),
            (REV, "development-v1", None, False),
            (REV, "production-v1", "web-e2e-wasm-dist", False),
            (REV, "production-v1", "web-e2e-backend-jar", False),
            (REV, "production-v1", None, True),
        ]:
            with self.subTest(bundle_revision=bundle_revision, mode=mode, missing_artifact=missing_artifact):
                self.data.update(bundle_revision=bundle_revision, bundle_mode=mode,
                                 missing_bundle_artifact=missing_artifact)
                self.prepare({"action": "created"})
                env_file = Path(self.env["GITHUB_ENV"])
                env_file.unlink(missing_ok=True)
                self.log.unlink(missing_ok=True)
                result = self.run_script("reuse-screenshot-bundle.sh")
                calls = [json.loads(line) for line in self.log.read_text().splitlines()]
                names = [[args[i + 1] for i, arg in enumerate(args) if arg == "--name"] for args in calls if args[:2] == ["run", "download"]]
                expected = [["web-e2e-revision"]]
                if bundle_revision == REV:
                    expected.append(["web-e2e-backend-jar", "web-e2e-wasm-dist"])
                self.assertEqual(names, expected)
                self.assertEqual(result.returncode == 0, succeeds, result.stderr)
                self.assertEqual(env_file.exists(), succeeds)
                if succeeds:
                    self.assertIn("TRIPVENTORY_BACKEND_JAR=", env_file.read_text())
                    self.assertIn("TRIPVENTORY_WEB_DIST_DIR=", env_file.read_text())

    def test_merge_bundle_identity_must_be_stable_before_and_after_download(self):
        self.prepare_bundle_plan()
        original = dict(self.data)
        for changes, downloads in [
            ({"bundle_attempt": 3}, 0), ({"change_attempt_on_download": True}, 2),
            ({"artifact_ids": dict(BUNDLE_IDS, **{"web-e2e-revision": 201})}, 0),
            ({"change_artifact_on_download": True}, 2),
            ({"artifact_created": "2026-12-25T05:00:00Z"}, 0),
            ({"missing_producer": True}, 0), ({"producer_conclusion": "skipped"}, 0),
            ({"producer_status": "in_progress"}, 0), ({"change_producer_on_download": True}, 2),
        ]:
            with self.subTest(changes=changes):
                self.data = dict(original, bundle_revision=REV, bundle_mode="production-v1",
                                 missing_bundle_artifact=None, **changes)
                self.prepare({"action": "created"})
                env_file = Path(self.env["GITHUB_ENV"])
                env_file.unlink(missing_ok=True)
                self.log.unlink(missing_ok=True)
                result = self.run_script("reuse-screenshot-bundle.sh")
                self.assertNotEqual(result.returncode, 0, result.stderr)
                self.assertFalse(env_file.exists())
                calls = [json.loads(line) for line in self.log.read_text().splitlines()]
                self.assertEqual(sum(args[:2] == ["run", "download"] for args in calls), downloads)

    def late_fixture(self):
        directory = self.command("/screenshots flights mobile")
        original = self.root / "pr-screenshots"
        directory.rename(original)
        raw = (original / "plan.json").read_bytes()
        self.assertNotIn("merge", json.loads(raw))
        self.env["PLAN_DIGEST"] = hashlib.sha256(raw).hexdigest()
        self.env["REVISION"] = HEAD
        self.data = json.loads(self.state.read_text())
        self.data.update(ready_artifacts=list(BUNDLE_IDS), bundle_revision=REV, bundle_mode="production-v1")
        self.prepare({"action": "created"})
        self.outputs.unlink(missing_ok=True)
        return original, raw

    def test_late_bundle_miss_preserves_original_head_without_extra_runner(self):
        original, raw = self.late_fixture()
        self.data["ready_artifacts"] = []
        self.prepare({"action": "created"})
        result = self.run_script("late-screenshot-bundle.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse((self.root / "pr-screenshots-late").exists())
        self.assertFalse(Path(self.env["GITHUB_ENV"]).exists())
        self.assertFalse(self.outputs.exists())
        self.assertEqual((original / "plan.json").read_bytes(), raw)

    def test_late_bundle_download_failure_does_not_change_head_environment(self):
        original, raw = self.late_fixture()
        self.data["change_attempt_on_download"] = True
        self.prepare({"action": "created"})
        result = self.run_script("late-screenshot-bundle.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(Path(self.env["GITHUB_ENV"]).exists())
        self.assertFalse(self.outputs.exists())
        self.assertEqual((original / "plan.json").read_bytes(), raw)

    def test_late_bundle_hit_freezes_same_reservation_and_verified_source(self):
        original, raw = self.late_fixture()
        result = self.run_script("late-screenshot-bundle.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        late = self.root / "pr-screenshots-late"
        augmented = json.loads((late / "plan.json").read_bytes())
        self.assertEqual({k: v for k, v in augmented.items() if k != "merge"}, json.loads(raw))
        self.assertEqual(augmented["merge"], {"revision": REV, "base": BASE, "run": 123,
                                             "attempt": 2, "job": 456, "artifacts": BUNDLE_IDS})
        self.assertEqual((original / "plan.json").read_bytes(), raw)
        digest = hashlib.sha256((late / "plan.json").read_bytes()).hexdigest()
        self.assertIn("selected=true", self.outputs.read_text())
        self.assertIn("digest=" + digest, self.outputs.read_text())
        self.assertIn("SOURCE_MODE=merge", Path(self.env["GITHUB_ENV"]).read_text())
        self.assertIn("REVISION=" + REV, Path(self.env["GITHUB_ENV"]).read_text())
        self.assertIn("TRIPVENTORY_BACKEND_JAR=", Path(self.env["GITHUB_ENV"]).read_text())

        def verify(candidate):
            (late / "plan.json").write_text(json.dumps(candidate))
            d = hashlib.sha256((late / "plan.json").read_bytes()).hexdigest()
            return subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "verify-late-plan",
                                   "--original-dir", str(original), "--original-digest", self.env["PLAN_DIGEST"],
                                   "--dir", str(late), "--digest", d], cwd=ROOT, env=self.env,
                                  text=True, capture_output=True)
        self.assertEqual(verify(augmented).returncode, 0)
        for key, value in [("key", "0" * 16), ("views", []), ("spec", "none"), ("head", "d" * 40), ("extra", True)]:
            with self.subTest(key=key):
                self.assertNotEqual(verify(dict(augmented, **{key: value})).returncode, 0)

    def test_late_publisher_uses_original_reservation_and_actual_merge_revision(self):
        original, raw = self.late_fixture()
        result = self.run_script("late-screenshot-bundle.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        late = self.root / "pr-screenshots-late"
        plan = json.loads((late / "plan.json").read_bytes())
        digest = hashlib.sha256((late / "plan.json").read_bytes()).hexdigest()
        remote = self.root / "evidence.git"
        subprocess.run(["git", "init", "--bare", "-q", str(remote)], check=True)
        self.env.update(FAKE_EVIDENCE_REMOTE=str(remote), GIT_CONFIG_COUNT="1",
                        GIT_CONFIG_KEY_0=f"url.{remote.as_uri()}.insteadOf",
                        GIT_CONFIG_VALUE_0="https://github.com/owner/repo.git",
                        GIT_ALLOW_PROTOCOL="file", XDG_CACHE_HOME=str(self.root / "cache"),
                        SCREENSHOT_RENDER_SUCCEEDED="true", ORIGINAL_PLAN_DIR=str(original),
                        ORIGINAL_PLAN_DIGEST=self.env["PLAN_DIGEST"])
        for index, view in enumerate(plan["views"]):
            (late / (view + ".png")).write_bytes(self.fixture_png(390, 844, index))
        result = self.run_script("publish-evidence.sh", str(late), "42", HEAD, digest, "merge")
        self.assertEqual(result.returncode, 0, result.stderr)
        body = json.loads(self.state.read_text())["comments"][0]["body"]
        prefix = "<!-- pr-screenshot-manifest: "
        manifest = json.loads(next(line[len(prefix):-4] for line in body.splitlines() if line.startswith(prefix)))
        self.assertEqual((manifest["source"], manifest["revision"], manifest["head"], manifest["key"]),
                         ("merge", REV, HEAD, json.loads(raw)["key"]))
        self.assertEqual(set(v["id"] for v in manifest["views"]), set(plan["views"]))

    def test_late_bundle_rejects_stale_selector_without_starting_head(self):
        original, raw = self.late_fixture()
        self.data["pr"]["body"] = "Screenshots: none"
        self.prepare({"action": "created"})
        result = self.run_script("late-screenshot-bundle.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("obsolete=true", self.outputs.read_text())
        self.assertFalse(Path(self.env["GITHUB_ENV"]).exists())
        self.assertEqual((original / "plan.json").read_bytes(), raw)

    def test_suppressed_optional_job_cannot_hide_terminal_failure(self):
        directory = self.command("/screenshots flights mobile")
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        self.env.update(SCREENSHOT_RENDER_SUCCEEDED="false", SCREENSHOT_TERMINAL_FAILURE="true")
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest)
        self.assertEqual(result.returncode, 1, result.stderr)
        self.assertIn("Status: Failed", json.loads(self.state.read_text())["comments"][0]["body"])
        # Obsolete or already-completed requests must not create spurious failures.
        self.assertEqual(self.run_script("publish-evidence.sh", str(directory), "42", HEAD, digest).returncode, 0)

    def test_prebuilt_capture_budget_is_from_actual_verified_method_list(self):
        renderer = (ROOT / ".github/workflows/render-pr-screenshots.yml").read_text()
        self.assertIn("    timeout-minutes: 45", renderer)
        self.assertIn("id: scenarios", renderer)
        self.assertIn('capture-budget --filters "$RUNNER_TEMP/filters"', renderer)
        self.assertIn("fromJSON(steps.scenarios.outputs.capture_minutes", renderer)
        self.assertNotIn("fromJSON(steps.preflight.outputs.count", renderer)
        self.assertLess(renderer.index("id: scenarios"), renderer.index("id: capture"))
        self.assertLess(renderer.index("id: capture"), renderer.index("Verify full artifact"))

    def test_cold_head_build_compiles_capture_sources_before_wasm(self):
        renderer = (ROOT / ".github/workflows/render-pr-screenshots.yml").read_text()
        capture = (ROOT / "scripts/run-web-e2e.sh").read_text()
        build = renderer.split("      - name: Build exact branch production bundle", 1)[1]
        build = build.split("      - name: Retain exact HEAD production bundle", 1)[0]
        self.assertIn("inputs.capture && inputs.mode == 'head' && steps.late.outputs.selected != 'true' && steps.head-cache.outputs.hit != 'true'", build)
        self.assertIn("working-directory: target", build)
        compile_line = next(line for line in build.splitlines() if ":e2eTest:testClasses" in line)
        wasm_line = next(line for line in build.splitlines() if ":composeApp:wasmJsBrowserDistribution" in line)
        self.assertIn("run-current", compile_line)
        self.assertIn("-Ptripventory.e2eOnly=true :e2eTest:testClasses", compile_line)
        self.assertIn("run-current", wasm_line)
        self.assertLess(build.index(compile_line), build.index(wasm_line))
        early_guard = build.split(compile_line, 1)[1].split(wasm_line, 1)[0]
        self.assertIn('if [[ "$rc" == 75 ]]; then echo "obsolete=true"', early_guard)
        self.assertIn('[[ "$rc" == 0 ]] || exit "$rc"', early_guard)
        self.assertIn('E2E_GRADLE_ARGS+=(-Ptripventory.e2eOnly=true)', capture)

    def test_head_bundle_cache_exact_sha_and_production_marker(self):
        self.env.update(REVISION=HEAD)
        for revision, mode, succeeds in [(HEAD, "production-v1", True), (REV, "production-v1", False), (HEAD, "development-v1", False)]:
            with self.subTest(revision=revision, mode=mode):
                self.data.update(bundle_revision=revision, bundle_mode=mode)
                self.prepare({"action": "created"})
                env_file = Path(self.env["GITHUB_ENV"])
                env_file.unlink(missing_ok=True)
                result = self.run_script("head-screenshot-bundle.sh", "restore")
                self.assertEqual(result.returncode == 0, succeeds, result.stderr)
                self.assertEqual(env_file.exists(), succeeds)

    def test_hybrid_workflow_contract(self):
        caller = (ROOT / ".github/workflows/pr-screenshots.yml").read_text()
        renderer = (ROOT / ".github/workflows/render-pr-screenshots.yml").read_text()
        self.assertNotIn("  inspect:\n", caller)
        self.assertNotIn("needs: inspect", caller)
        admission = caller.split("concurrency:\n", 1)[1].split("jobs:\n", 1)[0]
        self.assertIn("queue: single", admission)
        self.assertIn("cancel-in-progress: false", admission)
        self.assertIn("format('pr-screenshot-auto-{0}', github.event.pull_request.number)", admission)
        self.assertIn("format('pr-screenshot-explicit-{0}', github.run_id)", admission)
        self.assertIn("github.event.changes.body", admission)
        self.assertIn("queue: max", caller.split("jobs:\n", 1)[1])  # serialized writes, never cancel publisher
        self.assertLess(caller.index("name: pr-head-plan"), caller.index("name: Cancel superseded screenshot run"))
        self.assertIn("needs.request.outputs.capture != 'true' && 'pr-head-plan'", caller)
        self.assertEqual(renderer.count("uses: actions/cache/restore@v5"), 3)
        self.assertIn('bash engine/scripts/web-e2e-apt-cache.sh restore', renderer)
        self.assertNotIn('web-e2e-apt-cache.sh save', renderer)
        self.assertNotIn("uses: actions/cache/save", renderer)
        self.assertIn("cache-disabled: true", renderer)
        self.assertIn("needs.request.outputs.capture == 'true'", caller.split("  render-head:\n", 1)[1].split("  publish:\n", 1)[0])
        # The fallback must also cover a failed optional job whose result was
        # normalized to success by continue-on-error but emitted no evidence.
        self.assertIn("needs.render-merge.result != 'success'", caller)
        self.assertIn("needs.render-merge.outputs.rendered != 'true' && needs.render-merge.outputs.obsolete != 'true'", caller)
        self.assertIn("needs.render-head.result == 'success' && needs.render-head.outputs.rendered == 'true'", caller)
        self.assertIn("    timeout-minutes: 45", renderer)
        self.assertIn("(inputs.mode == 'merge' || steps.late.outputs.selected == 'true') && fromJSON(steps.scenarios.outputs.capture_minutes || '6') || 30", renderer)
        self.assertIn('if [[ "$SOURCE_MODE" == merge ]]; then export CI=false; fi', renderer)
        self.assertIn("steps.build.outputs.obsolete || steps.capture.outputs.obsolete", renderer)
        self.assertIn("steps.head-cache.outputs.hit != 'true'", renderer)
        self.assertNotIn("cancel-in-progress: true", renderer)
        self.assertIn("report-failure:", caller)
        self.assertIn("needs.render-head.outputs.late_selected == 'true'", caller)
        self.assertIn("allow_late: false", caller)
        self.assertIn("ORIGINAL_PLAN_DIGEST:", caller)
        self.assertIn("pr-ui-evidence-late-merge", caller)
        self.assertIn("steps.late.outputs.selected == 'true' && 'late-merge' || inputs.mode", renderer)
        self.assertIn("SCREENSHOT_TERMINAL_FAILURE:", caller)
        self.assertIn("steps.late.outputs.revision || inputs.revision", renderer)
        self.assertIn("Report request artifact upload failure", caller)
        self.assertIn("failure() && steps.request.outputs.refresh == 'true'", caller)
        self.assertIn('publish-evidence.sh "$RUNNER_TEMP/pr-head-plan"', caller)
        self.assertIn("needs.publish.result != 'success'", caller)
        self.assertIn("Summarize screenshot planning", caller)
        self.assertIn("Summarize screenshot rendering", renderer)

    def test_failed_capture_retains_only_diagnostic_pngs(self):
        renderer = (ROOT / ".github/workflows/render-pr-screenshots.yml").read_text()
        capture = renderer.index("        id: capture")
        diagnostic = renderer.index("      - name: Retain screenshot of failed capture")
        verify = renderer.index("      - name: Verify full artifact before publication or fallback")
        self.assertLess(capture, diagnostic)
        self.assertLess(diagnostic, verify)
        step = renderer[diagnostic:verify]
        self.assertIn("if: ${{ failure() && steps.capture.outcome == 'failure' && steps.capture.outputs.obsolete != 'true' }}", step)
        self.assertIn("continue-on-error: true", step)
        self.assertIn("uses: actions/upload-artifact@v5", step)
        self.assertIn("name: pr-ui-capture-failure-${{ inputs.pr }}-${{ inputs.head }}-${{ steps.late.outputs.selected == 'true' && 'late-merge' || inputs.mode }}", step)
        self.assertEqual(["target/e2eTest/build/e2e-artifacts/**/failure.png"], [
            line.strip().removeprefix("path: ") for line in step.splitlines() if line.strip().startswith("path: ")
        ])
        self.assertIn("retention-days: 3", step)
        self.assertIn("if-no-files-found: warn", step)
        self.assertNotIn("pr-ui-evidence-", step)
        self.assertIn("name: pr-ui-evidence-${{ steps.late.outputs.selected == 'true' && 'late-merge' || inputs.mode }}", renderer[verify:])

    def test_obsolete_renderer_does_not_start_child(self):
        self.data["comments"] = [{"id": 42, "user": {"login": "github-actions[bot]"}, "body": "<!-- pr-evidence -->\nold"}]
        directory = self.command("/screenshots none")
        digest = hashlib.sha256((directory / "plan.json").read_bytes()).hexdigest()
        state = json.loads(self.state.read_text())
        state["comments"][0]["body"] = state["comments"][0]["body"].replace("pr-screenshot-run: 1", "pr-screenshot-run: 2")
        self.state.write_text(json.dumps(state))
        child_output = self.root / "child-started"
        result = subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "run-current",
                                 "--repo", "owner/repo", "--pr", "42", "--head", HEAD, "--dir", str(directory),
                                 "--digest", digest, "--run", "1", "--", "touch", str(child_output)],
                                cwd=ROOT, env=self.env, text=True, capture_output=True)
        self.assertEqual(result.returncode, 75, result.stderr)
        self.assertFalse(child_output.exists())

    def test_non_ui_auto_without_previous_evidence_skips_render(self):
        self.data["pr"]["body"] = "Screenshots: auto"
        self.command()
        self.assertEqual(self.outputs.read_text().splitlines(), ["count=0"])

    def test_fork_never_requests(self):
        self.data["pr"]["head"]["repo"]["full_name"] = "other/fork"
        self.command()
        self.assertFalse(self.outputs.exists())


def load_tests(_loader, suite, _pattern):
    """Shard only explicit CI invocations; normal discovery runs every case."""
    shard = os.environ.get("TRIPVENTORY_SCREENSHOT_FIXTURE_SHARD")
    if shard is None:
        return suite
    if shard not in {"0", "1"}:
        raise ValueError("TRIPVENTORY_SCREENSHOT_FIXTURE_SHARD must be 0 or 1")

    def cases(tests):
        for test in tests:
            if isinstance(test, unittest.TestSuite):
                yield from cases(test)
            else:
                yield test

    selected = list(cases(suite))[int(shard)::2]
    if not selected:
        raise ValueError("a screenshot workflow fixture shard is empty")
    return unittest.TestSuite(selected)


if __name__ == "__main__":
    unittest.main()
