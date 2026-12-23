"""Synthetic tests for the protected-main live preview lifecycle. Never provision or use a key."""

from datetime import datetime
import hashlib
import io
import json
import os
import re
from pathlib import Path
import subprocess
import tarfile
import time
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]
LAUNCH = ROOT / "scripts" / "preview-live-launch.sh"
RUNTIME = ROOT / "scripts" / "preview-live-runtime.sh"
HEAD = "a" * 40
GUARDS = (
    "db/migration/V1093_2__persist_aerodatabox_journey_budget.sql",
    "db/migration/V1093_3__expire_aerodatabox_tracking_and_bind_leg_cooldown.sql",
    "db/migration/V1093_4__isolate_live_tracking_by_provider.sql",
    "io/tripventory/aviation/infrastructure/aerodatabox/JdbcAeroDataBoxJourneyBudget.class",
    "io/tripventory/aviation/infrastructure/aerodatabox/AeroDataBoxLiveFlightTrackingProvider.class",
)


class PreviewLiveLifecycleTest(unittest.TestCase):
    def archive(self, path, *, guards=GUARDS, head=HEAD, extra=None):
        jar = io.BytesIO()
        with zipfile.ZipFile(jar, "w") as archive:
            for name in guards:
                archive.writestr("BOOT-INF/classes/" + name, b"synthetic")
        files = {
            "app.jar": jar.getvalue(),
            "head": (head + "\n").encode(),
            "backend-key": (("b" * 64) + "\n").encode(),
            "web/preview-web-mode.txt": b"production-v1\n",
            "web/index.html": b"<html>fixture</html>",
            "web/composeApp.js": b"fixture",
        }
        with tarfile.open(path, "w:gz") as archive:
            for name, body in files.items():
                entry = tarfile.TarInfo("./" + name)
                entry.size = len(body)
                archive.addfile(entry, io.BytesIO(body))
            if extra is not None:
                archive.addfile(extra)
        return hashlib.sha256(path.read_bytes()).hexdigest()

    def verify(self, path, checksum):
        env = os.environ.copy()
        env.pop("GH_TOKEN", None)
        env.pop("TRIPVENTORY_AERODATABOX_API_KEY", None)
        return subprocess.run(
            ["bash", str(LAUNCH), "verify-bundle", str(path), checksum, HEAD],
            capture_output=True, text=True, env=env, check=False,
        )

    def test_exact_archive_with_all_guard_migrations_and_classes_passes(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "preview.tar.gz"
            result = self.verify(path, self.archive(path))
            self.assertEqual(result.returncode, 0, result.stderr)

    def test_wrong_checksum_wrong_head_and_missing_guard_fail_closed(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "preview.tar.gz"
            self.archive(path)
            self.assertNotEqual(self.verify(path, "0" * 64).returncode, 0)
            self.assertNotEqual(self.verify(path, self.archive(path, head="b" * 40)).returncode, 0)
            for guard in GUARDS:
                with self.subTest(guard=guard):
                    checksum = self.archive(path, guards=tuple(item for item in GUARDS if item != guard))
                    self.assertNotEqual(self.verify(path, checksum).returncode, 0)

    def test_archive_rejects_path_escape_and_links_even_with_matching_checksum(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "preview.tar.gz"
            for name, entry_type in (("./web/../../outside", tarfile.REGTYPE), ("./web/linked", tarfile.SYMTYPE),
                                     ("./web/linked", tarfile.LNKTYPE)):
                with self.subTest(entry_type=entry_type):
                    entry = tarfile.TarInfo(name)
                    entry.type = entry_type
                    entry.linkname = "/outside"
                    self.assertNotEqual(self.verify(path, self.archive(path, extra=entry)).returncode, 0)

    def test_static_fixture_allows_only_one_exact_flight(self):
        fixture = json.loads("{\"schema\":1,\"manualFlight\":{\"clientMutationId\":\"b7097d50-c352-4fb8-b4ba-faf9a2174226\",\"flight\":{\"flightNumber\":\"AA123\",\"originIata\":\"KRK\",\"destinationIata\":\"CAG\",\"departure\":{\"localDateTime\":\"2026-12-22T22:10\",\"utcOffset\":\"+01:00\"},\"arrival\":{\"localDateTime\":\"2026-12-23T00:40\",\"utcOffset\":\"+01:00\"},\"status\":\"PLANNED\",\"timePrecision\":\"EXACT_INSTANT\"}},\"syntheticFlights\":[{\"clientMutationId\":\"a4c9f46a-c018-483e-9f35-28484cb041c6\",\"flight\":{\"flightNumber\":null,\"originIata\":\"KRK\",\"destinationIata\":\"FRA\",\"departure\":{\"localDateTime\":\"2019-03-16\"},\"arrival\":{\"localDateTime\":\"2019-03-16\"},\"status\":\"COMPLETED\",\"timePrecision\":\"DATE_ONLY\"}},{\"clientMutationId\":\"cb783a49-422f-4efb-965b-616931132ee8\",\"flight\":{\"flightNumber\":null,\"originIata\":\"FRA\",\"destinationIata\":\"CDG\",\"departure\":{\"localDateTime\":\"2019-03-17\"},\"arrival\":{\"localDateTime\":\"2019-03-17\"},\"status\":\"COMPLETED\",\"timePrecision\":\"DATE_ONLY\"}}],\"scheduledDepartureUtc\":\"2026-12-22T21:10:00Z\",\"scheduledArrivalUtc\":\"2026-12-22T23:40:00Z\",\"earliestPaidOpenUtc\":\"2026-12-22T18:10:00Z\",\"latestPaidOpenUtc\":\"2026-12-23T01:10:00Z\",\"expectedPaidRequest\":{\"method\":\"GET\",\"path\":\"/flights/number/AA123/2026-12-22\",\"query\":{\"dateLocalRole\":\"Departure\",\"withAircraftImage\":\"false\",\"withLocation\":\"true\",\"withFlightPlan\":\"false\"}},\"publicScheduleSources\":[]}")
        fixture["airportReference"] = {"iata":"CAG","icao":"LIEE","name":"Cagliari Elmas Airport","latitude":39.251499,"longitude":9.05428,"timezone":"Europe/Rome","countryAlpha2":"IT","airportSource":"https://ourairports.com/airports/LIEE/","timezoneSource":"https://www.geonames.org/6301780/cagliari-elmas-airport.html"}
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "fixture.json"
            def verify_fixture():
                path.write_bytes(json.dumps(fixture).encode())
                return subprocess.run(["bash", str(LAUNCH), "verify-fixture", str(path)],
                                      capture_output=True, text=True, check=False)

            result = verify_fixture()
            self.assertEqual(result.returncode, 0, result.stderr)
            fixture["syntheticFlights"][0]["flight"]["flightNumber"] = "AA124"
            self.assertNotEqual(verify_fixture().returncode, 0)
            fixture["syntheticFlights"][0]["flight"]["flightNumber"] = None
            airport = fixture.pop("airportReference")
            self.assertNotEqual(verify_fixture().returncode, 0)
            fixture["airportReference"] = dict(airport, icao="XXXX")
            self.assertNotEqual(verify_fixture().returncode, 0)
            fixture["airportReference"] = airport
            fixture["expectedPaidRequest"]["path"] = "/flights/number/AA124/2026-12-22"
            self.assertNotEqual(verify_fixture().returncode, 0)

    def test_expired_flight_window_and_overlong_lease_are_rejected(self):
        first = int(datetime.fromisoformat("2026-12-22T18:10:00+00:00").timestamp())
        last = int(datetime.fromisoformat("2026-12-23T01:10:00+00:00").timestamp())
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "window.json"
            path.write_bytes(b'{"earliestPaidOpenUtc":"2026-12-22T18:10:00Z","latestPaidOpenUtc":"2026-12-23T01:10:00Z"}')

            def status(now, expiration):
                return subprocess.run(
                    ["bash", str(LAUNCH), "verify-fixture-window", str(path), str(expiration), str(now)],
                    capture_output=True, text=True, check=False,
                ).returncode

            self.assertEqual(status(first, first + 900), 0)
            self.assertEqual(status(last - 20, last), 0)
            self.assertNotEqual(status(first - 1, first + 899), 0)
            self.assertNotEqual(status(last - 20, last + 1), 0)
            self.assertNotEqual(status(last, last + 900), 0)

    def cleanup(self, action, **overrides):
        # Both the CLI and its timeout wrapper are Bash functions in this subprocess.
        # An unexpected invocation fails rather than falling through to a real binary.
        setup = r'''
timeout() {
    if [[ "$1" == -k ]]; then shift 2; fi
    shift
    "$@"
}
gh() {
    case "$*" in
        'api user --jq .login') printf 'fixture-owner\n' ;;
        'api --include user') printf 'x-oauth-scopes: codespace\n\n' ;;
        *'repos/fixture-owner/tripventory/codespaces?per_page=100'*)
            if [[ "${MOCK_MACHINE_STATE:-}" != missing ]]; then printf 'fixture-space\n'; fi ;;
        'api user/codespaces/fixture-space')
            local owner=fixture-owner
            if [[ "${MOCK_MACHINE_STATE:-}" == wrong-owner ]]; then owner=other; fi
            printf '{"repository":{"full_name":"fixture-owner/tripventory"},"owner":{"login":"%s"},"devcontainer_path":".devcontainer/preview-cached/devcontainer.json","display_name":"TV Live Journey 42 aaaaaaaaaaaa","machine":{"cpus":2},"idle_timeout_minutes":5,"state":"Available"}\n' "$owner" ;;
        'api --silent -X POST user/codespaces/fixture-space/stop') printf 'STOP_CONFIRMED\n' ;;
        *) printf 'UNEXPECTED_CLI\n'; return 96 ;;
    esac
}
export -f timeout gh
exec bash "$@"
'''
        env = os.environ.copy()
        for key in ("PREVIEW_LIVE_CODESPACE", "PREVIEW_LIVE_MARKER", "TRIPVENTORY_AERODATABOX_API_KEY"):
            env.pop(key, None)
        env.update({
            "GITHUB_REPOSITORY": "fixture-owner/tripventory", "GITHUB_REPOSITORY_OWNER": "fixture-owner",
            "GITHUB_ACTOR": "fixture-owner", "GITHUB_REF": "refs/heads/main", "GITHUB_RUN_ID": "42",
            "GH_TOKEN": "ghp_synthetic_no_access", "PREVIEW_LIVE_HEAD": HEAD,
        })
        env.update(overrides)
        return subprocess.run(
            ["bash", "-c", setup, "mocked-cleanup", str(LAUNCH), action],
            capture_output=True, text=True, env=env, check=False,
        )

    def test_stop_finds_exact_machine_even_without_start_outputs(self):
        result = self.cleanup("stop")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("STOP_CONFIRMED", result.stdout)

    def test_wrong_owner_or_expected_marker_never_stops(self):
        for overrides in ({"MOCK_MACHINE_STATE": "wrong-owner"}, {"PREVIEW_LIVE_MARKER": "wrong"}):
            result = self.cleanup("stop", **overrides)
            self.assertNotEqual(result.returncode, 0)
            self.assertNotIn("STOP_CONFIRMED", result.stdout)

    def test_missing_machine_is_already_clean(self):
        result = self.cleanup("stop", MOCK_MACHINE_STATE="missing")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("STOP_CONFIRMED", result.stdout)

    def test_independent_reaper_refuses_to_act_before_expiry(self):
        result = self.cleanup("reap", PREVIEW_LIVE_REAP_RUN_ID="42",
                              PREVIEW_LIVE_EXPIRES_AT=str(int(time.time()) + 600))
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("STOP_CONFIRMED", result.stdout)
        self.assertNotIn("UNEXPECTED_CLI", result.stdout)

    def test_paid_runtime_pins_rapidapi_header_mode_and_official_host(self):
        script = RUNTIME.read_text(encoding="utf-8")
        self.assertEqual(re.findall(r"--tripventory\.flight\.aerodatabox\.rapid-api=([^\s]+)", script), ["true"])
        self.assertEqual(re.findall(r"--tripventory\.flight\.aerodatabox\.base-url=([^\s]+)", script),
                         ["https://aerodatabox.p.rapidapi.com"])
        self.assertEqual(re.findall(r"--tripventory\.flight\.opensky\.enabled=([^\s]+)", script), ["false"])
        self.assertIn('--tripventory.flight.aerodatabox.enabled=$provider', script)
        self.assertIn('--tripventory.flight.aerodatabox.quota-requests=1 ', script)
        self.assertIn('--tripventory.flight.aerodatabox.journey-automatic-refresh=false ', script)

    def test_scripts_parse_without_using_a_preview_or_credentials(self):
        for script in (LAUNCH, RUNTIME):
            result = subprocess.run(["bash", "-n", str(script)], capture_output=True, text=True, check=False)
            self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
