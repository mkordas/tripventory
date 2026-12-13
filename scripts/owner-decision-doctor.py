#!/usr/bin/env python3
"""Check structural owner-decision invariants, not arbitrary prose semantics."""
import argparse
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs"
# Update these policies together with an explicit new owner decision, never to
# waive a failed qualification. Dependencies may be direct or transitive.
GATES = {
    "TV-408": {"TV-410"}, "TV-409": {"TV-408"},
    "TV-802": {"TV-888"}, "TV-803": {"TV-888"},
    "TV-836": {"TV-802", "TV-803", "TV-817", "TV-888"},
    "TV-889": {"TV-825"}, "TV-890": {"TV-871"},
    "TV-729": {"TV-724"}, "TV-730": {"TV-725", "TV-729"},
    "TV-731": {"TV-726"}, "TV-732": {"TV-727", "TV-729"},
    "TV-733": {"TV-728"},
    "TV-711": {"TV-710", "TV-730", "TV-724", "TV-725"},
    "TV-734": {"TV-710", "TV-731", "TV-726"},
    "TV-735": {"TV-710", "TV-732", "TV-724", "TV-727"},
    "TV-736": {"TV-710", "TV-733", "TV-728"},
    "TV-611": {"TV-608"}, "TV-612": {"TV-609"},
    "TV-613": {"TV-610"}, "TV-518": {"TV-547"},
    "TV-275": {"TV-720"},
}


def read(path):
    return path.read_text(encoding="utf-8")


def parse_backlog(source, overrides):
    tickets = {}
    redirects = {}
    for match in re.finditer(
        r"^### (TV-\d+)\s*-\s*[^\n]+\n(\*\*[A-Z][^\n]*)", source, re.M
    ):
        tid, row = match.groups()
        state = row.split("**")[1]
        dep = re.search(r"· Depends:\s*([^·\n]+)", row)
        tickets[tid] = (overrides.get(tid, state),
                        set(re.findall(r"TV-\d+", dep[1])) if dep else set())
        if state == "CONSOLIDATED":
            target = re.search(r"· MergedInto:\s*(TV-\d+)", row)
            if target:
                redirects[tid] = target[1]
    for tid, target in redirects.items():
        state = tickets.get(target, ("", set()))[0]
        tickets[tid] = (state if state.startswith("IMPLEMENTED") else "CONSOLIDATED",
                        tickets[tid][1])
    return tickets


def check(backlog, ledger, digest, overrides):
    tickets = parse_backlog(backlog, overrides)
    errors = []

    def ancestors(tid):
        visited = set()
        todo = list(tickets.get(tid, ("", set()))[1])
        while todo:
            dep = todo.pop()
            if dep not in visited:
                visited.add(dep)
                todo.extend(tickets.get(dep, ("", set()))[1])
        return visited

    ids = set(re.findall(r"^\|\s*(?:\*\*)?(?:\x60)?((?:OD|OP)-\d+)", ledger, re.M))
    header = next((line for line in digest.splitlines()
                   if line.startswith("## 3. Epic index")), "")
    for prefix in ("OD", "OP"):
        numbers = [int(x.split("-")[1]) for x in ids if x.startswith(prefix + "-")]
        advertised = re.search(rf"{prefix}-01[–-](\d+)", header)
        if not numbers or not advertised or int(advertised[1]) != max(numbers):
            errors.append(f"{prefix}: stale or missing decision range in Context Digest")
    for tid in ("OD-38", "OD-40", "OD-41", "OD-42", "OD-49", "OD-50", "OP-05", "OP-06", "OD-51"):
        if tid not in ids:
            errors.append(f"{tid}: missing owner ledger entry")
    for tid, gates in GATES.items():
        missing = (gates - ancestors(tid)) | (gates - tickets.keys())
        if tid not in tickets or missing:
            errors.append(f"{tid}: missing required decision/evidence gates {sorted(missing)}")
        if tickets.get(tid, ("", set()))[0].startswith("IMPLEMENTED"):
            pending = sorted(g for g in gates
                             if not tickets.get(g, ("", set()))[0].startswith("IMPLEMENTED"))
            if pending:
                errors.append(f"{tid}: implemented before required gates {pending}")
    if tickets.get("TV-886", ("", set()))[0] != "POSTPONED":
        errors.append("TV-886: OD-41 rejects Memory Scan; must remain POSTPONED")
    for tid, (state, _) in tickets.items():
        if tid != "TV-886" and state != "POSTPONED" and "TV-886" in ancestors(tid):
            errors.append(f"{tid}: depends on rejected Memory Scan TV-886")
    for tid in ("TV-888", "TV-725", "TV-726", "TV-727", "TV-728"):
        state = tickets.get(tid, ("", set()))[0]
        if state == "EXTERNAL CONFIG REQUIRED" and overrides.get(tid) != state:
            errors.append(f"{tid}: delegated qualification must be dispatchable by default; record exceptions in status")
    advertised = re.search(r"Next Horizon TV-324[–-]TV-(\d+)", header)
    if not advertised or int(advertised[1]) < 410:
        errors.append("Context Digest: rank calibration TV-410 missing from Next Horizon range")
    return errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    backlog = read(DOCS / "implementation/NEXT_BACKLOG.md")
    ledger = read(DOCS / "architecture/OWNER_DECISIONS.md")
    digest = read(DOCS / "agent/CONTEXT_DIGEST.md")
    overrides = {}
    for path in (DOCS / "implementation/status").glob("TV-*.md"):
        m = re.search(r"^\*\*Status:\*\*\s*([^\n(]+)", read(path), re.M)
        if m:
            overrides[path.stem] = m[1].strip()
    errors = check(backlog, ledger, digest, overrides)
    if errors:
        print("\n".join(errors))
        return 2
    if args.self_test:
        # Mutate one invariant at a time; each failure must identify its cause.
        def replace_deps(tid, deps):
            return re.sub(r"(^### " + tid + r" - [^\n]+\n[^\n]*?· Depends: )[^·\n]+",
                          lambda m: m[1] + deps + " ", backlog, flags=re.M)
        cases = [
            (backlog, ledger, re.sub(r"OD-01[–-]\d+", "OD-01–00", digest), overrides, "OD: stale"),
            (backlog, ledger, digest, dict(overrides, **{"TV-886": "PLANNED"}), "TV-886: OD-41"),
            (replace_deps("TV-408", "none"), ledger, digest, overrides, "TV-408: missing"),
            (backlog, ledger, digest, dict(overrides, **{"TV-409": "IMPLEMENTED", "TV-408": "PLANNED"}), "TV-409: implemented"),
            (replace_deps("TV-802", "TV-886"), ledger, digest, dict(overrides, **{"TV-802": "PLANNED"}), "TV-802: depends on rejected"),
        ]
        for b, l, d, s, expected in cases:
            if not any(expected in error for error in check(b, l, d, s)):
                raise AssertionError(f"Regression case not detected: {expected}")
        print(f"Owner Decision Doctor: {len(cases)} negative regression cases passed")
    print("Owner Decision Doctor: structural checks passed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
