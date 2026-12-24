"""Unit tests for scripts/bootstrap-experience-candidates.py."""

import csv
import hashlib
import importlib.util
import json
import shutil
import sys
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/bootstrap-experience-candidates.py"
spec = importlib.util.spec_from_file_location("bootstrap_experience_candidates", SCRIPT)
mod = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = mod
spec.loader.exec_module(mod)


class BootstrapExperienceCandidatesTest(unittest.TestCase):
    def _write_catalogue(self, root: Path) -> None:
        sets = root / "sets"
        sets.mkdir()
        (sets / "unesco-sites.tsv").write_text(
            "\t".join(mod.UNESCO_SITES_HEADER) + "\n"
            "500\tQ500\t40.0\t20.0\tITA\t\t1\n"
            "501\tQ501\t\t\tBRA\t\t1\n"
            "502\tQ502\t1.0\t2.0\tBRA\t\t1\n",
            encoding="utf-8",
        )
        (sets / "unesco-kinds.tsv").write_text(
            "\t".join(mod.UNESCO_KINDS_HEADER) + "\n"
            "500\tCULTURAL\n501\tNATURAL\n502\tNATURAL\n",
            encoding="utf-8",
        )
        (sets / "unesco-curated-map.tsv").write_text(
            "slug\tunesco_ref\tnote\nmapped\t500\tfixture mapping\n",
            encoding="utf-8",
        )
        (sets / "icons.tsv").write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "mapped\t1\tLANDMARK\tITA\t41.9\t12.5\t\t\n"
            "europe-unseeded\t2\tLANDMARK\tITA\t45.0\t9.0\t\t\n"
            "south-america-unseeded\t3\tLANDMARK\tBRA\t-15.0\t-47.0\t\t\n",
            encoding="utf-8",
        )
        (root / "standalone-sights.tsv").write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "standalone-seeded\t1\tPARK\tITA\t44.0\t8.0\t\t\n",
            encoding="utf-8",
        )
        (root / "iso-territories.json").write_text(json.dumps({
            "territories": [
                {"isoAlpha2": "IT", "isoAlpha3": "ITA"},
                {"isoAlpha2": "BR", "isoAlpha3": "BRA"},
            ],
        }), encoding="utf-8")
        (root / "continents-m49.json").write_text(json.dumps({
            "territories": [
                {"isoAlpha3": "ITA", "m49Region": "150", "m49Subregion": "039"},
                {"isoAlpha3": "BRA", "m49Region": "019", "m49Subregion": "005"},
            ],
        }), encoding="utf-8")
        (root / "experience-identities.tsv").write_text(
            "place_key\tgeo_entity_id\n"
            "curated:mapped\t00000000-0000-0000-0000-000000000000\n"
            "curated:standalone-seeded\t00000000-0000-0000-0000-000000000001\n",
            encoding="utf-8",
        )

    def _fixture(self) -> tuple[Path, Path]:
        root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, root)
        self._write_catalogue(root)
        wikidata = root / "wikidata.json"
        wikidata.write_text(json.dumps({"entities": {
            "Q501": {"claims": {"P625": [{"mainsnak": {"property": "P625", "datavalue": {"value": {
                "latitude": -22.95, "longitude": -43.21, "globe": "http://www.wikidata.org/entity/Q2",
            }}}}], "P856": [{"mainsnak": {"property": "P856", "datavalue": {"value": "https://example.org/park"}}}]}},
            "Q502": {"claims": {"P856": [{"rank": "deprecated", "mainsnak": {"property": "P856", "datavalue": {"value": "https://example.invalid"}}}]}},
        }}), encoding="utf-8")
        return root, wikidata

    def _snapshot(self, root: Path) -> dict[Path, str]:
        return {
            path: hashlib.sha256(path.read_bytes()).hexdigest()
            for path in sorted(root.rglob("*")) if path.is_file()
        }

    def test_deterministic_worksheet_with_wikidata_and_gaps(self):
        root, wikidata = self._fixture()
        before = self._snapshot(root)
        output = root.parent / "experience-candidates.tsv"
        status = mod.main([
            "--catalogue-root", str(root), "--wikidata", str(wikidata), "--output", str(output),
        ])
        self.assertEqual(0, status)
        self.assertEqual(before, self._snapshot(root))
        first = output.read_text(encoding="utf-8")
        self.assertEqual(first, output.read_text(encoding="utf-8"))
        self.assertIn("\t".join(mod.WORKSHEET_HEADER) + "\n", first)
        lines = first.splitlines()
        self.assertEqual(5, len(lines), "header plus four unseeded canonical candidates")
        rows = {row["place_key"]: row for row in csv.DictReader(lines, delimiter="\t", quoting=csv.QUOTE_NONE)}
        self.assertEqual(
            ["curated:south-america-unseeded", "unesco:501", "unesco:502", "curated:europe-unseeded"],
            list(rows),
        )
        q501 = rows["unesco:501"]
        self.assertEqual("UNESCO", q501["source"])
        self.assertEqual("Q501", q501["wikidata_id"])
        self.assertEqual("LANDMARK", q501["category"])
        self.assertEqual("NATURAL", q501["unesco_kind"])
        self.assertEqual("0.800", q501["category_gap"])
        self.assertEqual("SA", q501["continent"])
        self.assertEqual("-22.95", q501["latitude"])
        self.assertEqual("-43.21", q501["longitude"])
        self.assertEqual("https://example.org/park", q501["official_website"])
        self.assertEqual("https://whc.unesco.org/en/list/501/", q501["primary_source_url"])
        self.assertEqual("NO", q501["primary_source_missing"])
        self.assertEqual("", rows["unesco:502"]["official_website"])
        self.assertEqual("YES", rows["curated:europe-unseeded"]["primary_source_missing"])

        generated = root.parent / "second-experience-candidates.tsv"
        self.assertEqual(0, mod.main([
            "--catalogue-root", str(root), "--wikidata", str(wikidata), "--output", str(generated),
        ]))
        self.assertEqual(first, generated.read_text(encoding="utf-8"))

    def test_output_does_not_overwrite_external_pinned_input(self):
        root, wikidata = self._fixture()
        with tempfile.TemporaryDirectory() as external:
            pinned = Path(external) / "pinned.json"
            pinned.write_bytes(wikidata.read_bytes())
            before = pinned.read_bytes()
            with self.assertRaises(mod.BootstrapError):
                mod.main(["--catalogue-root", str(root), "--wikidata", str(pinned), "--output", str(pinned)])
            self.assertEqual(before, pinned.read_bytes())

    def test_reject_ambiguous_non_earth_and_invalid_coordinates(self):
        earth = {"latitude": 10, "longitude": 20, "globe": "http://www.wikidata.org/entity/Q2"}
        self.assertEqual(("10.0", "20.0"), mod._first_coordinate([earth, dict(earth)]))
        self.assertIsNone(mod._first_coordinate([earth, dict(earth, longitude=21)]))
        self.assertIsNone(mod._first_coordinate([dict(earth, globe="http://www.wikidata.org/entity/Q111")]))
        self.assertIsNone(mod._coordinate_pair("NaN", "20"))
        self.assertIsNone(mod._coordinate_pair("91", "20"))
        self.assertIsNone(mod._coordinate_pair("10", ""))

    def test_website_and_conflicting_pinned_metadata(self):
        self.assertTrue(mod._valid_website("https://example.org/park"))
        for bad in ("=SUM(1)", "https://user:pass@example.org", "https://example.org|evil", "http://example.org"):
            self.assertFalse(mod._valid_website(bad))
        root, wikidata = self._fixture()
        other = root / "other.json"
        payload = json.loads(wikidata.read_text())
        payload["entities"]["Q501"]["claims"]["P856"][0]["mainsnak"]["datavalue"]["value"] = "https://example.org/other"
        other.write_text(json.dumps(payload))
        for paths in ([wikidata, other], [other, wikidata]):
            with self.assertRaises(mod.BootstrapError):
                mod.load_wikidata(paths)

    def test_mapped_property_keeps_its_curated_coordinates_and_no_property_qid(self):
        root, wikidata = self._fixture()
        _, population = mod.build_candidates(root, mod.load_wikidata([wikidata]))
        mapped = population["curated:mapped"]
        self.assertEqual(("41.9", "12.5"), (mapped.latitude, mapped.longitude))
        self.assertEqual("", mapped.wikidata_id)
        self.assertEqual("500", mapped.unesco_ref)

    def test_mapped_unseeded_property_is_context_not_primary_source(self):
        root, wikidata = self._fixture()
        identities = root / "experience-identities.tsv"
        identities.write_text("place_key\tgeo_entity_id\n", encoding="utf-8")
        candidates, _ = mod.build_candidates(root, mod.load_wikidata([wikidata]))
        rows = {candidate.place_key: candidate for candidate in candidates}
        mapped = rows["curated:mapped"]
        self.assertEqual("YES", mapped.primary_source_missing)
        self.assertEqual("", mapped.primary_source_url)
        self.assertEqual("https://whc.unesco.org/en/list/500/", mapped.unesco_property_url)
        self.assertEqual("NO", rows["unesco:501"].primary_source_missing)

    def test_unknown_geography_and_invalid_mapping(self):
        root, wikidata = self._fixture()
        path = root / "sets/unesco-sites.tsv"
        path.write_text(path.read_text().replace("2.0\tBRA", "2.0\tKOSOVO"), encoding="utf-8")
        candidates, _ = mod.build_candidates(root, mod.load_wikidata([wikidata]))
        unknown = next(c for c in candidates if c.place_key == "unesco:502")
        self.assertEqual(("UNKNOWN",), unknown.continents)
        self.assertEqual(1, unknown.continent_gap)
        path = root / "sets/unesco-curated-map.tsv"
        original = path.read_text()
        for invalid in ("mapped\t501\tduplicate slug\n", "missing\t501\tdangling slug\n", "other\t999\tdangling reference\n"):
            path.write_text(original + invalid, encoding="utf-8")
            with self.assertRaises(mod.BootstrapError):
                mod.build_candidates(root, {})

    def test_output_inside_catalogue_is_rejected_without_mutation(self):
        root, _ = self._fixture()
        before = self._snapshot(root)
        output = root / "experience/candidates.tsv"
        with self.assertRaises(mod.BootstrapError):
            mod.main(["--catalogue-root", str(root), "--output", str(output)])
        self.assertFalse(output.exists())
        self.assertEqual(before, self._snapshot(root))


if __name__ == "__main__":
    unittest.main()
