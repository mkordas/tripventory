import importlib.util
import json
import pathlib
import sys
import tempfile
import unittest

SCRIPT_PATH = pathlib.Path(__file__).resolve().parents[1] / "benchmark-stt.py"
SPEC = importlib.util.spec_from_file_location("benchmark_stt", SCRIPT_PATH)
bench = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
sys.modules[SPEC.name] = bench
SPEC.loader.exec_module(bench)


class BenchmarkSttTest(unittest.TestCase):
    def test_word_error_rate_and_polish_normalization(self) -> None:
        ref = "W 1994 roku pojechałem do Sieny, Asyżu i Florencji."
        self.assertEqual(0.0, bench.word_error_rate(ref, "w 1994 roku pojechałem do Sieny Asyżu i Florencji"))
        self.assertGreater(bench.word_error_rate(ref, "W 1995 roku pojechałem do Sieny."), 0.2)

    def test_entity_recall_and_year_accuracy(self) -> None:
        hyp = "In 1994 we visited Siena and Assisi, then in 2002 cycled past Mariacel."
        self.assertEqual(0.75, bench.entity_recall(["Siena", "Assisi", "Mariacel", "Venice"], hyp))
        self.assertEqual(0.6667, bench.year_accuracy("1994 and 2002 and 2003", hyp))

    def test_pending_when_manifest_or_keys_missing(self) -> None:
        report, code = bench.run_benchmark(None, ["gemini:gemini-2.5-flash"])
        self.assertEqual("PENDING", report["status"])
        self.assertEqual(2, code)

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = pathlib.Path(tmp)
            audio = tmp_path / "sample.webm"
            audio.write_bytes(b"RIFFfake")
            manifest = tmp_path / "manifest.json"
            manifest.write_text(json.dumps({
                "fixtures": [{
                    "id": "pl-synth-1",
                    "audio": "sample.webm",
                    "mimeType": "audio/webm",
                    "durationSeconds": 60,
                    "language": "pl",
                    "reference": "W 1994 roku pojechałem do Sieny.",
                    "expectedEntities": ["Sieny"],
                }]
            }), encoding="utf-8")
            report, code = bench.run_benchmark(manifest, ["gemini:gemini-2.5-flash", "openai:gpt-4o-transcribe"], env={})
            self.assertEqual("PENDING", report["status"])
            self.assertEqual(2, code)
            self.assertTrue(all(r["status"] == "PENDING" for r in report["results"]))

    def test_measured_scoring_with_stub_transcriber(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = pathlib.Path(tmp)
            audio = tmp_path / "sample.webm"
            audio.write_bytes(b"fake")
            manifest = tmp_path / "manifest.json"
            manifest.write_text(json.dumps({
                "fixtures": [{
                    "id": "en-synth-1",
                    "audio": "sample.webm",
                    "mimeType": "audio/webm",
                    "durationSeconds": 120,
                    "language": "en",
                    "reference": "In 1994 we visited Siena and Assisi before returning to Poland.",
                    "expectedEntities": ["Siena", "Assisi", "Poland"],
                    "boundaryPhrase": "before returning",
                }]
            }), encoding="utf-8")
            report, code = bench.run_benchmark(
                manifest,
                ["openai:gpt-4o-transcribe"],
                transcriber=lambda p, m, f: "In 1994 we visited Siena and Assisi before returning to Poland.",
            )
            self.assertEqual("MEASURED", report["status"])
            self.assertEqual(0, code)
            res = report["results"][0]
            self.assertEqual(0.0, res["meanWer"])
            self.assertEqual(1.0, res["meanEntityRecall"])
            self.assertEqual(1.0, res["meanYearAccuracy"])
            self.assertEqual(1.0, res["boundaryRetention"])
            self.assertAlmostEqual(0.006, res["estimatedCostPerMinuteUsd"], places=5)


    def test_entity_recall_rejects_partial_word_matches(self) -> None:
        hyp = "We enjoyed the panorama from the terrace in Milan."
        self.assertEqual(0.0, bench.entity_recall(["roma"], hyp))
        self.assertEqual(0.5, bench.entity_recall(["roma", "Milan"], hyp))
        self.assertEqual(1.0, bench.entity_recall(["Rome"], "Visited Rome, Italy!"))
        self.assertEqual(0.0, bench.entity_recall([""], "non empty"))

    def test_year_accuracy_uses_multiset_matching(self) -> None:
        self.assertEqual(0.6667, bench.year_accuracy("1994 and 1994 and 2002", "1994 and 2002"))
        self.assertEqual(1.0, bench.year_accuracy("1994 and 1994 and 2002", "1994, 2002, and again in 1994"))

    def test_multipart_boundary_is_randomized(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            audio = pathlib.Path(tmp) / "clip.webm"
            audio.write_bytes(b"RIFF")
            fix = bench.Fixture("f1", audio, "audio/webm", 1.0, "en", "hi", ())
            _, ct1 = bench._multipart_openai(fix, "whisper-1")
            _, ct2 = bench._multipart_openai(fix, "whisper-1")
            self.assertNotEqual(ct1, ct2)

    def test_pricing_override_in_run_benchmark(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = pathlib.Path(tmp)
            audio = tmp_path / "sample.webm"
            audio.write_bytes(b"fake")
            manifest = tmp_path / "manifest.json"
            manifest.write_text(json.dumps({
                "fixtures": [{
                    "id": "en-price-1",
                    "audio": "sample.webm",
                    "mimeType": "audio/webm",
                    "durationSeconds": 60,
                    "language": "en",
                    "reference": "Visited Siena in 1994.",
                    "expectedEntities": ["Siena"],
                }]
            }), encoding="utf-8")
            pricing_file = tmp_path / "pricing.json"
            pricing_file.write_text(json.dumps({"openai:gpt-4o-transcribe": 0.012}), encoding="utf-8")
            rates = bench.load_pricing(pricing_file)
            report, code = bench.run_benchmark(
                manifest,
                ["openai:gpt-4o-transcribe"],
                transcriber=lambda p, m, f: "Visited Siena in 1994.",
                pricing=rates,
            )
            self.assertEqual(0, code)
            self.assertAlmostEqual(0.012, report["results"][0]["estimatedCostPerMinuteUsd"], places=5)


if __name__ == "__main__":
    unittest.main()
