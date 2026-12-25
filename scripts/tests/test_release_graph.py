"""The release candidate ticket (TV-1070) must depend on every mandatory release item.

Reads the production readiness criteria, the design defect register and the backlog, and
checks the release graph in both directions:

- every ticket a criterion or a defect names is implemented or in TV-1070's closure;
- nothing in the closure is deferred, missing or declared optional;
- every open P0 ticket is either in the closure or explicitly listed as outside the release.

The closure follows `Depends:` and `ReleaseRequires:` edges, with `status/TV-xxx.md` overriding
the backlog status line.
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BACKLOG = ROOT / "docs/implementation/NEXT_BACKLOG.md"
STATUS_DIR = ROOT / "docs/implementation/status"
READINESS = ROOT / "docs/product/PRODUCTION_READINESS.md"
DESIGN_AUDIT = ROOT / "docs/product/DESIGN_AUDIT_2026-12-19.md"
RELEASE = "TV-1070"
OPEN = {"PLANNED", "BLOCKED", "PARTIAL", "IN_PROGRESS", "EXTERNAL CONFIG REQUIRED"}
ID = re.compile(r"TV-(\d+)(?:\s*[–-]\s*TV-(\d+))?")


def ticket_ids(text):
    """Every TV id in text, with `TV-a–TV-b` ranges expanded."""
    ids = []
    for match in ID.finditer(text):
        start = int(match.group(1))
        end = int(match.group(2) or start)
        ids.extend(f"TV-{n}" for n in range(start, end + 1))
    return ids


def field(line, name):
    match = re.search(rf"{name}: ([^·]*)", line)
    return ticket_ids(match.group(1)) if match else []


def status_override(tid, status_dir):
    path = status_dir / f"{tid}.md"
    if not path.is_file():
        return None
    for line in path.read_text(encoding="utf-8").splitlines():
        match = re.match(r"\*\*Status:\*\*\s*([A-Z_]+(?: [A-Z_]+)*)", line.strip())
        if match:
            return match.group(1)
    return None


def parse_backlog(text, status_dir=STATUS_DIR):
    tickets = {}
    for block in re.split(r"(?m)^(?=### TV-\d+ )", text)[1:]:
        lines = block.split("\n")
        tid = re.match(r"### (TV-\d+)", lines[0]).group(1)
        head = lines[1] if len(lines) > 1 else ""
        status = re.match(r"\*\*([A-Z_ ]+)\*\*", head)
        priority = re.search(r"· (P\d) ·", head)
        tickets[tid] = {
            "status": status_override(tid, status_dir) or (status.group(1) if status else "?"),
            "priority": priority.group(1) if priority else None,
            "edges": field(head, "Depends") + field(head, "ReleaseRequires"),
            "block": block,
        }
    return tickets


def closure(tickets, root):
    seen, todo = set(), [root]
    while todo:
        for dep in tickets.get(todo.pop(), {}).get("edges", []):
            if dep not in seen:
                seen.add(dep)
                todo.append(dep)
    return seen


def section(text, heading):
    """The body of a `###` section, up to the next heading of any level."""
    start = text.index(heading) + len(heading)
    end = re.compile(r"(?m)^#{1,3} ").search(text, start)
    return text[start:end.start() if end else len(text)]


def criteria_tickets(readiness):
    found = {}
    for row in re.findall(r"(?m)^\| (R\d+) \|.*\| ([^|]*) \|$", readiness):
        criterion, cell = row
        if criterion != "R12":
            found[criterion] = ticket_ids(cell)
    return found


def defect_tickets(audit):
    register = section(audit, "## Defect register")
    found = {}
    for defect, cell in re.findall(r"(?m)^\| ([DC]\d+) \|.*\| ([^|]*) \|$", register):
        found[defect] = ticket_ids(cell)
    return found


class ParserTest(unittest.TestCase):
    def test_ranges_expand_and_release_requires_counts_as_an_edge(self):
        self.assertEqual(ticket_ids("TV-11–TV-13, TV-20"), ["TV-11", "TV-12", "TV-13", "TV-20"])
        text = (
            "### TV-1 - Release\n**PLANNED** · High · M · P0 · Depends: TV-2 · Lanes: a\n"
            "### TV-2 - Gate\n**PLANNED** · Med · M · P0 · Depends: none · ReleaseRequires: TV-3 · Lanes: b\n"
            "### TV-3 - Leaf\n**PLANNED** · Low · S · P1 · Depends: none · Lanes: c\n"
        )
        tickets = parse_backlog(text, status_dir=Path("/nonexistent"))
        self.assertEqual(closure(tickets, "TV-1"), {"TV-2", "TV-3"})


class ReleaseGraphTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tickets = parse_backlog(BACKLOG.read_text(encoding="utf-8"))
        cls.closure = closure(cls.tickets, RELEASE)
        cls.readiness = READINESS.read_text(encoding="utf-8")
        cls.optional = {
            t for t in ticket_ids(section(cls.readiness, "### Not release blockers")) if t in cls.tickets
        }
        cls.outside_p0 = {
            t for t in ticket_ids(section(cls.readiness, "### Active P0 work outside the release")) if t in cls.tickets
        }

    def released(self, tid):
        return self.tickets.get(tid, {}).get("status") == "IMPLEMENTED" or tid in self.closure

    def test_every_criterion_ticket_is_released(self):
        criteria = criteria_tickets(self.readiness)
        # A changed table layout must fail here, not silently yield no criteria.
        self.assertEqual(sorted(criteria, key=lambda c: int(c[1:])), [f"R{i}" for i in range(1, 12)])
        # The only exemptions are alternatives the criterion itself states. Listing a criterion ticket as
        # optional or outside the release never exempts it on its own.
        alternatives = {"R9": ({"TV-825"}, "or shipped switched off")}
        for criterion, (_, wording) in alternatives.items():
            row = re.search(rf"(?m)^\| {criterion} \|.*$", self.readiness).group(0)
            self.assertIn(wording, row, f"{criterion} no longer states its alternative")
        missing = {
            criterion: [t for t in ids if not self.released(t) and t not in alternatives.get(criterion, (set(),))[0]]
            for criterion, ids in criteria.items()
        }
        self.assertEqual({k: v for k, v in missing.items() if v}, {}, "add these to TV-1070 Depends")

    def test_the_first_release_with_ratings_requires_the_publication_guard(self):
        if self.tickets.get("TV-902", {}).get("status") != "IMPLEMENTED":
            return
        self.assertIn("TV-1092", criteria_tickets(self.readiness)["R7"])
        self.assertIn("TV-1092", self.closure)
        self.assertNotIn("TV-1092", self.optional)

    def test_every_defect_owner_is_released(self):
        defects = defect_tickets(DESIGN_AUDIT.read_text(encoding="utf-8"))
        self.assertGreater(len(defects), 20)
        missing = {d: [t for t in ids if not self.released(t)] for d, ids in defects.items()}
        self.assertEqual({k: v for k, v in missing.items() if v}, {}, "add these to TV-1070 Depends")

    def test_closure_has_no_missing_deferred_or_optional_ticket(self):
        bad = sorted(
            (t, self.tickets.get(t, {}).get("status", "missing"))
            for t in self.closure
            if t not in self.tickets or self.tickets[t]["status"] in {"DEFERRED", "POSTPONED", "?"}
        )
        self.assertEqual(bad, [])
        contradictions = sorted(
            t for t in self.closure & (self.optional | self.outside_p0) if self.tickets[t]["status"] != "IMPLEMENTED"
        )
        self.assertEqual(contradictions, [], "a release dependency is also declared optional")

    def test_optional_work_uses_priority_not_deferred_state(self):
        declared = parse_backlog(BACKLOG.read_text(encoding="utf-8"), status_dir=Path("/nonexistent"))
        deferred = sorted(t for t, item in declared.items() if item["status"] == "DEFERRED")
        self.assertEqual(deferred, [], "Use PLANNED/P2 for defined optional development; retain genuine prerequisites and release gates")

    def test_every_open_p0_ticket_is_released_or_declared_outside(self):
        undeclared = sorted(
            t for t, v in self.tickets.items()
            if t != RELEASE and v["priority"] == "P0" and v["status"] in OPEN
            and t not in self.closure and t not in self.outside_p0 and t not in self.optional
        )
        self.assertEqual(undeclared, [], "add to TV-1070 Depends or to 'Active P0 work outside the release'")

    def test_release_map_lists_only_released_tickets(self):
        block = self.tickets[RELEASE]["block"]
        mapped = re.findall(r"(?m)^  - (R\d+) [^:]*: (.*)$", block)
        self.assertGreaterEqual(len(mapped), 11)
        missing = sorted({t for _, cell in mapped for t in ticket_ids(cell) if t != RELEASE and not self.released(t)})
        self.assertEqual(missing, [])


if __name__ == "__main__":
    unittest.main()
