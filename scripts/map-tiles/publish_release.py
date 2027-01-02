#!/usr/bin/env python3
"""Create-only country packs in one manually approved GitHub release.

Immutability is our publication protocol; this never enables repository-wide GitHub
immutable-release enforcement. Existing digests and activation pins remain authoritative.
No network work on import. Never logs tokens, server responses or signed download URLs.
The dry run is a separate read-only workflow lane. Uploads never use Actions pack artifacts.
"""
import argparse
import datetime
import hashlib
import json
import os
import pathlib
import re
import sys
import time
import subprocess
import urllib.error
import urllib.parse
import urllib.request

import pack

REPO = "mkordas/tripventory"
WORKFLOW = ".github/workflows/map-tiles.yml"
API = f"https://api.github.com/repos/{REPO}"
UPLOAD = f"https://uploads.github.com/repos/{REPO}"
DOWNLOAD = f"https://github.com/{REPO}/releases/download"
MAX_JSON = 4_000_000
SHARDS = 8

# One-time recovery of the already public, byte-immutable first world edition.
# The exact successful shard receipts and failed finalizer are pinned; no arbitrary
# run, edition, asset mutation, tag movement or generator rerun is admitted.
RECOVERY_EDITION = "20270102"
RECOVERY_RUN = 53321970121
RECOVERY_SHA = "a9056ca6a2491efaf91afc6d64b4cd9396f723d2"
RECOVERY_REPO_ID = 1483510976
RECOVERY_WORKFLOW_ID = 476303521
RECOVERY_ARTIFACTS = {
    "github-index-0": (18476282888, 17726, "sha256:85fbf2de1ccdfcbd0f13eb50948bd94e971f290ac36f650c3ea339357a4378b2"),
    "github-index-1": (18478621362, 17640, "sha256:e0b742ba3bf1911d4776d7721051751e1fcca4e36e9a05b2223d31e962a1e3f3"),
    "github-index-2": (18479285623, 17999, "sha256:9d2d42e86d5bb91704fbd167261116015bf5a6752ca59f916c8cfa50b15a9789"),
    "github-index-3": (18476588690, 17640, "sha256:49aa18f2bcaabdecda90fe94766b9f7424c3e1d3b9a7d66052f65911f63e18a8"),
    "github-index-4": (18478850520, 17993, "sha256:4a9cc450198c28dfc765887a4de1baa1e8a88d28d11e0cb70bdd6c21496e84fb"),
    "github-index-5": (18476776684, 17883, "sha256:6ff8709dcfae499949a51d716f50dd0b92acd010ae49db393d68189e44c8a661"),
    "github-index-6": (18478826837, 17533, "sha256:c082db288ec3fda017ad407ec08ac7ef0d76dd0d5fd732dd7a2e5f2f23e754c5"),
    "github-index-7": (18479111144, 17549, "sha256:c8488b02058f9d2dd1cca7f4a47863afd495b113407e4f474546e93b94dd1d52"),
}
RECOVERY_RECEIPTS = {
    "github-index-0": "6d269539d31f6fe2c317b6ba5f24af6cdcad06885198997cf91fdc1f76562ab8",
    "github-index-1": "a89fdf035d45f48bc7cb312408244140c49cc0d43ae6e0924beee892deae482f",
    "github-index-2": "b7ddd6bbf2321be5dd96cd72132b90a5ab90836397ae4283e7737ab80a6c8bb3",
    "github-index-3": "3a8eef40c6681fb905e5aa1bb4b5e8e589923bdbf7f3c24f88bc8a14b6af5a1e",
    "github-index-4": "ef59eebabd53b6abf908dd9b0b7de637c8b6cc0d89aaa37d504311147fd49324",
    "github-index-5": "3355598f8fe9cc204541ccd101300c4ed2583ef507ecdc80ca743849315e2871",
    "github-index-6": "2cbbd635a553c2af34cb6598f8453679e1265301a44c95c38f4aca5977e65c05",
    "github-index-7": "1f1f6fe8d12e51df722bdb43f64b8e885b80560e2aeebf2e05d386eb82c2115a",
}
RECOVERY_JOBS = {
    "draw": (165132588699, "skipped"),
    "draw-dry": (165132588473, "skipped"),
    "draw-github (0)": (165132805033, "success"),
    "draw-github (1)": (165132805074, "success"),
    "draw-github (2)": (165132805094, "success"),
    "draw-github (3)": (165132805215, "success"),
    "draw-github (4)": (165132805050, "success"),
    "draw-github (5)": (165132805039, "success"),
    "draw-github (6)": (165132805111, "success"),
    "draw-github (7)": (165132805186, "success"),
    "github-release-preflight": (165132586544, "success"),
    "index": (165132589223, "skipped"),
    "index-github": (165159828954, "failure"),
    "oidc-diagnosis": (165132588189, "skipped"),
    "publication-preflight": (165132588653, "skipped"),
}
# Eight independent shards, at most 8 new uploads/minute each in any rolling
# minute (64 total). GitHub documents a general 80/min content-creation limit.
# Existing exact asset reuse incurs no delay. Fail safely on lower live limits.
MIN_UPLOAD_GAP_SECONDS = 8
RELEASE_ASSET_PATH = re.compile(
    r"/github-production-release-asset/[0-9]+/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-"
    r"[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
)
FINGERPRINT_PATHS = (
    "scripts/map-tiles",
    WORKFLOW,
    "composeApp/src/commonMain/composeResources/files/map/world_territories.bin",
    "composeApp/src/commonMain/composeResources/font",
    "composeApp/src/commonMain/kotlin/io/tripventory/compose/map/WorldMapData.kt",
    "composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/map/OfflineRegionStore.kt",
)


class PublicationError(ValueError):
    pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def require(condition, message):
    if not condition:
        raise PublicationError(message)


def identity(edition):
    require(isinstance(edition, str) and pack.EDITION.fullmatch(edition), "Invalid edition")
    try:
        date = datetime.datetime.strptime(edition, "%Y%m%d").date()
    except ValueError as error:
        raise PublicationError("Invalid edition date") from error
    return date


def fresh(edition, today=None):
    age = ((today or datetime.datetime.now(datetime.UTC).date()) - identity(edition)).days
    require(0 <= age <= 6, "Protomaps edition is not fresh")


def tag(edition):
    identity(edition)
    return f"map-tiles-{edition}"


def title(edition):
    return f"Tripventory Offline Maps {edition}"


def workflow_context(env):
    require(env.get("GITHUB_ACTIONS") == "true" and env.get("GITHUB_REPOSITORY") == REPO
            and env.get("GITHUB_REF") == "refs/heads/main" and env.get("GITHUB_EVENT_NAME") == "workflow_dispatch"
            and env.get("GITHUB_WORKFLOW_REF") == f"{REPO}/{WORKFLOW}@refs/heads/main"
            and env.get("PUBLISH") == "true" and env.get("HOSTING") == "github-release"
            and not env.get("COUNTRIES", ""), "GitHub publication requires exact approved main workflow")
    sha = env.get("GITHUB_SHA", "")
    require(re.fullmatch(r"[a-f0-9]{40}", sha), "Invalid workflow commit")
    token = env.get("GH_TOKEN", "")
    require(token and not any(c.isspace() for c in token), "Missing job publication token")
    return sha, token


def open_request(url, method="GET", headers=None, data=None, timeout=30):
    opener = urllib.request.build_opener(NoRedirect())
    return opener.open(urllib.request.Request(url, method=method, headers=headers or {}, data=data), timeout=timeout)


def http_failure(operation, error):
    # Rate-limited mutation outcomes must be reconciled manually, not retried.
    # Only numeric bounded header data may appear in diagnostic output.
    retry = error.headers.get("Retry-After", "") if error.headers else ""
    exhausted = error.headers.get("X-RateLimit-Remaining") == "0" if error.headers else False
    if error.code == 429 or (error.code == 403 and (retry or exhausted)):
        advice = f"; wait at least {int(retry)} seconds before a manual rerun" if re.fullmatch(r"[0-9]{1,9}", retry) else "; rerun only after the rate limit resets"
        return PublicationError(f"{operation} rate limited (HTTP {error.code}){advice}; no automatic retry")
    return PublicationError(f"{operation} HTTP {error.code}")


class Github:
    def __init__(self, token, request=open_request, monotonic=time.monotonic, sleep=time.sleep):
        self.token = token
        self.request = request
        self.monotonic = monotonic
        self.sleep = sleep
        self.next_upload = None

    def call(self, suffix, method="GET", body=None, missing=False):
        require(suffix.startswith("/") and not suffix.startswith("//"), "Invalid API route")
        headers = {"Authorization": f"Bearer {self.token}", "Accept": "application/vnd.github+json",
                   "X-GitHub-Api-Version": "2022-11-28"}
        data = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(body, separators=(",", ":")).encode()
        try:
            with self.request(API + suffix, method, headers, data) as response:
                raw = response.read(MAX_JSON + 1)
                require(response.status in (200, 201) and len(raw) <= MAX_JSON, "Bounded GitHub metadata request failed")
                return json.loads(raw)
        except urllib.error.HTTPError as error:
            if missing and error.code == 404:
                return None
            raise http_failure("GitHub metadata", error) from None

    def upload(self, release_id, key, path):
        require(type(release_id) is int and release_id > 0 and pack.KEY.fullmatch(key), "Invalid upload identity")
        endpoint = f"{UPLOAD}/releases/{release_id}/assets?name={key}.pack"
        headers = {"Authorization": f"Bearer {self.token}", "Accept": "application/vnd.github+json",
                   "X-GitHub-Api-Version": "2022-11-28", "Content-Type": "application/octet-stream",
                   "Content-Length": str(path.stat().st_size)}
        # No --clobber, DELETE, or automatic retry. Ambiguous POST must be reconciled
        # by exact immutable asset metadata on a subsequent workflow rerun.
        now = self.monotonic()
        if self.next_upload is not None and now < self.next_upload:
            self.sleep(self.next_upload - now)
        self.next_upload = self.monotonic() + MIN_UPLOAD_GAP_SECONDS
        try:
            with path.open("rb") as data, self.request(endpoint, "POST", headers, data, timeout=120) as response:
                raw = response.read(MAX_JSON + 1)
                require(response.status == 201 and len(raw) <= MAX_JSON, "GitHub create-only asset upload failed")
                return json.loads(raw)
        except urllib.error.HTTPError as error:
            raise http_failure("GitHub create-only asset", error) from None


def pages(api, suffix, field=None, limit=20):
    """Bounded pagination; never mistake a truncated result for a complete roster."""
    separator = "&" if "?" in suffix else "?"
    for page in range(1, limit + 1):
        result = api.call(f"{suffix}{separator}per_page=100&page={page}")
        entries = result if field is None else result[field]
        require(isinstance(entries, list), "Invalid paginated GitHub metadata")
        yield from entries
        if len(entries) < 100:
            return
    raise PublicationError("GitHub metadata listing exceeded its bound")


def source_fingerprint(sha, execute=subprocess.check_output):
    """Pin actual checked generator, style, fonts, outlines and client constraints."""
    require(re.fullmatch(r"[a-f0-9]{40}", sha or ""), "Invalid fingerprint commit")
    def git(*args):
        return execute(["git", "-C", str(pack.ROOT), *args])
    require(git("rev-parse", "HEAD").decode().strip() == sha, "Checkout is not the approved workflow commit")
    entries = git("ls-tree", "-r", "-z", sha, "--", *FINGERPRINT_PATHS)
    paths = {item.split(b"\t", 1)[1].decode() for item in entries.split(b"\0") if item}
    require(all(any(p == prefix or p.startswith(prefix + "/") for p in paths) for prefix in FINGERPRINT_PATHS),
            "Incomplete generator fingerprint")
    return hashlib.sha256(entries).hexdigest()


def prove_dry_run(api, edition, sha, fingerprint):
    """Successful main-only dry artifact pins exact generator bytes, not unrelated main changes."""
    require(pack.SHA.fullmatch(fingerprint), "Invalid generator fingerprint")
    artifact = f"map-tiles-dry-run-{edition}-{fingerprint}"
    suffix = "/actions/workflows/map-tiles.yml/runs?event=workflow_dispatch&status=success&branch=main"
    for run in pages(api, suffix, "workflow_runs", limit=5):
        prior = run.get("head_sha", "")
        if (not isinstance(prior, str) or not re.fullmatch(r"[a-f0-9]{40}", prior)
                or run.get("head_branch") != "main" or run.get("event") != "workflow_dispatch"
                or run.get("conclusion") != "success"):
            continue
        run_id = run.get("id")
        require(type(run_id) is int and run_id > 0, "Invalid dry-run identity")
        matches = [a for a in pages(api, f"/actions/runs/{run_id}/artifacts", "artifacts", limit=2)
                   if a.get("name") == artifact and a.get("expired") is False and
                   type(a.get("size_in_bytes")) is int and 0 < a["size_in_bytes"] <= MAX_JSON]
        if len(matches) == 1:
            if prior == sha:
                return
            relation = api.call(f"/compare/{prior}...{sha}")
            if relation.get("status") in ("ahead", "identical") and relation.get("merge_base_commit", {}).get("sha") == prior:
                return
    raise PublicationError("Successful compatible-main fresh MCO SGP dry run required")


def check_release(release, edition, sha, allow_stable=False):
    require(isinstance(release, dict) and type(release.get("id")) is int and release["id"] > 0
            and release.get("tag_name") == tag(edition) and release.get("name") == title(edition)
            and release.get("target_commitish") == sha
            and (release.get("prerelease") is True or (allow_stable and release.get("prerelease") is False))
            and type(release.get("draft")) is bool, "Unexpected release identity or state")
    return release


def find_release(api, edition, sha, allow_stable=False):
    # Authenticated list includes draft releases; fail on ambiguity before creating.
    public = api.call(f"/releases/tags/{tag(edition)}", missing=True)
    if public is not None:
        return check_release(public, edition, sha, allow_stable)
    matches = [r for r in pages(api, "/releases", limit=30) if r.get("tag_name") == tag(edition)]
    require(len(matches) <= 1, "Ambiguous map release")
    return check_release(matches[0], edition, sha, allow_stable) if matches else None


def check_tag(api, edition, sha, required=False, new=False):
    ref = api.call(f"/git/ref/tags/{tag(edition)}", missing=True)
    if ref is None:
        require(not required, "Published map tag absent")
        return
    require(not new and ref.get("ref") == f"refs/tags/{tag(edition)}"
            and ref.get("object", {}).get("type") == "commit" and ref["object"].get("sha") == sha,
            "Reserved map tag is already bound or moved")


def check_not_latest(api, edition):
    latest = api.call("/releases/latest", missing=True)
    require(latest is None or latest.get("tag_name") != tag(edition), "Map release must not become latest")


def get_assets(api, release_id, allowed, pending_other=()):
    assets = {}
    ids = set()
    for item in pages(api, f"/releases/{release_id}/assets", limit=4):
        name = item.get("name", "")
        require(isinstance(name, str) and name.endswith(".pack") and name[:-5] in allowed
                and name[:-5] not in assets and type(item.get("id")) is int and item["id"] > 0
                and item["id"] not in ids, "Unexpected or duplicate release asset")
        ids.add(item["id"])
        require(type(item.get("size")) is int and 0 <= item["size"] < pack.MAX_GITHUB_PACK_BYTES,
                "GitHub country pack exceeds strict relay cap")
        complete = (item.get("state") == "uploaded" and item["size"] > 0
                    and isinstance(item.get("digest"), str) and re.fullmatch(r"sha256:[a-f0-9]{64}", item["digest"]))
        # Other live matrix uploads may be visible before their digest settles.
        # No incomplete own shard, preflight or final publication is accepted.
        require(complete or name[:-5] in pending_other, "Incomplete or unverified release asset")
        assets[name[:-5]] = ({k: item[k] for k in ("id", "name", "size", "digest", "state")} if complete else None)
    assets = {k:v for k,v in assets.items() if v is not None}
    # Independent fixed shard budgets also cap a partially populated draft while
    # different matrix jobs upload concurrently. No cross-shard borrowing.
    ordered = sorted(allowed)
    require(all(sum(assets[k]["size"] for k in ordered[i::SHARDS] if k in assets) <= pack.MAX_SHARD_BYTES
                for i in range(SHARDS)), "Existing release shard exceeds its budget")
    return assets


def match_asset(asset, entry, release_id):
    require(type(entry["packBytes"]) is int and 0 < entry["packBytes"] < pack.MAX_GITHUB_PACK_BYTES
            and type(asset.get("size")) is int and 0 < asset["size"] < pack.MAX_GITHUB_PACK_BYTES,
            "GitHub country pack exceeds strict relay cap")
    require(asset.get("size") == entry["packBytes"] and asset.get("digest") == f"sha256:{entry['packSha256']}",
            "Existing asset does not match immutable pack")
    return {"releaseId": release_id, "assetId": asset["id"], "assetSha256": entry["packSha256"],
            "assetBytes": entry["packBytes"]}


def preflight(api, edition, sha, fingerprint, today=None):
    fresh(edition, today)
    prove_dry_run(api, edition, sha, fingerprint)
    allowed = set(pack.supported_keys())
    require(len(allowed) == 254, "Country inventory mismatch")
    release = find_release(api, edition, sha)
    check_tag(api, edition, sha, required=release is not None and not release["draft"], new=release is None)
    check_not_latest(api, edition)
    if release is None:
        release = check_release(api.call("/releases", "POST", {
            "tag_name": tag(edition), "target_commitish": sha, "name": title(edition),
            "draft": True, "prerelease": True, "make_latest": "false",
            "body": (f"Tripventory offline map edition {edition}. Map images rendered from OpenStreetMap data "
                     "via the Protomaps daily build. © OpenStreetMap contributors. Open Database License (ODbL): "
                     "https://www.openstreetmap.org/copyright ; "
                     "source: https://docs.protomaps.com/basemaps/downloads . Only public country map packs; no personal data.")
        }), edition, sha)
        require(release["draft"], "New map release was not a draft")
    assets = get_assets(api, release["id"], allowed)
    require(sum(a["size"] for a in assets.values()) <= pack.MAX_EDITION_BYTES, "Existing release exceeds edition cap")
    require(release["draft"] or set(assets) == allowed, "Published edition is incomplete; never modify it")
    return release


def shard_keys(shard):
    match = re.fullmatch(r"([0-7])/8", shard)
    require(match, "Publication requires exactly eight fixed shards")
    keys = pack.supported_keys()
    require(len(keys) == 254 and len(set(keys)) == 254, "Country inventory mismatch")
    return keys[int(match[1])::SHARDS]


def load_shard(folder, edition, shard, require_packs=False):
    expected = shard_keys(shard)
    pack.index(folder, expected=expected, require_packs=require_packs, shard_budget=True)
    entries = {key: json.loads((folder/f"{key}.json").read_text()) for key in expected}
    require(all(e["edition"] == edition for e in entries.values()), "Shard source edition mismatch")
    require(all(type(e["packBytes"]) is int and 0 < e["packBytes"] < pack.MAX_GITHUB_PACK_BYTES
                for e in entries.values()), "GitHub country pack exceeds strict relay cap")
    return entries


def upload_shard(api, folder, edition, sha, shard):
    identity(edition)
    entries = load_shard(folder, edition, shard, require_packs=True)
    allowed = set(pack.supported_keys())
    release = find_release(api, edition, sha)
    require(release is not None, "Approved draft release missing")
    check_tag(api, edition, sha, required=not release["draft"])
    check_not_latest(api, edition)
    assets = get_assets(api, release["id"], allowed, allowed - set(entries) if release["draft"] else ())
    # Validate all prior shard assets before uploading anything new in this shard.
    for key, entry in entries.items():
        if key in assets:
            match_asset(assets[key], entry, release["id"])
    require(release["draft"] or set(assets) == allowed, "Publication protocol forbids modifying a public edition")
    require(sum(a["size"] for a in assets.values()) + sum(e["packBytes"] for k,e in entries.items() if k not in assets)
            <= pack.MAX_EDITION_BYTES, "Existing release plus shard exceeds cap")
    for key, entry in entries.items():
        path = folder/f"{key}.pack"
        if key not in assets:
            require(release["draft"], "Never upload to published release")
            uploaded = api.upload(release["id"], key, path)
            asset_id = uploaded.get("id")
            require(type(asset_id) is int and asset_id > 0, "Invalid created asset identity")
            # Exact server digest/size metadata, not merely successful POST, proves bytes.
            created = api.call(f"/releases/assets/{asset_id}")
            require(created.get("id") == asset_id and created.get("name") == f"{key}.pack"
                    and created.get("state") == "uploaded", "Created asset identity mismatch")
            match_asset(created, entry, release["id"])
            assets[key] = {k: created[k] for k in ("id", "name", "size", "digest", "state")}
        entry["githubAsset"] = match_asset(assets[key], entry, release["id"])
        with path.open("rb") as source:
            head = json.loads(source.read(entry["head"])[8:])
        entry["firstTileBytes"] = head["sizes"][0]
        entry["firstTileSha256"] = head["hashes"][0]
        (folder/f"{key}.json").write_text(json.dumps(entry, ensure_ascii=False))


def header_values(headers, name):
    # HTTPMessage.get() silently picks one duplicate field. Match backend
    # singleton admission on the actual raw header multiplicity.
    if headers is None:
        return []
    if hasattr(headers, "get_all"):
        return headers.get_all(name, [])
    # Synthetic transports may use an ordinary mapping.
    return [value for key, value in headers.items() if key.lower() == name.lower()]


def anonymous_range(edition, key, start, end, total, digest, request=open_request):
    require(pack.KEY.fullmatch(key) and type(start) is int and type(end) is int
            and 0 <= start <= end < total and end-start+1 <= pack.MAX_HEAD
            and pack.SHA.fullmatch(digest), "Invalid public verification range")
    url = f"{DOWNLOAD}/{tag(edition)}/{key}.pack"
    headers = {"Range": f"bytes={start}-{end}", "Accept-Encoding": "identity"}
    try:
        response = request(url, "GET", headers)
    except urllib.error.HTTPError as error:
        if error.code not in (301, 302, 303, 307, 308):
            raise http_failure("Anonymous release", error) from None
        locations = header_values(error.headers, "Location")
        error.close()
        require(len(locations) == 1 and isinstance(locations[0], str), "Unapproved release asset redirect")
        location = locations[0]
        require(len(location) <= 8192 and not any(c.isspace() or ord(c) < 32 or ord(c) == 127 for c in location),
                "Unapproved release asset redirect")
        parsed = urllib.parse.urlsplit(location)
        require(parsed.scheme == "https" and parsed.hostname == "release-assets.githubusercontent.com"
                and parsed.netloc == "release-assets.githubusercontent.com"
                and RELEASE_ASSET_PATH.fullmatch(parsed.path) and "#" not in location,
                "Unapproved release asset redirect")
        try:
            response = request(location, "GET", headers)
        except urllib.error.HTTPError as second:
            raise http_failure("Anonymous asset", second) from None
    with response:
        length = end-start+1
        encodings = header_values(response.headers, "Content-Encoding")
        require(response.status == 206 and header_values(response.headers, "Content-Range") == [f"bytes {start}-{end}/{total}"]
                and header_values(response.headers, "Content-Length") == [str(length)]
                and (not encodings or (len(encodings) == 1 and isinstance(encodings[0], str)
                                       and encodings[0].lower() == "identity")),
                "Anonymous exact Range206 verification failed")
        data = response.read(length+1)
        require(len(data) == length and hashlib.sha256(data).hexdigest() == digest,
                "Anonymous release Range digest mismatch")
        return data


def prove_recovery_source(api, edition, current_sha):
    require(edition == RECOVERY_EDITION and re.fullmatch(r"[a-f0-9]{40}", current_sha or "")
            and current_sha != RECOVERY_SHA, "Unsupported one-time map recovery source")
    run = api.call(f"/actions/runs/{RECOVERY_RUN}")
    require(run.get("id") == RECOVERY_RUN and run.get("workflow_id") == RECOVERY_WORKFLOW_ID
            and run.get("path") == WORKFLOW and run.get("event") == "workflow_dispatch"
            and run.get("head_branch") == "main" and run.get("head_sha") == RECOVERY_SHA
            and run.get("status") == "completed" and run.get("conclusion") == "failure"
            and run.get("run_attempt") == 1
            and run.get("repository", {}).get("id") == RECOVERY_REPO_ID
            and run.get("head_repository", {}).get("id") == RECOVERY_REPO_ID,
            "Original exact failed publication run differs")
    relation = api.call(f"/compare/{RECOVERY_SHA}...{current_sha}")
    require(relation.get("status") == "ahead" and relation.get("merge_base_commit", {}).get("sha") == RECOVERY_SHA,
            "Original publication source is not an ancestor of current main")
    jobs = list(pages(api, f"/actions/runs/{RECOVERY_RUN}/jobs", "jobs", limit=2))
    require(len(jobs) == len(RECOVERY_JOBS) and
            {j.get("name"): (j.get("id"), j.get("conclusion")) for j in jobs} == RECOVERY_JOBS
            and all(j.get("status") == "completed" and j.get("head_sha") == RECOVERY_SHA for j in jobs),
            "Original publication job identities or results differ")
    artifacts = list(pages(api, f"/actions/runs/{RECOVERY_RUN}/artifacts", "artifacts", limit=2))
    require(len(artifacts) == len(RECOVERY_ARTIFACTS) and
            {a.get("name"): (a.get("id"), a.get("size_in_bytes"), a.get("digest")) for a in artifacts} == RECOVERY_ARTIFACTS
            and all(a.get("expired") is False and a.get("workflow_run") == {
                "id": RECOVERY_RUN, "repository_id": RECOVERY_REPO_ID,
                "head_repository_id": RECOVERY_REPO_ID, "head_branch": "main", "head_sha": RECOVERY_SHA
            } for a in artifacts), "Original immutable shard artifacts differ or expired")


def receipt_digest(folder):
    digest = hashlib.sha256()
    require(folder.is_dir() and not folder.is_symlink(), "Invalid recovery receipt folder")
    for file in sorted(folder.iterdir()):
        require(file.is_file() and not file.is_symlink() and file.suffix == ".json"
                and file.stat().st_size <= MAX_JSON, "Invalid recovery receipt file")
        name, content = file.name.encode(), file.read_bytes()
        digest.update(len(name).to_bytes(4, "big"))
        digest.update(name)
        digest.update(len(content).to_bytes(8, "big"))
        digest.update(content)
    return digest.hexdigest()


def prove_recovery_receipts(shards):
    require({p.name for p in shards.iterdir()} == set(RECOVERY_RECEIPTS)
            and all(receipt_digest(shards/name) == digest for name, digest in RECOVERY_RECEIPTS.items()),
            "Original downloaded shard receipt bytes differ")


def require_recovery_leadership(api, edition, release):
    latest = api.call("/releases/latest", missing=True)
    if release["prerelease"]:
        require(latest is None or latest.get("tag_name") != tag(edition), "Map release must not become latest")
    else:
        require(latest is not None and latest.get("id") == release["id"]
                and latest.get("tag_name") == tag(edition) and latest.get("prerelease") is False,
                "Stable map is not the exact current latest release; refuse metadata mutation")


def finalize(api, shards, verified, edition, sha, request=open_request, *, recovery=False):
    identity(edition)
    expected = set(pack.supported_keys())
    require(len(expected) == 254, "Country inventory mismatch")
    require({p.name for p in shards.iterdir()} == {f"github-index-{i}" for i in range(SHARDS)},
            "Missing or unexpected index shard")
    entries = {}
    for i in range(SHARDS):
        folder = shards/f"github-index-{i}"
        require(folder.is_dir() and all(p.is_file() and p.suffix == ".json" for p in folder.iterdir()),
                "Unexpected shard receipt file")
        part = load_shard(folder, edition, f"{i}/8")
        require(not (set(entries) & set(part)), "Duplicate country receipt")
        entries.update(part)
    require(set(entries) == expected and sum(e["packBytes"] for e in entries.values()) <= pack.MAX_EDITION_BYTES,
            "Whole-world receipt or edition budget mismatch")
    require(not recovery or (edition == RECOVERY_EDITION and sha == RECOVERY_SHA),
            "Unsupported one-time map recovery identity")
    release = find_release(api, edition, sha, allow_stable=recovery)
    require(release is not None, "Map release missing")
    require(not recovery or not release["draft"], "Recovery cannot publish a draft")
    check_tag(api, edition, sha, required=not release["draft"])
    if recovery:
        require_recovery_leadership(api, edition, release)
    else:
        check_not_latest(api, edition)
    assets = get_assets(api, release["id"], expected)
    require(set(assets) == expected, "Release must contain exactly 254 verified packs")
    for key, entry in entries.items():
        require(entry.get("githubAsset") == match_asset(assets[key], entry, release["id"]),
                "Shard asset receipt does not match exact release")
        count, digest = entry.get("firstTileBytes"), entry.get("firstTileSha256")
        require(type(count) is int and 0 < count <= min(pack.MAX_TILE, entry["packBytes"]-entry["head"])
                and isinstance(digest, str) and pack.SHA.fullmatch(digest), "Invalid first tile receipt")
    latest_release = find_release(api, edition, sha, allow_stable=recovery)
    require(latest_release == release or (latest_release is not None and latest_release["id"] == release["id"]
            and latest_release["draft"] == release["draft"] and latest_release["prerelease"] == release["prerelease"]),
            "Release state changed before publication")
    require(get_assets(api, release["id"], expected) == assets, "Release assets changed before publication")
    if release["draft"]:
        release = check_release(api.call(f"/releases/{release['id']}", "PATCH",
            {"draft": False, "prerelease": True, "make_latest": "false"}), edition, sha)
        require(not release["draft"], "Map release did not publish")
    check_tag(api, edition, sha, required=True)
    if recovery:
        require_recovery_leadership(api, edition, release)
    else:
        check_not_latest(api, edition)
    confirmed = get_assets(api, release["id"], expected)
    require(confirmed == assets, "Published assets changed")
    # Anonymous access is checked only after full draft admission. On failure the
    # release is retained for diagnosis (never delete), and no activation index is emitted.
    for key in sorted(entries):
        entry = entries[key]
        total, head = entry["packBytes"], entry["head"]
        header = anonymous_range(edition, key, 0, head-1, total, entry["headSha256"], request)
        require(header[:4] == b"TVP1" and int.from_bytes(header[4:8], "big") == len(header)-8,
                "Public header is not exact TVP1")
        declared = json.loads(header[8:])
        require(declared.get("key") == key and declared.get("edition") == edition
                and declared["sizes"][0] == entry["firstTileBytes"]
                and declared["hashes"][0] == entry["firstTileSha256"], "Public first tile receipt differs from exact header")
        anonymous_range(edition, key, head, head+entry["firstTileBytes"]-1, total, entry["firstTileSha256"], request)
    require(get_assets(api, release["id"], expected) == assets, "Release assets changed during public verification")
    check_tag(api, edition, sha, required=True)
    if recovery:
        # Public bytes and every immutable receipt are proven before the ONLY
        # permitted recovery mutation. Re-read identity/assets/leadership immediately.
        current = find_release(api, edition, sha, allow_stable=True)
        require(current is not None and current["id"] == release["id"] and not current["draft"]
                and current["prerelease"] == release["prerelease"], "Recovery release state changed")
        require_recovery_leadership(api, edition, current)
        if not current["prerelease"]:
            updated = check_release(api.call(f"/releases/{release['id']}", "PATCH",
                {"prerelease": True, "make_latest": "false"}), edition, sha)
            require(updated["id"] == release["id"] and not updated["draft"], "Recovery changed release identity")
        current = find_release(api, edition, sha)
        require(current is not None and current["id"] == release["id"] and not current["draft"],
                "Recovered public prerelease differs")
        require(get_assets(api, release["id"], expected) == assets, "Recovered assets changed")
        check_tag(api, edition, sha, required=True)
    check_not_latest(api, edition)
    verified.mkdir(parents=True, exist_ok=False)
    for key, entry in entries.items():
        entry["published"] = True
        entry["githubReleaseReceipt"] = dict(entry["githubAsset"], rangeVerified=True)
        (verified/f"{key}.json").write_text(json.dumps(entry, ensure_ascii=False))
    return pack.index(verified, f"{pack.GITHUB_RELEASE_BASE}/{edition}", None, sorted(expected),
                      require_publication=True, hosting=pack.GITHUB_RELEASE_HOSTING)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["fingerprint", "preflight", "upload", "finalize", "recovery-source", "recover"])
    parser.add_argument("--build", required=True)
    parser.add_argument("--folder", type=pathlib.Path)
    parser.add_argument("--shard")
    parser.add_argument("--verified", type=pathlib.Path)
    args = parser.parse_args()
    try:
        if args.action == "fingerprint":
            # The dry lane has read-only contents, no GH_TOKEN or cloud auth.
            require(args.folder is None and args.shard is None and args.verified is None
                    and os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("GITHUB_REPOSITORY") == REPO
                    and os.environ.get("GITHUB_REF") == "refs/heads/main" and os.environ.get("GITHUB_EVENT_NAME") == "workflow_dispatch"
                    and os.environ.get("GITHUB_WORKFLOW_REF") == f"{REPO}/{WORKFLOW}@refs/heads/main"
                    and os.environ.get("PUBLISH") == "false", "Dry fingerprint requires read-only main workflow")
            identity(args.build)
            print(source_fingerprint(os.environ.get("GITHUB_SHA", "")))
            return 0
        sha, token = workflow_context(os.environ)
        api = Github(token)
        recovery = args.action in ("recovery-source", "recover")
        require(os.environ.get("RECOVER_FIRST_EDITION", "false") == ("true" if recovery else "false"),
                "Recovery requires explicit separate workflow admission")
        if recovery:
            require(os.environ.get("BUCKET_VERIFIED") == "false" and args.shard is None
                    and os.environ.get("DIAGNOSE_ONLY") == "false", "Conflicting recovery inputs")
            prove_recovery_source(api, args.build, sha)
            if args.action == "recovery-source":
                require(args.folder is None and args.verified is None, "Unexpected recovery source input")
                print("Verified exact original failed run and immutable artifacts")
            else:
                require(args.folder is not None and args.verified is not None, "Missing recovery receipts")
                prove_recovery_receipts(args.folder)
                print(finalize(api, args.folder, args.verified, args.build, RECOVERY_SHA, recovery=True))
        elif args.action == "preflight":
            require(args.folder is None and args.shard is None and args.verified is None, "Unexpected preflight input")
            preflight(api, args.build, sha, source_fingerprint(sha))
            print("Approved map draft and exact dry-run admission verified")
        elif args.action == "upload":
            require(args.folder is not None and args.shard and args.verified is None, "Invalid upload input")
            upload_shard(api, args.folder, args.build, sha, args.shard)
            print("Validated shard asset receipts saved")
        else:
            require(args.folder is not None and args.verified is not None and args.shard is None, "Invalid finalize input")
            print(finalize(api, args.folder, args.verified, args.build, sha))
    except PublicationError as error:
        print(f"Map release publication blocked: {error}", file=sys.stderr)
        return 1
    except Exception as error:
        # Never print network exception URLs, response bodies, signed queries, or tokens.
        print(f"Map release publication blocked: {type(error).__name__}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
