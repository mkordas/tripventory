import importlib.util
import json
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location("probe", Path(__file__).resolve().parents[1] / "research-preflight.py")
probe = importlib.util.module_from_spec(spec)
spec.loader.exec_module(probe)


def trace(count=3, *, distinct=True, fetched=True, discovered=True, valid_fact=True):
    events = []
    lines = []
    for i in range(count):
        host = f"authority{i}.example.org" if distinct else "authority.example.org"
        url = f"https://{host}/facts/{i}"
        fact = f"Representative fact about public entry {i}"
        if discovered:
            events.append({"type": "tool_use", "part": {"tool": "websearch", "state": {
                "status": "completed", "output": f"Search result {url}"}}})
        if fetched:
            events.append({"type": "tool_use", "part": {"tool": "webfetch", "state": {
                "status": "completed", "input": {"url": url}, "output": fact}}})
        lines.append(f"EVIDENCE\t{url}\t{fact if valid_fact else 'Invented textual claim about the entry'}")
    events.append({"type": "text", "part": {"text": "\n".join(lines)}})
    return "\n".join(map(json.dumps, events))


class ResearchPreflightTest(unittest.TestCase):
    def test_exact_discovery_open_and_source_text(self):
        self.assertEqual(3, len(probe.evidence_from_events(trace())))

    def test_insufficient_or_invented_evidence_never_passes(self):
        for raw in (trace(count=2), trace(distinct=False), trace(fetched=False),
                    trace(discovered=False), trace(valid_fact=False), "not json",
                    trace() + '\n{"type":"error"}'):
            with self.subTest(raw=raw):
                self.assertEqual([], probe.evidence_from_events(raw))

    def test_exact_url_not_prefix_and_no_non_public_sources(self):
        raw = trace().replace("Search result https://authority0.example.org/facts/0",
                              "Search result https://authority0.example.org/facts/0/not-that-page")
        self.assertEqual([], probe.evidence_from_events(raw))
        for host in ("127.0.0.1", "192.168.1.1", "service.local", "private.internal", "localhost"):
            self.assertEqual([], probe.evidence_from_events(trace().replace("authority0.example.org", host)))

    def test_non_airport_authority_can_supply_three_separate_pages(self):
        self.assertEqual(3, len(probe.evidence_from_events(trace(distinct=False), distinct_hosts=False)))

    def test_fragment_variants_of_one_document_are_not_three_pages(self):
        raw = trace(distinct=False)
        for i in range(3):
            raw = raw.replace(f"/facts/{i}", f"/facts#section{i}")
        self.assertEqual([], probe.evidence_from_events(raw, distinct_hosts=False))
