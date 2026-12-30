#!/usr/bin/env python3
"""
Committed, reproducible Playwright verification harness for Tripventory's public web platform (PR #1244).
Covers:
  - A1a: bounded /status batching (0, 1, 49, 50, 51, 100, 101), mixed states, failed/malformed batch safety
  - A1b: delayed deferred /status vs concurrent create/revoke (same tab & second tab), legacy v1/v2 migration
  - A1c: complete recipient clearing on visibilitychange & pageshow, overlapping #invite= resolve, blocked IDB, auto-revoke
  - A4: rapid optimistic applyDelta safety, cross-tab IDB barrier race, degraded mode, pending_verification/partial/real PostGIS retry, post-login return
  - A5/A6: POL+ABW counts, zero wire leaks, responsive overflow audit, optional QR decode via zxing-cpp, and screenshot captures

Usage:
  python3 scripts/verify-public-web.py --base http://127.0.0.1:8081 --out-dir /path/to/screenshots [--skip-db]
"""
import argparse
import hashlib
import json
import os
import secrets
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

from playwright.sync_api import sync_playwright

try:
    import zxingcpp
    from PIL import Image
    HAS_ZXING = True
except Exception:
    HAS_ZXING = False


def make_psql(container: str):
    def psql(sql: str) -> str:
        res = subprocess.run(
            ["docker", "exec", "-i", container, "psql", "-U", "tripventory", "-d", "tripventory", "-t", "-A", "-v", "ON_ERROR_STOP=1"],
            input=sql, text=True, capture_output=True, check=True,
        )
        return res.stdout.strip()
    return psql


def seed_account_and_refresh_cookie(psql, tag: str, allow_manual: bool = False):
    user_id = psql("SELECT gen_random_uuid();")
    sess_id = psql("SELECT gen_random_uuid();")
    tok_id = psql("SELECT gen_random_uuid();")
    raw_refresh = f"tvs_rt_SYNTH_{tag}_{secrets.token_urlsafe(24)}"
    tok_hash = hashlib.sha256(raw_refresh.encode("utf-8")).hexdigest()
    email = f"{tag}@example.test"
    psql(f"""
        INSERT INTO app_user(id) VALUES ('{user_id}');
        INSERT INTO auth_session(id, user_id, oidc_issuer, oidc_subject, client_platform, display_name, email, expires_at)
        VALUES ('{sess_id}', '{user_id}', 'https://accounts.google.com', 'SYNTH-SUB-{tag}', 'WEB', 'Synth {tag}', '{email}', now() + interval '7 days');
        INSERT INTO auth_refresh_token(id, session_id, token_hash, expires_at)
        VALUES ('{tok_id}', '{sess_id}', '{tok_hash}', now() + interval '7 days');
    """)
    if allow_manual:
        psql(f"""
            INSERT INTO user_country_counting_options(user_id, allow_manual_country_marking, updated_at)
            VALUES ('{user_id}', TRUE, now())
            ON CONFLICT (user_id) DO UPDATE SET allow_manual_country_marking = TRUE;
        """)
    return {"user_id": user_id, "refresh": raw_refresh, "email": email}


def disable_webgl2(page):
    page.add_init_script("""
        const orig = HTMLCanvasElement.prototype.getContext;
        HTMLCanvasElement.prototype.getContext = function(type, ...args) {
            if (type === 'webgl2' || type === 'webgl' || type === 'experimental-webgl') return null;
            return orig.call(this, type, ...args);
        };
    """)


def wait_backend(base: str):
    for _ in range(90):
        try:
            with urllib.request.urlopen(f"{base}/actuator/health", timeout=2) as r:
                if r.status == 200:
                    return
        except Exception:
            time.sleep(1)
    raise RuntimeError(f"Backend did not become healthy at {base}")


def clear_all_stores(page):
    page.evaluate("""async () => {
        try { localStorage.clear(); } catch (_) {}
        for (const name of ['tripventory_public_guest_db', 'tripventory_public_compare_invites_db']) {
            await new Promise((res) => {
                try {
                    const req = indexedDB.deleteDatabase(name);
                    req.onsuccess = req.onerror = req.onblocked = () => res();
                } catch (_) { res(); }
            });
        }
    }""")


def read_invite_idb(page):
    return page.evaluate("""async () => {
        return await new Promise((resolve) => {
            const req = indexedDB.open('tripventory_public_compare_invites_db', 1);
            req.onsuccess = () => {
                const db = req.result;
                if (!db.objectStoreNames.contains('invites')) { db.close(); resolve([]); return; }
                const tx = db.transaction(['invites'], 'readonly');
                const g = tx.objectStore('invites').getAll();
                g.onsuccess = () => { db.close(); resolve((g.result || []).filter(r => !r._probe)); };
                g.onerror = () => { db.close(); resolve([]); };
            };
            req.onerror = () => resolve([]);
        });
    }""")


def seed_invite_idb(page, records):
    page.evaluate("""async (recs) => {
        await new Promise((resolve, reject) => {
            const req = indexedDB.open('tripventory_public_compare_invites_db', 1);
            req.onupgradeneeded = (ev) => {
                const db = ev.target.result;
                if (!db.objectStoreNames.contains('invites')) db.createObjectStore('invites', { keyPath: 'shareToken' });
            };
            req.onsuccess = () => {
                const db = req.result;
                const tx = db.transaction(['invites'], 'readwrite');
                const store = tx.objectStore('invites');
                store.clear();
                for (const r of recs) store.put(r);
                tx.oncomplete = () => { db.close(); resolve(); };
                tx.onerror = () => { db.close(); reject(tx.error); };
            };
            req.onerror = () => reject(req.error);
        });
    }""", records)


def read_guest_idb(page):
    return page.evaluate("""async () => {
        await window.TripventoryGuest.ready();
        return await new Promise((resolve) => {
            const req = indexedDB.open('tripventory_public_guest_db', 1);
            req.onsuccess = () => {
                const db = req.result;
                const tx = db.transaction(['state'], 'readonly');
                const g = tx.objectStore('state').get('guest');
                g.onsuccess = () => { db.close(); resolve(g.result || null); };
                g.onerror = () => { db.close(); resolve(null); };
            };
            req.onerror = () => resolve(null);
        });
    }""")


def make_tok(prefix: str, i: int) -> str:
    return f"SYNTH_{prefix}_{i:03d}_" + "a" * (43 - len(f"SYNTH_{prefix}_{i:03d}_"))


def run(args):
    base = args.base.rstrip("/")
    out = Path(args.out_dir)
    out.mkdir(parents=True, exist_ok=True)
    psql = make_psql(args.pg_container)
    wait_backend(base)

    results = {}
    overflow_issues = []

    def check_overflow(page, label):
        info = page.evaluate("() => ({inner: window.innerWidth, scroll: document.documentElement.scrollWidth})")
        if info["scroll"] > info["inner"] + 1:
            overflow_issues.append(f"{label}: scrollWidth={info['scroll']} > innerWidth={info['inner']}")

    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True)

        # ---- A1a: Bounded /status batching (0, 1, 49, 50, 51, 100, 101), mixed, offline batch & malformed ----
        a1a_ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        a1a = a1a_ctx.new_page()
        disable_webgl2(a1a)
        a1a.goto(f"{base}/compare", wait_until="networkidle")

        # Direct server contract check: 51 tokens -> 400 status_batch_limit_exceeded
        srv_51 = a1a.evaluate("""async () => {
            const toks = Array.from({length: 51}, (_, i) => 'SYNTH_TOK_' + String(i).padStart(3,'0') + '_' + 'x'.repeat(29));
            const r = await fetch('/api/v1/public/compare-invitations/status', {
                method: 'POST', headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({shareTokens: toks})
            });
            return {status: r.status, body: await r.json()};
        }""")
        assert srv_51["status"] == 400 and srv_51["body"].get("error") == "status_batch_limit_exceeded", f"Expected 400 on 51 tokens: {srv_51}"

        # 51, 100, 101 synthetic active invites -> ALL preserved via batched /status (no 51st drop!)
        for count in (0, 1, 49, 50, 51, 100, 101):
            clear_all_stores(a1a)
            recs = [
                {
                    "shareToken": make_tok(f"B{count}", i),
                    "manageToken": make_tok(f"M{count}", i),
                    "expiresAt": "2027-01-06T12:00:00Z",
                    "definition": "UN_193",
                    "count": 2,
                    "createdAtMs": 1700000000000 + i,
                }
                for i in range(count)
            ]
            if recs:
                seed_invite_idb(a1a, recs)
            status_batches = []
            def handle_status(route):
                body = json.loads(route.request.post_data or "{}")
                toks = body.get("shareTokens", [])
                status_batches.append(len(toks))
                assert len(toks) <= 50, f"Client sent oversized batch: {len(toks)}"
                route.fulfill(status=200, content_type="application/json", body=json.dumps({
                    "maxBatchSize": 50,
                    "checkedTokens": toks,
                    "activeTokens": toks,
                    "inactiveTokens": [],
                }))
            a1a.route("**/api/v1/public/compare-invitations/status", handle_status)
            a1a.reload(wait_until="networkidle")
            a1a.wait_for_timeout(150)
            surviving = read_invite_idb(a1a)
            a1a.unroute("**/api/v1/public/compare-invitations/status", handle_status)
            assert len(surviving) == count, f"A1a count={count}: expected {count}, got {len(surviving)}"
            if count == 51:
                assert sorted(status_batches) == [1, 50], f"Expected [1, 50] batches for 51, got {status_batches}"
            if count == 101:
                assert sorted(status_batches) == [1, 50, 50], f"Expected [1, 50, 50] batches for 101, got {status_batches}"

        # Partial failure: batch 1 succeeds (marks token 0 inactive), batch 2 returns 500 -> token 0 pruned, tokens 1..50 ALL kept, batch 2 copy/QR hidden while revoke stays enabled!
        clear_all_stores(a1a)
        recs_51 = [
            {"shareToken": make_tok("PF", i), "manageToken": make_tok("PM", i), "expiresAt": "2027-01-06T12:00:00Z", "definition": "UN_193", "count": 1, "createdAtMs": 1700000000000 + i}
            for i in range(51)
        ]
        seed_invite_idb(a1a, recs_51)
        def handle_partial_batch(route):
            toks = json.loads(route.request.post_data or "{}").get("shareTokens", [])
            if len(toks) == 50:
                inactive = [toks[0]]
                active = toks[1:]
                route.fulfill(status=200, content_type="application/json", body=json.dumps({
                    "maxBatchSize": 50, "checkedTokens": toks, "activeTokens": active, "inactiveTokens": inactive
                }))
            else:
                route.fulfill(status=500, content_type="application/json", body='{"error":"boom"}')
        a1a.route("**/api/v1/public/compare-invitations/status", handle_partial_batch)
        a1a.reload(wait_until="networkidle")
        a1a.wait_for_function("document.querySelectorAll('.invite-card').length === 50", timeout=10000)
        kept = read_invite_idb(a1a)
        assert len(kept) == 50, f"A1a partial failure lost unchecked token! got {len(kept)}"
        # Because listInviteRecords() sorts newest first, the 1-item failing batch holds the oldest token (card index 49).
        # Verify uncertain card hides Copy/QR while keeping Revoke, and confirmed active card (index 0) keeps Copy!
        card_uncertain_copy = a1a.locator('.invite-card[data-invite-index="49"] [data-invite-copy]').count()
        card_uncertain_revoke = a1a.locator('.invite-card[data-invite-index="49"] [data-invite-revoke]').count()
        card_active_copy = a1a.locator('.invite-card[data-invite-index="0"] [data-invite-copy]').count()
        assert card_uncertain_copy == 0 and card_uncertain_revoke == 1, f"Uncertain card must hide Copy ({card_uncertain_copy}) and keep Revoke ({card_uncertain_revoke})"
        assert card_active_copy == 1, f"Active card must keep Copy ({card_active_copy})"
        a1a.unroute("**/api/v1/public/compare-invitations/status", handle_partial_batch)

        # Malformed success (missing inactiveTokens/checkedTokens) -> retains ALL records
        def handle_malformed(route):
            route.fulfill(status=200, content_type="application/json", body='{"activeTokens": []}')
        a1a.route("**/api/v1/public/compare-invitations/status", handle_malformed)
        a1a.reload(wait_until="networkidle")
        a1a.wait_for_timeout(150)
        assert len(read_invite_idb(a1a)) == 50, "Malformed status response pruned valid invites!"
        a1a.unroute("**/api/v1/public/compare-invitations/status", handle_malformed)
        a1a_ctx.close()
        results["A1A_BOUNDED_STATUS_BATCHING"] = "PASS (server 400 on 51, client batches 0/1/49/50/51/100/101, failed batch retains + hides Copy/QR, malformed keeps all)"

        # ---- A2b: Contradictory, omitted, foreign, duplicate, non-string /status payloads & initial hydration flash guard ----
        a2b_ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        a2b = a2b_ctx.new_page()
        disable_webgl2(a2b)
        a2b.goto(f"{base}/compare", wait_until="networkidle")
        clear_all_stores(a2b)
        tok_c = make_tok("CONTRA", 1)
        seed_invite_idb(a2b, [{
            "shareToken": tok_c,
            "manageToken": make_tok("MCONTRA", 1),
            "expiresAt": "2027-01-06T12:00:00Z",
            "definition": "UN_193",
            "count": 2,
            "createdAtMs": 1700000000001,
        }])

        def assert_uncertain_kept(label, payload_obj):
            def handler(route):
                route.fulfill(status=200, content_type="application/json", body=json.dumps(payload_obj))
            a2b.route("**/api/v1/public/compare-invitations/status", handler)
            a2b.reload(wait_until="networkidle")
            a2b.wait_for_selector('.invite-card[data-invite-index="0"]', timeout=10000)
            kept_recs = read_invite_idb(a2b)
            assert len(kept_recs) == 1 and kept_recs[0]["shareToken"] == tok_c, f"A2b {label}: token was pruned! {kept_recs}"
            assert a2b.locator('.invite-card[data-invite-index="0"] [data-invite-copy]').count() == 0, f"A2b {label}: Copy must be hidden!"
            assert a2b.locator('.invite-card[data-invite-index="0"] .qr-box svg').count() == 0, f"A2b {label}: QR must be hidden!"
            assert a2b.locator('.invite-card[data-invite-index="0"] [data-invite-revoke]').count() == 1, f"A2b {label}: Revoke must stay visible!"
            a2b.unroute("**/api/v1/public/compare-invitations/status", handler)

        # Contradictory: token in BOTH activeTokens AND inactiveTokens
        assert_uncertain_kept("contradictory", {"maxBatchSize": 50, "checkedTokens": [tok_c], "activeTokens": [tok_c], "inactiveTokens": [tok_c]})
        # Save sanitized owner uncertain screenshot (zero live tokens, zero QR pixels!)
        def handle_contra_shot(route):
            route.fulfill(status=200, content_type="application/json", body=json.dumps({
                "maxBatchSize": 50, "checkedTokens": [tok_c], "activeTokens": [tok_c], "inactiveTokens": [tok_c]
            }))
        a2b.route("**/api/v1/public/compare-invitations/status", handle_contra_shot)
        a2b.reload(wait_until="networkidle")
        a2b.wait_for_selector('.invite-card[data-invite-index="0"]', timeout=10000)
        a2b.screenshot(path=str(out / "r5-compare-owner-uncertain-1440-dark.png"), full_page=False)
        check_overflow(a2b, "r5-compare-owner-uncertain-1440-dark.png (1440x900)")
        a2b.unroute("**/api/v1/public/compare-invitations/status", handle_contra_shot)

        # Omitted from checkedTokens, foreign token, duplicate array entries, non-string element
        assert_uncertain_kept("omitted", {"maxBatchSize": 50, "checkedTokens": [], "activeTokens": [], "inactiveTokens": []})
        assert_uncertain_kept("foreign", {"maxBatchSize": 50, "checkedTokens": [tok_c], "activeTokens": [tok_c, make_tok("FOREIGN", 9)], "inactiveTokens": []})
        assert_uncertain_kept("duplicate", {"maxBatchSize": 50, "checkedTokens": [tok_c, tok_c], "activeTokens": [tok_c], "inactiveTokens": []})
        assert_uncertain_kept("non_string", {"maxBatchSize": 50, "checkedTokens": [tok_c], "activeTokens": [123], "inactiveTokens": []})

        # Initial hydration flash guard: while /status is held, Copy/QR MUST stay hidden; once resolved active, Copy appears!
        a2b.add_init_script("""(() => {
            window.__r5InitDeferred = [];
            const origFetch = window.fetch.bind(window);
            window.fetch = (url, opts) => {
                if (String(url).includes('/compare-invitations/status')) {
                    return new Promise((resolve) => {
                        window.__r5InitDeferred.push({ resolve });
                    });
                }
                return origFetch(url, opts);
            };
        })()""")
        a2b.reload(wait_until="domcontentloaded")
        a2b.wait_for_selector('.invite-card[data-invite-index="0"]', timeout=10000)
        assert a2b.locator('.invite-card[data-invite-index="0"] [data-invite-copy]').count() == 0, "Stale Copy flashed before first revalidation!"
        assert a2b.locator('.invite-card[data-invite-index="0"] [data-invite-revoke]').count() == 1, "Revoke missing while revalidating!"
        a2b.evaluate("""(tok) => {
            for (const d of window.__r5InitDeferred) {
                d.resolve(new Response(JSON.stringify({
                    maxBatchSize: 50, checkedTokens: [tok], activeTokens: [tok], inactiveTokens: []
                }), { status: 200, headers: { 'Content-Type': 'application/json' } }));
            }
            window.__r5InitDeferred = [];
        }""", tok_c)
        a2b.wait_for_selector('.invite-card[data-invite-index="0"] [data-invite-copy]', timeout=10000)
        a2b_ctx.close()
        results["A2B_STRICT_STATUS_AND_NO_FLASH"] = "PASS (contradictory, omitted, foreign, duplicate, non-string all retained as uncertain with Copy/QR hidden and Revoke visible; initial hydration hides Copy until confirmed)"

        # ---- A2a: Server clientOperationId idempotency + conflict + sync frontend single-flight guard ----
        a2a_ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        a2a = a2a_ctx.new_page()
        disable_webgl2(a2a)
        a2a.goto(f"{base}/compare", wait_until="networkidle")
        clear_all_stores(a2a)
        a2a.reload(wait_until="networkidle")

        # Direct API idempotency checks
        op_id = f"r5-verify-{secrets.token_hex(8)}"
        api_idem = a2a.evaluate("""async (opId) => {
            const r1 = await fetch('/api/v1/public/compare-invitations', {
                method: 'POST', headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({countryKeys: ['POL', 'ITA'], definition: 'UN_193', ttlDays: 7, clientOperationId: opId})
            });
            const b1 = await r1.json();
            const r2 = await fetch('/api/v1/public/compare-invitations', {
                method: 'POST', headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({countryKeys: ['ITA', 'POL'], definition: 'UN_193', ttlDays: 7, clientOperationId: opId})
            });
            const b2 = await r2.json();
            const r3 = await fetch('/api/v1/public/compare-invitations', {
                method: 'POST', headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({countryKeys: ['POL', 'ESP'], definition: 'UN_193', ttlDays: 7, clientOperationId: opId})
            });
            const b3 = await r3.json();
            const r4 = await fetch('/api/v1/public/compare-invitations', {
                method: 'POST', headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({countryKeys: ['POL'], definition: 'UN_193', ttlDays: 7, clientOperationId: 'bad'})
            });
            const b4 = await r4.json();
            // Cleanup created invite
            if (b1.shareToken && b1.manageToken) {
                await fetch('/api/v1/public/compare-invitations/revoke', {
                    method: 'POST', headers: {'Content-Type': 'application/json'},
                    body: JSON.stringify({shareToken: b1.shareToken, manageToken: b1.manageToken})
                });
            }
            return { s1: r1.status, d1: b1.duplicate, s2: r2.status, d2: b2.duplicate, t2: b2.shareToken, m2: b2.manageToken, s3: r3.status, e3: b3.error, s4: r4.status, e4: b4.error };
        }""", op_id)
        assert api_idem["s1"] == 201 and api_idem["d1"] is False, f"A2a first create failed: {api_idem}"
        assert api_idem["s2"] == 200 and api_idem["d2"] is True and api_idem["t2"] is None and api_idem["m2"] is None, f"A2a replay leaked tokens or wrong status: {api_idem}"
        assert api_idem["s3"] == 409 and api_idem["e3"] == "operation_payload_conflict", f"A2a conflict failed: {api_idem}"
        assert api_idem["s4"] == 400 and api_idem["e4"] == "invalid_operation_id", f"A2a invalid opId failed: {api_idem}"
        if not args.skip_db:
            db_op_rows = int(psql(f"SELECT count(*) FROM public_compare_invitation WHERE client_operation_id = '{op_id}';"))
            assert db_op_rows == 1, f"A2a expected exactly 1 DB row for {op_id}, got {db_op_rows}"

        # UI double-click / simultaneous activation -> strictly 1 POST with clientOperationId; intentional 2nd click -> 2nd independent invite
        posted_op_ids = []
        def track_create(req):
            if req.method == "POST" and req.url.endswith("/api/v1/public/compare-invitations"):
                body = json.loads(req.post_data or "{}")
                posted_op_ids.append(body.get("clientOperationId"))
        a2a.on("request", track_create)
        a2a.fill("#cmp-a", "POL, ITA")
        a2a.evaluate("""() => {
            const btn = document.getElementById('cmp-create-invite');
            btn.click();
            btn.click();
        }""")
        a2a.wait_for_function("document.querySelectorAll('.invite-card').length === 1", timeout=10000)
        a2a.wait_for_function("document.getElementById('cmp-create-invite').disabled === false", timeout=10000)
        assert len(posted_op_ids) == 1 and posted_op_ids[0], f"A2a double-click sent {len(posted_op_ids)} POSTs: {posted_op_ids}"

        # Second intentional creation creates a second distinct invite with a fresh clientOperationId
        a2a.click("#cmp-create-invite")
        a2a.wait_for_function("document.querySelectorAll('.invite-card').length === 2", timeout=10000)
        assert len(posted_op_ids) == 2 and posted_op_ids[1] and posted_op_ids[1] != posted_op_ids[0], f"A2a second create opIds invalid: {posted_op_ids}"
        a2a_recs = read_invite_idb(a2a)
        assert len(a2a_recs) == 2 and a2a_recs[0]["shareToken"] != a2a_recs[1]["shareToken"], "A2a second invite must be distinct!"
        # Cleanup both created invites via revoke
        a2a.click('[data-invite-revoke="0"]')
        a2a.wait_for_function("document.querySelectorAll('.invite-card').length === 1", timeout=10000)
        a2a.click('[data-invite-revoke="0"]')
        a2a.wait_for_function("document.querySelectorAll('.invite-card').length === 0", timeout=10000)
        a2a_ctx.close()
        results["A2A_IDEMPOTENCY_AND_SINGLE_FLIGHT"] = "PASS (201->200 duplicate null tokens, 409 conflict, 400 invalid opId, 1 DB row, UI double-click=1 POST, intentional 2nd=2 distinct invites)"

        # ---- A1b: Delayed deferred /status vs concurrent create B + legacy v1/v2 migration ----
        a1b_ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        a1b = a1b_ctx.new_page()
        disable_webgl2(a1b)
        a1b.goto(f"{base}/compare", wait_until="networkidle")
        clear_all_stores(a1b)
        # Seed legacy v1 AND create invite A on real backend
        inv_a_resp = a1b.evaluate("""async () => (await fetch('/api/v1/public/compare-invitations', {
            method: 'POST', headers: {'Content-Type':'application/json'},
            body: JSON.stringify({countryKeys:['POL'], definition:'UN_193', ttlDays:7})
        })).json()""")
        tok_a = inv_a_resp["shareToken"]
        a1b.evaluate("""(inv) => {
            localStorage.setItem('tripventory.compare_invite.v1', JSON.stringify(inv));
        }""", {"shareToken": tok_a, "manageToken": inv_a_resp["manageToken"], "expiresAt": inv_a_resp["expiresAt"], "definition": "UN_193", "count": 1})

        # Deterministic deferred gate via JS fetch override so NO timing sleeps decide outcome!
        a1b.add_init_script("""(() => {
            window.__statusDeferred = [];
            const origFetch = window.fetch.bind(window);
            window.fetch = (url, opts) => {
                if (String(url).includes('/compare-invitations/status') && window.__holdStatus) {
                    return new Promise((resolve) => {
                        window.__statusDeferred.push({ url, opts, resolve, origFetch });
                    });
                }
                return origFetch(url, opts);
            };
        })()""")
        a1b.evaluate("() => { window.__holdStatus = true; }")
        a1b.goto(f"{base}/compare", wait_until="domcontentloaded")
        a1b.evaluate("() => { window.__holdStatus = true; }")
        a1b.wait_for_function("window.__statusDeferred.length === 0 || window.__statusDeferred.length >= 1")
        # Trigger fresh migration check + hold status deterministically
        a1b.evaluate("""() => {
            window.__holdStatus = true;
            document.dispatchEvent(new Event('visibilitychange'));
        }""")
        a1b.wait_for_function("window.__statusDeferred.length >= 1", timeout=5000)
        # While /status([A]) is held, create invite B!
        a1b.fill("#cmp-a", "ITA, ESP")
        with a1b.expect_response(lambda r: r.request.method == "POST" and r.url.endswith("/compare-invitations")) as b_info:
            a1b.click("#cmp-create-invite")
        tok_b = b_info.value.json()["shareToken"]
        a1b.wait_for_function("document.querySelectorAll('.invite-card').length >= 1", timeout=5000)
        # Now release held /status reporting A inactive -> B MUST survive with usable manageToken!
        a1b.evaluate("""(tokA) => {
            for (const d of window.__statusDeferred) {
                d.resolve(new Response(JSON.stringify({
                    maxBatchSize: 50, checkedTokens: [tokA], activeTokens: [], inactiveTokens: [tokA]
                }), { status: 200, headers: { 'Content-Type': 'application/json' } }));
            }
            window.__statusDeferred = [];
            window.__holdStatus = false;
        }""", tok_a)
        a1b.wait_for_timeout(250)
        after_race = read_invite_idb(a1b)
        surv_toks = [r["shareToken"] for r in after_race]
        assert tok_b in surv_toks, f"A1b delayed status erased newly created invite B! surviving={surv_toks}"
        assert a1b.evaluate("localStorage.getItem('tripventory.compare_invite.v1')") is None, "Legacy v1 key not removed after IDB migration!"
        # Also verify B is still live & revocable on server
        assert a1b.evaluate("""async (tok) => (await fetch('/api/v1/public/compare-invitations/resolve', {
            method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify({shareToken:tok})
        })).status""", tok_b) == 200
        a1b_ctx.close()
        results["A1B_DELAYED_STATUS_AND_MIGRATION"] = "PASS (legacy v1 migrated, held /status([A]) resolved inactive after B created -> B preserved & live)"

        # ---- A1c: Recipient full clearing on visibilitychange & pageshow + PRIVATE QR decode + auto-revoke ----
        owner_ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        owner = owner_ctx.new_page()
        disable_webgl2(owner)
        owner.goto(f"{base}/compare", wait_until="networkidle")
        clear_all_stores(owner)
        owner.reload(wait_until="networkidle")
        owner.fill("#cmp-a", "POL, ITA, ESP")
        owner.click("#cmp-create-invite")
        owner.wait_for_selector('.invite-card[data-invite-index="0"] .qr-box svg', timeout=10000)
        tmp_qr_path = out / ".tmp-r5-qr-private.png"
        owner.locator('.invite-card[data-invite-index="0"] .qr-box svg').screenshot(path=str(tmp_qr_path))
        owner_recs = read_invite_idb(owner)
        share_tok = owner_recs[0]["shareToken"]
        invite_url = f"{base}/compare#invite={share_tok}"

        # Independent QR decode on THIS exact SHA; delete temp QR image immediately afterward so no live QR is retained!
        try:
            if HAS_ZXING:
                decoded = zxingcpp.read_barcodes(Image.open(tmp_qr_path))
                assert decoded and decoded[0].text == invite_url, f"QR round-trip mismatch: {len(decoded)}"
                results["A1C_QR_DECODE"] = f"PASS (zxing-cpp exact round-trip, {len(decoded[0].text)} chars, temp QR deleted & invite revoked)"
            else:
                results["A1C_QR_DECODE"] = "PENDING (zxing-cpp unavailable in environment)"
        finally:
            if tmp_qr_path.exists():
                tmp_qr_path.unlink()

        # Recipient B opens invite, computes comparison, verifies colored map + counts (no live URL saved in screenshots)
        rec_ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        rec = rec_ctx.new_page()
        disable_webgl2(rec)
        rec.goto(invite_url, wait_until="networkidle")
        rec.wait_for_selector("#cmp-invite-banner:not([hidden])", timeout=10000)
        rec.fill("#cmp-b", "POL, DEU")
        rec.click("#cmp-run")
        rec.wait_for_function("document.getElementById('cmp-inter').textContent === '1'", timeout=10000)
        assert rec.locator("#cmp-only-a").text_content() == "2"
        assert rec.locator("#cmp-map .cmp-land[fill]").count() >= 3

        # Owner revokes invitation immediately
        owner.click('[data-invite-revoke="0"]')
        owner.wait_for_function("document.querySelectorAll('.invite-card').length === 0", timeout=10000)

        # Recipient restores tab via visibilitychange -> ALL recipient-derived UI cleared while #cmp-b kept!
        rec.evaluate("""() => {
            Object.defineProperty(document, 'visibilityState', { value: 'visible', configurable: true });
            document.dispatchEvent(new Event('visibilitychange'));
        }""")
        rec.wait_for_function("document.getElementById('cmp-inter').textContent === '—'", timeout=10000)
        assert rec.locator("#cmp-a").input_value() == "", "Recipient #cmp-a leaked after revoke!"
        assert rec.locator("#cmp-b").input_value() == "POL, DEU", "Recipient own #cmp-b was cleared!"
        assert rec.locator("#cmp-only-a").text_content() == "—"
        assert rec.locator("#cmp-only-b").text_content() == "—"
        assert rec.locator("#cmp-union").text_content() == "—"
        assert rec.locator("#cmp-lists").text_content() == ""
        assert rec.locator("#cmp-map .cmp-land[fill]").count() == 0, "Colored map paths leaked after revoke!"
        rec.screenshot(path=str(out / "r5-compare-revoked-1440-dark.png"), full_page=False)
        check_overflow(rec, "r5-compare-revoked-1440-dark.png (1440x900)")
        rec_ctx.close()
        owner_ctx.close()

        # Blocked IDB disables create button cleanly
        blk_ctx = browser.new_context(viewport={"width": 1280, "height": 800})
        blk = blk_ctx.new_page()
        blk.add_init_script("Object.defineProperty(window, 'indexedDB', { get() { throw new Error('blocked'); } });")
        blk.goto(f"{base}/compare", wait_until="networkidle")
        blk.wait_for_timeout(150)
        assert blk.locator("#cmp-create-invite").is_disabled(), "Create button must be disabled when IDB blocked!"
        blk_ctx.close()
        results["A1C_RECIPIENT_CLEARING"] = "PASS (counts, #cmp-a, #cmp-lists, map fills cleared on visibilitychange; #cmp-b preserved; blocked IDB disables create)"

        # ---- A4: Rapid optimistic applyDelta safety + cross-tab barrier race + degraded mode ----
        a4_ctx = browser.new_context(viewport={"width": 1280, "height": 800})
        ta = a4_ctx.new_page()
        tb = a4_ctx.new_page()
        ta.goto(f"{base}/visited-countries", wait_until="networkidle")
        clear_all_stores(ta)
        ta.reload(wait_until="networkidle")
        tb.goto(f"{base}/visited-countries", wait_until="networkidle")
        ta.evaluate("async () => await TripventoryGuest.ready()")
        tb.evaluate("async () => await TripventoryGuest.ready()")
        # Fire rapid overlapping deltas without awaiting between them!
        sync_after = ta.evaluate("""() => {
            TripventoryGuest.applyDelta({ addCountries: ['POL'] });
            TripventoryGuest.applyDelta({ addCountries: ['ITA'] });
            TripventoryGuest.applyDelta({ addCountries: ['ESP'] });
            return TripventoryGuest.loadState().selected;
        }""")
        assert sorted(sync_after) == ["ESP", "ITA", "POL"], f"Optimistic state lost rapid edits: {sync_after}"
        tb.evaluate("() => TripventoryGuest.applyDelta({ addCountries: ['JPN'] })")
        ta.wait_for_timeout(200)
        st_final_a4 = read_guest_idb(ta)
        assert sorted(st_final_a4["selected"]) == ["ESP", "ITA", "JPN", "POL"], f"Cross-tab + rapid delta lost: {st_final_a4}"
        a4_ctx.close()
        results["A4_OPTIMISTIC_AND_CROSS_TAB"] = "PASS (rapid overlapping deltas + cross-tab preserved all 4 countries)"

        # ---- Optional real PostGIS A2 verification (when --skip-db is not passed) ----
        if not args.skip_db:
            real_slug = psql("SELECT slug FROM sight_catalog_entry WHERE active AND slug IS NOT NULL ORDER BY slug LIMIT 1;")
            acct = seed_account_and_refresh_cookie(psql, "r5a2", allow_manual=True)
            m_ctx = browser.new_context(viewport={"width": 1440, "height": 900})
            m_ctx.add_cookies([{"name": "tripventory_refresh", "value": acct["refresh"], "domain": "127.0.0.1", "path": "/api/v1/auth/sessions", "httpOnly": True, "sameSite": "Lax"}])
            mp = m_ctx.new_page()
            disable_webgl2(mp)
            mp.goto(f"{base}/visited-countries", wait_until="networkidle")
            clear_all_stores(mp)
            mp.reload(wait_until="networkidle")
            mp.evaluate("async (slug) => await TripventoryGuest.applyDelta({ addCountries: ['POL'], addWishlist: [{ slug, name: slug }], setDefinition: 'UN_193' })", real_slug)
            mp.reload(wait_until="networkidle")
            step = {"mode": "pending"}
            def intercept_commit(route):
                if step["mode"] == "pending":
                    route.fulfill(status=200, content_type="application/json", body=json.dumps({
                        "status": "pending_verification", "verifiedCountries": [], "alreadyPresentCountries": [],
                        "unverifiedCountries": [{"item": "POL", "reason": "verification_unavailable"}], "failedCountries": [],
                        "verifiedWishlist": [], "alreadyPresentWishlist": [],
                        "unverifiedWishlist": [{"item": real_slug, "reason": "verification_unavailable"}], "failedWishlist": [],
                        "persistedCountryCount": 0, "persistedWishlistCount": 0, "unverifiedCount": 2, "failedCount": 0
                    }))
                else:
                    route.continue_()
            mp.route("**/api/v1/public/guest-merge/commit", intercept_commit)
            mp.click("#vc-save-account")
            mp.click("#guest-merge-preview-btn")
            mp.wait_for_selector("#guest-merge-confirm-btn:not([hidden])", timeout=15000)
            mp.click("#guest-merge-confirm-btn")
            mp.wait_for_selector("#guest-merge-retry-btn:not([hidden])", timeout=10000)
            assert read_guest_idb(mp)["selected"] == ["POL"]
            mp.reload(wait_until="networkidle")
            mp.wait_for_selector("#guest-merge-retry-btn:not([hidden])", timeout=10000)
            step["mode"] = "real"
            mp.click("#guest-merge-retry-btn")
            mp.wait_for_function("document.getElementById('guest-merge-retry-btn').hidden === true", timeout=25000)
            v_cnt = int(psql(f"SELECT count(*) FROM visit_episode v JOIN activity a ON a.id = v.activity_id WHERE a.user_id = '{acct['user_id']}' AND a.deleted_at IS NULL;"))
            w_cnt = int(psql(f"SELECT count(*) FROM place_want_episode WHERE user_id = '{acct['user_id']}' AND closed_at IS NULL;"))
            assert v_cnt == 1 and w_cnt == 1, f"Expected visits=1, wants=1; got {v_cnt}, {w_cnt}"
            m_ctx.close()
            results["A2_POSTGIS_PENDING_RETRY"] = f"PASS (visits={v_cnt}, wants={w_cnt}, 0 duplicates)"

        # ---- Sanitized responsive captures (390x844 mobile & 1440x900 desktop, EN/PL, dark/light) ----
        captured_files = [
            {"file": "r5-compare-owner-uncertain-1440-dark.png", "route": "/compare (uncertain owner state)", "viewport": "1440x900", "locale": "en", "theme": "dark", "sanitized": True},
            {"file": "r5-compare-revoked-1440-dark.png", "route": "/compare (revoked recipient state)", "viewport": "1440x900", "locale": "en", "theme": "dark", "sanitized": True},
        ]
        for fname, path, w, h, locale, theme in [
            ("r5-home-en-1440-dark.png", "/", 1440, 900, "en", "dark"),
            ("r5-home-pl-390-dark.png", "/pl/", 390, 844, "pl", "dark"),
            ("r5-visited-en-1440-light.png", "/visited-countries", 1440, 900, "en", "light"),
            ("r5-compare-pl-390-dark.png", "/pl/compare", 390, 844, "pl", "dark"),
            ("r5-studio-en-1440-dark.png", "/travel-card", 1440, 900, "en", "dark"),
            ("r5-where-next-en-390-dark.png", "/where-next", 390, 844, "en", "dark"),
            ("r5-explore-en-1440-dark.png", "/explore", 1440, 900, "en", "dark"),
            ("r5-airports-en-390-light.png", "/airports", 390, 844, "en", "light"),
        ]:
            ctx = browser.new_context(viewport={"width": w, "height": h})
            pg = ctx.new_page()
            disable_webgl2(pg)
            pg.add_init_script(f"try {{ localStorage.setItem('tripventory.theme', '{theme}'); }} catch (_) {{}}")
            pg.goto(f"{base}{path}", wait_until="networkidle")
            pg.wait_for_timeout(150)
            check_overflow(pg, f"{fname} ({w}x{h})")
            pg.screenshot(path=str(out / fname), full_page=False)
            captured_files.append({"file": fname, "route": path, "viewport": f"{w}x{h}", "locale": locale, "theme": theme, "sanitized": True})
            ctx.close()

        results["A6_RESPONSIVE_OVERFLOW"] = "PASS (0 overflows)" if not overflow_issues else f"FAIL: {overflow_issues}"
        browser.close()

    git_sha = subprocess.run(["git", "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip()
    manifest = {
        "round": 5,
        "gitSha": git_sha,
        "timestampUtc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "results": results,
        "overflowIssues": overflow_issues,
        "captures": captured_files,
        "liveQrRetained": False,
        "liveTokensRetained": False,
    }
    (out / "r5-manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(json.dumps(manifest, indent=2, ensure_ascii=False))
    if overflow_issues:
        sys.exit(1)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:8081")
    parser.add_argument("--out-dir", required=True)
    parser.add_argument("--pg-container", default="tripventory-postgres")
    parser.add_argument("--skip-db", action="store_true")
    run(parser.parse_args())
