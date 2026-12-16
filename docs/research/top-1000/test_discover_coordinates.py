import unittest
from audit_coordinates import point
from discover_coordinates import norm, propose

class DiscoveryTest(unittest.TestCase):
    def test_normalization(self):
        self.assertEqual(norm("Hạ Long Bay"), norm("Ha Long Bay"))
        self.assertEqual("cafe", norm("Café"))

    def test_proposals_never_resolve_and_reject_wrong_country(self):
        pool = {"a": ["a", "Café Palace", "FRA", "LANDMARK", "nomination:editorial", ""]}
        catalogue = {"curated:x": point(1, 2, "FRA", "curated:x", "catalogue:x"),
                     "curated:y": point(3, 4, "CAN", "curated:y", "catalogue:y")}
        result = propose(pool, pool, catalogue, {}, {k: {"cafe palace"} for k in catalogue}, {}, {})
        self.assertEqual(["curated:x"], [v["target"] for v in result[0]["candidates"]])
        self.assertEqual(100, result[0]["candidates"][0]["score"])
        self.assertEqual([], propose(pool, pool, catalogue, {"a": catalogue["curated:x"]}, {}, {}, {}))

    def test_parent_url_is_only_a_review_lead(self):
        pool = {"a": ["a", "Small temple", "FRA", "LANDMARK", "https://whc.unesco.org/en/list/1/", ""]}
        result = propose(pool, pool, {"unesco:1": point(1, 2, "FRA", "unesco:1", "unesco:1")},
                         {}, {}, {}, {})
        self.assertEqual("linked property; verify scope", result[0]["candidates"][0]["method"])

if __name__ == "__main__":
    unittest.main()
