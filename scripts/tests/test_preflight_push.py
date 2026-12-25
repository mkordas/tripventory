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
            (root / "scripts/preflight.sh").write_text('exit "${PREFLIGHT_RC}"\n')
            mock = root / "bin/git"
            mock.write_text("""#!/bin/bash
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
            gh.write_text("#!/bin/bash\n[[ \"$*\" == *'.draft == true'* ]] || exit 99\n[[ ${CLOSED:-0} == 0 && ${READY:-0} == 0 ]] && printf 'tv-27-example\\t%040d\\n' 2\n")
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
            self.assertEqual(2, run(PREFLIGHT_RC="0", CLOSED="1").returncode)
            self.assertFalse(events.exists())
            self.assertEqual(2, run(PREFLIGHT_RC="0", READY="1").returncode)
            self.assertFalse(events.exists())
            result = run(PREFLIGHT_RC="0")
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertIn("PREFLIGHT_EXIT=0", result.stdout)
            self.assertEqual(f"push origin {'1'.zfill(40)}:refs/heads/tv-27-example", events.read_text().strip())
