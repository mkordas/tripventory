import unittest
from discover_external_coordinates import title_candidates

class BatchClient:
    def get(self, **params):
        self.params = params
        return {"entities": {
            "Q123": {"id": "Q123", "labels": {"en": {"value": "Café Palace"}},
                     "sitelinks": {"enwiki": {"title": "Café Palace"}}},
            "-1": {"missing": ""}}}

class BatchTitleTest(unittest.TestCase):
    def test_exact_normalized_title_and_missing_entity(self):
        client = BatchClient()
        hits, objects, errors = title_candidates(client, [{"id": "a", "name": "Cafe Palace"},
                                                          {"id": "b", "name": "Other Palace"}])
        self.assertEqual(["Q123"], hits["a"])
        self.assertEqual([], hits["b"])
        self.assertEqual(["Q123"], list(objects))
        self.assertEqual([], errors)

    def test_api_failure_keeps_batch_shape(self):
        class Busy:
            def get(self, **params):
                raise ValueError("busy")
        hits, objects, errors = title_candidates(Busy(), [{"id": "a", "name": "A"}])
        self.assertEqual({"a": []}, hits)
        self.assertEqual({}, objects)
        self.assertEqual(1, len(errors))
