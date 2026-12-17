import unittest
from recover_component_names import reconcile

def raw(components):
    return {"id_no": 1, "components_list": components}

def component(ref, name, lat, lon):
    return {"ref": ref, "name": name, "latitude": lat, "longitude": lon}

def pinned(key, lat, lon):
    return {"unesco_ref": "1", "component_ref": key, "latitude": str(lat), "longitude": str(lon)}

class RecoverNamesTest(unittest.TestCase):
    def test_match_point_not_suffix(self):
        points = [pinned("1-001", 1, 2), pinned("1-002", 3, 4)]
        names, report = reconcile([raw([component("1rev-001", "Second", 3, 4)])], points, [])
        self.assertEqual("1-002", names[0]["component_ref"])
        self.assertEqual(1, report["added"])

    def test_ambiguous_point_is_not_accepted(self):
        points = [pinned("1-001", 1, 2), pinned("1-002", 1, 2)]
        names, report = reconcile([raw([component("1-001", "Ambiguous", 1, 2)])], points, [])
        self.assertEqual([], names)
        self.assertEqual(1, report["no_unique_pinned_point"])

    def test_reviewed_name_never_overwritten(self):
        old = {"component_ref": "1-001", "source_component_ref": "1-001", "name": "Reviewed", "source": "https://example.org"}
        names, report = reconcile([raw([component("1-001", "Different", 1, 2)])], [pinned("1-001", 1, 2)], [old])
        self.assertEqual([old], names)
        self.assertEqual(1, report["preserved_reviewed"])

    def test_conflicting_names_not_accepted(self):
        names, report = reconcile([raw([component("1-001", "A", 1, 2), component("1-002", "B", 1, 2)])],
                                  [pinned("1-001", 1, 2)], [])
        self.assertEqual([], names)
        self.assertEqual(1, report["conflicting_names"])
