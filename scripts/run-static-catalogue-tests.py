"""Run the JVM lane's independent unittest files with at most two workers."""

from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import subprocess
import sys

# The two December 22 JVM profiles (jobs 157849735753 and 157853234426)
# put these four suites far ahead of the others. Start the longest first so
# the slower preview suite does not become an almost-individual tail.
SLOW_FILES = (
    "test_preview_controls.py",
    "test_generate_art_registry.py",
    "test_airline_brand_rasters.py",
    "test_preflight.py",
)
SCHEDULING_PRIORITY = {name: index for index, name in enumerate(SLOW_FILES)}


def select_files(root, web_bundle_selected):
    excluded = {"test_pr_head_age.py", "test_e2e_run_metrics.py", "test_e2e_shards.py"}
    if web_bundle_selected:
        excluded.update({
            "test_ci_wasm_cache_key.py", "test_run_web_e2e.py",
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
        # Submit long files first; report every result in stable filename order.
        scheduled = sorted(files, key=lambda path: SCHEDULING_PRIORITY.get(path.name, len(SLOW_FILES)))
        results = {path: workers.submit(run_file, path) for path in scheduled}
        for path in files:
            result = results[path].result()
            print(f"--- {path.name} ---")
            print(result.stdout, end="")
            failed |= result.returncode != 0
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(run(Path("scripts/tests"), os.getenv("WEB_BUNDLE_SELECTED") == "true"))
