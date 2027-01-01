"""Integration check for the pinned Mapnik codec, run before drawing or publishing."""
import json
import pathlib
import struct
import tempfile
import unittest
from unittest.mock import patch

import mapnik
import pack
import publish
import render


class CodecTest(unittest.TestCase):
    def test_complete_pixel_decode_rejects_valid_header_and_hashes_with_bad_payload(self):
        image = mapnik.Image(render.TILE, render.TILE)
        image.fill(mapnik.Color("#e2be76"))
        valid = image.to_string(render.FORMAT)
        # A shown 512px key frame and correct RIFF sizes, but invalid compressed pixels.
        frame = (1 << 4 | 8 << 5).to_bytes(3, "little") + b"\x9d\x01\x2a" + struct.pack("<HH", 512, 512) + bytes(30)
        corrupt = b"RIFF" + struct.pack("<I", 12 + len(frame)) + b"WEBPVP8 " + struct.pack("<I", len(frame)) + frame
        self.assertTrue(pack._webp(valid))
        self.assertTrue(pack._webp(corrupt))
        render.require_decodable_tile(valid)
        with self.assertRaisesRegex(ValueError, "Unreadable WebP image"):
            render.require_decodable_tile(corrupt)
        for data in (valid, corrupt):
            with tempfile.TemporaryDirectory() as work:
                folder = pathlib.Path(work)
                pack.write_country(folder, "MCO", "20261231", [[3, 2, 4, 4]], [data], [[3, 1, len(data)]], 3, [])
                if data == valid:
                    self.assertIn("MCO", json.loads(pack.index(folder, require_packs=True))["countries"])
                else:
                    # Even a self-consistent header, tile digest, pack digest and MD5 must not grant publication.
                    with self.assertRaisesRegex(ValueError, "Unreadable WebP image"):
                        pack.index(folder, require_packs=True)
                    with patch.object(pack, "supported_keys", return_value=["MCO"]), \
                            patch.object(publish, "public_exists") as request, patch.object(publish.subprocess, "run") as upload:
                        with self.assertRaisesRegex(ValueError, "Unreadable WebP image"):
                            publish.publish(folder, "maps-example", "20261231", "0/8", request=request, execute=upload)
                        request.assert_not_called()
                        upload.assert_not_called()
                    self.assertNotIn("published", json.loads((folder / "MCO.json").read_text()))


if __name__ == "__main__":
    unittest.main()
