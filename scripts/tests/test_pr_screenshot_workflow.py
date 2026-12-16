"""Exercise the real controller and publisher with a fake GitHub API (no network)."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
HEAD, BASE, REV = "a" * 40, "b" * 40, "c" * 40
FAKE_GH = r'''#!/usr/bin/env python3
import base64, json, os, sys
from pathlib import Path
args = sys.argv[1:]
state_path = Path(os.environ["FAKE_STATE"])
state = json.loads(state_path.read_text())
log = Path(os.environ["FAKE_LOG"])
with log.open("a") as out:
    out.write(json.dumps(args) + "\n")
if args[:2] == ["run", "download"]:
    name = args[args.index("--name") + 1]
    destination = Path(args[args.index("--dir") + 1])
    destination.mkdir(parents=True, exist_ok=True)
    if name == "web-e2e-revision":
        (destination / "web-e2e-revision.txt").write_text(state["bundle_revision"])
    elif name == "web-e2e-backend-jar":
        (destination / "backend-demo.jar").touch()
    elif name == "web-e2e-wasm-dist":
        (destination / "index.html").touch()
    else:
        raise SystemExit(2)
    raise SystemExit(0)
if args[0] != "api":
    raise SystemExit(2)
endpoint = next((a for a in args if a.startswith("repos/")), "")
if endpoint.endswith("/dispatches") and "POST" in args:
    state["dispatches"] = state.get("dispatches", []) + [args]
    state_path.write_text(json.dumps(state))
elif "/actions/workflows/" in endpoint:
    print(json.dumps([{"workflow_runs": [{"id": 123, "pull_requests": [{"number": 42}]}]}]))
elif "/contents/.github/workflows/pr-screenshots.yml?ref=" in endpoint:
    source = state.get("retry_workflow", "on:\n  workflow_dispatch:\n    inputs:\n      previous_base:\n").encode()
    print(json.dumps({"encoding": "base64", "type": "file", "size": len(source), "content": base64.b64encode(source).decode()}))
elif "/contents/scripts/pr-screenshots.py?ref=" in endpoint:
    source = Path(os.environ["FAKE_REGISTRY"]).read_bytes()
    if state.get("registry_source"):
        source = state["registry_source"].encode()
    print(json.dumps({"encoding": "base64", "type": "file", "size": len(source), "content": base64.b64encode(source).decode()}))
elif "/contents/scripts/screenshot-views" in endpoint:
    directory = Path(os.environ["FAKE_REGISTRY"]).parent / "screenshot-views"
    manifests = {file.name: file.read_bytes() for file in directory.glob("*.json")}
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
    sha = state.get("actual_base", pr["base"]["sha"]) if ref == "main" else pr["head"]["sha"]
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
        print(json.dumps([state["comments"]]))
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
                        GITHUB_REPOSITORY="owner/repo", REPO="owner/repo", PR="42",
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
                result = self.run_script("request-pr-screenshots.sh", "inspect")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertFalse(self.outputs.exists())
                self.assertNotIn('"PATCH"', self.log.read_text())
                self.assertNotIn('"POST"', self.log.read_text())

    def test_command_requests_current_revision_without_rerunning_ci(self):
        self.prepare({"action": "created", "comment": {"user": {"login": "owner"}, "body": "/screenshots flights mobile"}})
        result = self.run_script("request-pr-screenshots.sh", "inspect")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.outputs.read_text(), "needed=true\n")
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("revision=" + REV, self.outputs.read_text())
        self.assertIn("refresh=true", self.outputs.read_text())
        state = json.loads(self.state.read_text())
        self.assertIn("Screenshots: flights mobile", state["pr"]["body"])
        self.assertIn("pending", state["comments"][0]["body"])
        self.assertNotIn("/rerun", self.log.read_text())

    def test_conflicting_request_is_reported_without_render_or_selector_mutation(self):
        self.data["pr"].update(mergeable=False, merge_commit_sha=None)
        self.prepare({"action": "created", "comment": {"user": {"login": "owner"}, "body": "/screenshots flights mobile"}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(self.outputs.exists())
        state = json.loads(self.state.read_text())
        self.assertEqual(state["pr"]["body"], self.data["pr"]["body"])
        self.assertIn("Status: Conflicting", state["comments"][0]["body"])
        self.assertIn("not visual approval", state["comments"][0]["body"])
        self.assertNotIn("dispatches", state)

    def test_command_accepts_new_view_registered_only_in_test_merge(self):
        self.data["registry_source"] = 'VIEWS = {"new-group": [("new-phone", "mobile")]}\nraise RuntimeError("must not execute")\n'
        self.prepare({"action": "created", "comment": {"user": {"login": "owner"}, "body": "/screenshots new-group mobile"}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("refresh=true", self.outputs.read_text())
        directory = self.root / "evidence"
        result = subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "plan",
                                 "--repo", "owner/repo", "--pr", "42", "--head", HEAD,
                                 "--base", BASE, "--revision", REV, "--dir", str(directory)],
                                cwd=ROOT, env=self.env, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads((directory / "plan.json").read_text())["viewports"], {"new-phone": "mobile"})

    def test_new_json_manifest_is_automatically_selected(self):
        self.data["manifests"] = {"new-screen.json": '{"checkpoints":[["new-phone","mobile"]],"paths":["composeApp/src/**/NewScreen.kt"]}'}
        self.data["files"] = [{"filename": "composeApp/src/commonMain/kotlin/io/tripventory/NewScreen.kt"}]
        self.data["pr"]["changed_files"] = 1
        self.data["pr"]["body"] = "Screenshots: auto"
        self.prepare({"action": "created"})
        directory = self.root / "evidence"
        result = subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "plan",
                                 "--repo", "owner/repo", "--pr", "42", "--head", HEAD,
                                 "--base", BASE, "--revision", REV, "--dir", str(directory)],
                                cwd=ROOT, env=self.env, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads((directory / "plan.json").read_text())["views"], ["new-phone"])

    def test_command_retries_when_test_merge_has_newer_base(self):
        new_base = "d" * 40
        self.data["race_base"] = new_base
        self.prepare({"action": "created", "comment": {"user": {"login": "owner"}, "body": "/screenshots"}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("Waiting for a consistent test merge", result.stderr)
        self.assertIn("base=" + new_base, self.outputs.read_text())
        self.assertIn("revision=" + REV, self.outputs.read_text())
        state = json.loads(self.state.read_text())
        self.assertEqual(state["pr"]["base"]["sha"], BASE, "PR metadata is still stale")
        self.assertIn("Base: " + new_base, state["comments"][0]["body"])
        directory = self.root / "evidence"
        result = subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "plan",
                                 "--repo", "owner/repo", "--pr", "42", "--head", HEAD,
                                 "--base", new_base, "--revision", REV, "--dir", str(directory)],
                                cwd=ROOT, env=self.env, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_synchronize_does_not_replace_already_current_evidence(self):
        self.data["comments"] = [{"id": 42, "user": {"login": "github-actions[bot]"},
                                  "body": "<!-- pr-evidence -->\nBase: " + BASE + " · Tested revision: " + REV}]
        self.env["GITHUB_EVENT_NAME"] = "pull_request_target"
        self.prepare({"action": "synchronize"})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn('"PATCH"', self.log.read_text())
        self.assertFalse(self.outputs.exists())

    def test_bundle_reuse_requires_exact_revision(self):
        for revision in ("e" * 40, REV):
            with self.subTest(revision=revision):
                self.data["bundle_revision"] = revision
                self.prepare({"action": "created"})
                result = self.run_script("reuse-screenshot-bundle.sh")
                self.assertEqual(result.returncode, 0, result.stderr)
                if revision != REV:
                    self.assertFalse((self.root / "env").exists())
                    self.assertIn("No matching retained bundle", result.stdout)
                else:
                    self.assertIn("TRIPVENTORY_BACKEND_JAR=", (self.root / "env").read_text())
                    self.assertIn("TRIPVENTORY_WEB_DIST_DIR=", (self.root / "env").read_text())

    def test_tested_base_comes_from_merge_even_if_event_base_is_stale(self):
        repo = self.root / "git-repo"
        repo.mkdir()

        def git(*args):
            return subprocess.check_output(["git", "-C", str(repo), *args], text=True).strip()

        git("init", "-q")
        git("config", "user.name", "CI test")
        git("config", "user.email", "ci@example.invalid")
        tree = git("write-tree")
        old_base = git("commit-tree", tree, "-m", "event base")
        tested_base = git("commit-tree", tree, "-p", old_base, "-m", "advanced base")
        head = git("commit-tree", tree, "-p", old_base, "-m", "PR head")
        revision = git("commit-tree", tree, "-p", tested_base, "-p", head, "-m", "tested merge")
        git("update-ref", "HEAD", revision)
        helper = str(ROOT / "scripts" / "pr-screenshots.py")

        def resolve(rev, expected_head):
            return subprocess.run(["python3", helper, "tested-base", "--revision", rev, "--head", expected_head], cwd=repo,
                                  env=dict(self.env, BASE_SHA=old_base),
                                  capture_output=True, text=True)

        result = resolve(revision, head)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), tested_base)
        self.assertNotEqual(tested_base, old_base)
        self.assertNotEqual(resolve(revision, old_base).returncode, 0)
        self.assertNotEqual(resolve(old_base, head).returncode, 0)
        git("update-ref", "HEAD", head)
        self.assertNotEqual(resolve(head, old_base).returncode, 0)
        # Shallow checkouts still expose raw commit headers, even when parents are absent.
        git("update-ref", "HEAD", revision)
        (repo / ".git" / "shallow").write_text(revision + "\n")
        result = resolve(revision, head)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), tested_base)

    def test_stale_render_dispatches_only_one_retry(self):
        self.data["pr"]["body"] = "Screenshots: flights mobile"
        self.prepare({"action": "created"})
        directory = self.root / "evidence"
        result = subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "plan",
                                 "--repo", "owner/repo", "--pr", "42", "--head", HEAD,
                                 "--base", BASE, "--revision", REV, "--dir", str(directory)],
                                cwd=ROOT, env=self.env, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.data["actual_base"] = "d" * 40
        self.state.write_text(json.dumps(self.data))
        self.env.update(SCREENSHOT_RETRY_ENABLED="true", SCREENSHOT_DEFAULT_BRANCH="main", SCREENSHOT_RENDER_SUCCEEDED="false")
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, REV, BASE)
        self.assertEqual(result.returncode, 0, result.stderr)
        state = json.loads(self.state.read_text())
        self.assertEqual(len(state["dispatches"]), 1)
        self.assertIn("inputs[attempt]=1", state["dispatches"][0])
        self.assertIn("inputs[head]=" + HEAD, state["dispatches"][0])
        self.assertFalse(any(c["body"].startswith("<!-- pr-evidence -->") for c in state["comments"]))
        # A successful but now obsolete render also retries, without publishing PNGs.
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "true"
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, REV, BASE)
        self.assertEqual(result.returncode, 0, result.stderr)
        state = json.loads(self.state.read_text())
        self.assertEqual(len(state["dispatches"]), 1)
        self.assertFalse(any(c["body"].startswith("<!-- pr-evidence -->") for c in state["comments"]))
        self.env["SCREENSHOT_RETRY_ATTEMPT"] = "1"
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, REV, BASE)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(len(json.loads(self.state.read_text())["dispatches"]), 1)
        self.env["SCREENSHOT_RETRY_ATTEMPT"] = "0"
        state["pr"]["body"] = "Screenshots: overview"
        self.state.write_text(json.dumps(state))
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, REV, BASE)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(len(json.loads(self.state.read_text())["dispatches"]), 1)

    def test_retry_skips_before_dispatch_workflow_is_available(self):
        self.data["pr"]["body"] = "Screenshots: flights mobile"
        self.prepare({"action": "created"})
        directory = self.root / "evidence"
        result = subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "plan",
                                 "--repo", "owner/repo", "--pr", "42", "--head", HEAD,
                                 "--base", BASE, "--revision", REV, "--dir", str(directory)],
                                cwd=ROOT, env=self.env, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.data.update(actual_base="d" * 40, retry_workflow="on: issue_comment")
        self.state.write_text(json.dumps(self.data))
        self.env.update(SCREENSHOT_RETRY_ENABLED="true", SCREENSHOT_DEFAULT_BRANCH="main", SCREENSHOT_RENDER_SUCCEEDED="false")
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, REV, BASE)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("dispatches", json.loads(self.state.read_text()))

    def test_dispatch_retry_uses_fresh_merge_and_preserves_selection(self):
        self.data["actual_base"] = "d" * 40
        self.data["pr"]["body"] = "Screenshots: flights mobile"
        self.env["GITHUB_EVENT_NAME"] = "workflow_dispatch"
        self.prepare({"inputs": {"pr": "42", "head": HEAD, "previous_base": BASE,
                                 "spec": "flights mobile", "attempt": "1"}})
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("base=" + "d" * 40, self.outputs.read_text())
        self.assertIn("refresh=true", self.outputs.read_text())
        self.assertNotIn('"PATCH", "repos/owner/repo/pulls/42"', self.log.read_text())
        self.outputs.unlink()
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(self.outputs.exists())
        state = json.loads(self.state.read_text())
        state["comments"][0]["body"] += "\nActual screenshots already published."
        self.state.write_text(json.dumps(state))
        result = self.run_script("request-pr-screenshots.sh")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(self.outputs.exists())
        self.assertIn("Actual screenshots already published", json.loads(self.state.read_text())["comments"][0]["body"])

    def test_current_failed_render_reports_failure_without_publishing(self):
        self.data["pr"]["body"] = "Screenshots: flights mobile"
        self.prepare({"action": "created"})
        directory = self.root / "evidence"
        result = subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "plan",
                                 "--repo", "owner/repo", "--pr", "42", "--head", HEAD,
                                 "--base", BASE, "--revision", REV, "--dir", str(directory)],
                                cwd=ROOT, env=self.env, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.env["SCREENSHOT_RENDER_SUCCEEDED"] = "false"
        result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, REV, BASE)
        self.assertEqual(result.returncode, 0, result.stderr)
        state = json.loads(self.state.read_text())
        self.assertIn("Status: Failed", state["comments"][0]["body"])
        self.assertIn("not visual approval", state["comments"][0]["body"])
        self.assertNotIn("![", state["comments"][0]["body"])
        self.assertNotIn("pr-screenshot-target:", state["comments"][0]["body"])

    def test_publisher_does_not_write_on_stale_base_or_selection(self):
        self.prepare({"action": "created"})
        directory = self.root / "evidence"
        directory.mkdir()
        result = subprocess.run(["python3", str(ROOT / "scripts/pr-screenshots.py"), "plan",
                                 "--repo", "owner/repo", "--pr", "42", "--head", HEAD,
                                 "--base", BASE, "--revision", REV, "--dir", str(directory)],
                                cwd=ROOT, env=self.env, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        for change in ("base", "revision", "selection"):
            with self.subTest(change=change):
                data = json.loads(json.dumps(self.data))
                if change == "base":
                    data["actual_base"] = "d" * 40
                elif change == "revision":
                    data["pr"]["merge_commit_sha"] = "f" * 40
                else:
                    data["pr"]["body"] = "Screenshots: flights mobile"
                self.state.write_text(json.dumps(data))
                result = self.run_script("publish-evidence.sh", str(directory), "42", HEAD, REV, BASE)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("Obsolete", result.stdout)
                self.assertNotIn('"POST"', self.log.read_text())
                self.assertNotIn('"PATCH"', self.log.read_text())


if __name__ == "__main__":
    unittest.main()
