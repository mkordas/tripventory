import copy
import importlib.util
from pathlib import Path
import unittest

SPEC = importlib.util.spec_from_file_location("snapshots", Path(__file__).resolve().parents[1] / "compare-gradle-snapshots.py")
snapshots = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(snapshots)


class SnapshotTest(unittest.TestCase):
    def setUp(self):
        self.nodes = {"core": {"dependencies": ["a", "b"], "scope": "development"}}
        self.auto = {"sha": "a"*40, "ref": "refs/heads/main",
                     "manifests": {"automatic": {"resolved": copy.deepcopy(self.nodes)}}}
        self.managed = {**self.auto, "manifests": {"managed": {"resolved": self.nodes}}}

    def test_order_and_job_name_are_irrelevant(self):
        self.nodes["core"]["dependencies"].reverse()
        self.assertFalse(snapshots.compare(self.auto, self.managed))

    def test_package_scope_and_edge_changes_are_reported(self):
        for change in ({"scope": "runtime"}, {"dependencies": ["a"]}):
            candidate = copy.deepcopy(self.managed)
            candidate["manifests"]["managed"]["resolved"]["core"].update(change)
            self.assertTrue(snapshots.compare(self.auto, candidate))
        self.nodes["extra"] = {"dependencies": []}
        self.assertTrue(snapshots.compare(self.managed, self.auto))

    def test_ref_revision_and_empty_graph_fail_closed(self):
        for change in ({"ref": "refs/heads/other"}, {"sha": "b"*40},
                       {"manifests": {"managed": {"resolved": {}}}}):
            with self.assertRaises(ValueError):
                snapshots.compare(self.auto, {**self.managed, **change})
