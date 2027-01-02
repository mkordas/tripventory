import base64
import hashlib
import json
import sys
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
    def test_capture_budget_uses_exact_method_count_and_bounds(self):
        for count, minutes in ((1, 6), (9, 10), (14, 12), (42, 26), (50, 30), (100, 30)):
            with self.subTest(count=count):
                methods = "\n".join(f"io.tripventory.e2e.Test.capture{i}" for i in range(count)) + "\n"
                self.assertEqual(screens.capture_budget(methods), minutes)
        self.assertEqual(screens.capture_budget("io.tripventory.e2e.Test.capture useful scene\n"), 6)
        for invalid in ("", "\n", "--tests *", "io.tripventory.e2e.Test.capture\nio.tripventory.e2e.Test.capture\n"):
            with self.assertRaises(ValueError):
                screens.capture_budget(invalid)

    def test_remote_registry_accepts_growth_and_rejects_overflow_before_file_reads(self):
        def encoded(raw):
            return {"type": "file", "encoding": "base64", "size": len(raw),
                    "content": base64.b64encode(raw).decode()}

        def manifest(group):
            return json.dumps({"checkpoints": [[group + "-phone", "mobile"]], "paths": []}).encode()

        listing = []

        def api(endpoint):
            name = endpoint.split("?")[0].split("/")[-1]
            if name == "pr-screenshots.py":
                return encoded(b"VIEWS = load_local_registry()")
            if name == "screenshot-views":
                return listing
            return encoded(manifest(name.removesuffix(".json")))

        with patch.object(screens, "gh", side_effect=api) as gh:
            for count in (129, screens.MAX_GROUPS, screens.MAX_GROUPS + 1):
                listing = [{"name": f"group-{i}.json", "type": "file",
                            "size": len(manifest(f"group-{i}"))} for i in range(count)]
                gh.reset_mock()
                if count <= screens.MAX_GROUPS:
                    registry = screens.fetch_registry("owner/repo", "a" * 40)
                    self.assertEqual(len(registry), count)
                    self.assertEqual(registry["group-128"], [("group-128-phone", "mobile")])
                else:
                    with self.assertRaisesRegex(ValueError, "Invalid tested manifest directory"):
                        screens.fetch_registry("owner/repo", "a" * 40)
                    self.assertEqual(gh.call_count, 2)

    def test_auto_only_affected_views(self):
        names, unknown = screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/flight/FlightDetailPage.kt", "docs/a.md"])
        self.assertEqual(names, [n for n, _ in screens.VIEWS["flight-detail"]])
        self.assertEqual(unknown, [])
        self.assertEqual(screens.select("auto", ["backend/src/main/Foo.kt"]), ([], []))

    def test_unvisited_airport_ranking_requires_its_actual_views(self):
        names, unknown = screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/compose/UnvisitedAirportsPanel.kt"])
        ranking = [n for n, _ in screens.VIEWS["overview-unvisited-airports"]]
        self.assertEqual(names, ranking + [n for n, _ in screens.VIEWS["airport-card"]])
        self.assertFalse(unknown)
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        owners = screens.scenario_owners(root)
        self.assertEqual(len(set(owners[name] for name in ranking)), 3)

    def test_personal_records_includes_relocated_aviation_and_denial_evidence(self):
        names, unknown = screens.select("flights, personal-records, overview", [])
        self.assertFalse(unknown)
        records = [name for name, _ in screens.VIEWS["personal-records"]]
        self.assertEqual(len(records), 18)
        self.assertTrue(all(name in names for name in records))
        # Current main also includes the three additional Overview period/atlas/emblem views.
        expected = [name for group in ("flights", "personal-records", "overview")
                    for name, _ in screens.VIEWS[group]]
        self.assertEqual(len(expected), len(set(expected)))
        self.assertEqual(names, expected)
        self.assertTrue({"overview-range-phone", "overview-first-atlas-phone",
                         "overview-collected-emblem-wide-dark"}.issubset(names))
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        owners = screens.scenario_owners(root)
        for group in (
            ["overview-ranked-denied-wide", "overview-ranked-recovered-wide"],
            ["overview-rarest-denied-wide", "overview-rarest-recovered-wide"],
            ["overview-fleet-prior-wide", "overview-fleet-denied-wide",
             "overview-fleet-restored-wide", "overview-fleet-restored-phone"],
            ["overview-flight-map-closed-wide", "overview-flight-map-open-wide"],
            ["overview-flight-map-closed-phone", "overview-flight-map-open-phone"],
        ):
            self.assertEqual(len(set(owners[name] for name in group)), 1)
        for changed in ("AirportInsights.kt", "AviationShelves.kt", "map/FlightRouteMapPanel.kt"):
            selected, unmapped = screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/compose/" + changed])
            self.assertFalse(unmapped)
            self.assertTrue(all(name in selected for name in records))

    def test_atlas_country_card_paths_have_real_feature_evidence(self):
        names, unknown = screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/compose/CountryDefinitionSection.kt"])
        self.assertEqual(names, [n for n, _ in screens.VIEWS["overview-country-card"]])
        self.assertEqual(unknown, [])
        selected, unknown = screens.select("overview-country-card, country-card-summary-phone, overview-flag-shelf, quick-capture-wide, quick-capture-phone, overview-atlas-after-zoom-wide, overview-atlas-after-zoom-phone", [])
        self.assertEqual(len(selected), 11)
        self.assertFalse(unknown)

    def test_water_data_and_overview_mirror_have_relevant_visual_checkpoints(self):
        arrival = "composeApp/src/commonMain/composeResources/files/country/arrival.tsv"
        names, unknown = screens.select("auto", [arrival])
        self.assertFalse(unknown)
        new = [f"country-profile-water-{variant}-{size}"
               for size in ("phone", "wide")
               for variant in ("vatican", "vatican-detail", "regional", "regional-detail")]
        self.assertTrue(set(new).issubset(names))
        bridge_paths = [
            "composeApp/src/commonMain/kotlin/io/tripventory/compose/PlatformBridge.kt",
            "composeApp/src/wasmJsMain/kotlin/io/tripventory/compose/platform/PlatformBridge.kt",
        ]
        for bridge in bridge_paths:
            names, unknown = screens.select("auto", [bridge])
            self.assertFalse(unknown)
            self.assertIn("rarest-finds-wide-dark", names)
            self.assertIn("rarest-finds-phone-dark", names)
            self.assertIn("dark-only-overview-wide", names)
            self.assertIn("dark-only-overview-phone", names)
        owners = screens.scenario_owners(path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e")
        self.assertEqual(len(set(owners[name] for name in new)), 2)

    def test_auto_flight_route_map_keeps_flight_detail_evidence(self):
        path = "composeApp/src/commonMain/kotlin/io/tripventory/compose/map/FlightZoomedRouteMap.kt"
        names, unknown = screens.select("auto", [path])
        self.assertIn("flight-detail-phone-dark", names)
        self.assertIn("flight-detail-wide-dark", names)
        self.assertEqual(unknown, [])

    def test_override_deduplicates_and_filters(self):
        names, unknown = screens.select("flights mobile, flight-list-phone, airport-card:desktop", [])
        self.assertEqual(names, ["flight-list-phone", "airport-card-jewel-wide", "airport-card-wide"])
        self.assertFalse(unknown)

    def test_explicit_request_can_select_the_entire_registry(self):
        expected = [name for group in screens.VIEWS.values() for name, _ in group]
        self.assertEqual(screens.select(",".join(screens.VIEWS), []), (expected, []))

    def test_invalid_requests(self):
        for spec in ("https://example.com", "flights; echo x", "flights giant", "not-a-view"):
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

    def test_first_load_airport_collections_is_an_explicit_preview_checkpoint(self):
        names = ["preview-airport-collections-phone"]
        self.assertEqual(screens.select("preview-airport-collections-phone", []), (names, []))
        self.assertEqual(screens.select("preview-airport-collections mobile", []), (names, []))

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

    def test_mobile_compact_selects_and_validates_only_exact_360_by_800(self):
        registry = screens.parse_manifests({
            "compact": b'{"checkpoints":[["phone","mobile"],["phone-compact","mobile-compact"]],"paths":[]}',
        })
        self.assertEqual(screens.select("compact mobile-compact", [], views=registry), (["phone-compact"], []))
        self.assertEqual(screens.select("compact mobile", [], views=registry), (["phone"], []))
        plan = {"views": ["phone-compact"], "viewports": {"phone-compact": "mobile-compact"}}
        with tempfile.TemporaryDirectory() as tmp:
            directory = pathlib.Path(tmp)
            target = directory / "phone-compact.png"
            header = b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR"

            def write(width, height):
                target.write_bytes(header + width.to_bytes(4, "big") + height.to_bytes(4, "big"))

            for width, height in ((390, 844), (360, 844), (800, 360)):
                with self.subTest(width=width, height=height):
                    write(width, height)
                    with self.assertRaisesRegex(ValueError, "Unexpected screenshot viewport"):
                        screens.validate_files(directory, plan)
            write(360, 800)
            screens.validate_files(directory, plan)
            with self.assertRaisesRegex(ValueError, "Unexpected screenshot viewport"):
                screens.validate_files(directory, dict(plan, viewports={"phone-compact": "mobile"}))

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

    def test_candidate_preview_is_distinct_from_published_explore_evidence(self):
        names = ["candidate-preview-wide", "candidate-preview-phone", "candidate-preview-detail-phone",
                 "candidate-preview-synthetic-score-method", "candidate-preview-synthetic-score-method-phone",
                 "candidate-reviewed-score-card-saved", "candidate-reviewed-score-card-saved-phone",
                 "candidate-approved-score-phone", "candidate-approved-score-comparison",
                 "candidate-approved-score-filter", "approved-iguazu-photo-detail"]
        self.assertEqual(screens.select("candidate-preview", []), (names, []))
        approved_views = names[-4:]
        self.assertEqual(screens.select(", ".join(approved_views), []), (approved_views, []))
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        approved_scenarios = screens.scenario_filters(root, approved_views)
        self.assertEqual(len(approved_scenarios), 3)
        self.assertTrue(all("CandidatePreviewWebE2ETest." in name for name in approved_scenarios))
        phone_compare = ["official-score-comparison-phone"]
        self.assertEqual(screens.select(phone_compare[0], []), (phone_compare, []))
        phone_scenario = screens.scenario_filters(root, phone_compare)
        self.assertEqual(len(phone_scenario), 1)
        self.assertIn(next(iter(phone_scenario)), approved_scenarios)
        changed = "composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/CandidatePreviewScreen.kt"
        auto_names, auto_unknown = screens.select("auto", [changed])
        self.assertEqual(auto_names, names)
        self.assertFalse(auto_unknown)
        self.assertEqual(screens.select("explore-wide, candidate-preview", []),
                         (["explore-wide"] + names, []))
        explore_desktop = [name for name, size in screens.VIEWS["explore"] if size == "desktop"]
        combined = explore_desktop + names
        self.assertEqual(screens.select("explore desktop, candidate-preview", []), (combined, []))
        all_views = [name for name, _ in screens.VIEWS["explore"]] + names
        self.assertEqual(screens.select("explore, candidate-preview, explore", []), (all_views, []))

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
            self.assertEqual(selected, expected)
            self.assertEqual(unknown, [])
            for name in expected:
                self.assertEqual(screens.select(name, []), ([name], []))
        self.assertEqual(screens.select("collections-personal-edit-phone", [])[0],
                         ["collections-personal-edit-phone"])

    def test_flight_recovery_has_desktop_and_mobile_scenarios(self):
        names, unknown = screens.select("flights, flight-detail, flight-recovery", [])
        recovery = [name for name, _ in screens.VIEWS["flight-recovery"]]
        self.assertEqual(len(recovery), 5)
        self.assertEqual(unknown, [])
        self.assertEqual(names[-5:], recovery)
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        methods = screens.scenario_filters(root, recovery)
        self.assertEqual(len(methods), len(recovery))
        self.assertTrue(all(".FlightRecoveryWebE2ETest." in method for method in methods))

    def test_flight_support_copy_denial_can_be_requested_without_expanding_recovery(self):
        names, unknown = screens.select("flight-support-copy-denied", [])
        self.assertEqual((names, unknown), (["flight-support-copy-denied-wide", "flight-support-copy-denied-phone"], []))
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        methods = screens.scenario_filters(root, names)
        self.assertEqual(len(methods), 1)
        self.assertIn(".FlightRecoveryWebE2ETest.", methods[0])
        self.assertTrue(set(names).isdisjoint(name for name, _ in screens.VIEWS["flight-recovery"]))

    def test_flight_import_changes_select_recovery_scenarios(self):
        prefix = "composeApp/src/commonMain/kotlin/io/tripventory/compose/"
        for changed in ("CsvFlightImportCard.kt", "imports/FlightImportHubScreen.kt",
                        "imports/ImportCommitGuard.kt"):
            with self.subTest(changed=changed):
                self.assertEqual(screens.select("auto", [prefix + changed]),
                                 ([name for name, _ in screens.VIEWS["flight-recovery"]], []))

    def test_road_discovery_requires_the_handoff_and_real_gpx_checkpoints(self):
        names = ["flight-open-jaw-prompt-wide", "flight-open-jaw-draft-phone", "road-gpx-preview-phone", "road-gpx-cancel-phone"]
        self.assertEqual(screens.select("discovery-road", [])[0], names)
        self.assertEqual(screens.select("discovery-road mobile", [])[0], names[1:])
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        self.assertEqual(len(screens.scenario_filters(root, names)), 2)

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

    def test_head_plan_ignores_mergeability_and_base(self):
        head = "a" * 40
        data = {"state": "open", "head": {"sha": head, "ref": "feature", "repo": {"full_name": "owner/repo"}},
                "base": {"sha": "b" * 40, "ref": "main"}, "merge_commit_sha": None,
                "mergeable": False, "changed_files": 0, "body": "Screenshots: flights mobile"}
        with patch.object(screens, "gh", return_value=data), \
             patch.object(screens, "branch_tip", return_value=head) as tip, \
             patch.object(screens, "registry_at", return_value=screens.VIEWS) as registry:
            first = screens.head_plan("owner/repo", 42, head)
            data["base"]["sha"] = "c" * 40
            second = screens.head_plan("owner/repo", 42, head)
            self.assertEqual(first, second)
            self.assertEqual(first["views"], ["flight-list-phone"])
            self.assertEqual(first["revision"], head)
            self.assertNotIn("base", first)
            self.assertTrue(all(call.args[1] == "feature" for call in tip.call_args_list))
            registry.assert_called_with("owner/repo", head)
            data["body"] = "Screenshots: overview"
            self.assertNotEqual(first["key"], screens.head_plan("owner/repo", 42, head)["key"])
            data["head"]["repo"]["full_name"] = "other/fork"
            with self.assertRaises(screens.StalePlan):
                screens.head_plan("owner/repo", 42, head)

    def test_ready_merge_requires_current_ordered_parents_and_ready_artifacts(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        snapshot = {"mergeable": True, "merge_commit_sha": revision, "base": {"ref": "main", "sha": base}}
        ref = {"ref": "refs/heads/main", "object": {"type": "commit", "sha": base}}
        commit = {"sha": revision, "parents": [{"sha": base}, {"sha": head}]}
        run = {"id": 123, "run_attempt": 2, "head_sha": head, "event": "pull_request",
               "path": ".github/workflows/ci.yml", "repository": {"full_name": "owner/repo"},
               "head_repository": {"full_name": "owner/repo"},
               "pull_requests": [{"number": 42, "base": {"sha": base}}]}
        runs = {"workflow_runs": [run]}
        ids = {name: index for index, name in enumerate(sorted(screens.BUNDLE_ARTIFACTS), 1)}
        expected = {"revision": revision, "base": base, "run": 123, "attempt": 2, "job": 456, "artifacts": ids}
        job = {"id": 456, "name": "Build web E2E bundle", "run_id": 123, "run_attempt": 2,
               "status": "completed", "conclusion": "success",
               "started_at": "2026-12-25T05:01:00Z", "completed_at": "2026-12-25T05:09:00Z"}
        jobs = {"total_count": 1, "jobs": [job]}
        artifacts = {"total_count": 3, "artifacts": [{"name": name, "id": aid, "expired": False, "size_in_bytes": 1,
                                    "created_at": "2026-12-25T05:08:00Z"} for name, aid in ids.items()]}
        with patch.object(screens, "gh", side_effect=[ref, commit, runs, jobs, artifacts]) as api:
            self.assertEqual(screens.ready_merge("owner/repo", 42, head, snapshot),
                             expected)
            self.assertEqual(api.call_count, 5)
            self.assertTrue(all(0 < call.kwargs["timeout"] <= 8 for call in api.call_args_list))
        with patch.object(screens, "gh", side_effect=[ref, dict(commit, parents=list(reversed(commit["parents"])))]):
            self.assertIsNone(screens.ready_merge("owner/repo", 42, head, snapshot))
        stale_snapshot = dict(snapshot, base={"ref": "main", "sha": "d" * 40})
        stale = {"workflow_runs": [dict(run, path=".github/workflows/ci.yml@refs/pull/42/merge", pull_requests=[{"number": 42, "base": {"sha": "d" * 40}}])]}
        with patch.object(screens, "gh", side_effect=[ref, commit, stale, jobs, artifacts]):
            self.assertEqual(screens.ready_merge("owner/repo", 42, head, stale_snapshot),
                             expected)
        for invalid in (
            {"head_sha": "d" * 40}, {"event": "push"}, {"run_attempt": 0},
            {"path": ".github/workflows/other.yml"}, {"repository": {"full_name": "other/repo"}},
            {"head_repository": {"full_name": "outside/repo"}}, {"pull_requests": [{"number": 43}]},
        ):
            with self.subTest(invalid=invalid):
                with patch.object(screens, "gh", side_effect=[ref, commit, {"workflow_runs": [dict(run, **invalid)]}]) as api:
                    self.assertIsNone(screens.ready_merge("owner/repo", 42, head, snapshot))
                    self.assertEqual(api.call_count, 3)
        with patch.object(screens, "gh", side_effect=[ref, dict(commit, parents=[{"sha": "d" * 40}, {"sha": head}])]):
            self.assertIsNone(screens.ready_merge("owner/repo", 42, head, stale_snapshot))
        with patch.object(screens, "gh", side_effect=[ref, commit, runs, jobs, {"artifacts": []}]):
            self.assertIsNone(screens.ready_merge("owner/repo", 42, head, snapshot))
        official_job = {k: v for k, v in job.items() if k != "run_attempt"}
        with patch.object(screens, "gh", side_effect=[ref, commit, runs, {"total_count": 1, "jobs": [official_job]}, artifacts]):
            self.assertEqual(screens.ready_merge("owner/repo", 42, head, snapshot), expected)
        for broken_jobs in ({"total_count": 0, "jobs": []}, {"total_count": 1, "jobs": [dict(job, status="in_progress", conclusion=None)]},
                            {"total_count": 1, "jobs": [dict(job, conclusion="skipped")]}, {"total_count": 1, "jobs": [dict(job, run_attempt=1)]},
                            {"total_count": 1, "jobs": [dict(job, run_attempt=None)]}, {"total_count": 101, "jobs": [job]},
                            {"total_count": 2, "jobs": [job, job]}, {"jobs": [job]}):
            with patch.object(screens, "gh", side_effect=[ref, commit, runs, broken_jobs]):
                self.assertIsNone(screens.ready_merge("owner/repo", 42, head, snapshot))
        for invalid in ({"created_at": "2026-12-25T05:00:00Z"}, {"expired": True}, {"id": 0}):
            bad = {"total_count": 3, "artifacts": [dict(artifacts["artifacts"][0], **invalid), *artifacts["artifacts"][1:]]}
            with patch.object(screens, "gh", side_effect=[ref, commit, runs, jobs, bad]):
                self.assertIsNone(screens.ready_merge("owner/repo", 42, head, snapshot))
        with patch.object(screens, "gh", side_effect=[ref, commit, runs, jobs,
                                                       {"total_count": 4, "artifacts": artifacts["artifacts"] + artifacts["artifacts"][:1]}]):
            self.assertIsNone(screens.ready_merge("owner/repo", 42, head, snapshot))
        with patch.object(screens, "gh", side_effect=[ref, commit, runs, jobs, dict(artifacts, total_count=101)]):
            self.assertIsNone(screens.ready_merge("owner/repo", 42, head, snapshot))
        with patch.object(screens, "gh", side_effect=screens.subprocess.TimeoutExpired("gh", 8)):
            self.assertIsNone(screens.ready_merge("owner/repo", 42, head, snapshot))
        with patch.object(screens, "gh") as api:
            for mergeable in (False, None):
                self.assertIsNone(screens.ready_merge("owner/repo", 42, head, dict(snapshot, mergeable=mergeable)))
            api.assert_not_called()

    def test_late_miss_categories_distinguish_base_producer_and_artifact_gate(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        snapshot = {"mergeable": True, "merge_commit_sha": revision, "base": {"ref": "main"}}
        ref = {"ref": "refs/heads/main", "object": {"type": "commit", "sha": base}}
        commit = {"sha": revision, "parents": [{"sha": base}, {"sha": head}]}
        run = {"id": 123, "run_attempt": 2, "head_sha": head, "event": "pull_request",
               "path": ".github/workflows/ci.yml", "repository": {"full_name": "owner/repo"},
               "head_repository": {"full_name": "owner/repo"},
               "pull_requests": [{"number": 42}]}
        job = {"id": 456, "name": "Build web E2E bundle", "run_id": 123, "run_attempt": 2,
               "status": "completed", "conclusion": "success",
               "started_at": "2026-12-25T05:01:00Z", "completed_at": "2026-12-25T05:09:00Z"}
        jobs = {"total_count": 1, "jobs": [job]}
        for payloads, reason in (
            ([ref, dict(commit, parents=[{"sha": "d" * 40}, {"sha": head}])], "ordered-merge-parents-mismatch"),
            ([ref, commit, {"workflow_runs": []}], "no-matching-ci-run"),
            ([ref, commit, {"workflow_runs": [run]}, {"total_count": 0, "jobs": []}], "producer-not-unique"),
            ([ref, commit, {"workflow_runs": [run]}, jobs, {"total_count": 0, "artifacts": []}], "artifact-set-incomplete-or-ambiguous"),
        ):
            with self.subTest(reason=reason), patch.object(screens, "gh", side_effect=payloads):
                reasons = []
                self.assertIsNone(screens.ready_merge("owner/repo", 42, head, snapshot, active=[], reasons=reasons))
                self.assertEqual(reasons, [reason])

    def test_active_bundle_only_admits_aged_exact_running_producer(self):
        from datetime import datetime, timedelta, timezone
        now = datetime.now(timezone.utc)
        for age, status, attempt, expected in (
            (450, "in_progress", 2, [456]),
            (30, "in_progress", 2, []),
            (1000, "in_progress", 2, []),
            (450, "queued", 2, []),
            (450, "in_progress", 1, []),
            (450, "completed", 2, []),
        ):
            with self.subTest(age=age, status=status, attempt=attempt):
                jobs = {"total_count": 1, "jobs": [{
                    "id": 456, "name": "Build web E2E bundle", "run_id": 123,
                    "run_attempt": attempt, "status": status, "conclusion": None,
                    "started_at": (now - timedelta(seconds=age)).strftime("%Y-%m-%dT%H:%M:%SZ"),
                    "completed_at": None,
                }]}
                active = []
                with patch.object(screens, "gh", return_value=jobs) as probe:
                    self.assertIsNone(screens.bundle_identity(probe, "owner/repo", 123, 2, active))
                    self.assertEqual(active, expected)
                    self.assertEqual(probe.call_count, 1)

    def test_active_wait_reuses_only_verified_success_and_preserves_reservation(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        candidate = {"revision": revision, "base": base, "run": 123, "attempt": 2, "job": 456}
        verified = dict(candidate, artifacts={name: i for i, name in enumerate(sorted(screens.BUNDLE_ARTIFACTS), 1)})
        current = {"merge_commit_sha": revision, "base": {"ref": "main"}, "body": "Screenshots: overview"}
        active = {"id": 456, "run_id": 123, "run_attempt": 2, "name": "Build web E2E bundle", "status": "in_progress"}
        completed = dict(active, status="completed", conclusion="success")
        tick = [0.0]
        def monotonic():
            return tick[0]
        def sleep(seconds):
            tick[0] += seconds
        with patch.object(screens.time, "monotonic", side_effect=monotonic), \
                patch.object(screens.time, "sleep", side_effect=sleep), \
                patch.object(screens, "pr_snapshot", return_value=current), \
                patch.object(screens, "branch_tip", return_value=base), \
                patch.object(screens, "reservation_current", return_value=True) as reservation, \
                patch.object(screens, "ready_merge", return_value=verified) as validate, \
                patch.object(screens, "gh", side_effect=[active, completed]) as api:
            selected = screens.wait_for_active_bundle("owner/repo", 42, head, "overview", candidate, 300, "99")
            self.assertEqual(selected, verified)
            self.assertEqual(api.call_count, 2)
            self.assertEqual(tick[0], screens.LATE_BUNDLE_POLL_SECONDS)
            validate.assert_called_once_with("owner/repo", 42, head, current)
            self.assertEqual(reservation.call_count, 2)

    def test_active_wait_falls_back_on_budget_failure_and_changed_attempt(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        candidate = {"revision": revision, "base": base, "run": 123, "attempt": 2, "job": 456}
        current = {"merge_commit_sha": revision, "base": {"ref": "main"}, "body": "Screenshots: overview"}
        active = {"id": 456, "run_id": 123, "run_attempt": 2, "name": "Build web E2E bundle", "status": "in_progress"}
        for job, max_calls in [(active, 2), (dict(active, status="queued"), 1),
                               (dict(active, status="completed", conclusion="failure"), 1),
                               (dict(active, run_attempt=3), 1)]:
            tick = [0.0]
            def monotonic():
                return tick[0]
            def sleep(seconds):
                tick[0] += seconds
            with self.subTest(job=job), patch.object(screens.time, "monotonic", side_effect=monotonic), \
                    patch.object(screens.time, "sleep", side_effect=sleep), \
                    patch.object(screens, "pr_snapshot", return_value=current), \
                patch.object(screens, "branch_tip", return_value=base), \
                    patch.object(screens, "reservation_current", return_value=True), \
                    patch.object(screens, "ready_merge") as validate, \
                    patch.object(screens, "gh", return_value=job) as api:
                self.assertIsNone(screens.wait_for_active_bundle("owner/repo", 42, head, "overview", candidate, 30, "99"))
                self.assertEqual(api.call_count, max_calls)
                validate.assert_not_called()
        with patch.object(screens, "reservation_current", return_value=False), patch.object(screens, "gh") as api:
            with self.assertRaises(screens.StalePlan):
                screens.wait_for_active_bundle("owner/repo", 42, head, "overview", candidate, 300, "99")
            api.assert_not_called()
        with patch.object(screens, "reservation_current", return_value=True), \
                patch.object(screens, "pr_snapshot", return_value=dict(current, merge_commit_sha="d" * 40)), \
                patch.object(screens, "gh") as api:
            self.assertIsNone(screens.wait_for_active_bundle("owner/repo", 42, head, "overview", candidate, 300, "99"))
            api.assert_not_called()
        with patch.object(screens, "reservation_current", return_value=True), \
                patch.object(screens, "pr_snapshot", return_value=current), \
                patch.object(screens, "branch_tip", return_value="d" * 40), patch.object(screens, "gh") as api:
            self.assertIsNone(screens.wait_for_active_bundle("owner/repo", 42, head, "overview", candidate, 300, "99"))
            api.assert_not_called()

    def test_active_wait_gate_only_waits_with_confirmed_cold_head(self):
        head = "a" * 40
        name = f"screenshot-head-v1-42-{head}"
        cached = {"name": name, "expired": False, "size_in_bytes": 100,
                  "workflow_run": {"id": 88}}
        for artifacts, expected in (
            ([cached], "retained-head-cache-possible"),
            ([dict(cached, expired=True)], None),
            ([dict(cached, name="unrelated")], None),
            ([dict(cached, size_in_bytes=0)], None),
            ([dict(cached, workflow_run={"id": 99})], None),
            ([], None),
        ):
            with self.subTest(artifacts=artifacts), patch.object(screens, "gh", return_value={
                    "total_count": len(artifacts), "artifacts": artifacts}) as api:
                self.assertEqual(screens.head_cache_wait_gate("owner/repo", 42, head, "99"), expected)
                api.assert_called_once_with(f"repos/owner/repo/actions/artifacts?name={name}&per_page=5", timeout=5)
        for failed in ({"total_count": 6, "artifacts": []}, {}, {"artifacts": "invalid"}):
            with patch.object(screens, "gh", return_value=failed):
                self.assertEqual(screens.head_cache_wait_gate("owner/repo", 42, head, "99"),
                                 "head-cache-list-unavailable")
        with patch.object(screens, "gh", side_effect=OSError):
            self.assertEqual(screens.head_cache_wait_gate("owner/repo", 42, head, "99"),
                             "head-cache-list-unavailable")

    def test_retained_head_hint_skips_wait_but_not_immediate_verified_merge(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        plan = {"head": head, "spec": "overview", "views": ["overview"]}
        snapshot = {"body": "Screenshots: overview"}
        active = {"revision": revision, "base": base, "run": 123, "attempt": 2, "job": 456}
        verified = dict(active, artifacts={name: i for i, name in enumerate(sorted(screens.BUNDLE_ARTIFACTS), 1)})
        for immediate, gate, should_wait in ((verified, "retained-head-cache-possible", False),
                                              (None, "retained-head-cache-possible", False),
                                              (None, "head-cache-list-unavailable", False),
                                              (None, None, True)):
            def lookup(repo, pr, head, snapshot, active=None, reasons=None):
                if immediate is None:
                    active.append(dict(revision=revision, base=base, run=123, attempt=2, job=456))
                return immediate
            with self.subTest(immediate=immediate, gate=gate), tempfile.TemporaryDirectory() as tmp, \
                    patch.object(screens, "check_head_plan", return_value=plan), \
                    patch.object(screens, "pr_snapshot", return_value=snapshot), \
                    patch.object(screens, "ready_merge", side_effect=lookup), \
                    patch.object(screens, "head_cache_wait_gate", return_value=gate) as probe, \
                    patch.object(screens, "wait_for_active_bundle", return_value=verified) as wait:
                out = pathlib.Path(tmp) / "late"
                selected = screens.late_merge_plan("owner/repo", 42, head, pathlib.Path(tmp), "digest", out, 300, "99")
                self.assertEqual(wait.call_count, int(should_wait))
                self.assertEqual(probe.call_count, int(immediate is None))
                self.assertEqual(selected, verified if immediate or should_wait else None)
                self.assertEqual(out.exists(), bool(immediate or should_wait))

    def test_large_plans_keep_all_head_views_and_skip_both_merge_probes(self):
        head = "a" * 40
        data = {"body": "Screenshots: gallery"}
        candidate = {"revision": "b" * 40, "base": "c" * 40, "run": 1, "attempt": 1, "job": 2,
                     "artifacts": {name: i for i, name in enumerate(sorted(screens.BUNDLE_ARTIFACTS), 1)}}
        for count in (60, 61, 77):
            views = [(f"view-{i}", "mobile" if i % 2 else "desktop") for i in range(count)]
            with self.subTest(count=count), tempfile.TemporaryDirectory() as tmp, \
                 patch.object(screens, "pr_snapshot", return_value=data), \
                 patch.object(screens, "registry_at", return_value={"gallery": views}), \
                 patch.object(screens, "ready_merge", return_value=candidate) as probe:
                plan = screens.head_plan("owner/repo", 42, head)
                self.assertEqual(plan["views"], [name for name, _ in views])
                self.assertEqual(plan["viewports"], dict(views))
                self.assertEqual(screens.selected_source(plan, "head"), {"revision": head})
                self.assertEqual(plan.get("merge"), candidate if count == 60 else None)
                # Recreate admission without a bundle, then offer one at render time.
                probe.return_value = None
                original = screens.head_plan("owner/repo", 42, head)
                directory = pathlib.Path(tmp)
                raw = json.dumps(original).encode()
                (directory / "plan.json").write_bytes(raw)
                probe.return_value = candidate
                out = directory / "late"
                late = screens.late_merge_plan("owner/repo", 42, head, directory, hashlib.sha256(raw).hexdigest(), out)
                self.assertEqual(late, candidate if count == 60 else None)
                self.assertEqual(out.exists(), count == 60)
                self.assertEqual(probe.call_count, 3 if count == 60 else 0)

    def test_auto_plan_uses_pinned_diff_despite_base_advancing(self):
        head, base = "a" * 40, "b" * 40
        data = {"state": "open", "head": {"sha": head, "ref": "feature", "repo": {"full_name": "owner/repo"}},
                "base": {"sha": base, "ref": "main"}, "body": "Screenshots: auto", "changed_files": 1, "mergeable": False}
        newer = dict(data, base={"sha": "c" * 40, "ref": "main"}, changed_files=99)
        files = [{"filename": "composeApp/src/commonMain/kotlin/io/tripventory/flight/FlightDetailPage.kt",
                  "previous_filename": "old.kt"}]
        with patch.object(screens, "pr_snapshot", side_effect=[data, newer]), \
             patch.object(screens, "gh", return_value={"files": files}) as api, \
             patch.object(screens, "registry_at", return_value=screens.VIEWS):
            plan = screens.head_plan("owner/repo", 42, head)
            self.assertTrue(plan["views"])
            self.assertIn(f"/compare/{base}...{head}?", api.call_args.args[0])

    def test_large_compare_falls_back_to_pinned_git_diff(self):
        head, base = "a" * 40, "b" * 40
        with patch.object(screens, "gh", return_value={"files": [{"filename": "x"}] * 300}), \
             patch.object(screens.subprocess, "check_output", side_effect=[b"", b"", b"", b"", b"", b"old.kt\x00new.kt\x00"]) as git:
            self.assertEqual(screens.immutable_paths("owner/repo", base, head), ["old.kt", "new.kt"])
            self.assertIn(base + "..." + head, git.call_args.args[0])

    def test_capture_viewport_contract_for_full_gallery_without_count_limit(self):
        plan = {"views": ["phone", "compact", "wide", "hidpi"],
                "viewports": {"phone": "mobile", "compact": "mobile-compact",
                              "wide": "desktop", "hidpi": "mobile-3x"}}
        self.assertEqual(screens.capture_viewport_contract(plan),
                         "phone:390x844@1,compact:360x800@1,wide:1440x1000@1,hidpi:390x844@3")
        views = [f"view-{i}" for i in range(500)]
        large = {"views": views, "viewports": {view: "desktop" for view in views}}
        self.assertEqual(len(screens.capture_viewport_contract(large).split(",")), 500)
        self.assertTrue(screens.capture_viewport_contract(large).endswith("view-499:1440x1000@1"))
        large["viewports"]["view-499"] = "invalid"
        with self.assertRaises(ValueError):
            screens.capture_viewport_contract(large)
        for invalid in (
            {"views": ["phone", "phone"], "viewports": {"phone": "mobile"}},
            {"views": ["phone"], "viewports": {}},
            {"views": [], "viewports": {"phone": "mobile"}},
            {"views": ["phone"], "viewports": {"phone": []}},
            {"views": ["bad:name"], "viewports": {"bad:name": "mobile"}},
        ):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                screens.capture_viewport_contract(invalid)

    def test_running_renderer_stops_when_reservation_changes(self):
        head = "a" * 40
        with tempfile.TemporaryDirectory() as tmp:
            directory = pathlib.Path(tmp)
            raw = json.dumps({"pr": 42, "head": head, "spec": "auto", "views": ["wide"], "viewports": {"wide": "desktop"}}).encode()
            (directory / "plan.json").write_bytes(raw)
            digest = hashlib.sha256(raw).hexdigest()
            with patch.object(screens, "reservation_current", side_effect=[True, False]) as current:
                code = screens.run_current("owner/repo", 42, head, directory, digest, "123",
                                           [sys.executable, "-c", "import time; time.sleep(30)"], interval=0.05)
                self.assertEqual(code, 75)
                self.assertEqual(current.call_count, 2)

    def test_running_renderer_preserves_failures_and_does_not_pass_token(self):
        head = "a" * 40
        with tempfile.TemporaryDirectory() as tmp:
            directory = pathlib.Path(tmp)
            raw = json.dumps({"pr": 42, "head": head, "spec": "auto", "views": ["wide"], "viewports": {"wide": "desktop"}}).encode()
            (directory / "plan.json").write_bytes(raw)
            digest = hashlib.sha256(raw).hexdigest()
            with patch.object(screens, "reservation_current", return_value=True), \
                 patch.dict(screens.os.environ, {"GH_TOKEN": "dummy", "GITHUB_TOKEN": "dummy",
                                                "TRIPVENTORY_SCREENSHOT_VIEWPORTS": "bad",
                                                "TRIPVENTORY_SCREENSHOT_VIEWS": "bad"}):
                code = screens.run_current("owner/repo", 42, head, directory, digest, "123",
                                           [sys.executable, "-c", "import os; assert 'GH_TOKEN' not in os.environ; assert 'GITHUB_TOKEN' not in os.environ; assert os.environ['TRIPVENTORY_SCREENSHOT_VIEWPORTS'] == 'wide:1440x1000@1'; assert os.environ['TRIPVENTORY_SCREENSHOT_VIEWS'] == 'wide'"])
                self.assertEqual(code, 0)
                self.assertEqual(screens.run_current("owner/repo", 42, head, directory, digest, "123",
                                                    [sys.executable, "-c", "raise SystemExit(75)"]), 1)

    def test_only_reserved_source_is_allowed(self):
        head, base, revision = "a" * 40, "b" * 40, "c" * 40
        plan = {"head": head, "views": ["flight-list-phone"]}
        self.assertEqual(screens.selected_source(plan, "head"), {"revision": head})
        with self.assertRaises(ValueError):
            screens.selected_source(plan, "merge")
        plan["merge"] = {"base": base, "revision": revision, "run": 123, "attempt": 2, "job": 456,
                         "artifacts": {name: i for i, name in enumerate(sorted(screens.BUNDLE_ARTIFACTS), 1)}}
        self.assertEqual(screens.selected_source(plan, "merge"), plan["merge"])
        self.assertEqual(screens.selected_source(plan, "head"), {"revision": head})
        for invalid_attempt in (None, 0, -1, "2", True):
            with self.subTest(attempt=invalid_attempt):
                plan["merge"]["attempt"] = invalid_attempt
                with self.assertRaises(ValueError):
                    screens.selected_source(plan, "merge")

    def test_head_plan_rejects_selector_change(self):
        head = "a" * 40
        data = {"state": "open", "head": {"sha": head, "ref": "feature", "repo": {"full_name": "owner/repo"}},
                "changed_files": 0, "body": "Screenshots: none"}
        changed = dict(data, body="Screenshots: flights")
        with patch.object(screens, "pr_snapshot", side_effect=[data, changed]):
            with self.assertRaisesRegex(screens.StalePlan, "selection changed"):
                screens.head_plan("owner/repo", 42, head)

    def test_missing_screenshot_scenario_names_the_literal_capture_contract(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "ExampleWebE2ETest.kt").write_text(
                '''class ExampleWebE2ETest {
    @Test
    fun `captures real checkpoints`() {
        captureEvidence("known")
        captureResponsiveEvidence("known-phone", "known-wide") {}
        val deferredCheckpoint = "alpha"
        captureEvidence(deferredCheckpoint)
    }
}''',
                encoding="utf-8",
            )
            self.assertEqual(
                screens.scenario_filters(root, ["known", "known-phone", "known-wide"]),
                ["io.tripventory.e2e.ExampleWebE2ETest.captures real checkpoints"],
            )
            with self.assertRaisesRegex(
                ValueError,
                r"No scenario for alpha, beta\. Declare each checkpoint as a literal "
                r"captureEvidence or captureResponsiveEvidence argument in its owning JUnit test method",
            ):
                screens.scenario_filters(root, ["beta", "known", "alpha", "beta"])

    def test_scenario_filters_are_exact_and_deduplicated(self):
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        checkpoint_owners = screens.scenario_owners(root)

        def resolve(views):
            return screens.filters_from_owners(checkpoint_owners, views)

        first_views = ["dark-only-overview-wide", "dark-only-overview-phone", "flight-list-phone"]
        names = screens.scenario_filters(root, first_views)
        self.assertEqual(names, resolve(first_views))
        self.assertEqual(len(names), 2)
        self.assertTrue(names[0].startswith("io.tripventory.e2e.OverviewWebE2ETest."))
        self.assertTrue(names[1].startswith("io.tripventory.e2e.FlightsWebE2ETest."))
        all_views = [name for group in screens.VIEWS.values() for name, _ in group]
        all_owners = resolve(all_views)
        self.assertEqual(all_owners, list(dict.fromkeys(all_owners)))
        self.assertEqual(
            all_owners,
            list(dict.fromkeys(
                owner for view in all_views for owner in resolve([view])
            )),
        )
        self.assertEqual(resolve(all_views + all_views), all_owners)
        logbook = resolve([name for name, _ in screens.VIEWS["logbook"]])
        self.assertEqual(len(logbook), 5)
        self.assertEqual(resolve(["logbook-memory-wide", "logbook-memory-phone"]), [
            "io.tripventory.e2e.LogbookWebE2ETest.private list entries can be edited and explicitly erased",
        ])
        self.assertEqual(resolve(["logbook-selection-phone", "logbook-selection-wide"]), [
            "io.tripventory.e2e.LogbookWebE2ETest.wrap up and quick capture remain usable on the phone",
            "io.tripventory.e2e.LogbookWebE2ETest.real history and anniversary endpoints render on the logbook",
        ])
        self.assertEqual(resolve(["logbook-selection-pl-phone", "logbook-journey-phone"]), [
            "io.tripventory.e2e.LogbookWebE2ETest.touch selection opens a journey preview from Trips",
        ])
        self.assertTrue(all(name.startswith("io.tripventory.e2e.LogbookWebE2ETest.") for name in logbook))
        self.assertEqual(screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/compose/timeline/LifeLogbookPanel.kt"]), ([name for name, _ in screens.VIEWS["logbook"]], []))
        visits = ["visits-wide", "visits-phone", "visits-filled-wide", "visits-filled-phone", "manual-equivalent-wide", "manual-equivalent-phone", "manual-checkin-equivalent-wide", "manual-checkin-equivalent-phone"]
        self.assertEqual(screens.select("visits", [])[0], visits)
        self.assertEqual(
            resolve(visits),
            [
                "io.tripventory.e2e.OverviewWebE2ETest.overview is the default screen and each section keeps its address after a refresh",
                "io.tripventory.e2e.CountriesWebE2ETest.visits capture keeps year precision and shows a populated history",
                "io.tripventory.e2e.CountriesWebE2ETest.manual visit uses one reviewed attraction or the explicit town",
                "io.tripventory.e2e.OverviewWebE2ETest.quick city check in saves one explicitly reviewed attraction",
                "io.tripventory.e2e.OverviewWebE2ETest.phone quick city check in saves one explicitly reviewed attraction",
            ],
        )
        quick = ["quick-capture-wide", "quick-capture-phone", "quick-story-wide", "quick-story-phone"]
        quick_owners = resolve(quick)
        self.assertEqual(len(quick_owners), 1)
        self.assertTrue(quick_owners[0].startswith("io.tripventory.e2e.QuickCaptureWebE2ETest."))
        self.assertEqual(screens.select("auto", ["e2eTest/src/test/kotlin/io/tripventory/e2e/QuickCaptureWebE2ETest.kt"]), (quick, []))
        startup = ["web-startup-wide", "web-startup-phone", "web-startup-error"]
        owners = resolve(startup)
        self.assertEqual(len(owners), 2)
        self.assertTrue(all(name.startswith("io.tripventory.e2e.StartupWebE2ETest.") for name in owners))
        for changed in ("composeApp/src/wasmJsMain/resources/index.html",
                        "composeApp/src/wasmJsMain/kotlin/io/tripventory/compose/main.kt",
                        "e2eTest/src/test/kotlin/io/tripventory/e2e/StartupWebE2ETest.kt"):
            self.assertEqual(screens.select("auto", [changed]), (startup, []))
        self.assertEqual(len(resolve(screens.select("collection-related-unesco", [])[0])), 1)
        with self.assertRaises(ValueError):
            resolve(["unknown-view"])

    def test_inventory_accepts_multiline_literal_capture_arguments(self):
        kotlin = '''
            captureEvidence(
                /* this valid literal is the first argument */
                "example-single",
            )
            /*
            captureEvidence(
                "commented-out"
            )
            */
            captureResponsiveEvidence(
                "example-wide",
                "example-phone",
                target, phoneBottomInset = 104.0,
            )
        '''
        self.assertEqual(["example-single", "example-wide", "example-phone"], screens.source_capture_ids(kotlin))


    def test_catalogue_has_unique_checkpoint_names(self):
        ids = [name for views in screens.VIEWS.values() for name, _ in views]
        self.assertEqual(len(ids), len(set(ids)))
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        checkpoints = [
            view for file in root.glob("*.kt")
            for view in screens.source_capture_ids(file.read_text(encoding="utf-8"))
        ]
        self.assertEqual(len(checkpoints), len(set(checkpoints)), "Duplicate capture checkpoints")
        self.assertEqual(set(ids) - set(checkpoints), set(), "Registered views without a capture")
        self.assertEqual(set(checkpoints) - set(ids), set(), "Capture checkpoints missing from registry")
        # The fast preflight also checks what the actual renderer can select. A literal
        # inside an ordinary helper passes the source inventory but has no JUnit owner.
        screens.filters_from_owners(screens.scenario_owners(root), ids)

if __name__ == "__main__":
    unittest.main()
