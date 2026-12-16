import unittest
from discover_wikipedia_coordinates import page_candidates, discover

class WikiBatchTest(unittest.TestCase):
    def test_redirect_primary_and_disambiguation(self):
        rows = [("a", ["a", "Café", "FRA"]), ("b", ["b", "Other", "FRA"])]
        payload = {"query": {"redirects": [{"from": "Café", "to": "Cafe Palace"}],
                   "pages": [{"title": "Cafe Palace", "pageid": 12, "ns": 0,
                              "coordinates": [{"lat": 1, "lon": 2, "globe": "earth", "primary": True},
                                              {"lat": 3, "lon": 4, "globe": "earth"}]},
                             {"title": "Other", "pageid": 13, "ns": 0,
                              "pageprops": {"disambiguation": ""},
                              "coordinates": [{"lat": 1, "lon": 2, "globe": "earth", "primary": True}]}]}}
        a, b = list(page_candidates(rows, payload))
        self.assertEqual("Cafe Palace", a["title"])
        self.assertEqual(1, len(a["coordinates"]))
        self.assertEqual([], b["coordinates"])

    def test_provider_failure_preserves_rows(self):
        class Busy:
            def get(self, **params):
                raise ValueError("busy")
        result = discover(Busy(), [("a", ["a", "A", "FRA"]), ("b", ["b", "B", "FRA"])])
        self.assertEqual(["a", "b"], [r["id"] for r in result])
        self.assertTrue(all(r["status"] == "PROVIDER_UNAVAILABLE" for r in result))

    def test_requests_globe_and_rejects_non_earth_or_non_primary_points(self):
        class GeoData:
            def get(self, **params):
                assert "globe" in params["coprop"].split("|")
                return {"query": {"pages": [{
                    "title": "Place", "ns": 0, "pageid": 1,
                    "coordinates": [
                        {"lat": 1, "lon": 2, "globe": "earth", "primary": True},
                        {"lat": 3, "lon": 4, "globe": "moon", "primary": True},
                        {"lat": 5, "lon": 6, "globe": "earth", "primary": False},
                        {"lat": 7, "lon": 8, "primary": True},
                    ],
                }]}}

        [result] = discover(GeoData(), [("a", ["a", "Place", "FRA"])])
        self.assertEqual([(1, 2)], [(c["lat"], c["lon"]) for c in result["coordinates"]])

    def test_section_redirect_never_inherits_article_coordinates_or_qid(self):
        payload = {"query": {
            "normalized": [{"from": "a beach", "to": "A beach"}],
            "redirects": [{"from": "A beach", "to": "A city", "tofragment": "Beach"}],
            "pages": [{"title": "A city", "ns": 0, "pageid": 1,
                       "pageprops": {"wikibase_item": "Q1"},
                       "coordinates": [{"lat": 1, "lon": 2, "globe": "earth", "primary": True}]}],
        }}
        [result] = page_candidates([("a", ["a", "a beach", "FRA"])], payload)
        self.assertEqual("SECTION_REDIRECT_REVIEW", result["status"])
        self.assertEqual("Beach", result["section"])
        self.assertEqual([], result["coordinates"])
        self.assertIsNone(result["qid"])
