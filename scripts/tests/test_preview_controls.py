"""Fast local contract checks for the on-demand preview control scripts (no real Codespaces)."""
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

MOCK = r'''#!/usr/bin/env python3
import json, os, sys
from pathlib import Path
a = sys.argv[1:]
with open(os.environ["MOCK_LOG"], "a") as f:
    f.write(json.dumps(a) + "\n")
mode = os.environ["MOCK_MODE"]
if a[0] == "api":
    path = next(x for x in a[1:] if x.startswith(("repos/", "user/")))
    if "/git/commits/" in path:
        print("2"*40)
    elif "/git/trees/" in path:
        print(json.dumps({"tree": [{"path": p, "sha": "3"*40} for p in
          ["backend", "shared", "gradle", "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew"]]}))
    elif "/contents/" in path:
        pass
    elif "/actions/artifacts?" in path:
        print('{"artifacts":[]}')
    elif "/actions/workflows/ci.yml/runs?" in path:
        print('{"workflow_runs":[{"id":42,"head_repository":{"full_name":"owner/repo"}}]}')
    elif path.startswith("repos/") and "/codespaces?" in path:
        print("tv-managed")
    elif path == "user/codespaces/tv-managed":
        if "--jq" in a:
            print(("10" if mode == "old-timeout" else "5") if a[-1] == ".idle_timeout_minutes" else ("Shutdown" if mode == "shutdown" else "Available"))
        else:
            print(json.dumps({"repository":{"full_name":"owner/repo"},
                "devcontainer_path": ".devcontainer/preview/devcontainer.json" if mode != "invalid" else "other.json",
                "display_name":"Tripventory Preview Lite","machine":{"cpus":2},"idle_timeout_minutes":10 if mode == "old-timeout" else 5}))
    else:
        sys.exit(9)
elif a[:2] == ["run", "download"]:
    name = a[a.index("-n")+1]
    d = Path(a[a.index("-D")+1])
    d.mkdir(parents=True, exist_ok=True)
    if name == "web-e2e-preview-tree":
        (d/"preview-tree.txt").write_text(("2" if mode == "exact" else "9")*40+"\n")
    elif name == "web-e2e-backend-jar":
        (d/"backend-test.jar").write_bytes(b"jar")
    elif name == "web-e2e-wasm-dist":
        (d/"index.html").write_text("<html>")
        (d/"composeApp.js").write_text("bundle")
    else:
        sys.exit(9)
elif a[:2] == ["codespace", "ports"] and "--json" in a:
    print('[{"sourcePort":8081,"visibility":"private","browseUrl":"https://tv-managed-8081.app.github.dev"}]')
elif a[:2] == ["codespace","ssh"]:
    if " check " in a[-1]:
        print("/preview/p5-"+"1"*40+"-"+"a"*32)
elif a[:2] in (["codespace","cp"], ["codespace","stop"], ["codespace","ports"]):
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
        self.log = self.directory / "log"
        self.output = self.directory / "output"
        self.archive = self.directory / "input.tar.gz"
        self.archive.touch()
        self.env = os.environ | {
            "PATH": str(self.directory) + os.pathsep + os.environ["PATH"],
            "GITHUB_REPOSITORY": "owner/repo",
            "GITHUB_REPOSITORY_OWNER": "owner",
            "GITHUB_OUTPUT": str(self.output),
            "GITHUB_RUN_ID": "123",
            "RUNNER_TEMP": str(self.directory),
            "GH_TOKEN": "fake-token-for-mock-only",
            "MOCK_LOG": str(self.log),
            "PREVIEW_SHA": SHA,
            "PREVIEW_PR": "5",
            "PREVIEW_BACKEND_KEY": "4"*64,
            "PREVIEW_ARCHIVE": str(self.archive),
            "PREVIEW_DEFAULT_BRANCH": "main",
        }

    def run_script(self, name, mode, *args, **env):
        return subprocess.run(
            ["bash", str(ROOT / "scripts" / name), *args],
            env=self.env | {"MOCK_MODE": mode} | env,
            text=True, capture_output=True, timeout=30
        )

    def commands(self):
        return [json.loads(line) for line in self.log.read_text().splitlines()]

    def test_exact_ci_tree_reuses_artifact_without_compiling(self):
        result = self.run_script("preview-prepare.sh", "exact", "resolve")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("cached=true", self.output.read_text())
        self.assertIn("source=normal-ci", self.output.read_text())
        with tarfile.open(self.directory / "preview.tar.gz", "r:gz") as archive:
            self.assertEqual(SHA, archive.extractfile("./head").read().decode().strip())
            self.assertEqual(b"jar", archive.extractfile("./app.jar").read())

    def test_different_merge_tree_is_not_reused(self):
        result = self.run_script("preview-prepare.sh", "different", "resolve")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("cached=false", self.output.read_text())
        self.assertFalse((self.directory / "preview.tar.gz").exists())
        self.assertFalse(any("web-e2e-backend-jar" in command for command in self.commands()))

    def test_stop_never_creates_or_builds(self):
        result = self.run_script("preview-launch.sh", "stop", PREVIEW_MODE="preview-stop")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertTrue(any(command[:2] == ["codespace", "stop"] for command in self.commands()))
        self.assertFalse(any(command[:2] == ["codespace", "ssh"] or "-X" in command for command in self.commands()))

    def test_stop_refuses_unrelated_codespace(self):
        result = self.run_script("preview-launch.sh", "invalid", PREVIEW_MODE="preview-stop")
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(any(command[:2] == ["codespace", "stop"] for command in self.commands()))

    def test_stop_of_shutdown_machine_does_not_wake_it(self):
        result = self.run_script("preview-launch.sh", "shutdown", PREVIEW_MODE="preview-stop")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertFalse(any(command[0] == "codespace" for command in self.commands()))

    def test_launch_rejects_old_timeout_before_ssh(self):
        result = self.run_script("preview-launch.sh", "old-timeout", PREVIEW_MODE="preview")
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(any(command[:2] in (["codespace", "ssh"], ["codespace", "cp"]) for command in self.commands()))
        self.assertTrue(any(command[:2] == ["codespace", "stop"] for command in self.commands()))

    def test_running_exact_revision_skips_bundle_transfer(self):
        result = self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("url=https://tv-managed-8081.app.github.dev/preview/p5-"+"1"*40+"-"+"a"*32+"/", self.output.read_text())
        self.assertRegex(self.output.read_text(), r"expires_at=\d+")
        self.assertIn("codespace=tv-managed", self.output.read_text())
        transfers = [command for command in self.commands() if command[:2] == ["codespace", "cp"]]
        self.assertEqual(1, len(transfers), transfers)
        self.assertTrue(any(arg.endswith("/preview-runtime.sh") for arg in transfers[0]))

    def test_missing_personal_token_does_not_contact_codespaces(self):
        result = self.run_script("preview-launch.sh", "exact", PREVIEW_MODE="preview", GH_TOKEN="")
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(self.log.exists())
