import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


class PreflightPushTests(unittest.TestCase):
    def test_exact_verified_head_only_and_never_push_on_failure(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "scripts").mkdir()
            (root / "bin").mkdir()
            shutil.copyfile(ROOT / "scripts/preflight-push.sh", root / "scripts/preflight-push.sh")
            shutil.copyfile(ROOT / "scripts/next-packet.py", root / "scripts/next-packet.py")
            (root / "scripts/preflight.sh").write_text('[[ ${CHANGE_PUSH_ORIGIN:-0} == 0 ]] || touch "$EVENTS.changed-origin"\nexit "${PREFLIGHT_RC}"\n')
            mock = root / "bin/git"
            mock.write_text("""#!/bin/bash
if [[ $1 == -C && $3 == remote && $4 == get-url ]]; then
  if [[ $5 == --push ]]; then
    if [[ -e "$EVENTS.changed-origin" ]]; then echo https://github.com/elsewhere/tripventory.git; else echo "${PUSH_ORIGIN:-https://github.com/mkordas/tripventory.git}"; fi
  else echo "${FETCH_ORIGIN:-https://github.com/mkordas/tripventory.git}"; fi
  exit 0
fi
case "$1" in
branch) echo tv-27-example;;
remote) echo https://github.com/mkordas/tripventory.git;;
rev-parse) printf '%040d\\n' 1;;
ls-remote) printf '%040d\\trefs/heads/tv-27-example\\n' 2;;
merge-base) exit 0;;
status) [[ ${DIRTY:-0} == 0 ]] || echo ' M changed';;
push) printf '%s\\n' "$*" >> "$EVENTS";;
*) exit 99;;
esac
""")
            mock.chmod(0o755)
            gh = root / "bin/gh"
            gh.write_text(r"""#!/bin/bash
while [[ $# -gt 0 && $1 != --jq ]]; do shift; done
[[ $# == 2 ]] || exit 99
number=300
if [[ ${REPLACED:-0} == 1 ]]; then
  [[ ! -e "$EVENTS.seen" ]] || number=301
  touch "$EVENTS.seen"
fi
jq -r "$2" <<JSON
[{"number":$number,"state":"${PR_STATE:-open}","draft":${DRAFT:-true},
  "base":{"ref":"main","repo":{"full_name":"mkordas/tripventory"}},
  "head":{"ref":"tv-27-example","sha":"0000000000000000000000000000000000000002","repo":{"full_name":"mkordas/tripventory"}}}]
JSON
""")
            gh.chmod(0o755)
            events = root / "events"
            env = dict(os.environ, PATH=str(root / "bin") + ":" + os.environ["PATH"], EVENTS=str(events))
            def run(**kwargs):
                return subprocess.run(["bash", str(root / "scripts/preflight-push.sh"), "tv-27-example"],
                                      capture_output=True, text=True, env=dict(env, **kwargs))
            self.assertEqual(1, run(PREFLIGHT_RC="1").returncode)
            self.assertFalse(events.exists())
            self.assertEqual(2, run(PREFLIGHT_RC="0", DIRTY="1").returncode)
            self.assertFalse(events.exists())
            self.assertEqual(2, run(PREFLIGHT_RC="0", PR_STATE="closed").returncode)
            self.assertFalse(events.exists())
            self.assertEqual(2, run(PREFLIGHT_RC="0", REPLACED="1").returncode)
            self.assertEqual(2, run(PREFLIGHT_RC="0", TRIPVENTORY_EXPECT_PR="301").returncode)
            self.assertFalse(events.exists())
            self.assertEqual(0, run(PREFLIGHT_RC="0", DRAFT="false", TRIPVENTORY_EXPECT_PR="300").returncode)
            self.assertIn("push origin", events.read_text())
            events.unlink()
            for kwargs in (dict(FETCH_ORIGIN="https://FIXTURE_SECRET@github.com/mkordas/other.git"),
                           dict(PUSH_ORIGIN="https://FIXTURE_SECRET@github.com/elsewhere/tripventory.git"),
                           dict(CHANGE_PUSH_ORIGIN="1")):
                with self.subTest(kwargs=kwargs):
                    result = run(PREFLIGHT_RC="0", **kwargs)
                    self.assertEqual(2, result.returncode, result.stderr)
                    self.assertFalse(events.exists())
                    self.assertNotIn("FIXTURE_SECRET", result.stdout + result.stderr)
                    Path(str(events) + ".changed-origin").unlink(missing_ok=True)
            result = run(PREFLIGHT_RC="0", FETCH_ORIGIN="https://FIXTURE_SECRET@github.com/mkordas/tripventory.git",
                         PUSH_ORIGIN="https://FIXTURE_SECRET@github.com/mkordas/tripventory.git")
            self.assertNotIn("FIXTURE_SECRET", result.stdout + result.stderr)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertIn("PREFLIGHT_EXIT=0", result.stdout)
            self.assertEqual(f"push origin {'1'.zfill(40)}:refs/heads/tv-27-example", events.read_text().strip())
