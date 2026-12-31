"""Contract tests for the owner-only on-demand control plane, using a stateful fake gh."""
import base64
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
SHA = "1" * 40
TREE = "2" * 40
MERGE = "5" * 40
BASE = "6" * 40
MARKER = "TV Preview 123.1 " + SHA[:12]

class DevContainerProductionBuildContract(unittest.TestCase):
    def test_preview_smoke_uses_production_wasm_compiler_heap(self):
        workflow = (ROOT / ".github/workflows/devcontainer.yml").read_text()
        ci = (ROOT / ".github/workflows/ci.yml").read_text()
        build = workflow.split("- name: Build preview artifacts once", 1)[1].split(
            "- name: Smoke test cold and warm Lite runtime", 1
        )[0]
        # The production linker needs this already-established CI heap budget.
        # Keep the actual production target graph and bundle, not a debug substitute.
        args = next(line.strip().split() for line in build.splitlines() if "./gradlew " in line)
        self.assertIn("-Pkotlin.daemon.jvmargs=-Xmx4g", args)
        self.assertIn("scope+=(-Pkotlin.daemon.jvmargs=-Xmx4g)", ci)
        self.assertIn(":backend:bootJar", args)
        self.assertIn(":composeApp:wasmJsBrowserDistribution", args)
        self.assertIn("composeApp/build/dist/wasmJs/productionExecutable", build)


MOCK = r'''#!/usr/bin/env python3
import json, os, sys, subprocess
from pathlib import Path
a = sys.argv[1:]
with open(os.environ["MOCK_LOG"], "a") as f:
    f.write(json.dumps(a) + "\n")
mode = os.environ["MOCK_MODE"]
state_file = Path(os.environ["MOCK_STATE"])
default = {"display_name":"Tripventory Preview Lite","state":"Available","name":"tv-managed"}
s = json.loads(state_file.read_text()) if state_file.exists() else default.copy()
if mode in ("probe-hit", "probe-corrupt"):
    s["display_name"] = "TV Preview 122.1 " + "1"*12
if mode == "shutdown" and not state_file.exists():
    s["state"] = "Shutdown"
if mode == "failed":
    s["state"] = "Failed"
def save():
    state_file.write_text(json.dumps(s))
def out(x):
    print(json.dumps(x))
if a[0] == "api":
    path = next(x for x in a[1:] if x == "user" or x.startswith(("repos/", "user/")))
    if path == "user":
        if "--include" in a:
            print("HTTP/2.0 200 OK")
            print("X-OAuth-Scopes: " + os.environ.get("MOCK_SCOPES", "codespace"))
            print()
            out({"login":"owner"})
        else:
            print(os.environ.get("MOCK_TOKEN_OWNER", "owner"))
    elif path == "user/codespaces/tv-managed?internal=true&refresh=true":
        print("HTTP/2.0 500 Internal Server Error")
        print("sensitive fake response body")
        sys.exit(1)
    elif "/actions/workflows/pr-preview.yml/runs?" in path:
        latest = 11 if s.get("newer_request") else int(os.environ.get("MOCK_LATEST", "10"))
        out({"workflow_runs":[
          {"run_number":999,"run_attempt":1,"id":999,"actor":{"login":"other"},"display_title":"TV preview request preview PR 1"},
          {"run_number":998,"run_attempt":1,"id":998,"actor":{"login":"owner"},"display_title":"Preview setup / ignored event"},
          {"run_number":latest,"run_attempt":int(os.environ.get("MOCK_ATTEMPT","1")),
           "id":123 if latest == 10 else 124,"actor":{"login":"owner"},"display_title":"TV preview request preview PR 5"},
          {"run_number":9,"run_attempt":1,"id":122,"actor":{"login":"owner"},"display_title":"TV preview request preview PR 4","status":"in_progress"}]})
    elif "/pulls/" in path:
        out({"head":{"sha":"1"*40},"base":{"sha":"6"*40},"mergeable":mode != "conflict","merge_commit_sha":"5"*40})
    elif "/git/commits/" in path:
        if a[-1].startswith("[.parents"):
            print("6"*40+":"+("9" if mode == "wrong-parents" else "1")*40)
        else:
            print(("9" if (mode == "different" and path.endswith("8"*40)) or path.endswith("7"*40) else "2")*40)
    elif "/git/trees/" in path:
        out({"tree":[{"path":p,"sha":"3"*40} for p in ["backend","composeApp","shared","gradle","build.gradle.kts","settings.gradle.kts","gradle.properties","gradlew","catalogue-art","kotlin-js-store",".gitattributes"]]})
    elif "/contents/" in path:
        if mode in ("conflict","wrong-parents") or (mode == "old-branch" and "ref="+"1"*40 in path):
            sys.exit(1)
    elif "/actions/artifacts?" in path:
        if mode == "components" and "name=preview-backend-" in path:
            out({"artifacts":[{"expired":False,"workflow_run":{"id":43}}]})
        else:
            out({"artifacts":[]})
    elif "/actions/runs/122/cancel" in path:
        pass
    elif "/issues/5/comments" in path:
        if os.environ.get("MOCK_REPORT_SUPERSEDED") == "1":
            s["newer_request"] = True
            save()
        if "-X" not in a:
            print("91")
    elif "/issues/comments/91" in path:
        s["comment_body"] = next(x.split("=", 1)[1] for x in a if x.startswith("body="))
        save()
    elif "/actions/runs/42/jobs?" in path:
        status = "queued" if mode == "wait-queued" else "in_progress"
        if mode == "wait-job-failed" and s.get("ci_polls"):
            status = "completed"
        step = "in_progress" if mode == "wait-still-building" else "completed"
        steps = [{"name":"Build backend JAR and production Compose Wasm distribution","status":step,
                  "conclusion":"success" if step == "completed" else None}]
        if mode == "wait-failed-upload":
            steps.append({"name":"Run actions/upload-artifact@v5","status":"completed","conclusion":"failure"})
        out({"jobs":[{"name":"Build web E2E bundle","status":status,"steps":steps}]})
    elif "/actions/runs/42/artifacts?" in path:
        s["ci_polls"] = s.get("ci_polls", 0) + 1
        save()
        names = ["web-e2e-revision", "web-e2e-backend-jar"]
        if mode in ("wait-hit", "wait-revision-replaced") and s["ci_polls"] >= 2:
            names.append("web-e2e-wasm-dist")
        out({"artifacts":[{"name":name,"expired":False} for name in names]})
    elif "/actions/runs/43" in path:
        out({"event":"pull_request_target","actor":{"login":"owner"},"path":".github/workflows/pr-preview.yml","display_title":"TV preview request preview PR 2"})
    elif "/actions/workflows/ci.yml/runs?" in path:
        out({"workflow_runs":[{"id":42,"head_repository":{"full_name":"owner/repo"}}]})
    elif path.startswith("repos/") and "/codespaces/machines?" in path:
        print("Must have admin rights to Repository. (HTTP 403)", file=sys.stderr)
        sys.exit(1)
    elif path == "repos/owner/repo/codespaces" and "-X" in a:
        if os.environ.get("MOCK_CREATE_DENIED") == "1":
            print("HTTP 403", file=sys.stderr)
            sys.exit(1)
        s["display_name"] = next(x.split("=",1)[1] for x in a if x.startswith("display_name="))
        save()
        print("tv-managed")
    elif path.startswith("repos/") and "/codespaces?" in path:
        if mode != "absent" or state_file.exists():
            print("tv-managed")
    elif path == "user/codespaces/tv-managed/stop":
        if mode == "stop-denied":
            print("HTTP 403", file=sys.stderr)
            sys.exit(1)
        s["state"] = "ShuttingDown" if os.environ.get("MOCK_ASYNC_STOP") == "1" else "Shutdown"
        s["shutdown_polls"] = 0
        save()
    elif path == "user/codespaces/tv-managed/start":
        if s["state"] != "Shutdown" or s.get("start_count", 0):
            print("Unexpected duplicate or premature start", file=sys.stderr)
            sys.exit(1)
        if os.environ.get("MOCK_START_DENIED") == "1":
            print("HTTP 403", file=sys.stderr)
            sys.exit(1)
        s["start_count"] = 1
        s["start_polls"] = 0
        save()
    elif path == "user/codespaces/tv-managed":
        if "-X" in a and a[a.index("-X")+1] == "PATCH":
            s["display_name"] = next(x.split("=",1)[1] for x in a if x.startswith("display_name="))
            save()
            print(s["display_name"])
        else:
            if s["state"] == "ShuttingDown":
                s["shutdown_polls"] = s.get("shutdown_polls", 0) + 1
                if s["shutdown_polls"] >= 4:
                    s["state"] = "Shutdown"
                save()
            if s.get("start_count") and s["state"] in ("Shutdown", "Queued"):
                s["start_polls"] += 1
                if s["start_polls"] == 2:
                    s["state"] = "Queued"
                elif s["start_polls"] >= 3:
                    s["state"] = "Available"
                save()
            out({"repository":{"full_name":"owner/repo"},
                "devcontainer_path":".devcontainer/preview/devcontainer.json" if mode == "legacy" else ("other.json" if mode == "invalid" else ".devcontainer/preview-cached/devcontainer.json"),
                "display_name":s["display_name"],"machine":{"cpus":2},
                "state":s["state"],"idle_timeout_minutes":10 if mode == "old-timeout" else 5})
    else:
        sys.exit(9)
elif a[:2] == ["run", "download"]:
    name = a[a.index("-n")+1]
    d = Path(a[a.index("-D")+1])
    d.mkdir(parents=True, exist_ok=True)
    if name == "web-e2e-revision":
        if mode == "wait-no-manifest":
            sys.exit(1)
        revision = "7" if mode == "wait-revision-replaced" and s.get("ci_polls", 0) >= 2 else "8"
        (d/"web-e2e-revision.txt").write_text(revision*40+"\n")
    elif name == "web-e2e-backend-jar" or name.startswith("preview-backend-"):
        (d/"backend-test.jar").write_bytes(b"jar")
    elif name == "web-e2e-wasm-dist" or name.startswith("preview-web-"):
        if mode.startswith("wait-") and s.get("ci_polls", 0) < 2:
            sys.exit(1)
        (d/"index.html").write_text("<html>")
        (d/"composeApp.js").write_text("bundle")
        if mode != "development-artifact":
            (d/"preview-web-mode.txt").write_text("production-v1\n")
    else:
        sys.exit(9)
elif a[:2] == ["codespace","ports"] and "--json" in a:
    out([{"sourcePort":8081,"visibility":"private","browseUrl":"https://tv-managed-8081.app.github.dev"}])
elif a[:2] == ["codespace","ssh"]:
    if "mktemp" in a[-1] and "sha256sum --check --status" in a[-1]:
        command = a[-1]
        # Execute the actual remote shell command in a sandbox directory.
        remote_dir = state_file.parent / "remote"
        remote_dir.mkdir(exist_ok=True)
        command = command.replace("/tmp/tripventory-preview-runtime-", str(remote_dir / "tripventory-preview-runtime-"))
        command = command.replace("/home/dev/.tripventory-preview/incoming-", str(remote_dir / "incoming-"))
        payload = sys.stdin.buffer.read()
        if mode == "transfer-corrupt" or (mode == "bundle-corrupt" and "incoming-" in command):
            payload += b"corruption"
        # Run the entire streamed command, including shell sequencing and
        # follow-up invocation. Only the application runtime is a test double.
        fake_bin = remote_dir / "bin"
        fake_bin.mkdir(exist_ok=True)
        fake_bash = fake_bin / "bash"
        fake_bash.write_text("""#!/usr/bin/env python3
import os, sys, json
from pathlib import Path
assert sys.argv[1].endswith("tripventory-preview-runtime-123-1.sh")
assert Path(sys.argv[1]).is_file()
assert sys.argv[2] == "inspect"
assert sys.argv[3:] == ["5", "1"*40, "4"*64]
mode = os.environ["MOCK_MODE"]
state_file = Path(os.environ["MOCK_STATE"])
s = json.loads(state_file.read_text()) if state_file.exists() else {}
if mode in ("probe-corrupt", "bundle-transfer", "bundle-corrupt", "superseded-upload") and not s.get("deployed"):
    print("MISS")
elif mode == "cached-restart" and not s.get("deployed"):
    print("CACHED")
elif mode == "invalid-inspect":
    print("invalid")
else:
    print("/preview/p5-"+"1"*40+"-"+"a"*32)
""")
        fake_bash.chmod(0o755)
        env = os.environ | {"PATH": str(fake_bin) + os.pathsep + os.environ["PATH"]}
        rc = subprocess.run(["/bin/bash", "-c", command], input=payload, env=env).returncode
        if rc == 0 and mode == "superseded-upload" and "incoming-" in command:
            s["newer_request"] = True
            save()
        sys.exit(rc)
    if s["state"] != "Available":
        print("SSH attempted before machine is Available", file=sys.stderr)
        sys.exit(1)
    if mode == "tunnel-failed" and "RUNTIME_OK" in a[-1]:
        sys.exit(1)
    if mode == "tunnel-transient" and "RUNTIME_OK" in a[-1]:
        if not s.get("first_handshake_failed"):
            s["first_handshake_failed"] = True
            save()
            sys.exit(1)
    if "RUNTIME_OK" in a[-1]:
        print("RUNTIME_MISMATCH" if mode == "identity-mismatch" else "RUNTIME_OK")
    elif " verify-https " in a[-1]:
        if mode == "https-failed":
            sys.exit(1)
        if mode in ("bundle-transfer", "cached-restart") and not s.get("deployed"):
            sys.exit(1)
        print("/preview/p5-"+"1"*40+"-"+"a"*32)
    elif " check " in a[-1]:
        if mode in ("bundle-transfer", "bundle-corrupt") and not s.get("deployed"):
            sys.exit(1)
        if mode == "probe-corrupt":
            sys.exit(1)
        print("/preview/p5-"+"1"*40+"-"+"a"*32)
    elif " cached " in a[-1] and mode in ("probe-corrupt", "bundle-transfer", "bundle-corrupt"):
        sys.exit(1)
    elif " publish " in a[-1]:
        s["deployed"] = True
        save()
        print("/preview/p5-"+"1"*40+"-"+"a"*32)
elif a[:2] == ["codespace","stop"]:
    if mode == "stop-denied":
        print("HTTP 403", file=sys.stderr)
        sys.exit(1)
    s["state"] = "Shutdown"
    save()
elif a[:2] == ["codespace","cp"]:
    print("SCP destination quoting regression", file=sys.stderr)
    sys.exit(1)
elif a[:2] == ["codespace","ports"]:
    pass
else:
    sys.exit(9)
'''

@unittest.skipUnless(sys.platform.startswith("linux") and shutil.which("jq"), "Linux and jq required")
class PreviewControlsTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)
        gh = self.directory / "gh"
        gh.write_text(MOCK)
        gh.chmod(0o755)
        docker = self.directory / "docker"
        docker.write_text('#!/bin/sh\n[ "$MOCK_IMAGE_MISSING" != 1 ]\n')
        docker.chmod(0o755)
        sleep = self.directory / "sleep"
        sleep.write_text("#!/bin/sh\nexit 0\n")
        sleep.chmod(0o755)
        self.log = self.directory / "log"
        self.output = self.directory / "output"
        self.archive = self.directory / "input.tar.gz"
        self.archive.write_bytes(bytes(range(256)) * 1024)
        self.state = self.directory / "state"
        self.env = os.environ | {
            "PATH": str(self.directory) + os.pathsep + os.environ["PATH"],
            "GITHUB_REPOSITORY": "owner/repo",
            "GITHUB_REPOSITORY_OWNER": "owner",
            "GITHUB_OUTPUT": str(self.output),
            "GITHUB_RUN_ID": "123",
            "GITHUB_RUN_NUMBER": "10",
            "GITHUB_RUN_ATTEMPT": "1",
            "RUNNER_TEMP": str(self.directory),
            "GH_TOKEN": "ghp_fake-test-token",
            "PREVIEW_CONTROL_TOKEN": "fake-control-token",
            "MOCK_LOG": str(self.log),
            "MOCK_STATE": str(self.state),
            "PREVIEW_SHA": SHA,
            "PREVIEW_PR": "5",
            "PREVIEW_EFFECTIVE_SHA": SHA,
            "PREVIEW_SOURCE_TREE": TREE,
            "PREVIEW_BACKEND_KEY": "4"*64,
            "PREVIEW_WEB_KEY": "7"*64,
            "PREVIEW_ARCHIVE": str(self.archive),
            "PREVIEW_DEFAULT_BRANCH": "main",
        }

    def run_script(self, name, mode, *args, **env):
        self.output.unlink(missing_ok=True)
        return subprocess.run(
            ["bash", str(ROOT / "scripts" / name), *args],
            env=self.env | {"MOCK_MODE": mode} | env,
            text=True, capture_output=True, timeout=30
        )

    def commands(self):
        return [json.loads(line) for line in self.log.read_text().splitlines()] if self.log.exists() else []

    def succeeded(self, result):
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_exact_ci_tree_reuses_artifact_without_compiling(self):
        self.succeeded(self.run_script("preview-prepare.sh", "exact", "resolve"))
        self.assertIn("cached=true", self.output.read_text())
        self.assertIn("source=normal-ci", self.output.read_text())
        with tarfile.open(self.directory / "preview.tar.gz", "r:gz") as archive:
            self.assertEqual(SHA, archive.extractfile("./head").read().decode().strip())
            self.assertEqual(b"jar", archive.extractfile("./app.jar").read())
            self.assertEqual(b"production-v1\n", archive.extractfile("./web/preview-web-mode.txt").read())

    def test_waits_for_upload_only_after_exact_build_and_reuses_bundle(self):
        result = self.run_script("preview-prepare.sh", "wait-hit", "resolve")
        self.succeeded(result)
        self.assertIn("source=normal-ci", self.output.read_text())
        self.assertIn("up to 60s", result.stdout)
        self.assertEqual(2, sum("/actions/runs/42/artifacts?" in x for c in self.commands() for x in c))
        self.assertEqual(2, sum("web-e2e-revision" in c for c in self.commands()))

    def test_does_not_wait_with_an_already_woken_codespace(self):
        result = self.run_script("preview-prepare.sh", "wait-hit", "resolve", PREVIEW_SKIP_CI_WAIT="true")
        self.succeeded(result)
        self.assertIn("cached=false", self.output.read_text())
        self.assertNotIn("up to 60s", result.stdout)

    def test_wait_is_bounded_even_if_artifacts_never_appear(self):
        result = self.run_script("preview-prepare.sh", "wait-timeout", "resolve")
        self.succeeded(result)
        self.assertIn("cached=false", self.output.read_text())
        self.assertIn("did not finish publishing", result.stdout)
        self.assertEqual(6, sum("/actions/runs/42/artifacts?" in x for c in self.commands() for x in c))
        self.assertFalse((self.directory / "preview.tar.gz").exists())

    def test_does_not_wait_for_cold_queued_or_unproven_builds(self):
        for mode in ("wait-queued", "wait-still-building", "wait-no-manifest", "wait-failed-upload", "different"):
            with self.subTest(mode=mode):
                self.log.unlink(missing_ok=True)
                result = self.run_script("preview-prepare.sh", mode, "resolve")
                self.succeeded(result)
                self.assertIn("cached=false", self.output.read_text())
                self.assertNotIn("up to 60s", result.stdout)
                self.assertFalse(any("/actions/runs/42/artifacts?" in x for c in self.commands() for x in c))

    def test_stops_waiting_if_bundle_job_fails(self):
        result = self.run_script("preview-prepare.sh", "wait-job-failed", "resolve")
        self.succeeded(result)
        self.assertIn("cached=false", self.output.read_text())
        self.assertEqual(1, sum("/actions/runs/42/artifacts?" in x for c in self.commands() for x in c))

    def test_rechecks_exact_tree_after_wait_before_reusing(self):
        result = self.run_script("preview-prepare.sh", "wait-revision-replaced", "resolve")
        self.succeeded(result)
        self.assertIn("cached=false", self.output.read_text())
        self.assertFalse((self.directory / "preview.tar.gz").exists())

    def test_development_ci_artifact_is_not_reused(self):
        self.succeeded(self.run_script("preview-prepare.sh", "development-artifact", "resolve"))
        self.assertIn("cached=false", self.output.read_text())
        self.assertFalse((self.directory / "preview.tar.gz").exists())

    def test_different_merge_tree_is_not_reused(self):
        self.succeeded(self.run_script("preview-prepare.sh", "different", "resolve"))
        self.assertIn("cached=false", self.output.read_text())
        self.assertFalse((self.directory / "preview.tar.gz").exists())
        self.assertFalse(any("web-e2e-backend-jar" in command for command in self.commands()))

    def test_old_branch_uses_verified_test_merge(self):
        self.succeeded(self.run_script("preview-prepare.sh", "old-branch", "metadata", PREVIEW_BASE_SHA=BASE))
        self.assertIn("sha="+MERGE, self.output.read_text())
        self.assertRegex(self.output.read_text(), r"backend_key=[0-9a-f]{64}")
        self.assertRegex(self.output.read_text(), r"web_key=[0-9a-f]{64}")

    def test_wrong_merge_parents_or_conflict_without_contract_fail_closed(self):
        for mode in ("wrong-parents", "conflict"):
            self.assertNotEqual(0, self.run_script("preview-prepare.sh", mode, "metadata", PREVIEW_BASE_SHA=BASE).returncode)

    def test_backend_component_is_restored_independently(self):
        self.succeeded(self.run_script("preview-prepare.sh", "components", "components"))
        self.assertIn("backend=true", self.output.read_text())
        self.assertIn("web=false", self.output.read_text())
        self.assertTrue((self.directory/"preview-components/backend/backend-test.jar").is_file())

    def test_stop_never_creates_or_builds(self):
        self.succeeded(self.run_script("preview-launch.sh", "stop", PREVIEW_MODE="preview-stop"))
        self.assertTrue(any("user/codespaces/tv-managed/stop" in command for command in self.commands()))
        self.assertFalse(any(command[:2] == ["codespace", "ssh"] or ("POST" in command and "repos/owner/repo/codespaces" in command) for command in self.commands()))
        self.assertTrue(any("repos/owner/repo/actions/runs/122/cancel" in c for c in self.commands()))

    def test_stop_refuses_unrelated_codespace(self):
        self.assertNotEqual(0, self.run_script("preview-launch.sh", "invalid", PREVIEW_MODE="preview-stop").returncode)
        self.assertFalse(any("user/codespaces/tv-managed/stop" in command for command in self.commands()))

    def test_stop_of_shutdown_machine_does_not_wake_it(self):
        self.succeeded(self.run_script("preview-launch.sh", "shutdown", PREVIEW_MODE="preview-stop"))
        self.assertFalse(any(command[0] == "codespace" for command in self.commands()))

    def test_launch_rejects_old_timeout_before_ssh(self):
        self.assertNotEqual(0, self.run_script("preview-launch.sh", "old-timeout", PREVIEW_MODE="preview").returncode)
        self.assertFalse(any(command[:2] in (["codespace", "ssh"], ["codespace", "cp"]) for command in self.commands()))
        self.assertTrue(any("user/codespaces/tv-managed/stop" in command for command in self.commands()))

    def test_running_exact_revision_skips_bundle_transfer_and_records_lease(self):
        self.succeeded(self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview"))
        self.assertIn("url=https://tv-managed-8081.app.github.dev/preview/p5-"+SHA+"-"+"a"*32+"/", self.output.read_text())
        self.assertRegex(self.output.read_text(), r"expires_at=\d+")
        self.assertIn("codespace=tv-managed", self.output.read_text())
        self.assertIn("marker="+MARKER, self.output.read_text())
        self.assertEqual(MARKER, json.loads(self.state.read_text())["display_name"])
        self.assertTrue(any("repos/owner/repo/actions/runs/122/cancel" in c for c in self.commands()))
        transfers = [c for c in self.commands() if c[:2] == ["codespace","ssh"] and "mktemp" in c[-1]]
        self.assertEqual(1, len(transfers))
        self.assertFalse(any(c[:2] == ["codespace","cp"] for c in self.commands()))
        script = self.directory / "remote" / "tripventory-preview-runtime-123-1.sh"
        self.assertEqual((ROOT / "scripts" / "preview-runtime.sh").read_bytes(), script.read_bytes())
        self.assertEqual(0o600, script.stat().st_mode & 0o777)
        self.assertFalse(list(script.parent.glob("*.part.*")))
        self.assertEqual(3, len([c for c in self.commands() if c[:2] == ["codespace", "ssh"]]))
        self.assertFalse(any(c[:3] == ["codespace", "ports", "visibility"] for c in self.commands()))

    def test_cached_restart_batches_deploy_and_readiness_without_archive(self):
        self.succeeded(self.run_script("preview-launch.sh", "cached-restart", PREVIEW_MODE="preview"))
        self.assertTrue(json.loads(self.state.read_text())["deployed"])
        self.assertEqual(1, len([c for c in self.commands() if c[:2] == ["codespace", "ssh"] and "mktemp" in c[-1]]))
        self.assertEqual(4, len([c for c in self.commands() if c[:2] == ["codespace", "ssh"]]))
        self.assertIn("url=", self.output.read_text())

    def test_superseded_during_archive_upload_never_starts_app(self):
        result = self.run_script("preview-launch.sh", "superseded-upload", PREVIEW_MODE="preview")
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(any(" publish " in c[-1] for c in self.commands()))
        self.assertFalse(self.output.exists() and "url=" in self.output.read_text())
        self.assertTrue(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))

    def test_identity_mismatch_never_uploads(self):
        result = self.run_script("preview-launch.sh", "identity-mismatch", PREVIEW_MODE="preview")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("runtime image/user verification failed", result.stderr)
        self.assertFalse(any("mktemp" in c[-1] for c in self.commands()))

    def test_private_https_failure_never_publishes_url(self):
        result = self.run_script("preview-launch.sh", "https-failed", PREVIEW_MODE="preview")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("Private HTTPS verification failed", result.stderr)
        self.assertFalse(self.output.exists() and "url=" in self.output.read_text())
        self.assertTrue(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))

    def test_report_rechecks_request_after_comment_lookup(self):
        env = dict(GITHUB_SERVER_URL="https://github.com", LABEL="preview", STOP_RESULT="skipped",
                   SHA=SHA, URL="https://tv-managed-8081.app.github.dev/preview/",
                   SOURCE="Codespace disk", EXPIRES_AT="2000000000", CODESPACE="tv-managed")
        self.succeeded(self.run_script("preview-report.sh", "exact", MOCK_REPORT_SUPERSEDED="1", **env))
        self.assertFalse(any("repos/owner/repo/issues/comments/91" in c for c in self.commands()))
        self.state.unlink()
        self.succeeded(self.run_script("preview-report.sh", "exact", **env))
        self.assertIn("Open Preview", json.loads(self.state.read_text())["comment_body"])

    def test_invalid_inspection_result_fails_closed(self):
        result = self.run_script("preview-launch.sh", "invalid-inspect", PREVIEW_MODE="preview")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("Unexpected runtime inspection result", result.stderr)
        self.assertFalse(self.output.exists() and "url=" in self.output.read_text())
        self.assertTrue(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))

    def test_runtime_inspect_reports_missing_then_exact_cached_bundle(self):
        home = self.directory / "runtime-home"
        args = ["bash", str(ROOT / "scripts" / "preview-runtime.sh"), "inspect", "5", SHA, "4"*64]
        env = self.env | {"TRIPVENTORY_PREVIEW_HOME": str(home)}
        def inspect():
            result = subprocess.run(args, env=env, text=True, capture_output=True, timeout=5)
            self.succeeded(result)
            return result.stdout.strip()
        self.assertEqual("MISS", inspect())
        bundle = home / "bundle"
        (bundle / "web").mkdir(parents=True)
        for path, content in (("app.jar", "jar"), ("web/index.html", "html"), ("web/composeApp.js", "js"), ("head", SHA), ("backend-key", "4"*64)):
            (bundle / path).write_text(content)
        self.assertEqual("MISS", inspect())
        (bundle / "web/preview-web-mode.txt").write_text("production-v1")
        self.assertEqual("CACHED", inspect())
        (bundle / "head").write_text("0"*40)
        self.assertEqual("MISS", inspect())

    def test_runtime_private_https_checks_actual_route_and_revision(self):
        home = self.directory / "runtime-home"
        home.mkdir()
        scope = "/preview/p5-" + SHA + "-" + "a"*32
        (home / "scope").write_text(scope)
        (home / "ready").write_text("5:" + SHA + ":" + "4"*64 + ":production-v1")
        curl = self.directory / "curl"
        curl.write_text("""#!/usr/bin/env python3
import sys, os, json
from pathlib import Path
a = sys.argv[1:]
url = a[-1]
doc = json.dumps({"branch": "PR #5", "revision": "1"*40})
if url.startswith("https://"):
    assert a[0] == "-q" and "--header" in a and a[a.index("--header")+1] == "@-"
    assert "--location" not in a and "-L" not in a
    header = sys.stdin.read()
    assert "ghu_test_session" not in a and "ghp_fake-test-token" not in a
    assert "GITHUB_TOKEN" not in os.environ
    assert "session_token" not in os.environ and "ambient_token" not in os.environ
    mode = os.environ.get("HTTPS_TEST", "ok")
    if mode == "rotate" and header == "X-Github-Token: ghu_stale_session\\n":
        import base64
        Path(os.environ["SESSION_ENV_FIXTURE"]).write_text(
            "GITHUB_TOKEN=" + base64.b64encode(b"ghu_test_session").decode())
        print("401", end="")
        sys.exit(0)
    assert header == "X-Github-Token: ghu_test_session\\n"
    if mode == "transport":
        sys.exit(28)
    body = doc if url.endswith("/api/v1/dev/status") else "<script src='composeApp.js'></script>"
    if mode == "wrong-revision" and url.endswith("/api/v1/dev/status"):
        body = json.dumps({"branch": "PR #5", "revision": "0"*40})
    Path(a[a.index("--output")+1]).write_text(body)
    if mode == "wrong-page":
        Path(a[a.index("--output")+1]).write_text("not the app")
    print(mode if mode in ("302", "401", "403", "404", "503") else "200", end="")
elif url.endswith("/api/v1/dev/status"):
    print(doc)
else:
    print("OK")
""")
        curl.chmod(0o755)
        # Simulate the agent's shared environment file without reading any real credentials.
        session_env = self.directory / "session-env"
        runtime = self.directory / "preview-runtime.sh"
        runtime.write_text((ROOT / "scripts" / "preview-runtime.sh").read_text().replace(
            "/workspaces/.codespaces/shared/.env-secrets", str(session_env)))
        args = ["bash", str(runtime), "verify-https", "5", SHA, "4"*64,
                "https://tv-managed-8081.app.github.dev"]
        env = self.env | {"TRIPVENTORY_PREVIEW_HOME": str(home), "GITHUB_TOKEN": "ghu_test_session"}
        diagnostics = {"302": "unexpected redirect", "401": "authentication/authorization",
                       "403": "authentication/authorization", "404": "route not found",
                       "503": "upstream/server error", "transport": "curl exit 28",
                       "wrong-page": "expected application page missing",
                       "wrong-revision": "unexpected application revision"}
        for mode in ("ok", *diagnostics):
            result = subprocess.run(args, env=env | {"HTTPS_TEST": mode}, text=True, capture_output=True, timeout=5)
            if mode == "ok":
                self.succeeded(result)
                self.assertEqual(scope, result.stdout.strip())
            else:
                self.assertNotEqual(0, result.returncode)
                self.assertEqual("", result.stdout)
                self.assertIn(diagnostics[mode], result.stderr)
            self.assertNotIn("ghu_test_session", result.stdout + result.stderr)
            self.assertFalse(list(home.glob("https.*")))
        result = subprocess.run(args, env=env | {"GITHUB_TOKEN": ""}, text=True, capture_output=True, timeout=5)
        self.assertNotEqual(0, result.returncode)
        self.assertIn("session GITHUB_TOKEN is unavailable", result.stderr)

        encoded = base64.b64encode(b"ghu_test_session").decode()
        # A non-login SSH session has no ambient token. A stale ambient token
        # must also not override the fresh token supplied by the agent.
        session_env.write_text("OTHER_SECRET=not-a-token\nGITHUB_TOKEN=" + encoded)
        for ambient in ("", "ghu_stale_session"):
            result = subprocess.run(args, env=env | {"GITHUB_TOKEN": ambient},
                                    text=True, capture_output=True, timeout=5)
            self.succeeded(result)
            self.assertEqual(scope, result.stdout.strip())
            self.assertNotIn("ghu_test_session", result.stdout + result.stderr)
        # A stale agent token is replaced between the first and second HTTPS attempts.
        # This token deliberately has Base64 padding (including without final newline).
        stale_encoded = base64.b64encode(b"ghu_stale_session").decode()
        self.assertTrue(stale_encoded.endswith("="))
        session_env.write_text("GITHUB_TOKEN=" + stale_encoded)
        result = subprocess.run(args, env=env | {"GITHUB_TOKEN": "", "HTTPS_TEST": "rotate",
                                                "SESSION_ENV_FIXTURE": str(session_env)},
                                text=True, capture_output=True, timeout=5)
        self.succeeded(result)
        self.assertEqual(scope, result.stdout.strip())
        self.assertIn("HTTP 401", result.stderr)
        self.assertNotIn("ghu_stale_session", result.stdout + result.stderr)

        # Missing entry, missing credentials and unusable file are distinct.
        session_env.write_text("OTHER_SECRET=not-a-token")
        self.succeeded(subprocess.run(args, env=env, text=True, capture_output=True, timeout=5))
        result = subprocess.run(args, env=env | {"GITHUB_TOKEN": ""}, text=True,
                                capture_output=True, timeout=5)
        self.assertNotEqual(0, result.returncode)
        self.assertIn("source: environment", result.stderr)
        session_env.chmod(0)
        try:
            if not os.access(session_env, os.R_OK):
                result = subprocess.run(args, env=env, text=True, capture_output=True, timeout=5)
                self.succeeded(result)
                self.assertIn("not a readable regular file", result.stderr)
        finally:
            session_env.chmod(0o600)
        session_env.unlink()
        session_env.mkdir()
        result = subprocess.run(args, env=env, text=True, capture_output=True, timeout=5)
        self.succeeded(result)
        self.assertIn("not a readable regular file", result.stderr)
        result = subprocess.run(args, env=env | {"GITHUB_TOKEN": ""}, text=True,
                                capture_output=True, timeout=5)
        self.assertNotEqual(0, result.returncode)
        self.assertEqual("", result.stdout)
        session_env.rmdir()

        for content in (
            "GITHUB_TOKEN=invalid!",
            "GITHUB_TOKEN=" + encoded + "\nGITHUB_TOKEN=" + encoded,
            "GITHUB_TOKEN=" + base64.b64encode(b"ghp_fake-test-token").decode(),
            "GITHUB_TOKEN=" + base64.b64encode(b"ghu_test_session\n").decode(),
            "GITHUB_TOKEN=",
        ):
            session_env.write_text(content)
            result = subprocess.run(args, env=env, text=True, capture_output=True, timeout=5)
            self.assertNotEqual(0, result.returncode)
            self.assertEqual("", result.stdout)
            self.assertNotIn("ghu_test_session", result.stderr)
            self.assertNotIn("ghp_fake-test-token", result.stderr)
        session_env.unlink()
        result = subprocess.run(args, env=env | {"GITHUB_TOKEN": "ghp_fake-test-token"},
                                text=True, capture_output=True, timeout=5)
        self.assertNotEqual(0, result.returncode)
        self.assertEqual("", result.stdout)
        self.assertNotIn("ghp_fake-test-token", result.stderr)

    def test_binary_bundle_upload_is_byte_exact_and_uses_no_scp(self):
        self.succeeded(self.run_script("preview-launch.sh", "bundle-transfer", PREVIEW_MODE="preview"))
        self.assertEqual(self.archive.read_bytes(), (self.directory / "remote" / "incoming-123-1.tar.gz").read_bytes())
        self.assertFalse(any(c[:2] == ["codespace", "cp"] for c in self.commands()))
        self.assertTrue(json.loads(self.state.read_text())["deployed"])
        self.assertEqual(5, len([c for c in self.commands() if c[:2] == ["codespace", "ssh"]]))
        self.assertFalse(any(c[:3] == ["codespace", "ports", "visibility"] for c in self.commands()))
        self.assertIn("url=", self.output.read_text())

    def test_corrupted_transfer_never_deploys_or_publishes_url(self):
        for mode, target in (("transfer-corrupt", "tripventory-preview-runtime-123-1.sh"), ("bundle-corrupt", "incoming-123-1.tar.gz")):
            with self.subTest(mode=mode):
                self.log.unlink(missing_ok=True)
                self.state.unlink(missing_ok=True)
                result = self.run_script("preview-launch.sh", mode, PREVIEW_MODE="preview")
                self.assertNotEqual(0, result.returncode)
                self.assertIn("SSH transfer or integrity verification failed", result.stderr)
                remote = self.directory / "remote"
                self.assertFalse((remote / target).exists())
                self.assertFalse(list(remote.glob("*.part.*")))
                self.assertFalse(json.loads(self.state.read_text()).get("deployed", False))
                self.assertFalse(self.output.exists() and "url=" in self.output.read_text())
                self.assertTrue(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))

    def test_disk_probe_same_revision_needs_no_archive(self):
        self.succeeded(self.run_script("preview-launch.sh", "probe-hit", PREVIEW_MODE="preview-probe", PREVIEW_ARCHIVE=""))
        self.assertIn("url=", self.output.read_text())
        self.assertFalse(any(str(self.archive) in c for c in self.commands()))

    def test_disk_probe_different_revision_does_not_wake_machine(self):
        self.succeeded(self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview-probe"))
        self.assertIn("miss=true", self.output.read_text())
        self.assertFalse(any(c[0] == "codespace" for c in self.commands()))

    def test_disk_probe_miss_keeps_machine_warm_for_cached_artifact(self):
        self.succeeded(self.run_script("preview-launch.sh", "probe-corrupt", PREVIEW_MODE="preview-probe"))
        self.assertIn("miss=true", self.output.read_text())
        self.assertIn("probe_active=true", self.output.read_text())
        self.assertFalse(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))
        self.succeeded(self.run_script("preview-launch.sh", "bundle-transfer", PREVIEW_MODE="preview"))
        self.assertIn("url=", self.output.read_text())
        self.assertFalse(any("user/codespaces/tv-managed/start" in c or "user/codespaces/tv-managed/stop" in c for c in self.commands()))

    def test_disk_probe_miss_stops_before_slow_build_when_requested(self):
        self.succeeded(self.run_script("preview-launch.sh", "probe-corrupt", PREVIEW_MODE="preview-probe"))
        self.succeeded(self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview-stop"))
        self.assertTrue(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))

    def test_async_stop_followed_by_deploy_restarts_once_after_shutdown(self):
        self.succeeded(self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview-stop", MOCK_ASYNC_STOP="1"))
        self.assertEqual("ShuttingDown", json.loads(self.state.read_text())["state"])
        self.log.unlink()
        result = self.run_script("preview-launch.sh", "bundle-transfer", PREVIEW_MODE="preview")
        self.succeeded(result)
        self.assertIn("Codespace state: ShuttingDown", result.stderr)
        self.assertIn("Codespace state: Shutdown", result.stderr)
        self.assertIn("Codespace state: Queued", result.stderr)
        self.assertIn("Codespace state: Available", result.stderr)
        starts = [c for c in self.commands() if "user/codespaces/tv-managed/start" in c]
        self.assertEqual(1, len(starts))
        self.assertIn("url=", self.output.read_text())

    def test_start_denied_fails_without_ssh_or_url(self):
        result = self.run_script("preview-launch.sh", "shutdown", PREVIEW_MODE="preview", MOCK_START_DENIED="1")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("GitHub refused to restart", result.stderr)
        self.assertFalse(any(c[:2] == ["codespace", "ssh"] for c in self.commands()))
        self.assertFalse(self.output.exists() and "url=" in self.output.read_text())

    def test_old_request_cannot_launch_or_stop_after_newer_request(self):
        for mode in ("preview", "preview-stop", "preview-probe"):
            self.succeeded(self.run_script("preview-launch.sh", "exact", PREVIEW_MODE=mode, MOCK_LATEST="11"))
            self.assertIn("superseded=true", self.output.read_text())
        self.assertFalse(any(c[0] == "codespace" for c in self.commands()))

    def test_rerun_attempt_cannot_override_newer_attempt(self):
        self.succeeded(self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview-stop", MOCK_ATTEMPT="2"))
        self.assertIn("superseded=true", self.output.read_text())
        self.assertFalse(any(c[0] == "codespace" for c in self.commands()))

    def test_old_lease_cannot_stop_restarted_preview(self):
        self.succeeded(self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview"))
        self.log.unlink()
        self.succeeded(self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview-expire",
            PREVIEW_EXPECTED_CODESPACE="tv-managed", PREVIEW_EXPECTED_MARKER="TV Preview 122.1 "+SHA[:12]))
        self.assertFalse(any(c[0] == "codespace" for c in self.commands()))
        self.succeeded(self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview-expire",
            PREVIEW_EXPECTED_CODESPACE="tv-managed", PREVIEW_EXPECTED_MARKER=MARKER))
        self.assertTrue(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))
        self.assertFalse(any(c[:2] == ["codespace","ssh"] for c in self.commands()))

    def test_legacy_machine_requires_explicit_migration_but_can_stop(self):
        result = self.run_script("preview-launch.sh", "legacy", PREVIEW_MODE="preview")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("Legacy managed Codespace", result.stderr)
        self.assertFalse(any(c[:2] == ["codespace", "ssh"] for c in self.commands()))
        self.succeeded(self.run_script("preview-launch.sh", "legacy", PREVIEW_MODE="preview-stop"))

    def test_failed_provisioning_never_attempts_ssh_and_cleans_up(self):
        result = self.run_script("preview-launch.sh", "failed", PREVIEW_MODE="preview")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("Codespace entered Failed", result.stderr)
        self.assertFalse(any(c[:2] == ["codespace", "ssh"] for c in self.commands()))
        self.assertTrue(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))

    def test_stop_denied_is_not_reported_as_success(self):
        result = self.run_script("preview-launch.sh", "stop-denied", PREVIEW_MODE="preview-stop")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("Stop it manually", result.stderr)

    def test_missing_image_prevents_allocating_codespace(self):
        result = self.run_script("preview-launch.sh", "absent", PREVIEW_MODE="preview", MOCK_IMAGE_MISSING="1")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("no Codespace was allocated", result.stderr)
        self.assertFalse(any("repos/owner/repo/codespaces" in c and "POST" in c for c in self.commands()))

    def test_fresh_machine_uses_prebuilt_config_and_private_port(self):
        self.succeeded(self.run_script("preview-launch.sh", "absent", PREVIEW_MODE="preview"))
        creates = [c for c in self.commands() if "repos/owner/repo/codespaces" in c and "POST" in c]
        self.assertEqual(1, len(creates))
        self.assertIn("machine=basicLinux32gb", creates[0])
        self.assertFalse(any(any("/codespaces/machines" in arg for arg in c) for c in self.commands()))
        self.assertIn("devcontainer_path=.devcontainer/preview-cached/devcontainer.json", creates[0])
        self.assertIn("idle_timeout_minutes=5", creates[0])
        self.assertIn("url=https://tv-managed-8081.app.github.dev/", self.output.read_text())

    def test_machine_creation_failure_never_falls_back_to_larger_machine(self):
        result = self.run_script("preview-launch.sh", "absent", PREVIEW_MODE="preview", MOCK_CREATE_DENIED="1")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("No fallback to a larger machine", result.stderr)
        creates = [c for c in self.commands() if "repos/owner/repo/codespaces" in c and "POST" in c]
        self.assertEqual(1, len(creates))
        self.assertIn("machine=basicLinux32gb", creates[0])
        self.assertFalse(any(c[:2] == ["codespace", "ssh"] for c in self.commands()))

    def test_fine_grained_token_never_contacts_codespaces(self):
        result = self.run_script("preview-launch.sh", "absent", PREVIEW_MODE="preview", GH_TOKEN="github_pat_fake")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("fine-grained", result.stderr)
        self.assertFalse(any(any("/codespaces" in arg for arg in c) for c in self.commands()))

    def test_classic_token_requires_full_codespace_scope(self):
        result = self.run_script("preview-launch.sh", "absent", PREVIEW_MODE="preview", MOCK_SCOPES="codespace:secrets, public_repo")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("full codespace scope", result.stderr)
        self.assertFalse(any(any("/codespaces" in arg for arg in c) for c in self.commands()))

    def test_classic_token_must_belong_to_owner(self):
        result = self.run_script("preview-launch.sh", "absent", PREVIEW_MODE="preview", MOCK_TOKEN_OWNER="other")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("does not belong", result.stderr)
        self.assertFalse(any(any("/codespaces" in arg for arg in c) for c in self.commands()))

    def test_standalone_token_check_does_not_allocate_or_wake(self):
        self.succeeded(self.run_script("preview-auth.sh", "exact", MOCK_SCOPES="public_repo, codespace"))
        self.assertFalse(any("POST" in c or c[0] == "codespace" for c in self.commands()))

    def test_transient_tunnel_failure_retries_same_machine(self):
        self.succeeded(self.run_script("preview-launch.sh", "tunnel-transient", PREVIEW_MODE="preview"))
        attempts = [c for c in self.commands() if c[:2] == ["codespace", "ssh"] and "RUNTIME_OK" in c[-1]]
        self.assertEqual(2, len(attempts))
        self.assertFalse(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))
        self.assertIn("url=", self.output.read_text())

    def test_tunnel_failure_is_distinguished_and_cleanup_attempted(self):
        result = self.run_script("preview-launch.sh", "tunnel-failed", PREVIEW_MODE="preview")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("handshake failed before any Tripventory command", result.stderr)
        self.assertEqual(3, len([c for c in self.commands() if c[:2] == ["codespace", "ssh"] and "RUNTIME_OK" in c[-1]]))
        self.assertIn("HTTP/2.0 500", result.stderr)
        self.assertNotIn("sensitive fake response body", result.stderr + result.stdout)
        self.assertTrue(any("user/codespaces/tv-managed/stop" in c for c in self.commands()))
        self.assertFalse(any(c[:2] == ["codespace", "cp"] for c in self.commands()))

    def test_missing_personal_token_does_not_contact_codespaces(self):
        self.assertNotEqual(0, self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview", GH_TOKEN="").returncode)
        self.assertFalse(self.log.exists())
