import base64
import contextlib
import os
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
from unittest.mock import patch
import urllib.error
import urllib.parse
import xml.etree.ElementTree as ElementTree

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/map-tiles"))
import pack  # noqa: E402
import render  # noqa: E402
import publish  # noqa: E402
import check_oidc_claims as oidc  # noqa: E402

APP = ROOT / "composeApp/src/commonMain/kotlin/io/tripventory/compose"


def webp_tile(marker=0):
    """Two genuine synthetic solid-colour WebP frames from Mapnik 4.4.0."""
    encoded = (
        (
            "UklGRhACAABXRUJQVlA4IAQCAABQOgCdASoAAgACPtFosVMoJiSioAgBABoJaW7hd2EbQAnsA99snIe+2TkPfbJyHvtk5D32ych7"
            "7ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99s"
            "nIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2Tk"
            "PfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHv"
            "tk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32y"
            "ch77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ"
            "99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych6wAAP7/tUtutEEu4WUHTOBAAAAAAAAAAAAAAAAAAAAA"
            "AAAAAAAAAAAAAAA="
        ),
        (
            "UklGRk4CAABXRUJQVlA4IEICAAAQOwCdASoAAgACPtFosVMoJiSioAgBABoJaW7hd2EawsAAnsA99snIe+2TkPfbJyHvtm/YUVse"
            "+h+8Bvr/pbfjZE2Cch77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyP+eTkPfbJyHvtk5D32ych77ZOQ99snI"
            "e+2TkPfbJyHvtk5D32ych77ZQMvFych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbmX6e2TkPfbJyHvtk5D32"
            "ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych8B+l2vFych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkRA8nIe+2Tk"
            "PfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32yc4iLk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+"
            "2Yy09snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D34AgHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32yc"
            "h77ZOQ99snIfQvpdrxcnIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtkxAAP7/pZv/+Iv2W/rJo/+dtvcyxH5yZfEy"
            "ZfEyZfEyZfEyZfEyZfEyZfEyVIKABYgQBCilUBAEKKVQEAQopVAQBCilUBAEKKVQEAQopVAQBCilUBAEKKVQEAQopVAQAAAAAA=="
        ),
    )
    return base64.b64decode(encoded[marker])


class OidcDiagnosisTest(unittest.TestCase):
    def environment(self, **overrides):
        env = {
            "GITHUB_ACTIONS": "true", "GITHUB_REPOSITORY": oidc.REQUIRED["repository"],
            "GITHUB_REF": oidc.REQUIRED["ref"], "GITHUB_EVENT_NAME": oidc.REQUIRED["event_name"],
            "GITHUB_WORKFLOW_REF": oidc.REQUIRED["workflow_ref"], "MAP_TILES_WIF_PROVIDER": oidc.PROVIDER,
            "ACTIONS_ID_TOKEN_REQUEST_URL": "https://pipelines.actions.githubusercontent.com/token?api-version=2&audience=wrong",
            "ACTIONS_ID_TOKEN_REQUEST_TOKEN": "synthetic-request-secret",
        }
        return dict(env, **overrides)

    def test_exact_subject_formats_and_no_arbitrary_claim_values(self):
        for subject, expected in ((oidc.LEGACY_SUB, "legacy-exact"), (oidc.IMMUTABLE_SUB, "immutable-exact"), ("other-private-value", "other")):
            with self.subTest(expected=expected):
                result = oidc.summarize(dict(oidc.REQUIRED, sub=subject, private="private-claim"))
                self.assertEqual(expected, result.pop("sub_format"))
                self.assertEqual(set(oidc.REQUIRED), set(result))
                self.assertEqual({"match"}, set(result.values()))
                self.assertNotIn("private", json.dumps(result))
        self.assertEqual("missing", oidc.summarize({})["sub_format"])
        claims = dict(oidc.REQUIRED)
        del claims["environment"]
        claims["ref"] = "private-ref"
        result = oidc.summarize(claims)
        self.assertEqual("missing", result["environment"])
        self.assertEqual("mismatch", result["ref"])
        self.assertNotIn("private-ref", json.dumps(result))

    def test_fetch_pins_auth_v3_audience_and_reads_only_in_memory(self):
        claims = dict(oidc.REQUIRED, sub=oidc.IMMUTABLE_SUB)
        payload = base64.urlsafe_b64encode(json.dumps(claims).encode()).decode().rstrip("=")
        token = f"header.{payload}.signature"
        opener = SimpleNamespace(open=lambda request, timeout: self.assert_request(request, timeout, token))
        with patch.dict(os.environ, self.environment(), clear=True), patch.object(oidc.urllib.request, "build_opener", return_value=opener) as build:
            self.assertEqual(claims, oidc.fetch())
            self.assertIs(build.call_args.args[0], oidc.NoRedirect)

    def assert_request(self, request, timeout, token):
        parsed = urllib.parse.urlsplit(request.full_url)
        self.assertEqual("pipelines.actions.githubusercontent.com", parsed.hostname)
        self.assertEqual(["https://iam.googleapis.com/" + oidc.PROVIDER], urllib.parse.parse_qs(parsed.query)["audience"])
        self.assertEqual("Bearer synthetic-request-secret", request.get_header("Authorization"))
        self.assertEqual(15, timeout)
        return io.BytesIO(json.dumps({"value": token}).encode())

    def test_invalid_context_or_target_never_sends_request(self):
        invalid = [
            {"GITHUB_REF": "refs/heads/other"}, {"GITHUB_WORKFLOW_REF": "other-workflow"},
            {"GITHUB_EVENT_NAME": "pull_request"}, {"MAP_TILES_WIF_PROVIDER": "different-provider"},
            {"ACTIONS_ID_TOKEN_REQUEST_URL": "https://actions.githubusercontent.com.evil.example/token"},
            {"ACTIONS_ID_TOKEN_REQUEST_URL": "http://pipelines.actions.githubusercontent.com/token"},
            {"ACTIONS_ID_TOKEN_REQUEST_URL": "https://user@pipelines.actions.githubusercontent.com/token"},
            {"ACTIONS_ID_TOKEN_REQUEST_URL": "https://pipelines.actions.githubusercontent.com:8443/token"},
        ]
        for overrides in invalid:
            with self.subTest(overrides=overrides), patch.dict(os.environ, self.environment(**overrides), clear=True), patch.object(oidc.urllib.request, "build_opener") as build:
                with self.assertRaises(ValueError):
                    oidc.fetch()
                build.assert_not_called()
        self.assertIsNone(oidc.NoRedirect().redirect_request(None, None, 302, "", {}, "https://other.example"))

    def test_failure_logs_only_static_message_and_does_not_log_raw_token(self):
        stdout, stderr = io.StringIO(), io.StringIO()
        with patch.object(oidc, "fetch", side_effect=ValueError("synthetic-secret-jwt")), contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            self.assertEqual(1, oidc.main())
        self.assertEqual("", stdout.getvalue())
        self.assertNotIn("synthetic-secret-jwt", stderr.getvalue())
        self.assertIn("no credentials or claims logged", stderr.getvalue())

    def test_diagnosis_job_excludes_publication_render_and_index(self):
        workflow = (ROOT / ".github/workflows/map-tiles.yml").read_text()
        diagnosis, remainder = workflow.split("  oidc-diagnosis:\n", 1)[1].split("  publication-preflight:\n", 1)
        self.assertIn("inputs.diagnose_only", diagnosis)
        self.assertIn("github.ref == 'refs/heads/main'", diagnosis)
        self.assertIn('[[ "$PUBLISH" == false && "$BUCKET_VERIFIED" == false && -z "$COUNTRIES" ]]', diagnosis)
        self.assertIn("persist-credentials: false", diagnosis)
        for forbidden in ("google-github-actions", "upload-artifact", "pack.py", "publish.py", "gcloud"):
            self.assertNotIn(forbidden, diagnosis)
        jobs = dict(re.findall(r"^  ([a-z-]+):\n(.*?)(?=^  [a-z-]+:\n|\Z)", remainder, re.M | re.S))
        # Every work lane rejects diagnosis. The first split job has no name header.
        preflight = remainder.split("  draw:\n", 1)[0]
        self.assertIn("!inputs.diagnose_only", preflight)
        self.assertTrue(jobs)
        for name, block in jobs.items():
            self.assertIn("!inputs.diagnose_only", block, name)
        self.assertIn("needs.publication-preflight.result == 'success'", remainder)
        self.assertIn("needs.draw.result == 'success'", remainder)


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
            tile=webp_tile()
            pack.write_country(folder,"MCO","20261231",[[3,2,4,4]],[tile],[[3,1,len(tile)]],3,[])
            with patch.object(render,"require_decodable_tile") as decoder:
                made=json.loads(pack.index(folder,expected=["MCO"],require_packs=True))
                decoder.assert_called_once_with(tile)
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
        self.first=webp_tile()
        self.second=webp_tile(1)
        # Ordinary catalogue CI has no Mapnik binary. The actual codec integration
        # test runs with the pinned Mapnik in the map workflow before any draw.
        self.decoder = self.enterContext(patch.object(render,"require_decodable_tile"))
        pack.write_country(self.folder,"MCO","20261231",[[3,2,4,5]],[self.first,self.second],
                           [[3,2,len(self.first)+len(self.second)]],3,[])
        self.entry=json.loads((self.folder/"MCO.json").read_text())
        self.file=(self.folder/"MCO.pack").read_bytes()
        self.url="https://storage.googleapis.com/maps-example/countries/20261231/MCO.pack"

    def test_deterministic_pinned_pack_and_single_tile_corruption(self):
        pack.validate_pack(self.folder/"MCO.pack","MCO",self.entry)
        self.assertEqual([call.args[0] for call in self.decoder.call_args_list],[self.first,self.second])
        self.assertEqual(self.file[:4],b"TVP1")
        self.assertEqual(hashlib.sha256(self.file).hexdigest(),self.entry["packSha256"])
        head=json.loads(self.file[8:self.entry["head"]])
        self.assertEqual(head["hashes"],[hashlib.sha256(self.first).hexdigest(),hashlib.sha256(self.second).hexdigest()])
        (self.folder/"MCO.pack").write_bytes(self.file[:-1]+b"y")
        with self.assertRaisesRegex(ValueError,"Tile digest mismatch"):
            pack.validate_pack(self.folder/"MCO.pack","MCO",self.entry)

    def test_only_one_whole_lossy_image_is_pinned(self):
        image=self.first
        self.assertTrue(pack._webp(image))
        def changed(at,value): return image[:at]+value+image[at+len(value):]
        invalid = (
            image[:24], image[:-1], image+b"x",  # truncated, trailing bytes
            b"\x89PNG\r\n\x1a\n"+bytes(60),
            changed(12,b"VP8L"), changed(12,b"VP8X"),  # lossless, or with alpha, animation or metadata
            changed(16,struct.pack("<I",12)),  # frame shorter than its container
            changed(20,bytes((image[20]|1,))),  # not a key frame
            changed(20,bytes((image[20]&~16,))),  # hidden frame
            changed(20,b"\xf0\xff\xff"),  # first partition longer than the frame
            changed(23,b"\0"), changed(26,struct.pack("<H",256)), changed(28,struct.pack("<H",512|1<<14)),
        )
        for candidate in invalid:
            with self.subTest(candidate=candidate[:32]):
                self.assertFalse(pack._webp(candidate))
                with self.assertRaisesRegex(ValueError,"Invalid country image"):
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

    def test_decoder_failure_prevents_any_public_request_or_upload(self):
        def reject_second(data):
            if data == self.second:
                raise ValueError("Unreadable WebP image")
        self.decoder.side_effect = reject_second
        with patch.object(pack,"supported_keys",return_value=["MCO"]), \
                patch.object(publish,"public_exists") as request, patch.object(publish.subprocess,"run") as upload:
            with self.assertRaisesRegex(ValueError,"Unreadable WebP image"):
                publish.publish(self.folder,"maps-example","20261231","0/8",
                                request=request,execute=upload)
            request.assert_not_called()
            upload.assert_not_called()
        self.assertEqual([call.args[0] for call in self.decoder.call_args_list],[self.first,self.second])
        self.assertNotIn("published",json.loads((self.folder/"MCO.json").read_text()))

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
