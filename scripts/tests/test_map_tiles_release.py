"""Synthetic GitHub metadata and exact Range transport; no credentials, GitHub or GCS calls."""
import datetime
import hashlib
from http.client import HTTPMessage
import json
import os
import pathlib
import shutil
import tempfile
import unittest
import urllib.error
import urllib.parse
import uuid
from unittest.mock import patch

from test_map_tiles import ROOT, Response, webp_tile, pack, render
import publish_release as release

EDITION = "20261231"
SHA = "b" * 40
PRIOR = "a" * 40
FINGERPRINT = "c" * 64


class FakeGithub:
    def __init__(self):
        self.release = None
        self.assets = {}
        self.files = {}
        self.mutations = []
        self.dry = True
        self.ancestor = True
        self.latest = None
        self.tag_sha = None
        self.downloads = 0
        self.redirect_keys = {}

    def call(self, suffix, method="GET", body=None, missing=False):
        path, _, query = suffix.partition("?")
        page = int(urllib.parse.parse_qs(query).get("page", ["1"])[0])
        def slice_(items):
            return list(items)[(page-1)*100:page*100]
        if method == "POST" and path == "/releases":
            self.mutations.append(("create", body.copy()))
            assert self.release is None
            assert body["draft"] is True and body["prerelease"] is True and body["make_latest"] == "false"
            self.release = dict(body, id=42)
            return self.release.copy()
        if method == "PATCH" and path == "/releases/42":
            if "draft" in body:
                self.mutations.append(("publish", body.copy()))
                assert body == {"draft": False, "prerelease": True, "make_latest": "false"}
                self.tag_sha = self.release["target_commitish"]
            else:
                self.mutations.append(("classify", body.copy()))
                assert body == {"prerelease": True, "make_latest": "false"}
                assert not self.release["draft"] and not self.release["prerelease"]
            self.release.update(body)
            return self.release.copy()
        assert method == "GET", (method, path)
        if path == "/actions/workflows/map-tiles.yml/runs":
            return {"workflow_runs": slice_([{"id": 17, "head_sha": PRIOR, "head_branch": "main",
                "event": "workflow_dispatch", "conclusion": "success"}])}
        if path == "/actions/runs/17/artifacts":
            return {"artifacts": slice_([{"name": f"map-tiles-dry-run-{EDITION}-{FINGERPRINT}" if self.dry else "wrong",
                "expired": False, "size_in_bytes": 899}])}
        if path == f"/compare/{PRIOR}...{SHA}":
            return {"status": "ahead" if self.ancestor else "diverged",
                    "merge_base_commit": {"sha": PRIOR if self.ancestor else "e"*40}}
        if path == f"/releases/tags/{release.tag(EDITION)}":
            return self.release.copy() if self.release and not self.release["draft"] else None
        if path == "/releases":
            return slice_([self.release.copy()] if self.release else [])
        if path == f"/git/ref/tags/{release.tag(EDITION)}":
            return {"ref": f"refs/tags/{release.tag(EDITION)}", "object": {"type": "commit", "sha": self.tag_sha}} if self.tag_sha else None
        if path == "/releases/latest":
            if self.latest is not None:
                return {"tag_name": self.latest, "id": 99, "prerelease": False}
            if self.release and not self.release["draft"] and not self.release["prerelease"]:
                # GitHub returns the only stable release even with make_latest=false.
                return self.release.copy()
            return None
        if path == "/releases/42/assets":
            return slice_([dict(v, download_count=self.downloads) for v in self.assets.values()])
        if path.startswith("/releases/assets/"):
            asset_id = int(path.rsplit("/",1)[1])
            return next(v.copy() for v in self.assets.values() if v["id"] == asset_id)
        raise AssertionError(path)

    def upload(self, release_id, key, path):
        assert release_id == 42 and self.release["draft"]
        assert key not in self.assets
        self.mutations.append(("upload", key))
        self.files[key] = path.read_bytes()
        self.assets[key] = {"id": len(self.assets)+100, "name": key+".pack", "state": "uploaded",
                            "size": len(self.files[key]), "digest": "sha256:"+hashlib.sha256(self.files[key]).hexdigest()}
        return self.assets[key].copy()

    def public(self, url, method, headers):
        assert not self.release["draft"]
        assert method == "GET" and set(headers) == {"Range","Accept-Encoding"}
        assert headers["Accept-Encoding"] == "identity"
        if url.startswith(release.DOWNLOAD):
            key = urllib.parse.urlsplit(url).path.rsplit("/", 1)[1].removesuffix(".pack")
            # Exact production asset path, opaque signed query and no auth.
            path = "/github-production-release-asset/123/" + str(uuid.uuid5(uuid.NAMESPACE_URL,key))
            self.redirect_keys[path] = key
            raise urllib.error.HTTPError(url, 302, "redirect", {
                "Location": f"https://release-assets.githubusercontent.com{path}?sig=synthetic-secret"
            }, None)
        parsed = urllib.parse.urlsplit(url)
        assert parsed.hostname == "release-assets.githubusercontent.com"
        key = self.redirect_keys[parsed.path]
        start, end = map(int, headers["Range"].removeprefix("bytes=").split("-"))
        full = self.files[key]
        self.downloads += 1
        return Response(206, {"Content-Range": f"bytes {start}-{end}/{len(full)}",
                              "Content-Length": str(end-start+1)}, full[start:end+1])


class ReleasePublicationTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = pathlib.Path(self.temp.name)
        self.api = FakeGithub()
        self.tile = webp_tile()
        self.enterContext(patch.object(render, "require_decodable_tile"))

    def admit(self):
        return release.preflight(self.api, EDITION, SHA, FINGERPRINT, today=datetime.date(2027,1,2))

    def make_shard(self, i):
        folder = self.folder/f"packs-{i}"
        folder.mkdir(exist_ok=True)
        for key in release.shard_keys(f"{i}/8"):
            pack.write_country(folder,key,EDITION,[[3,2,4,4]],[self.tile],[[3,1,len(self.tile)]],3,[])
        return folder

    def all_shards(self):
        self.admit()
        receipts = self.folder/"receipts"
        receipts.mkdir()
        for i in range(8):
            folder = self.make_shard(i)
            release.upload_shard(self.api,folder,EDITION,SHA,f"{i}/8")
            dest = receipts/f"github-index-{i}"
            dest.mkdir()
            for meta in folder.glob("*.json"):
                shutil.copyfile(meta,dest/meta.name)
        return receipts

    def test_dry_context_and_input_mismatch_never_authorize_mutation(self):
        env = {"GITHUB_ACTIONS":"true","GITHUB_REPOSITORY":release.REPO,"GITHUB_REF":"refs/heads/main",
               "GITHUB_EVENT_NAME":"workflow_dispatch","GITHUB_WORKFLOW_REF":f"{release.REPO}/{release.WORKFLOW}@refs/heads/main",
               "GITHUB_SHA":SHA,"GH_TOKEN":"synthetic","PUBLISH":"true","HOSTING":"github-release","COUNTRIES":""}
        self.assertEqual((SHA,"synthetic"),release.workflow_context(env))
        for key,value in (("PUBLISH","false"),("HOSTING","gcs"),("COUNTRIES","MCO SGP"),
                          ("GITHUB_REF","refs/heads/other"),("GITHUB_EVENT_NAME","pull_request")):
            with self.subTest(key=key), self.assertRaises(release.PublicationError):
                release.workflow_context(dict(env,**{key:value}))
        self.api.dry = False
        with self.assertRaisesRegex(release.PublicationError,"dry run"):
            self.admit()
        self.assertEqual([],self.api.mutations)
        self.api.dry = True
        self.api.ancestor = False
        with self.assertRaisesRegex(release.PublicationError,"dry run"):
            self.admit()
        self.assertEqual([],self.api.mutations)
        with self.assertRaisesRegex(release.PublicationError,"not fresh"):
            release.preflight(self.api,EDITION,SHA,FINGERPRINT,today=datetime.date(2027,1,9))
        self.assertEqual([],self.api.mutations)

    def test_relay_country_registry_is_exact_derived_world_inventory(self):
        keys=sorted(pack.supported_keys())
        self.assertEqual(254,len(keys))
        self.assertEqual(254,len(set(keys)))
        self.assertEqual(("\n".join(keys)+"\n").encode(),(ROOT/"scripts/map-tiles/relay_country_keys.txt").read_bytes())
        self.assertIn("scripts/map-tiles",release.FINGERPRINT_PATHS)

    def test_fingerprint_is_for_exact_checkout_and_all_generator_inputs(self):
        rows = b"".join(f"100644 blob {'e'*40}\t{p}\0".encode() for p in release.FINGERPRINT_PATHS)
        def command(args):
            return (SHA+"\n").encode() if "rev-parse" in args else rows
        self.assertEqual(hashlib.sha256(rows).hexdigest(),release.source_fingerprint(SHA,command))
        with self.assertRaisesRegex(release.PublicationError,"Checkout"):
            release.source_fingerprint(PRIOR,command)
        with self.assertRaisesRegex(release.PublicationError,"Incomplete"):
            release.source_fingerprint(SHA,lambda args: (SHA+"\n").encode() if "rev-parse" in args else rows.split(b"\0",1)[0]+b"\0")

    def test_reserved_tag_or_wrong_release_never_repurposed(self):
        self.api.tag_sha = SHA
        with self.assertRaisesRegex(release.PublicationError,"Reserved"):
            self.admit()
        self.assertEqual([],self.api.mutations)
        self.api.tag_sha = None
        self.admit()
        self.api.release["target_commitish"] = PRIOR
        with self.assertRaisesRegex(release.PublicationError,"Unexpected release"):
            self.admit()
        self.assertEqual(1,len(self.api.mutations))

    def test_local_validation_then_exact_reuse_no_clobber(self):
        self.admit()
        folder = self.make_shard(0)
        release.upload_shard(self.api,folder,EDITION,SHA,"0/8")
        count = len(self.api.mutations)
        release.upload_shard(self.api,folder,EDITION,SHA,"0/8")
        self.assertEqual(count,len(self.api.mutations))
        key = release.shard_keys("0/8")[0]
        self.api.assets[key]["digest"] = "sha256:"+"0"*64
        with self.assertRaisesRegex(release.PublicationError,"immutable pack"):
            release.upload_shard(self.api,folder,EDITION,SHA,"0/8")
        self.assertEqual(count,len(self.api.mutations))
        self.api.assets[key]["digest"] = "sha256:"+hashlib.sha256(self.api.files[key]).hexdigest()
        (folder/f"{key}.pack").write_bytes(b"wrong")
        with self.assertRaisesRegex(ValueError,"length mismatch"):
            release.upload_shard(self.api,folder,EDITION,SHA,"0/8")
        self.assertEqual(count,len(self.api.mutations))

    def test_shard_cap_and_duplicate_asset_ids_fail_before_mutation(self):
        self.admit()
        folder = self.make_shard(0)
        with patch.object(pack,"MAX_SHARD_BYTES",1), self.assertRaisesRegex(ValueError,"Storage cap"):
            release.upload_shard(self.api,folder,EDITION,SHA,"0/8")
        self.assertEqual(1,len(self.api.mutations))
        release.upload_shard(self.api,folder,EDITION,SHA,"0/8")
        keys = release.shard_keys("0/8")
        self.api.assets[keys[1]]["id"] = self.api.assets[keys[0]]["id"]
        with self.assertRaisesRegex(release.PublicationError,"duplicate"):
            release.upload_shard(self.api,folder,EDITION,SHA,"0/8")

    def test_full_254_roster_publishes_nonlatest_after_validation_and_verifies_real_byte_ranges(self):
        receipts = self.all_shards()
        self.assertTrue(self.api.release["draft"])
        self.assertEqual(255,len(self.api.mutations)) # one draft, 254 create-only packs
        output = json.loads(release.finalize(self.api,receipts,self.folder/"verified",EDITION,SHA,self.api.public))
        self.assertFalse(self.api.release["draft"])
        self.assertIsNone(self.api.call("/releases/latest", missing=True))
        self.assertEqual(("publish",{"draft":False,"prerelease":True,"make_latest":"false"}),self.api.mutations[-1])
        self.assertEqual(508,self.api.downloads)
        self.assertEqual("github-release-proxy",output["hosting"])
        self.assertIsNone(output["approvedBucket"])
        self.assertEqual(f"https://tripventory.app/api/v1/offline-maps/countries/{EDITION}",output["baseUrl"])
        self.assertEqual(set(pack.supported_keys()),set(output["countries"]))
        for key,entry in output["countries"].items():
            self.assertEqual(hashlib.sha256(self.api.files[key]).hexdigest(),entry["packSha256"])
            self.assertNotIn("githubAsset",entry)
            self.assertNotIn("githubReleaseReceipt",entry)
            self.assertNotIn("firstTileSha256",entry)
        self.assertIn("© OpenStreetMap contributors",self.api.release["body"])
        self.assertIn("https://www.openstreetmap.org/copyright",self.api.release["body"])
        # Released edition rerun is verification only, never re-upload/publish.
        result = release.finalize(self.api,receipts,self.folder/"verified-again",EDITION,SHA,self.api.public)
        self.assertEqual(output,json.loads(result))
        self.assertEqual(256,len(self.api.mutations))

    def make_legacy_public(self):
        receipts = self.all_shards()
        self.api.release.update(draft=False, prerelease=False)
        self.api.tag_sha = SHA
        self.assertEqual(self.api.release["id"], self.api.call("/releases/latest")["id"])
        self.enterContext(patch.object(release, "RECOVERY_EDITION", EDITION))
        self.enterContext(patch.object(release, "RECOVERY_SHA", SHA))
        return receipts

    def test_sole_stable_release_recovery_classifies_only_after_all_public_ranges_and_never_reuploads(self):
        receipts = self.make_legacy_public()
        prior_assets = self.api.assets.copy()
        count = len(self.api.mutations)
        call = self.api.call
        def observed(suffix, method="GET", body=None, missing=False):
            if method == "PATCH":
                self.assertEqual(508, self.api.downloads)
                self.assertEqual(prior_assets, self.api.assets)
                self.assertEqual(SHA, self.api.tag_sha)
            return call(suffix, method, body, missing)
        with patch.object(self.api, "call", observed):
            output = release.finalize(self.api, receipts, self.folder/"recovered", EDITION, SHA, self.api.public, recovery=True)
        self.assertEqual(count+1, len(self.api.mutations))
        self.assertEqual(("classify", {"prerelease": True, "make_latest": "false"}), self.api.mutations[-1])
        self.assertIsNone(self.api.call("/releases/latest", missing=True))
        self.assertEqual(prior_assets, self.api.assets)
        self.assertEqual(output, release.finalize(self.api, receipts, self.folder/"again", EDITION, SHA, self.api.public, recovery=True))
        self.assertEqual(count+1, len(self.api.mutations))

    def test_recovery_rejects_wrong_draft_tag_latest_asset_receipt_and_public_bytes_without_mutation(self):
        receipts = self.make_legacy_public()
        count = len(self.api.mutations)
        for target, key, bad in ((self.api.release, "draft", True),
                                 (self.api.release, "target_commitish", PRIOR),
                                 (self.api.release, "name", "Unexpected title")):
            old = target[key]; target[key] = bad
            with self.assertRaises(release.PublicationError):
                release.finalize(self.api, receipts, self.folder/"recovered", EDITION, SHA, self.api.public, recovery=True)
            target[key] = old
        self.api.tag_sha = PRIOR
        with self.assertRaisesRegex(release.PublicationError, "Reserved"):
            release.finalize(self.api, receipts, self.folder/"recovered", EDITION, SHA, self.api.public, recovery=True)
        self.api.tag_sha = SHA
        self.api.latest = "real-stable"
        with self.assertRaisesRegex(release.PublicationError, "latest"):
            release.finalize(self.api, receipts, self.folder/"recovered", EDITION, SHA, self.api.public, recovery=True)
        self.api.latest = None
        key=release.shard_keys("0/8")[0]; item=self.api.assets[key]
        old=item["digest"]; item["digest"]="sha256:"+"0"*64
        with self.assertRaisesRegex(release.PublicationError, "immutable pack"):
            release.finalize(self.api, receipts, self.folder/"recovered", EDITION, SHA, self.api.public, recovery=True)
        item["digest"]=old
        file=receipts/"github-index-0"/f"{key}.json"; original=file.read_text()
        wrong=json.loads(original); wrong["githubAsset"]["assetId"]+=1; file.write_text(json.dumps(wrong))
        with self.assertRaisesRegex(release.PublicationError, "receipt"):
            release.finalize(self.api, receipts, self.folder/"recovered", EDITION, SHA, self.api.public, recovery=True)
        file.write_text(original)
        def invalid(*args):
            response=self.api.public(*args); response.status=200; return response
        with self.assertRaisesRegex(release.PublicationError, "Range206"):
            release.finalize(self.api, receipts, self.folder/"recovered", EDITION, SHA, invalid, recovery=True)
        self.assertEqual(count,len(self.api.mutations))
        self.assertFalse((self.folder/"recovered").exists())
        with self.assertRaisesRegex(release.PublicationError, "Unexpected release"):
            release.finalize(self.api, receipts, self.folder/"ordinary", EDITION, SHA, self.api.public)

    def test_recovery_receipt_bytes_are_pinned_independently_of_download_action(self):
        receipts=self.all_shards()
        pins={f"github-index-{i}":release.receipt_digest(receipts/f"github-index-{i}") for i in range(8)}
        with patch.object(release,"RECOVERY_RECEIPTS",pins):
            release.prove_recovery_receipts(receipts)
            file=next((receipts/"github-index-0").glob("*.json"))
            file.write_bytes(file.read_bytes()+b" ")
            with self.assertRaisesRegex(release.PublicationError,"receipt bytes differ"):
                release.prove_recovery_receipts(receipts)

    def test_one_shot_source_admits_only_exact_original_run_jobs_and_unexpired_artifacts(self):
        run = {"id":release.RECOVERY_RUN, "workflow_id":release.RECOVERY_WORKFLOW_ID,
               "path":release.WORKFLOW, "event":"workflow_dispatch", "head_branch":"main",
               "head_sha":release.RECOVERY_SHA,"status":"completed","conclusion":"failure","run_attempt":1,
               "repository":{"id":release.RECOVERY_REPO_ID},"head_repository":{"id":release.RECOVERY_REPO_ID}}
        jobs=[{"name":n,"id":i,"conclusion":c,"status":"completed","head_sha":release.RECOVERY_SHA}
              for n,(i,c) in release.RECOVERY_JOBS.items()]
        prior={"id":release.RECOVERY_RUN,"repository_id":release.RECOVERY_REPO_ID,"head_repository_id":release.RECOVERY_REPO_ID,
               "head_branch":"main","head_sha":release.RECOVERY_SHA}
        artifacts=[{"name":n,"id":i,"size_in_bytes":z,"digest":d,"expired":False,"workflow_run":prior.copy()}
                   for n,(i,z,d) in release.RECOVERY_ARTIFACTS.items()]
        relation={"status":"ahead","merge_base_commit":{"sha":release.RECOVERY_SHA}}
        def api(suffix, method="GET", body=None, missing=False):
            self.assertEqual("GET",method)
            path=suffix.partition("?")[0]
            return {f"/actions/runs/{release.RECOVERY_RUN}":run,
                    f"/actions/runs/{release.RECOVERY_RUN}/jobs":{"jobs":jobs},
                    f"/actions/runs/{release.RECOVERY_RUN}/artifacts":{"artifacts":artifacts},
                    f"/compare/{release.RECOVERY_SHA}...{SHA}":relation}[path]
        with patch.object(self.api,"call",api):
            release.prove_recovery_source(self.api, release.RECOVERY_EDITION, SHA)
            for target,key,bad in ((run,"id",1),(run,"path","other.yml"),(run,"event","push"),(run,"head_branch","other"),
               (run,"head_sha",PRIOR),(run,"conclusion","success"),(run,"run_attempt",2),(run,"repository",{"id":0}),
               (relation,"status","diverged"),(jobs[0],"conclusion","cancelled"),(jobs[0],"id",1),
               (artifacts[0],"expired",True),(artifacts[0],"digest","sha256:"+"0"*64),(artifacts[0],"id",1),
               (artifacts[0],"workflow_run",dict(prior,head_sha=PRIOR))):
                old=target[key]; target[key]=bad
                with self.subTest(key=key), self.assertRaises(release.PublicationError):
                    release.prove_recovery_source(self.api, release.RECOVERY_EDITION, SHA)
                target[key]=old
            with self.assertRaises(release.PublicationError):
                release.prove_recovery_source(self.api, EDITION, SHA)

    def test_missing_extra_mismatch_and_budget_never_publish(self):
        receipts=self.all_shards()
        key=release.shard_keys("0/8")[0]
        file=receipts/"github-index-0"/f"{key}.json"
        original=file.read_text()
        file.unlink()
        with self.assertRaisesRegex(ValueError,"Missing or unexpected"):
            release.finalize(self.api,receipts,self.folder/"verified",EDITION,SHA,self.api.public)
        file.write_text(original)
        bad=json.loads(original);bad["githubAsset"]["assetId"]+=1;file.write_text(json.dumps(bad))
        with self.assertRaisesRegex(release.PublicationError,"receipt"):
            release.finalize(self.api,receipts,self.folder/"verified",EDITION,SHA,self.api.public)
        file.write_text(original)
        self.api.assets["extra"]=dict(self.api.assets[key],id=9999,name="EXTRA.pack")
        with self.assertRaisesRegex(release.PublicationError,"Unexpected"):
            release.finalize(self.api,receipts,self.folder/"verified",EDITION,SHA,self.api.public)
        del self.api.assets["extra"]
        with patch.object(pack,"MAX_EDITION_BYTES",1), self.assertRaisesRegex(release.PublicationError,"budget"):
            release.finalize(self.api,receipts,self.folder/"verified",EDITION,SHA,self.api.public)
        self.assertTrue(self.api.release["draft"])
        self.assertEqual(255,len(self.api.mutations))
        self.assertFalse((self.folder/"verified").exists())

    def test_country_cap_is_strict_for_preupload_server_metadata_and_final_index(self):
        self.assertEqual(64*1024*1024,pack.MAX_GITHUB_PACK_BYTES)
        self.admit()
        key=release.shard_keys("0/8")[0]
        folder=self.make_shard(0)
        exact=(folder/f"{key}.pack").stat().st_size
        # At cap is rejected (strictly less), not merely above it. Real TVP1 bytes
        # still validate; use a tiny test cap rather than allocate 64 MiB.
        with patch.object(pack,"MAX_GITHUB_PACK_BYTES",exact), self.assertRaisesRegex(release.PublicationError,"strict relay cap"):
            release.upload_shard(self.api,folder,EDITION,SHA,"0/8")
        self.assertEqual(1,len(self.api.mutations))
        self.api.assets[key]={"id":100,"name":key+".pack","state":"uploaded",
                              "size":64*1024*1024,"digest":"sha256:"+"a"*64}
        with self.assertRaisesRegex(release.PublicationError,"strict relay cap"):
            self.admit()
        self.assertEqual(1,len(self.api.mutations))
        del self.api.assets[key]
        shutil.rmtree(folder)
        receipts=self.all_shards()
        with patch.object(pack,"MAX_GITHUB_PACK_BYTES",exact), self.assertRaisesRegex(release.PublicationError,"strict relay cap"):
            release.finalize(self.api,receipts,self.folder/"verified",EDITION,SHA,self.api.public)
        self.assertTrue(self.api.release["draft"])
        output=release.finalize(self.api,receipts,self.folder/"verified",EDITION,SHA,self.api.public)
        self.assertIn('"hosting":"github-release-proxy"',output)
        with patch.object(pack,"MAX_GITHUB_PACK_BYTES",exact), self.assertRaisesRegex(ValueError,"strict relay cap"):
            pack.index(self.folder/"verified",f"{pack.GITHUB_RELEASE_BASE}/{EDITION}",None,pack.supported_keys(),
                       require_publication=True,hosting=pack.GITHUB_RELEASE_HOSTING)
        # Exact legacy GCS index semantics are not subject to the new relay cap.
        with patch.object(pack,"MAX_GITHUB_PACK_BYTES",1):
            self.assertIsNone(json.loads(pack.index(folder,expected=release.shard_keys("0/8")))["baseUrl"])

    def test_preexisting_draft_shard_over_budget_blocks_before_any_upload(self):
        self.admit()
        # Each country stays below the relay cap, but together they exceed this shard.
        for i,key in enumerate(release.shard_keys("0/8")[:13]):
            self.api.assets[key] = {"id":100+i,"name":key+".pack","state":"uploaded",
                                    "size":60*1024*1024,"digest":"sha256:"+"a"*64}
        with self.assertRaisesRegex(release.PublicationError,"shard exceeds"):
            self.admit()
        self.assertEqual(1,len(self.api.mutations))

    def test_first_tile_receipt_cannot_claim_an_arbitrary_prefix(self):
        receipts=self.all_shards()
        key=release.shard_keys("0/8")[0]
        file=receipts/"github-index-0"/f"{key}.json"
        entry=json.loads(file.read_text())
        first=self.api.files[key][entry["head"]:entry["head"]+1]
        entry.update(firstTileBytes=1,firstTileSha256=hashlib.sha256(first).hexdigest())
        file.write_text(json.dumps(entry))
        with self.assertRaisesRegex(release.PublicationError,"first tile receipt differs"):
            release.finalize(self.api,receipts,self.folder/"verified",EDITION,SHA,self.api.public)
        self.assertFalse((self.folder/"verified").exists())

    def test_bad_public_range_no_activation_even_after_complete_release(self):
        receipts=self.all_shards()
        def wrong(url,method,headers):
            response=self.api.public(url,method,headers)
            response.status=200
            return response
        with self.assertRaisesRegex(release.PublicationError,"Range206"):
            release.finalize(self.api,receipts,self.folder/"verified",EDITION,SHA,wrong)
        self.assertFalse(self.api.release["draft"])
        self.assertFalse((self.folder/"verified").exists())
        self.assertEqual(256,len(self.api.mutations))

    def test_redirect_is_exact_host_and_production_path_one_hop_no_credentials_or_signed_url_logged(self):
        calls=[]
        good="/github-production-release-asset/123/12345678-1234-1234-1234-123456789abc"
        bad = [
            "https://release-assets.githubusercontent.com.evil.example"+good,
            "https://evil@release-assets.githubusercontent.com"+good,
            "https://release-assets.githubusercontent.com:443"+good,
            "http://release-assets.githubusercontent.com"+good,
            "https://release-assets.githubusercontent.com/a",
            "https://release-assets.githubusercontent.com/github-production-release-asset/123/12345678",
            "https://release-assets.githubusercontent.com/github-production-release-asset/%2e%2e/12345678-1234-1234-1234-123456789abc",
            "https://release-assets.githubusercontent.com"+good+"/extra",
            "https://release-assets.githubusercontent.com"+good+"#fragment",
            "https://release-assets.githubusercontent.com"+good+"#",
            " https://release-assets.githubusercontent.com"+good,
            "https://release-assets.githubusercontent.com"+good+"?x=bad\tvalue",
        ]
        for location in bad:
            def hostile(url,method,headers):
                calls.append(url)
                raise urllib.error.HTTPError(url,302,"redirect",{"Location":location},None)
            with self.subTest(location=location), self.assertRaisesRegex(release.PublicationError,"Unapproved"):
                release.anonymous_range(EDITION,"MCO",0,0,4,hashlib.sha256(b"x").hexdigest(),hostile)
        self.assertEqual(len(bad),len(calls))
        def double(url,method,headers):
            calls.append(url)
            self.assertNotIn("Authorization",headers)
            raise urllib.error.HTTPError(url,302,"redirect",{"Location":"https://release-assets.githubusercontent.com"+good+"?secret=hidden"},None)
        with self.assertRaisesRegex(release.PublicationError,"Anonymous asset HTTP 302") as error:
            release.anonymous_range(EDITION,"MCO",0,0,4,hashlib.sha256(b"x").hexdigest(),double)
        self.assertNotIn("hidden",str(error.exception))
        self.assertEqual(len(bad)+2,len(calls))

    def test_range_response_requires_singleton_raw_wire_headers_before_reading_body(self):
        digest=hashlib.sha256(b"x").hexdigest()
        def headers(*fields):
            message=HTTPMessage()
            for name,value in fields:
                message.add_header(name,value)
            return message
        accepted=[
            headers(("Content-Range","bytes 0-0/4"),("Content-Length","1")),
            headers(("content-range","bytes 0-0/4"),("Content-Length","1"),("content-encoding","IDENTITY")),
        ]
        for message in accepted:
            self.assertEqual(b"x",release.anonymous_range(EDITION,"MCO",0,0,4,digest,
                lambda *_: Response(206,message,b"x")))
        valid=[("Content-Range","bytes 0-0/4"),("Content-Length","1")]
        rejected=[
            headers(*valid,("content-range","bytes 0-0/4")),
            headers(*valid,("Content-Range","bytes 1-1/4")),
            headers(*valid,("content-length","1")),
            headers(*valid,("Content-Length","2")),
            headers(*valid,("Content-Encoding","identity"),("content-encoding","identity")),
            headers(*valid,("Content-Encoding","identity"),("Content-Encoding","gzip")),
            headers(*valid,("Content-Encoding","identity, identity")),
            headers(*valid,("Content-Encoding","gzip")),
            headers(("Content-Range","bytes 0-0/4, bytes 0-0/4"),("Content-Length","1")),
            headers(("Content-Range","bytes 0-0/4"),("Content-Length","1, 1")),
            headers(("Content-Length","1")),
        ]
        for message in rejected:
            response=Response(206,message,b"x")
            with self.subTest(fields=list(message.items())), patch.object(response,"read",side_effect=AssertionError("invalid response body consumed")) as read:
                with self.assertRaisesRegex(release.PublicationError,"exact Range206"):
                    release.anonymous_range(EDITION,"MCO",0,0,4,digest,lambda *_: response)
                read.assert_not_called()

    def test_redirect_requires_single_raw_location_even_when_duplicate_values_match(self):
        good="https://release-assets.githubusercontent.com/github-production-release-asset/123/12345678-1234-1234-1234-123456789abc?signature=opaque"
        for duplicate in (good,good+"2"):
            message=HTTPMessage()
            message.add_header("Location",good)
            message.add_header("location",duplicate)
            calls=[]
            def transport(url,method,headers):
                calls.append(url)
                raise urllib.error.HTTPError(url,302,"redirect",message,None)
            with self.assertRaisesRegex(release.PublicationError,"Unapproved release asset redirect") as error:
                release.anonymous_range(EDITION,"MCO",0,0,4,hashlib.sha256(b"x").hexdigest(),transport)
            self.assertEqual(1,len(calls))
            self.assertNotIn("signature",str(error.exception))

    def test_new_upload_posts_are_paced_and_rate_limit_fails_without_retry(self):
        now=0.0
        waits=[]
        calls=[]
        def clock(): return now
        def sleep(seconds):
            nonlocal now
            waits.append(seconds); now+=seconds
        def transport(url,method,headers,data,timeout=30):
            calls.append((url,method,now))
            assert method=="POST"
            if len(calls)==3:
                raise urllib.error.HTTPError(url,429,"rate limited",{"Retry-After":"120"},None)
            return Response(201,{},json.dumps({"id":len(calls)}).encode())
        github=release.Github("synthetic-token",transport,monotonic=clock,sleep=sleep)
        path=self.folder/"asset.pack";path.write_bytes(b"TVP1")
        github.upload(42,"MCO",path)
        # Time spent sending/validating a first upload counts toward the gap.
        now+=3.0
        github.upload(42,"SGP",path)
        with self.assertRaisesRegex(release.PublicationError,"wait at least 120 seconds.*no automatic retry") as error:
            github.upload(42,"VAT",path)
        self.assertEqual([0.0,8.0,16.0],[call[2] for call in calls])
        self.assertEqual([5.0,8.0],waits)
        self.assertEqual(3,len(calls))
        self.assertNotIn("synthetic-token",str(error.exception))
        def denied(url,method,headers,data,timeout=30):
            raise urllib.error.HTTPError(url,403,"rate limited",{"Retry-After":"private-untrusted"},None)
        github=release.Github("synthetic-token",denied,monotonic=clock,sleep=sleep)
        with self.assertRaisesRegex(release.PublicationError,"no automatic retry") as denied_error:
            github.call("/releases/latest")
        self.assertNotIn("private-untrusted",str(denied_error.exception))


class WorkflowIsolationTest(unittest.TestCase):
    def test_jobs_keep_dry_gcs_and_github_credentials_separate(self):
        text=(ROOT/".github/workflows/map-tiles.yml").read_text()
        import re
        jobs=dict(re.findall(r"^  ([a-z-]+):\n(.*?)(?=^  [a-z-]+:\n|\Z)",text.split("jobs:\n",1)[1],re.M|re.S))
        for name in ("draw-dry","github-release-preflight","draw-github","index-github","recover-github"):
            self.assertNotIn("google-github-actions",jobs[name])
            self.assertNotIn("id-token: write",jobs[name])
        self.assertNotIn("contents: write",jobs["draw-dry"])
        self.assertNotIn("GH_TOKEN",jobs["draw-dry"])
        self.assertIn("actions: read",jobs["github-release-preflight"])
        self.assertIn("part: [0,1,2,3,4,5,6,7]",jobs["draw-github"])
        self.assertIn("packs/*.json",jobs["draw-github"])
        self.assertNotIn("packs/*.pack",jobs["draw-github"])
        self.assertIn("merge-multiple: false",jobs["index-github"])
        self.assertIn("name: offline_countries",jobs["index-github"])
        self.assertIn("map-tiles-dry-run-{0}-{1}",jobs["index"])
        self.assertIn("inputs.hosting == 'gcs'",jobs["draw"])
        self.assertIn("inputs.hosting == 'github-release'",jobs["draw-github"])
        self.assertIn("bucket_verified",text)
        # Restart-safe replacement applies exclusively to tiny JSON receipts/indexes.
        uploads=re.findall(r"- uses: actions/upload-artifact@v5\n(.*?)(?=^      - |^  [a-z-]+:|\Z)",text,re.M | re.S)
        self.assertEqual(6,len(uploads))
        for block in uploads:
            self.assertIn("overwrite: true",block)
            self.assertRegex(block,r"path: (?:.*packs/\*\.json|offline_countries\.json)")
            self.assertNotRegex(block,r"path: .*\.pack(?:\s|$)")
        self.assertIn("if-no-files-found: error",jobs["index-github"])
        self.assertIn("if-no-files-found: error",jobs["index"])
        self.assertIn("actions: read",jobs["recover-github"])
        self.assertIn("run-id: 53321970121",jobs["recover-github"])
        self.assertIn("artifact-ids: "+",".join(str(release.RECOVERY_ARTIFACTS[f"github-index-{i}"][0]) for i in range(8)),jobs["recover-github"])
        self.assertNotIn("draw.sh",jobs["recover-github"])
        self.assertNotIn("publish.py",jobs["recover-github"])
        for name, job in jobs.items():
            if name != "recover-github":
                self.assertIn("!inputs.recover_first_edition",job)



if __name__ == "__main__":
    unittest.main()
