"""Read-only evidence consumer tests, no network or mandatory image dependency."""
import builtins
from contextlib import redirect_stdout
import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path
import struct
import subprocess
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("access", ROOT / "screenshot-access.py")
a = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(a)
HEAD, REV, COMMIT, KEY, SELECTION = "a" * 40, "b" * 40, "c" * 40, "d" * 16, "e" * 64
REPO = "owner/repo"
PNG = b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR" + struct.pack(">II", 390, 844)
VIEW = {"id": "overview-phone", "viewport": "mobile", "sha256": hashlib.sha256(PNG).hexdigest()}
COMMENT_ID = 47


def fixture():
    snapshot = {"state": "open", "head": {"sha": HEAD, "repo": {"full_name": REPO}},
                "base": {"ref": "main"}, "body": "Screenshots: overview mobile"}
    manifest = {"schema": 1, "pr": 42, "head": HEAD, "source": "merge", "revision": REV,
                "commit": COMMIT, "key": KEY, "selection": SELECTION, "spec": "overview mobile",
                "unmapped": 0, "views": [dict(VIEW)]}
    return snapshot, manifest


def comment(m, status="Published", login="github-actions[bot]", previous=False, target=KEY):
    lines = ["<!-- pr-evidence -->", f"### UI evidence · PR #42 · {HEAD}",
             f"Selection: {KEY} · [Screenshot run](https://example.invalid)",
             f"<!-- pr-screenshot-selection: {SELECTION} -->", f"<!-- pr-screenshot-target: {target} -->",
             "<!-- pr-screenshot-run: 1 -->", a.MARKER + json.dumps(m) + " -->"]
    if previous:
        lines.append("**Previous evidence: Published**")
    lines.append(f"**Status: {status}**")
    return {"id": COMMENT_ID, "issue_url": f"https://api.github.com/repos/{REPO}/issues/42",
            "user": {"login": login}, "body": "\n".join(lines)}


def current():
    s, m = fixture()
    return a.evidence(s, [comment(m)], REPO, 42)


class AccessTest(unittest.TestCase):
    def test_digest_selector_is_bound_to_the_current_request(self):
        snapshot, manifest = fixture()
        spec = manifest.pop("spec")
        manifest["spec_sha256"] = hashlib.sha256(spec.encode()).hexdigest()
        result = a.evidence(snapshot, [comment(manifest)], REPO, 42)
        self.assertEqual(result["spec"], spec)
        snapshot["body"] = "Screenshots: auto"
        self.assertEqual(a.evidence(snapshot, [comment(manifest)], REPO, 42)["status"], "stale")

    def test_large_receipt_round_trip(self):
        views = [dict(VIEW, id=f"sample-{i}") for i in range(210)]
        manifest = dict(current(), views=views)
        with tempfile.TemporaryDirectory() as td, patch.object(a, "collect") as collect:
            target = Path(td) / "receipt.json"
            record = ["--record-review", str(target), "--reviewer", "review-a", "--evidence-key", KEY]
            reuse = ["--since-review", str(target), "--reviewer", "review-a"]
            for view in views:
                record.extend(["--inspected", f"{view['id']}={view['sha256']}"])
                reuse.extend(["--reuse-view", view["id"]])
            self.assertEqual(self.cli(manifest, *record)[0], 0)
            self.assertEqual(self.cli(manifest, *reuse)[0], 0)
            collect.assert_not_called()

    def test_large_manifest_validates_every_view(self):
        snapshot, manifest = fixture()
        manifest["views"] = [dict(VIEW, id=f"sample-{i}") for i in range(20)]
        result = a.evidence(snapshot, [comment(manifest)], REPO, 42)
        self.assertEqual(result["status"], "ready")
        self.assertEqual(result["views"], manifest["views"])
        manifest["views"][-1]["sha256"] = "invalid"
        with self.assertRaisesRegex(ValueError, "Invalid screenshot view"):
            a.evidence(snapshot, [comment(manifest)], REPO, 42)

    def test_download_accepts_only_the_published_compact_viewport(self):
        _, manifest = fixture()
        with tempfile.TemporaryDirectory() as temp:
            for width, height in ((360, 800), (390, 844), (800, 360)):
                with self.subTest(width=width, height=height):
                    png = PNG[:16] + width.to_bytes(4, "big") + height.to_bytes(4, "big") + PNG[24:]
                    view = dict(VIEW, viewport="mobile-compact", sha256=hashlib.sha256(png).hexdigest())
                    with patch.object(a.subprocess, "run", side_effect=lambda *args, **kwargs: kwargs["stdout"].write(png)):
                        if (width, height) == (360, 800):
                            self.assertEqual(a.download(a.PUBLIC_SCREENSHOT_REPO, manifest, view, Path(temp), a.time.monotonic() + 8)[0].read_bytes(), png)
                        else:
                            with self.assertRaisesRegex(ValueError, "viewport mismatch"):
                                a.download(a.PUBLIC_SCREENSHOT_REPO, manifest, view, Path(temp), a.time.monotonic() + 8)

    def cli(self, manifest, *args):
        output = io.StringIO()
        with patch.object(a, "lookup", return_value=manifest), patch.object(a, "prune_cache"), \
                patch.object(a.sys, "argv", ["screenshots.sh", "42", "--repo", REPO, *args]), redirect_stdout(output):
            code = a.main()
        return code, output.getvalue()

    def test_exact_head_selector_and_trusted_comment(self):
        s, m = fixture()
        self.assertEqual(a.evidence(s, [comment(m)], REPO, 42)["status"], "ready")
        self.assertEqual(a.evidence(s, [comment(m, login="human")], REPO, 42)["status"], "unavailable")
        s["body"] = "Screenshots: auto"
        self.assertEqual(a.evidence(s, [comment(m)], REPO, 42)["status"], "stale")
        s["head"]["sha"] = "f" * 40
        self.assertEqual(a.evidence(s, [comment(m)], REPO, 42)["status"], "stale")

    def test_pending_failed_incomplete_none_and_legacy(self):
        s, m = fixture()
        for status in ("Pending", "Failed"):
            self.assertEqual(a.evidence(s, [comment(m, status)], REPO, 42)["status"], status.lower())
        m["unmapped"] = 1
        self.assertEqual(a.evidence(s, [comment(m)], REPO, 42)["status"], "incomplete")
        m.update(views=[], unmapped=0, commit=None)
        self.assertEqual(a.evidence(s, [comment(m, "No screenshots")], REPO, 42)["status"], "none")
        legacy = comment(m)
        legacy["body"] = "\n".join(line for line in legacy["body"].splitlines() if not line.startswith(a.MARKER))
        self.assertEqual(a.evidence(s, [legacy], REPO, 42)["status"], "legacy")

    def test_previous_evidence_retains_original_key_and_requires_same_selection(self):
        s, m = fixture()
        c = comment(m, "Pending", previous=True, target="f" * 16)
        p = a.evidence(s, [c], REPO, 42)
        self.assertEqual(p["status"], "pending")
        self.assertTrue(p["previous"])
        self.assertEqual(p["key"], KEY)
        self.assertEqual(p["revision"], REV)
        with patch.object(a, "collect") as collect:
            self.assertEqual(self.cli(p)[0], 2)
            collect.assert_not_called()
        with patch.object(a, "collect", return_value=([(VIEW, Path("/tmp/old.png"))], [], 1)):
            code, out = self.cli(p, "--previous")
            self.assertEqual(code, 2)
            self.assertIn("PREVIOUS=triage-only", out)
            self.assertIn("/tmp/old.png", out)
        c["body"] = c["body"].replace(f"pr-screenshot-selection: {SELECTION}", "pr-screenshot-selection: " + "f" * 64)
        self.assertEqual(a.evidence(s, [c], REPO, 42)["status"], "stale")

    def test_malformed_and_duplicate_views_rejected(self):
        s, m = fixture()
        m["views"] = [dict(VIEW), dict(VIEW)]
        with self.assertRaises(ValueError):
            a.evidence(s, [comment(m)], REPO, 42)
        m["views"] = [dict(VIEW, id="../escape")]
        with self.assertRaises(ValueError):
            a.evidence(s, [comment(m)], REPO, 42)

    def test_bounded_metadata_calls_and_direct_comment(self):
        s, m = fixture()
        with patch.object(a, "gh", side_effect=[json.dumps(s), json.dumps([comment(m)])]) as gh:
            self.assertEqual(a.lookup(REPO, 42, 0)["status"], "ready")
            self.assertEqual(gh.call_count, 2)
        pages = [json.dumps(s)] + [json.dumps([{}] * 100)] * 3
        locator = {"schema": 1, "pr": 42, "comment_id": COMMENT_ID}
        with patch.object(a, "gh", side_effect=pages + [subprocess.CalledProcessError(1, "gh")]) as gh:
            self.assertEqual(a.lookup(REPO, 42, 0)["status"], "unavailable")
            self.assertEqual(gh.call_count, 5)
        with patch.object(a, "gh", side_effect=pages + [json.dumps(locator), json.dumps(comment(m))]) as gh:
            self.assertEqual(a.lookup(REPO, 42, 0)["status"], "ready")
            self.assertEqual(gh.call_count, 6)
            self.assertEqual(gh.call_args_list[4].args[2], "contents/PR-42/review.json?ref=pr-evidence")
            self.assertTrue(gh.call_args_list[4].kwargs["raw"])
        with patch.object(a, "gh", side_effect=pages + [json.dumps(dict(locator, pr=99))]) as gh:
            self.assertEqual(a.lookup(REPO, 42, 0)["status"], "unavailable")
            self.assertEqual(gh.call_count, 5)
        with patch.object(a, "gh", side_effect=[json.dumps(s), "[]"]) as gh:
            self.assertEqual(a.lookup(REPO, 42, 0)["status"], "unavailable")
            self.assertEqual(gh.call_count, 2)
        with patch.object(a, "gh", side_effect=[json.dumps(s), json.dumps(comment(m))]) as gh:
            self.assertEqual(a.lookup(REPO, 42, 0, COMMENT_ID)["status"], "ready")
            self.assertEqual(gh.call_args.args[2], f"issues/comments/{COMMENT_ID}")
        wrong = dict(comment(m), issue_url=f"https://api.github.com/repos/{REPO}/issues/99")
        with patch.object(a, "gh", side_effect=[json.dumps(s), json.dumps(wrong)]):
            with self.assertRaises(ValueError):
                a.lookup(REPO, 42, 0, COMMENT_ID)

    def test_adaptive_confirmation_budget(self):
        self.assertEqual(a.confirmation_reserve(1, 2), 4)
        self.assertEqual(a.confirmation_reserve(8, 2), 10)
        self.assertEqual(a.confirmation_reserve(16, 2), 16)
        self.assertEqual(a.confirmation_reserve(0, 0), 4)

    def test_raw_locator_counts_as_metadata(self):
        with patch.dict(a.METRICS, metadata_requests=0, image_requests=0, download_bytes=0), \
                patch.object(a.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, stdout=b"{}")):
            a.gh(REPO, a.time.monotonic() + 8, "contents/PR-42/review.json?ref=pr-evidence", raw=True)
            self.assertEqual(a.METRICS["metadata_requests"], 1)
            self.assertEqual(a.METRICS["image_requests"], 0)

    def test_metadata_identifies_identical_frames_without_downloading(self):
        same = dict(VIEW, id="overview-phone-alternate")
        different = dict(VIEW, id="overview-phone-next", sha256="e" * 64)
        m = dict(current(), views=[VIEW, same, different])
        with patch.object(a, "collect") as collect:
            code, out = self.cli(m, "--json")
            self.assertEqual(code, 0)
            result = json.loads(out)
            self.assertEqual(result["identical_captures"], [[VIEW["id"], same["id"]]])
            self.assertEqual(result["views"], [VIEW, same, different])
            self.assertEqual(result["metrics"]["image_requests"], 0)
            code, out = self.cli(m, "--json", "--view", VIEW["id"])
            self.assertEqual(code, 0)
            self.assertNotIn("identical_captures", json.loads(out))
            collect.assert_not_called()

    def test_mixed_requested_views_and_metadata_handoff(self):
        m = current()
        with patch.object(a, "collect", return_value=([(VIEW, Path("/tmp/known.png"))], [], 1)) as collect:
            code, out = self.cli(m, "--view", VIEW["id"], "--view", "missing")
            self.assertEqual(code, 2)
            self.assertEqual(collect.call_args.args[2], [VIEW])
            self.assertIn("ACCESS=partial", out)
            self.assertIn("/tmp/known.png", out)
            self.assertIn("MISSING\tmissing\tunknown_view", out)
            self.assertIn(f"selection={SELECTION}", out)
            self.assertIn(f"comment_id={COMMENT_ID}", out)
        with patch.object(a, "collect") as collect:
            code, out = self.cli(m, "--json", "--view", VIEW["id"], "--view", "missing")
            self.assertEqual(code, 2)
            result = json.loads(out)
            self.assertEqual(result["views"], [VIEW])
            self.assertEqual(result["missing"], [{"id": "missing", "reason": "unknown_view"}])
            self.assertEqual(result["access"], "partial")
            code, out = self.cli(m, "--list", "--view", "missing")
            self.assertEqual(code, 2)
            self.assertNotIn(VIEW["id"], out)
            empty = dict(m, status="none", views=[])
            self.assertEqual(self.cli(empty, "--view", "missing")[0], 2)
            self.assertEqual(self.cli(empty, "--json", "--view", "missing")[0], 2)
            collect.assert_not_called()
        s, manifest = fixture()
        s["head"]["sha"] = "f" * 40
        stale = a.evidence(s, [comment(manifest)], REPO, 42)
        self.assertIn(f"comment_id={COMMENT_ID}", self.cli(stale, "--status")[1])

    def save_receipt(self, target, manifest):
        return self.cli(manifest, "--record-review", str(target), "--reviewer", "review-a",
                        "--evidence-key", manifest["key"], "--inspected", f"{VIEW['id']}={VIEW['sha256']}")

    def test_receipt_reuses_exact_original_for_same_reviewer_across_revisions(self):
        m = current()
        new = dict(m, head="b" * 40, key="1" * 16, revision="a" * 40, selection="2" * 64)
        with tempfile.TemporaryDirectory() as td, patch.object(a, "collect") as collect:
            target = Path(td) / "receipt.json"
            code, out = self.save_receipt(target, m)
            self.assertEqual(0, code, out)
            self.assertEqual(0o600, target.stat().st_mode & 0o777)
            self.assertEqual(2, self.save_receipt(target, m)[0])  # never overwrite a receipt
            args = ("--since-review", str(target), "--reviewer", "review-a", "--reuse-view", VIEW["id"])
            code, out = self.cli(new, *args)
            self.assertEqual(0, code, out)
            self.assertIn("ALREADY_INSPECTED", out)
            self.assertIn("not a design verdict", out)
            collect.assert_not_called()
            with patch.object(a, "confirm", return_value="stale"):
                code, out = self.cli(new, *args)
                self.assertEqual(2, code, out)
                self.assertNotIn("ALREADY_INSPECTED", out)

    def test_review_delta_loads_changed_views_and_never_uses_another_reviewers_receipt(self):
        m = current()
        second = dict(VIEW, id="overview-wide", viewport="desktop")
        m["views"].append(second)
        new_second = dict(second, sha256="f" * 64)
        new = dict(m, views=[VIEW, new_second])
        with tempfile.TemporaryDirectory() as td:
            target = Path(td) / "receipt.json"
            self.assertEqual(0, self.save_receipt(target, m)[0])
            for reviewer, expected in (("review-a", [new_second]), ("review-b", [VIEW, new_second])):
                with self.subTest(reviewer=reviewer), patch.object(a, "collect", return_value=(
                    [(v, Path("/tmp") / (v["id"] + ".png")) for v in expected], [], 0
                )) as collect:
                    code, out = self.cli(new, "--since-review", str(target), "--reviewer", reviewer,
                                         "--reuse-view", VIEW["id"], "--reuse-view", second["id"])
                    self.assertEqual(0, code, out)
                    self.assertEqual(expected, collect.call_args.args[2])

    def test_invalid_receipt_arguments_stop_before_metadata_lookup(self):
        valid = f"{VIEW['id']}={VIEW['sha256']}"
        for entries in (["missing-equals"], ["INVALID=" + "a" * 64],
                        [f"{VIEW['id']}=short"], [valid, valid]):
            with self.subTest(entries=entries), tempfile.TemporaryDirectory() as td:
                target = Path(td) / "receipt.json"
                argv = ["screenshots", "42", "--record-review", str(target),
                        "--reviewer", "visual-review", "--evidence-key", KEY]
                for entry in entries:
                    argv.extend(["--inspected", entry])
                with patch("sys.argv", argv), patch.object(a, "lookup") as lookup:
                    with self.assertRaises(SystemExit) as error, patch("sys.stderr", new_callable=io.StringIO):
                        a.main()
                    self.assertEqual(error.exception.code, 2)
                    lookup.assert_not_called()
                self.assertFalse(target.exists())

    def test_receipt_cannot_be_recorded_for_incomplete_or_changed_evidence(self):
        with tempfile.TemporaryDirectory() as td:
            target = Path(td) / "receipt.json"
            self.assertEqual(2, self.save_receipt(target, dict(current(), status="incomplete"))[0])
            with patch.object(a, "confirm", return_value="stale"):
                self.assertEqual(2, self.save_receipt(target, current())[0])
            self.assertFalse(target.exists())

    def test_cache_integrity_and_exact_immutable_ref(self):
        _, m = fixture()
        def raw(repo, deadline, endpoint, output, raw):
            self.assertEqual(endpoint, f"contents/PR-42/{HEAD}/{KEY}/overview-phone.png?ref={COMMIT}")
            self.assertTrue(raw)
            output.write(PNG)
        with tempfile.TemporaryDirectory() as temp, patch.object(a, "gh", side_effect=raw) as gh:
            cache = Path(temp)
            path, hit = a.download(REPO, m, VIEW, cache, 0)
            self.assertFalse(hit)
            self.assertTrue(a.download(REPO, m, VIEW, cache, 0)[1])
            self.assertEqual(gh.call_count, 1)
            path.write_bytes(b"corrupt")
            self.assertFalse(a.download(REPO, m, VIEW, cache, 0)[1])
            self.assertEqual(gh.call_count, 2)
            path.unlink()
            gh.side_effect = lambda *args, **kwargs: kwargs["output"].write(b"wrong")
            with self.assertRaises(ValueError):
                a.download(REPO, m, VIEW, cache, 0)
            self.assertFalse(path.exists())
            self.assertEqual(list(path.parent.iterdir()), [])

    def test_public_original_uses_immutable_raw_host_once_without_credentials(self):
        _, m = fixture()
        def raw(args, **kwargs):
            self.assertEqual(args[-1], (
                f"https://raw.githubusercontent.com/{a.PUBLIC_SCREENSHOT_REPO}/{COMMIT}"
                f"/PR-42/{HEAD}/{KEY}/overview-phone.png"
            ))
            self.assertEqual(args[:2], ["curl", "-q"])
            self.assertNotIn("--location", args)
            self.assertNotIn("GH_TOKEN", kwargs["env"])
            self.assertEqual(kwargs["env"].get("HTTPS_PROXY"), "http://127.0.0.1:8080")
            self.assertLessEqual(kwargs["timeout"], 8)
            kwargs["stdout"].write(PNG)
            kwargs["stdout"].flush()
        with tempfile.TemporaryDirectory() as temp, \
                patch.dict(os.environ, GH_TOKEN="not-forwarded", HTTPS_PROXY="http://127.0.0.1:8080"), \
                patch.dict(a.METRICS, metadata_requests=0, image_requests=0, download_bytes=0), \
                patch.object(a.subprocess, "run", side_effect=raw) as run, patch.object(a, "gh") as gh:
            deadline = a.time.monotonic() + 8
            path, hit = a.download(a.PUBLIC_SCREENSHOT_REPO, m, VIEW, Path(temp), deadline)
            self.assertFalse(hit)
            self.assertEqual(path.read_bytes(), PNG)
            self.assertTrue(a.download(a.PUBLIC_SCREENSHOT_REPO, m, VIEW, Path(temp), deadline)[1])
            run.assert_called_once()
            gh.assert_not_called()
            self.assertEqual(a.METRICS["image_requests"], 1)
            self.assertEqual(a.METRICS["download_bytes"], len(PNG))
            path.unlink()
            run.side_effect = lambda *args, **kwargs: kwargs["stdout"].write(b"not-a-png")
            with self.assertRaises(ValueError):
                a.download(a.PUBLIC_SCREENSHOT_REPO, m, VIEW, Path(temp), deadline)
            self.assertFalse(path.exists())
            self.assertEqual(list(path.parent.iterdir()), [])

    def test_partial_download_stops_network_and_keeps_later_cache_hits(self):
        m = current()
        views = [dict(VIEW, id=name) for name in ("first", "failed", "cached", "cold")]
        with patch.object(a, "download", side_effect=[(Path("/tmp/first.png"), False),
                                                       subprocess.TimeoutExpired("gh", 8)]) as download, \
                patch.object(a, "cached", side_effect=[Path("/tmp/cached.png"), None]):
            images, missing, hits = a.collect(REPO, m, views, Path("/tmp"), 0)
        self.assertEqual(download.call_count, 2)
        self.assertEqual([v["id"] for v, _ in images], ["first", "cached"])
        self.assertEqual(missing, [("failed", "TimeoutExpired"), ("cold", "not_attempted")])
        self.assertEqual(hits, 1)
        with patch.object(a, "collect", return_value=(images, missing, hits)):
            code, out = self.cli(dict(m, views=views))
        self.assertEqual(code, 2)
        self.assertEqual(out.count("PUBLICATION="), 1)
        self.assertIn("PUBLICATION=ready ACCESS=partial", out)
        self.assertIn("first\t/tmp/first.png", out)
        self.assertIn("cached\t/tmp/cached.png", out)
        self.assertIn("MISSING\tcold\tnot_attempted", out)

    def test_recheck_rejects_changed_head_selector_and_reservation(self):
        s, m = fixture()
        original = a.evidence(s, [comment(m)], REPO, 42)
        for snapshot, c in [(dict(s, body="Screenshots: none"), comment(m)),
                            (dict(s, head=dict(s["head"], sha="f" * 40)), comment(m)),
                            (s, comment(m, "Pending")),
                            (s, dict(comment(m), body=comment(m)["body"].replace("pr-screenshot-run: 1", "pr-screenshot-run: 2")))]:
            with patch.object(a, "gh", side_effect=[json.dumps(snapshot), json.dumps(c)]):
                self.assertEqual(a.confirm(REPO, original, 0), "stale")
        with patch.object(a, "gh", side_effect=subprocess.TimeoutExpired("gh", 8)):
            self.assertEqual(a.confirm(REPO, original, 0), "unverified")
        with patch.object(a, "gh", side_effect=[json.dumps(s), json.dumps(comment(m))]):
            self.assertEqual(a.confirm(REPO, original, 0), "current")

    def test_cli_reports_stale_after_network_and_only_selected_output(self):
        m = current()
        def cold(*args):
            a.METRICS["image_requests"] += 1
            return [(VIEW, Path("/tmp/original.png"))], [], 0
        with patch.object(a, "collect", side_effect=cold), patch.object(a, "confirm", return_value="stale"):
            code, out = self.cli(m)
            self.assertEqual(code, 2)
            self.assertIn("ACCESS=triage-only", out)
            self.assertIn("FRESHNESS=stale", out)
        with patch.object(a, "collect") as collect:
            code, out = self.cli(m, "--json")
            self.assertEqual(code, 0)
            self.assertEqual(json.loads(out)["status"], "ready")
            collect.assert_not_called()
            self.assertEqual(self.cli(m, "--view", "nonexistent")[0], 2)
            collect.assert_not_called()
        real_import = builtins.__import__
        def without_pillow(name, *args, **kwargs):
            if name == "PIL":
                raise ImportError("Pillow unavailable")
            return real_import(name, *args, **kwargs)
        with patch("builtins.__import__", side_effect=without_pillow), patch.object(a, "collect") as collect:
            code, out = self.cli(m, "--preview")
            self.assertEqual(code, 2)
            self.assertIn("ImportError", out)
            collect.assert_not_called()

    def test_cache_ttl_only_removes_expired_known_files(self):
        with tempfile.TemporaryDirectory() as temp:
            cache = Path(temp)
            old = cache / ("a" * 64) / "image.png"
            recent = cache / ("b" * 64) / "image.png"
            sheet = cache / "previews-v1" / ("c" * 64) / "sheet.png"
            unrelated = old.parent / "notes.txt"
            outside = cache / "outside.png"
            link = old.parent / "other.png"
            for path in (old, recent, sheet, unrelated, outside):
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b"data")
            link.symlink_to(outside)
            now = 40 * 86400
            for path in (old, sheet, unrelated, outside):
                os.utime(path, (0, 0))
            os.utime(recent, (now, now))
            a.prune_cache(cache, now)
            self.assertFalse(old.exists())
            self.assertFalse(sheet.exists())
            self.assertTrue(recent.exists())
            self.assertTrue(unrelated.exists())
            self.assertTrue(outside.exists())
            self.assertTrue(link.is_symlink())

    def test_derived_cache_and_selected_variant_if_pillow_present(self):
        try:
            from PIL import Image
        except ImportError:
            self.skipTest("Optional Pillow is not installed")
        with tempfile.TemporaryDirectory() as temp:
            cache = Path(temp)
            original = cache / "source.png"
            Image.new("RGB", (390, 844), "blue").save(original)
            images = [(VIEW, original)]
            for sheet in (False, True):
                paths, hits = a.previews(images, cache, sheet)
                self.assertEqual(hits, 0)
                with patch.object(Image.Image, "save", side_effect=AssertionError("unexpected regeneration")):
                    repeated, hits = a.previews(images, cache, sheet)
                    self.assertEqual(repeated, paths)
                    self.assertEqual(hits, 1)
                with Image.open(paths[0][1]) as image:
                    self.assertEqual(image.size, (500, 550) if sheet else (390, 844))
            other = dict(VIEW, id="other-phone", sha256="f" * 64)
            a.previews(images + [(other, original)], cache, False)
            with patch.object(Image.Image, "save", side_effect=AssertionError("unexpected regeneration")):
                _, hits = a.previews([(other, original)], cache, False)
                self.assertEqual(hits, 1)
            with patch.object(a, "collect", return_value=(images, [], 1)), \
                    patch.object(a, "previews", return_value=([("contact-sheet", Path("/tmp/sheet.png"))], 1)):
                code, out = self.cli(current(), "--contact-sheet")
                self.assertEqual(code, 0)
                self.assertIn("/tmp/sheet.png", out)
                self.assertNotIn(str(original), out)
                self.assertIn(f"SOURCE\t{VIEW['id']}\t{VIEW['sha256']}", out)


if __name__ == "__main__":
    unittest.main()
