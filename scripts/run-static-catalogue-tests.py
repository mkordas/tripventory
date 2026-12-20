"""Run the JVM lane's independent unittest files with at most two workers."""

from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import subprocess
import sys


def select_files(root, web_bundle_selected):
    excluded = {"test_pr_head_age.py", "test_e2e_run_metrics.py"}
    if web_bundle_selected:
        excluded.update({
            "test_ci_wasm_cache_key.py", "test_run_web_e2e.py", "test_e2e_shards.py",
        })
    return sorted(
        p for p in root.glob("test_*.py")
        if not p.name.startswith("test_pr_screenshot") and p.name not in excluded
    )


def run_file(path):
    # A separate interpreter keeps module globals, working-directory changes and
    # unittest fixtures isolated while allowing subprocess-heavy suites to overlap.
    return subprocess.run(
        [sys.executable, "-m", "unittest", "discover", "-s", str(path.parent), "-p", path.name],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        check=False,
    )


def run(root, web_bundle_selected):
    files = select_files(root, web_bundle_selected)
    if not files:
        print("No static catalogue unittest files found", file=sys.stderr)
        return 1
    failed = False
    with ThreadPoolExecutor(max_workers=2) as workers:
        # Keep log order deterministic regardless of scheduling/completion order.
        for path, result in zip(files, workers.map(run_file, files), strict=True):
            print(f"--- {path.name} ---")
            print(result.stdout, end="")
            failed |= result.returncode != 0
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(run(Path("scripts/tests"), os.getenv("WEB_BUNDLE_SELECTED") == "true"))
