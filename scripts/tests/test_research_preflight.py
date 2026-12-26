import importlib.util
import json
from pathlib import Path
import unittest
import os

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


def coordinate_trace(sample, *, wrong_query=False, repeated=False, unrelated=False):
    events = []
    lines = []
    for i, subject in enumerate(sample):
        url = f"https://authority{i}.example.org/places/{i}"
        fact = f"An official description of {subject.replace('-', ' ')} for visitors"
        query = "unrelated search" if wrong_query else subject.replace("-", " ") + " official"
        events.extend([
            {"type": "tool_use", "part": {"tool": "websearch", "state": {
                "status": "completed", "input": {"query": query}, "output": f"Result {url}"}}},
            {"type": "tool_use", "part": {"tool": "webfetch", "state": {
                "status": "completed", "input": {"url": url}, "output": fact}}},
        ])
        claimed = "unrelated-sight" if unrelated else sample[0] if repeated else subject
        lines.append(f"EVIDENCE\t{claimed}\t{url}\t{fact}")
    events.append({"type": "text", "part": {"text": "\n".join(lines)}})
    return "\n".join(map(json.dumps, events))


def native_trace(*, wrong_server=False, fake_url=False, missing_fetch=False,
                 wrong_body=False, wrong_query=False, missing_turn=False, wrong_order=False):
    events, lines = [], []
    for i, subject in enumerate(("alpha", "beta", "gamma")):
        url = f"https://authority{i}.example.org/places/{subject}"
        fact = f"An official description of {subject} for visitors"
        search = {"type": "item.completed", "item": {
            "id": f"search-{i}", "type": "mcp_tool_call",
            "server": "wrong" if wrong_server else probe.NATIVE_EXA_SERVER,
            "tool": "web_search_exa", "status": "completed", "error": None,
            "arguments": {"query": "unrelated" if wrong_query else subject + " official"},
            "result": {"structured_content": {"results": [
                {"url": url if not fake_url else url + "/wrong", "highlights": [url]}]},
                "content": [{"type": "text", "text": url}]}}}
        fetch = {"type": "item.completed", "item": {
            "id": f"fetch-{i}", "type": "mcp_tool_call", "server": probe.NATIVE_EXA_SERVER,
            "tool": "web_fetch_exa", "status": "completed", "error": None,
            "arguments": {"urls": [url]},
            "result": {"content": [{"type": "text", "text":
                f"# Title\nURL: {url}\n\n" + ("Unrelated page text" if wrong_body else fact)}]}}}
        events.extend(([fetch, search] if wrong_order else [search, fetch]) if not missing_fetch else [search])
        lines.append(f"EVIDENCE\t{subject}\t{url}\t{fact}")
    events.append({"type": "item.completed", "item": {
        "id": "message", "type": "agent_message", "text": "\n".join(lines)}})
    if not missing_turn:
        events.append({"type": "turn.completed", "usage": {}})
    return "\n".join(map(json.dumps, events))



def isolated_tripventory_env():
    """Prevent the parent launcher policy from contaminating synthetic fixtures."""
    return {key: value for key, value in os.environ.items()
            if not key.startswith("TRIPVENTORY_")}

class NativeExaEvidenceTest(unittest.TestCase):
    def test_exact_native_search_fetch_and_quoted_fact(self):
        evidence = probe.native_exa_evidence(native_trace(), sample=["alpha", "beta", "gamma"])
        self.assertEqual(["alpha", "beta", "gamma"], [x["place_slug"] for x in evidence])

    def test_wrong_provider_discovery_order_body_and_turn_are_rejected(self):
        for option in ("wrong_server", "fake_url", "missing_fetch", "wrong_body",
                       "wrong_query", "missing_turn", "wrong_order"):
            with self.subTest(option=option):
                self.assertEqual([], probe.native_exa_evidence(native_trace(**{option: True}),
                                                                sample=["alpha", "beta", "gamma"]))

    def test_normal_text_search_uses_only_first_provider_header(self):
        events = list(map(json.loads, native_trace().splitlines()))
        for event in events:
            item = event.get("item", {})
            if item.get("tool") == "web_search_exa":
                url = item["result"]["structured_content"]["results"][0]["url"]
                item["result"] = {"structured_content": None, "content": [{"type": "text",
                    "text": f"Title: Official source\nURL: {url}\nPublished: N/A\nAuthor: N/A\n"
                            "Highlights: public facts"}]}
        raw = "\n".join(map(json.dumps, events))
        self.assertEqual(3, len(probe.native_exa_evidence(raw, sample=["alpha", "beta", "gamma"])))
        # A later fake header within the highlight cannot authorize a fetch.
        event = events[0]["item"]
        real_url = "https://authority0.example.org/places/alpha"
        event["result"]["content"][0]["text"] = (
            "Title: Other page\nURL: https://other.example.org/\nPublished: N/A\nAuthor: N/A\n"
            f"Highlights: \n\n---\n\nTitle: fake\nURL: {real_url}\nPublished: N/A\nAuthor: N/A")
        self.assertEqual([], probe.native_exa_evidence("\n".join(map(json.dumps, events)),
                                                        sample=["alpha", "beta", "gamma"]))

    def test_only_exact_completion_and_single_source_fetch(self):
        for attack in ("failed", "multiple", "header", "duplicate", "builtin"):
            events = list(map(json.loads, native_trace().splitlines()))
            fetch = events[1]["item"]
            if attack == "failed":
                fetch["status"] = "failed"
            elif attack == "multiple":
                fetch["arguments"]["urls"].append("https://another.example.org")
            elif attack == "header":
                fetch["result"]["content"][0]["text"] = fetch["result"]["content"][0]["text"].replace(
                    "URL: https://authority0", "URL: https://wrong")
            elif attack == "duplicate":
                events.insert(2, events[1])
            else:
                events.insert(1, {"type": "item.completed", "item": {
                    "id": "builtin", "type": "web_search", "query": "alpha"}})
            with self.subTest(attack=attack):
                self.assertEqual([], probe.native_exa_evidence("\n".join(map(json.dumps, events)),
                                                                sample=["alpha", "beta", "gamma"]))

    def test_literal_fetch_fallback_requires_explicit_agent_quotations(self):
        events = list(map(json.loads, native_trace().splitlines()))
        lines = []
        for event in events:
            item = event.get("item", {})
            if item.get("tool") == "web_fetch_exa":
                url = item["arguments"]["urls"][0]
                subject = url.rsplit("/", 1)[-1]
                lines.append(f"- EVIDENCE | <{url}> | “An official description of {subject} for visitors”")
        events[-2]["item"]["text"] = "```text\n" + "\n".join(lines) + "\n```"
        raw = "\n".join(map(json.dumps, events))
        evidence = probe.native_exa_evidence(raw)
        self.assertEqual(3, len(evidence))
        self.assertEqual([f"An official description of {subject} for visitors"
                          for subject in ("alpha", "beta", "gamma")],
                         [entry["checked_source_text"] for entry in evidence])
        self.assertEqual([], probe.native_exa_evidence(raw, sample=["alpha", "beta", "gamma"]))
        for attack in ("missing_turn", "wrong_order", "fake_url", "duplicate_host", "extra_call",
                       "no_final_message", "declared_failure", "mixed_failure", "wrong_query",
                       "wrong_quote", "boilerplate"):
            changed = list(map(json.loads, raw.splitlines()))
            if attack == "missing_turn":
                changed.pop()
            elif attack == "wrong_order":
                changed[0], changed[1] = changed[1], changed[0]
            elif attack == "fake_url":
                changed[1]["item"]["arguments"]["urls"] = ["https://unrelated.example.org/"]
            elif attack == "duplicate_host":
                changed = json.loads(json.dumps(changed).replace("authority1.example.org", "authority0.example.org"))
            elif attack == "extra_call":
                extra = json.loads(json.dumps(changed[0]))
                extra["item"]["id"] = "extra-search"
                changed.insert(-1, extra)
            elif attack == "no_final_message":
                changed.pop(-2)
            elif attack == "declared_failure":
                changed[-2]["item"]["text"] = "No relevant sources were found; cannot produce evidence."
            elif attack == "mixed_failure":
                changed[-2]["item"]["text"] += "\nNo relevant sources were found."
            elif attack == "wrong_query":
                for event in changed:
                    if event.get("item", {}).get("tool") == "web_search_exa":
                        event["item"]["arguments"]["query"] = "unrelated query"
            elif attack == "wrong_quote":
                changed[-2]["item"]["text"] = changed[-2]["item"]["text"].replace(
                    "An official description of alpha for visitors", "An invented description of alpha for visitors")
            else:
                cookie_lines = []
                for event in changed:
                    item = event.get("item", {})
                    if item.get("tool") == "web_fetch_exa":
                        url = item["arguments"]["urls"][0]
                        subject = url.rsplit("/", 1)[-1]
                        cookie = f"We use cookies to improve your browsing experience on {subject}."
                        item["result"]["content"][0]["text"] += "\n" + cookie
                        cookie_lines.append(f"EVIDENCE | {url} | {cookie}")
                changed[-2]["item"]["text"] = "\n".join(cookie_lines)
            with self.subTest(attack=attack):
                self.assertEqual([], probe.native_exa_evidence("\n".join(map(json.dumps, changed))))

    def test_canonical_native_quotations_require_relevant_nonboilerplate_evidence(self):
        events = list(map(json.loads, native_trace().splitlines()))
        lines = []
        for event in events:
            item = event.get("item", {})
            if item.get("tool") == "web_fetch_exa":
                url = item["arguments"]["urls"][0]
                subject = url.rsplit("/", 1)[-1]
                lines.append(f"EVIDENCE\t{url}\tAn official description of {subject} for visitors")
        events[-2]["item"]["text"] = "\n".join(lines)
        raw = "\n".join(map(json.dumps, events))
        self.assertEqual(3, len(probe.native_exa_evidence(raw)))
        for event in events:
            item = event.get("item", {})
            if item.get("tool") == "web_search_exa":
                item["arguments"]["query"] = "unrelated query"
        self.assertEqual([], probe.native_exa_evidence("\n".join(map(json.dumps, events))))
        cookie_lines, coordinate_lines = [], []
        for event in events:
            item = event.get("item", {})
            if item.get("tool") == "web_search_exa":
                subject = item["id"].rsplit("-", 1)[-1]
                item["arguments"]["query"] = ("alpha", "beta", "gamma")[int(subject)] + " official"
            if item.get("tool") == "web_fetch_exa":
                url = item["arguments"]["urls"][0]
                subject = url.rsplit("/", 1)[-1]
                cookie = f"We use cookies to improve your browsing experience on {subject}."
                item["result"]["content"][0]["text"] += "\n" + cookie
                cookie_lines.append(f"EVIDENCE\t{url}\t{cookie}")
                coordinate_lines.append(f"EVIDENCE\t{subject}\t{url}\t{cookie}")
        events[-2]["item"]["text"] = "\n".join(cookie_lines)
        self.assertEqual([], probe.native_exa_evidence("\n".join(map(json.dumps, events))))
        events[-2]["item"]["text"] = "\n".join(coordinate_lines)
        self.assertEqual([], probe.native_exa_evidence("\n".join(map(json.dumps, events)),
                                                        sample=["alpha", "beta", "gamma"]))

    def test_cache_lock_is_bounded_and_can_resume_after_release(self):
        import tempfile
        import time
        with tempfile.TemporaryDirectory() as tmp:
            lock = Path(tmp) / "probe.lock"
            with lock.open("w") as first, lock.open("w") as second:
                self.assertTrue(probe.acquire_cache_lock(first, 0))
                start = time.monotonic()
                self.assertFalse(probe.acquire_cache_lock(second, 0.05))
                self.assertLess(time.monotonic() - start, 1)
                probe.fcntl.flock(first, probe.fcntl.LOCK_UN)
                self.assertTrue(probe.acquire_cache_lock(second, 0))

    def test_positive_cache_revalidates_schema_source_dates_and_subject(self):
        from copy import deepcopy
        import datetime
        sample = ["alpha", "beta", "gamma"]
        evidence = probe.native_exa_evidence(native_trace(), sample=sample)
        self.assertTrue(probe.valid_cached_evidence(evidence, distinct_hosts=True, sample=sample))
        for field, altered in (("url", "https://localhost.invalid/x"),
                               ("checked_source_text", "short"), ("checked_date", "1900-01-01"),
                               ("checked_date", "2099-01-01"), ("place_slug", "unknown"),
                               ("place_slug", "beta"), ("url", evidence[1]["url"] + "#duplicate"),
                               ("url", "https://authority1.example.org/other"),
                               ("unexpected", "field")):
            with self.subTest(field=field, altered=altered):
                invalid = deepcopy(evidence)
                invalid[0][field] = altered
                self.assertFalse(probe.valid_cached_evidence(invalid, distinct_hosts=True, sample=sample))
        yesterday = datetime.datetime.now(datetime.timezone.utc).date() - datetime.timedelta(days=1)
        evidence[0]["checked_date"] = yesterday.isoformat()
        self.assertTrue(probe.valid_cached_evidence(evidence, distinct_hosts=True, sample=sample))

    def test_cache_file_rejects_symlink_fifo_permissions_and_size(self):
        import os
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            valid = root / "valid.json"
            valid.write_text('{"a":1}')
            valid.chmod(0o600)
            self.assertEqual({"a": 1}, probe.private_json(valid))
            link = root / "link.json"
            link.symlink_to(valid)
            fifo = root / "fifo.json"
            os.mkfifo(fifo, 0o600)
            unsafe = root / "public.json"
            unsafe.write_text('{}')
            unsafe.chmod(0o644)
            large = root / "large.json"
            large.write_bytes(b" " * (probe.MAX_EVIDENCE_FILE + 1))
            large.chmod(0o600)
            for path in (link, fifo, unsafe, large):
                with self.subTest(path=path.name), self.assertRaises((ValueError, OSError)):
                    probe.private_json(path)

    def test_cache_identity_includes_runtime_provider_model_and_effort(self):
        base = ("a" * 40, "gpt-6.3-astra", "packet")
        key = probe.research_cache_key(*base, runtime="codex-exa-oauth", effort="medium")
        self.assertNotEqual(key, probe.research_cache_key(*base, runtime="codex-exa-oauth", effort="low"))
        self.assertNotEqual(key, probe.research_cache_key(*base, runtime="opencode-exa", effort="medium"))
        self.assertNotEqual(key, probe.research_cache_key(base[0], "gpt-6-astra", base[2],
                                                         runtime="codex-exa-oauth", effort="medium"))


class ResearchPreflightTest(unittest.TestCase):
    def test_checked_in_research_route_pins_provider_and_read_only_probe(self):
        root = Path(__file__).resolve().parents[2]
        config = json.loads("\n".join(line for line in (root / ".opencode/opencode.jsonc").read_text().splitlines() if not line.lstrip().startswith("//")))
        self.assertEqual({"provider": "exa"}, config["websearch"])
        self.assertEqual([
            {"action": "websearch.use", "resource": "*", "effect": "deny"},
            {"action": "websearch.use", "resource": "exa", "effect": "allow"},
        ], config["policies"])
        front = (root / ".opencode/agents/tripventory-research-probe.md").read_text().split("---", 2)[1]
        # Fail closed on every new permission. Known front matter contains three-line rules only.
        import re
        rules = re.findall(r'  - action: ["\']?([^"\'\n]+)["\']?\n    resource: "([^"]+)"\n    effect: (allow|deny)', front)
        self.assertEqual(front.count("  - action:"), len(rules))
        self.assertEqual([
            ("*", "*", "deny"), ("read", "docs/*", "allow"), ("read", "catalogue/*", "allow"),
            ("read", "backend/src/main/resources/catalogue/*", "allow"), ("read", "scripts/data/coordinate-provenance.json", "allow"),
            ("glob", "backend/src/main/resources/catalogue/*", "allow"), ("glob", "catalogue/*", "allow"),
            ("websearch", "*", "allow"), ("webfetch", "*", "allow"),
        ], rules)

    def coordinate_fixture(self, root):
        records = {
            slug: {"verification": {"status": "UNVERIFIED"}, "pointDecision": {"role": "FEATURE_POINT"}}
            for slug in ("alpha", "beta", "fountain", "gardens-by-the-bay", "golden-gate-bridge", "gullfoss",
                         "market", "obelisk", "park", "quay", "zoo")
        }
        records["golden-verified"] = {"verification": {"status": "VERIFIED"}}
        records["g-https://private.example"] = {"verification": {"status": "UNVERIFIED"}}
        ledger = root / probe.COORDINATE_LEDGER
        ledger.parent.mkdir(parents=True)
        ledger.write_text(json.dumps({"records": records}))
        return records

    def test_attraction_probe_supplies_only_bounded_in_batch_names(self):
        import tempfile
        packet = "**PLANNED** · Med · Lanes: data/ratings/attractions-32\n"
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            data = root / "docs/research/top-1000"
            (data / "ratings").mkdir(parents=True)
            manifest = data / "ratings/manifest.tsv"
            manifest.write_text("attractions-31\tcandidate:0\n" + "".join(
                f"attractions-32\tcandidate:{i}\n" for i in range(1, 106)))
            shortlist = data / "shortlist.tsv"
            shortlist.write_text("".join(
                f"{i}\tPark {i}\tUSA\tpeak\thttps://example.org/{i}\n" for i in range(106)))
            context = probe.attraction_context(packet, root)
            self.assertEqual(context.count("Park "), 100)
            self.assertIn('"Park 100"', context)
            self.assertNotIn('"Park 0"', context)
            self.assertNotIn("https", context)
            self.assertIsNone(probe.attraction_context("Other research", root))
            shortlist.write_text("1\tPeak\tUSA\n2\tPeak\tUSA\n3\tPark\tUSA\n4\thttps://example.org\tUSA\n")
            with self.assertRaises(ValueError):
                probe.attraction_context(packet, root)

    def test_coordinate_samples_are_bounded_and_contain_only_public_slugs(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            records = self.coordinate_fixture(root)
            for ticket, (low, high) in probe.COORDINATE_SHARDS.items():
                sample = probe.coordinate_sample(f"### {ticket} - coordinate test", root)
                self.assertGreaterEqual(len(sample), 3)
                self.assertLessEqual(len(sample), 8)
                self.assertEqual(len(sample), len(set(sample)))
                for slug in sample:
                    self.assertIn(slug, records)
                    self.assertTrue(low <= slug[0] <= high)
                    self.assertNotIn("://", slug)
                    self.assertNotEqual("VERIFIED", records[slug]["verification"]["status"])
            self.assertIsNone(probe.coordinate_sample("### TV-27 - Other research", root))

    def test_coordinate_probe_uses_sample_without_filesystem_discovery(self):
        import subprocess
        import sys
        import tempfile
        import shutil
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.coordinate_fixture(root)
            script = root / "scripts/research-preflight.py"
            shutil.copyfile(probe.__file__, script)
            packet = root / "packet.md"
            evidence = root / "evidence.json"
            prompt = root / "prompt.txt"
            fake = root / "fake_probe.py"
            packet.write_text("### TV-1019 - Verify sight coordinates, slugs g–o\nhttps://example.org/do-not-supply")
            fake.write_text(
                "import sys; from pathlib import Path; "
                "Path(sys.argv[1]).write_text(sys.argv[-1]); "
                + "print(" + repr(coordinate_trace(["gardens-by-the-bay", "golden-gate-bridge", "gullfoss"])) + ")"
            )
            p = subprocess.run(
                [sys.executable, str(script), str(packet), str(evidence),
                 sys.executable, str(fake), str(prompt)], capture_output=True, text=True,
            )
            self.assertEqual(0, p.returncode, p.stderr)
            actual = prompt.read_text()
            self.assertIn("Do not read any file or use glob", actual)
            self.assertIn("gardens-by-the-bay", actual)
            self.assertNotIn("https://example.org/do-not-supply", actual)
            captured = json.loads(evidence.read_text())
            self.assertEqual(3, len(captured))
            self.assertEqual({"gardens-by-the-bay", "golden-gate-bridge", "gullfoss"},
                             {item["place_slug"] for item in captured})

    def test_coordinate_missing_scope_fails_closed(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ledger = root / probe.COORDINATE_LEDGER
            ledger.parent.mkdir(parents=True)
            ledger.write_text(json.dumps({"records": {
                slug: {"verification": {}} for slug in ("alpha", "beta", "gamma")}
            }))
            with self.assertRaises(ValueError):
                probe.coordinate_sample("### TV-1019 - test", root)

    def test_coordinate_evidence_requires_distinct_in_scope_search_subjects(self):
        sample = ["gardens-by-the-bay", "golden-gate-bridge", "gullfoss"]
        self.assertEqual(3, len(probe.evidence_from_events(coordinate_trace(sample), sample=sample)))
        for raw in (trace(), coordinate_trace(sample, wrong_query=True),
                    coordinate_trace(sample, repeated=True), coordinate_trace(sample, unrelated=True)):
            self.assertEqual([], probe.evidence_from_events(raw, sample=sample))

    def test_malformed_coordinate_ledger_fails_closed(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ledger = root / probe.COORDINATE_LEDGER
            ledger.parent.mkdir(parents=True)
            for value in ([], {"records": []}, {"records": {"golden-gate-bridge": []}},
                          {"records": {"golden-gate-bridge": {"verification": []}}}):
                ledger.write_text(json.dumps(value))
                with self.assertRaises(ValueError):
                    probe.coordinate_sample("### TV-1019 - test", root)

    def test_failure_diagnostics_are_fixed_categories(self):
        denied = json.dumps({"type": "tool_use", "part": {"tool": "glob", "state": {
            "status": "error", "error": {"type": "permission.rejected", "message": "Permission denied: glob"}}}})
        self.assertEqual("tool_permission", probe.probe_failure(denied, "", 0))
        self.assertEqual("provider_transport", probe.probe_failure("", "ECONNRESET", 1))
        self.assertEqual("provider_transport", probe.probe_failure(
            json.dumps({"type": "error", "error": {"message": "Timed out waiting for response data"}}), "", 1))
        for detail, expected in (("deadline exceeded", "tool_timeout"), ("permission denied", "tool_permission"),
                                 ("source unavailable", "source_access")):
            event = {"type": "item.completed", "item": {"type": "mcp_tool_call", "server": probe.NATIVE_EXA_SERVER,
                     "tool": "web_fetch_exa", "status": "failed", "error": detail}}
            self.assertEqual(expected, probe.probe_failure(json.dumps(event), "", 0, native=True))
        self.assertEqual("insufficient_evidence", probe.probe_failure("", "", 0))
        self.assertEqual("provider_error", probe.probe_failure("", "secret raw text", 1))
        self.assertEqual("native_cli_configuration", probe.probe_failure(
            "", "Error: failed to load bootstrap configuration: invalid transport; private log", 1, native=True))
        self.assertEqual("native_startup_no_trace", probe.probe_failure(
            "", "sandbox startup diagnostic; private log", 1, native=True))
        self.assertEqual("provider_error", probe.probe_failure(
            '{"type":"error","error":"model failure"}', "", 1, native=True))

    def test_cache_scope_and_bounded_transport_retry(self):
        import os
        import subprocess
        import sys
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            packet = root / "packet.md"
            packet.write_text("### TV-27 - Research")
            fake = root / "probe.py"
            count = root / "count"
            fake.write_text(
                "import os, sys; from pathlib import Path\n"
                "p=Path(sys.argv[1]); n=int(p.read_text()) if p.exists() else 0\n"
                "p.write_text(str(n+1))\n"
                "if n == 0: print('ECONNRESET', file=sys.stderr); sys.exit(1)\n"
                "if os.environ.get('FAIL_PROBE'): print('{}'); sys.exit(0)\n"
                "print(" + repr(trace()) + ")\n"
            )
            env = dict(isolated_tripventory_env(), TRIPVENTORY_RESEARCH_CACHE_DIR=str(root / "cache"),
                       TRIPVENTORY_RESEARCH_CACHE_REVISION="a" * 40)
            def run(name, model="gemini-helium#medium", **overrides):
                result = subprocess.run([sys.executable, probe.__file__, str(packet),
                    str(root / name), sys.executable, str(fake), str(count), "--model", model],
                    env=dict(env, **overrides), capture_output=True, text=True)
                self.assertEqual(0, result.returncode, result.stderr)
                return result
            run("first")
            self.assertEqual("2", count.read_text())
            self.assertIn("cache", run("second").stderr)
            self.assertEqual("2", count.read_text())
            run("resume-positive", TRIPVENTORY_RESEARCH_RETRY_NEGATIVE="1")
            self.assertEqual("2", count.read_text())
            run("other-effort", "gemini-helium#high")
            self.assertEqual("3", count.read_text())
            run("other-revision", TRIPVENTORY_RESEARCH_CACHE_REVISION="b" * 40)
            self.assertEqual("4", count.read_text())
            packet.write_text("### TV-28 - Other research")
            run("other-packet")
            self.assertEqual("5", count.read_text())
            negative_env = dict(env, TRIPVENTORY_RESEARCH_CACHE_REVISION="c" * 40, FAIL_PROBE="1")
            def failed(name):
                return subprocess.run([sys.executable, probe.__file__, str(packet),
                    str(root / name), sys.executable, str(fake), str(count), "--model", "gemini-helium#medium"],
                    env=negative_env, capture_output=True, text=True)
            self.assertEqual(1, failed("negative").returncode)
            self.assertEqual("6", count.read_text())
            self.assertRegex(failed("negative-cached").stderr, r"cache, bez nowej próby\. Wynik wygaśnie za [0-9]+ s")
            self.assertEqual("6", count.read_text())
            run("retry-negative", TRIPVENTORY_RESEARCH_CACHE_REVISION="c" * 40,
                TRIPVENTORY_RESEARCH_RETRY_NEGATIVE="1")
            self.assertEqual("7", count.read_text())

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
