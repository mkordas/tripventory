import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile


class BackendRestoreTest(unittest.TestCase):
    def test_only_intact_first_attempt_exact_revision_is_staged(self):
        script = Path(__file__).resolve().parents[1] / "restore-ci-backend.sh"
        for mode in ("wrong", "runtime", "rerun", "missing", "corrupt", "hash", "wasm", "ok", "cached"):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                gh = root / "gh"
                gh.write_text("""#!/bin/bash
set -eu
if [[ $1 == api ]]; then
    if [[ $MODE == rerun ]]; then echo 2; else echo 1; fi
    exit
fi
[[ "$6" == --name && "$8" == --dir ]]
cp -r "$7" "$9"
""")
                gh.chmod(0o755)
                identity = root / "web-e2e-revision"
                identity.mkdir()
                (identity / "web-e2e-revision.txt").write_text(("b" if mode == "wrong" else "a")*40)
                (identity / "ci-wasm-cache-key.txt").write_text("other" if mode == "runtime" else "key")
                dist = root / ("composeApp/build/dist/wasmJs/productionExecutable"
                               if mode == "cached" else "web-e2e-wasm-dist")
                dist.mkdir(parents=True)
                files = ("index.html", "composeApp.js", "app.wasm")
                for name in files:
                    (dist / name).write_bytes(b"content")
                (identity / "ci-wasm-manifest.json").write_text(json.dumps(
                    {name: hashlib.sha256(b"content").hexdigest() for name in files},
                    sort_keys=True, separators=(",", ":")) + "\n")
                if mode != "cached":
                    (dist / "preview-web-mode.txt").write_text("production-v1")
                if mode == "wasm":
                    (dist / "app.wasm").write_bytes(b"modified")
                jar = root / "web-e2e-backend-jar/backend-test.jar"
                jar.parent.mkdir()
                with zipfile.ZipFile(jar, "w") as archive:
                    archive.writestr("test", "content")
                if mode == "corrupt":
                    jar.write_bytes(b"partial")
                (identity / "backend.sha256").write_text(hashlib.sha256(jar.read_bytes()).hexdigest())
                if mode == "hash":
                    with zipfile.ZipFile(jar, "a") as archive:
                        archive.writestr("extra", "modified")
                if mode == "missing":
                    jar.unlink()
                output = root / "output"
                env = dict(os.environ, PATH=tmp + ":" + os.environ["PATH"], MODE=mode,
                           RUNNER_TEMP=tmp, SOURCE_RUN="123", GITHUB_REPOSITORY="o/r",
                           GITHUB_SHA="a"*40, EXPECTED_KEY="key", GITHUB_OUTPUT=str(output),
                           WASM_REUSE=str(mode == "cached").lower())
                result = subprocess.run(["bash", script], cwd=root, env=env, capture_output=True)
                valid = mode in ("ok", "cached")
                self.assertEqual(valid, result.returncode == 0, result.stderr)
                self.assertEqual(valid, output.exists())
                self.assertFalse((root / "backend").exists())
                if valid:
                    staged = Path(output.read_text().strip().split("=", 1)[1])
                    self.assertEqual(jar.read_bytes(), (staged / jar.relative_to(root)).read_bytes())
                    self.assertFalse((staged / "web-e2e-wasm-dist/preview-web-mode.txt").exists())
