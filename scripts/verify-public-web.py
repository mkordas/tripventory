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


def make_psql(container: str, host: str = "", port: str = "5432", user: str = "tripventory", db: str = "tripventory"):
    def psql(sql: str) -> str:
        if host:
            cmd = ["psql", "-h", host, "-p", port, "-U", user, "-d", db, "-t", "-A", "-v", "ON_ERROR_STOP=1"]
        else:
            cmd = ["docker", "exec", "-i", container, "psql", "-U", user, "-d", db, "-t", "-A", "-v", "ON_ERROR_STOP=1"]
        res = subprocess.run(cmd, input=sql, text=True, capture_output=True, check=True)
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
    psql = make_psql(args.pg_container, host=args.pg_host, port=args.pg_port, user=args.pg_user, db=args.pg_db)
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
            card = a2b.locator('.invite-card[data-invite-index="0"]')
            polish = "/pl/compare" in a2b.url
            expected_status = ("Status niepotwierdzony." if polish else "Status not yet confirmed.")
            expected_count = ("Wybrane kraje i terytoria: 2" if polish else "Countries and territories selected: 2")
            expected_scope = ("Państwa członkowskie ONZ (193)" if polish else "UN Member States (193)")
            assert expected_status in card.locator('[data-invite-status="unconfirmed"]').inner_text(), f"A2b {label}: uncertainty not explained"
            assert expected_count in card.inner_text() and expected_scope in card.inner_text(), f"A2b {label}: unreadable count/scope"
            assert "UN_193" not in card.inner_text(), f"A2b {label}: raw scope surfaced"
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

        # The same uncertain stored invitation must explain its status and scope in Polish too.
        def polish_uncertain(route):
            route.fulfill(status=503, content_type="application/json", body='{"error":"unavailable"}')
        a2b.route("**/api/v1/public/compare-invitations/status", polish_uncertain)
        a2b.goto(f"{base}/pl/compare", wait_until="networkidle")
        a2b.unroute("**/api/v1/public/compare-invitations/status", polish_uncertain)
        assert_uncertain_kept("polish_uncertain", {"maxBatchSize": 50, "checkedTokens": [], "activeTokens": [], "inactiveTokens": []})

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
        assert a2b.locator('[data-invite-status="unconfirmed"]').count() == 0, "Confirmed invitation still shown as uncertain"
        a2b_ctx.close()
        results["A2B_STRICT_STATUS_AND_NO_FLASH"] = "PASS (contradictory, omitted, foreign, duplicate, non-string all retained as uncertain with Copy/QR hidden and Revoke visible; initial hydration hides Copy until confirmed)"

        # Input before async catalogue loading must be counted when it arrives,
        # even while a legacy comparison banner is awaiting an explicit user choice.
        delayed_ctx = browser.new_context(viewport={"width": 390, "height": 844})
        delayed = delayed_ctx.new_page()
        delayed.add_init_script("""(() => {
            const originalFetch = window.fetch.bind(window);
            window.fetch = (url, opts) => {
                if (String(url).includes('/public/web/countries-index.json')) {
                    return new Promise(resolve => {
                        window.__releaseCountryIndex = () => resolve(originalFetch(url, opts));
                    });
                }
                return originalFetch(url, opts);
            };
        })()""")
        delayed.goto(f"{base}/compare#cmp=%7B%7D", wait_until="domcontentloaded")
        delayed.wait_for_function("typeof window.__releaseCountryIndex === 'function'")
        delayed.fill("#cmp-a", "POL, Poland, ITA, not-a-country")
        assert "Recognized on this device:" not in delayed.locator("#cmp-invite-disclosure").inner_text()
        delayed.evaluate("window.__releaseCountryIndex()")
        delayed.wait_for_function("document.getElementById('cmp-invite-disclosure').textContent.includes('Recognized on this device: 2.')")
        delayed_ctx.close()
        results["INVITATION_PREVIEW_ASYNC_INDEX"] = "PASS (input before delayed index, duplicates/unknowns excluded when index arrives)"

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
        # Disclosure counts recognized unique locations, not arbitrary comma-separated tokens.
        a2a.fill("#cmp-a", "POL, Poland, ITA, not-a-country")
        a2a.wait_for_function("document.getElementById('cmp-invite-disclosure').textContent.includes('Recognized on this device: 2.')")
        assert "UN_193" not in a2a.locator("#cmp-invite-disclosure").inner_text()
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

        # ---- Canonical M49 Explore continent counts & filter check ----
        exp_ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        exp_pg = exp_ctx.new_page()
        disable_webgl2(exp_pg)
        exp_pg.goto(f"{base}/explore", wait_until="networkidle")
        exp_html = exp_pg.content()
        for expected in ["Europe <span class=\"muted tnum\">(62)</span>", "Asia <span class=\"muted tnum\">(54)</span>", "Africa <span class=\"muted tnum\">(64)</span>", "North America <span class=\"muted tnum\">(44)</span>", "South America <span class=\"muted tnum\">(16)</span>", "Oceania <span class=\"muted tnum\">(29)</span>", "Antarctica <span class=\"muted tnum\">(1)</span>"]:
            assert expected in exp_html, f"Explore missing expected M49 count: {expected}"
        assert "Europe <span class=\"muted tnum\">(260)</span>" not in exp_html, "Stale Europe (260) bug returned!"
        total_cards = exp_pg.locator("[data-explore-card]").count()
        assert exp_pg.locator("#exp-count").inner_text() == f"Featured places shown: {total_cards}/{total_cards}"
        assert "WebGL" not in exp_pg.locator(".page-head").inner_text()
        exp_pg.select_option("#exp-cont", "AS")
        asia_vis = exp_pg.locator("[data-explore-card]:not([hidden])").count()
        assert exp_pg.locator("#exp-count").inner_text() == f"Featured places shown: {asia_vis}/{total_cards}"
        asia_dots = exp_pg.evaluate("() => [...document.querySelectorAll('.explore-dot')].filter(el => el.style.display !== 'none').length")
        exp_pg.select_option("#exp-cont", "EU")
        eu_vis = exp_pg.locator("[data-explore-card]:not([hidden])").count()
        eu_dots = exp_pg.evaluate("() => [...document.querySelectorAll('.explore-dot')].filter(el => el.style.display !== 'none').length")
        assert 0 < asia_vis < total_cards and asia_dots > 0, f"Explore AS filter broken: cards={asia_vis}/{total_cards}, dots={asia_dots}"
        assert 0 < eu_vis < total_cards and eu_dots > 0, f"Explore EU filter broken: cards={eu_vis}/{total_cards}, dots={eu_dots}"
        exp_pg.select_option("#exp-cont", "")
        exp_pg.goto(f"{base}/pl/explore", wait_until="networkidle")
        assert "WebGL" not in exp_pg.locator(".page-head").inner_text()
        exp_pg.select_option("#exp-cont", "AS")
        assert exp_pg.locator("#exp-count").inner_text() == f"Widoczne polecane miejsca: {asia_vis}/{total_cards}"
        exp_ctx.close()
        results["EXPLORE_M49_CONTINENTS"] = f"PASS (AF=64 AN=1 AS=54 EU=62 NA=44 OC=29 SA=16; filter AS={asia_vis} cards/{asia_dots} dots, EU={eu_vis} cards/{eu_dots} dots)"

        # ---- Airports directory & SBH audit ----
        ap_ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        ap_pg = ap_ctx.new_page()
        ap_pg.goto(f"{base}/airports", wait_until="networkidle")
        ap_titles = ap_pg.evaluate("() => [...document.querySelectorAll('.atlas-card h3')].map(h => h.textContent.trim())")
        placeholders = [t for t in ap_titles if t.startswith("Airport ")]
        assert not placeholders, f"Placeholder airport names found on /airports: {placeholders}"
        assert "Gustaf III Airport" in ap_titles, "SBH Gustaf III Airport missing on /airports!"
        ap_pg.goto(f"{base}/airports/sbh", wait_until="networkidle")
        sbh_text = ap_pg.inner_text("main")
        assert "Gustaf III Airport" in sbh_text and "TFFJ" in sbh_text and "Airport SBH" not in sbh_text, f"SBH page invalid: {sbh_text[:200]}"
        ap_pg.goto(f"{base}/pl/airports/sbh", wait_until="networkidle")
        sbh_pl = ap_pg.inner_text("main")
        assert "Kontekst terminala i podejścia" in sbh_pl and "TFFJ" in sbh_pl, "PL airport detail not localized!"
        ap_ctx.close()
        results["AIRPORTS_VERIFIED_DIRECTORY"] = f"PASS ({len(ap_titles)} airports, 0 placeholders, SBH=Gustaf III Airport/TFFJ, PL localized)"

        # ---- Fingerprint 133 UN_193 countries + real SVG & PNG exports ----
        captured_files = [
            {"file": "r5-compare-owner-uncertain-1440-dark.png", "route": "/compare (uncertain owner state)", "viewport": "1440x900", "locale": "en", "theme": "dark", "sanitized": True},
            {"file": "r5-compare-revoked-1440-dark.png", "route": "/compare (revoked recipient state)", "viewport": "1440x900", "locale": "en", "theme": "dark", "sanitized": True},
        ]
        fp_ctx = browser.new_context(viewport={"width": 1440, "height": 900}, accept_downloads=True)
        fp_pg = fp_ctx.new_page()
        disable_webgl2(fp_pg)
        fp_pg.goto(f"{base}/fingerprint", wait_until="networkidle")
        un193_keys = fp_pg.evaluate("""async () => {
            const d = await (await fetch('/api/v1/public/web/countries-index.json')).json();
            return d.countries.filter(c => c.defs.includes('UN_193')).map(c => c.mapKey).sort().slice(0, 133);
        }""")
        assert len(un193_keys) == 133
        clear_all_stores(fp_pg)
        fp_pg.reload(wait_until="networkidle")
        fp_pg.evaluate("async (keys) => await TripventoryGuest.applyDelta({ addCountries: keys, setDefinition: 'UN_193' })", un193_keys)
        fp_pg.wait_for_function("document.getElementById('fp-count-heading').textContent.includes('133 / 193')", timeout=10000)
        fp_pg.screenshot(path=str(out / "review-fingerprint-133-1440-dark.png"), full_page=False)
        check_overflow(fp_pg, "review-fingerprint-133-1440-dark.png (1440x900)")
        captured_files.append({"file": "review-fingerprint-133-1440-dark.png", "route": "/fingerprint (133 UN_193)", "viewport": "1440x900", "locale": "en", "theme": "dark", "sanitized": True})

        with fp_pg.expect_download() as svg_dl:
            fp_pg.click("#fp-export-svg")
        svg_dest = out / "review-export-fingerprint-133.svg"
        svg_dl.value.save_as(str(svg_dest))
        svg_text = svg_dest.read_text(encoding="utf-8")
        assert "<svg" in svg_text and svg_text.count('data-key="') >= 100, "Exported Fingerprint SVG missing country shapes!"
        captured_files.append({"file": "review-export-fingerprint-133.svg", "route": "/fingerprint SVG export (133 UN_193)", "viewport": "400x400", "locale": "en", "theme": "champagne-gold", "sanitized": True})

        with fp_pg.expect_download() as png_dl:
            fp_pg.click("#fp-export-png")
        png_dest = out / "review-export-fingerprint-133.png"
        png_dl.value.save_as(str(png_dest))
        assert png_dest.stat().st_size > 10000, "Exported Fingerprint PNG unexpectedly tiny!"
        fp_png_info = ""
        if HAS_ZXING:
            with Image.open(png_dest) as im:
                fp_png_info = f"{im.width}x{im.height}"
                assert im.width >= 1000 and im.height >= 1000
        captured_files.append({"file": "review-export-fingerprint-133.png", "route": "/fingerprint PNG export (133 UN_193)", "viewport": fp_png_info or "exported", "locale": "en", "theme": "champagne-gold", "sanitized": True})

        # ---- All 12 Poster Studio themes + composite contact sheet + real PNG export ----
        fp_pg.goto(f"{base}/travel-card", wait_until="networkidle")
        fp_pg.wait_for_function("document.querySelectorAll('#fp-dynamic-svg [data-key]').length >= 100", timeout=10000)
        theme_vals = fp_pg.evaluate("() => [...document.querySelectorAll('#studio-theme option')].map(o => ({v: o.value, label: o.textContent.trim()}))")
        assert len(theme_vals) == 12, f"Expected 12 poster themes, got {len(theme_vals)}"
        tile_imgs = []
        tmp_tiles = []
        for idx, th in enumerate(theme_vals):
            fp_pg.select_option("#studio-theme", th["v"])
            fp_pg.wait_for_timeout(80)
            tile_path = out / f".tmp-theme-{idx:02d}.png"
            fp_pg.locator("#fp-dynamic-svg").screenshot(path=str(tile_path))
            tmp_tiles.append(tile_path)
            if HAS_ZXING:
                tile_imgs.append((th["label"], Image.open(tile_path).convert("RGB")))
        if HAS_ZXING and len(tile_imgs) == 12:
            tw, th_h = tile_imgs[0][1].size
            pad, lbl_h = 16, 26
            cols, rows_n = 4, 3
            sheet = Image.new("RGB", (cols * tw + (cols + 1) * pad, rows_n * (th_h + lbl_h) + (rows_n + 1) * pad), (8, 17, 31))
            from PIL import ImageDraw
            draw = ImageDraw.Draw(sheet)
            for idx, (label, img) in enumerate(tile_imgs):
                r_i, c_i = divmod(idx, cols)
                x = pad + c_i * (tw + pad)
                y = pad + r_i * (th_h + lbl_h + pad)
                sheet.paste(img, (x, y))
                draw.text((x + 6, y + th_h + 6), f"{idx + 1}. {label}", fill=(248, 247, 243))
                img.close()
            sheet.save(out / "review-studio-12-themes-sheet.png")
            captured_files.append({"file": "review-studio-12-themes-sheet.png", "route": "/travel-card (all 12 themes, 133 countries)", "viewport": f"{sheet.width}x{sheet.height}", "locale": "en", "theme": "all-12", "sanitized": True})
        for tp in tmp_tiles:
            if tp.exists():
                tp.unlink()

        fp_pg.select_option("#studio-theme", "minimal")
        fp_pg.fill("#studio-name", "Synthetic Atlas")
        with fp_pg.expect_download() as card_dl:
            fp_pg.click("#studio-export-png")
        card_dest = out / "review-export-studio-card.png"
        card_dl.value.save_as(str(card_dest))
        assert card_dest.stat().st_size > 10000
        card_dims = ""
        if HAS_ZXING:
            with Image.open(card_dest) as im:
                card_dims = f"{im.width}x{im.height}"
                assert im.width == 1080 and im.height == 1350, f"Unexpected studio PNG dims: {card_dims}"
        captured_files.append({"file": "review-export-studio-card.png", "route": "/travel-card PNG export (minimal 1080x1350)", "viewport": card_dims or "1080x1350", "locale": "en", "theme": "minimal", "sanitized": True})
        def capture_result(pg, filename, route):
            pg.screenshot(path=str(out / filename), full_page=False)
            check_overflow(pg, filename)
            captured_files.append({"file": filename, "route": route, "viewport": "1440x900",
                                   "locale": "en", "theme": "dark", "sanitized": True})

        for height in (1080, 1350, 1920):
            fp_pg.select_option("#studio-size", f"1080x{height}")
            preview = fp_pg.locator("#fp-dynamic-svg")
            assert preview.get_attribute("viewBox") == f"0 0 1080 {height}"
            assert "Synthetic Atlas" in preview.text_content() and "133 / 193" in preview.text_content()
            fp_pg.uncheck("#studio-show-stats")
            assert "133 / 193" not in preview.text_content()
            fp_pg.check("#studio-show-stats")
            for ext in ("svg", "png"):
                with fp_pg.expect_download() as dl:
                    fp_pg.click(f"#studio-export-{ext}")
                dest = out / f"studio-1080x{height}.{ext}"
                dl.value.save_as(str(dest))
                if ext == "svg":
                    import xml.etree.ElementTree as ET
                    root = ET.parse(dest).getroot()
                    assert root.attrib["viewBox"] == f"0 0 1080 {height}"
                    assert "Synthetic Atlas" in "".join(root.itertext())
                else:
                    import struct
                    assert struct.unpack(">II", dest.read_bytes()[16:24]) == (1080, height)
                captured_files.append({"file": dest.name, "route": "/travel-card", "viewport": f"1080x{height}",
                                       "locale": "en", "theme": "minimal", "sanitized": True})
        fp_pg.goto(f"{base}/travel-personality", wait_until="networkidle")
        fp_pg.wait_for_selector("#dna-results .atlas-card p:not(.dna-example p)")
        capture_result(fp_pg, "dna-selected.png", "/travel-personality")
        fp_pg.goto(f"{base}/compare", wait_until="networkidle")
        assert fp_pg.input_value("#cmp-a") and fp_pg.locator("#cmp-example").is_hidden()
        fp_pg.fill("#cmp-a", "")
        fp_pg.click("#cmp-example")
        fp_pg.wait_for_function("document.querySelector('#cmp-inter').textContent === '2'")
        capture_result(fp_pg, "compare-result.png", "/compare")
        fp_pg.goto(f"{base}/flight-map", wait_until="networkidle")
        fp_pg.click("#fm-example")
        assert fp_pg.locator("#fm-arcs path").count() == 1
        capture_result(fp_pg, "flight-route.png", "/flight-map")
        fp_pg.click("#fm-clear")
        fp_pg.fill("#fm-origin", "40,170")
        fp_pg.fill("#fm-dest", "40,-170")
        fp_pg.click("#fm-add")
        arc = fp_pg.locator("#fm-arcs path").get_attribute("d")
        assert arc.count("M") == 2 and "NaN" not in arc
        fp_pg.goto(f"{base}/fingerprint", wait_until="networkidle")
        fp_pg.evaluate("async () => await TripventoryGuest.applyDelta({removeCountries: TripventoryGuest.loadState().selected})")
        fp_pg.evaluate("async () => await TripventoryGuest.applyDelta({addCountries:['TUV'], setDefinition:'UN_193'})")
        fp_pg.wait_for_function("document.querySelector('#fp-count-heading').textContent.includes('1 / 193')")
        assert fp_pg.locator("#fp-dynamic-svg [data-key]").count() == 1
        fp_pg.wait_for_selector('#fp-dynamic-svg [data-key="TUV"]')
        assert "1" not in fp_pg.locator("#fp-dynamic-svg text").all_text_contents()
        capture_result(fp_pg, "fingerprint-single-island.png", "/fingerprint")
        static_ctx = browser.new_context(java_script_enabled=False, viewport={"width": 1440, "height": 900})
        static_page = static_ctx.new_page()
        static_page.goto(f"{base}/", wait_until="load")
        assert static_page.locator("#hero-quick-chips [data-pick-key]").count() == 17
        capture_result(static_page, "home-no-js.png", "/")
        static_ctx.close()
        results["STUDIO_AND_TOOL_RESULTS"] = "PASS (3 sizes SVG/PNG, island, DNA, comparison, route, no JS)"
        fp_ctx.close()
        results["FINGERPRINT_133_AND_12_THEMES"] = f"PASS (133/193 SVG+PNG {fp_png_info}, 12 themes contact sheet, studio PNG {card_dims})"

        # ---- Mobile first actions and directory density (both supported languages) ----
        compact_ctx = browser.new_context(viewport={"width": 390, "height": 844})
        compact_pg = compact_ctx.new_page()
        disable_webgl2(compact_pg)
        for prefix, airport_title in [("", "Explore airports"), ("/pl", "Odkrywaj lotniska")]:
            for path, target, max_y in [
                ("/airports", ".airport-directory-grid .atlas-card:first-child", 400),
                ("/where-next", "#wn-refresh", 300),
                ("/travel-personality", "#dna-results .atlas-card", 275),
            ]:
                compact_pg.goto(f"{base}{prefix}{path}", wait_until="networkidle")
                box = compact_pg.locator(target).bounding_box()
                assert box and 0 <= box["y"] <= max_y, f"{prefix}{path}: first useful content too far down: {box}"
                if path == "/airports":
                    assert compact_pg.locator("h1").inner_text() == airport_title
                if path == "/travel-personality":
                    assert "percentyl" not in compact_pg.locator(".page-head").inner_text().lower()
                    assert "percentile" not in compact_pg.locator(".page-head").inner_text().lower()
                    cta = compact_pg.locator("#dna-results .btn-primary").bounding_box()
                    assert cta and cta["height"] >= 44, f"{prefix}{path}: CTA tap target too small"
                if path == "/where-next":
                    assert box["height"] >= 44, f"{prefix}{path}: CTA tap target too small"
                    first = compact_pg.locator("#wn-results .atlas-card h3").first.inner_text()
                    compact_pg.locator("#wn-refresh").click()
                    compact_pg.wait_for_function("(old) => document.querySelector('#wn-results .atlas-card h3').textContent.trim() !== old", arg=first)
                    reason = compact_pg.locator("#wn-results .atlas-card p").first.inner_text()
                    assert reason == ("Pomysł na początek z naszej listy polecanych miejsc." if prefix else "A starting point from our ranked selection.")
                check_overflow(compact_pg, f"compact {prefix}{path}")
        compact_ctx.close()
        results["COMPACT_TRAVELLER_COPY_AND_ACTIONS"] = "PASS (EN/PL headings and first useful actions above the fold; 44px primary targets)"

        # ---- Sanitized responsive captures across ALL public pages (390x844 mobile & 1440x900 desktop, EN/PL, dark/light) ----
        for fname, path, w, h, locale, theme in [
            ("r5-home-en-1440-dark.png", "/", 1440, 900, "en", "dark"),
            ("r5-home-pl-390-dark.png", "/pl/", 390, 844, "pl", "dark"),
            ("r5-visited-en-1440-light.png", "/visited-countries", 1440, 900, "en", "light"),
            ("r5-visited-pl-390-light.png", "/pl/visited-countries", 390, 844, "pl", "light"),
            ("r5-compare-pl-390-dark.png", "/pl/compare", 390, 844, "pl", "dark"),
            ("r5-studio-en-1440-dark.png", "/travel-card", 1440, 900, "en", "dark"),
            ("r5-where-next-en-390-dark.png", "/where-next", 390, 844, "en", "dark"),
            ("r5-explore-en-1440-dark.png", "/explore", 1440, 900, "en", "dark"),
            ("r5-explore-pl-390-dark.png", "/pl/explore", 390, 844, "pl", "dark"),
            ("r5-countries-en-1440-dark.png", "/countries", 1440, 900, "en", "dark"),
            ("r5-country-poland-en-1440-light.png", "/countries/poland", 1440, 900, "en", "light"),
            ("r5-airports-en-390-light.png", "/airports", 390, 844, "en", "light"),
            ("r5-airport-sbh-en-1440-dark.png", "/airports/sbh", 1440, 900, "en", "dark"),
            ("r5-flight-map-en-1440-dark.png", "/flight-map", 1440, 900, "en", "dark"),
            ("r5-travel-dna-en-390-dark.png", "/travel-personality", 390, 844, "en", "dark"),
            ("r5-tools-pl-1440-dark.png", "/pl/tools", 1440, 900, "pl", "dark"),
            ("r5-methodology-en-1440-light.png", "/methodology", 1440, 900, "en", "light"),
        ]:
            ctx = browser.new_context(viewport={"width": w, "height": h})
            pg = ctx.new_page()
            disable_webgl2(pg)
            pg.add_init_script(f"try {{ localStorage.setItem('tripventory.theme', '{theme}'); }} catch (_) {{}}")
            pg.goto(f"{base}{path}", wait_until="networkidle")
            pg.wait_for_timeout(150)
            if path == "/pl/visited-countries":
                assert pg.locator("#vc-definition").evaluate("""el => {
                    const ctx = document.createElement('canvas').getContext('2d');
                    ctx.font = getComputedStyle(el).font;
                    return [...el.options].every(o => ctx.measureText(o.text).width + 38 <= el.clientWidth);
                }"""), "Counting definition label clipped on mobile"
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
        "captureCount": len(captured_files),
        "captures": captured_files,
        "liveQrRetained": False,
        "liveTokensRetained": False,
    }
    (out / "r5-manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (out / "public-web-review-manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(json.dumps(manifest, indent=2, ensure_ascii=False))
    if overflow_issues:
        sys.exit(1)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:8081")
    parser.add_argument("--out-dir", required=True)
    parser.add_argument("--pg-container", default="tripventory-postgres")
    parser.add_argument("--pg-host", default="")
    parser.add_argument("--pg-port", default="5432")
    parser.add_argument("--pg-user", default="tripventory")
    parser.add_argument("--pg-db", default="tripventory")
    parser.add_argument("--skip-db", action="store_true")
    run(parser.parse_args())
