import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zlib

SCRIPT = Path(__file__).resolve().parents[1] / "earth" / "prepare_region.py"
CLEAR = bytes(4)


def pixels(path):
    data = path.read_bytes()
    assert data[:8] == b"\x89PNG\r\n\x1a\n"
    assert data[12:29] == b"IHDR\0\0\1\0\0\0\1\0\x08\x06\0\0\0"
    assert data[37:41] == b"IDAT"
    rows = zlib.decompress(data[41:41+int.from_bytes(data[33:37], "big")])
    assert len(rows) == 256 * 1025 and not any(rows[::1025])
    return b"".join(rows[i+1:i+1025] for i in range(0, len(rows), 1025))


class EarthRaster(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.sheet = dict(width=4, height=2, bounds=[-180, -80, 180, 80], crs="EPSG:4326")
        self.meta = dict(sourceId="test", edition="v1", layer="synthetic", credit="Test",
                         authoritativeUrl="https://example.test/data", networkDestination="example.test",
                         accessedAt="2020-01-01T00:00:00Z", editionExpiresAt="2099-01-01T00:00:00Z",
                         imageryKind="AERIAL", attributionRequired=True, nativeMetersPerPixel=10,
                         useGrants=dict(region="ALLOWED", memory="ALLOWED", disk="ALLOWED"))
        self.colors = [bytes((i, 0, 0, 128+i)) for i in range(8)]
        (self.root / "sheet.bip").write_bytes(b"".join(self.colors))

    def convert(self, name="pack", error=None, aoi=(-120, -70, 120, 70), zoom=(0, 1), mask=False):
        (self.root / "source.json").write_text(json.dumps(dict(sheet=self.sheet, metadata=self.meta)))
        cmd = [sys.executable, str(SCRIPT), "sheet.bip", "source.json", name,
               "--aoi", *map(str, aoi), "--zoom", *map(str, zoom)]
        if mask:
            cmd.extend(["--mask", "cloud.bip"])
        result = subprocess.run(cmd, cwd=self.root, capture_output=True, text=True)
        path = self.root / name
        if error:
            self.assertNotEqual(0, result.returncode)
            self.assertIn(error, result.stderr)
            self.assertFalse(path.exists())
            return
        self.assertEqual(0, result.returncode, result.stderr)
        raw = (path / "manifest.json").read_bytes()
        self.assertEqual(hashlib.sha256(raw).hexdigest(), result.stdout.strip())
        return json.loads(raw)

    def test_repeat_pixel_and_manifest_hashes(self):
        hashes = []
        for name in ("first", "second"):
            manifest = self.convert(name)
            folder = self.root / name
            self.assertEqual(manifest, dict(self.meta, manifestVersion=1, crs="EPSG:3857",
                matrixOrder="GoogleMapsCompatible", coverage=dict(west=-120, south=-70, east=120, north=70),
                objects=manifest["objects"]))
            self.assertEqual([o["relativePath"] for o in manifest["objects"]],
                             ["0/0/0.png", "1/0/0.png", "1/0/1.png", "1/1/0.png", "1/1/1.png"])
            run = [hashlib.sha256((folder / "manifest.json").read_bytes()).digest()]
            for obj in manifest["objects"]:
                path = folder / obj["relativePath"]
                self.assertEqual(path.stat().st_size, obj["byteCount"])
                self.assertEqual(hashlib.sha256(path.read_bytes()).hexdigest(), obj["sha256"])
                run.append(hashlib.sha256(pixels(path)).digest())
            hashes.append(run)
        self.assertEqual(*hashes)

    def test_app_decoder_fixture_matches_producer_schema(self):
        fixture = SCRIPT.parents[2] / "shared/src/jvmTest/resources/earth/prepared-region-manifest.json"
        golden = json.loads(fixture.read_bytes())
        fresh = self.convert()
        # Encoded PNG bytes can vary by zlib version. The producer's existing
        # hash test still verifies the actual fresh bytes; compare the entire
        # cross-language contract including object order, not compressed sizes.
        for value in (golden, fresh):
            value["objects"] = [dict(relativePath=obj["relativePath"]) for obj in value["objects"]]
        self.assertEqual(golden, fresh)

    def test_seam_alpha_clip_and_mercator(self):
        self.convert()
        left = pixels(self.root / "pack/1/0/0.png")
        right = pixels(self.root / "pack/1/1/0.png")
        self.assertEqual(left[-4:], self.colors[1])
        self.assertEqual(right[-1024:-1020], self.colors[2])
        self.assertEqual(left[-1024:-1020], CLEAR)
        # XYZ z1 row centres 114 and 115 lie just north and south of 70N.
        self.assertEqual(left[115*1024-4:115*1024], CLEAR)
        self.assertEqual(left[116*1024-4:116*1024], self.colors[1])

    def test_cloud_nodata_and_source_alpha(self):
        self.sheet["noData"] = [2, 0, 0]
        (self.root / "cloud.bip").write_bytes(bytes([0, 1, 0, 0, 0, 0, 0, 0]))
        self.colors[5] = bytes([5, 0, 0, 0])
        (self.root / "sheet.bip").write_bytes(b"".join(self.colors))
        self.convert(mask=True)
        data = pixels(self.root / "pack/0/0/0.png")
        self.assertEqual(data[127*1024+508:127*1024+516], CLEAR*2)
        self.assertEqual(data[127*1024+43*4:127*1024+44*4], self.colors[0])
        self.assertEqual(data[127*1024+192*4:127*1024+193*4], self.colors[3])
        self.assertEqual(data[128*1024+508:128*1024+516], CLEAR+self.colors[6])

    def test_projected_sheet(self):
        self.sheet.update(crs="EPSG:3857", bounds=[-100000, -100000, 100000, 100000])
        self.convert(zoom=(0, 0))
        data = pixels(self.root / "pack/0/0/0.png")
        self.assertEqual(data[127*1024+504:127*1024+516], CLEAR+self.colors[0]+self.colors[3])

    def test_caps_and_projection(self):
        self.convert(error="tile cap", zoom=(1, 22))
        self.sheet["crs"] = "unknown"
        self.convert(error="unknown projection")
        self.sheet["crs"] = "EPSG:4326"
        self.sheet["width"] = 2**30
        self.convert(error="byte cap")
        self.sheet["width"] = 4
        with (self.root / "sheet.bip").open("ab") as stream:
            stream.truncate(128*1024*1024 + 1)
        self.convert(error="byte cap")

    def test_denied_or_malformed(self):
        self.convert(error="wrapped", aoi=(170, -10, -170, 10))
        self.convert(error="no visible", aoi=(0, 81, 10, 82))
        self.meta["useGrants"]["region"] = "UNKNOWN"
        self.convert(error="explicit")
        self.meta["editionExpiresAt"] = "2021-01-01T00:00:00Z"
        self.convert(error="edition unavailable")
