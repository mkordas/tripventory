import base64
import importlib.util
import pathlib
import tempfile
import unittest
from unittest.mock import patch

path = pathlib.Path(__file__).resolve().parents[1] / "pr-screenshots.py"
spec = importlib.util.spec_from_file_location("pr_screenshots", path)
screens = importlib.util.module_from_spec(spec)
spec.loader.exec_module(screens)

class ScreenshotSelectionTest(unittest.TestCase):
    def test_auto_only_affected_views(self):
        names, unknown = screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/flight/FlightDetailPage.kt", "docs/a.md"])
        self.assertEqual(names, [n for n, _ in screens.VIEWS["flight-detail"]])
        self.assertEqual(unknown, [])
        self.assertEqual(screens.select("auto", ["backend/src/main/Foo.kt"]), ([], []))

    def test_override_deduplicates_and_filters(self):
        names, unknown = screens.select("flights mobile, flight-list-phone, airport-card:desktop", [])
        self.assertEqual(names, ["flight-list-phone", "airport-card-wide"])
        self.assertFalse(unknown)

    def test_invalid_and_oversized_requests(self):
        for spec in ("https://example.com", "flights; echo x", "flights giant", "not-a-view", ",".join(screens.VIEWS)):
            with self.subTest(spec=spec), self.assertRaises(ValueError):
                screens.select(spec, [])

    def test_explicit_group_requires_available_viewport(self):
        with self.assertRaisesRegex(ValueError, "No mobile-3x checkpoint"):
            screens.select("flights mobile-3x", [])
        self.assertEqual(screens.select("flights mobile, flights mobile", [])[0], ["flight-list-phone"])

    def test_unknown_ui_is_not_silently_approved(self):
        names, unknown = screens.select("auto", ["composeApp/src/commonMain/kotlin/Foo.kt"])
        self.assertEqual(names, [])
        self.assertEqual(len(unknown), 1)

    def test_body_override_roundtrip(self):
        body = "## What you can try\nDescription\nScreenshots: overview\n## Tests\n"
        self.assertEqual(screens.field(screens.set_field(body, "flights mobile")), "flights mobile")
        self.assertEqual(screens.field(screens.set_field(body, "auto")), "auto")
        self.assertEqual(screens.field("No override"), "auto")
        self.assertEqual(screens.field("Screenshots: "), "auto")
        with self.assertRaises(ValueError):
            screens.field("Screenshots: auto\nScreenshots: none")

    def test_legacy_marker_compatibility(self):
        old = "<!-- pr-evidence-views: airport-weather-wide, atlas-header-phone-dark -->"
        self.assertEqual(screens.select(screens.field(old), [])[0], ["airport-weather-wide", "atlas-header-phone-dark"])
        self.assertEqual(screens.field("<!-- pr-evidence-views: -->"), "auto")
        self.assertEqual(screens.field(old + "\nScreenshots: none"), "none")
        with self.assertRaises(ValueError):
            screens.field(old + "\n" + old)

    def test_preview_controls_are_selectable(self):
        names = ["preview-controls-wide-light", "preview-controls-phone-dark"]
        self.assertEqual(screens.select("preview-controls", [])[0], names)
        self.assertEqual(screens.select("preview-controls mobile", [])[0], names[1:])
        self.assertEqual(screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/compose/DevLiveReloadBar.kt"]), (names, []))
        self.assertEqual(screens.select("auto", ["e2eTest/src/test/kotlin/io/tripventory/e2e/PreviewControlsWebE2ETest.kt"]), (names, []))

    def test_airline_wordmark_hidpi_requires_physical_pixels(self):
        names = [name for name, _ in screens.VIEWS["airline-brand"]]
        self.assertEqual(screens.select("airline-brand", [])[0], names)
        self.assertEqual(screens.select("airline-brand mobile-3x", [])[0], [names[2]])
        self.assertEqual(screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/compose/AirlineRasterSampling.kt"]), (names, []))
        with tempfile.TemporaryDirectory() as tmp:
            directory = pathlib.Path(tmp)
            target = directory / (names[2] + ".png")
            header = b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR"
            target.write_bytes(header + (390).to_bytes(4, "big") + (844).to_bytes(4, "big"))
            with self.assertRaises(ValueError):
                screens.validate_files(directory, {"views": [names[2]]})
            target.write_bytes(header + (1170).to_bytes(4, "big") + (2532).to_bytes(4, "big"))
            screens.validate_files(directory, {"views": [names[2]]})

    def test_polish_layout_checkpoints_are_selectable(self):
        names = ["overview-polish-phone", "explore-polish-phone", "explore-polish-wide", "memory-hunt-polish-phone", "flight-detail-polish-phone"]
        self.assertEqual(screens.select("localization-pl", [])[0], names)
        self.assertEqual(screens.select("localization-pl mobile", [])[0], names[:2] + names[3:])

    def test_signature_views_are_selectable(self):
        names, unknown = screens.select("signature-matterhorn mobile, signature-eiffel-inked-detail-dark", [])
        self.assertEqual(names, [n for n, size in screens.VIEWS["signature-matterhorn"] if size == "mobile"] + ["signature-eiffel-inked-detail-dark"])
        self.assertFalse(unknown)
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        self.assertEqual(len(screens.scenario_filters(root, names)), 3)

    def test_collection_checkpoints_are_selectable(self):
        names = ["collections-related-unesco-wide", "collections-related-unesco-phone"]
        self.assertEqual(screens.select("collection-related-unesco", [])[0], names)
        self.assertEqual(screens.select("collection-related-unesco mobile", [])[0], names[1:])
        self.assertEqual(screens.select("collections-world-icons-wide, collections-members-phone", [])[0],
                         ["collections-world-icons-wide", "collections-members-phone"])
        for changed in ("WorldSetCard.kt", "CollectionArtwork.kt", "CollectibleEmblems.kt", "TravelDataPanel.kt"):
            selected, unknown = screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/compose/" + changed])
            expected = [name for group in ("collection-rosters", "collection-related-unesco", "collection-states")
                        for name, _ in screens.VIEWS[group]]
            self.assertEqual(len(expected), screens.MAX_IMAGES + 1)
            self.assertEqual(selected, expected[:screens.MAX_IMAGES])
            self.assertEqual(unknown, ["Automatic selection exceeds image budget; specify affected views."])
        self.assertEqual(screens.select("collections-personal-edit-phone", [])[0],
                         ["collections-personal-edit-phone"])

    def test_artifacts_must_be_exact(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = pathlib.Path(tmp)
            plan = {"views": ["flight-list-phone"]}
            (directory / "plan.json").write_text("{}")
            with self.assertRaises(ValueError):
                screens.validate_files(directory, plan)
            (directory / "flight-list-phone.png").write_bytes(b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR" + (390).to_bytes(4, "big") + (844).to_bytes(4, "big") + bytes(16))
            screens.validate_files(directory, plan)
            (directory / "old-view.png").write_bytes(b"\x89PNG\r\n\x1a\n" + bytes(32))
            with self.assertRaises(ValueError):
                screens.validate_files(directory, plan)

    def test_tested_merge_base_uses_raw_parents_not_event_base(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        raw = f"tree {'d' * 40}\nparent {base}\nparent {head}\n\nparent {'e' * 40}\n"
        with patch.object(screens.subprocess, "check_output", side_effect=[revision + "\n", raw]):
            self.assertEqual(screens.tested_merge_base(head, revision), base)
        with patch.object(screens.subprocess, "check_output", side_effect=[revision + "\n", raw]):
            with self.assertRaisesRegex(ValueError, "merge parents"):
                screens.tested_merge_base("f" * 40, revision)
        with patch.object(screens.subprocess, "check_output", return_value="e" * 40 + "\n"):
            with self.assertRaisesRegex(ValueError, "Checked-out revision"):
                screens.tested_merge_base(head, revision)
        for malformed in (f"tree {'d' * 40}\nparent {head}\n\nmessage",
                          f"tree {'d' * 40}\nparent {base}\nparent {head}\nparent {'e' * 40}\n\nmessage"):
            with patch.object(screens.subprocess, "check_output", side_effect=[revision + "\n", malformed]):
                with self.assertRaisesRegex(ValueError, "merge parents"):
                    screens.tested_merge_base(head, revision)

    def test_registry_at_reads_literal_data_without_executing_code(self):
        def response(source):
            return {"encoding": "base64", "type": "file", "size": len(source), "content": base64.b64encode(source).decode()}
        revision = "a" * 40
        source = b'VIEWS = {"new": [("new-phone", "mobile")]}\nraise RuntimeError("not executed")\n'
        with patch.object(screens, "gh", return_value=response(source)):
            catalogue = screens.registry_at("owner/repo", revision)
        self.assertEqual(screens.select("new mobile", [], views=catalogue), (["new-phone"], []))
        for invalid in (b'VIEWS = dict()', b'VIEWS = {"x": [("../bad", "mobile")]}', b'VIEWS = {"x": [("same", "mobile"), ("same", "desktop")]}'):
            with self.subTest(invalid=invalid), patch.object(screens, "gh", return_value=response(invalid)), self.assertRaises(ValueError):
                screens.registry_at("owner/repo", revision)

    def test_registry_cache_preserves_mapping_and_fetches_once(self):
        registry = screens.parse_manifests({
            "new-screen": b'{"checkpoints":[["new-phone","mobile"]],"paths":["composeApp/src/**/NewScreen.kt"],"rules":[]}'
        })
        changed = "composeApp/src/commonMain/kotlin/io/tripventory/NewScreen.kt"
        with tempfile.TemporaryDirectory() as tmp, patch.dict(screens.os.environ, {"SCREENSHOT_REGISTRY_CACHE": tmp}), \
             patch.object(screens, "fetch_registry", return_value=registry) as fetch:
            first = screens.registry_at("owner/repo", "a" * 40)
            second = screens.registry_at("owner/repo", "a" * 40)
            self.assertEqual(screens.select("auto", [changed], views=first), screens.select("auto", [changed], views=second))
            self.assertEqual(second.paths, registry.paths)
            fetch.assert_called_once_with("owner/repo", "a" * 40)

    def test_additive_paths_do_not_hide_priority_rules(self):
        registry = screens.parse_manifests({
            "new-screen": b'{"checkpoints":[["new-phone","mobile"]],"paths":["composeApp/src/**/FlightDetailPage.kt"]}',
            "flight-detail": b'{"checkpoints":[["old-phone","mobile"]],"paths":[],"rules":[{"priority":10,"patterns":["*flightdetail*"]}]}'
        })
        changed = "composeApp/src/commonMain/kotlin/io/tripventory/FlightDetailPage.kt"
        self.assertEqual(screens.select("auto", [changed], views=registry), (["new-phone", "old-phone"], []))

    def test_distributed_manifest_auto_mapping(self):
        registry = screens.parse_manifests({
            "new-screen": b'{"checkpoints":[["new-phone","mobile"]],"paths":["composeApp/src/**/NewScreen.kt"]}'
        })
        changed = "composeApp/src/commonMain/kotlin/io/tripventory/NewScreen.kt"
        self.assertEqual(screens.select("auto", [changed], views=registry), (["new-phone"], []))
        self.assertEqual(screens.select("auto", ["scripts/screenshot-views/new-screen.json"], views=registry), (["new-phone"], []))
        self.assertEqual(screens.select("new-screen mobile", [], views=registry), (["new-phone"], []))
        deleted = "scripts/screenshot-views/deleted.json"
        self.assertEqual(screens.select("auto", [deleted], views=registry), ([], [deleted]))
        for invalid in (
            b'{"checkpoints":[["new-phone","mobile"]],"paths":["/etc/*"]}',
            b'{"checkpoints":[["new-phone","mobile"]],"paths":["composeApp/src/../*"]}',
            b'{"checkpoints":[["new-phone","mobile"]],"paths":[],"paths":[]}',
        ):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                screens.parse_manifests({"new-screen": invalid})

    @patch.object(screens, "registry_at", return_value=screens.VIEWS)
    def test_live_pr_scope_and_plan_changes(self, _registry):
        head = "a" * 40
        revision = "b" * 40
        repo = "owner/repo"
        base = "d" * 40
        data = {"base": {"sha": base, "ref": "main"}, "state": "open", "head": {"sha": head, "ref": "feature", "repo": {"full_name": repo}}, "merge_commit_sha": revision, "mergeable": True, "changed_files": 1, "body": "Screenshots: flights mobile"}
        refs = patch.object(screens, "branch_tip", side_effect=lambda _repo, ref: data["base" if ref == "main" else "head"]["sha"])
        parents = patch.object(screens, "merge_parents", side_effect=lambda _repo, _rev: [data["base"]["sha"], data["head"]["sha"]])
        refs.start()
        self.addCleanup(refs.stop)
        parents.start()
        self.addCleanup(parents.stop)
        pages = [[{"filename": "composeApp/src/commonMain/kotlin/FlightDetailPage.kt"}]]
        with patch.object(screens, "gh", side_effect=[data, pages, data]):
            first = screens.live(repo, 42, head, revision, base)
        self.assertEqual(first["views"], ["flight-list-phone"])
        data["body"] = "Screenshots: flight-detail mobile"
        with patch.object(screens, "gh", side_effect=[data, pages, data]):
            second = screens.live(repo, 42, head, revision, base)
        self.assertNotEqual(first["key"], second["key"])
        with patch.object(screens, "gh", side_effect=[data, pages, data]):
            another = screens.live(repo, 43, head, revision, base)
        self.assertNotEqual(second["key"], another["key"])
        with patch.object(screens, "gh", return_value=data), self.assertRaises(ValueError):
            screens.live(repo, 42, "c" * 40, revision, base)
        data["base"]["sha"] = "e" * 40
        with patch.object(screens, "gh", return_value=data), self.assertRaises(screens.StalePlan):
            screens.live(repo, 42, head, revision, base)
        data["base"]["sha"] = base
        data["merge_commit_sha"] = "f" * 40
        with patch.object(screens, "gh", return_value=data), self.assertRaises(screens.StalePlan):
            screens.live(repo, 42, head, revision, base)
        data["merge_commit_sha"] = revision
        data["mergeable"] = False
        with patch.object(screens, "gh", return_value=data), self.assertRaises(screens.StalePlan):
            screens.live(repo, 42, head, revision, base)
        data["mergeable"] = True
        data["head"]["repo"]["full_name"] = "other/fork"
        with patch.object(screens, "gh", return_value=data), self.assertRaises(ValueError):
            screens.live(repo, 42, head, revision, base)

    def test_live_rejects_selection_changed_during_planning(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        data = {"state": "open", "head": {"sha": head, "ref": "feature", "repo": {"full_name": "owner/repo"}},
                "base": {"ref": "main"}, "merge_commit_sha": revision, "mergeable": True,
                "changed_files": 0, "body": "Screenshots: none"}
        changed = dict(data, body="Screenshots: flights")
        with patch.object(screens, "gh", side_effect=[data, [[]], changed]), \
             patch.object(screens, "branch_tip", side_effect=lambda _repo, ref: head if ref == "feature" else base), \
             patch.object(screens, "merge_parents", return_value=[base, head]), \
             patch.object(screens, "registry_at", return_value=screens.VIEWS):
            with self.assertRaisesRegex(screens.StalePlan, "selection changed"):
                screens.live("owner/repo", 42, head, revision, base)

    def test_resolve_waits_with_backoff_for_current_merge(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        data = {"base": {"ref": "main", "sha": base}, "mergeable": True, "merge_commit_sha": revision}
        waiting = dict(data, mergeable=None, merge_commit_sha=None)
        with patch.object(screens, "pr_snapshot", side_effect=[waiting, waiting, waiting, data]), \
             patch.object(screens, "branch_tip", return_value=base), \
             patch.object(screens, "merge_parents", return_value=[base, head]), \
             patch.object(screens.time, "sleep") as pause:
            self.assertEqual(screens.resolve_current("owner/repo", 42, head), {"base": base, "revision": revision})
            self.assertEqual([call.args[0] for call in pause.call_args_list], [1, 2, 4])

    def test_resolve_distinguishes_pending_conflicting_and_stale_base(self):
        head, base, old = "a" * 40, "b" * 40, "d" * 40
        data = {"base": {"ref": "main", "sha": base}, "mergeable": False, "merge_commit_sha": None}
        with patch.object(screens, "branch_tip", return_value=base), patch.object(screens.time, "sleep"):
            with patch.object(screens, "pr_snapshot", return_value=data):
                with self.assertRaises(screens.MergeConflict):
                    screens.resolve_current("owner/repo", 42, head, attempts=3)
            with patch.object(screens, "pr_snapshot", return_value=dict(data, base={"ref": "main", "sha": old})):
                with self.assertRaises(screens.MergePending):
                    screens.resolve_current("owner/repo", 42, head, attempts=3)
            with patch.object(screens, "pr_snapshot", return_value=dict(data, mergeable=None)):
                with self.assertRaises(screens.MergePending):
                    screens.resolve_current("owner/repo", 42, head, attempts=3)
            with patch.object(screens, "pr_snapshot", side_effect=screens.StalePlan("Head changed")):
                with self.assertRaises(screens.StalePlan):
                    screens.resolve_current("owner/repo", 42, head, attempts=3)

    def test_resolve_retries_temporary_api_failure_without_guessing_revision(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        data = {"base": {"ref": "main", "sha": base}, "mergeable": True, "merge_commit_sha": revision}
        error = screens.subprocess.CalledProcessError(1, ["gh", "api"])
        with patch.object(screens, "pr_snapshot", side_effect=[error, data]), \
             patch.object(screens, "branch_tip", return_value=base), \
             patch.object(screens, "merge_parents", return_value=[base, head]), \
             patch.object(screens.time, "sleep") as pause:
            self.assertEqual(screens.resolve_current("owner/repo", 42, head), {"base": base, "revision": revision})
            pause.assert_called_once_with(1)
        with patch.object(screens, "pr_snapshot", side_effect=error), patch.object(screens.time, "sleep"):
            with self.assertRaises(screens.subprocess.CalledProcessError):
                screens.resolve_current("owner/repo", 42, head, attempts=2)

    def test_exact_snapshot_retries_missing_sha_even_if_mergeable(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        data = {"base": {"ref": "main"}, "merge_commit_sha": revision, "mergeable": True}
        waiting = dict(data, merge_commit_sha=None)
        with patch.object(screens, "pr_snapshot", side_effect=[waiting, waiting, data]), \
             patch.object(screens, "branch_tip", return_value=base), \
             patch.object(screens, "merge_parents", return_value=[base, head]), \
             patch.object(screens.time, "sleep") as pause:
            self.assertEqual(screens.exact_snapshot("owner/repo", 42, head, revision, base), data)
            self.assertEqual([call.args[0] for call in pause.call_args_list], [2, 4])

    def test_exact_snapshot_retries_temporary_merge_calculation(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        data = {"base": {"ref": "main"}, "merge_commit_sha": revision, "mergeable": True}
        with patch.object(screens, "pr_snapshot", side_effect=[dict(data, mergeable=None), data]), \
             patch.object(screens, "branch_tip", return_value=base), \
             patch.object(screens, "merge_parents", return_value=[base, head]), \
             patch.object(screens.time, "sleep") as pause:
            self.assertEqual(screens.exact_snapshot("owner/repo", 42, head, revision, base), data)
            pause.assert_called_once_with(2)

    def test_scenario_filters_are_exact_and_deduplicated(self):
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        names = screens.scenario_filters(root, ["dark-only-overview-wide", "dark-only-overview-phone", "flight-list-phone"])
        self.assertEqual(len(names), 2)
        self.assertTrue(names[0].startswith("io.tripventory.e2e.OverviewWebE2ETest."))
        self.assertTrue(names[1].startswith("io.tripventory.e2e.FlightsWebE2ETest."))
        all_views = [name for group in screens.VIEWS.values() for name, _ in group]
        all_owners = screens.scenario_filters(root, all_views)
        self.assertEqual(all_owners, list(dict.fromkeys(all_owners)))
        self.assertEqual(
            all_owners,
            list(dict.fromkeys(
                owner for view in all_views for owner in screens.scenario_filters(root, [view])
            )),
        )
        visits = ["visits-wide", "visits-phone", "visits-filled-wide", "visits-filled-phone"]
        self.assertEqual(screens.select("visits", [])[0], visits)
        self.assertEqual(
            screens.scenario_filters(root, visits),
            [
                "io.tripventory.e2e.OverviewWebE2ETest.overview is the default screen and each section keeps its address after a refresh",
                "io.tripventory.e2e.CountriesWebE2ETest.visits capture keeps year precision and shows a populated history",
            ],
        )
        quick = ["quick-capture-wide", "quick-capture-phone", "quick-story-wide", "quick-story-phone"]
        quick_owners = screens.scenario_filters(root, quick)
        self.assertEqual(len(quick_owners), 1)
        self.assertTrue(quick_owners[0].startswith("io.tripventory.e2e.QuickCaptureWebE2ETest."))
        self.assertEqual(screens.select("auto", ["e2eTest/src/test/kotlin/io/tripventory/e2e/QuickCaptureWebE2ETest.kt"]), (quick, []))
        startup = ["web-startup-wide", "web-startup-phone", "web-startup-error"]
        owners = screens.scenario_filters(root, startup)
        self.assertEqual(len(owners), 2)
        self.assertTrue(all(name.startswith("io.tripventory.e2e.StartupWebE2ETest.") for name in owners))
        for changed in ("composeApp/src/wasmJsMain/resources/index.html",
                        "composeApp/src/wasmJsMain/kotlin/io/tripventory/compose/main.kt",
                        "e2eTest/src/test/kotlin/io/tripventory/e2e/StartupWebE2ETest.kt"):
            self.assertEqual(screens.select("auto", [changed]), (startup, []))
        self.assertEqual(len(screens.scenario_filters(root, screens.select("collection-related-unesco", [])[0])), 1)
        with self.assertRaises(ValueError):
            screens.scenario_filters(root, ["unknown-view"])

    def test_catalogue_has_unique_checkpoint_names(self):
        ids = [name for views in screens.VIEWS.values() for name, _ in views]
        self.assertEqual(len(ids), len(set(ids)))
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        code = "\n".join(f.read_text() for f in root.glob("*.kt"))
        import re
        checkpoints = re.findall(r'captureEvidence\("([a-z0-9-]+)"(?:\s*,|\))', code)
        for wide, phone in re.findall(r'captureResponsiveEvidence\("([a-z0-9-]+)", "([a-z0-9-]+)"', code):
            checkpoints.extend([wide, phone])
        self.assertEqual(len(checkpoints), len(set(checkpoints)), "Duplicate capture checkpoints")
        self.assertEqual(set(ids) - set(checkpoints), set(), "Registered views without a capture")
        self.assertEqual(set(checkpoints) - set(ids), set(), "Capture checkpoints missing from registry")

if __name__ == "__main__":
    unittest.main()
