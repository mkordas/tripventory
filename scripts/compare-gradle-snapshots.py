"""Compare extracted automatic and managed GitHub dependency snapshots on main."""
import json
import re
import sys
from pathlib import Path


def graph(snapshot):
    # The two actions name the root manifest after their own workflow/job.
    manifest, = snapshot["manifests"].values()
    if not manifest["resolved"]:
        raise ValueError("Empty dependency graph")
    return {key: {**node, "dependencies": sorted(node["dependencies"])}
            for key, node in manifest["resolved"].items()}


def compare(auto, managed):
    if (auto["ref"] != "refs/heads/main" or auto["ref"] != managed["ref"]
            or not re.fullmatch("[0-9a-f]{40}", auto["sha"]) or auto["sha"] != managed["sha"]):
        raise ValueError("Use snapshots from the same main commit")
    before, after = graph(auto), graph(managed)
    changes = sorted(k for k in before.keys() | after.keys() if before.get(k) != after.get(k))
    print(f'{auto["sha"]} automatic={len(before)} managed={len(after)} differences={len(changes)}')
    for key in changes:
        print("missing" if key not in after else "added" if key not in before else "changed", key)
    return bool(changes)


if __name__ == "__main__":
    sys.exit(compare(*(json.loads(Path(path).read_text()) for path in sys.argv[1:])))
