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
