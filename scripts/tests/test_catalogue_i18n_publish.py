"""Offline publication checks without credentials or network access."""
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "i18n"))
import catalogue_i18n as cat
import google_catalogue as google
import publish_requests as pub


class RequestTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        home = Path(tmp.name).resolve()
        self.root = cat.CatalogueRoot(home / pub.AIRPORT, 140, "sharded")
        self.unit = self.root.path / "top-051-100"
        self.unit.mkdir(parents=True)
        self.queue = home / "requests"
        self.request = self.queue / pub.AIRPORT / self.unit.name / "facts.tsv"
        self.request.parent.mkdir(parents=True)
        self.shard = home / "airport-knowledge" / "top-051-100.tsv"
        self.shard.parent.mkdir()
        self.shard.write_text("iata\tfact\tvalue\tsource\tverified_on\nABC\tFREE_WIFI\tYES\thttps://example.org\t2026-01-01\n")
        self.sample = ("iata\tfact\ten\tsource\tverified_on\n"
                       "ABC\tARCHITECTURE\tA glass roof\thttps://example.org/roof\t2026-01-01\n")
        self.request.write_text(self.sample)
        self.policy = dict(editorial=["en"], context="airports", public_prefixes=["airport.architecture."],
                           attribution_ready=True)
        self.db = google.open_cache(home / "cache.db")
        self.addCleanup(self.db.close)
        self.provider = Mock(side_effect=lambda project, locale, texts: ["Synthetic " + locale for _ in texts])

    def execute(self, limit=500):
        (self.unit / cat.POLICY).write_text(json.dumps(self.policy))
        return pub.process([self.root], self.queue, self.db, limit, "project", self.provider)

    def test_real_queue_plans_offline(self):
        pub.process(cat.load_registry(), pub.QUEUE, self.db, provider=self.provider)
        self.provider.assert_not_called()

    def test_cache_before_attribution_then_publish_then_repeat(self):
        self.policy["attribution_ready"] = False
        self.assertEqual(self.execute(0), 72)
        self.provider.assert_not_called()
        self.execute()
        self.assertEqual(self.provider.call_count, 6)
        for call in self.provider.call_args_list:
            self.assertEqual(call.args[2], ["A glass roof"])
        self.assertTrue(self.request.exists())
        self.assertNotIn("ARCHITECTURE", self.shard.read_text())
        self.assertFalse((self.unit / "en.properties").exists())
        self.policy["attribution_ready"] = True
        self.assertEqual(self.execute(), 0)
        self.assertFalse(self.request.exists())
        self.assertEqual(cat.check_unit(self.unit, 140, {}), [])
        self.assertEqual(len(cat.load_state(self.unit)), 6)
        self.request.write_text(self.sample)
        self.execute()
        self.assertEqual(self.shard.read_text().count("ARCHITECTURE"), 1)
        self.assertEqual(self.provider.call_count, 6)

    def test_fail_closed_before_provider(self):
        for bad in ["https://example.org", "user@example.org", "{name}", "X" * 141, "<tag>"]:
            self.request.write_text(self.sample.replace("A glass roof", bad))
            with self.assertRaises(pub.Error):
                self.execute()
        self.request.write_text(self.sample)
        with self.assertRaises(pub.Error):
            self.execute(10)
        self.policy["public_prefixes"] = ["other."]
        with self.assertRaises(pub.Error):
            self.execute()
        self.provider.assert_not_called()

    def test_editorial_polish_travels_with_the_request(self):
        root = cat.CatalogueRoot(self.unit.parents[1] / "experience-i18n", 140, "sharded")
        unit = root.path / "text-01"
        unit.mkdir(parents=True)
        (unit / cat.POLICY).write_text(json.dumps(dict(
            editorial=["en", "pl"], context="attraction-guide",
            public_prefixes=["experience.tip."], attribution_ready=True)))
        queue = self.queue.parent / "text-queue"
        folder = queue / "experience-i18n" / "text-01"
        folder.mkdir(parents=True)
        (folder / "en.properties").write_text("experience.tip.x=Go early\n")
        polish = folder / "pl.properties"
        polish.write_text("experience.tip.other=Idź rano\n")
        with self.assertRaises(pub.Error):
            pub.process([root], queue, self.db, 500, "project", self.provider)
        polish.write_text("experience.tip.x=Idź rano\n", encoding="utf-8")
        pub.process([root], queue, self.db, 500, "project", self.provider)
        self.assertEqual(sorted(call.args[1] for call in self.provider.call_args_list), ["de", "es", "fr", "it", "pt"])
        self.assertEqual(cat.read_locale_map(unit, "pl"), {"experience.tip.x": "Idź rano"})
        self.assertEqual(cat.load_state(unit)[("experience.tip.x", "pl")]["method"], "AGENT")
        self.assertEqual(cat.check_unit(unit, 140, {}), [])
        self.assertFalse(polish.exists())
        self.assertFalse((folder / "en.properties").exists())

    def test_reject_symlink(self):
        (self.unit / "en.properties").symlink_to(self.request)
        with self.assertRaises(pub.Error):
            self.execute()
        self.provider.assert_not_called()

    def test_orphan_and_provider_failure_leave_request_pending(self):
        self.provider.side_effect = RuntimeError("offline")
        with self.assertRaises(RuntimeError):
            self.execute()
        self.assertTrue(self.request.exists())
        self.assertNotIn("ARCHITECTURE", self.shard.read_text())
        (self.unit / "pl.properties").write_text("airport.architecture.abc=Reviewed\n")
        self.provider.reset_mock()
        with self.assertRaises(pub.Error):
            self.execute()
        self.provider.assert_not_called()

    def test_flat_registered_public_copy(self):
        self.request.unlink()
        self.root = cat.CatalogueRoot(self.unit, 140, "flat")
        folder = self.queue / self.unit.name
        folder.mkdir()
        (folder / "en.properties").write_text("airport.architecture.one=A glass roof\n")
        self.execute()
        self.assertEqual(len(cat.load_state(self.unit)), 6)
        self.assertEqual(cat.check_unit(self.unit, 140, {}), [])
