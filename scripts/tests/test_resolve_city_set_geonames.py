"""Reproduce the exact capital candidate selection without network or a wheel."""
import pathlib
import runpy
import tempfile
import unittest

METHODS = runpy.run_path(str(pathlib.Path(__file__).resolve().parents[1] / "resolve_city_set_geonames.py"))
choose = METHODS["choose_candidate"]
candidates = METHODS["candidates_for_capital"]


class CapitalPinResolverTest(unittest.TestCase):
    def test_top_city_ambiguity_is_preserved_for_reviewed_names(self):
        by_country = {
            "ES": [
                {"geonameid": 2511230, "name": "Donostia / San Sebastián", "alternatenames": ["San Sebastian"]},
                {"geonameid": 3110044, "name": "Donostia / San Sebastián", "alternatenames": ["San Sebastian"]},
            ],
            "CN": [
                {"geonameid": 1809496, "name": "Guilin", "alternatenames": []},
                {"geonameid": 1809498, "name": "Guilin", "alternatenames": []},
            ],
            "IN": [
                {"geonameid": 1253985, "name": "Udaipur", "alternatenames": []},
                {"geonameid": 1253986, "name": "Udaipur", "alternatenames": []},
                {"geonameid": 1253987, "name": "Udaipur", "alternatenames": []},
            ],
            "IR": [
                {"geonameid": 115018, "name": "Shiraz", "alternatenames": []},
                {"geonameid": 115019, "name": "Shiraz", "alternatenames": []},
            ],
        }
        self.assertEqual((None, "ambiguous", [2511230, 3110044]), choose(candidates("ES", "San Sebastian", by_country)))
        self.assertEqual((None, "ambiguous", [1809496, 1809498]), choose(candidates("CN", "Guilin", by_country)))
        self.assertEqual((None, "ambiguous", [1253985, 1253986, 1253987]), choose(candidates("IN", "Udaipur", by_country)))
        self.assertEqual((None, "ambiguous", [115018, 115019]), choose(candidates("IR", "Shiraz", by_country)))

    def test_population_is_not_a_tiebreaker(self):
        rows = [{"geonameid": 20, "population": 1}, {"geonameid": 10, "population": 1000000}]
        self.assertEqual((None, "ambiguous", [10, 20]), choose(rows))
        self.assertEqual((rows[0], "pinned_candidate", [10, 20]), choose(rows, 20))

    def test_existing_pin_is_never_replaced_by_a_different_unique_match(self):
        row = {"geonameid": 10, "population": 100}
        self.assertEqual((None, "pin_missing", [10]), choose([row], 20))
        self.assertEqual((row, "resolved", [10]), choose([row], 10))

    def test_existing_catalogue_pin_is_loaded(self):
        with tempfile.TemporaryDirectory() as work:
            path = pathlib.Path(work) / "capitals.tsv"
            path.write_text("iso3\tcapital\tgeoname_id\nCRI\tSan José\t3621849\n", encoding="utf-8")
            self.assertEqual([("CRI", "San José", 3621849)], METHODS["read_capital_rows"](path))

    def test_bad_layout_does_not_erase_a_previously_pinned_id(self):
        for text in (
            "CRI\tSan José\t3621849\n",
            "iso3\tgeoname_id\tcapital\nCRI\tSan José\t3621849\n",
            "iso3\tcapital\tgeoname_id\nCRI\tSan José\t3621849\textra\n",
            "iso3\tcapital\tgeoname_id\nCRI\tSan José\n",
            "iso3\tcapital\tgeoname_id\nCRI\tSan José\t03621849\n",
        ):
            with self.subTest(text=text), tempfile.TemporaryDirectory() as work:
                path = pathlib.Path(work) / "capitals.tsv"
                path.write_text(text, encoding="utf-8")
                with self.assertRaises(ValueError):
                    METHODS["read_capital_rows"](path)

    def test_documented_legacy_two_column_header_still_bootstraps(self):
        with tempfile.TemporaryDirectory() as work:
            path = pathlib.Path(work) / "capitals.tsv"
            path.write_text("# legacy\niso3\tcapital\nCRI\tSan José\n", encoding="utf-8")
            self.assertEqual([("CRI", "San José", None)], METHODS["read_capital_rows"](path))


if __name__ == "__main__":
    unittest.main()
