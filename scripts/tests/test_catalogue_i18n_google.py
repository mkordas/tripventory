"""Network-free provider contract, persistent cache and publication checks."""
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "i18n"))
import catalogue_i18n as cat
import google_catalogue as google


class GoogleTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.unit = Path(tmp.name) / "public"
        self.unit.mkdir()
        self.cache = self.unit.parent / "cache.db"
        self.db = google.open_cache(self.cache)
        self.addCleanup(self.db.close)
        self.policy = dict(editorial=["en"], context="places", public_prefixes=["place."], attribution_ready=True)
        self.save()
        self.en("place.a=Mountain view\nplace.b=Mountain view\n")
        self.provider = Mock(side_effect=lambda project, locale, texts: ["Widok " + locale for _ in texts])

    def en(self, source):
        (self.unit / "en.properties").write_text(source, encoding="utf-8")

    def save(self):
        (self.unit / cat.POLICY).write_text(json.dumps(self.policy), encoding="utf-8")

    def execute(self, mode, limit=500):
        google.run(mode, self.unit, 140, self.db, limit, "project", self.provider)

    def test_persistent_dedup_portable_state_invalidation_and_deletion(self):
        self.execute("plan")
        self.provider.assert_not_called()
        self.execute("fetch")
        self.assertEqual(self.provider.call_count, 6)
        self.assertEqual(self.provider.call_args.args[2], ["Mountain view"])
        self.db.close()
        self.db = google.open_cache(self.cache)
        self.addCleanup(self.db.close)
        self.execute("fetch")
        self.execute("apply")
        self.db.execute("DELETE FROM translations")
        self.en("place.0=Mountain view\nplace.a=Mountain view\nplace.b=Mountain view\n")
        self.execute("fetch")
        self.assertEqual(self.provider.call_count, 6)
        self.en("place.a=Forest view\n")
        self.execute("fetch")
        self.execute("apply")
        self.assertEqual(self.provider.call_count, 12)
        self.assertEqual(set(cat.read_locale_map(self.unit, "de")), {"place.a"})
        self.assertEqual(len(cat.load_state(self.unit)), 6)
        self.policy["context"] = "forest"
        self.save()
        self.assertTrue(cat.check_unit(self.unit, 140, {}))
        self.execute("fetch")
        self.assertEqual(self.provider.call_count, 18)

    def test_en_pl_and_manual_override(self):
        self.policy["editorial"].append("pl")
        self.save()
        self.en("place.a=Mountain view\n")
        tsv = self.unit.parent / "review.tsv"
        tsv.write_text("key\tlocale\tvalue\tmethod\tsource_sha256\n" + "".join(
            f"place.a\t{locale}\t{value}\tHUMAN\t{cat.sha256_text('Mountain view')}\n"
            for locale, value in [("pl", "Widok gór"), ("de", "Bergblick")]), encoding="utf-8")
        cat.apply_translations(self.unit, tsv)
        self.execute("fetch")
        self.execute("apply")
        self.assertEqual(self.provider.call_count, 4)
        self.en("place.a=Forest view\n")
        self.execute("fetch")
        self.assertEqual(self.provider.call_count, 8)
        with self.assertRaises(cat.CatalogueI18nError):
            self.execute("apply")
        self.assertEqual(cat.read_locale_map(self.unit, "de")["place.a"], "Bergblick")

    def test_private_and_parameterized_keys_never_sent(self):
        self.en("internal.note=Private note\nplace.a=Visit {0}\nplace.b=<tag>\n")
        self.execute("fetch")
        self.provider.assert_not_called()
        (self.unit / cat.POLICY).unlink()
        with self.assertRaises(cat.CatalogueI18nError):
            self.execute("fetch")

    def test_no_partial_output_on_failed_validation(self):
        self.provider.side_effect = lambda *args: ["x" * 141]
        self.execute("fetch")
        with self.assertRaisesRegex(cat.CatalogueI18nError, "length cap"):
            self.execute("apply")
        self.assertFalse((self.unit / "pl.properties").exists())
        self.assertFalse(cat.load_state(self.unit))

    def test_attribution_and_direct_edit_guard(self):
        self.execute("fetch")
        self.policy["attribution_ready"] = False
        self.save()
        with self.assertRaisesRegex(cat.CatalogueI18nError, "attribution"):
            self.execute("apply")
        self.policy["attribution_ready"] = True
        self.save()
        self.execute("apply")
        (self.unit / "pl.properties").write_text("place.a=Poprawka\nplace.b=Widok pl\n", encoding="utf-8")
        with self.assertRaises(cat.CatalogueI18nError):
            self.execute("apply")
        self.assertTrue(cat.check_unit(self.unit, 140, {}))

    def test_reject_inconsistent_provenance(self):
        self.execute("fetch")
        self.execute("apply")
        state = self.unit / cat.STATE_FILE
        original = state.read_text()
        for method in ["INVALID", "HUMAN", "LEGACY"]:
            state.write_text(original.replace("GOOGLE", method))
            self.assertTrue(cat.check_unit(self.unit, 140, {}))
            before = {p.name: p.read_bytes() for p in self.unit.iterdir()}
            with self.assertRaises(cat.CatalogueI18nError):
                self.execute("apply")
            self.assertEqual(before, {p.name: p.read_bytes() for p in self.unit.iterdir()})

    def test_editorial_import_preserves_google_attribution_until_text_changes(self):
        self.execute("fetch")
        self.execute("apply")
        tsv = self.unit.parent / "review.tsv"
        digest = cat.sha256_text("Mountain view")
        header = "key\tlocale\tvalue\tmethod\tsource_sha256\n"
        before = {p.name: p.read_bytes() for p in self.unit.iterdir()}
        for method in ("AGENT", "HUMAN"):
            tsv.write_text(header + f"place.a\tpl\tWidok pl\t{method}\t{digest}\n", encoding="utf-8")
            with self.assertRaisesRegex(cat.CatalogueI18nError, "attribution"):
                cat.apply_translations(self.unit, tsv)
            self.assertEqual(before, {p.name: p.read_bytes() for p in self.unit.iterdir()})
        tsv.write_text(header + f"place.a\tpl\tWidok gór\tHUMAN\t{digest}\n", encoding="utf-8")
        cat.apply_translations(self.unit, tsv)
        self.execute("apply")
        self.assertEqual(cat.read_locale_map(self.unit, "pl")["place.a"], "Widok gór")
        state = cat.load_state(self.unit)
        self.assertEqual(state["place.a", "pl"]["method"], "HUMAN")
        self.assertEqual(state["place.b", "pl"]["method"], "GOOGLE")
        self.assertFalse(cat.check_unit(self.unit, 140, {}))

    def test_budget_and_incomplete_response(self):
        with self.assertRaises(cat.CatalogueI18nError):
            self.execute("fetch", 1)
        self.provider.assert_not_called()
        self.provider.side_effect = lambda *args: []
        with self.assertRaises(cat.CatalogueI18nError):
            self.execute("fetch")
        self.assertEqual(self.db.execute("SELECT COUNT(*) FROM translations").fetchone()[0], 0)
        with self.assertRaises(cat.CatalogueI18nError):
            google.reserve(self.db, "project", google.MONTH_LIMIT)

    @patch.dict("os.environ", GOOGLE_OAUTH_ACCESS_TOKEN="fixture")
    @patch("http.client.HTTPSConnection")
    def test_request_and_redacted_failure(self, connection):
        result = connection.return_value.getresponse.return_value
        result.status = 200
        result.read.return_value = b'{"translations":[{"translatedText":"Hallo"}]}'
        self.assertEqual(google.translate("project", "de", ["Hello"]), ["Hallo"])
        method, path, body, headers = connection.return_value.request.call_args.args
        self.assertEqual(path, "/v3/projects/project/locations/global:translateText")
        self.assertEqual(json.loads(body)["mimeType"], "text/plain")
        self.assertEqual(headers["Authorization"], "Bearer fixture")
        result.status = 429
        with self.assertRaisesRegex(cat.CatalogueI18nError, "HTTP 429"):
            google.translate("project", "de", ["Hello"])
