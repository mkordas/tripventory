"""A CARTO credentialed preview must never admit a normal PR deployment."""
import os
import shutil
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "preview-main-admission.sh"
SHA = "a" * 40
TREE = "b" * 40
CONTEXT = {
    "GITHUB_EVENT_NAME": "workflow_dispatch",
    "GITHUB_REF": "refs/heads/main",
    "GITHUB_REF_PROTECTED": "true",
    "GITHUB_REPOSITORY_OWNER": "owner",
    "GITHUB_ACTOR": "owner",
    "GITHUB_TRIGGERING_ACTOR": "owner",
    "GITHUB_SHA": SHA,
}


class PreviewMainAdmissionTest(unittest.TestCase):
    def invoke(self, args=(SHA, TREE, SHA, TREE), **context):
        return subprocess.run(
            ["bash", str(SCRIPT), *args],
            env={"PATH": os.defpath, **CONTEXT, **context},
            capture_output=True,
            text=True,
            check=False,
            timeout=5,
        )

    def assert_denied(self, result):
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual("", result.stdout)
        self.assertEqual(
            "Refusing credentialed preview: protected main identity was not established.\n",
            result.stderr,
        )

    def test_only_exact_main_tip_and_tree_is_admitted(self):
        result = self.invoke()
        self.assertEqual((0, "", ""), (result.returncode, result.stdout, result.stderr))
        for args in [
            ("c" * 40, TREE, "c" * 40, TREE),  # main advanced since dispatch
            (SHA, TREE, "c" * 40, TREE),  # same tree on a different commit
            (SHA, TREE, SHA, "c" * 40),  # wrong deployment source tree
            (SHA, "", SHA, ""),  # unknown tree
            ("a", TREE, "a", TREE),  # malformed identity even when equal
            (SHA, TREE, SHA),  # missing deployment tree
        ]:
            with self.subTest(args=args):
                self.assert_denied(self.invoke(args))

    def test_untrusted_or_missing_workflow_context_fails_closed(self):
        for name, value in [
            ("GITHUB_EVENT_NAME", "pull_request_target"),
            ("GITHUB_EVENT_NAME", "pull_request"),
            ("GITHUB_REF", "refs/heads/another-protected-branch"),
            ("GITHUB_REF", "refs/tags/main"),
            ("GITHUB_REF_PROTECTED", "false"),
            ("GITHUB_REF_PROTECTED", ""),
            ("GITHUB_ACTOR", "collaborator"),
            ("GITHUB_TRIGGERING_ACTOR", "collaborator"),
            ("GITHUB_REPOSITORY_OWNER", ""),
            ("GITHUB_SHA", ""),
        ]:
            with self.subTest(name=name, value=value):
                self.assert_denied(self.invoke(**{name: value}))

    def test_preflight_cli_does_not_invoke_git_for_help_or_typo(self):
        bash = shutil.which("bash")
        preflight = SCRIPT.with_name("preview-main-preflight.sh")
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            fake_git = root / "git"
            calls = root / "calls"
            fake_git.write_text('#!/bin/sh\nprintf "%s\n" "$*" >> "$CALLS"\nexit 86\n')
            fake_git.chmod(0o700)
            env = {"PATH": f"{root}{os.pathsep}{os.defpath}", "CALLS": str(calls)}
            for args, code in [(("--help",), 0), (("-h",), 0), (("--typo",), 2), (("--help", "extra"), 2)]:
                with self.subTest(args=args):
                    result = subprocess.run(
                        [bash, str(preflight), *args], env=env, capture_output=True,
                        text=True, check=False, timeout=5,
                    )
                    self.assertEqual(code, result.returncode, result.stderr)
                    self.assertIn("Usage:", result.stdout if code == 0 else result.stderr)
                    self.assertNotIn("admitted", result.stdout)
                    self.assertFalse(calls.exists(), "Informational commands must not call git")

    def test_preflight_fetches_main_and_rejects_stale_dispatch(self):
        def git(cwd, *args):
            return subprocess.run(
                ["git", "-c", "user.name=Preview test", "-c", "user.email=preview@example.invalid", *args],
                cwd=cwd,
                capture_output=True,
                text=True,
                check=True,
                timeout=5,
            ).stdout.strip()

        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            source = root / "source"
            checkout = root / "checkout"
            git(root, "init", "-b", "main", str(source))
            (source / "scripts").mkdir()
            for script in ("preview-main-preflight.sh", "preview-main-admission.sh"):
                shutil.copyfile(SCRIPT.with_name(script), source / "scripts" / script)
            git(source, "add", "scripts")
            git(source, "commit", "-m", "trusted workflow")
            sha = git(source, "rev-parse", "HEAD")
            git(root, "clone", "--no-local", str(source), str(checkout))

            def preflight():
                return subprocess.run(
                    ["bash", "scripts/preview-main-preflight.sh"],
                    cwd=checkout,
                    env={"PATH": os.defpath, **CONTEXT, "GITHUB_SHA": sha},
                    capture_output=True,
                    text=True,
                    check=False,
                    timeout=5,
                )

            current = preflight()
            self.assertEqual(0, current.returncode, current.stderr)
            self.assertIn("CARTO is OFF", current.stdout)
            git(source, "commit", "--allow-empty", "-m", "main advanced")
            self.assert_denied(preflight())
