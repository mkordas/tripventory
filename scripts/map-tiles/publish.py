#!/usr/bin/env python3
"""Verify and create immutable public GCS packs, after local shard validation.

Only a manually approved main workflow invokes upload; tests use synthetic responses.
No credential handling or provider calls when imported.
"""
import argparse
import hashlib
import json
import os
import pathlib
import subprocess
import urllib.error
import urllib.request

import pack

ORIGIN = "https://tripventory.app"
CACHE = "public, max-age=31536000, immutable"


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def public_request(url, method="GET", headers=None):
    opener = urllib.request.build_opener(NoRedirect())
    return opener.open(urllib.request.Request(url, method=method, headers=headers or {}), timeout=30)


def preflight(bucket, request=public_request, execute=subprocess.run):
    """Read-only WIF proof; the publisher does not need bucket-admin metadata access."""
    if not pack.BUCKET.fullmatch(bucket):
        raise ValueError("Invalid bucket")
    result=execute(["gcloud","auth","print-access-token"],check=True,capture_output=True,text=True)
    token=result.stdout.strip()
    if not token or any(x.isspace() for x in token):
        raise ValueError("No current WIF access token")
    needed={"storage.objects.get","storage.objects.list","storage.objects.create"}
    query="&".join(f"permissions={name}" for name in sorted(needed))
    endpoint=f"https://storage.googleapis.com/storage/v1/b/{bucket}/iam/testPermissions?{query}"
    with request(endpoint,"GET",{"Authorization":"Bearer "+token}) as response:
        payload=response.read(65537)
        if response.status!=200 or len(payload)>65536 or not needed<=set(json.loads(payload).get("permissions",[])):
            raise ValueError("WIF identity does not have required object permissions")
    # Actual access to object metadata; no contents, no new privileges, no names printed.
    url=f"https://storage.googleapis.com/storage/v1/b/{bucket}/o?maxResults=1&prefix=__tripventory_preflight__%2F"
    with request(url,"GET",{"Authorization":"Bearer "+token}) as response:
        if response.status!=200 or len(response.read(65537))>65536:
            raise ValueError("Authenticated object metadata access could not be confirmed")
    # Bounded anonymous XML list verifies effective public access (including inherited PAP).
    url=f"https://storage.googleapis.com/{bucket}?max-keys=1&prefix=__tripventory_preflight__%2F"
    with request(url,"GET") as response:
        if response.status!=200 or len(response.read(65537))>65536:
            raise ValueError("Bucket effective anonymous access could not be confirmed")
    print("WIF object permissions and effective public access verified; no upload or render performed.")


def verify_object_metadata(response, entry):
    headers = response.headers
    hashes = dict(part.strip().split("=", 1) for part in headers.get("x-goog-hash", "").split(",") if "=" in part)
    if (response.status != 200 or headers.get("Content-Length") != str(entry["packBytes"])
            or hashes.get("md5") != entry["md5"]
            or headers.get("x-goog-meta-sha256") != entry["packSha256"]
            or "immutable" not in headers.get("Cache-Control", "").lower()
            or headers.get("Content-Encoding") not in (None, "identity")):
        raise ValueError("Existing object differs from immutable publication")
    if headers.get("Content-Type","").split(";")[0] != "application/octet-stream":
        raise ValueError("Wrong public object content type")


def public_exists(url, entry, request=public_request):
    try:
        with request(url, "HEAD") as result:
            verify_object_metadata(result, entry)
        return True
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return False
        raise


def verify_range(url, start, end, total, digest, request=public_request):
    length=end-start+1
    if not 0<length<=pack.MAX_HEAD:
        raise ValueError("Verification range exceeds cap")
    with request(url, "GET", {"Origin":ORIGIN,"Range":f"bytes={start}-{end}"}) as result:
        headers=result.headers
        exposed={x.strip().lower() for x in headers.get("Access-Control-Expose-Headers","").split(",")}
        if (result.status!=206 or headers.get("Content-Range")!=f"bytes {start}-{end}/{total}"
                or headers.get("Content-Length")!=str(length)
                or headers.get("Access-Control-Allow-Origin") not in ("*",ORIGIN)
                or not ("content-range" in exposed or "*" in exposed)
                or headers.get("Content-Encoding") not in (None,"identity")):
            raise ValueError("Public exact Range206/CORS verification failed")
        body=result.read(length+1)
        if len(body)!=length or hashlib.sha256(body).hexdigest()!=digest:
            raise ValueError("Public Range digest mismatch")


def publish(folder, bucket, edition, shard, request=public_request, execute=subprocess.run):
    if not pack.BUCKET.fullmatch(bucket) or not pack.EDITION.fullmatch(edition):
        raise ValueError("Invalid bucket or source edition")
    first,step=map(int,shard.split("/"))
    if step!=8 or not 0<=first<step:
        raise ValueError("Invalid publication shard")
    expected=pack.supported_keys()[first::step]
    # Check every local pack, decoded pixels and the shard budget *before* any upload.
    pack.index(folder,expected=expected,require_packs=True,shard_budget=True)
    env=dict(os.environ,CLOUDSDK_STORAGE_PARALLEL_COMPOSITE_UPLOAD_ENABLED="False")
    for key in expected:
        meta_path=folder/f"{key}.json"; entry=json.loads(meta_path.read_text())
        if entry["edition"]!=edition:
            raise ValueError("Publication path does not match source edition")
        url=f"https://storage.googleapis.com/{bucket}/countries/{edition}/{key}.pack"
        path=folder/f"{key}.pack"
        if not public_exists(url,entry,request):
            # Atomic create-only precondition. Do not retry with overwrite if an
            # object appeared concurrently or an upload returned an error.
            execute(["gcloud","storage","cp","--if-generation-match=0",
                     "--cache-control="+CACHE,"--content-type=application/octet-stream",
                     "--content-md5="+entry["md5"],"--custom-metadata=sha256="+entry["packSha256"],
                     str(path),f"gs://{bucket}/countries/{edition}/{key}.pack"],check=True,env=env)
        if not public_exists(url,entry,request):
            raise ValueError("Object not publicly available after upload")
        # Small anonymous exact header + first-tile requests prove Range and
        # browser-compatible CORS without downloading the full edition again.
        verify_range(url,0,entry["head"]-1,entry["packBytes"],entry["headSha256"],request)
        with path.open("rb") as f:
            data=json.loads(f.read(entry["head"])[8:])
        verify_range(url,entry["head"],entry["head"]+data["sizes"][0]-1,
                     entry["packBytes"],data["hashes"][0],request)
        entry["published"]=True
        meta_path.write_text(json.dumps(entry,ensure_ascii=False))
        print(f"{key}: verified public immutable object and exact range",flush=True)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--folder",type=pathlib.Path)
    parser.add_argument("--bucket",required=True)
    parser.add_argument("--build")
    parser.add_argument("--shard")
    parser.add_argument("--preflight",action="store_true")
    args=parser.parse_args()
    if args.preflight:
        if any((args.folder,args.build,args.shard)):
            parser.error("--preflight accepts only --bucket")
        preflight(args.bucket)
    else:
        if not all((args.folder,args.build,args.shard)):
            parser.error("publication needs --folder, --build and --shard")
        publish(args.folder,args.bucket,args.build,args.shard)
