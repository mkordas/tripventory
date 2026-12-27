"""Exercise the actual local launcher without GitHub, Gradle or Codex."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

LAUNCHER = Path(__file__).resolve().parents[1] / "next-local.zsh"
WORKFLOW = LAUNCHER.with_name("next-workflow.sh")



def isolated_tripventory_env():
    """Prevent the parent launcher policy from contaminating synthetic fixtures."""
    return {key: value for key, value in os.environ.items()
            if not key.startswith("TRIPVENTORY_")}

class PortableWorkflowTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="portable next ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        subprocess.run(["git", "init", "-q", str(self.root)], check=True)
        subprocess.run(["git", "-C", str(self.root), "remote", "add", "origin",
                        "https://github.com/mkordas/tripventory.git"], check=True)
        self.scripts = self.root / "scripts"
        self.scripts.mkdir()
        self.helper = self.scripts / WORKFLOW.name
        shutil.copyfile(WORKFLOW, self.helper)
        self.events = self.root / "events"
        (self.scripts / "next-packet.py").write_text(
            "import os, sys\n"
            "assert os.environ['GH_HOST'] == 'github.com' and os.environ['GH_REPO'] == 'github.com/mkordas/tripventory'\n"
            "assert not any(k in os.environ for k in ('SKIP_GH', 'OPEN_PRS_TEXT', 'BACKLOG_FILE', 'STATUS_DIR', 'MODEL_GUIDE_FILE'))\n"
            "assert os.environ['TRIPVENTORY_MODELS'] == 'glm-5.3'\n"
            "print(' '.join(sys.argv[1:]))\n"
        )
        (self.scripts / "wait-ci.py").write_text(
            "import os, sys\n"
            "assert os.environ['GH_HOST'] == 'github.com' and os.environ['GH_REPO'] == 'github.com/mkordas/tripventory'\n"
            "assert os.environ['GITHUB_REPOSITORY'] == 'mkordas/tripventory'\n"
            "with open(os.environ['EVENTS'], 'a') as f: f.write('wait ' + ' '.join(sys.argv[1:]) + '\\n')\n"
            "if os.environ.get('FAILED_IDS'): print('FAILED_IDS ' + os.environ['FAILED_IDS'])\n"
            "sys.exit(int(os.environ['WAIT_RC']))\n"
        )
        (self.scripts / "ci-failures.sh").write_text('printf "diag %s\\n" "$*" >> "$EVENTS"\nexit 1\n')

    def run_workflow(self, *args, wait=0, failed_ids=""):
        return subprocess.run(
            ["bash", str(self.helper), *args], cwd=self.root.parent,
            env=dict(isolated_tripventory_env(), EVENTS=str(self.events), WAIT_RC=str(wait), FAILED_IDS=failed_ids, SKIP_GH="1",
                     OPEN_PRS_TEXT="fake", BACKLOG_FILE="fake", STATUS_DIR="fake", MODEL_GUIDE_FILE="fake",
                     TRIPVENTORY_MODELS="glm-5.3",
                     GH_HOST="wrong.example", GH_REPO="other/clone", GITHUB_REPOSITORY="other/clone",
                     TMPDIR=str(self.root / "no-temp-dir"),
                     GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1"),
            capture_output=True, text=True, timeout=10,
        )

    def test_plan_passes_one_mode_and_ignores_test_overrides(self):
        tier = self.run_workflow("plan", "med")
        named = self.run_workflow("plan", "--ticket", "TV-27")
        self.assertEqual((0, "--next med"), (tier.returncode, tier.stdout.strip()), tier.stderr)
        self.assertEqual((0, "--ticket TV-27"), (named.returncode, named.stdout.strip()), named.stderr)
        self.assertFalse(self.events.exists())

    def install_real_packet(self):
        # Origin validation belongs to the real packet entry point. Stub only the
        # downstream dispatcher, so this test never reaches GitHub or claims.
        shutil.copyfile(WORKFLOW.with_name("next-packet.py"), self.scripts / "next-packet.py")
        (self.scripts / "backlog-item.sh").write_text(
            'set -eu\n'
            '[[ "$GH_HOST" == github.com && "$GH_REPO" == github.com/mkordas/tripventory ]]\n'
            '[[ -z "${SKIP_GH+x}${OPEN_PRS_TEXT+x}${BACKLOG_FILE+x}${STATUS_DIR+x}${MODEL_GUIDE_FILE+x}" ]]\n'
            'printf "%s\\n" "$*" >> "$EVENTS"\n'
            'printf "### TV-27 - Example\\n"\n'
        )

    def test_fork_cannot_supply_branch_claims_but_named_packet_is_available(self):
        self.install_real_packet()
        subprocess.run(["git", "-C", str(self.root), "remote", "set-url", "origin",
                        "https://github.com/other/tripventory.git"], check=True)
        auto = self.run_workflow("plan", "med")
        self.assertEqual(3, auto.returncode)
        self.assertEqual("", auto.stdout)
        self.assertIn("canonical Tripventory origin", auto.stderr)
        self.assertFalse(self.events.exists(), "Foreign origin must not reach the dispatcher")
        named = self.run_workflow("plan", "--ticket", "TV-27")
        self.assertEqual(0, named.returncode, named.stderr)
        self.assertEqual("### TV-27 - Example", named.stdout.splitlines()[0])
        self.assertEqual(["TV-27"], self.events.read_text().splitlines())

    def test_authenticated_origin_can_plan_without_exposing_or_rewriting_userinfo(self):
        self.install_real_packet()
        url = "https://fixture-user:fixture-password@github.com/mkordas/tripventory.git"
        subprocess.run(["git", "-C", str(self.root), "remote", "set-url", "origin", url], check=True)
        auto = self.run_workflow("plan", "med")
        self.assertEqual(0, auto.returncode, auto.stderr)
        self.assertEqual("### TV-27 - Example", auto.stdout.splitlines()[0])
        self.assertEqual(["--next med"], self.events.read_text().splitlines())
        self.assertNotIn("fixture-user", auto.stdout + auto.stderr)
        self.assertNotIn("fixture-password", auto.stdout + auto.stderr)
        self.assertEqual(url, subprocess.check_output(
            ["git", "-C", str(self.root), "config", "--get", "remote.origin.url"], text=True).strip())

    def test_ci_is_exact_read_only_and_preserves_verdict(self):
        sha = "aB" * 20
        args = f"300 --expect-head {sha.lower()}"
        for rc in (0, 1, 2, 3):
            with self.subTest(rc=rc):
                self.events.unlink(missing_ok=True)
                result = self.run_workflow("ci", "300", sha, wait=rc, failed_ids="50312345678 bad 50312345679 300" if rc == 1 else "")
                self.assertEqual(rc, result.returncode, result.stderr)
                expected = [f"wait {args} --once --summary-only"]
                if rc == 1:
                    expected.extend([
                        f"diag 50312345678 --expect-head {sha.lower()}",
                        f"diag 50312345679 --expect-head {sha.lower()}",
                    ])
                self.assertEqual(expected, self.events.read_text().splitlines())
                if rc == 3:
                    self.assertEqual("STATUS EVIDENCE_UNAVAILABLE", result.stdout.strip())

    def test_ci_failure_without_run_does_not_guess(self):
        sha = "a" * 40
        result = self.run_workflow("ci", "300", sha, wait=1)
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertEqual([f"wait 300 --expect-head {sha} --once --summary-only"], self.events.read_text().splitlines())
        self.assertIn("No failed run ID", result.stdout)

    def test_rejects_claim_and_invalid_input_without_invoking_helpers(self):
        for args in (("claim", "med"), ("plan", "--ticket", "../TV-1"),
                     ("plan", "med", "extra"), ("ci", "300", "ab"), ("ci", "0", "a" * 40)):
            with self.subTest(args=args):
                self.assertEqual(2, self.run_workflow(*args).returncode)
        self.assertFalse(self.events.exists())


@unittest.skipUnless(shutil.which("zsh"), "local launcher requires zsh")
class LocalLauncherTest(unittest.TestCase):
    def test_ticket_owner_lock_blocks_second_writer_before_claim(self):
        lock = self.coord / "owner-TV-27.lock"
        lock.touch()
        holder = subprocess.Popen(
            ["zsh", "-fc", 'zmodload zsh/system; zsystem flock -t 0 -f fd "$1" || exit 1; echo ready; read -r line',
             "holder", str(lock)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
        try:
            self.assertEqual("ready", holder.stdout.readline().strip())
            blocked = self.launch("next", "med")
            self.assertNotEqual(0, blocked.returncode)
            self.assertFalse(any(line.startswith("claim ") for line in self.events()))
        finally:
            holder.communicate("\n", timeout=5)
        self.assertEqual(0, holder.returncode)
        resumed = self.launch("next", "med")
        self.assertEqual(0, resumed.returncode, resumed.stderr)

    def test_preclaim_local_lock_selects_another_ticket_without_model_probe(self):
        lock = self.coord / "owner-TV-27.lock"
        lock.touch()
        holder = subprocess.Popen(
            ["zsh", "-fc", 'zmodload zsh/system; zsystem flock -t 0 -f fd "$1" || exit 1; echo ready; read -r line',
             "holder", str(lock)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
        try:
            self.assertEqual("ready", holder.stdout.readline().strip())
            result = self.launch("next", "med", FALLBACK_TICKET="1")
            self.assertEqual(0, result.returncode, result.stderr + result.stdout)
            self.assertNotIn("claim TV-27", self.events())
            self.assertEqual(1, self.events().count("claim TV-28"))
        finally:
            holder.communicate("\n", timeout=5)

    def test_multiple_busy_tickets_are_excluded_before_planning(self):
        holders = []
        try:
            for ticket in ("TV-27", "TV-28"):
                lock = self.coord / f"owner-{ticket}.lock"
                lock.touch()
                holder = subprocess.Popen(
                    ["zsh", "-fc", 'zmodload zsh/system; zsystem flock -t 0 -f fd "$1" || exit 1; echo ready; read -r line',
                     "holder", str(lock)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
                holders.append(holder)
                self.assertEqual("ready", holder.stdout.readline().strip())
            result = self.launch("next", "med", FALLBACK_TICKET="1")
            self.assertNotEqual(0, result.returncode)
            self.assertFalse(any(line.startswith("claim ") for line in self.events()))
        finally:
            for holder in holders:
                holder.communicate("\n", timeout=5)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.home = Path(self.temp.name).resolve()
        self.repo = self.home / "GitHub/tripventory"
        self.repo.mkdir(parents=True)
        self.log = self.home / "events"
        self.root = self.home / "Library/Application Support/Tripventory CLI/worktrees"
        self.coord = self.root.parent / "coordination"
        self.root.mkdir(parents=True)
        self.coord.mkdir()
        self.git("init", "-q")
        self.git("remote", "add", "origin", "https://github.com/mkordas/tripventory.git")
        self.write(".agents/skills/next/SKILL.md", "# Fixture\n")
        self.write("scripts/next-workflow.sh", LAUNCHER.with_name("next-workflow.sh").read_text())
        self.write("scripts/preflight-push.sh", "# Current helper fixture\n")
        self.write("scripts/next-packet.py",
                   "import os,sys\n"
                   "if os.environ.get('TRIPVENTORY_LOCAL_MODEL_POLICY')=='astra':\n"
                   " assert 'TRIPVENTORY_FIXED_EFFORT' not in os.environ\n"
                   "elif 'gpt-6-luna' in os.environ.get('TRIPVENTORY_MODELS',''):\n"
                   " assert 'TRIPVENTORY_FIXED_EFFORT_MODEL' not in os.environ and 'gemini' not in os.environ['TRIPVENTORY_MODELS']\n"
                   "elif sys.argv[1:2] == ['--next'] and sys.argv[2] in ('low','med'):\n"
                   " assert os.environ['TRIPVENTORY_FIXED_EFFORT']==('medium' if sys.argv[2]=='low' else 'high') and os.environ['TRIPVENTORY_FIXED_EFFORT_MODEL']=='glm-5.3'\n"
                   "elif sys.argv[1:2] == ['--next'] and sys.argv[2] == 'high': assert os.environ['TRIPVENTORY_FIXED_EFFORT']=='xhigh' and os.environ['TRIPVENTORY_FIXED_EFFORT_MODEL']=='gemini-4-neon'\n"
                   "else: assert 'TRIPVENTORY_FIXED_EFFORT' not in os.environ\n"
                   "with open(os.environ['EVENTS'], 'a') as f: f.write('packet ' + ' '.join(sys.argv[1:]) + '\\n')\n"
                   "if os.environ.get('RECORD_CAPS'):\n"
                   " with open(os.environ['EVENTS'], 'a') as f: f.write('plan caps ' + os.environ['TRIPVENTORY_CAPS'] + '\\n')\n"
                   "if os.environ.get('ASSERT_BASE_WEB'):\n"
                   " assert os.environ.get('TRIPVENTORY_ROUTE_BASE_CAPS', os.environ['TRIPVENTORY_CAPS']) == ''\n"
                   "if os.environ.get('NO_TICKET'): sys.exit(1)\n"
                   "if os.environ.get('NO_TICKET_ONCE') and open(os.environ['EVENTS']).read().count('packet ') == 1: sys.exit(1)\n"
                   "skipped=set(os.environ.get('TRIPVENTORY_SKIP_LOCAL_TICKETS','').split(',')) | {os.environ.get('TRIPVENTORY_SKIP_LOCAL_TICKET')}\n"
                   "if os.environ.get('TRIPVENTORY_DEFER_RESEARCH') == '1' or 'TV-27' in skipped:\n"
                   " if 'TV-28' in skipped: sys.exit(1)\n"
                   " if not os.environ.get('FALLBACK_TICKET'): sys.exit(1)\n"
                   " print('### TV-28 - Fallback\\nAcceptance: bounded fixture.'); sys.exit(0)\n"
                   "print('### TV-27 - Example\\nAcceptance: bounded fixture.')\n"
                   "if os.getenv('PACKET_RUN'): print(os.environ['PACKET_RUN'])\n")
        self.write("scripts/backlog-item.sh", """#!/bin/bash
# TRIPVENTORY_ROUTE_BASE_MODEL TRIPVENTORY_ROUTE_RESEARCH_MODEL fixture markers for the mixed-capability dispatcher.
if [[ $1 == --run-route ]]; then
  if [[ $2 == TV-28 ]]; then echo base; exit; fi
  if [[ -n ${RUN_ROUTE:-} ]]; then printf '%s\n' "$RUN_ROUTE"
  elif [[ ${RUN_MODEL:-} == gemini-* ]]; then printf 'visual\n'
  else printf 'base\n'; fi
  exit
fi
if [[ $1 == --run-model ]]; then
  printf 'run-model %s models=%s caps=%s\n' "$2" "$TRIPVENTORY_MODELS" "${TRIPVENTORY_CAPS-unset}" >> "$EVENTS.run"
  [[ -z ${RUN_MODEL_RC:-} ]] || exit "$RUN_MODEL_RC"
  if [[ $2 == TV-28 ]]; then
    if [[ ${TRIPVENTORY_LOCAL_MODEL_POLICY:-} == astra ]]; then echo "gpt-6.3-astra low"
    else echo "glm-5.3 ${TRIPVENTORY_FIXED_EFFORT}"; fi
    exit
  fi
  printf '%s\n' "${RUN_MODEL:-$TRIPVENTORY_MODELS ${TRIPVENTORY_FIXED_EFFORT:-medium}}"
  exit
fi
if [[ $1 == --claimable ]]; then
  printf 'claimable %s caps=%s\n' "$2" "${TRIPVENTORY_CAPS-unset}" >> "$EVENTS"
  if [[ ${PINNED_NEEDS_WEB:-} == 1 && ",$TRIPVENTORY_CAPS," != *,web,* ]]; then exit 4; fi
  exit
fi
if [[ $1 == --claim ]]; then
  printf 'claim %s\n' "$2" >> "$EVENTS"
  if [[ ${RECORD_CAPS:-} == 1 ]]; then
    printf 'claim caps %s\n' "$TRIPVENTORY_CAPS" >> "$EVENTS"
  fi
  printf 'provenance %s:%s:%s:%s:%s\n' "$TRIPVENTORY_CLAIM_AGENT" "$TRIPVENTORY_CLAIM_MODEL" "$TRIPVENTORY_CLAIM_TIER" "$TRIPVENTORY_CLAIM_REASONING_EFFORT" "${TRIPVENTORY_CLAIM_SESSION_ID:-unset}" >> "$EVENTS"
  [[ -z ${CLAIM_RC:-} ]] || exit "$CLAIM_RC"
  git switch -q -c "$(printf '%s' "$2" | LC_ALL=C tr '[:upper:]' '[:lower:]')-example"
  if [[ "${TRIPVENTORY_CLAIM_PR_NUMBER_ONLY:-0}" == 1 ]]; then
    echo "${CLAIM_PR_NUMBER-300}"
  fi
  exit
fi
case "$TRIPVENTORY_MODELS" in
  gemini-4-neon) label=High ;;
  *) label=${FIXTURE_TIER:-Med} ;;
esac
printf '**TODO** · %s · TV-27\n' "$label"
""")
        self.write("scripts/wait-ci.py",
                   "import os,sys\n"
                   "with open(os.environ['EVENTS'],'a') as f: f.write('ci ' + ' '.join(sys.argv[1:]) + '\\n')\n"
                   "print('STATUS ' + ('FAIL' if os.environ.get('RED') else 'PENDING'))\n"
                   "if os.environ.get('RED'): print('FAILED_IDS 50312345678')\n"
                   "sys.exit(1 if os.environ.get('RED') else 2)\n")
        self.write("scripts/ci-failures.py", "# Present in the exported revision.\n")
        self.write("scripts/ci-failures.sh", 'printf "diagnosis %s\\n" "$*" >> "$EVENTS"\n')
        self.git("add", ".")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "fixture")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        key = self.home / ".codex/opencode-go-secret/api-key"
        key.parent.mkdir(parents=True, mode=0o700)
        key.write_text("oc_sk_fixture_only\n")
        key.chmod(0o600)
        (key.parent.parent / "go.config.toml").write_text('model_provider = "opencode-go"\n')
        (key.parent.parent / "config.toml").write_text('base_url = "https://opencode.ai/inference/go/openai/v1"\n')
        cli = self.home / "mock-codex"
        cli.write_text("""#!/bin/bash
if [[ $1 == --version ]]; then echo codex-cli-fixture; exit; fi
if [[ $1 == login && $2 == status ]]; then echo "Logged in using ChatGPT"; exit; fi
if [[ $1 == debug && $2 == models && $3 == --bundled ]]; then
  if [[ ${NATIVE_MODEL_MISSING:-} == 1 ]]; then echo '{"models": []}'; exit; fi
  echo '{"models":[{"slug":"gpt-6.3-astra","supported_reasoning_levels":[{"effort":"low"},{"effort":"medium"}],"input_modalities":["text","image"]},{"slug":"gpt-6-astra","supported_reasoning_levels":[{"effort":"high"}],"input_modalities":["text","image"]}]}'
  exit
fi
if [[ " $* " == *" mcp list --json "* ]]; then
  python3 - "$@" <<'MCP'
import json, os, sys
inert = 'mcp_servers.other={command="/usr/bin/false",enabled=false}'
other_enabled = inert not in sys.argv or os.getenv("NATIVE_EXA_OVERRIDE_IGNORED") == "1"
url = "https://mcp.exa.ai/mcp/oauth?tools=web_search_exa,web_fetch_exa"
if os.getenv("NATIVE_EXA_BAD_URL") == "1": url = "https://other.example.org/mcp"
print(json.dumps([{"name":"tripventory_exa","enabled":True,
 "auth_status":os.getenv("NATIVE_EXA_AUTH_STATUS", "oauth" if os.getenv("NATIVE_EXA_ONLINE")=="1" else "not_logged_in"),
 "transport":{"type":"streamable_http","url":url,"bearer_token_env_var":None}},
 {"name":"other","enabled":other_enabled,"auth_status":"unsupported","transport":{"type":"stdio"}}]))
MCP
  exit
fi
if [[ $1 == sandbox ]]; then
  printf '%s\n' "$*" >> "$EVENTS.probe"
  if [[ "$*" == *tripventory-native-probe* ]]; then
    printf '%s\n' "$*" >> "$EVENTS.native-probe-sandbox"
    printf '%s\n%s\n' "$0" "${PATH%%:*}" > "$EVENTS.native-sandbox-runtime"
    [[ ${NATIVE_SANDBOX_DENIED:-} != 1 ]]
    exit
  fi
  [[ -z ${SANDBOX_RC:-} ]] || exit "$SANDBOX_RC"
  while [[ $1 != -- ]]; do shift; done
  shift
  exec "$@"
fi
if [[ " $* " == *" --ephemeral "* && " $* " == *" --json "* ]]; then
  printf 'native-exa-probe\n' >> "$EVENTS"
  printf '%s\n' "$*" > "$EVENTS.native-probe-command"
  printf '%s\n%s\n' "$0" "${PATH%%:*}" > "$EVENTS.native-probe-runtime"
  [[ ${NATIVE_PROBE_OFFLINE:-} != 1 ]] || exit 1
  python3 - <<'NATIVE'
import json
lines = []
for i in range(3):
    url = f"https://authority{i}.example.org/fact"
    fact = f"Public operator verified fact number {i}"
    for tool, args, result in [
        ("web_search_exa", {"query":f"entry {i} official"}, {"structured_content":{"results":[{"url":url}]}}),
        ("web_fetch_exa", {"urls":[url]}, {"content":[{"type":"text","text":f"# Fact\\nURL: {url}\\n\\n{fact}"}]})
    ]:
        print(json.dumps({"type":"item.completed","item":{"id":f"{tool}-{i}","type":"mcp_tool_call",
            "server":"tripventory_exa","tool":tool,"status":"completed","error":None,"arguments":args,"result":result}}))
    lines.append(f"EVIDENCE\\t{url}\\t{fact}")
print(json.dumps({"type":"item.completed","item":{"id":"answer","type":"agent_message","text":"\\n".join(lines)}}))
print(json.dumps({"type":"turn.completed","usage":{}}))
NATIVE
  exit
fi
if [[ ${RECORD_FINAL_CAPS:-} == 1 ]]; then
  printf 'runtime caps=%s model=%s\n' "$TRIPVENTORY_CAPS" "$TRIPVENTORY_MODELS" >> "$EVENTS"
fi
if [[ ${CHECK_GIT_CONFIG:-} == 1 ]]; then
  printf 'git config %s:%s:%s:%s\n' "$(git config --get tripventory.fixture)" "$(git config --get maintenance.auto)" "$(git config --get gc.auto)" "$(git config --get gc.packRefs)" >> "$EVENTS"
fi
printf '%s' "$*" > "$EVENTS.prompt"
printf 'model %s [verification=%s]\n' "$(printf '%s' "$*" | tr '\n' ' ')" "$TRIPVENTORY_VERIFY_MODE" >> "$EVENTS"
""")
        cli.chmod(0o755)
        opencode = self.home / "mock-opencode"
        opencode.write_text("""#!/bin/bash
case "$1" in
  --version) echo "${OPENCODE_VERSION:-2.6.5}";;
  auth) if [[ ${ULTRA_OFFLINE:-} != 1 ]]; then echo 'Google AI Ultra plan'; fi
        if [[ ${API_ONLINE:-} == 1 ]]; then echo 'Gemini API key'; fi
        [[ ${ULTRA_OFFLINE:-} != 1 || ${API_ONLINE:-} == 1 ]];;
  models) printf 'google-ai-plan/gemini-4-neon\\ngoogle-ai-plan/gemini-helium\\n'
          if [[ ${API_ONLINE:-} == 1 ]]; then
            printf 'google/gemini-4-neon\\n'
            if [[ ${API_HELIUM_MISSING:-} != 1 ]]; then printf 'google/gemini-helium\\n'; fi
          fi;;
  run) if [[ "$4" == tripventory-research-probe ]]; then
    printf 'research-probe %s\\n' "$6" >> "$EVENTS"
    [[ ${PROBE_OFFLINE:-} != 1 ]] || exit 1
    python3 - <<'PROBE'
import json
for i in range(3):
    url = f"https://authority{i}.example.org/fact"
    fact = f"Public operator verified fact number {i}"
    for tool, state in [("websearch", {"status": "completed", "output": url}),
                        ("webfetch", {"status": "completed", "input": {"url": url}, "output": fact})]:
        print(json.dumps({"type": "tool_use", "part": {"tool": tool, "state": state}}))
    print(json.dumps({"type": "text", "part": {"text": f"EVIDENCE\\t{url}\\t{fact}"}}))
PROBE
    exit
  fi
  printf 'visual %s %s %s %s %s %s %s caps=%s models=%s route=%s\\n' "$1" "$2" "$3" "$4" "$5" "$6" "$7" "$TRIPVENTORY_CAPS" "$TRIPVENTORY_MODELS" "${TRIPVENTORY_ROUTE_BASE_MODEL-unset}" >> "$EVENTS"; printf '%s\\n' "$8" > "$EVENTS.prompt"; [[ -z ${OPENCODE_RUN_RC:-} ]] || exit "$OPENCODE_RUN_RC";;
  *) exit 99;;
esac
""")
        opencode.chmod(0o755)
        java = self.home / "jdk/bin/java"
        java.parent.mkdir(parents=True)
        java.touch(mode=0o755)
        self.env = dict(isolated_tripventory_env(), HOME=str(self.home), EVENTS=str(self.log),
                        TERM="xterm-256color", TRIPVENTORY_VERIFY_MODE="ci-only", TRIPVENTORY_CODEX_BIN=str(cli), TRIPVENTORY_OPENCODE_BIN=str(opencode), TRIPVENTORY_JAVA_HOME=str(java.parent.parent))
        for inherited in ("TRIPVENTORY_CAPS", "TRIPVENTORY_MODELS", "TRIPVENTORY_FIXED_EFFORT"):
            self.env.pop(inherited, None)

    def git(self, *args):
        return subprocess.check_output(["git", "-C", str(self.repo), *args], text=True).strip()

    def write(self, name, data):
        p = self.repo / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(data)

    def launch(self, *args, cwd=None, **extra):
        # Intercept identity and fetch only. Worktrees, refs and claim locks are real.
        return subprocess.run(
            ["zsh", "-fc", """
             gh() {
               if [[ ${ASSERT_CANONICAL_GH:-0} == 1 ]]; then
                 [[ "$GH_HOST" == github.com && "$GH_REPO" == github.com/mkordas/tripventory && "$GITHUB_REPOSITORY" == mkordas/tripventory && "$GH_TOKEN" == fixture-token ]] || return 97
                 print -r -- "$1 $2" >> "$EVENTS.gh"
               fi
               if [[ $2 == user ]]; then
                 print mkordas
               elif [[ $2 == view && "$*" == *headRefOid* ]]; then
                 local is_draft="${RESUME_DRAFT:-true}"
                 if [[ -n ${MOVE_AFTER_SNAPSHOT:-} ]]; then
                   if [[ -f "$EVENTS.snapshot" ]]; then
                     local REMOTE_HEAD="$MOVE_AFTER_SNAPSHOT"
                   fi
                   : > "$EVENTS.snapshot"
                 fi
                 if [[ ${READY_AFTER_SNAPSHOT:-0} == 1 ]]; then
                   [[ ! -f "$EVENTS.ready-snapshot" ]] || is_draft=false
                   : > "$EVENTS.ready-snapshot"
                 fi
                 print -r -- "${CLAIM_PR_NUMBER-300}"$'\t'"${RESUME_BRANCH:-$3}"$'\t'"${REMOTE_HEAD:-$(command git rev-parse HEAD)}"$'\t'"${RESUME_MERGEABLE:-MERGEABLE}"$'\t'"$is_draft"
               elif [[ $2 == ready ]]; then
                 # A writer must never automatically reverse Ready.
                 : > "$EVENTS.draft"
                 return 99
               elif [[ $2 == view ]]; then print -r -- "${RESUME_BRANCH:-$3}"
               else print true; fi
             }
             git() {
               if [[ $3 == fetch ]]; then
                 local actual="$(command git -C "$2" rev-parse --verify refs/remotes/origin/main)"
                 local fetch_file="$(command git -C "$2" rev-parse --path-format=absolute --git-path FETCH_HEAD)"
                 printf '%s\t\tbranch main\n' "${FETCH_HEAD_OVERRIDE:-$actual}" > "$fetch_file"
                 return 0
               fi
               if [[ ${DENY_GIT_METADATA:-} == 1 && "$*" == "rev-parse --absolute-git-dir" ]]; then
                 print /nonexistent-tripventory-worktree-for-test/metadata
                 return
               fi
               command git "$@"
             }
             sysopen() {
               if [[ ${DENY_NORMAL_FETCH_HEAD_OPEN:-} == 1 ]]; then
                 print -r -- "open $*" >> "$EVENTS"
                 return 1
               fi
               builtin sysopen "$@"
             }
             script="$1"; shift; source "$script" "$@"
             """, "harness", str(LAUNCHER), *args],
            cwd=cwd or self.repo, env=dict(self.env, **extra), capture_output=True, text=True, timeout=15)

    def events(self):
        return self.log.read_text().splitlines()

    def assert_prompt_budget(self, max_bytes):
        # Bound actual startup text without adding a tokenizer dependency to CI.
        # Exclude CLI options and the variable-length temporary home path.
        prompt = Path(str(self.log) + ".prompt").read_text()
        prompt = prompt[prompt.index("Execute only "):]
        if "## Session directory" in prompt:
            directory = prompt.split("## Session directory\n", 1)[1].split(" (required procedures", 1)[0]
            self.assertTrue(directory)
            prompt = prompt.replace(directory, "<session>")
        self.assertIn("Single writer", prompt)
        self.assertIn("do not request tool permission escalation", prompt)
        self.assertIn("no model polling", prompt)
        self.assertLessEqual(len(prompt.encode("utf-8")), max_bytes)

    def procedures(self, section=None):
        worktree, = self.root.iterdir()
        prompt = Path(str(self.log) + ".prompt").read_text()
        if section:
            prompt = prompt.split("## " + section + "\n", 1)[1].split("\n## ", 1)[0]
        notes = [path for path in (self.coord / worktree.name).glob("procedure.*")
                 if path.name in prompt]
        self.assertTrue(notes)
        return "\n".join(path.read_text() for path in notes)

    def commit_workflow_fixture(self, message):
        self.git("add", "scripts")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com",
                 "commit", "-qm", message)
        return self.git("rev-parse", "HEAD")

    def test_bootstrapped_ci_uses_the_same_revision_as_its_runner(self):
        pinned = self.git("rev-parse", "HEAD")
        self.write("scripts/next-workflow.sh", "echo wrong-newer-workflow; exit 97\n")
        newer = self.commit_workflow_fixture("Change CI workflow")
        self.git("update-ref", "refs/remotes/origin/main", newer)
        result = self.launch("/ci", "300", "a" * 40, TRIPVENTORY_BOOTSTRAP_SHA=pinned)
        self.assertEqual(2, result.returncode, result.stderr + result.stdout)
        self.assertEqual("STATUS PENDING", result.stdout.strip())
        self.assertNotIn("wrong-newer-workflow", result.stdout)

    def test_changed_runner_after_fetch_restarts_verified_runner_once_before_claim(self):
        self.write("scripts/next-local.zsh", "# earlier runner\n")
        pinned = self.commit_workflow_fixture("Earlier runner")
        self.write("scripts/next-local.zsh",
                   'print -r -- "$TRIPVENTORY_BOOTSTRAP_SHA|$TRIPVENTORY_BOOTSTRAP_RESTARTED|$TRIPVENTORY_CAPS|$*"\n')
        newer = self.commit_workflow_fixture("Change runner")
        self.git("update-ref", "refs/remotes/origin/main", newer)
        result = self.launch("next", "med", TRIPVENTORY_BOOTSTRAP_SHA=pinned, TRIPVENTORY_CAPS="vision")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn(f"{newer}|1|vision|next med", result.stdout)
        self.assertIn("wznawiam wybór raz", result.stderr)
        repeated = self.launch("next", "med", TRIPVENTORY_BOOTSTRAP_SHA=pinned,
                               TRIPVENTORY_BOOTSTRAP_RESTARTED="1")
        self.assertNotEqual(0, repeated.returncode)
        self.assertIn("uruchom ponownie", repeated.stderr)
        mismatched = self.launch("next", "med", TRIPVENTORY_BOOTSTRAP_SHA=pinned,
                                 FETCH_HEAD_OVERRIDE=pinned)
        self.assertNotEqual(0, mismatched.returncode)
        self.assertIn("origin/main zmienił się", mismatched.stderr)
        self.assertEqual([], list(self.root.iterdir()))
        self.assertFalse(self.log.exists())

    def test_changed_dispatch_helper_restarts_even_with_same_runner(self):
        self.write("scripts/next-local.zsh",
                   'print -r -- "$TRIPVENTORY_BOOTSTRAP_SHA|$TRIPVENTORY_BOOTSTRAP_RESTARTED"\n')
        pinned = self.commit_workflow_fixture("Add runner")
        for path in ("scripts/research-preflight.py", "scripts/research-source.py", "AGENTS.md",
                     ".opencode/agents/tripventory-visual.md", ".opencode/agents/tripventory-research.md",
                     ".opencode/agents/tripventory-research-probe.md", ".opencode/opencode.jsonc"):
            with self.subTest(path=path):
                self.write(path, "# updated pinned input\n")
                self.git("add", path)
                newer = self.commit_workflow_fixture("Change pinned input")
                self.git("update-ref", "refs/remotes/origin/main", newer)
                result = self.launch("next", "med", TRIPVENTORY_BOOTSTRAP_SHA=pinned)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn(f"{newer}|1", result.stdout)
                self.assertIn("wznawiam wybór raz", result.stderr)
                self.assertFalse(self.log.exists())
                pinned = newer

    def test_worktree_can_use_newer_main_with_the_same_runner_blob(self):
        self.write("scripts/next-local.zsh", "# unchanged runner\n")
        pinned = self.commit_workflow_fixture("Add runner")
        self.write("scripts/unrelated-fixture", "new worktree data\n")
        newer = self.commit_workflow_fixture("Unrelated script")
        self.git("update-ref", "refs/remotes/origin/main", newer)
        result = self.launch("next", "med", TRIPVENTORY_BOOTSTRAP_SHA=pinned)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("packet --next med", self.events())

    def run_events(self):
        run_log = self.log.with_name(self.log.name + ".run")
        return run_log.read_text().splitlines() if run_log.exists() else []

    def test_old_slash_shortcut_keeps_the_same_tier(self):
        result = self.launch("/next", "med")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["packet --next med", "claim TV-27"], self.events()[:2])

    def test_claim_precedes_model_and_never_asks_for_approval(self):
        result = self.launch("next", "med", TRIPVENTORY_APPROVAL_POLICY="on-request",
                             TRIPVENTORY_CLAIM_SESSION_ID="not-for-publication")
        self.assertEqual(0, result.returncode, result.stderr)
        events = self.events()
        self.assertEqual(["packet --next med", "claim TV-27",
                          "provenance codex:glm-5.3:med:high:unset"], events[:3])
        self.assertEqual(4, len(events))
        model = events[-1]
        self.assertIn("--model glm-5.3", model)
        self.assertIn('model_reasoning_effort="high"', model)
        self.assertIn("Execute only TV-27", model)
        self.assertIn("mkordas/tripventory", model)
        self.assertIn("docs/implementation/NEXT_BACKLOG.md", model)
        self.assertIn("Launcher verified PR #300", model)
        self.assertIn("already claimed", model)
        self.assertIn("bash scripts/wait-ci.sh 300 --expect-head", self.procedures("CI-only wait"))
        self.assertIn("Text-only visual handoff", model)
        self.assertNotIn("--require-workflow", model)
        self.assertIn("never select or claim again", model)
        self.assertIn("Complete authorized independent work first", model)
        self.assertIn("smallest concrete missing owner decision or evidence", model)
        self.assertIn("release gates PENDING", model)
        self.assertIn("do not request tool permission escalation", model)
        self.assertNotIn("stopping on uncertainty or unresolved decisions", model)
        self.assertIn("CI-only", model)
        self.assertNotIn("preflight-push.sh", model)
        self.assert_prompt_budget(3400)
        publication = self.procedures("Publish")
        self.assertIn("preflight.sh --summary-only --ci-only", publication)
        self.assertIn("bash scripts/preflight-push.sh tv-27-example", publication)
        self.assertIn("--ask-for-approval never", model)
        self.assertIn('default_permissions="tripventory-local"', model)
        self.assertNotIn("--add-dir", model)
        self.assertNotIn("on-request", model)
        self.assertNotIn("danger-full-access", model)
        worktree, = self.root.iterdir()
        selection = self.coord / worktree.name
        self.assertIn("Acceptance: bounded fixture", (selection / "packet.md").read_text())
        self.assertTrue((selection / "claim-attempted").exists())
        self.assertEqual("tv-27-example", (selection / "claimed-branch").read_text().strip())
        self.assertEqual("300", (selection / "claimed-pr").read_text().strip())
        self.assertEqual(0, self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local").returncode)
        self.assertIn("Launcher verified PR #300", self.events()[-1])
        self.assertIn("bash scripts/wait-ci.sh 300 --expect-head", self.procedures("CI-only wait"))
        self.assertIn("read-only review/diagnosis on live SHA, no retry/recovery", model)
        common = self.repo / ".git"
        for path in (common / "worktrees" / worktree.name, common / "refs",
                     common / "objects", common / "logs", common / "packed-refs",
                     common / "packed-refs.lock"):
            self.assertIn(f'"{path}" = "write"', model)
        self.assertNotIn(f'"{common}" = "write"', model)
        self.assertNotIn(f'"{self.repo}" = "write"', model)
        self.assertNotIn(f'"{self.coord}" = "write"', model)

    def test_unverified_fresh_pr_number_preserves_claim_for_resume(self):
        started = self.launch("next", "med", CLAIM_PR_NUMBER="invalid")
        self.assertEqual(1, started.returncode, started.stderr)
        self.assertIn("claim zachowany", started.stderr)
        self.assertFalse(Path(str(self.log) + ".prompt").exists())
        worktree, = self.root.iterdir()
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertIn("Launcher verified PR #300", self.events()[-1])
        self.assertEqual(1, self.events().count("claim TV-27"))
        self.assertEqual("300", (self.coord / worktree.name / "claimed-pr").read_text().strip())

    def test_resume_rejects_replaced_pr_before_draft_or_model(self):
        self.write("scripts/ci-failures.py", "# --safe-logs\n")
        revision = self.commit_workflow_fixture("Support bounded failure diagnostics")
        self.git("update-ref", "refs/remotes/origin/main", revision)
        started = self.launch("next", "med")
        self.assertEqual(0, started.returncode, started.stderr)
        worktree, = self.root.iterdir()
        receipt = self.coord / worktree.name / "claimed-pr"
        self.assertEqual("300", receipt.read_text().strip())
        diagnosis = self.procedures("Failure diagnostics")
        self.assertIn("--expect-head <verified-SHA> --safe-logs", diagnosis)
        self.assertIn("on movement use live SHA for read-only diagnosis, no retry/recovery or edits", diagnosis)
        before = self.events()
        head = subprocess.check_output(["git", "-C", str(worktree), "rev-parse", "HEAD"], text=True).strip()
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                             CLAIM_PR_NUMBER="301", RESUME_DRAFT="false")
        self.assertNotEqual(0, denied.returncode)
        self.assertIn("numer PR nie odpowiada zapisanemu claimowi", denied.stderr)
        self.assertFalse(Path(str(self.log) + ".draft").exists())
        self.assertEqual(before, self.events())
        self.assertEqual("300", receipt.read_text().strip())
        self.assertEqual(head, subprocess.check_output(["git", "-C", str(worktree), "rev-parse", "HEAD"], text=True).strip())

    def test_ticket_effort_and_provider_survive_resume(self):
        result = self.launch("next", "med", RUN_MODEL="glm-5.3 high")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn('model_reasoning_effort="high"', self.events()[-1])
        worktree, = self.root.iterdir()
        self.assertEqual("glm-5.3 high", (self.coord / worktree.name / "runtime").read_text().strip())
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertIn("--profile go --model glm-5.3", self.events()[-1])
        self.assertIn('model_reasoning_effort="high"', self.events()[-1])
        self.assertIn("resume --last", self.events()[-1])
        self.assertIn("supersede any old claim or approval instructions", self.events()[-1])
        self.assertIn("Complete authorized independent work first", self.events()[-1])
        self.assertIn("release gates PENDING", self.events()[-1])
        self.assertNotIn("--add-dir", self.events()[-1])
        self.assertEqual(["claim TV-27"], [line for line in self.events() if line.startswith("claim ")])
        # Each independent fixture uses its own repo; remove the claimed test branch before trying HIGH.
        self.git("worktree", "remove", str(worktree))
        self.git("branch", "-D", "tv-27-example")
        high = self.launch("next", "high")
        self.assertEqual(1, high.returncode, high.stderr)
        self.assertIn("HIGH wymaga Google AI Ultra", high.stderr)
        self.enable_visual()
        high = self.launch("next", "high", RUN_MODEL="gemini-4-neon xhigh")
        self.assertEqual(0, high.returncode, high.stderr)
        self.assertIn("--model google-ai-plan/gemini-4-neon#xhigh", self.events()[-1])
        prompt = self.log.with_name(self.log.name + ".prompt").read_text()
        self.assert_prompt_budget(5700)
        self.assertIn('Visual completion gate', prompt)
        self.assertIn('--wait-screenshots --timeout 3600 --summary-only', prompt)
        self.assertIn('Local completion gate', prompt)
        self.assertIn('premium 10/10', prompt)

    def test_dumb_terminal_uses_noninteractive_exec_and_resumes_once(self):
        started = self.launch("/next", "medium", TERM="dumb", RUN_MODEL="glm-5.3 high")
        self.assertEqual(0, started.returncode, started.stderr)
        self.assertIn('--profile go --model glm-5.3 --ask-for-approval never', self.events()[-1])
        self.assertIn(' exec Execute only TV-27', self.events()[-1])
        self.assertIn('Local completion gate', self.events()[-1])
        self.assertIn('CI-only wait', self.events()[-1])
        notes = self.procedures()
        self.assertIn('--timeout 3600 --summary-only', notes)
        self.assertNotIn('--wait-screenshots', notes)
        self.assertIn('do not use --once', self.events()[-1])
        self.assertNotIn('--wait-screenshots', self.events()[-1])
        self.assertIn('never download screenshots', self.events()[-1])
        self.assertNotIn('--no-alt-screen', self.events()[-1])
        self.assertIn('model_reasoning_effort="high"', self.events()[-1])
        worktree, = self.root.iterdir()
        resumed = self.launch("/resume", "med", str(worktree), TERM="dumb", TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertIn(' exec resume --last Current launcher instructions', self.events()[-1])
        self.assertEqual(["claim TV-27"], [line for line in self.events() if line.startswith("claim ")])

    def test_missing_terminal_high_uses_noninteractive_neon(self):
        self.enable_visual()
        started = self.launch("next", "high", TERM="", RUN_MODEL="gemini-4-neon xhigh")
        self.assertEqual(0, started.returncode, started.stderr)
        self.assertIn('--model google-ai-plan/gemini-4-neon#xhigh', self.events()[-1])
        self.assertIn('--agent tripventory-visual', self.events()[-1])

    def test_low_uses_same_approval_free_path(self):
        result = self.launch("next", "low", FIXTURE_TIER="Low", TRIPVENTORY_CAPS="render,vision",
                             TRIPVENTORY_FIXED_EFFORT="fixed")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("provenance codex:glm-5.3:low:medium:unset", self.events())
        self.assertEqual("packet --next low", self.events()[0])
        self.assertEqual(["run-model TV-27 models=glm-5.3 caps=render"] * 2, self.run_events())
        worktree, = self.root.iterdir()
        self.assertTrue(worktree.name.startswith("low-"))
        self.assertIn("--profile go --model glm-5.3", self.events()[-1])
        self.assertIn("--ask-for-approval never", self.events()[-1])

    def test_low_high_reasoning_is_rejected_before_claim(self):
        result = self.launch("next", "low", FIXTURE_TIER="Low", RUN_MODEL="glm-5.3 high")
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertNotIn("claim TV-27", self.events())
        self.assertEqual([], list(self.root.iterdir()))

    def enable_visual(self):
        marker = self.root.parent / "google-ai-ultra.enabled"
        marker.write_text("enabled\\n")
        config = ".opencode/agents/tripventory-visual.md"
        self.write(config, "---\\ndescription: Fixture\\nmode: primary\\n---\\n")
        self.git("add", config)
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "visual fixture")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def enable_research(self):
        self.enable_visual()
        (self.root.parent / "helium-research.enabled").write_text("exa\n")
        for path in (".opencode/agents/tripventory-research.md",
                     ".opencode/agents/tripventory-research-probe.md",
                     ".opencode/opencode.jsonc", "scripts/research-preflight.py", "scripts/research-source.py"):
            self.write(path, (LAUNCHER.parents[1] / path).read_text())
            self.git("add", path)
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "research fixture")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def test_helium_research_proof_precedes_claim_and_resume_retains_effort(self):
        self.enable_research()
        for tier, model, effort in (("low", "gemini-helium", "medium"), ("med", "gemini-helium", "medium"),
                                    ("med", "gemini-4-neon", "high"), ("high", "gemini-4-neon", "xhigh")):
            with self.subTest(tier=tier):
                self.log.unlink(missing_ok=True)
                shutil.rmtree(self.coord / "research-cache", ignore_errors=True)
                result = self.launch("next", tier, FIXTURE_TIER=tier.title(),
                                     RUN_MODEL=f"{model} {effort}", RUN_ROUTE="research")
                self.assertEqual(0, result.returncode, result.stderr)
                events = self.events()
                self.assertLess(events.index(f"research-probe google-ai-plan/{model}#{effort}"),
                                events.index("claim TV-27"))
                self.assertIn(f"provenance opencode:{model}:{tier}:{effort}:unset", events)
                self.assertIn(f"--agent tripventory-research --model google-ai-plan/{model}#{effort}", events[-1])
                self.assertIn(f"caps=vision,render,web,web-research models={model} route=unset", events[-1])
                prompt = Path(str(self.log) + ".prompt").read_text()
                self.assert_prompt_budget(7500)
                self.assertIn("never print Set-Cookie", prompt)
                self.assertIn("terminal exit status and summary", prompt)
                worktree, = self.root.iterdir()
                resumed = self.launch("/resume", tier, str(worktree), TRIPVENTORY_VERIFY_MODE="local")
                self.assertEqual(0, resumed.returncode, resumed.stderr)
                self.assertEqual(1, self.events().count("claim TV-27"))
                self.assertEqual(1, sum(e.startswith("research-probe ") for e in self.events()))
                self.git("worktree", "remove", str(worktree))
                self.git("branch", "-D", "tv-27-example")

    def test_google_execution_failure_preserves_claim_and_prints_exact_resume(self):
        self.enable_research()
        result = self.launch("next", "med", RUN_MODEL="gemini-helium medium", RUN_ROUTE="research",
                             OPENCODE_RUN_RC="7")
        self.assertEqual(7, result.returncode, result.stderr)
        self.assertIn("Claim TV-27 i worktree zachowane", result.stderr)
        self.assertIn("tripventory /resume med", result.stderr)
        self.assertEqual(1, self.events().count("claim TV-27"))
        worktree, = self.root.iterdir()
        self.assertIn(worktree.name, result.stderr)
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertEqual(1, self.events().count("claim TV-27"))
        self.assertEqual(1, sum(e.startswith("research-probe ") for e in self.events()))

    def enable_api(self):
        marker = self.root.parent / "gemini-api.enabled"
        marker.write_text("google\n")
        marker.chmod(0o600)
        return marker

    def test_api_only_visual_and_high_use_explicit_metered_provider(self):
        self.enable_visual()
        (self.root.parent / "google-ai-ultra.enabled").unlink()
        self.enable_api()
        checked = self.launch("/check", API_ONLINE="1", ULTRA_OFFLINE="1")
        self.assertEqual(0, checked.returncode, checked.stderr)
        self.assertIn("HIGH → Neon XHigh / Gemini API (metered)", checked.stdout)
        self.assertFalse(self.log.exists(), "check must not call inference or claim")
        started = self.launch("next", "high", RUN_MODEL="gemini-4-neon xhigh",
                              API_ONLINE="1", ULTRA_OFFLINE="1")
        self.assertEqual(0, started.returncode, started.stderr)
        self.assertIn("--model google/gemini-4-neon#xhigh", self.events()[-1])
        self.assertNotIn("google-ai-plan/", self.events()[-1])

    def test_ultra_failure_resume_switches_only_explicit_transport(self):
        self.enable_research()
        failed = self.launch("next", "med", RUN_MODEL="gemini-helium medium", RUN_ROUTE="research",
                             OPENCODE_RUN_RC="7")
        self.assertEqual(7, failed.returncode, failed.stderr)
        self.assertIn("--model google-ai-plan/gemini-helium#medium", self.events()[-1])
        worktree, = self.root.iterdir()
        runtime = self.coord / worktree.name / "runtime"
        pinned = runtime.read_bytes()
        self.enable_api()
        resumed = self.launch("/resume", "med", str(worktree), API_ONLINE="1", ULTRA_OFFLINE="1",
                              TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertIn("--agent tripventory-research --model google/gemini-helium#medium", self.events()[-1])
        self.assertEqual(pinned, runtime.read_bytes())
        self.assertEqual(1, self.events().count("claim TV-27"))
        self.assertEqual(1, sum(e.startswith("research-probe ") for e in self.events()))
        self.assertIn("caps=vision,render,web,web-research models=gemini-helium", self.events()[-1])
        (self.root.parent / "gemini-api.enabled").unlink()
        reverted = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, reverted.returncode, reverted.stderr)
        self.assertIn("--model google-ai-plan/gemini-helium#medium", self.events()[-1])
        self.assertEqual(pinned, runtime.read_bytes())
        self.assertEqual(1, self.events().count("claim TV-27"))

    def test_api_marker_does_not_change_glm_route(self):
        self.enable_visual()
        self.enable_api()
        result = self.launch("next", "med", RUN_MODEL="glm-5.3 high", API_ONLINE="1")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("--profile go --model glm-5.3", self.events()[-1])
        self.assertFalse(any("research-probe " in e or "google/" in e for e in self.events()))
        self.assertEqual(1, self.events().count("claim TV-27"))

    def test_api_research_probe_and_execution_use_same_provider(self):
        self.enable_research()
        self.enable_api()
        started = self.launch("next", "low", FIXTURE_TIER="Low", RUN_MODEL="gemini-helium medium",
                              RUN_ROUTE="research", API_ONLINE="1")
        self.assertEqual(0, started.returncode, started.stderr)
        events = self.events()
        self.assertLess(events.index("research-probe google/gemini-helium#medium"), events.index("claim TV-27"))
        self.assertIn("--agent tripventory-research --model google/gemini-helium#medium", events[-1])
        self.assertNotIn("google-ai-plan/", events[-1])

    def test_api_missing_auth_or_model_does_not_fall_back_to_ultra(self):
        self.enable_visual()
        self.enable_api()
        for env in ({}, {"API_ONLINE": "1", "API_HELIUM_MISSING": "1"}):
            result = self.launch("next", "low", FIXTURE_TIER="Low",
                                 RUN_MODEL="gemini-helium high", **env)
            self.assertNotEqual(0, result.returncode)
            self.assertNotIn("claim TV-27", self.events())
            self.assertFalse(any("visual run" in event for event in self.events()))

    def test_invalid_api_marker_fails_closed(self):
        self.enable_visual()
        marker = self.enable_api()
        marker.chmod(0o644)
        result = self.launch("/check", API_ONLINE="1")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("gemini-api.enabled", result.stderr)
        marker.chmod(0o600)
        marker.write_text("other\n")
        self.assertNotEqual(0, self.launch("/check", API_ONLINE="1").returncode)
        marker.unlink()
        target = marker.with_name("marker-target")
        target.write_text("google\n")
        target.chmod(0o600)
        marker.symlink_to(target)
        self.assertNotEqual(0, self.launch("/check", API_ONLINE="1").returncode)
        self.assertFalse(self.log.exists())

    def test_helium_old_opencode_fails_closed(self):
        self.enable_research()
        result = self.launch("next", "med", RUN_MODEL="gemini-helium medium", RUN_ROUTE="research", OPENCODE_VERSION="2.2.5")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("2.6.5", result.stderr)
        self.assertNotIn("claim TV-27", self.events())

    def test_helium_failed_live_proof_does_not_consume_claim(self):
        self.enable_research()
        result = self.launch("next", "med", RUN_MODEL="gemini-helium medium", RUN_ROUTE="research", PROBE_OFFLINE="1")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("nie potwierdził web-research", result.stderr)
        worktree, = self.root.iterdir()
        self.assertFalse((self.coord / worktree.name / "claim-attempted").exists())
        self.assertNotIn("claim TV-27", self.events())

    def test_failed_research_selects_next_compatible_ticket_and_caches_failure(self):
        self.enable_research()
        result = self.launch("next", "low", RUN_MODEL="gemini-helium medium", RUN_ROUTE="research",
                             FIXTURE_TIER="Low", PROBE_OFFLINE="1", FALLBACK_TICKET="1")
        self.assertEqual(0, result.returncode, result.stderr + result.stdout)
        self.assertNotIn("claim TV-27", self.events())
        self.assertEqual(1, self.events().count("claim TV-28"))
        self.assertIn("provenance codex:glm-5.3:low:medium:unset", self.events())
        self.assertEqual(1, sum(e.startswith("research-probe ") for e in self.events()))
        # A separate invocation of the identical failed probe must not call the model again.
        result = self.launch("next", "low", RUN_MODEL="gemini-helium medium", RUN_ROUTE="research",
                             PROBE_OFFLINE="1")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("cache", result.stderr)
        self.assertEqual(1, sum(e.startswith("research-probe ") for e in self.events()))

    def test_visual_routes_launch_exact_provider_and_resume_without_claim(self):
        self.enable_visual()
        for tier, model, effort in (("low", "gemini-helium", "high"),
                                    ("med", "gemini-helium", "high"),
                                    ("med", "gemini-4-neon", "medium"),
                                    ("med", "gemini-4-neon", "xhigh"),
                                    ("high", "gemini-4-neon", "xhigh")):
            with self.subTest(tier=tier):
                self.log.unlink(missing_ok=True)
                result = self.launch("next", tier, FIXTURE_TIER=tier.title(),
                                     RUN_MODEL=f"{model} {effort}", TRIPVENTORY_CAPS="web-research")
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn(f"provenance opencode:{model}:{tier}:{effort}:unset", self.events())
                self.assertIn(f"--agent tripventory-visual --model google-ai-plan/{model}#{effort}", self.events()[-1])
                self.assertIn(f"caps=vision,render,web models={model} route=unset", self.events()[-1])
                prompt = self.log.with_name(self.log.name + ".prompt").read_text()
                self.assertIn('Visual completion gate', prompt)
                self.assertIn("Complete authorized independent work first", prompt)
                self.assertIn("smallest concrete missing owner decision or evidence", prompt)
                self.assertIn("do not request tool permission escalation", prompt)
                self.assertIn("never invent evidence", prompt)
                self.assertIn('--wait-screenshots --timeout 3600 --summary-only', prompt)
                self.assertIn('Local completion gate', prompt)
                self.assertIn('no model polling', prompt)
                self.assertIn('premium 10/10', prompt)
                self.assertIn('even beyond the narrow ticket', prompt)
                self.assertIn('scripts/screenshots.sh', prompt)
                probes = self.log.with_name(self.log.name + ".probe").read_text()
                self.assertNotIn(str(self.home / ".config/opencode"), probes)
                self.assertIn(str(self.home / ".cache/opencode"), probes)
                worktree, = self.root.iterdir()
                resumed = self.launch("/resume", tier, str(worktree), TRIPVENTORY_VERIFY_MODE="local")
                self.assertEqual(0, resumed.returncode, resumed.stderr)
                self.assertIn(f"--model google-ai-plan/{model}#{effort}", self.events()[-1])
                self.assertIn('Visual completion gate', self.log.with_name(self.log.name + ".prompt").read_text())
                self.assertEqual(["claim TV-27"], [line for line in self.events() if line.startswith("claim ")])
                self.git("worktree", "remove", str(worktree))
                self.git("branch", "-D", "tv-27-example")

    def test_visual_login_block_does_not_consume_claim(self):
        self.enable_visual()
        result = self.launch("next", "med", RUN_MODEL="gemini-4-neon medium", ULTRA_OFFLINE="1")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("logowania OpenCode", result.stderr)
        worktree, = self.root.iterdir()
        self.assertFalse((self.coord / worktree.name / "claim-attempted").exists())
        self.assertFalse(any(line.startswith("claim ") or line.startswith("visual ") for line in self.events()))

    def test_mixed_route_text_runtime_has_only_base_caps_and_model(self):
        self.enable_visual()
        result = self.launch("next", "med", RUN_MODEL="glm-5.3 high", TRIPVENTORY_CAPS="vision,web-research")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("provenance codex:glm-5.3:med:high:unset", self.events())
        self.assertIn("--model glm-5.3", self.events()[-1])
        self.assertFalse(any(line.startswith("visual ") for line in self.events()))

    def test_collision_stops_before_model_and_cannot_reclaim(self):
        result = self.launch("next", "med", CLAIM_RC="4")
        self.assertEqual(4, result.returncode, result.stderr)
        worktree, = self.root.iterdir()
        self.assertTrue((self.coord / worktree.name / "claim-attempted").exists())
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(1, resumed.returncode, resumed.stderr)
        self.assertEqual(["claim TV-27"], [line for line in self.events() if line.startswith("claim ")])
        self.assertFalse(any(line.startswith("model ") for line in self.events()))

    def test_sandbox_denial_is_before_claim_and_can_resume_unattempted_ticket(self):
        result = self.launch("next", "med", SANDBOX_RC="1")
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertIn("sandbox Codex", result.stderr)
        worktree, = self.root.iterdir()
        self.assertFalse((self.coord / worktree.name / "claim-attempted").exists())
        self.assertEqual(["packet --next med"], self.events())
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertIn("already claimed", self.events()[-1])
        self.assertNotIn("resume --last", self.events()[-1])
        self.assertEqual(["claim TV-27"], [line for line in self.events() if line.startswith("claim ")])

    def test_ticket_that_does_not_recommend_the_tier_model_never_starts_one(self):
        # The launcher never switches models: another tier's model is refused like an unknown one.
        for extra in (dict(RUN_MODEL_RC="4"), dict(RUN_MODEL="gpt-6.2-sol medium"),
                      dict(RUN_MODEL="claude-opus-5-5 high"), dict(RUN_MODEL="glm-5.3 max")):
            with self.subTest(**extra):
                self.log.unlink(missing_ok=True)
                result = self.launch("next", "med", **extra)
                self.assertEqual(1, result.returncode, result.stderr)
                self.assertIn("nie poleca modelu tego launchera", result.stderr)
                self.assertEqual(["packet --next med"], self.events())
                self.assertEqual([], list(self.root.iterdir()))

    def test_empty_capability_default_is_text_only_with_visual_route_enabled(self):
        self.enable_visual()
        for tier, effort in (("low", "medium"), ("med", "high")):
            with self.subTest(tier=tier):
                self.log.unlink(missing_ok=True)
                result = self.launch("next", tier, FIXTURE_TIER=tier.title(), RUN_MODEL=f"glm-5.3 {effort}",
                                     TRIPVENTORY_CAPS="", ASSERT_BASE_WEB="1")
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn(f"provenance codex:glm-5.3:{tier}:{effort}:unset", self.events())
                worktree, = self.root.iterdir()
                self.git("worktree", "remove", str(worktree))
                self.git("branch", "-D", "tv-27-example")

    def test_unset_capability_default_is_text_only_without_visual_route(self):
        result = self.launch("next", "med", ASSERT_BASE_WEB="1", RECORD_CAPS="1")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("plan caps ", self.events())
        self.assertIn("claim caps ", self.events())

    def test_model_capability_gate_applies_before_local_selection_and_claim(self):
        declared = " WeB , ViSiOn ,render,vision"
        env = dict(RECORD_CAPS="1", TRIPVENTORY_CAPS=declared)
        med = self.launch("next", "med", **env)
        self.assertEqual(0, med.returncode, med.stderr)
        cap_events = [line for line in self.events() if " caps " in line]
        self.assertEqual(["plan caps render", "claim caps render"], cap_events)
        self.assertEqual(["run-model TV-27 models=glm-5.3 caps=render"] * 2, self.run_events())

        self.assertIn("network = {enabled = true}", self.events()[-1])
        self.assertIn("you may fetch exact public URLs", self.events()[-1])
        self.assertIn("Do not perform independent source discovery", self.events()[-1])

    def test_known_web_required_resume_is_blocked_on_glm(self):
        worktree, _, attempt = self.new_claim_worktree()
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                              TRIPVENTORY_CAPS="web,vision,web-research", PINNED_NEEDS_WEB="1")
        self.assertEqual(1, resumed.returncode, resumed.stderr)
        self.assertIn("claimable TV-27 caps=", self.events())
        self.assertFalse(attempt.exists())
        self.assertNotIn("claim TV-27", self.events())

    def test_explicit_none_keeps_web_required_resume_unclaimed(self):
        worktree, _, attempt = self.new_claim_worktree()
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                             TRIPVENTORY_CAPS="none", PINNED_NEEDS_WEB="1")
        self.assertEqual(1, denied.returncode, denied.stderr)
        self.assertIn("claimable TV-27 caps=", self.events())
        self.assertFalse(attempt.exists())

    def test_high_retains_vision_capability(self):
        self.enable_visual()
        declared = "vision,render,web,docker,device,owner"
        result = self.launch("next", "high", RECORD_CAPS="1", TRIPVENTORY_CAPS=declared,
                             RUN_MODEL="gemini-4-neon xhigh")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual([f"plan caps {declared}", f"claim caps {declared}"],
                         [line for line in self.events() if " caps " in line])

    def test_resume_rejects_changed_run_before_consuming_claim(self):
        started = self.launch("next", "med", RUN_MODEL="glm-5.3 high", SANDBOX_RC="1")
        self.assertEqual(1, started.returncode, started.stderr)
        worktree, = self.root.iterdir()
        changed = self.launch("/resume", "med", str(worktree), RUN_MODEL="glm-5.3 medium",
                              TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(1, changed.returncode, changed.stderr)
        self.assertIn("różnią się od zapisanego uruchomienia", changed.stderr)
        self.assertFalse((self.coord / worktree.name / "claim-attempted").exists())
        self.assertEqual(["packet --next med"], self.events())

    def test_fresh_claim_ready_or_moved_before_model_preserves_receipt_without_inference(self):
        for scenario in ("ready", "moved"):
            with self.subTest(scenario=scenario):
                self.log.unlink(missing_ok=True)
                extras = {"RESUME_DRAFT": "false"} if scenario == "ready" else {"REMOTE_HEAD": "b" * 40}
                blocked = self.launch("next", "med", **extras)
                self.assertEqual(1, blocked.returncode, blocked.stderr)
                self.assertIn("PR #300 jest Ready" if scenario == "ready" else "claim zmienił się przed modelem",
                              blocked.stderr)
                worktree, = self.root.iterdir()
                receipt = self.coord / worktree.name / "claimed-pr"
                self.assertEqual("300", receipt.read_text().strip())
                self.assertEqual(1, self.events().count("claim TV-27"))
                self.assertFalse(Path(str(self.log) + ".prompt").exists())
                self.assertFalse(Path(str(self.log) + ".draft").exists())
                self.git("worktree", "remove", str(worktree))
                self.git("branch", "-D", "tv-27-example")

    def test_resume_ready_is_read_only_and_owner_restored_draft_can_resume(self):
        self.assertEqual(0, self.launch("next", "med").returncode)
        worktree = next(self.root.iterdir())
        def local_git(*args):
            return subprocess.check_output(["git", "-C", str(worktree), *args], text=True).strip()
        (worktree / "owner-work.txt").write_text("unpublished owner work")
        head, status, events = local_git("rev-parse", "HEAD"), local_git("status", "--porcelain"), self.events()
        receipt = self.coord / worktree.name / "claimed-pr"
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                              RESUME_DRAFT="false", RESUME_MERGEABLE="CONFLICTING")
        self.assertEqual(1, resumed.returncode, resumed.stderr)
        self.assertIn("PR #300 jest Ready", resumed.stderr)
        self.assertIn("tripventory /ci 300 " + head, resumed.stderr)
        self.assertIn("tripventory /wait 300 " + head, resumed.stderr)
        self.assertFalse(Path(str(self.log) + ".draft").exists())
        self.assertEqual(events, self.events(), "No model, repair, or second claim on Ready")
        self.assertEqual(head, local_git("rev-parse", "HEAD"))
        self.assertEqual(status, local_git("status", "--porcelain"))
        self.assertEqual("300", receipt.read_text().strip())
        self.assertNotEqual(0, subprocess.run(["git", "-C", str(worktree), "rev-parse", "-q", "--verify", "MERGE_HEAD"],
                                             capture_output=True).returncode)
        # The owner, not this launcher, may choose to return the PR to draft.
        (worktree / "owner-work.txt").unlink()
        restored = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local", RESUME_DRAFT="true")
        self.assertEqual(0, restored.returncode, restored.stderr)
        self.assertEqual(1, self.events().count("claim TV-27"))
        self.assertFalse(Path(str(self.log) + ".draft").exists())

    def test_resume_ready_transition_during_preparation_stops_before_model(self):
        self.assertEqual(0, self.launch("next", "med").returncode)
        worktree = next(self.root.iterdir())
        events = self.events()
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                              READY_AFTER_SNAPSHOT="1")
        self.assertEqual(1, resumed.returncode, resumed.stderr)
        self.assertIn("PR #300 jest Ready", resumed.stderr)
        self.assertEqual(events, self.events())
        self.assertFalse(Path(str(self.log) + ".draft").exists())

    def test_clean_resume_rechecks_remote_head_immediately_before_model(self):
        self.assertEqual(0, self.launch("next", "med").returncode)
        worktree = next(self.root.iterdir())
        events = self.events()
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                              MOVE_AFTER_SNAPSHOT="b" * 40)
        self.assertEqual(1, resumed.returncode, resumed.stderr)
        self.assertIn("claim zmienił się przed modelem", resumed.stderr)
        self.assertEqual(events, self.events())
        self.assertFalse(Path(str(self.log) + ".draft").exists())

    def test_resume_pins_github_host_and_repo_without_logging_credentials(self):
        self.assertEqual(0, self.launch("next", "med").returncode)
        worktree = next(self.root.iterdir())
        resumed = self.launch(
            "/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
            ASSERT_CANONICAL_GH="1", GH_HOST="enterprise.invalid",
            GH_REPO="foreign/clone", GITHUB_REPOSITORY="foreign/clone", GH_TOKEN="fixture-token",
        )
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertEqual(["api user", "api repos/mkordas/tripventory", "pr view", "pr view"],
                         Path(str(self.log) + ".gh").read_text().splitlines())
        self.assertNotIn("fixture-token", resumed.stdout + resumed.stderr)
        self.assertNotIn("enterprise.invalid", resumed.stdout + resumed.stderr)
        self.assertFalse(Path(str(self.log) + ".draft").exists())
        self.assertEqual(1, self.events().count("claim TV-27"))

    def test_wait_is_model_free_and_bounded(self):
        result = self.launch("/wait", "300", "A" * 40)
        self.assertEqual(2, result.returncode, result.stderr)
        self.assertEqual(["ci 300 --expect-head " + "a" * 40 + " --timeout 3600 --summary-only"], self.events())
        self.assertIn("STATUS PENDING", result.stdout)

    def test_resume_refuses_independent_remote_head(self):
        first = self.launch("next", "med")
        self.assertEqual(0, first.returncode, first.stderr)
        worktree = next(self.root.iterdir())
        before = self.events()
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                              REMOTE_HEAD="a" * 40)
        self.assertNotEqual(0, resumed.returncode)
        self.assertIn("zdalny HEAD claimu zmienił się", resumed.stderr)
        self.assertEqual(before, self.events())

    def test_resume_repairs_protected_main_files_before_model(self):
        self.write("shared.txt", "base\n")
        self.write("old retained.txt", "ancestor\n")
        self.git("add", "shared.txt", "old retained.txt")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "base shared")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        first = self.launch("next", "med")
        self.assertEqual(0, first.returncode, first.stderr)
        worktree = next(self.root.iterdir())
        def feature_git(*args):
            return subprocess.check_output(["git", "-C", str(worktree), *args], text=True).strip()
        (worktree / "shared.txt").write_text("feature\n")
        feature_git("add", "shared.txt")
        feature_git("rm", "old retained.txt")
        feature_git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "feature")
        remote_head = feature_git("rev-parse", "HEAD")
        self.write("shared.txt", "main\n")
        self.write(".agents/skills/next/SKILL.md", "# Updated canonical skill\n")
        self.write("new main file.txt", "incoming\n")
        self.git("add", "shared.txt", ".agents", "new main file.txt")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "main changes")
        main = self.git("rev-parse", "HEAD")
        self.git("update-ref", "refs/remotes/origin/main", main)
        # Simulate the aborted old sandbox merge leaving a main file behind.
        residue = worktree / "new main file.txt"
        residue.write_text("incoming\n")
        private = worktree / "private.txt"
        private.write_text("not from main\n")
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                             REMOTE_HEAD=remote_head, RESUME_MERGEABLE="CONFLICTING")
        self.assertNotEqual(0, denied.returncode, denied.stdout)
        self.assertEqual("incoming\n", residue.read_text())
        self.assertEqual("not from main\n", private.read_text())
        self.assertEqual([], list((self.coord / worktree.name).glob("merge-residue-*")))
        private.unlink()
        old_path = worktree / "old retained.txt"
        old_path.write_text("ancestor\n")
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                             REMOTE_HEAD=remote_head, RESUME_MERGEABLE="CONFLICTING")
        self.assertNotEqual(0, denied.returncode)
        self.assertEqual("ancestor\n", old_path.read_text())
        self.assertEqual("incoming\n", residue.read_text())
        old_path.unlink()
        residue.write_text("user-edited incoming\n")
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                             REMOTE_HEAD=remote_head, RESUME_MERGEABLE="CONFLICTING")
        self.assertNotEqual(0, denied.returncode)
        self.assertEqual("user-edited incoming\n", residue.read_text())
        residue.write_text("incoming\n")
        residue.chmod(0o755)
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                             REMOTE_HEAD=remote_head, RESUME_MERGEABLE="CONFLICTING")
        self.assertNotEqual(0, denied.returncode)
        self.assertTrue(residue.stat().st_mode & 0o100)
        residue.chmod(0o644)
        resumed = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                              REMOTE_HEAD=remote_head, RESUME_MERGEABLE="CONFLICTING")
        backup, = (self.coord / worktree.name).glob("merge-residue-*")
        self.assertEqual("incoming\n", (backup / residue.name).read_text())
        self.assertEqual("incoming\n", residue.read_text())
        self.assertEqual(0, resumed.returncode, resumed.stderr + resumed.stdout)
        self.assertEqual(remote_head, feature_git("rev-parse", "HEAD"))
        self.assertEqual(main, feature_git("rev-parse", "MERGE_HEAD"))
        self.assertEqual("shared.txt", feature_git("diff", "--name-only", "--diff-filter=U"))
        self.assertEqual("# Updated canonical skill\n", (worktree / ".agents/skills/next/SKILL.md").read_text())
        self.assertIn("Trusted launcher has begun a merge", self.events()[-1])
        self.assertEqual(1, self.events().count("claim TV-27"))
        again = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                            REMOTE_HEAD=remote_head, RESUME_MERGEABLE="CONFLICTING")
        self.assertEqual(0, again.returncode, again.stderr)
        self.assertIn("Trusted launcher has begun a merge", self.events()[-1])
        self.assertEqual(main, feature_git("rev-parse", "MERGE_HEAD"))
        self.assertEqual(1, self.events().count("claim TV-27"))
        (worktree / ".agents/skills/next/SKILL.md").write_text("unexpected change\n")
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                             REMOTE_HEAD=remote_head, RESUME_MERGEABLE="CONFLICTING")
        self.assertNotEqual(0, denied.returncode)
        self.assertIn("nie zachowuje chronionych plików", denied.stderr)

    def test_local_ahead_conflict_checks_remote_again_before_preparing_merge(self):
        self.write("shared.txt", "base\n")
        self.git("add", "shared.txt")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "base")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        first = self.launch("/next", "med")
        self.assertEqual(0, first.returncode, first.stderr)
        worktree, = self.root.iterdir()

        def feature(*args):
            return subprocess.check_output(["git", "-C", str(worktree), *args], text=True).strip()

        remote = feature("rev-parse", "HEAD")
        (worktree / "shared.txt").write_text("feature\n")
        feature("add", "shared.txt")
        feature("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "local")
        local = feature("rev-parse", "HEAD")
        protected = ".agents/skills/next/SKILL.md"
        self.write(protected, "# canonical\n")
        self.git("add", protected)
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "protected")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")

        def resume(**kwargs):
            return self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local",
                               REMOTE_HEAD=remote, RESUME_MERGEABLE="MERGEABLE", **kwargs)

        clean = resume()
        self.assertEqual(0, clean.returncode, clean.stderr)
        self.assertFalse(Path(feature("rev-parse", "--git-path", "MERGE_HEAD")).exists())
        self.write("shared.txt", "main\n")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qam", "overlap")
        main = self.git("rev-parse", "HEAD")
        self.git("update-ref", "refs/remotes/origin/main", main)
        before = self.events()
        moved = resume(MOVE_AFTER_SNAPSHOT="b" * 40)
        self.assertNotEqual(0, moved.returncode)
        self.assertIn("claim zmienił się przed", moved.stderr)
        self.assertEqual(before, self.events())
        self.assertFalse(Path(feature("rev-parse", "--git-path", "MERGE_HEAD")).exists())
        self.assertEqual("", feature("status", "--porcelain"))
        repaired = resume()
        self.assertEqual(0, repaired.returncode, repaired.stderr)
        self.assertEqual(local, feature("rev-parse", "HEAD"))
        self.assertEqual(main, feature("rev-parse", "MERGE_HEAD"))
        self.assertEqual("shared.txt", feature("diff", "--name-only", "--diff-filter=U"))
        self.assertEqual("# canonical\n", (worktree / protected).read_text())
        self.assertEqual(1, self.events().count("claim TV-27"))

    def test_default_ci_only_visual_resume_synchronizes_before_exact_config_guards(self):
        self.enable_visual()
        self.write("shared.txt", "base\n")
        self.git("add", "shared.txt")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "base shared")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        started = self.launch("next", "med", RUN_MODEL="gemini-helium medium", RUN_ROUTE="visual")
        self.assertEqual(0, started.returncode, started.stderr)
        worktree = next(self.root.iterdir())
        def feature_git(*args):
            return subprocess.check_output(["git", "-C", str(worktree), *args], text=True).strip()
        (worktree / "shared.txt").write_text("feature\n")
        feature_git("add", "shared.txt")
        feature_git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "feature")
        remote_head = feature_git("rev-parse", "HEAD")
        self.write("shared.txt", "main\n")
        config = ".opencode/agents/tripventory-visual.md"
        new_config = "---\ndescription: Updated canonical visual config\nmode: primary\n---\n"
        self.write(config, new_config)
        for name in ("preflight.py", "check-changed.sh", "check.sh", "run-web-e2e.sh"):
            self.write("scripts/" + name, (LAUNCHER.parent / name).read_text())
        skill = ".agents/skills/next/SKILL.md"
        self.write(skill, (LAUNCHER.parents[1] / skill).read_text())
        self.git("add", "shared.txt", ".agents", ".opencode", "scripts")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "main guards and config")
        main = self.git("rev-parse", "HEAD")
        self.git("update-ref", "refs/remotes/origin/main", main)
        resumed = self.launch("/resume", "med", str(worktree), REMOTE_HEAD=remote_head, RESUME_MERGEABLE="CONFLICTING")
        self.assertEqual(0, resumed.returncode, resumed.stderr + resumed.stdout)
        self.assertEqual(main, feature_git("rev-parse", "MERGE_HEAD"))
        self.assertEqual("shared.txt", feature_git("diff", "--name-only", "--diff-filter=U"))
        self.assertEqual(new_config, (worktree / config).read_text())
        self.assertIn("Trusted launcher has begun a merge", Path(str(self.log) + ".prompt").read_text())
        self.assertEqual(1, self.events().count("claim TV-27"))
        # A changed trusted config must still fail closed on a later resume.
        (worktree / config).write_text("not canonical\n")
        before = self.events()
        denied = self.launch("/resume", "med", str(worktree), REMOTE_HEAD=remote_head, RESUME_MERGEABLE="CONFLICTING")
        self.assertNotEqual(0, denied.returncode)
        self.assertEqual(before, self.events())

    def test_resume_repairs_known_bash_fixture_without_a_remote_merge_conflict(self):
        self.write("scripts/tests/test_next_local.py", 'git switch -q -c "$' + '{2,,}-example"\n')
        self.write("scripts/preflight.py", "# --ci-only\n")
        for name in ("check-changed.sh", "check.sh", "run-web-e2e.sh"):
            self.write("scripts/" + name, "# TRIPVENTORY_VERIFY_MODE\n")
        self.write(".agents/skills/next/SKILL.md", "# TRIPVENTORY_VERIFY_MODE=ci-only\n")
        self.git("add", "scripts", ".agents")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "old Bash fixture")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        first = self.launch("next", "med")
        self.assertEqual(0, first.returncode, first.stderr)
        worktree, = self.root.iterdir()
        remote = subprocess.check_output(["git", "-C", str(worktree), "rev-parse", "HEAD"], text=True).strip()
        fixed = """git switch -q -c "$(printf '%s' "$2" | LC_ALL=C tr '[:upper:]' '[:lower:]')-example"\n"""
        self.write("scripts/tests/test_next_local.py", fixed)
        main = self.commit_workflow_fixture("portable fixture")
        self.git("update-ref", "refs/remotes/origin/main", main)
        resumed = self.launch("/resume", "med", str(worktree), REMOTE_HEAD=remote)
        self.assertEqual(0, resumed.returncode, resumed.stderr + resumed.stdout)
        self.assertEqual(main, subprocess.check_output(
            ["git", "-C", str(worktree), "rev-parse", "MERGE_HEAD"], text=True).strip())
        self.assertEqual(fixed, (worktree / "scripts/tests/test_next_local.py").read_text())
        self.assertEqual(1, self.events().count("claim TV-27"))

    def test_resume_refuses_unverified_pr_without_reclaiming(self):
        started = self.launch("next", "med")
        self.assertEqual(0, started.returncode, started.stderr)
        worktree, = self.root.iterdir()
        before = self.events()
        resumed = self.launch("/resume", "med", str(worktree), RESUME_BRANCH="another",
                              TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(1, resumed.returncode, resumed.stderr)
        self.assertIn("nie można potwierdzić istniejącego PR", resumed.stderr)
        self.assertEqual(before, self.events())

    def test_interactive_git_disables_incidental_maintenance_and_preserves_inherited_config(self):
        result = self.launch(
            "/next", "med", CHECK_GIT_CONFIG="1", GIT_CONFIG_COUNT="2",
            GIT_CONFIG_KEY_0="tripventory.fixture", GIT_CONFIG_VALUE_0="keep",
            GIT_CONFIG_KEY_1="maintenance.auto", GIT_CONFIG_VALUE_1="true",
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("git config keep:false:0:false", self.events())

    def test_interactive_git_normalizes_zero_padded_config_counts(self):
        for count, inherited, fixture in (
            ("00", {}, ""),
            ("01", dict(GIT_CONFIG_KEY_0="tripventory.fixture", GIT_CONFIG_VALUE_0="keep"), "keep"),
        ):
            with self.subTest(count=count):
                result = self.launch("next", "med", CHECK_GIT_CONFIG="1", GIT_CONFIG_COUNT=count, **inherited)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn(f"git config {fixture}:false:0:false", self.events())
                worktree, = self.root.iterdir()
                self.git("worktree", "remove", str(worktree))
                self.git("branch", "-D", "tv-27-example")

    def new_claim_worktree(self):
        started = self.launch("next", "med", SANDBOX_RC="1")
        self.assertEqual(1, started.returncode, started.stderr)
        worktree, = self.root.iterdir()
        git_dir = Path(subprocess.check_output(
            ["git", "-C", str(worktree), "rev-parse", "--absolute-git-dir"], text=True
        ).strip())
        fetch_head = git_dir / "FETCH_HEAD"
        return worktree, fetch_head, self.coord / worktree.name / "claim-attempted"

    def test_existing_unwritable_fetch_head_does_not_consume_claim(self):
        worktree, fetch_head, attempt = self.new_claim_worktree()
        prior = b"previous fetch\n"
        fetch_head.write_bytes(prior)
        fetch_head.chmod(0o400)
        if os.access(fetch_head, os.W_OK):
            self.skipTest("fixture needs a user that cannot write a read-only file")
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(1, denied.returncode, denied.stderr)
        self.assertIn("FETCH_HEAD. Nie zużyto próby", denied.stderr)
        self.assertFalse(attempt.exists())
        self.assertFalse(any(line.startswith("claim ") for line in self.events()))
        self.assertEqual(prior, fetch_head.read_bytes())
        fetch_head.chmod(0o600)
        self.assertEqual(0, self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local").returncode)
        self.assertTrue(attempt.exists())
        self.assertEqual(prior, fetch_head.read_bytes())
        self.assertEqual(0, self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local").returncode)
        self.assertEqual(["claim TV-27"], [line for line in self.events() if line.startswith("claim ")])

    def test_fetch_head_probe_does_not_use_append_or_truncate(self):
        worktree, fetch_head, attempt = self.new_claim_worktree()
        fetch_head.write_text("unchanged")
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local", DENY_NORMAL_FETCH_HEAD_OPEN="1")
        self.assertEqual(1, denied.returncode, denied.stderr)
        self.assertIn("FETCH_HEAD. Nie zużyto próby", denied.stderr)
        self.assertEqual(f"open -w -o nofollow,nonblock -u fetch_probe_fd {fetch_head}", self.events()[-1])
        self.assertFalse(attempt.exists())
        self.assertEqual("unchanged", fetch_head.read_text())

    def test_claim_preflight_never_follows_a_fetch_head_symlink(self):
        worktree, fetch_head, attempt = self.new_claim_worktree()
        target = self.home / "outside-fetch-head"
        target.write_text("unchanged")
        fetch_head.symlink_to(target)
        denied = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(1, denied.returncode, denied.stderr)
        self.assertIn("FETCH_HEAD. Nie zużyto próby", denied.stderr)
        self.assertFalse(attempt.exists())
        self.assertEqual("unchanged", target.read_text())

    def test_operator_can_opt_into_local_checks_or_reject_unknown_mode(self):
        invalid = self.launch("next", "med", TRIPVENTORY_VERIFY_MODE="typo")
        self.assertEqual(1, invalid.returncode)
        self.assertFalse(self.log.exists())
        local = self.launch("next", "med", TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, local.returncode, local.stderr)
        self.assertIn("[verification=local]", self.events()[-1])
        self.assertNotIn("preflight.sh --summary-only --ci-only", self.events()[-1])
        self.assertNotIn("--ci-only", self.procedures("Publish"))

    def test_resume_rejects_legacy_ci_only_checkout_without_starting_model(self):
        started = self.launch("next", "med")
        self.assertEqual(0, started.returncode, started.stderr)
        worktree, = self.root.iterdir()
        before = self.events()
        resumed = self.launch("/resume", "med", str(worktree))
        self.assertEqual(1, resumed.returncode, resumed.stderr)
        self.assertIn("worktree nie obsługuje w pełni ci-only", resumed.stderr)
        self.assertEqual(before, self.events())
        local = self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, local.returncode, local.stderr)
        self.assertIn("resume --last Current launcher instructions", self.events()[-1])
        self.assertEqual(before, self.events()[:-1])

    def test_resume_accepts_compatible_ci_only_checkout_without_reselection(self):
        started = self.launch("next", "med")
        self.assertEqual(0, started.returncode, started.stderr)
        worktree, = self.root.iterdir()
        source = LAUNCHER.parent
        for name in ("preflight.py", "check-changed.sh", "check.sh", "run-web-e2e.sh"):
            shutil.copyfile(source / name, worktree / "scripts" / name)
        shutil.copyfile(source.parent / ".agents/skills/next/SKILL.md",
                        worktree / ".agents/skills/next/SKILL.md")
        before = self.events()
        resumed = self.launch("/resume", "med", str(worktree))
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertIn("resume --last Current launcher instructions", self.events()[-1])
        self.assertEqual(before, self.events()[:-1])

    def test_empty_selection_removes_worktree_without_model(self):
        result = self.launch("next", "med", NO_TICKET="1")
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertEqual(["packet --next med", "packet --next med"], self.events())
        self.assertEqual([], list(self.root.iterdir()))

    def test_empty_queue_refresh_can_find_released_reservation(self):
        result = self.launch("next", "med", NO_TICKET_ONCE="1")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(2, self.events().count("packet --next med"))
        self.assertEqual(1, self.events().count("claim TV-27"))

    def test_ci_refuses_old_main_without_using_checkout_or_model(self):
        (self.repo / "scripts/next-workflow.sh").unlink()
        self.git("add", "-u")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "old origin/main")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.write("scripts/next-workflow.sh", "exit 57  # unreviewed working tree\n")
        result = self.launch("/ci", "300", "a" * 40, TRIPVENTORY_CODEX_BIN="/nonexistent")
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertIn("origin/main nie zawiera", result.stderr)
        self.assertFalse(self.log.exists())

    def test_ci_is_model_free_and_diagnoses_only_a_failed_snapshot(self):
        # A broken paid-provider marker cannot prevent model-free diagnostics.
        marker = self.enable_api()
        marker.chmod(0o644)
        self.assertEqual(0, self.launch("/quit").returncode)
        sha = "a" * 40
        self.write("scripts/next-workflow.sh", "exit 57  # unreviewed working tree\n")
        result = self.launch("/ci", "300", sha, TRIPVENTORY_CODEX_BIN="/nonexistent")
        self.assertEqual(2, result.returncode, result.stderr)
        self.assertEqual([f"ci 300 --expect-head {sha} --once --summary-only"], self.events())
        result = self.launch("/ci", "300", sha, RED="1", TRIPVENTORY_CODEX_BIN="/nonexistent")
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertEqual(f"diagnosis 50312345678 --expect-head {sha}", self.events()[-1])

    def test_local_luna_only(self):
        self.enable_visual()
        marker = self.enable_astra()
        marker.write_text("go:gpt-6-luna\n")
        blocked = self.launch("next", "high")
        self.assertNotEqual(0, blocked.returncode)
        started = self.launch("next", "medium", TERM="dumb")
        self.assertEqual(0, started.returncode, started.stderr)
        self.assertIn("--profile go --model gpt-6-luna", self.events()[-1])
        self.assertIn("provenance codex:gpt-6-luna:med:high:unset", self.events())

    def test_local_go_pool_pins_actual_executor_on_resume(self):
        marker = self.enable_astra()
        marker.write_text("go:gpt-6-luna,glm-5.3\n")
        started = self.launch("next", "med", TERM="dumb", RUN_MODEL="gpt-6-luna high")
        self.assertEqual(0, started.returncode, started.stderr)
        worktree, = self.root.iterdir()
        marker.write_text("go:glm-5.3\n")
        refused = self.launch("/resume", "med", str(worktree), TERM="dumb", TRIPVENTORY_VERIFY_MODE="local")
        self.assertNotEqual(0, refused.returncode)
        marker.write_text("go:gpt-6-luna\n")
        resumed = self.launch("/resume", "med", str(worktree), TERM="dumb", TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertIn("--model gpt-6-luna", self.events()[-1])
        self.assertEqual(1, self.events().count("claim TV-27"))

    def enable_astra(self):
        marker = self.root.parent / "local-model-policy"
        marker.write_text("astra\n")
        marker.chmod(0o600)
        return marker

    def test_owner_local_astra_routes_and_preserves_no_discovery(self):
        self.enable_astra()
        # MED runs native even when Google and Go are not configured.
        result = self.launch("next", "med", RUN_MODEL="gpt-6.3-astra low",
                             TRIPVENTORY_CAPS="web-research,docker", RECORD_CAPS="1")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("provenance codex:gpt-6.3-astra:med:low:unset", self.events())
        self.assertIn("claim caps vision,render,web,docker", self.events())
        self.assertIn("--model gpt-6.3-astra", self.events()[-1])
        self.assertIn('model_reasoning_effort="low"', self.events()[-1])
        self.assertIn("Visual completion gate", self.events()[-1])
        self.assertNotIn("--wait-screenshots", self.events()[-1])
        self.assert_prompt_budget(3200)
        v0 = self.procedures("CI-only wait")
        self.assertIn("--timeout 3600", v0)
        self.assertNotIn("--wait-screenshots", v0)
        notes = self.procedures("Visual completion gate")
        for rule in ("--wait-screenshots", "--require-view", "--recover-screenshots",
                     "adjacent elements", "real interaction", "premium 10/10"):
            self.assertIn(rule, notes)
        self.assertNotIn("research-evidence.json", self.events()[-1])
        self.assertIn("Do not perform independent source discovery", self.events()[-1])
        self.assertIn('web_search="disabled"', self.events()[-1])
        self.assertNotIn("--profile go", self.events()[-1])
        worktree, = self.root.iterdir()
        self.assertEqual(0, self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local").returncode)
        self.assertIn("--model gpt-6.3-astra", self.events()[-1])
        self.assertEqual(1, self.events().count("claim TV-27"))

    def enable_native_exa(self):
        self.enable_astra()
        marker = self.root.parent / "astra-exa.enabled"
        marker.write_text("exa-oauth\n")
        marker.chmod(0o600)
        path = "scripts/research-preflight.py"
        self.write(path, (LAUNCHER.parents[1] / path).read_text())
        self.write("docs/public-fixture.md", "public synthetic fixture\n")
        self.write("AGENTS.md", "# Trusted public fixture instructions\n")
        self.git("add", path, "docs/public-fixture.md", "AGENTS.md")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "native research fixture")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def test_place_rating_brief_follows_pinned_run_on_launch_and_resume(self):
        self.enable_native_exa()
        options = dict(RUN_MODEL="gpt-6.3-astra medium", RUN_ROUTE="research", NATIVE_EXA_ONLINE="1")
        def check_prompt(result):
            self.assertEqual(0, result.returncode, result.stderr)
            prompt = Path(str(self.log) + ".prompt").read_text()
            self.assertIn("## Place rating", prompt)
            self.assertLess(prompt.index("## Place rating"), prompt.index("## Boundaries"))
            for phrase in ("RATING_GUIDE.md", "TV-1101", "Discover", "UNKNOWN", "compared_with",
                           "web_fetch_exa", "within quota", "exact-HEAD CI"):
                self.assertIn(phrase, prompt)

        check_prompt(self.launch("next", "med", PACKET_RUN="  - **Run:**  place-rating· Why: fixture.", **options))
        worktree, = self.root.iterdir()
        check_prompt(self.launch("/resume", "med", str(worktree), TRIPVENTORY_VERIFY_MODE="local", **options))

    def test_native_exa_proof_precedes_claim_and_pins_exact_model(self):
        self.enable_native_exa()
        # Real Homebrew exposes a symlink outside the canonical installation.
        real_cli = Path(self.env["TRIPVENTORY_CODEX_BIN"])
        alias = self.home / "bin" / "codex"
        alias.parent.mkdir()
        alias.symlink_to(real_cli)
        result = self.launch("next", "med", RUN_MODEL="gpt-6.3-astra medium",
                             RUN_ROUTE="research", NATIVE_EXA_ONLINE="1", RECORD_FINAL_CAPS="1",
                             TRIPVENTORY_CODEX_BIN=str(alias), PACKET_RUN="- **Run:** verify · Why: place-rating")
        self.assertEqual(0, result.returncode, result.stderr)
        for suffix in (".native-sandbox-runtime", ".native-probe-runtime"):
            actual = self.log.with_name(self.log.name + suffix).read_text().splitlines()
            self.assertEqual([str(real_cli), str(real_cli.parent)], actual)
        events = self.events()
        self.assertLess(events.index("native-exa-probe"), events.index("claim TV-27"))
        self.assertIn("provenance codex:gpt-6.3-astra:med:medium:unset", events)
        self.assertIn("runtime caps=vision,render,web,web-research model=gpt-6.3-astra", events)
        self.assertIn('mcp_servers.tripventory_exa.enabled_tools=["web_search_exa","web_fetch_exa"]', "\n".join(events))
        self.assertIn('mcp_servers.other={command="/usr/bin/false",enabled=false}', "\n".join(events))
        self.assertIn('web_search="disabled"', "\n".join(events))
        probe_command = self.log.with_name(self.log.name + ".native-probe-command").read_text()
        self.assertIn("--model gpt-6.3-astra", probe_command)
        self.assertIn('model_reasoning_effort="medium"', probe_command)
        self.assertIn('--ephemeral --json', probe_command)
        self.assertIn('network = {enabled = false}', probe_command)
        worktree, = self.root.iterdir()
        self.assertIn(f'"{worktree}/AGENTS.md" = "read"', probe_command)
        self.assertNotIn(f'"{worktree}" = "read"', probe_command)
        self.assertNotIn(f'"{worktree}/.git" = "read"', probe_command)
        sandbox_command = self.log.with_name(self.log.name + ".native-probe-sandbox").read_text()
        self.assertIn('/bin/cat "$2/AGENTS.md"', sandbox_command)
        self.assertIn('/bin/cat "$2/.git/config"', sandbox_command)
        import json
        evidence = json.loads((self.coord / worktree.name / "research-evidence.json").read_text())
        self.assertEqual("codex-exa-oauth", evidence["runtime"])
        self.assertEqual("gpt-6.3-astra", evidence["model"])
        self.assertEqual("medium", evidence["effort"])
        self.assertEqual(3, len(evidence["evidence"]))
        prompt = Path(str(self.log) + ".prompt").read_text()
        self.assertNotIn("## Place rating", prompt)
        self.assert_prompt_budget(4200)
        self.assertIn("Do the next unfinished step now", prompt)
        self.assertIn("Never turn quota exhaustion into UNKNOWN", prompt)
        persistence = self.procedures("Research persistence")
        for rule in ("compare saved work with acceptance", "materially different permitted approach",
                     "continue independent work", "remaining authorized steps", "mandatory stops",
                     "exact remaining items, attempts and missing dependency"):
            self.assertIn(rule, persistence)
        self.assertIn("required vs verified records and fields", prompt)
        self.assertIn("gaps with reasons", prompt)
        self.assertIn("research-evidence.json", prompt)
        self.assertNotIn("checked_source_text", prompt)
        self.assertIn("independent authoritative evidence", prompt)
        self.assertIn("personal travel data, credentials or private sources", prompt)
        self.assertIn("one bounded retry max", prompt)
        self.assertIn("No progress or status calls until terminal result", self.procedures("CI-only wait"))
        self.assertIn("confirmed dirty branch", prompt)
        self.assertIn("Fix actionable failed gates", prompt)
        resumed = self.launch("/resume", "med", str(worktree), RUN_ROUTE="research",
                              NATIVE_EXA_ONLINE="1", TRIPVENTORY_VERIFY_MODE="local")
        self.assertEqual(0, resumed.returncode, resumed.stderr)
        self.assertEqual(1, self.events().count("native-exa-probe"))
        self.assertEqual(1, self.events().count("claim TV-27"))
        self.assertTrue(any("--model gpt-6.3-astra" in event and "resume --last" in event for event in self.events()))
        evidence_path = self.coord / worktree.name / "research-evidence.json"
        marker = self.coord / worktree.name / "native-claim.json"
        self.assertTrue(marker.exists())
        self.assertEqual(0o600, marker.stat().st_mode & 0o777)
        original = evidence_path.read_bytes()
        altered = dict(evidence, revision="b" * 40)
        evidence_path.write_text(json.dumps(altered))
        refused = self.launch("/resume", "med", str(worktree), RUN_ROUTE="research",
                              NATIVE_EXA_ONLINE="1", TRIPVENTORY_VERIFY_MODE="local")
        self.assertNotEqual(0, refused.returncode)
        self.assertIn("niezgodność claimu", refused.stderr)
        evidence_path.write_bytes(original)
        marker.unlink()
        refused = self.launch("/resume", "med", str(worktree), RUN_ROUTE="research",
                              NATIVE_EXA_ONLINE="1", TRIPVENTORY_VERIFY_MODE="local")
        self.assertNotEqual(0, refused.returncode)
        self.assertIn("Brak zachowanego dowodu native Exa", refused.stderr)
        self.assertEqual(1, self.events().count("native-exa-probe"))
        self.assertEqual(1, self.events().count("claim TV-27"))

    def test_native_exa_rejects_symlinked_repository_instructions_before_claim(self):
        self.enable_native_exa()
        instructions = self.repo / "AGENTS.md"
        instructions.unlink()
        instructions.symlink_to("docs/public-fixture.md")
        self.git("add", "AGENTS.md")
        self.git("-c", "user.name=Test", "-c", "user.email=test@example.com",
                 "commit", "-qm", "unsafe instruction fixture")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        result = self.launch("next", "med", RUN_MODEL="gpt-6.3-astra medium",
                             RUN_ROUTE="research", NATIVE_EXA_ONLINE="1")
        self.assertNotEqual(0, result.returncode)
        self.assertNotIn("native-exa-probe", self.events())
        self.assertNotIn("claim TV-27", self.events())

    def test_native_exa_accepts_installed_codex_o_auth_enum(self):
        self.enable_native_exa()
        result = self.launch("next", "med", RUN_MODEL="gpt-6.3-astra medium", RUN_ROUTE="research",
                             NATIVE_EXA_ONLINE="0", NATIVE_EXA_AUTH_STATUS="o_auth")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertLess(self.events().index("native-exa-probe"), self.events().index("claim TV-27"))

    def test_native_exa_rejects_all_other_auth_states(self):
        self.enable_native_exa()
        for status in ("unsupported", "not_logged_in", "not_authenticated", "no_auth", "bearer_token", "unknown", "OAuth", ""):
            with self.subTest(status=status):
                result = self.launch("next", "med", RUN_MODEL="gpt-6.3-astra medium", RUN_ROUTE="research",
                                     NATIVE_EXA_ONLINE="1", NATIVE_EXA_AUTH_STATUS=status)
                self.assertNotEqual(0, result.returncode, result.stderr)
                if self.log.exists():
                    self.assertNotIn("native-exa-probe", self.events())
                    self.assertNotIn("claim TV-27", self.events())

    def test_native_exa_requires_effective_registry_only_exa_enabled(self):
        self.enable_native_exa()
        result = self.launch("next", "med", RUN_MODEL="gpt-6.3-astra medium", RUN_ROUTE="research",
                             NATIVE_EXA_ONLINE="1", NATIVE_EXA_OVERRIDE_IGNORED="1")
        self.assertNotEqual(0, result.returncode, result.stderr)
        if self.log.exists():
            self.assertNotIn("native-exa-probe", self.events())
            self.assertNotIn("claim TV-27", self.events())

    def test_native_exa_auth_wrong_endpoint_or_failed_trace_never_claims_research(self):
        self.enable_native_exa()
        for extra in ({"NATIVE_EXA_ONLINE":"0"}, {"NATIVE_EXA_ONLINE":"1", "NATIVE_EXA_BAD_URL":"1"},
                      {"NATIVE_EXA_ONLINE":"1", "NATIVE_SANDBOX_DENIED":"1"},
                      {"NATIVE_EXA_ONLINE":"1", "NATIVE_PROBE_OFFLINE":"1"}):
            with self.subTest(extra=extra):
                result = self.launch("next", "med", RUN_MODEL="gpt-6.3-astra medium",
                                     RUN_ROUTE="research", **extra)
                self.assertNotEqual(0, result.returncode, result.stderr)
                if self.log.exists():
                    self.assertNotIn("claim TV-27", self.events())
        self.assertEqual(1, sum(e == "native-exa-probe" for e in self.events()))

    def test_native_exa_nonresearch_route_does_not_enable_quota_or_advertise_research(self):
        self.enable_native_exa()
        result = self.launch("next", "med", RUN_MODEL="gpt-6.3-astra low", RUN_ROUTE="base",
                             NATIVE_EXA_ONLINE="1", RECORD_FINAL_CAPS="1")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertNotIn("native-exa-probe", self.events())
        self.assertIn("runtime caps=vision,render,web model=gpt-6.3-astra", self.events())
        self.assertIn("enabled=false", self.events()[-1])

    def test_owner_local_astra_refuses_missing_native_catalog_before_claim(self):
        self.enable_astra()
        result = self.launch("next", "med", RUN_MODEL="gpt-6.3-astra low", NATIVE_MODEL_MISSING="1")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("katalogu zainstalowanego Codex CLI", result.stderr)
        self.assertNotIn("claim TV-27", self.events())

    def test_owner_local_astra_rejects_old_pin_without_reclaim(self):
        result = self.launch("next", "med", RUN_MODEL="glm-5.3 high")
        self.assertEqual(0, result.returncode, result.stderr)
        worktree, = self.root.iterdir()
        self.enable_astra()
        refused = self.launch("/resume", "med", str(worktree))
        self.assertNotEqual(0, refused.returncode)
        self.assertIn("nie zmieniam modelu", refused.stderr)
        self.assertEqual(1, self.events().count("claim TV-27"))

    def test_owner_local_astra_med_medium_and_high_native(self):
        self.enable_astra()
        for tier, model, effort in (("med", "gpt-6.3-astra", "medium"),
                                    ("high", "gpt-6-astra", "high")):
            result = self.launch("next", tier, RUN_MODEL=f"{model} {effort}",
                                 FIXTURE_TIER=tier.title())
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertIn(f"--model {model}", self.events()[-1])
            self.assertIn(f'model_reasoning_effort="{effort}"', self.events()[-1])
            # Fixture claim branch name is shared; remove only test branch/worktree.
            worktree = next(p for p in self.root.iterdir() if p.name.startswith(tier + "-"))
            self.git("worktree", "remove", "--force", str(worktree))
            self.git("branch", "-D", "tv-27-example")

    def test_owner_rating_wave_high_pins_astra_medium_before_claim(self):
        self.enable_native_exa()
        # The real launcher must enforce the selected ticket at the boundary,
        # even if a stale or faulty dispatcher supplied a mismatched model.
        for path in ("scripts/next-packet.py", "scripts/backlog-item.sh"):
            fixture = (self.repo / path).read_text()
            self.write(path, fixture.replace("TV-27", "TV-1285").replace("tv-27", "tv-1285"))
        revision = self.commit_workflow_fixture("Scoped rating follow-up fixture")
        self.git("update-ref", "refs/remotes/origin/main", revision)
        common = dict(RUN_ROUTE="research", NATIVE_EXA_ONLINE="1", FIXTURE_TIER="High")
        for run in ("gpt-6-astra high", "gpt-6.3-astra high"):
            result = self.launch("next", "high", RUN_MODEL=run, **common)
            self.assertNotEqual(0, result.returncode)
            self.assertNotIn("claim TV-1285", self.events())
            self.assertNotIn("native-exa-probe", self.events())
        result = self.launch("next", "high", RUN_MODEL="gpt-6.3-astra medium", **common)
        self.assertEqual(0, result.returncode, result.stderr)
        events = self.events()
        self.assertLess(events.index("native-exa-probe"), events.index("claim TV-1285"))
        self.assertIn("provenance codex:gpt-6.3-astra:high:medium:unset", events)
        self.assertIn("--model gpt-6.3-astra", events[-1])
        self.assertIn('model_reasoning_effort="medium"', events[-1])
        self.assertTrue(any("models=gpt-6-astra,gpt-6.3-astra" in row for row in self.run_events()))
        worktree, = self.root.iterdir()
        import json
        proof = json.loads((self.coord / worktree.name / "research-evidence.json").read_text())
        self.assertEqual(("TV-1285", "gpt-6.3-astra", "medium"),
                         (proof["ticket"], proof["model"], proof["effort"]))

        # Legacy worktrees may lack the ticket file. The canonical branch
        # still identifies this scope, so wrong runtime and route must stop.
        selection = self.coord / worktree.name
        (selection / "ticket").unlink()
        (selection / "runtime").write_text("gpt-6-astra high\n")
        refused = self.launch("/resume", "high", str(worktree), **common)
        self.assertNotEqual(0, refused.returncode)
        self.assertIn("nie zmieniam modelu", refused.stderr)
        (selection / "runtime").write_text("gpt-6.3-astra medium\n")
        (selection / "route").write_text("base\n")
        refused = self.launch("/resume", "high", str(worktree), **common)
        self.assertNotEqual(0, refused.returncode)
        self.assertIn("recorded verified research route", refused.stderr)
        self.assertEqual(1, self.events().count("claim TV-1285"))

    def test_owner_local_astra_low_helium_and_invalid_marker(self):
        marker = self.enable_astra()
        self.enable_visual()
        result = self.launch("next", "low", RUN_MODEL="gemini-helium high", FIXTURE_TIER="Low")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("--model google-ai-plan/gemini-helium#high", self.events()[-1])
        marker.chmod(0o644)
        refused = self.launch("/check")
        self.assertNotEqual(0, refused.returncode)
        self.assertIn("local-model-policy", refused.stderr)

    def test_check_reports_fixed_glm_efforts_and_resume_policy(self):
        result = self.launch("/check")
        self.assertEqual(0, result.returncode, result.stderr + result.stdout)
        self.assertIn("LOW → GLM-5.3 Medium / Go", result.stdout)
        self.assertIn("MED → GLM-5.3 High / Go", result.stdout)
        self.assertIn("HIGH → Neon XHigh / Google AI Ultra", result.stdout)
        self.assertIn("/resume zachowuje zapisany model i wysiłek", result.stdout)
        self.assertFalse(self.log.exists(), "Read-only check must not select or claim a ticket")


@unittest.skipUnless(Path("/usr/bin/git").is_file() and Path("/bin/zsh").is_file(), "Mac bootstrap tools required")
class LocalBootstrapTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="tripventory bootstrap ")
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name).resolve()
        self.repo = self.home / "GitHub" / "tripventory"
        self.repo.mkdir(parents=True)
        self.git("init", "-q")
        self.git("remote", "add", "origin", "https://github.com/mkordas/tripventory.git")
        self.runner = self.repo / "scripts" / "next-local.zsh"
        self.runner.parent.mkdir()
        self.runner.write_text(
            "#!/bin/zsh -f\n"
            '[[ -z "${GIT_DIR+x}" ]] || exit 99\n'
            '[[ "$TRIPVENTORY_BOOTSTRAP_SHA" == "$EXPECTED_BOOTSTRAP_SHA" ]] || exit 98\n'
            'printf "trusted:<%s>\\n" "$@"\n'
        )
        self.git("add", "scripts/next-local.zsh")
        self.git("-c", "user.name=Tripventory test", "-c", "user.email=test@example.invalid",
                 "commit", "-qm", "Trusted runner")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        # A dirty checkout must not replace the script resolved from the trusted ref.
        self.runner.write_text('echo untrusted; exit 97\n')

    def git(self, *args):
        return subprocess.run(
            ["/usr/bin/git", "-C", str(self.repo), *args], check=True, text=True, capture_output=True
        ).stdout

    def launch(self, *args, **env):
        return subprocess.run(
            ["/bin/sh", str(LAUNCHER.with_name("tripventory-bootstrap.sh")), *args],
            cwd=self.home, env={**isolated_tripventory_env(), "HOME": str(self.home),
                                "EXPECTED_BOOTSTRAP_SHA": self.git("rev-parse", "--verify", "HEAD~0").strip(),
                                **env},
            text=True, capture_output=True, timeout=5,
        )

    def test_owner_demo_uses_pinned_blob_for_cli_prompt_and_local_wrapper(self):
        shutil.copyfile(LAUNCHER, self.runner)
        owner = self.runner.parent / "codespaces-owner" / "tripventory.py"
        owner.parent.mkdir()
        owner.write_text("import sys\nassert sys.flags.isolated\nprint(repr(sys.argv[1:]))\n")
        self.git("add", "scripts")
        self.git("-c", "user.name=Tripventory test", "-c", "user.email=test@example.invalid",
                 "commit", "-qm", "Pin owner demo")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        owner.write_text("raise SystemExit(98)\n")
        for args, forwarded in [
            (("start",), ["start"]),
            (("update", "--byair", "my file.json"), ["update", "--byair", "my file.json"]),
            (("status",), ["status"]),
            (("public", "--full"), ["public", "--full"]),
        ]:
            result = self.launch(*args)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(result.stdout.strip(), repr(forwarded))
        for args in [("/demo",), ("/demo", "start"), ("_remote",), ("next", "demo"), ("/next", "demo"), ("next", "typo")]:
            self.assertEqual(self.launch(*args).returncode, 2)
        env = {**isolated_tripventory_env(), "HOME": str(self.home)}
        prompt = subprocess.run(["sh", str(LAUNCHER.with_name("tripventory-bootstrap.sh"))],
                                env=env, input="stop\n", capture_output=True, text=True, timeout=5)
        self.assertEqual(prompt.returncode, 0, prompt.stderr)
        self.assertIn("['stop']", prompt.stdout)
        self.assertIn("next low | next med | next high", prompt.stdout)
        self.assertNotIn("/next ", prompt.stdout)
        self.assertNotIn("/demo", prompt.stdout)
        wrapper = ["bash", str(LAUNCHER.with_name("run-local-demo.sh"))]
        for args, expected in [(["--codespace"], ["start"]), (["--codespace", "resume"], ["resume"]),
                               (["--codespace", "--help"], ["help"])]:
            result = subprocess.run(wrapper + args, env=env, capture_output=True, text=True, timeout=5)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(result.stdout.strip(), repr(expected))
        blocked = subprocess.run(wrapper + ["--codespace", "next", "med"], env=env,
                                 capture_output=True, text=True, timeout=5)
        self.assertEqual(blocked.returncode, 2)
        self.assertIn("Unknown Codespace action", blocked.stderr)
        self.assertFalse((self.home / ".local" / "demo").exists())

    def test_pinned_help_is_read_only_for_shell_prompt_and_wrapper(self):
        shutil.copyfile(LAUNCHER, self.runner)
        owner = self.runner.parent / "codespaces-owner" / "tripventory.py"
        owner.parent.mkdir()
        shutil.copyfile(LAUNCHER.parent / "codespaces-owner" / "tripventory.py", owner)
        self.git("add", "scripts")
        self.git("-c", "user.name=Tripventory test", "-c", "user.email=test@example.invalid",
                 "commit", "-qm", "Pin help")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        owner.write_text("raise SystemExit(98)\n")
        general = self.launch("help")
        self.assertEqual(general.returncode, 0, general.stderr)
        self.assertIn("tripventory start", general.stdout)
        self.assertIn("tripventory next med", general.stdout)
        self.assertNotIn("/demo", general.stdout)
        for flag in ("--help", "-h"):
            self.assertEqual(general.stdout, self.launch(flag).stdout)
        for action in ("public", "start", "rollback", "next", "stop", "diagnose"):
            detail = self.launch("help", action)
            self.assertEqual(detail.returncode, 0, detail.stderr)
            self.assertEqual(detail.stdout, self.launch(action, "--help").stdout)
            self.assertIn("tripventory " + action, detail.stdout)
        self.assertEqual(self.launch("help", "_remote").returncode, 2)
        env = {**isolated_tripventory_env(), "HOME": str(self.home)}
        for script, args, stdin in [
            ("tripventory-bootstrap.sh", [], "help public\n"),
            ("run-local-demo.sh", ["--codespace", "help", "public"], ""),
        ]:
            result = subprocess.run(["bash", str(LAUNCHER.with_name(script)), *args],
                                    env=env, input=stdin, capture_output=True, text=True, timeout=5)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("public --full", result.stdout)
        self.assertFalse((self.home / ".tripventory").exists())
        self.assertFalse((self.home / "Library").exists())

    def test_runs_cached_trusted_ref_without_fetch_and_preserves_args(self):
        # The origin is a real URL but the fixture commit exists only locally.
        result = self.launch("/resume", "med", "my worktree; not shell", GIT_DIR=str(self.home / "absent"))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout, "trusted:</resume>\ntrusted:<med>\ntrusted:<my worktree; not shell>\n")

    def test_ref_does_not_fall_back_to_checkout(self):
        self.git("update-ref", "-d", "refs/remotes/origin/main")
        result = self.launch("next", "low")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("origin/main", result.stderr)
        self.assertNotIn("untrusted", result.stdout)

    def test_wrong_origin_blocks_execution(self):
        self.git("remote", "set-url", "origin", "https://github.com/someone/tripventory.git")
        result = self.launch("/check")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("kanonicznym", result.stderr)
        self.assertEqual(result.stdout, "")

    def test_git_replace_ref_cannot_redirect_runner(self):
        trusted = self.git("rev-parse", "refs/remotes/origin/main").strip()
        self.git("add", "scripts/next-local.zsh")
        self.git("-c", "user.name=Tripventory test", "-c", "user.email=test@example.invalid",
                 "commit", "-qm", "Alternate runner")
        self.git("replace", trusted, "HEAD")
        result = self.launch("/quit", EXPECTED_BOOTSTRAP_SHA=trusted)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout, "trusted:</quit>\n")
