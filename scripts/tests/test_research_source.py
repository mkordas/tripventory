import importlib.util
import pathlib
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("source", pathlib.Path(__file__).parents[1] / "research-source.py")
source = importlib.util.module_from_spec(spec)
spec.loader.exec_module(source)


class ResearchSourceTests(unittest.TestCase):
    def test_shared_cache_exact_urls_and_failures(self):
        with tempfile.TemporaryDirectory() as temp:
            path = pathlib.Path(temp)
            with patch.object(source, "fetch", side_effect=[
                (None, {"status": "http_429", "ttl": 600}),
                (b"license terms", {"status": "ok", "type": "text/plain", "ttl": 600})
            ]) as fetch:
                first = source.cached("https://example.com/a", path)
                self.assertFalse(first[2])
                self.assertTrue(source.cached("https://example.com/a", path)[2])
                self.assertEqual(1, fetch.call_count)
                self.assertEqual(b"license terms", source.cached("https://example.com/b", path)[0])
                self.assertEqual(2, fetch.call_count)
                self.assertTrue(source.cached("https://example.com/b", path)[2])

    def test_cache_expires_and_honors_rate_limit(self):
        self.assertEqual(600, source.retry_after("600", 100))
        self.assertEqual(120, source.retry_after("1", 100))
        with tempfile.TemporaryDirectory() as temp:
            path = pathlib.Path(temp)
            with patch.object(source, "fetch", return_value=(None, {"status": "unavailable", "ttl": 120})) as fetch:
                with patch.object(source.time, "time", return_value=100):
                    source.cached("https://example.com/a", path)
                with patch.object(source.time, "time", return_value=221):
                    source.cached("https://example.com/a", path)
                self.assertEqual(2, fetch.call_count)

    def test_public_only_and_bounded_output(self):
        with self.assertRaises(ValueError):
            source.public_url("https://user:pass@example.com/")
        with patch.object(source.socket, "getaddrinfo", return_value=[(0, 0, 0, "", ("127.0.0.1", 443))]):
            with self.assertRaises(ValueError):
                source.public_url("https://private.example.com/")
        self.assertEqual("", source.excerpts("abc", ["license"]))
        self.assertLessEqual(len(source.excerpts("a" * 10000, ["a"])), 3000)
        self.assertEqual("public", source.extract(b"<script>bad</script><div>public</div>", "text/html").strip())

    def test_pdf_requires_real_extracted_text(self):
        with patch.object(source.shutil, "which", return_value="/usr/bin/pdftotext"), \
             patch.object(source.subprocess, "run") as run:
            run.return_value.stdout = b"Public license text"
            self.assertEqual("Public license text", source.extract(b"%PDF-1.4", "application/pdf"))
            run.return_value.stdout = b""
            with self.assertRaises(ValueError):
                source.extract(b"%PDF-1.4", "application/pdf")
