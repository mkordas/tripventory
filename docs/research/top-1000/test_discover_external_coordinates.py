import unittest
from discover_external_coordinates import discover, earth_points

def claim(value, rank="normal"):
    return {"rank": rank, "mainsnak": {"snaktype": "value", "datavalue": {"value": value}}}

def coord(lat=1, lon=2, globe="Q2"):
    return {"latitude": lat, "longitude": lon, "globe": "http://www.wikidata.org/entity/" + globe}

class FakeClient:
    def get(self, **params):
        if params["action"] == "wbsearchentities":
            return {"search": [{"id": "Q1"}, {"id": "Q2"}]}
        if params["ids"] == "Q1|Q2":
            return {"entities": {q: {"id": q, "claims": {"P625": [claim(coord())],
                        "P17": [claim({"id": "Q3"})]}} for q in ("Q1", "Q2")}}
        return {"entities": {"Q3": {"claims": {"P298": [claim("FRA")]}}}}

class ExternalDiscoveryTest(unittest.TestCase):
    def test_only_earth_valid_preferred_points(self):
        entity = {"claims": {"P625": [claim(coord(4, 5)), claim(coord(91, 2), "preferred"),
                    claim(coord(1, 2, "Q111"), "preferred"), claim(coord(3, 4), "preferred")]}}
        self.assertEqual([(3, 4)], [(p["latitude"], p["longitude"]) for p in earth_points(entity)])

    def test_known_qid_reuses_existing_reference(self):
        result = discover(FakeClient(), [{"id": "a", "name": "A", "countries": "FRA"}],
                          {"Q1": ["unesco:1"]})
        a, b = result[0]["candidates"]
        self.assertEqual(["unesco:1"], a["existing_refs"])
        self.assertEqual([], a["points"])
        self.assertTrue(b["country_match"])
        self.assertEqual("REVIEW_REQUIRED", b["status"])
        self.assertEqual(1, len(b["points"]))
