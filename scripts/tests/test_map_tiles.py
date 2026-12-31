import hashlib
import io
import json
import pathlib
import re
import sys
import tempfile
from types import SimpleNamespace
import struct
import unittest
import zlib
from unittest.mock import patch
import urllib.error
import xml.etree.ElementTree as ElementTree

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/map-tiles"))
import pack  # noqa: E402
import render  # noqa: E402
import publish  # noqa: E402

APP = ROOT / "composeApp/src/commonMain/kotlin/io/tripventory/compose"


def png_chunk(kind, data):
    return struct.pack(">I",len(data))+kind+data+struct.pack(">I",zlib.crc32(kind+data))


def png_tile(marker=0):
    # A genuine indexed-colour PNG, matching Mapnik png8 structure and 512px tile dimensions.
    width=height=512
    signature=b"\x89PNG\r\n\x1a\n"
    ihdr=struct.pack(">IIBBBBB",width,height,8,3,0,0,0)
    palette=bytes((15,30,45,230,220,210))
    pixels=(b"\0"+bytes((marker,))*width)*height
    return (signature+png_chunk(b"IHDR",ihdr)+png_chunk(b"PLTE",palette)
             +png_chunk(b"IDAT",zlib.compress(pixels))+png_chunk(b"IEND",b""))


class MapTilesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rings = pack.outlines()

    def test_limits_and_countries_match_the_app(self):
        limit = re.search(r"MAX_OFFLINE_REGION_TILES: Int = ([\d_]+)", (APP / "explore/map/OfflineRegionStore.kt").read_text())
        self.assertLessEqual(pack.MAX_TILES, int(limit.group(1).replace("_", "")))
        source = (APP / "map/WorldMapData.kt").read_text()
        for key in pack.SUBUNITS:
            self.assertIn(f'"{key}"', source)
            self.assertIn(key, self.rings)
        self.assertEqual([], [key for key in set(self.rings) - pack.SUBUNITS if not re.fullmatch(r"[A-Z]{3}|[A-Z_]+", key)])

    def test_small_countries_get_more_detail_than_large_ones(self):
        depth = {key: max(pack.base_plan(self.rings[key])) for key in ("VAT", "POL", "USA", "FJI")}
        self.assertEqual(depth["VAT"], pack.MAX_ZOOM)
        self.assertGreater(depth["POL"], depth["USA"])
        self.assertGreaterEqual(depth["USA"], 6)
        # Fiji lies on both sides of the date line; the ocean between must not be counted as land.
        self.assertGreater(depth["FJI"], 9)

    def test_plan_covers_the_country_without_gaps(self):
        plan = pack.base_plan(self.rings["POL"])
        for lon, lat in ((21.01, 52.23), (19.94, 50.06), (14.55, 53.43), (22.57, 51.25)):
            for z, tiles in plan.items():
                x, y = pack.project(lon, lat, z)
                self.assertIn((int(x), int(y)), tiles)

    def test_cities_stay_within_the_limit(self):
        plan = pack.base_plan(self.rings["POL"])
        base = max(plan)
        names = pack.city_plan(plan, [(f"City {i}", 400_000, 15 + i / 5, 51.5) for i in range(40)])
        self.assertTrue(0 < len(names) < 40)
        self.assertLessEqual(sum(map(len, plan.values())), pack.MAX_TILES)
        self.assertEqual(set(range(3, 14)), set(plan))
        self.assertGreater(pack.MAX_ZOOM, base)

    def test_runs_keep_the_order_the_app_expects(self):
        # The app's own test reads the same example: OfflineRegionPlanTest.headerSaysWhereEachTileStarts.
        self.assertEqual([[3, 2, 4, 5], [4, 5, 9, 9]], pack.runs_of({4: {(9, 5)}, 3: {(5, 2), (4, 2)}}))

    def test_index_is_what_the_app_bundles(self):
        with tempfile.TemporaryDirectory() as folder:
            folder=pathlib.Path(folder)
            tile=png_tile()
            pack.write_country(folder,"MCO","20261231",[[3,2,4,4]],[tile],[[3,1,len(tile)]],3,[])
            made=json.loads(pack.index(folder,expected=["MCO"],require_packs=True))
        bundled=json.loads((ROOT / "composeApp/src/commonMain/composeResources/files/map/offline_countries.json").read_text())
        self.assertEqual({"MCO"},set(made["countries"]))
        self.assertEqual(set(made),set(bundled))
        self.assertIsNone(made["baseUrl"])
        self.assertEqual(len(pack.supported_keys()),254)

    def test_style_is_valid_and_uses_only_openstreetmap_layers(self):
        for z in range(3, 15):
            root = ElementTree.fromstring(render.style_xml("world.pmtiles", z))
            layers = {p.text for p in root.iter("Parameter") if p.get("name") == "layer"}
            self.assertNotIn("landcover", layers)
            self.assertIn("places", layers)


class Response:
    def __init__(self,status,headers,data=b""):
        self.status=status
        self.headers=headers
        self.data=io.BytesIO(data)
    def read(self,n): return self.data.read(n)
    def __enter__(self): return self
    def __exit__(self,*args): return False


class GcsRangePackTest(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder=pathlib.Path(self.temp.name)
        self.png=png_tile()
        self.second=png_tile(1)
        pack.write_country(self.folder,"MCO","20261231",[[3,2,4,5]],[self.png,self.second],
                           [[3,2,len(self.png)+len(self.second)]],3,[])
        self.entry=json.loads((self.folder/"MCO.json").read_text())
        self.file=(self.folder/"MCO.pack").read_bytes()
        self.url="https://storage.googleapis.com/maps-example/countries/20261231/MCO.pack"

    def test_deterministic_pinned_pack_and_single_tile_corruption(self):
        pack.validate_pack(self.folder/"MCO.pack","MCO",self.entry)
        self.assertEqual(self.file[:4],b"TVP1")
        self.assertEqual(hashlib.sha256(self.file).hexdigest(),self.entry["packSha256"])
        head=json.loads(self.file[8:self.entry["head"]])
        self.assertEqual(head["hashes"],[hashlib.sha256(self.png).hexdigest(),hashlib.sha256(self.second).hexdigest()])
        (self.folder/"MCO.pack").write_bytes(self.file[:-1]+b"y")
        with self.assertRaisesRegex(ValueError,"Tile digest mismatch"):
            pack.validate_pack(self.folder/"MCO.pack","MCO",self.entry)

    def test_png_structure_and_bounded_decode_are_required_before_pinning(self):
        image=self.png
        self.assertTrue(pack._png(image))
        self.assertTrue(pack._png(self.second))
        header=image[:33]
        palette=image[33:51]
        end=png_chunk(b"IEND",b"")
        invalid = (
            image[:24], image[:-1], image+b"x",  # fake header, truncated, trailing bytes
            image[:29]+bytes((image[29]^1,))+image[30:],  # IHDR CRC
            header+header[8:]+image[33:],  # duplicate IHDR
            header+image[51:],  # indexed without palette
            image[:-12],  # no IEND
            header+palette+png_chunk(b"IDAT",b"not-zlib")+end,
            header+palette+png_chunk(b"IDAT",zlib.compress(b"\0"*270000))+end,
            header+palette+png_chunk(b"IDAT",zlib.compress((b"\x05"+bytes(512))*512))+end,
            header+palette+png_chunk(b"IDAT",zlib.compress(b"\0"*512))+end,
            header+palette+png_chunk(b"IDAT",zlib.compress((b"\0"+bytes(512))*512)+b"x")+end,
            header+palette+png_chunk(b"IDAT",b"")+png_chunk(b"tEXt",b"key\0value")+image[51:],
        )
        for candidate in invalid:
            with self.subTest(length=len(candidate)):
                self.assertFalse(pack._png(candidate))
                with self.assertRaisesRegex(ValueError,"Invalid country PNG"):
                    pack.write_country(self.folder,"SGP","20261231",[[3,2,4,4]],[candidate],
                                       [[3,1,len(candidate)]],3,[])

    def test_unpublished_dry_index_and_full_activation_gate(self):
        dry=json.loads(pack.index(self.folder,expected=["MCO"],require_packs=True))
        self.assertIsNone(dry["baseUrl"])
        self.assertIsNone(dry["approvedBucket"])
        with self.assertRaisesRegex(ValueError,"Missing or unexpected"):
            pack.index(self.folder,expected=["MCO","SGP"])
        with self.assertRaisesRegex(ValueError,"receipt missing"):
            pack.index(self.folder, self.url.rsplit("/",1)[0],"maps-example",["MCO"],require_publication=True)
        self.entry["published"]=True
        (self.folder/"MCO.json").write_text(json.dumps(self.entry))
        with self.assertRaisesRegex(ValueError,"noncanonical"):
            pack.index(self.folder,"https://storage.googleapis.com/maps-example/countries/20270101","maps-example",["MCO"],require_publication=True)
        with self.assertRaisesRegex(ValueError,"noncanonical"):
            pack.index(self.folder,"https://other.example/maps-example/countries/20261231","maps-example",["MCO"],require_publication=True)
        made=json.loads(pack.index(self.folder,self.url.rsplit("/",1)[0],"maps-example",["MCO"],require_publication=True))
        self.assertNotIn("published",made["countries"]["MCO"])
        self.assertNotIn("md5",made["countries"]["MCO"])

    def test_shard_budget_refuses_bytes_before_publication(self):
        with patch.object(pack,"MAX_SHARD_BYTES",len(self.file)-1):
            with self.assertRaisesRegex(ValueError,"Storage cap"):
                pack.index(self.folder,expected=["MCO"],require_packs=True,shard_budget=True)

    def response(self,url,method,headers=None):
        self.assertEqual(url,self.url)
        if method=="HEAD":
            return Response(200,{"Content-Length":str(len(self.file)),"x-goog-hash":"md5="+self.entry["md5"],
                                 "x-goog-meta-sha256":self.entry["packSha256"],"Cache-Control":publish.CACHE,"Content-Type":"application/octet-stream"})
        self.assertEqual(headers["Origin"],publish.ORIGIN)
        start,end=map(int,headers["Range"].removeprefix("bytes=").split("-"))
        body=self.file[start:end+1]
        return Response(206,{"Content-Length":str(len(body)),"Content-Range":f"bytes {start}-{end}/{len(self.file)}",
                            "Access-Control-Allow-Origin":"*","Access-Control-Expose-Headers":"Content-Range"},body)

    def test_range_cors_and_exact_digest_fail_closed(self):
        count=self.entry["head"]
        publish.verify_range(self.url,0,count-1,len(self.file),self.entry["headSha256"],self.response)
        for key,value in (("Content-Range","bytes 0-1/2"),("Access-Control-Allow-Origin","https://other.example"),
                          ("Access-Control-Expose-Headers","Content-Length")):
            def bad(url,method,headers):
                response=self.response(url,method,headers); response.headers[key]=value; return response
            with self.assertRaisesRegex(ValueError,"Range206/CORS"):
                publish.verify_range(self.url,0,count-1,len(self.file),self.entry["headSha256"],bad)
        with self.assertRaisesRegex(ValueError,"digest"):
            publish.verify_range(self.url,0,count-1,len(self.file),"f"*64,self.response)

    def test_preflight_is_metadata_only_and_rejects_missing_permissions_or_access(self):
        calls=[]
        permissions=["storage.objects.create","storage.objects.get","storage.objects.list"]
        def execute(argv,check,capture_output,text):
            self.assertEqual(argv,["gcloud","auth","print-access-token"])
            self.assertTrue(check and capture_output and text)
            calls.append(argv)
            return SimpleNamespace(stdout="synthetic-token\n")
        def request(url,method,headers=None):
            self.assertEqual(method,"GET")
            calls.append(url)
            if "/iam/testPermissions?" in url:
                self.assertEqual(headers,{"Authorization":"Bearer synthetic-token"})
                self.assertEqual(url,"https://storage.googleapis.com/storage/v1/b/maps-example/iam/testPermissions?"
                                     +"&".join("permissions="+p for p in ["storage.objects.create","storage.objects.get","storage.objects.list"]))
                return Response(200,{},json.dumps({"permissions":permissions}).encode())
            if "/storage/v1/" in url:
                self.assertEqual(headers,{"Authorization":"Bearer synthetic-token"})
                self.assertEqual(url,"https://storage.googleapis.com/storage/v1/b/maps-example/o?maxResults=1&prefix=__tripventory_preflight__%2F")
                return Response(200,{},b"{}")
            self.assertIsNone(headers)
            self.assertEqual(url,"https://storage.googleapis.com/maps-example?max-keys=1&prefix=__tripventory_preflight__%2F")
            return Response(200,{},b"<ListBucketResult/>")
        publish.preflight("maps-example",request,execute)
        self.assertEqual(len(calls),4)
        permissions.remove("storage.objects.create")
        with self.assertRaisesRegex(ValueError,"required object permissions"):
            publish.preflight("maps-example",request,execute)
        permissions.insert(0,"storage.objects.create")
        def denied(url,method,headers=None):
            if headers is None:
                raise urllib.error.HTTPError(url,403,"public access blocked",{},None)
            return request(url,method,headers)
        with self.assertRaises(urllib.error.HTTPError):
            publish.preflight("maps-example",denied,execute)
        def no_auth(*args,**kwargs):
            raise PermissionError("missing WIF")
        before=len(calls)
        with self.assertRaises(PermissionError):
            publish.preflight("maps-example",request,no_auth)
        self.assertEqual(len(calls),before)

    def test_existing_object_reused_only_when_exact_and_no_overwrite(self):
        asked=[]
        def execute(*args,**kw):
            self.fail("Existing immutable object must not be overwritten")
        def request(url,method,headers=None):
            asked.append((method,headers)); return self.response(url,method,headers)
        with patch.object(pack,"supported_keys",return_value=["MCO"]):
            publish.publish(self.folder,"maps-example","20261231","0/8",request,execute)
        self.assertEqual([x[0] for x in asked],["HEAD","HEAD","GET","GET"])
        self.assertTrue(json.loads((self.folder/"MCO.json").read_text())["published"])

    def test_new_object_atomic_create_only_and_missing_receipt_on_bad_range(self):
        calls=[]; exists=False
        def execute(argv,check,env):
            nonlocal exists
            self.assertTrue(check)
            self.assertIn("--if-generation-match=0",argv)
            self.assertEqual(env["CLOUDSDK_STORAGE_PARALLEL_COMPOSITE_UPLOAD_ENABLED"],"False")
            calls.append(argv); exists=True
        def request(url,method,headers=None):
            if not exists:
                raise urllib.error.HTTPError(url,404,"missing",{},None)
            result=self.response(url,method,headers)
            if method=="GET": result.status=200
            return result
        with patch.object(pack,"supported_keys",return_value=["MCO"]):
            with self.assertRaisesRegex(ValueError,"Range206/CORS"):
                publish.publish(self.folder,"maps-example","20261231","0/8",request,execute)
        self.assertEqual(len(calls),1)
        self.assertNotIn("published",json.loads((self.folder/"MCO.json").read_text()))

if __name__ == "__main__":
    unittest.main()
