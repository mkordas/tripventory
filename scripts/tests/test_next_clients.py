"""Cross-client /next contracts using offline native payloads and synthetic queues."""
from contextlib import redirect_stdout
import io
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

SCRIPTS = Path(__file__).resolve().parents[1]


def hook(payload, *flags):
    return subprocess.run([sys.executable, "-I", str(SCRIPTS / "next-runtime.py"), *flags],
                          input=json.dumps(payload), capture_output=True,
                          text=True, timeout=5, check=True).stdout


class ClientTest(unittest.TestCase):
    def test_entire_catalogue_roundtrips_through_native_formats(self):
        module = runpy.run_path(str(SCRIPTS / "next-runtime.py"))
        context = module["session_context"]
        catalogue = module["known_models"]()
        self.assertIn("gpt-6.1-terra", catalogue)
        self.assertIn("grok-4.7", catalogue)
        for model, efforts in catalogue.items():
            for effort in efforts:
                with self.subTest(model=model, effort=effort):
                    expected = f"model {model}, effort {effort}."
                    codex = dict(hook_event_name="UserPromptSubmit", prompt="kontynuuj",
                                 model=model, reasoning_effort=effort)
                    grok = dict(hook_event_name="sessionStart", model_id=model,
                                model_params=[dict(id="effort", value=effort)])
                    ag = dict(hookEventName="PreInvocation", invocationNum=0, lastUserInput="/next",
                              modelName=model if effort == "fixed" else f"{model}-{effort}")
                    self.assertIn(expected, context(codex, cursor=False))
                    self.assertIn(expected, context(grok, cursor=True))
                    self.assertIn(expected, context(ag, cursor=False, antigravity=True))
                    if model.startswith("claude-"):
                        payload = dict(hook_event_name="PostToolUse", tool_name="Bash",
                                       tool_input=dict(command=module["PROBE"]), model=model,
                                       effort=dict(level=effort))
                        self.assertIn(expected, context(payload, cursor=False, claude=True))

    def test_native_continuations(self):
        for prompt in ("kontynuuj", "Continue!", "$next high", "/next", "@next"):
            out = hook(dict(hook_event_name="UserPromptSubmit", prompt=prompt,
                            model="gpt-6.3-astra", reasoning_effort="high"))
            self.assertIn("gpt-6.3-astra, effort high", out)
            payload = dict(hookEventName="PreInvocation", lastUserInput=prompt, invocationNum=0,
                           modelName="claude-sonnet-5.6-high", conversationId="private")
            response = json.loads(hook(payload, "--antigravity"))
            msg = response["injectSteps"][0]["systemMessage"]["systemMessage"]
            self.assertIn("claude-sonnet, effort high", msg)
            self.assertNotIn("private", msg)
        self.assertEqual({}, json.loads(hook(dict(payload, invocationNum=1), "--antigravity")))
        self.assertEqual({}, json.loads(hook(dict(payload, lastUserInput="unrelated"), "--antigravity")))
        command = "cd tripventory && python3 -I scripts/next-runtime.py --probe"
        result = hook(dict(hook_event_name="postToolUse", tool_name="Shell", tool_input=dict(command=command),
                           model_id="grok-4.7", model_params=[dict(id="effort", value="medium")]), "--cursor")
        self.assertIn("grok-4.7, effort medium", result)

    def test_post_tool_probe_only_handles_its_own_command(self):
        command = "python3 -I scripts/next-runtime.py --probe"
        for flags, fields in (([], dict(model="gpt-6.3-astra", reasoning_effort="high")),
                              (["--claude"], dict(model="claude-opus-5-6[1m]", effort=dict(level="high")))):
            payload = dict(hook_event_name="PostToolUse", tool_name="Bash", tool_input=dict(command=command), **fields)
            msg = json.loads(hook(payload, *flags))["hookSpecificOutput"]["additionalContext"]
            self.assertIn("effort high", msg)
            self.assertNotIn("unknown", msg)
            self.assertEqual({}, json.loads(hook(dict(payload, tool_input={"command": "ls"}), *flags)))
        tool = dict(name="run_command", args={"CommandLine": command})
        payload = dict(hookEventName="PostToolUse", toolCall=tool, modelName="gemini-4-neon-medium")
        self.assertIn("gemini-4-neon, effort medium", json.loads(hook(payload, "--antigravity"))["overwriteResult"])
        tool["args"]["CommandLine"] = "git status"
        self.assertEqual({}, json.loads(hook(payload, "--antigravity")))

    def test_antigravity_hooks_resolve_from_dot_agents(self):
        repo = SCRIPTS.parent
        hooks_path = repo / ".agents" / "hooks.json"
        config = json.loads(hooks_path.read_text(encoding="utf-8"))
        entry = config["tripventory-next"]
        self.assertEqual({"SessionStart", "PreInvocation", "PostToolUse"}, set(entry))
        commands = [h["command"] for event in ("SessionStart", "PreInvocation") for h in entry[event]]
        commands += [h["command"] for group in entry["PostToolUse"] for h in group["hooks"]]
        self.assertTrue(commands)
        for cmd in commands:
            self.assertEqual("python3 -I ../scripts/next-runtime.py --antigravity", cmd)
        payload = json.dumps({"hookEventName": "SessionStart", "modelName": "gemini-4-neon-medium",
                              "conversationId": "private"})
        result = subprocess.run(["sh", "-c", entry["SessionStart"][0]["command"]],
                                cwd=repo / ".agents", input=payload,
                                capture_output=True, text=True, timeout=5, check=True)
        msg = json.loads(result.stdout)["injectSteps"][0]["systemMessage"]["systemMessage"]
        self.assertIn("gemini-4-neon, effort medium", msg)
        self.assertNotIn("private", msg)

    def test_codex_quota_scopes_the_exclusion_and_blocks_stale_claims(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            fixture.write_text("### TV-98765 - Design\n**PLANNED** · High · M · P0 · Depends: none\n"
                               "- **Run:** design · Why: unresolved contract.\n", encoding="utf-8")
            executable = Path(td) / "codex"
            executable.write_text("""#!/usr/bin/env python3
import json
assert json.loads(input())["method"] == "initialize"
print('{"id":1,"result":{}}', flush=True)
assert json.loads(input())["method"] == "initialized"
assert json.loads(input())["method"] == "account/rateLimits/read"
print('{"id":2,"result":{"rateLimits":{"limitId":"codex","rateLimitReachedType":"weekly"}}}', flush=True)
""")
            executable.chmod(0o700)
            env = dict(PATH=td + os.pathsep + os.environ["PATH"], SKIP_GH="1", OPEN_PRS_TEXT="", STATUS_DIR=td,
                       BACKLOG_FILE=str(fixture), TRIPVENTORY_CAPS="vision,render", TRIPVENTORY_CLAIM_MODEL="gpt-6.3-astra",
                       TRIPVENTORY_MODELS="gpt-6.3-astra,grok-4.7", TRIPVENTORY_CODEX_POOL="gpt-6.3-astra",
                       TRIPVENTORY_CLAIM_REASONING_EFFORT="medium")
            dispatch = ["bash", str(SCRIPTS / "backlog-item.sh")]
            baseline = dict(env)
            del baseline["TRIPVENTORY_CODEX_POOL"]
            self.assertEqual("gpt-6.3-astra medium", subprocess.check_output(
                dispatch + ["--run-model", "TV-98765"], env=baseline, text=True, timeout=5).strip())
            for args, code in ((["--run-model", "TV-98765"], 0), (["--claim-metadata", "TV-98765", "--direct"], 4)):
                result = subprocess.run(dispatch + args, env=env, capture_output=True, text=True, timeout=20)
                self.assertEqual(code, result.returncode, result.stderr)
                self.assertIn("Codex pool exhausted", result.stderr)
                self.assertIn("unavailable" if code else "grok-4.7 high", result.stderr if code else result.stdout)
        status = runpy.run_path(str(SCRIPTS / "next-quota.py"))["status"]
        for reset, used, expected in ((10, 100, "unknown"), (20, 100, "exhausted"), (20, 50, "remaining")):
            bucket = dict(limitId="codex", secondary=dict(resetsAt=reset, usedPercent=used))
            self.assertEqual(expected, status(dict(rateLimitsByLimitId=dict(codex=bucket)), 15))

    def test_github_fallback_checks_all_pages_and_draft_identity(self):
        api = runpy.run_path(str(SCRIPTS / "next-github.py"))["run"]
        repo = dict(id=14, full_name="mkordas/tripventory")
        row = dict(number=32, title="TV-12 test", draft=True, base=dict(ref="main", repo=repo),
                   head=dict(ref="tv-12-test", sha="a"*40, repo=repo))
        for mode, prefix in (("open", "#32 TV-12 test tv-12-test"), ("verify", "32\ttv-12-test\t")):
            out = io.StringIO()
            with patch.dict(api.__globals__, request=lambda url: ([row], "page=2" not in url)), redirect_stdout(out):
                api([mode])
            self.assertEqual(2, len(out.getvalue().splitlines()))
            self.assertTrue(out.getvalue().startswith(prefix))
        calls = []

        def fake(path, data, method):
            calls.append((path, data, method))
            return {"html_url": "https://example.invalid/pull/32"}, False

        with patch.dict(api.__globals__, request=fake), patch("sys.stdin", io.StringIO("claim")), redirect_stdout(io.StringIO()):
            api(["draft", "tv-12-test", "title"])
            api(["withdraw", "32"])
        self.assertEqual([("pulls", dict(head="tv-12-test", base="main", title="title", body="claim", draft=True), "POST"),
                          ("pulls/32", {"state": "closed"}, "PATCH")], calls)
        with patch.dict(api.__globals__, request=lambda url: ({"message": "error"}, False)):
            with self.assertRaises(ValueError):
                api(["open"])


if __name__ == "__main__":
    unittest.main()
