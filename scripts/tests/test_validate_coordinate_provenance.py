import importlib.util
import json
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "validate-coordinate-provenance.py"
SPEC = importlib.util.spec_from_file_location("coordinate_provenance_validator", SCRIPT)
VALIDATOR = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
SPEC.loader.exec_module(VALIDATOR)


class CoordinateProvenanceValidatorTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        sets_dir = self.root / "backend/src/main/resources/catalogue/sets"
        sets_dir.mkdir(parents=True)
        (sets_dir / "sample.tsv").write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "sample-place\t1\tLANDMARK\tPOL\t50.054\t19.9354\t\t\n",
            encoding="utf-8",
        )
        (sets_dir / "manifest.json").write_text(
            json.dumps({"schemaVersion": 1, "sets": [{
                "code": "SAMPLE", "file": "sets/sample.tsv"
            }]}),
            encoding="utf-8",
        )
        self.record = {
            "coordinates": {"latitude": "50.054", "longitude": "19.9354"},
            "elevationMeters": None,
            "elevationSemantics": None,
            "sets": ["sample.tsv"],
            "pointDecision": {
                "status": "EDITORIAL_SELECTION",
                "role": "FEATURE_POINT",
                "label": "Primary feature point",
                "rationale": "The fixture uses a category-based point role.",
                "decidedAt": "2026-12-10",
            },
            "verification": {
                "status": "UNVERIFIED",
                "pointRole": "UNREVIEWED",
                "source": None,
                "verifiedAt": None,
                "reviewedBy": None,
                "matchedAt": None,
                "matchedBy": None,
                "reviewNote": "No retained source metadata.",
            },
        }
        self.write_sidecar()

    def tearDown(self):
        self.temp.cleanup()

    def write_sidecar(self):
        path = self.root / "scripts/data/coordinate-provenance.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps({
            "schemaVersion": 1,
            "targetCrs": "EPSG:4326",
            "records": {"sample-place": self.record},
        }), encoding="utf-8")

    def verified_record(self):
        return {
            "status": "VERIFIED",
            "pointRole": "FEATURE_POINT",
            "source": {
                "system": "UNIT_TEST",
                "featureId": "feature-1",
                "url": "https://example.test/feature-1",
                "crs": "EPSG:4326",
                "retrievedAt": "2026-12-09",
                "derivation": "DIRECT_SOURCE_POINT",
                "coordinates": {"latitude": "50.054", "longitude": "19.9354"},
                "matchToleranceMeters": 10,
                "license": {
                    "name": "CC0-1.0 test fixture",
                    "url": "https://creativecommons.org/publicdomain/zero/1.0/",
                    "attribution": "Test fixture source.",
                    "shareAlike": False,
                },
            },
            "verifiedAt": "2026-12-09",
            "reviewedBy": "fixture",
            "reviewNote": "Fixture record for validator tests.",
        }

    def source_matched_record(self):
        record = self.verified_record()
        record["status"] = "SOURCE_MATCHED"
        record.pop("verifiedAt")
        record.pop("reviewedBy")
        record["matchedAt"] = "2026-12-09"
        record["matchedBy"] = "automated-test"
        return record

    def point_on_surface_record(self):
        record = self.verified_record()
        source = record["source"]
        source["derivation"] = "POINT_ON_SURFACE"
        source.pop("coordinates")
        source.pop("matchToleranceMeters")
        return record

    def candidate_source(self):
        return {
            "system": "USGS_GNIS",
            "featureId": "252230",
            "url": "https://edits.nationalmap.gov/apps/gaz-domestic/public/summary/252230",
            "crs": "EPSG:4269",
            "retrievedAt": "2026-12-09",
            "coordinates": {"latitude": "50.0541", "longitude": "19.9354"},
            "distanceMetersFromCatalogue": 11.1,
            "elevationMeters": -59.1,
            "candidateStatus": "SEMANTIC_REVIEW_REQUIRED",
            "pointRole": "NOT_PUBLISHED",
            "coordinateTransform": "EPSG:1188, NAD83 to WGS 84 (1).",
            "license": {
                "name": "Public domain test source",
                "url": "https://example.test/license",
                "attribution": "Test source.",
                "shareAlike": False,
            },
            "note": "The candidate feature's exact point semantics need review.",
        }

    def test_accepts_complete_unverified_record_in_report_mode(self):
        errors, verified, source_matched, unverified = VALIDATOR.validate(self.root)
        self.assertEqual([], errors)
        self.assertEqual(0, verified)
        self.assertEqual(0, source_matched)
        self.assertEqual(1, unverified)

    def test_strict_release_gate_rejects_unverified_record(self):
        errors, _, source_matched, unverified = VALIDATOR.validate(self.root, require_verified=True)
        self.assertEqual(0, source_matched)
        self.assertEqual(1, unverified)
        self.assertTrue(any("Release gate" in error for error in errors))

    def test_detects_elevation_snapshot_drift(self):
        path = self.root / "backend/src/main/resources/catalogue/sets/sample.tsv"
        path.write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "sample-place\t1\tLANDMARK\tPOL\t50.054\t19.9354\t100\t\n",
            encoding="utf-8",
        )
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("elevation_m snapshot is stale" in error for error in errors))

    def test_non_null_elevation_requires_semantic_classification(self):
        path = self.root / "backend/src/main/resources/catalogue/sets/sample.tsv"
        path.write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "sample-place\t1\tLANDMARK\tPOL\t50.054\t19.9354\t-86\t\n",
            encoding="utf-8",
        )
        self.record["elevationMeters"] = "-86"
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("requires a valid elevationSemantics value" in error for error in errors))

    def test_accepts_feature_minimum_candidate_elevation_semantics(self):
        path = self.root / "backend/src/main/resources/catalogue/sets/sample.tsv"
        path.write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "sample-place\t1\tLANDMARK\tPOL\t50.054\t19.9354\t-86\t\n",
            encoding="utf-8",
        )
        self.record["elevationMeters"] = "-86"
        self.record["elevationSemantics"] = "FEATURE_MINIMUM_CANDIDATE"
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertEqual([], errors)

    def test_detects_coordinate_snapshot_drift(self):
        self.record["coordinates"]["latitude"] = "50.055"
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("coordinate snapshot is stale" in error for error in errors))

    def test_accepts_complete_verified_source_record(self):
        self.record["verification"] = self.verified_record()
        self.write_sidecar()
        errors, verified, source_matched, unverified = VALIDATOR.validate(self.root, require_verified=True)
        self.assertEqual([], errors)
        self.assertEqual(1, verified)
        self.assertEqual(0, source_matched)
        self.assertEqual(0, unverified)

    def test_point_on_surface_requires_source_geometry_evidence(self):
        self.record["verification"] = self.point_on_surface_record()
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("POINT_ON_SURFACE requires source.geometry evidence" in error for error in errors))

    def test_accepts_point_on_surface_with_hashed_polygon_and_method(self):
        record = self.point_on_surface_record()
        record["source"]["geometry"] = {
            "url": "https://example.test/feature-1/geometry.geojson",
            "type": "MultiPolygon",
            "sha256": "a" * 64,
            "method": "POSTGIS_ST_POINTONSURFACE",
        }
        self.record["verification"] = record
        self.write_sidecar()
        errors, verified, source_matched, unverified = VALIDATOR.validate(self.root, require_verified=True)
        self.assertEqual([], errors)
        self.assertEqual(1, verified)
        self.assertEqual(0, source_matched)
        self.assertEqual(0, unverified)

    def test_point_on_surface_rejects_bad_geometry_evidence(self):
        record = self.point_on_surface_record()
        record["source"]["geometry"] = {
            "url": "http://example.test/geometry.geojson",
            "type": ["Point"],
            "sha256": "not-a-hash",
            "method": "CENTROID",
        }
        self.record["verification"] = record
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("url must be an absolute HTTPS URL" in error for error in errors))
        self.assertTrue(any("type must be Polygon or MultiPolygon" in error for error in errors))
        self.assertTrue(any("must be a 64-character SHA-256 digest" in error for error in errors))
        self.assertTrue(any("method must be POSTGIS_ST_POINTONSURFACE" in error for error in errors))

    def test_point_on_surface_rejects_coordinate_tolerance_fallback(self):
        record = self.point_on_surface_record()
        record["source"]["coordinates"] = {"latitude": "50.054", "longitude": "19.9354"}
        record["source"]["matchToleranceMeters"] = 10
        record["source"]["geometry"] = {
            "url": "https://example.test/geometry.geojson",
            "type": "Polygon",
            "sha256": "b" * 64,
            "method": "POSTGIS_ST_POINTONSURFACE",
        }
        self.record["verification"] = record
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("must reference source.geometry, not a source point/tolerance" in error for error in errors))

    def test_accepts_source_matched_record_without_claiming_final_approval(self):
        self.record["verification"] = self.source_matched_record()
        self.write_sidecar()
        errors, verified, source_matched, unverified = VALIDATOR.validate(self.root)
        self.assertEqual([], errors)
        self.assertEqual(0, verified)
        self.assertEqual(1, source_matched)
        self.assertEqual(0, unverified)

    def test_accepts_unverified_record_with_well_formed_candidate_source(self):
        self.record["candidateSources"] = [self.candidate_source()]
        self.write_sidecar()
        errors, verified, source_matched, unverified = VALIDATOR.validate(self.root)
        self.assertEqual([], errors)
        self.assertEqual(0, verified)
        self.assertEqual(0, source_matched)
        self.assertEqual(1, unverified)

    def test_rejects_non_string_source_derivation_without_crashing(self):
        self.record["verification"] = self.verified_record()
        self.record["verification"]["source"]["derivation"] = ["DIRECT_SOURCE_POINT"]
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("unsupported source.derivation" in error for error in errors))

    def test_rejects_non_string_verification_status_and_point_role(self):
        self.record["verification"]["status"] = []
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("verification.status must be a string" in error for error in errors))

        self.record["verification"]["status"] = "UNVERIFIED"
        self.record["verification"]["pointRole"] = []
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("invalid pointRole" in error for error in errors))

    def test_candidate_source_rejects_non_finite_elevation(self):
        self.record["candidateSources"] = [self.candidate_source()]
        self.record["candidateSources"][0]["elevationMeters"] = float("nan")
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("elevationMeters must be a finite number" in error for error in errors))

    def test_candidate_source_rejects_unknown_point_role(self):
        self.record["candidateSources"] = [self.candidate_source()]
        self.record["candidateSources"][0]["pointRole"] = "WEATHR_STATION"
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("unsupported pointRole" in error for error in errors))

    def test_candidate_source_requires_licence_metadata(self):
        self.record["candidateSources"] = [self.candidate_source()]
        del self.record["candidateSources"][0]["license"]
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("candidate source must document its data licence" in error for error in errors))

    def test_candidate_source_with_different_crs_requires_transform(self):
        self.record["candidateSources"] = [self.candidate_source()]
        del self.record["candidateSources"][0]["coordinateTransform"]
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("candidate source CRS differs from target CRS" in error for error in errors))

    def test_detects_candidate_source_distance_snapshot_drift(self):
        self.record["candidateSources"] = [self.candidate_source()]
        self.record["candidateSources"][0]["distanceMetersFromCatalogue"] = 200
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("records 200.0m separation but measured separation is" in error for error in errors))

    def test_strict_release_gate_rejects_source_matched_record(self):
        self.record["verification"] = self.source_matched_record()
        self.write_sidecar()
        errors, _, source_matched, _ = VALIDATOR.validate(self.root, require_verified=True)
        self.assertEqual(1, source_matched)
        self.assertTrue(any("SOURCE_MATCHED but not fully reviewed" in error for error in errors))

    def test_detects_source_point_outside_declared_match_tolerance(self):
        self.record["verification"] = self.verified_record()
        self.record["verification"]["source"]["coordinates"]["latitude"] = "50.055"
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("beyond the 10.0m match tolerance" in error for error in errors))

    def test_verified_record_requires_licence_metadata(self):
        self.record["verification"] = self.verified_record()
        del self.record["verification"]["source"]["license"]
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("must document its data licence" in error for error in errors))

    def test_non_target_source_crs_requires_explicit_transform(self):
        self.record["verification"] = self.verified_record()
        self.record["verification"]["source"]["crs"] = "EPSG:3857"
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("no coordinateTransform is recorded" in error for error in errors))

    def test_requires_an_explicit_point_decision_for_every_attraction(self):
        del self.record["pointDecision"]
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("missing explicit pointDecision" in error for error in errors))

    def test_accepts_explicit_editorial_point_decision(self):
        self.record["pointDecision"] = {
            "status": "EDITORIAL_SELECTION",
            "role": "ACCESS_POINT",
            "label": "Visitor access",
            "rationale": "The map pin identifies the public visitor access point.",
            "decidedAt": "2026-12-10",
        }
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertEqual([], errors)

    def test_rejects_unreviewed_or_malformed_point_decision(self):
        self.record["pointDecision"] = {
            "status": "EDITORIAL_SELECTION",
            "role": "UNREVIEWED",
            "label": "Visitor access",
            "rationale": "The map pin identifies the public visitor access point.",
            "decidedAt": "2026-12-10",
        }
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("pointDecision.role must be a reviewed point role" in error for error in errors))

    def test_accepts_separate_elevation_source(self):
        path = self.root / "backend/src/main/resources/catalogue/sets/sample.tsv"
        path.write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "sample-place\t1\tLANDMARK\tPOL\t50.054\t19.9354\t100\t\n",
            encoding="utf-8",
        )
        self.record["elevationMeters"] = "100"
        self.record["elevationSemantics"] = "FEATURE_MAXIMUM"
        self.record["elevationSource"] = {
            "status": "SOURCE_MATCHED",
            "system": "UNIT_TEST",
            "featureId": "fixture-100m",
            "url": "https://example.test/feature",
            "retrievedAt": "2026-12-10",
            "valueMeters": 100,
            "semantics": "FEATURE_MAXIMUM",
            "attribution": "Test fixture source.",
            "rightsStatus": "NOT_ASSESSED",
            "note": "The fixture documents the feature maximum.",
        }
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertEqual([], errors)

    def test_elevation_source_must_match_value_and_semantics(self):
        path = self.root / "backend/src/main/resources/catalogue/sets/sample.tsv"
        path.write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "sample-place\t1\tLANDMARK\tPOL\t50.054\t19.9354\t100\t\n",
            encoding="utf-8",
        )
        self.record["elevationMeters"] = "100"
        self.record["elevationSemantics"] = "FEATURE_MAXIMUM"
        self.record["elevationSource"] = {
            "status": "SOURCE_MATCHED",
            "system": "UNIT_TEST",
            "featureId": "fixture-100m",
            "url": "https://example.test/feature",
            "retrievedAt": "2026-12-10",
            "valueMeters": 101,
            "semantics": "POINT_ELEVATION",
            "attribution": "Test fixture source.",
            "rightsStatus": "NOT_ASSESSED",
            "note": "Invalid fixture.",
        }
        self.write_sidecar()
        errors, _, _, _ = VALIDATOR.validate(self.root)
        self.assertTrue(any("valueMeters must match the catalogue elevation" in error for error in errors))
        self.assertTrue(any("must match elevationSemantics" in error for error in errors))


class ExistingCandidateHistoryTest(unittest.TestCase):
    def test_existing_candidates_survive_new_coordinate_audits(self):
        ledger = json.loads((SCRIPT.parent / "data/coordinate-provenance.json").read_text(encoding="utf-8"))
        expected = {
            "arches": {("US_CENSUS_TIGERWEB", "BAS27_OID_110481139348")},
            "death-valley": {("NOAA_GHCND", "USC00042319"), ("NPS_PLANYOURVISIT", "NPS_EVENT_3F4F957C-0CF3-EDA5-4DF512A6E1726764")},
            "denali-national-park": {("US_CENSUS_TIGERWEB", "BAS27_OID_1103617746547")},
            "everglades": {("US_CENSUS_TIGERWEB", "BAS27_OID_1104762276822")},
        }
        for slug, required in expected.items():
            with self.subTest(slug=slug):
                actual = {(c["system"], c["featureId"]) for c in ledger["records"][slug]["candidateSources"]}
                self.assertTrue(required <= actual)


if __name__ == "__main__":
    unittest.main()
