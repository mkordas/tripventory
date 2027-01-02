import os
import re
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path
from revision import (ORIGIN, REQUIRED, REPO, CATALOGUE_BLOB, CATALOGUE_MARKER, CUTOVER_WORKFLOW,
                      catalogue_aware, live_catalogue_receipt, live_revision, main, ordinary_catalogue_allowed,
                      require_cutover_invocation, select_green, validate, validate_cutover)

OLD, GREEN, NEW, FOREIGN = ("1"*40, "2"*40, "3"*40, "4"*40)


def run(sha, id, status="completed", conclusion="success", branch="main",
        event="push", repo=REPO, workflow_path=".github/workflows/ci.yml"):
    return dict(id=id, head_sha=sha, status=status, conclusion=conclusion,
                head_branch=branch, event=event, path=workflow_path, head_repository={"full_name":repo})


def artifact_versions():
    return {"artifacts":[dict(name=n, expired=False, size_in_bytes=100) for n in REQUIRED]}


class SelectionTest(unittest.TestCase):
    def fixture(self, runs, history=(NEW, GREEN, OLD), artifacts=None):
        def get(path):
            if path == "commits/main":
                return {"sha":history[0]}
            if path.startswith("commits?sha="):
                return [{"sha":s} for s in history]
            if path.startswith("actions/workflows/ci.yml/runs?"):
                return {"workflow_runs":runs}
            if path.endswith("/artifacts?per_page=100"):
                return (artifacts or {}).get(int(path.split("/")[2]), artifact_versions())
            raise AssertionError(path)
        return get

    def test_in_progress_tip_does_not_block_green_parent(self):
        self.assertEqual((GREEN, 2), select_green(self.fixture([
            run(NEW, 3, "in_progress", None), run(OLD, 1), run(GREEN, 2)])))

    def test_failed_tip_foreign_branch_or_pull_request_not_deployed(self):
        self.assertEqual((GREEN, 2), select_green(self.fixture([
            run(NEW, 3, conclusion="failure"), run(NEW, 5, branch="topic"),
            run(NEW, 6, event="pull_request"), run(NEW, 7, repo="someone/else"),
            run(NEW, 9, workflow_path=".github/workflows/pr-checks.yml"),
            run(FOREIGN, 8), run(GREEN, 2)])))

    def test_main_order_not_completion_order(self):
        self.assertEqual((NEW, 3), select_green(self.fixture([
            run(OLD, 1), run(GREEN, 2), run(NEW, 3)])))

    def test_missing_or_expired_artifacts_falls_back(self):
        missing = {"artifacts":[dict(name="web-e2e-revision",expired=False,size_in_bytes=5)]}
        self.assertEqual((GREEN, 2), select_green(self.fixture([
            run(NEW, 3), run(GREEN, 2)], artifacts={3:missing})))

    def test_complete_alternate_run_for_same_newest_sha_is_not_hidden(self):
        missing = {"artifacts":[]}
        self.assertEqual((NEW, 4), select_green(self.fixture([
            run(NEW, 3), run(NEW, 4), run(GREEN, 2)], artifacts={3:missing})))

    def test_preflight_reads_pinned_public_origin_without_environment_vars(self):
        with patch.dict(os.environ, {}, clear=True), patch("revision.subprocess.check_output", return_value=OLD) as curl:
            self.assertEqual(OLD, live_revision())
            self.assertEqual(f"{ORIGIN}/revision.txt", curl.call_args.args[0][-1])

    def test_mutation_validation_rejects_mismatched_environment_origin(self):
        with patch.dict(os.environ, {"GITHUB_REPOSITORY":REPO}, clear=True), patch("revision.sys.argv", ["revision.py","validate",GREEN,"2"]):
            with self.assertRaisesRegex(ValueError, "Unexpected deployment origin"):
                main()

    def test_no_candidate_no_deploy(self):
        self.assertIsNone(select_green(self.fixture([run(NEW, 3, "queued", None)])))

    def validate_fixture(self, live_tip=NEW, conclusion="success", diverge=False, rollback=False, actual=GREEN):
        def get(path):
            if path == "actions/runs/2":
                return run(actual, 2, conclusion=conclusion)
            if path == "commits/main":
                return {"sha":live_tip}
            if path == f"compare/{GREEN}...{live_tip}":
                return {"status":"diverged" if diverge else "ahead",
                        "merge_base_commit":{"sha":GREEN}}
            if path == f"compare/{OLD}...{GREEN}":
                return {"status":"ahead","merge_base_commit":{"sha":OLD}}
            if path == f"compare/{NEW}...{GREEN}":
                return {"status":"behind","merge_base_commit":{"sha":GREEN}}
            raise AssertionError(path)
        return get

    def test_new_main_push_during_packaging_is_allowed(self):
        validate(GREEN, 2, OLD, self.validate_fixture())

    def test_divergence_and_rollback_refused(self):
        with self.assertRaises(ValueError):
            validate(GREEN, 2, OLD, self.validate_fixture(diverge=True))
        with self.assertRaises(ValueError):
            validate(GREEN, 2, NEW, self.validate_fixture())

    def test_exact_run_must_still_be_green_and_match(self):
        for kwargs in ({"conclusion":"failure"}, {"actual":NEW}):
            with self.assertRaises(ValueError):
                validate(GREEN, 2, OLD, self.validate_fixture(**kwargs))

    def test_invalid_sha_refused_before_api(self):
        with self.assertRaises(ValueError):
            validate("bad", 2, OLD, self.validate_fixture())


class CatalogueCutoverGateTest(unittest.TestCase):
    def fixture(self, aware, tip=NEW):
        def get(path):
            if path == "commits/main":
                return {"sha":tip}
            if path.startswith("contents/deploy/test?ref="):
                target = path.rsplit("=",1)[1]
                return [{"name":CATALOGUE_MARKER.rsplit("/",1)[-1], "path":CATALOGUE_MARKER,
                         "type":"file", "sha":CATALOGUE_BLOB}] if target in aware else []
            if path == "actions/runs/2":
                return run(GREEN, 2)
            if path == "actions/runs/2/artifacts?per_page=100":
                return artifact_versions()
            if path == f"compare/{OLD}...{GREEN}":
                return {"status":"ahead","merge_base_commit":{"sha":OLD}}
            if path == f"compare/{GREEN}...{tip}":
                return {"status":"ahead","merge_base_commit":{"sha":GREEN}}
            raise AssertionError(path)
        return get

    def test_marker_freezes_all_ordinary_rollouts_before_activation_even_old_green(self):
        get=self.fixture({NEW,GREEN})
        for target in (OLD,GREEN):
            with self.subTest(target=target):
                self.assertFalse(ordinary_catalogue_allowed(target,OLD,get,
                    receipt=lambda: self.fail("Cannot trust old binary receipt"),live=lambda: OLD))
        self.assertTrue(ordinary_catalogue_allowed(GREEN,OLD,self.fixture(set()),
            receipt=lambda: self.fail("No cutover"),live=lambda: OLD))

    def test_only_live_compatible_receipt_and_compatible_target_allow_ordinary_rollout(self):
        get=self.fixture({GREEN,NEW})
        self.assertTrue(ordinary_catalogue_allowed(NEW,GREEN,get,receipt=lambda: True,live=lambda: GREEN))
        self.assertFalse(ordinary_catalogue_allowed(NEW,GREEN,get,receipt=lambda: False,live=lambda: GREEN))
        self.assertFalse(ordinary_catalogue_allowed(NEW,GREEN,get,receipt=lambda: True,live=lambda: NEW))
        self.assertFalse(ordinary_catalogue_allowed(OLD,GREEN,get,receipt=lambda: True,live=lambda: GREEN))

    def test_ambiguous_or_wrong_marker_cannot_be_mistaken_for_old_binary(self):
        entry={"name":CATALOGUE_MARKER.rsplit("/",1)[-1],"path":CATALOGUE_MARKER,"type":"file","sha":CATALOGUE_BLOB}
        for items in ([dict(entry,sha="0"*40)],[entry,entry],{"message":"not found"}):
            with self.subTest(items=items),self.assertRaises(ValueError):
                catalogue_aware(GREEN,lambda _:items)

    def test_receipt_is_exact_public_sanitized_status_on_fixed_origin(self):
        with patch("revision.subprocess.check_output",return_value='{"status":"UP"}') as curl:
            self.assertTrue(live_catalogue_receipt())
            self.assertEqual(f"{ORIGIN}/actuator/health/catalogueIdentitySteady",curl.call_args.args[0][-1])
        for value in ('{"status":"DOWN"}','{"status":"UP","details":{"unexpected":true}}','bad-json'):
            with patch("revision.subprocess.check_output",return_value=value):
                self.assertFalse(live_catalogue_receipt())
        with patch("revision.subprocess.check_output",side_effect=subprocess.CalledProcessError(22,"curl")):
            self.assertFalse(live_catalogue_receipt())

    def test_dedicated_validation_requires_exact_workflow_and_compatible_green_main(self):
        env={"GITHUB_REPOSITORY":REPO,"GITHUB_REF":"refs/heads/main","GITHUB_EVENT_NAME":"workflow_dispatch",
             "GITHUB_WORKFLOW_REF":CUTOVER_WORKFLOW,"CATALOGUE_CUTOVER_ACTIVATE":"true","URL":ORIGIN}
        require_cutover_invocation(env)
        for key,value in (("GITHUB_WORKFLOW_REF","other-workflow"),("CATALOGUE_CUTOVER_ACTIVATE","false"),
                          ("GITHUB_REF","refs/heads/topic"),("GITHUB_EVENT_NAME","push")):
            with self.subTest(key=key),self.assertRaises(ValueError):
                require_cutover_invocation(dict(env,**{key:value}))
        validate_cutover(GREEN,2,OLD,self.fixture({GREEN,NEW},tip=GREEN))
        with self.assertRaisesRegex(ValueError,"exact current main"):
            validate_cutover(GREEN,2,OLD,self.fixture({GREEN,NEW},tip=NEW))
        with self.assertRaisesRegex(ValueError,"compatibility marker"):
            validate_cutover(GREEN,2,OLD,self.fixture({NEW},tip=GREEN))


class PackageTest(unittest.TestCase):
    def test_test_image_routes_connect_to_backend_on_phone_origin(self):
        image = Path(__file__).with_name("Dockerfile").read_text()
        for key, value in {
            "ENABLED": "true", "ISSUER_URL": ORIGIN, "WEB_BASE_URL": ORIGIN,
            "RESOURCE_URL": ORIGIN + "/mcp",
            "CHATGPT_REDIRECT_URI": "https://chatgpt.com/connector_platform_oauth_redirect",
        }.items():
            self.assertIn(f"TRIPVENTORY_CONNECT_{key}={value}", image.split())
        nginx = Path(__file__).with_name("nginx.conf").read_text()
        routes = re.findall(r"location ~ (\S+) \{([^{}]+)\}", nginx)
        proxy = [re.compile(pattern) for pattern, body in routes if "proxy_pass http://127.0.0.1:8081;" in body]
        for path in ["/explore", "/api/v1/connect/consent", "/actuator/health", "/actuator/health/readiness", "/actuator/health/catalogueIdentity", "/actuator/health/catalogueIdentitySteady", "/mcp", "/oauth2/register",
                     "/oauth2/authorize", "/oauth2/token", "/oauth2/revoke", "/oauth2/userinfo",
                     "/.well-known/oauth-authorization-server", "/.well-known/oauth-protected-resource",
                     "/.well-known/oauth-protected-resource/mcp"]:
            self.assertTrue(any(rule.match(path) for rule in proxy), path)
        for path in ["/", "/mcp-other", "/actuator/env", "/actuator/health/db", "/actuator/health/catalogueIdentity/private", "/actuator/health/catalogueIdentitySteady/private", "/app/", "/app/index.html"]:
            self.assertFalse(any(rule.match(path) for rule in proxy), path)

    def test_selected_revision_is_used_and_mixed_artifacts_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "artifacts"
            web = src / "web-e2e-wasm-dist"
            rev = src / "web-e2e-revision"
            backend = src / "web-e2e-backend-jar"
            for d in (web, rev, backend):
                d.mkdir(parents=True)
            (web / "preview-web-mode.txt").write_text("production-v1")
            (web / "composeApp.js").write_text("fixture")
            (web / "fixture.wasm").write_text("fixture")
            (web / "index.html").write_text('<meta name="google-signin-client_id" content="">')
            (backend / "backend-fixture.jar").write_text("fixture")
            (rev / "web-e2e-revision.txt").write_text(GREEN)
            env = dict(os.environ, GITHUB_SHA=NEW, DEPLOY_SHA=GREEN,
                       CLIENT="123-test.apps.googleusercontent.com")
            package = Path(__file__).with_name("package.sh")
            out = Path(tmp) / "out"
            subprocess.run(["bash", str(package), str(src), str(out)], env=env, check=True)
            self.assertEqual(GREEN, (out / "web/revision.txt").read_text().strip())
            self.assertIn(env["CLIENT"], (out / "web/index.html").read_text())
            (rev / "web-e2e-revision.txt").write_text(NEW)
            rejected = subprocess.run(["bash", str(package), str(src), str(Path(tmp) / "bad")], env=env)
            self.assertNotEqual(0, rejected.returncode)
            self.assertFalse((Path(tmp) / "bad").exists())


if __name__ == "__main__":
    unittest.main()
