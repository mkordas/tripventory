import copy
import datetime as dt
import hashlib
import json
import unittest
from unittest.mock import patch

import catalogue_cutover as cutover

OLD, TARGET = "1"*40, "2"*40
IMAGE = cutover.IMAGE_PREFIX + "sha256:" + "a"*64


def service():
    return {"name": cutover.SERVICE, "etag": "etag-1", "generation": "1", "observedGeneration": "1",
            "terminalCondition": {"state": "CONDITION_SUCCEEDED"}, "latestReadyRevision": "old",
            "latestCreatedRevision": "old", "trafficStatuses": [{"revision": "old", "percent": 100}],
            "traffic": [{"type": "TRAFFIC_TARGET_ALLOCATION_TYPE_LATEST", "percent": 100}],
            "scaling": {"scalingMode": "AUTOMATIC"}, "labels": {"existing": "retained"},
            "template": {"revision": "old", "timeout": "60s", "serviceAccount": "runtime@tripventory-test.iam.gserviceaccount.com",
                         "containers": [{"image": "old-image", "env": [{"name": "DB_URL", "value": "synthetic"}]}]}}


class FakeCloud:
    def __init__(self):
        self.state = service()
        self.events = []
        self.fail = None
        self.proof = {"liveSha": OLD, "targetSha": TARGET}
        self.sessions = 0

    def get_service(self):
        return copy.deepcopy(self.state)

    def inspect_identity(self, s, proof):
        self.events.append("inspect")
        if self.fail == "preflight":
            raise cutover.Blocked("no verified provider")

    def db_read(self):
        return {"sessions": self.sessions, "marker_table": False}

    def patch(self, s, mask, changes):
        assert s["etag"] == self.state["etag"]
        self.events.append(("patch", mask, copy.deepcopy(changes)))
        self.state.update(copy.deepcopy(changes))
        self.state["etag"] += "x"
        if "template" in changes:
            self.state["latestCreatedRevision"] = "candidate" if any(
                e["name"] == cutover.APPROVAL for e in changes["template"]["containers"][0]["env"]) else "steady"
            self.state["latestReadyRevision"] = self.state["latestCreatedRevision"]
            self.state["trafficStatuses"] = [{"revision": self.state["latestReadyRevision"], "percent": 100}]
        return self.get_service()

    def wait_drain(self, s, timeout):
        self.events.append("drain")
        if self.fail == "drain":
            raise cutover.Blocked("writer remains")

    def backup(self):
        self.events.append("backup")
        if self.fail == "backup":
            raise cutover.Blocked("backup failed")
        return "12345"

    def public_receipt(self, target, *, steady):
        self.events.append("verify-steady" if steady else "verify-candidate")
        if self.fail == "verify" or (self.fail == "steady" and steady):
            raise cutover.Blocked("marker unavailable")


class CutoverTest(unittest.TestCase):
    def test_check_preflight_cannot_mutate(self):
        cloud = FakeCloud()
        with patch.object(cutover, "live_sha", return_value=OLD), patch.object(cutover.revision, "validate"),                 patch.object(cutover.revision, "has_artifacts", return_value=True), patch.object(cutover.revision, "ancestor", return_value=True):
            cutover.preflight(cloud, TARGET, 1, cloud.proof)
            self.assertEqual(["inspect"], cloud.events)
            cloud.fail = "preflight"
            with self.assertRaises(cutover.Blocked):
                cutover.preflight(cloud, TARGET, 1, cloud.proof)
            self.assertFalse(any(isinstance(e, tuple) for e in cloud.events))

    def test_tags_and_split_rejected_before_identity_or_stop(self):
        for traffic in ([{"revision": "old", "percent": 100, "tag": "old"}],
                        [{"revision": "old", "percent": 50}, {"revision": "other", "percent": 50}]):
            cloud = FakeCloud()
            cloud.state["trafficStatuses"] = traffic
            with self.assertRaises(cutover.Blocked):
                cutover.preflight(cloud, TARGET, 1, cloud.proof)
            self.assertEqual([], cloud.events)

    def test_explicit_one_shot_order_and_no_old_rollback(self):
        cloud = FakeCloud()
        phases = []
        cutover.activate(cloud, cloud.get_service(), TARGET, IMAGE, lambda phase, **kw: phases.append((phase, kw)))
        self.assertEqual(["before-drain", "draining", "backup-verified", "candidate-staged", "activation-started", "verified"],
                         [p for p, _ in phases])
        actions = [e[0] if isinstance(e, tuple) else e for e in cloud.events]
        self.assertEqual(["patch", "drain", "backup", "patch", "patch", "verify-candidate", "patch", "verify-steady"], actions)
        first, stage, start, steady = [e[2] for e in cloud.events if isinstance(e, tuple)]
        self.assertEqual(0, first["scaling"]["manualInstanceCount"])
        self.assertEqual([{"type": "TRAFFIC_TARGET_ALLOCATION_TYPE_REVISION", "revision": "old", "percent": 100}], first["traffic"])
        self.assertEqual(IMAGE, stage["template"]["containers"][0]["image"])
        self.assertIn({"name": cutover.APPROVAL, "value": "true"}, stage["template"]["containers"][0]["env"])
        self.assertEqual(1, start["scaling"]["manualInstanceCount"])
        self.assertEqual(IMAGE, steady["template"]["containers"][0]["image"])
        self.assertNotIn(cutover.APPROVAL, [e["name"] for e in steady["template"]["containers"][0]["env"]])
        self.assertEqual({"scalingMode": "AUTOMATIC"}, steady["scaling"])
        self.assertEqual("retained", steady["labels"]["existing"])

    def test_drain_or_backup_failure_never_starts_candidate(self):
        for failure in ("drain", "backup"):
            cloud = FakeCloud()
            cloud.fail = failure
            with self.assertRaises(cutover.Blocked):
                cutover.activate(cloud, cloud.get_service(), TARGET, IMAGE, lambda *args, **kwargs: None)
            mutations = [e for e in cloud.events if isinstance(e, tuple)]
            self.assertEqual(1, len(mutations))
            self.assertEqual(0, cloud.state["scaling"]["manualInstanceCount"])
            self.assertEqual("old-image", cloud.state["template"]["containers"][0]["image"])

    def test_failed_activation_receipt_disables_only_exact_candidate(self):
        cloud = FakeCloud()
        cloud.fail = "verify"
        phases = []
        with self.assertRaises(cutover.Blocked):
            cutover.activate(cloud, cloud.get_service(), TARGET, IMAGE, lambda phase, **kw: phases.append(phase))
        self.assertEqual("activation-unverified-disabled", phases[-1])
        self.assertEqual(IMAGE, cloud.state["template"]["containers"][0]["image"])
        self.assertEqual(0, cloud.state["scaling"]["manualInstanceCount"])
        self.assertNotIn("verified", phases)

    def test_final_steady_receipt_failure_disables_exact_forward_image(self):
        cloud = FakeCloud()
        cloud.fail = "steady"
        phases = []
        with self.assertRaises(cutover.Blocked):
            cutover.activate(cloud, cloud.get_service(), TARGET, IMAGE, lambda phase, **kw: phases.append(phase))
        self.assertIn("verify-candidate", cloud.events)
        self.assertIn("verify-steady", cloud.events)
        self.assertEqual("activation-unverified-disabled", phases[-1])
        self.assertEqual(IMAGE, cloud.state["template"]["containers"][0]["image"])
        self.assertNotIn(cutover.APPROVAL, [e["name"] for e in cloud.state["template"]["containers"][0]["env"]])
        self.assertEqual(0, cloud.state["scaling"]["manualInstanceCount"])
        self.assertNotIn("verified", phases)

    def test_candidate_and_steady_receipts_use_distinct_exact_public_endpoints(self):
        cloud = cutover.Cloud({})
        readiness = "/actuator/health/readiness"
        identity = "/actuator/health/catalogueIdentity"
        steady = "/actuator/health/catalogueIdentitySteady"
        with patch.object(cutover, "live_sha", return_value=TARGET), patch.object(cutover, "health", return_value=True) as health:
            cloud.public_receipt(TARGET, steady=False)
            self.assertEqual([(origin, path) for origin in (cutover.ORIGIN, cutover.CANONICAL)
                              for path in (readiness, identity)], [c.args for c in health.call_args_list])
            health.reset_mock()
            cloud.public_receipt(TARGET, steady=True)
            self.assertEqual([(origin, path) for origin in (cutover.ORIGIN, cutover.CANONICAL)
                              for path in (readiness, identity, steady)], [c.args for c in health.call_args_list])
        for failed_origin in (cutover.ORIGIN, cutover.CANONICAL):
            with patch.object(cutover, "live_sha", return_value=TARGET), patch.object(
                    cutover, "health", side_effect=lambda origin, path: not (origin == failed_origin and path == steady)):
                with self.assertRaisesRegex(cutover.Blocked, "Steady catalogue"):
                    cloud.public_receipt(TARGET, steady=True)

    def test_bad_image_and_previous_phase_never_mutate(self):
        cloud = FakeCloud()
        with self.assertRaises(cutover.Blocked):
            cutover.activate(cloud, cloud.get_service(), TARGET, "https://other.invalid/image:latest", lambda *args: None)
        self.assertEqual([], cloud.events)
        cloud.state["labels"]["catalogue-cutover-phase"] = "draining"
        with self.assertRaises(cutover.Blocked):
            cutover.preflight(cloud, TARGET, 1, cloud.proof)
        self.assertEqual([], cloud.events)

    def test_protected_proof_and_explicit_activation(self):
        now = dt.datetime.now(dt.UTC)
        evidence = {"edition": cutover.EDITION, "targetSha": TARGET, "liveSha": OLD, "service": cutover.SERVICE,
                    "databaseConnection": "synthetic", "database": "synthetic", "databaseRole": "synthetic",
                    "verifiedAt": now.isoformat(), "writerInventorySha256": "a"*64, "exclusiveCredential": True,
                    "externalWritersStopped": True, "restoreOperation": "123-operation", "recoverySource": "verified-cloud-sql-restore-operation"}
        self.assertEqual(evidence, cutover.proof_input(json.dumps(evidence), TARGET, now))
        for changed in ({}, dict(evidence, externalWritersStopped=False),
                        dict(evidence, verifiedAt=(now-dt.timedelta(hours=2)).isoformat()),
                        dict(evidence, targetSha=OLD)):
            with self.assertRaises(cutover.Blocked):
                cutover.proof_input(json.dumps(changed), TARGET, now)
        env = {"GITHUB_ACTIONS":"true", "GITHUB_REPOSITORY":cutover.revision.REPO, "GITHUB_REF":"refs/heads/main",
               "GITHUB_EVENT_NAME":"workflow_dispatch", "GITHUB_WORKFLOW_REF":cutover.WORKFLOW,
               "PROJECT":cutover.PROJECT, "REGION":cutover.REGION, "URL":cutover.ORIGIN}
        cutover.environment(env)
        with self.assertRaises(cutover.Blocked):
            cutover.environment(env, True)
        cutover.environment(dict(env, CATALOGUE_CUTOVER_ACTIVATE="true"), True)

    def test_permission_failure_and_incomplete_inventory_fail_closed(self):
        with patch.object(cutover, "api", return_value={"permissions":["run.services.get"]}):
            with self.assertRaises(cutover.Blocked):
                cutover.permissions(cutover.RUN + cutover.SERVICE, {"run.services.get", "run.services.update"})
        with patch.object(cutover, "api", return_value={"unreachable":["region"]}):
            with self.assertRaises(cutover.Blocked):
                cutover.pages(cutover.RUN+"projects/test/locations", "locations")


if __name__ == "__main__":
    unittest.main()
