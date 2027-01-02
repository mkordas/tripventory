import hashlib
import importlib.util
import json
import pathlib
import shutil
import sys
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "generate-art-registry.py"
SPEC = importlib.util.spec_from_file_location("generate_art_registry", SCRIPT)
gen = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gen
SPEC.loader.exec_module(gen)


class GenerateArtRegistryTest(unittest.TestCase):
    def test_shipped_registry_passes_all_checks(self):
        errors = gen.check_artifacts(gen.ROOT)
        self.assertEqual([], errors)

    def test_manifest_counts_and_shard_bounds(self):
        manifest = json.loads(gen.MANIFEST_PATH.read_text(encoding="utf-8"))
        places, keys, aliases = gen.load_canonical_places(gen.ROOT)
        self.assertEqual(len(places), manifest["totalCanonicalPlaces"])
        self.assertEqual({group: sum(p.group == group for p in places) for group, _ in gen.SHARD_GROUPS},
                         manifest["countsByGroup"])
        self.assertEqual(len(aliases), manifest["totalAliases"])
        self.assertEqual(len(keys), manifest["preservedIllustrationKeys"])
        self.assertEqual(sum(count for _, count in gen.SHARD_GROUPS) + len(gen.ADDED_SHARDS), manifest["shardCount"])
        self.assertEqual(gen.MAX_SHARD_SIZE, manifest["maxShardSize"])
        self.assertEqual(12, len(manifest["accentPalette"]))
        self.assertEqual(24, len(manifest["goldenArtKeys"]))

        total_from_shards = sum(s["count"] for s in manifest["shards"])
        self.assertEqual(manifest["totalCanonicalPlaces"], total_from_shards)
        for s in manifest["shards"]:
            self.assertGreaterEqual(s["count"], 1)
            self.assertLessEqual(s["count"], 45)
        pack_chunks = [s["packChunk"] for s in manifest["shards"]]
        self.assertEqual(len(pack_chunks), len(set(pack_chunks)))

    def test_deterministic_regeneration(self):
        first = gen.build_expected_artifacts(gen.ROOT, preserve_existing_lifecycle=False)
        second = gen.build_expected_artifacts(gen.ROOT, preserve_existing_lifecycle=False)
        self.assertEqual(first["manifest"], second["manifest"])
        self.assertEqual(first["aliases"], second["aliases"])
        self.assertEqual(first["registry_files"], second["registry_files"])
        self.assertEqual(first["brief_files"], second["brief_files"])

    def test_reviewed_canonical_transitions_keep_the_reserved_shards(self):
        from dataclasses import replace
        places, _, aliases = gen.load_canonical_places(gen.ROOT)
        by_key = {p.art_key: p for p in places}
        _, owners = gen.assign_shards(places)
        for key, (shard, group, ref) in gen.PINNED_GROUP_TRANSITIONS.items():
            place = by_key[key]
            self.assertEqual((shard, group, ref), (owners[key], place.group, place.unesco_ref))
            if ref:
                self.assertEqual(ref, aliases[key.removeprefix("sight-")])
                self.assertNotIn("unesco-" + ref, by_key)
        self.assertNotIn("everest", aliases)
        invalid = [replace(p, unesco_ref="999999") if p.art_key == "sight-yellowstone" else p
                   for p in places]
        with self.assertRaisesRegex(ValueError, "explicit migration required"):
            gen.assign_shards(invalid)

    def test_pinned_assignments_survive_rename_and_explicit_addition(self):
        from dataclasses import replace
        places, _, _ = gen.load_canonical_places(gen.ROOT)
        _, original = gen.assign_shards(places)
        changed = replace(places[0], name_en="ZZZ renamed")
        _, renamed = gen.assign_shards([changed, *places[1:]])
        self.assertEqual(original, renamed)
        _, retired = gen.assign_shards(places[1:])
        self.assertEqual({k: v for k, v in original.items() if k != places[0].art_key}, retired)
        extra = replace(places[0], art_key="sight-new-test", canonical_id="new-test")
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "catalogue-art").mkdir()
            ledger = root / "catalogue-art/assignments.tsv"
            ledger.write_text((gen.ART_DIR / "assignments.tsv").read_text(encoding="utf-8"), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "explicit shard assignments"):
                gen.assign_shards([*places, extra], root)
            with ledger.open("a", encoding="utf-8") as handle:
                handle.write(f"{extra.art_key}\t{original[places[0].art_key]}\n")
            _, added = gen.assign_shards([*places, extra], root)
            self.assertEqual(original, {k: v for k, v in added.items() if k != extra.art_key})

    def test_drafts_do_not_pass_production_gate(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            shutil.copytree(gen.ROOT / "backend/src/main/resources/catalogue", root / "backend/src/main/resources/catalogue")
            shutil.copytree(gen.ART_DIR, root / "catalogue-art")
            path = root / "catalogue-art/briefs/non-unesco-01.tsv"
            header, rows = gen.read_tsv(path)
            rows[0].update(brief_review_status="DRAFT", must_show_features="")
            path.write_text(gen.render_tsv(header, rows, path.read_text().splitlines()[:2]), encoding="utf-8")
            self.assertTrue(any("factual brief must be READY" in e for e in gen.check_artifacts(root, require_ready=True)))

    def test_golden_readiness_only_reports_draft_golden_keys(self):
        manifest = json.loads(gen.MANIFEST_PATH.read_text(encoding="utf-8"))
        expected = set()
        for shard in manifest["shards"]:
            _, rows = gen.read_tsv(gen.ROOT / shard["briefsFile"])
            expected.update(row["art_key"] for row in rows
                            if row["art_key"] in gen.GOLDEN_SET and row["brief_review_status"] != "READY")
        errors = gen.check_artifacts(gen.ROOT, require_ready=True, ready_shard="golden")
        self.assertEqual(expected, {error.split(": ", 1)[0] for error in errors})
        self.assertTrue(all(error.endswith("READY before drawing") for error in errors))
        self.assertEqual(["Unknown readiness shard: typo"], gen.check_artifacts(
            gen.ROOT, require_ready=True, ready_shard="typo"
        ))

    def test_original_golden_review_keeps_owner_attestation_and_binding(self):
        places, _, _ = gen.load_canonical_places(gen.ROOT)
        by_key = {place.art_key: place for place in places}
        for key in ("sight-eiffel-tower", "sight-colosseum"):
            with self.subTest(key=key), tempfile.TemporaryDirectory() as tmp:
                root = pathlib.Path(tmp)
                place = by_key[key]
                row = gen.build_brief_row(place)
                features = row["candidate_features"].split("|")
                row.update(brief_review_status="READY", references="", reviewer="mkordas",
                           must_show_features="|".join(features), lookalikes="reviewed peer fixture",
                           distinguishing_features="reviewed form fixture")
                self.assertEqual([], gen.validate_brief_row(row, "test/01"))
                self.assertTrue(any("expected >=2 references" in e for e in gen.validate_brief_row(
                    dict(row, art_key="sight-not-golden-fixture"), "test/01")))
                self.assertTrue(any("expected >=2 references" in e for e in gen.validate_brief_row(
                    dict(row, references="https://example.org/a (Fixture, CC BY 4.0)"), "test/01")))
                evidence = gen.review_template(place, row)
                path = gen.review_path(root, "test/01", key)
                path.parent.mkdir(parents=True)
                def validate(payload):
                    path.write_text(json.dumps(payload), encoding="utf-8")
                    return gen.validate_review(root, "test/01", place, row)
                self.assertTrue(validate(evidence), "unsigned template must not pass")
                evidence.update(author="art-fixture", reviewedOn="2026-01-01", originalWork=True,
                                ownerReviewUrl="https://github.com/mkordas/tripventory/pull/42#pullrequestreview-1",
                                verifiedFeatures=features)
                if place.component_count > 1:
                    evidence["componentSelection"] = {"scope": "COMPONENT", "componentRef": place.components[0][0],
                                                       "rationale": "Pinned component fixture"}
                self.assertEqual([], validate(evidence))
                self.assertTrue(validate(dict(evidence, ownerReviewUrl="https://example.org/review")))
                self.assertTrue(validate(dict(evidence, originalWork=False)))
                self.assertTrue(validate(dict(evidence, author=evidence["reviewer"])))
                self.assertTrue(validate(dict(evidence, author="@MKORDAS")))
                other_row = dict(row, reviewer="other-reviewer")
                other_evidence = dict(evidence, reviewer=other_row["reviewer"],
                                      briefSha256=gen.fingerprint(other_row))
                path.write_text(json.dumps(other_evidence), encoding="utf-8")
                self.assertEqual([f"{key}: source-free golden review must declare the repository owner mkordas"],
                                 gen.validate_review(root, "test/01", place, other_row))
                self.assertTrue(validate(dict(evidence, verifiedFeatures=features[:-1])))
                self.assertTrue(validate(dict(evidence, briefSha256="0" * 64)))
                if place.component_count > 1:
                    self.assertTrue(validate(dict(evidence, componentSelection={
                        **evidence["componentSelection"], "componentRef": "not-pinned",
                    })))

    def test_every_shipped_place_has_editorial_visual_concept(self):
        manifest = json.loads(gen.MANIFEST_PATH.read_text(encoding="utf-8"))
        keys = set()
        for shard in manifest["shards"]:
            _, rows = gen.read_tsv(gen.ROOT / shard["briefsFile"])
            for row in rows:
                key = row["art_key"]
                self.assertNotIn(key, keys)
                keys.add(key)
                field = "candidate_features" if row["brief_review_status"] == "DRAFT" else "must_show_features"
                if row["brief_review_status"] == "DRAFT":
                    self.assertFalse(row["must_show_features"], key)
                features = [f.strip() for f in row[field].split("|") if f.strip()]
                self.assertGreaterEqual(len(features), 2, key)
                self.assertLessEqual(len(features), 4, key)
                self.assertEqual(len(features), len({f.casefold() for f in features}), key)
                self.assertTrue(row["signature_feature"].strip(), key)
                self.assertTrue(row["composition"].strip(), key)
        self.assertEqual(manifest["totalCanonicalPlaces"], len(keys))

    def test_icon_concept_regressions(self):
        cases = {
            "unesco-cultural-19.tsv": ("sight-colosseum", "solid attic level", "four stacked arched"),
            "unesco-cultural-26.tsv": ("sight-machu-picchu", "roofless", "citadel rooftops"),
            "non-unesco-08.tsv": ("sight-easter-island", "moai", "small distant ahu"),
            "unesco-natural-05.tsv": ("sight-yosemite", "Half Dome", "Bridalveil"),
        }
        for file, (key, required, prohibited) in cases.items():
            _, rows = gen.read_tsv(gen.BRIEFS_DIR / file)
            row = next(r for r in rows if r["art_key"] == key)
            features = row["candidate_features"] if row["brief_review_status"] == "DRAFT" else row["must_show_features"]
            self.assertIn(required, features, key)
            self.assertNotIn(prohibited, features, key)

    def test_refined_icon_defaults_match_curated_candidates(self):
        keys = {"sight-matterhorn", "sight-park-guell", "sight-santorini",
                "sight-santorini-oia", "sight-hollywood-sign", "sight-easter-island",
                "sight-yosemite", "unesco-1194", "sight-colosseum", "sight-machu-picchu"}
        places, _, _ = gen.load_canonical_places(gen.ROOT)
        by_key = {p.art_key: p for p in places}
        _, owners = gen.assign_shards(places)
        checked = set()
        for path in gen.BRIEFS_DIR.glob("*.tsv"):
            _, rows = gen.read_tsv(path)
            for row in rows:
                key = row["art_key"]
                if key not in keys:
                    continue
                default = gen.build_brief_row(by_key[key])
                self.assertIn(default["signature_feature"], default["candidate_features"].split("|"), key)
                self.assertEqual([], gen.validate_brief_row(row, owners[key]), key)
                if key == "unesco-1194":
                    self.assertIn("1194rev-004", default["representative_component"], key)
                checked.add(key)
        self.assertEqual(keys, checked)

    def test_golden_compositions_cover_all_lods_and_survive_regeneration(self):
        places, _, _ = gen.load_canonical_places(gen.ROOT)
        by_key = {p.art_key: p for p in places}
        audit = gen.build_icon_audit(gen.ROOT)
        active = {r["art_key"]: r for r in audit["briefs"]}
        self.assertEqual(set(gen.GOLDEN_ART_KEYS), set(gen.GOLDEN_COMPOSITIONS))
        for key in gen.GOLDEN_ART_KEYS:
            default = gen.build_brief_row(by_key[key])
            row = active[key]
            for label in ("24 dp:", "48 dp:", "PLATE:"):
                self.assertIn(label, default["composition"], key)
                self.assertIn(label, row["composition"], key)
            self.assertIn(default["signature_feature"], default["candidate_features"].split("|"), key)
            if row["brief_review_status"] == "DRAFT":
                self.assertIn(row["primary_motif"], row["composition"], key)
        self.assertIn("open base arch", active["sight-eiffel-tower"]["primary_motif"])
        self.assertIn("1194rev-004", active["unesco-1194"]["representative_component"])
        self.assertIn("DE-BW-10", active["unesco-1363"]["representative_component"])

    def test_serial_component_candidates_match_pinned_component_ids(self):
        places, _, _ = gen.load_canonical_places(gen.ROOT)
        by_key = {p.art_key: p for p in places}
        _, components = gen.read_tsv(gen.SETS_DIR / "unesco-components.tsv")
        component_ids = {(r["unesco_ref"], r["component_ref"]) for r in components}
        coordinates = {(r["unesco_ref"], r["component_ref"]): (float(r["latitude"]), float(r["longitude"]))
                       for r in components}
        audit = gen.build_icon_audit(gen.ROOT)
        active = {r["art_key"]: r for r in audit["briefs"]}
        for key, candidate in gen.SERIAL_COMPONENT_CANDIDATES.items():
            if key not in by_key:
                continue  # Retired places can remain in the editorial source ledger.
            place = by_key[key]
            self.assertEqual(str(place.unesco_ref), candidate["unesco_ref"], key)
            self.assertGreater(place.component_count, 1, key)
            if candidate.get("reconciliation_reason"):
                self.assertIsNone(candidate["component_ref"], key)
                self.assertTrue(candidate["official_component_ref"], key)
                self.assertTrue(candidate["evidence_url"].startswith("https://whc.unesco.org/"), key)
                self.assertEqual(active[key]["brief_review_status"], "DRAFT", key)
                self.assertTrue(candidate["pinned_candidates"], key)
                for ref in candidate["pinned_candidates"]:
                    self.assertIn((candidate["unesco_ref"], ref), component_ids, key)
            else:
                self.assertIn((candidate["unesco_ref"], candidate["component_ref"]), component_ids, key)
                if "official_component_ref" in candidate:
                    self.assertNotEqual(candidate["official_component_ref"], candidate["component_ref"], key)
                    lat, lon = coordinates[(candidate["unesco_ref"], candidate["component_ref"])]
                    self.assertAlmostEqual(lat, candidate["official_latitude"], delta=0.0000051, msg=key)
                    self.assertAlmostEqual(lon, candidate["official_longitude"], delta=0.0000051, msg=key)
                if "ordered_component_points" in candidate:
                    ordered = candidate["ordered_component_points"]
                    self.assertEqual(len(ordered), place.component_count, key)
                    refs = [point[0] for point in ordered]
                    self.assertEqual(refs, sorted(set(refs)), key)
                    # The importer sorts official references before numbering. Allow rounding of
                    # five-decimal pinned points plus published DMS to hundredths of a second.
                    for i, (official, lat, lon) in enumerate(ordered, start=1):
                        ref = f'{candidate["unesco_ref"]}-{i:03d}'
                        pinned_lat, pinned_lon = coordinates[(candidate["unesco_ref"], ref)]
                        self.assertAlmostEqual(pinned_lat, lat, delta=0.0000064, msg=key)
                        self.assertAlmostEqual(pinned_lon, lon, delta=0.0000064, msg=key)
                        if official == candidate["official_component_ref"]:
                            self.assertEqual(ref, candidate["component_ref"], key)
                    self.assertIn(candidate["official_component_ref"], refs, key)
            default = gen.build_brief_row(place)
            self.assertEqual(candidate["representative_component"], default["representative_component"], key)
            self.assertIn(candidate["source"], default["references"].split("|"), key)
            self.assertTrue(active[key]["representative_component"].strip(), key)
            if "composition" in candidate:
                self.assertEqual(candidate["composition"], default["composition"], key)
                for label in ("24 dp:", "48 dp:", "PLATE:"):
                    self.assertIn(label, default["composition"], key)
            if "signature_feature" in candidate:
                self.assertEqual(candidate["signature_feature"], default["signature_feature"], key)
                self.assertIn(default["signature_feature"], default["candidate_features"].split("|"), key)
                self.assertIn(default["signature_feature"], default["composition"], key)
                if active[key]["brief_review_status"] == "DRAFT":
                    self.assertTrue(active[key]["primary_motif"].strip(), key)

    def test_bosra_pinned_component_correction_survives_sync(self):
        importer_path = gen.ROOT / "scripts/sync-unesco-from-whc.py"
        spec = importlib.util.spec_from_file_location("sync_unesco_bosra_test", importer_path)
        importer = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(importer)
        stale = [
            {"ref": "22bis-001", "name": "Area 1", "latitude": 32.51694, "longitude": 36.46806},
            {"ref": "22bis-002", "name": "Area 2", "latitude": 32.52043, "longitude": 36.49125},
        ]
        corrected = [
            ("22", "22-001", "32.51917", "36.48417"),
            ("22", "22-002", "32.52043", "36.49125"),
        ]
        self.assertEqual(corrected, importer.component_points({"components_list": stale}, "22", []))
        fresh = [dict(stale[0], latitude=32.51916666666666, longitude=36.48416666666667), stale[1]]
        self.assertEqual(corrected, importer.component_points({"components_list": fresh}, "22", []))
        fallback = [
            dict(unesco_ref="22", component_ref="22-001", latitude="32.51694", longitude="36.46806"),
            dict(unesco_ref="22", component_ref="22-002", latitude="32.52043", longitude="36.49125"),
        ]
        self.assertEqual(corrected, importer.component_points({}, "22", fallback))
        changed = [stale[0], dict(stale[1], longitude=36.492)]
        self.assertEqual("36.46806", importer.component_points({"components_list": changed}, "22", [])[0][3])
        self.assertEqual("36.46806", importer.component_points({"components_list": stale}, "23", [])[0][3])
        _, pinned = gen.read_tsv(gen.SETS_DIR / "unesco-components.tsv")
        self.assertEqual(corrected, [(r["unesco_ref"], r["component_ref"], r["latitude"], r["longitude"])
                                     for r in pinned if r["unesco_ref"] == "22"])
        candidate = gen.SERIAL_COMPONENT_CANDIDATES["unesco-22"]
        self.assertEqual("22-001", candidate["component_ref"])
        self.assertFalse(candidate.get("reconciliation_reason"))
        audit = gen.build_icon_audit(gen.ROOT)
        self.assertNotIn("unesco-22", {r["art_key"] for r in audit["component_reconciliation_queue"]})

    def test_icon_audit_component_queue_matches_live_serial_briefs(self):
        places, _, _ = gen.load_canonical_places(gen.ROOT)
        serial = {p.art_key for p in places if p.component_count > 1}
        audit = gen.build_icon_audit(gen.ROOT)
        expected = {r["art_key"] for r in audit["briefs"]
                    if r["art_key"] in serial and not r["representative_component"].strip()}
        queue = audit["component_research_queue"]
        self.assertEqual(sorted(expected), [r["art_key"] for r in queue])
        self.assertTrue(all(r["component_count"] > 1 for r in queue))
        self.assertNotIn("unesco-1194", expected)
        self.assertNotIn("unesco-1363", expected)
        pending = {key for key, candidate in gen.SERIAL_COMPONENT_CANDIDATES.items()
                   if key in serial and candidate.get("reconciliation_reason")}
        self.assertEqual(sorted(pending), [r["art_key"] for r in audit["component_reconciliation_queue"]])

    def test_serial_component_draft_guidance_is_consistent(self):
        for path in sorted(gen.BRIEFS_DIR.glob("unesco-*.tsv")):
            _, rows = gen.read_tsv(path)
            for row in rows:
                if row["brief_review_status"] != "DRAFT" or not row["representative_component"].strip():
                    continue
                key = row["art_key"]
                self.assertNotIn("Component selection pending:", row["notes"], key)
                self.assertNotIn("from the primary UNESCO component.", row["notes"], key)
                candidate = gen.SERIAL_COMPONENT_CANDIDATES.get(key, {})
                if not candidate.get("candidate_features"):
                    continue
                # The research ledger is an editorial default, not a second authority
                # that forces artists to duplicate improved live wording.
                self.assertIn(row["signature_feature"], row["candidate_features"].split("|"), key)
                story_prefix = row["subject"] + ": "
                if row["visual_story"].startswith(story_prefix):
                    self.assertTrue(all(feature in row["visual_story"]
                                        for feature in row["candidate_features"].split("|")), key)
                comparison = row["distinguishing_features"]
                if comparison.startswith("Candidate comparison: test ") and " against actual visual peers;" in comparison:
                    self.assertIn(row["signature_feature"], comparison, key)

    def test_icon_review_index_matches_audited_catalogue(self):
        path = gen.ROOT / "docs/explore-art/audit/ICON_REVIEW_INDEX.tsv"
        manifest = json.loads(gen.MANIFEST_PATH.read_text(encoding="utf-8"))
        _, rows = gen.read_tsv(path)
        keys = [row["art_key"] for row in rows]
        self.assertEqual(len(keys), len(set(keys)))
        for row in rows:
            self.assertIn(row["confidence"], {"HIGH", "MEDIUM", "LOW"})
            self.assertTrue(row["primary_motif"].strip(), row["art_key"])
            self.assertIn(row["decision"], {"CONCEPT_ACCEPTED", "BRIEF_REFINED", "REFINE_OR_CONFIRM", "RESEARCH_REQUIRED", "PENDING"})
        _, queue = gen.read_tsv(path.with_name("ICON_REVIEW_LOW_QUEUE.tsv"))
        self.assertEqual({row["art_key"] for row in rows if row["confidence"] == "LOW"},
                         {row["art_key"] for row in queue})
        # The audit is a snapshot; later catalogue growth must not break historical reports.
        if manifest["catalogueEditionSha256"] in path.read_text(encoding="utf-8").splitlines()[0]:
            places, _, _ = gen.load_canonical_places(gen.ROOT)
            _, owners = gen.assign_shards(places)
            self.assertEqual(owners, {row["art_key"]: row["shard"] for row in rows})

    def test_live_icon_audit_covers_current_briefs(self):
        audit = gen.build_icon_audit(gen.ROOT)
        manifest = json.loads(gen.MANIFEST_PATH.read_text(encoding="utf-8"))
        self.assertEqual(manifest["totalCanonicalPlaces"], audit["total"])
        self.assertEqual(manifest["catalogueEditionSha256"], audit["catalogue_edition_sha256"])
        keys = [row["art_key"] for row in audit["briefs"]]
        self.assertEqual(sorted(set(keys)), keys)
        pairs = audit["potential_pairs"]
        self.assertEqual(len(pairs), len({(p["left"], p["right"]) for p in pairs}))
        self.assertTrue(all(p["left"] < p["right"] for p in pairs))

    def test_icon_motif_pairs_are_candidate_signals_only(self):
        rows = [
            {"art_key": "a", "primary_motif": "Dense date palm groves"},
            {"art_key": "b", "primary_motif": "dense DATE-palm groves"},
            {"art_key": "c", "primary_motif": "tall date palm grove"},
            {"art_key": "d", "primary_motif": "rock-cut tomb"},
        ]
        pairs = gen.icon_motif_pairs(rows)
        self.assertEqual(pairs, gen.icon_motif_pairs(list(reversed(rows))))
        by_pair = {(p["left"], p["right"]): p["kind"] for p in pairs}
        self.assertEqual("EXACT_TEXT", by_pair[("a", "b")])
        self.assertEqual("TOKEN_OVERLAP", by_pair[("a", "c")])
        self.assertFalse(any("d" in pair for pair in by_pair))

    def test_icon_hierarchy_refinement_matches_live_briefs(self):
        audit_dir = gen.ROOT / "docs/explore-art/audit"
        reports = ("ICON_HIERARCHY_REFINEMENT.tsv", "ICON_HIERARCHY_MONUMENTS.tsv")
        places, _, _ = gen.load_canonical_places(gen.ROOT)
        _, owners = gen.assign_shards(places)
        seen = set()
        brief_cache = {}
        for report in reports:
            _, rows = gen.read_tsv(audit_dir / report)
            for row in rows:
                key = row["art_key"]
                self.assertNotIn(key, seen)
                seen.add(key)
                if key not in owners:
                    continue  # Retired keys remain in historical editorial reports.
                shard = owners[key]
                if shard not in brief_cache:
                    _, briefs = gen.read_tsv(gen.BRIEFS_DIR / gen.shard_filename(shard))
                    brief_cache[shard] = {brief["art_key"]: brief for brief in briefs}
                brief = brief_cache[shard][key]
                # Later refinements can supersede an earlier report, but must preserve
                # an active signature and explicit glyph composition.
                field = "must_show_features" if brief["brief_review_status"] == "READY" else "candidate_features"
                self.assertIn(brief["signature_feature"], brief[field].split("|"), key)
                self.assertTrue(brief["composition"].strip(), key)
                if brief["signature_feature"] == row["new_primary"] and brief["brief_review_status"] == "DRAFT":
                    self.assertIn("24 dp:", brief["composition"], key)
                    self.assertIn(row["new_primary"], brief["composition"], key)
                peers = [p for p in row["comparison_keys"].split("|") if p]
                self.assertNotIn(key, peers)
                self.assertEqual(len(peers), len(set(peers)))

    def test_defining_icon_clues_are_primary(self):
        required = {
            "sight-waitomo": ("glowworm",),
            "sight-skocjan-caves": ("footbridge", "canyon"),
            "sight-stonehenge": ("lintels",),
            "sight-statue-of-liberty": ("crown", "torch"),
            "sight-tiger-nest-monastery": ("cliff",),
            "sight-taj-mahal": ("dome", "minarets"),
            "sight-brandenburg-gate": ("quadriga",),
            "sight-mont-saint-michel": ("abbey spire",),
        }
        places, _, _ = gen.load_canonical_places(gen.ROOT)
        _, owners = gen.assign_shards(places)
        for key, clues in required.items():
            if key not in owners:
                continue
            _, briefs = gen.read_tsv(gen.BRIEFS_DIR / gen.shard_filename(owners[key]))
            brief = next(row for row in briefs if row["art_key"] == key)
            for clue in clues:
                self.assertIn(clue, brief["signature_feature"].casefold(), key)

    def test_owner_approved_refinements_preserve_the_signature_and_supporting_clues(self):
        # Reviewed compositions supersede the draft train and roof metaphors.
        cases = {
            "sight-postojna": ("06", "pale bulbous stalagmite", "narrow calcite stem"),
            "sight-marina-bay-sands": ("04", "three separate pale glazed towers", "long curved roof deck projecting left"),
            "sight-petronas-towers": ("03", "paired silver towers with stepped crowns", "mid-height skybridge with diagonal supports"),
        }
        for key, (number, signature, supporting) in cases.items():
            with self.subTest(key=key):
                shard = f"non-unesco/{number}"
                _, rows = gen.read_tsv(gen.BRIEFS_DIR / gen.shard_filename(shard))
                brief = next(row for row in rows if row["art_key"] == key)
                self.assertEqual("READY", brief["brief_review_status"])
                self.assertEqual(signature, brief["signature_feature"])
                self.assertEqual([signature, supporting], brief["must_show_features"].split("|")[:2])
                approval = gen.ROOT / "docs/explore-art/campaign" / number / "approval.json"
                svg = gen.ROOT / "catalogue-art/places" / shard / f"{key}.svg"
                self.assertEqual(json.loads(approval.read_text())["svgSha256"][key], hashlib.sha256(svg.read_bytes()).hexdigest())

    def test_validate_brief_row_rejects_incomplete_or_invalid_entries(self):
        valid = {
            "art_key": "sight-test",
            "subject": "Test Monument",
            "viewpoint": "frontal elevation",
            "must_show_features": "feature one|feature two",
            "accents": "ochre|slate",
            "references": "https://example.org/a (Source A, CC0)|https://example.org/b (Source B, CC BY-SA 4.0)",
            "notes": "Test note.",
        }
        self.assertEqual([], gen.validate_brief_row(valid, "non-unesco/01"))

        bad_features_short = dict(valid, must_show_features="only one")
        self.assertTrue(any("2-4 must_show_features" in e for e in gen.validate_brief_row(bad_features_short, "non-unesco/01")))

        bad_features_long = dict(valid, must_show_features="a|b|c|d|e")
        self.assertTrue(any("2-4 must_show_features" in e for e in gen.validate_brief_row(bad_features_long, "non-unesco/01")))

        bad_accent = dict(valid, accents="neon-pink")
        self.assertTrue(any("unknown accent token" in e for e in gen.validate_brief_row(bad_accent, "non-unesco/01")))

        bad_refs_count = dict(valid, references="https://example.org/a (Source A, CC0)")
        self.assertTrue(any(">=2 references" in e for e in gen.validate_brief_row(bad_refs_count, "non-unesco/01")))

        bad_refs_licence = dict(valid, references="https://example.org/a|https://example.org/b (Source B, CC0)")
        self.assertTrue(any("missing https URL or (source, licence)" in e for e in gen.validate_brief_row(bad_refs_licence, "non-unesco/01")))
        duplicate_refs = dict(valid, references="https://example.org/a (Source A, CC0)|https://example.org/a (Source B, CC0)")
        self.assertTrue(any("duplicate reference URL" in e for e in gen.validate_brief_row(duplicate_refs, "non-unesco/01")))
        fake_licence = dict(valid, references="https://example.org/a (Source A, not CC0)|https://example.org/b (Source B, CC0)")
        self.assertTrue(gen.validate_brief_row(fake_licence, "non-unesco/01"))

    def test_ready_signature_must_be_an_approved_feature(self):
        row = {
            "art_key": "sight-test", "subject": "Test monument", "viewpoint": "front",
            "must_show_features": "approved arch|approved roof", "candidate_features": "unverified tower",
            "brief_review_status": "READY", "signature_feature": "unverified tower",
            "accents": "ochre", "references": "https://example.org/a (Source A, CC0)|https://example.org/b (Source B, CC0)",
            "notes": "Test note", "composition": "one arch", "visual_story": "arch and roof",
            "avoid": "extra tower", "lookalikes": "other monument", "distinguishing_features": "arch shape",
            "cultural_sensitivity": "none identified", "reviewer": "reviewer",
        }
        self.assertTrue(any("signature must be an approved" in e for e in gen.validate_brief_row(row, "non-unesco/01")))
        row["signature_feature"] = "approved arch"
        self.assertEqual([], gen.validate_brief_row(row, "non-unesco/01"))

    def test_lod_guidance_is_complete_and_preserves_explicit_overrides(self):
        audit = gen.build_icon_audit(gen.ROOT)
        for row in audit["briefs"]:
            for key in ("glyph_guidance", "icon_guidance", "plate_guidance"):
                self.assertTrue(row[key].strip(), row["art_key"])
        fixture = {"brief_review_status": "DRAFT", "signature_feature": "arch",
                   "candidate_features": "arch|roof", "composition": "24 dp: explicit arch. 48 dp: explicit roof."}
        result = gen.effective_lod_guidance(fixture)
        self.assertEqual("explicit arch.", result["glyph_guidance"])
        self.assertEqual("explicit roof.", result["icon_guidance"])
        self.assertIn("documented", result["plate_guidance"])
        fixture["composition"] = "Unlabelled site-specific view"
        result = gen.effective_lod_guidance(fixture)
        self.assertIn("arch", result["glyph_guidance"])
        self.assertIn("roof", result["icon_guidance"])

    def test_draft_validation_rejects_missing_or_inactive_concepts(self):
        # Synthetic DRAFT, independent of production art being promoted to READY.
        # Keep a valid positive control and require the specific DRAFT diagnostics.
        valid = dict(art_key="fixture-draft", subject="Fixture subject", viewpoint="Fixture viewpoint",
                     brief_review_status="DRAFT", must_show_features="",
                     candidate_features="ridge|pan", signature_feature="ridge",
                     composition="Frame the ridge and pan.", accents="ochre",
                     references="https://example.org/a (Source A, CC0)|https://example.org/b (Source B, CC0)",
                     notes="Synthetic fixture only.")
        self.assertEqual([], gen.validate_brief_row(valid, "non-unesco/01"))
        cases = (({"candidate_features": ""}, "DRAFT needs 2-4 distinct candidate_features"),
                 ({"candidate_features": "same|SAME"}, "DRAFT needs 2-4 distinct candidate_features"),
                 ({"signature_feature": "unrelated"}, "DRAFT signature must be an active candidate feature"),
                 ({"composition": " "}, "DRAFT needs composition guidance"))
        for changes, diagnostic in cases:
            with self.subTest(changes=changes):
                self.assertIn(f"non-unesco/01/fixture-draft: {diagnostic}",
                              gen.validate_brief_row(dict(valid, **changes), "non-unesco/01"))

    def test_component_geometry_invalidates_only_affected_place(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            shutil.copytree(gen.ROOT / "backend/src/main/resources/catalogue", root / "backend/src/main/resources/catalogue")
            shutil.copytree(gen.ART_DIR, root / "catalogue-art")
            original, _, _ = gen.load_canonical_places(root)
            original_hash = gen.compute_edition_hash(root)
            path = root / "backend/src/main/resources/catalogue/sets/unesco-components.tsv"
            content = path.read_text(encoding="utf-8")
            self.assertIn("22\t22-001\t32.51917\t36.48417", content)
            path.write_text(content.replace("22\t22-001\t32.51917\t36.48417",
                                            "22\t22-001\t32.51918\t36.48417"), encoding="utf-8")
            changed, _, _ = gen.load_canonical_places(root)
            self.assertNotEqual(original_hash, gen.compute_edition_hash(root))
            self.assertEqual(["unesco-22"], [a.art_key for a, b in zip(original, changed) if a != b])
            self.assertTrue(any("manifest.json is out of date" in e for e in gen.check_artifacts(root)))

    def test_serial_review_requires_component_identity_or_explicit_symbolic_scope(self):
        places, _, _ = gen.load_canonical_places(gen.ROOT)
        place = next(p for p in places if p.art_key == "unesco-22")
        row = dict(gen.build_brief_row(place), must_show_features="arch|wall", reviewer="reviewer",
                   references="https://example.org/a (Source A, CC0)|https://example.org/b (Source B, CC0)")
        evidence = gen.review_template(place, row)
        evidence.update(author="artist", reviewedOn="2026-12-12")
        for source in evidence["sources"]:
            source.update(title="fixture", author="source author", attribution="credit", features=["arch", "wall"],
                          representativeComponent=row["representative_component"])
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            proof = gen.review_path(root, "unesco-cultural/04", place.art_key)
            proof.parent.mkdir(parents=True)
            def errors():
                proof.write_text(json.dumps(evidence), encoding="utf-8")
                return gen.validate_review(root, "unesco-cultural/04", place, row)
            self.assertTrue(errors())  # A matching name alone is insufficient.
            evidence["componentSelection"] = {"scope": "COMPONENT", "componentRef": "23-001", "rationale": "fixture"}
            for source in evidence["sources"]:
                source.update(componentScope="COMPONENT", componentRef="23-001")
            self.assertTrue(any("pinned component" in e for e in errors()))
            evidence["componentSelection"]["componentRef"] = "22-001"
            self.assertTrue(any("structured source evidence" in e for e in errors()))
            for source in evidence["sources"]:
                source["componentRef"] = "22-001"
            self.assertEqual([], errors())
            evidence["componentSelection"] = {"scope": "PROPERTY_SYMBOLIC", "componentRef": "", "rationale": "fixture symbolic motif"}
            for source in evidence["sources"]:
                source.update(componentScope="PROPERTY_SYMBOLIC", componentRef="")
            self.assertEqual([], errors())
            evidence["componentSelection"]["componentRef"] = "22-001"
            self.assertTrue(errors())

    def test_base_ownership_transition_rejects_moves_reordering_and_pack_changes(self):
        old = [{"art_key": "a", "shard": "one"}, {"art_key": "b", "shard": "one"},
               {"art_key": "c", "shard": "two"}]
        manifest = {"shards": [{"shard": "one", "ticket": "TV-1", "registryFile": "a.tsv",
                                 "briefsFile": "b.tsv", "packChunk": "one.bin"}]}
        self.assertEqual([], gen.validate_ownership_transition(old, old + [{"art_key": "d", "shard": "one"}], manifest, manifest))
        self.assertTrue(gen.validate_ownership_transition(old, [old[1], old[0], old[2]], manifest, manifest))
        self.assertTrue(gen.validate_ownership_transition(old, old[1:], manifest, manifest))
        self.assertTrue(gen.validate_ownership_transition(old, [dict(old[0], shard="two"), *old[1:]], manifest, manifest))
        changed = {"shards": [dict(manifest["shards"][0], packChunk="different.bin")]}
        self.assertTrue(gen.validate_ownership_transition(old, old, manifest, changed))

    def test_lifecycle_preserved_and_drift_detected_in_isolated_copy(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = pathlib.Path(tmp)
            shutil.copytree(gen.ROOT / "backend/src/main/resources/catalogue", tmp_root / "backend/src/main/resources/catalogue")
            shutil.copytree(gen.ROOT / "catalogue-art", tmp_root / "catalogue-art")

            # Mutate one row to DRAWN with valid sha256 and ensure regeneration preserves lifecycle.
            reg_file = tmp_root / "catalogue-art/registry/non-unesco-01.tsv"
            lines = reg_file.read_text(encoding="utf-8").splitlines()
            header_idx = next(i for i, l in enumerate(lines) if l.startswith("art_key\t"))
            cols = lines[header_idx + 1].split("\t")
            key = cols[0]
            svg = tmp_root / "catalogue-art/places/non-unesco/01" / f"{key}.svg"
            svg.parent.mkdir(parents=True, exist_ok=True)
            svg.write_text('<svg xmlns="http://www.w3.org/2000/svg"/>', encoding="utf-8")
            sample_hash = hashlib.sha256(svg.read_bytes()).hexdigest()
            cols[4] = "DRAWN"
            cols[5] = sample_hash
            lines[header_idx + 1] = "\t".join(cols)
            reg_file.write_text("\n".join(lines) + "\n", encoding="utf-8")

            brief_file = tmp_root / "catalogue-art/briefs/non-unesco-01.tsv"
            header, rows = gen.read_tsv(brief_file)
            rows[0].update({
                "brief_review_status": "READY", "must_show_features": "test ridge|test pan",
                "signature_feature": "test ridge", "composition": "test composition",
                "visual_story": "test story", "avoid": "test avoid", "lookalikes": "test lookalike",
                "distinguishing_features": "test distinction", "cultural_sensitivity": "test note",
                "reviewer": "test reviewer", "references": "https://example.org/a (Source A, CC0)|https://example.org/b (Source B, CC0)",
            })
            comments = brief_file.read_text(encoding="utf-8").splitlines()[:2]
            brief_file.write_text(gen.render_tsv(header, rows, comments), encoding="utf-8")
            places, _, _ = gen.load_canonical_places(tmp_root)
            place = next(p for p in places if p.art_key == key)
            evidence = gen.review_template(place, rows[0])
            evidence.update(author="artist", reviewedOn="2026-12-12")
            for source in evidence["sources"]:
                source.update(title="fixture", author="fixture author", attribution="fixture credit",
                              features=["test ridge", "test pan"])
            proof = gen.review_path(tmp_root, "non-unesco/01", key)
            proof.parent.mkdir(parents=True, exist_ok=True)
            proof.unlink(missing_ok=True)
            self.assertTrue(any("review evidence JSON" in e for e in gen.check_artifacts(tmp_root)))
            proof.write_text(json.dumps(evidence), encoding="utf-8")
            self.assertEqual([], gen.check_artifacts(tmp_root))
            # REVIEWED is distinct from DRAWN and must bind to actual review inputs.
            # The shipped row may already have a review. Clear only its isolated
            # copy so the test still exercises a genuinely missing binding.
            art_review = tmp_root / "catalogue-art/artwork-reviews/non-unesco/01" / f"{key}.json"
            art_review.unlink(missing_ok=True)
            cols[4] = "REVIEWED"
            lines[header_idx + 1] = "\t".join(cols)
            reg_file.write_text("\n".join(lines) + "\n", encoding="utf-8")
            self.assertTrue(any(f"{key}: REVIEWED requires artwork review binding" in e
                                for e in gen.check_artifacts(tmp_root)))
            # Keep the copied catalogue's real direction: changing it would
            # invalidate every existing REVIEWED artwork, not just this fixture.
            style = tmp_root / "catalogue-art/STYLE.md"
            original_direction = style.read_bytes()
            art_review.parent.mkdir(parents=True, exist_ok=True)
            binding = {"schemaVersion": 1, "artKey": key, "svgSha256": sample_hash,
                       "placeSha256": gen.fingerprint(gen.asdict(place)),
                       "briefSha256": gen.fingerprint(rows[0]), "rendererVersion": "fixture-renderer",
                       "directionSha256": hashlib.sha256(style.read_bytes()).hexdigest(),
                       "factualReviewSha256": hashlib.sha256(proof.read_bytes()).hexdigest()}
            art_review.write_text(json.dumps(binding), encoding="utf-8")
            self.assertEqual([], gen.check_artifacts(tmp_root))
            # Deliberately change the shared direction, require rejection, then
            # restore the original bytes so unrelated production bindings stay valid.
            try:
                style.write_bytes(original_direction + b"\nfixture changed direction\n")
                self.assertIn(f"{key}: artwork review directionSha256 mismatch", gen.check_artifacts(tmp_root))
            finally:
                style.write_bytes(original_direction)
            self.assertEqual([], gen.check_artifacts(tmp_root))
            binding["svgSha256"] = "0" * 64
            art_review.write_text(json.dumps(binding), encoding="utf-8")
            self.assertTrue(any("artwork review svgSha256 mismatch" in e for e in gen.check_artifacts(tmp_root)))
            cols[4] = "DRAWN"
            lines[header_idx + 1] = "\t".join(cols)
            reg_file.write_text("\n".join(lines) + "\n", encoding="utf-8")
            from dataclasses import replace
            stale_place = replace(place, name_en="changed name")
            self.assertTrue(any("placeSha256 mismatch" in e for e in gen.validate_review(tmp_root, "non-unesco/01", stale_place, rows[0])))
            evidence["author"] = evidence["reviewer"]
            proof.write_text(json.dumps(evidence), encoding="utf-8")
            self.assertTrue(any("distinct declared identities" in e for e in gen.check_artifacts(tmp_root)))
            evidence["author"] = "artist"
            proof.write_text(json.dumps(evidence), encoding="utf-8")
            svg.write_text("<svg/>", encoding="utf-8")
            self.assertTrue(any("source_hash does not match" in e for e in gen.check_artifacts(tmp_root)))
            svg.unlink()
            self.assertTrue(any("existing SVG" in e for e in gen.check_artifacts(tmp_root)))
            svg.write_text('<svg xmlns="http://www.w3.org/2000/svg"/>', encoding="utf-8")
            featured = tmp_root / "catalogue-art/featured-edition.json"
            featured_bytes = featured.read_bytes()
            gen.write_artifacts(tmp_root, overwrite_briefs=False)
            self.assertIn(sample_hash, reg_file.read_text(encoding="utf-8"))
            self.assertEqual(featured_bytes, featured.read_bytes())

            # Regeneration must validate pinned featured policy from the real
            # staged bytes, never synthesize or rewrite missing or invalid policy.
            generated_before = reg_file.read_bytes()
            try:
                featured.unlink()
                with self.assertRaisesRegex(ValueError, "Staged registry invalid: Missing catalogue-art/featured-edition.json"):
                    gen.write_artifacts(tmp_root)
                self.assertFalse(featured.exists())
                self.assertEqual(generated_before, reg_file.read_bytes())
                for invalid in ([], {"schemaVersion": True}, dict(json.loads(featured_bytes), denominator=24.0)):
                    invalid_bytes = json.dumps(invalid).encode("utf-8")
                    featured.write_bytes(invalid_bytes)
                    with self.assertRaisesRegex(ValueError, "Staged registry invalid: catalogue-art/featured-edition.json must list the exact fixed golden 24"):
                        gen.write_artifacts(tmp_root)
                    self.assertEqual(invalid_bytes, featured.read_bytes())
                    self.assertEqual(generated_before, reg_file.read_bytes())
            finally:
                featured.write_bytes(featured_bytes)
            self.assertEqual([], gen.check_artifacts(tmp_root))

            brief_file = tmp_root / "catalogue-art/briefs/non-unesco-01.tsv"
            original = brief_file.read_text(encoding="utf-8")
            original_header, original_rows = gen.read_tsv(brief_file)
            original_rows[0]["viewpoint"] = "artist-refined viewpoint"
            edited = gen.render_tsv(original_header, original_rows, original.splitlines()[:2])
            self.assertNotEqual(original, edited)
            brief_file.write_text(edited, encoding="utf-8")
            self.assertTrue(any("briefSha256 mismatch" in e for e in gen.check_artifacts(tmp_root)))
            with self.assertRaisesRegex(ValueError, "Staged registry invalid"):
                gen.write_artifacts(tmp_root)
            evidence["briefSha256"] = gen.fingerprint(original_rows[0])
            proof.write_text(json.dumps(evidence), encoding="utf-8")
            gen.write_artifacts(tmp_root)
            self.assertEqual(edited, brief_file.read_text(encoding="utf-8"))
            self.assertEqual([], gen.check_artifacts(tmp_root))
            with self.assertRaisesRegex(ValueError, "overwrite edited briefs"):
                gen.write_artifacts(tmp_root, overwrite_briefs=True)

            # Introduce an invalid status with missing hash -> must fail check.
            cols[5] = ""
            lines[header_idx + 1] = "\t".join(cols)
            reg_file.write_text("\n".join(lines) + "\n", encoding="utf-8")
            errs = gen.check_artifacts(tmp_root)
            self.assertTrue(any("64-char sha256" in e for e in errs))

            # Failed regeneration leaves the current outputs intact.
            before = (tmp_root / "catalogue-art/manifest.json").read_bytes()
            with self.assertRaisesRegex(ValueError, "Staged registry invalid"):
                gen.write_artifacts(tmp_root)
            self.assertEqual(before, (tmp_root / "catalogue-art/manifest.json").read_bytes())

            # Introduce a missing row in briefs -> bijection mismatch must fail check.
            brief_file = tmp_root / "catalogue-art/briefs/non-unesco-01.tsv"
            blines = brief_file.read_text(encoding="utf-8").splitlines()
            brief_file.write_text("\n".join(blines[:-1]) + "\n", encoding="utf-8")
            errs = gen.check_artifacts(tmp_root)
            self.assertTrue(any("Bijection/order mismatch" in e for e in errs))


if __name__ == "__main__":
    unittest.main()
