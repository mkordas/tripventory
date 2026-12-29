import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile


class BackendRestoreTest(unittest.TestCase):
    def test_only_intact_first_attempt_exact_revision_is_installed(self):
        script = Path(__file__).resolve().parents[1] / "restore-ci-backend.sh"
        for mode in ("wrong", "rerun", "missing", "corrupt", "ok"):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                gh = root / "gh"
                gh.write_text("""#!/bin/bash
set -eu
if [[ $1 == api ]]; then
    if [[ $MODE == rerun ]]; then echo 2; else echo 1; fi
    exit
fi
dir=${!#}
mkdir -p "$dir"/web-e2e-{revision,backend-jar}
echo "$REVISION" > "$dir/web-e2e-revision/web-e2e-revision.txt"
if [[ $MODE != missing ]]; then cp source.jar "$dir/web-e2e-backend-jar/backend-test.jar"; fi
""")
                gh.chmod(0o755)
                with zipfile.ZipFile(root / "source.jar", "w") as archive:
                    archive.writestr("test", "content")
                if mode == "corrupt":
                    (root / "source.jar").write_bytes(b"partial")
                env = dict(os.environ, PATH=tmp + ":" + os.environ["PATH"], MODE=mode,
                           RUNNER_TEMP=tmp, SOURCE_RUN="123", GITHUB_REPOSITORY="o/r",
                           GITHUB_SHA="a"*40, REVISION=("b" if mode == "wrong" else "a")*40)
                result = subprocess.run(["bash", script], cwd=root, env=env, capture_output=True)
                self.assertEqual(mode == "ok", result.returncode == 0, result.stderr)
                self.assertEqual(mode == "ok", (root / "backend/build/libs/backend-test.jar").exists())
