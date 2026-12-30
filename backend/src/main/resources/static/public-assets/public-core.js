/* Tripventory Public Web Core — i18n, v2 guest state, canonical stats cache, real auth refresh & durable merge */
(function () {
  "use strict";
  const STORAGE_KEY = "tripventory.guest.v1";
  const INDEX_CACHE_KEY = "tripventory.countries_index.v1";
  const PENDING_IMPORT_KEY = "tripventory.pending_import.v1";
  const ALLOWLISTED_RETURN_PATHS = new Set(["/visited-countries", "/pl/visited-countries", "/fingerprint", "/pl/fingerprint", "/travel-card", "/pl/travel-card"]);

  let memoryState = null;
  let inMemoryAccessToken = null; // NEVER persisted to localStorage, sessionStorage, URL, or logs (A1).
  let cachedIndex = null;
  let indexStatus = "idle"; // idle | loading | ready | stale | unavailable
  let cachedMapData = null;

  const I18N = (() => {
    try {
      const node = document.getElementById("tv-i18n");
      return node ? JSON.parse(node.textContent || "{}") : {};
    } catch (_) {
      return {};
    }
  })();

  const LOCALE = I18N._locale || document.body?.getAttribute("data-locale") || "en";
  const PREFIX = typeof I18N._prefix === "string" ? I18N._prefix : (LOCALE === "pl" ? "/pl" : "");

  function t(key, ...args) {
    let out = Object.prototype.hasOwnProperty.call(I18N, key) ? I18N[key] : key;
    args.forEach((v, i) => { out = out.replaceAll(`{${i}}`, String(v)); });
    return out;
  }

  function pluralCountries(n) {
    return t(n === 1 ? "js.plural.country_one" : "js.plural.country_other", n);
  }

  function defaultState() {
    return {
      v: 2,
      rev: 0,
      selected: [],
      itemRevs: {},
      definition: "UN_193",
      wishlist: [],
      wishlistRevs: {},
      bingo: [],
      theme: "dark",
      pendingOp: null,
      updatedAt: new Date().toISOString(),
    };
  }

  function normalizeState(parsed) {
    const base = defaultState();
    if (!parsed || typeof parsed !== "object") return base;
    const rev = Number.isInteger(parsed.rev) && parsed.rev >= 0 ? parsed.rev : 0;
    const selected = Array.isArray(parsed.selected)
      ? Array.from(new Set(parsed.selected.map((k) => String(k).trim().toUpperCase()).filter(Boolean)))
      : [];
    const itemRevs = (parsed.itemRevs && typeof parsed.itemRevs === "object") ? { ...parsed.itemRevs } : {};
    selected.forEach((k) => { if (!Number.isInteger(itemRevs[k])) itemRevs[k] = rev; });
    Object.keys(itemRevs).forEach((k) => { if (!selected.includes(k)) delete itemRevs[k]; });

    const rawWish = Array.isArray(parsed.wishlist) ? parsed.wishlist : [];
    const wishSeen = new Set();
    const wishlist = [];
    rawWish.forEach((w) => {
      if (!w || !w.slug) return;
      const slug = String(w.slug).trim();
      if (!slug || wishSeen.has(slug)) return;
      wishSeen.add(slug);
      wishlist.push({ slug, name: String(w.name || slug) });
    });
    const wishlistRevs = (parsed.wishlistRevs && typeof parsed.wishlistRevs === "object") ? { ...parsed.wishlistRevs } : {};
    wishlist.forEach((w) => { if (!Number.isInteger(wishlistRevs[w.slug])) wishlistRevs[w.slug] = rev; });
    Object.keys(wishlistRevs).forEach((slug) => { if (!wishSeen.has(slug)) delete wishlistRevs[slug]; });

    return {
      ...base,
      ...parsed,
      v: 2,
      rev,
      selected,
      itemRevs,
      wishlist,
      wishlistRevs,
      bingo: Array.isArray(parsed.bingo) ? parsed.bingo : [],
      definition: typeof parsed.definition === "string" ? parsed.definition : "UN_193",
      pendingOp: (parsed.pendingOp && typeof parsed.pendingOp === "object") ? parsed.pendingOp : null,
    };
  }

  function loadState() {
    if (memoryState) return normalizeState(memoryState);
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return defaultState();
      return normalizeState(JSON.parse(raw));
    } catch (_) {
      return defaultState();
    }
  }

  function saveState(state) {
    // Re-read current persisted state to bump monotonic revision and merge per-item revisions safely.
    let disk = null;
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      disk = raw ? normalizeState(JSON.parse(raw)) : defaultState();
    } catch (_) {
      disk = memoryState ? normalizeState(memoryState) : defaultState();
    }

    const nextRev = Math.max(disk.rev, Number.isInteger(state.rev) ? state.rev : 0) + 1;
    const nextSelected = Array.from(new Set((state.selected || []).map((k) => String(k).trim().toUpperCase()).filter(Boolean)));
    const diskSet = new Set(disk.selected);
    const nextItemRevs = {};
    nextSelected.forEach((k) => {
      if (state._preserveRevs && Number.isInteger(state.itemRevs?.[k])) nextItemRevs[k] = state.itemRevs[k];
      else if (!diskSet.has(k)) nextItemRevs[k] = nextRev;
      else nextItemRevs[k] = Number.isInteger(disk.itemRevs[k]) ? disk.itemRevs[k] : nextRev;
    });

    const nextWish = [];
    const seenWish = new Set();
    const diskWishMap = new Map(disk.wishlist.map((w) => [w.slug, w]));
    (state.wishlist || []).forEach((w) => {
      if (!w || !w.slug) return;
      const slug = String(w.slug).trim();
      if (!slug || seenWish.has(slug)) return;
      seenWish.add(slug);
      nextWish.push({ slug, name: String(w.name || slug) });
    });
    const nextWishRevs = {};
    nextWish.forEach((w) => {
      if (state._preserveRevs && Number.isInteger(state.wishlistRevs?.[w.slug])) nextWishRevs[w.slug] = state.wishlistRevs[w.slug];
      else if (!diskWishMap.has(w.slug)) nextWishRevs[w.slug] = nextRev;
      else nextWishRevs[w.slug] = Number.isInteger(disk.wishlistRevs[w.slug]) ? disk.wishlistRevs[w.slug] : nextRev;
    });

    const out = {
      v: 2,
      rev: nextRev,
      selected: nextSelected,
      itemRevs: nextItemRevs,
      definition: state.definition || disk.definition || "UN_193",
      wishlist: nextWish,
      wishlistRevs: nextWishRevs,
      bingo: Array.isArray(state.bingo) ? state.bingo : disk.bingo,
      theme: state.theme || disk.theme || "dark",
      pendingOp: state.pendingOp !== undefined ? state.pendingOp : disk.pendingOp,
      updatedAt: new Date().toISOString(),
    };
    memoryState = out;
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(out));
      return true;
    } catch (_) {
      toast(t("js.toast.storage_fallback"));
      return false;
    }
  }

  window.addEventListener("storage", (e) => {
    if (e.key === STORAGE_KEY) {
      memoryState = null;
      window.dispatchEvent(new CustomEvent("tv:guest-changed"));
    }
  });

  function toast(msg) {
    const el = document.getElementById("tv-toast");
    if (!el) return;
    el.textContent = msg;
    el.hidden = false;
    clearTimeout(toast._t);
    toast._t = setTimeout(() => { el.hidden = true; }, 3400);
  }

  function isValidIndex(data) {
    return !!(
      data &&
      typeof data === "object" &&
      Array.isArray(data.countries) &&
      data.countries.length > 0 &&
      data.denominators &&
      typeof data.denominators === "object" &&
      data.countries.every((c) => c && typeof c.mapKey === "string" && Array.isArray(c.defs))
    );
  }

  function readCachedIndex() {
    try {
      const raw = localStorage.getItem(INDEX_CACHE_KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      return isValidIndex(parsed) ? parsed : null;
    } catch (_) {
      return null;
    }
  }

  async function loadCountriesIndex(forceReload) {
    if (!forceReload && cachedIndex && indexStatus === "ready") return cachedIndex;
    indexStatus = "loading";
    try {
      const res = await fetch("/api/v1/public/web/countries-index.json", { cache: forceReload ? "no-cache" : "default" });
      if (!res.ok) throw new Error("http_" + res.status);
      const data = await res.json();
      if (!isValidIndex(data)) throw new Error("malformed_index");
      cachedIndex = data;
      indexStatus = "ready";
      try { localStorage.setItem(INDEX_CACHE_KEY, JSON.stringify(data)); } catch (_) {}
      return cachedIndex;
    } catch (_) {
      const fallback = readCachedIndex();
      if (fallback) {
        cachedIndex = fallback;
        indexStatus = "stale";
        return cachedIndex;
      }
      cachedIndex = null;
      indexStatus = "unavailable";
      return null;
    }
  }

  function getIndexStatus() { return indexStatus; }

  async function loadWorldMapData(forceReload) {
    if (!forceReload && cachedMapData) return cachedMapData;
    const res = await fetch("/api/v1/public/web/world-map.json", { cache: forceReload ? "no-cache" : "default" });
    if (!res.ok) throw new Error("map_http_" + res.status);
    const data = await res.json();
    if (!data || !data.paths || typeof data.paths !== "object") throw new Error("map_malformed");
    cachedMapData = data;
    return cachedMapData;
  }

  /**
   * Canonical counting model (A5):
   * - Never guesses hardcoded denominators or 0% when definition metadata is unavailable.
   * - Distinguishes ready | stale | loading | unavailable.
   * - Preserves out-of-definition selections and reports them explicitly.
   */
  function computeStats(selectedKeys, definition, indexData) {
    const def = definition || "UN_193";
    const uniqueSel = Array.from(new Set((selectedKeys || []).map((k) => String(k).trim().toUpperCase()).filter(Boolean)));
    if (!isValidIndex(indexData)) {
      const st = indexStatus === "unavailable" ? "unavailable" : "loading";
      return {
        status: st,
        count: uniqueSel.length,
        denom: null,
        pct: null,
        countedKeys: [],
        outOfDefCount: 0,
        totalSelected: uniqueSel.length,
      };
    }
    const memberSet = new Set();
    indexData.countries.forEach((c) => {
      if (c.defs.includes(def)) memberSet.add(c.mapKey.toUpperCase());
    });
    const denom = Number.isFinite(indexData.denominators[def]) && indexData.denominators[def] > 0
      ? indexData.denominators[def]
      : memberSet.size;
    if (!denom || denom <= 0) {
      return { status: "unavailable", count: uniqueSel.length, denom: null, pct: null, countedKeys: [], outOfDefCount: 0, totalSelected: uniqueSel.length };
    }
    const countedKeys = uniqueSel.filter((k) => memberSet.has(k));
    const pct = Math.round((countedKeys.length / denom) * 100);
    return {
      status: indexStatus === "stale" ? "stale" : "ready",
      count: countedKeys.length,
      denom,
      pct,
      countedKeys,
      outOfDefCount: uniqueSel.length - countedKeys.length,
      totalSelected: uniqueSel.length,
    };
  }

  function foldToken(raw) {
    return String(raw || "").trim().toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/ł/g, "l");
  }

  function resolveAlias(raw, indexData) {
    const q = foldToken(raw);
    if (!q || !isValidIndex(indexData)) return null;
    const hit = indexData.countries.find((c) => {
      return (c.mapKey || "").toLowerCase() === q ||
        (c.iso2 || "").toLowerCase() === q ||
        (c.iso3 || "").toLowerCase() === q ||
        foldToken(c.nameEn) === q ||
        foldToken(c.namePl) === q;
    });
    return hit ? hit.mapKey : null;
  }

  function greatCircleKm(lat1, lon1, lat2, lon2) {
    const R = 6371.0088;
    const dLat = (lat2 - lat1) * Math.PI / 180;
    const dLon = (lon2 - lon1) * Math.PI / 180;
    const a = Math.sin(dLat / 2) ** 2 +
      Math.cos(lat1 * Math.PI / 180) * Math.cos(lat2 * Math.PI / 180) * Math.sin(dLon / 2) ** 2;
    return 2 * R * Math.asin(Math.min(1, Math.sqrt(a)));
  }

  // --- First-Party Cookie-Backed Auth Refresh (A1) ---
  async function acquireAccessToken(forceRefresh) {
    if (inMemoryAccessToken && !forceRefresh) return inMemoryAccessToken;
    try {
      const res = await fetch("/api/v1/auth/sessions/refresh", {
        method: "POST",
        credentials: "same-origin",
        headers: {
          "Content-Type": "application/json",
          "X-Tripventory-Session": "1",
        },
        body: JSON.stringify({ refreshToken: null, deliveryMode: "COOKIE" }),
      });
      if (!res.ok) {
        inMemoryAccessToken = null;
        return null;
      }
      const data = await res.json();
      inMemoryAccessToken = typeof data?.accessToken === "string" && data.accessToken ? data.accessToken : null;
      return inMemoryAccessToken;
    } catch (_) {
      inMemoryAccessToken = null;
      return null;
    }
  }

  async function authedFetch(url, options) {
    const token = await acquireAccessToken(false);
    const makeHeaders = (tok) => {
      const h = new Headers(options?.headers || {});
      if (tok) h.set("Authorization", "Bearer " + tok);
      return h;
    };
    let res = await fetch(url, { ...options, credentials: "same-origin", headers: makeHeaders(token) });
    if (res.status === 401) {
      const refreshed = await acquireAccessToken(true);
      if (refreshed) {
        res = await fetch(url, { ...options, credentials: "same-origin", headers: makeHeaders(refreshed) });
      }
    }
    return res;
  }

  function recordPendingImport(opId) {
    const returnPath = ALLOWLISTED_RETURN_PATHS.has(location.pathname) ? location.pathname : (PREFIX + "/visited-countries");
    try {
      localStorage.setItem(PENDING_IMPORT_KEY, JSON.stringify({
        opId,
        returnPath,
        expiresAt: Date.now() + 30 * 60 * 1000,
      }));
    } catch (_) {}
  }

  function clearPendingImport() {
    try { localStorage.removeItem(PENDING_IMPORT_KEY); } catch (_) {}
  }

  function getActivePendingImport() {
    try {
      const raw = localStorage.getItem(PENDING_IMPORT_KEY);
      if (!raw) return null;
      const p = JSON.parse(raw);
      if (!p || !p.opId || !Number.isFinite(p.expiresAt) || p.expiresAt < Date.now()) {
        clearPendingImport();
        return null;
      }
      if (!ALLOWLISTED_RETURN_PATHS.has(p.returnPath)) {
        clearPendingImport();
        return null;
      }
      return p;
    } catch (_) {
      return null;
    }
  }

  function makeUuid() {
    if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") return crypto.randomUUID();
    return "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, (c) => {
      const r = (Math.random() * 16) | 0;
      return (c === "x" ? r : (r & 0x3) | 0x8).toString(16);
    });
  }

  function payloadHash(countries, wishlist) {
    return `${[...countries].sort().join(",")}|${[...wishlist].sort().join(",")}`;
  }

  window.TripventoryGuest = {
    t, pluralCountries, LOCALE, PREFIX,
    loadState, saveState, toast,
    loadCountriesIndex, getIndexStatus, loadWorldMapData,
    computeStats, resolveAlias, foldToken, greatCircleKm,
    acquireAccessToken, authedFetch,
    recordPendingImport, clearPendingImport, getActivePendingImport,
  };

  // Theme toggle
  const root = document.documentElement;
  const savedTheme = (() => { try { return localStorage.getItem("tripventory.theme") || "dark"; } catch (_) { return "dark"; } })();
  root.setAttribute("data-theme", savedTheme);
  document.getElementById("theme-toggle")?.addEventListener("click", () => {
    const next = root.getAttribute("data-theme") === "dark" ? "light" : "dark";
    root.setAttribute("data-theme", next);
    try { localStorage.setItem("tripventory.theme", next); } catch (_) {}
  });

  // Wishlist ("Want to go") buttons
  document.querySelectorAll("[data-wishlist-add]").forEach((btn) => {
    const slug = btn.getAttribute("data-wishlist-add");
    const name = btn.getAttribute("data-wishlist-name") || slug;
    const sync = () => {
      const exists = loadState().wishlist.some((w) => w.slug === slug);
      btn.setAttribute("aria-pressed", exists ? "true" : "false");
      btn.textContent = exists ? t("js.saved_wishlist") : t("js.want_to_go");
    };
    sync();
    btn.addEventListener("click", () => {
      const st = loadState();
      const idx = st.wishlist.findIndex((w) => w.slug === slug);
      if (idx >= 0) st.wishlist.splice(idx, 1);
      else st.wishlist.push({ slug, name });
      saveState(st);
      sync();
      toast(idx >= 0 ? t("js.toast.wishlist_removed") : t("js.toast.wishlist_added"));
    });
  });

  // Global search autocomplete (non-sensitive public search only)
  const input = document.getElementById("global-search-input");
  const box = document.getElementById("global-search-suggest");
  if (input && box) {
    let timer = null;
    let seq = 0;
    input.addEventListener("input", () => {
      clearTimeout(timer);
      const q = input.value.trim();
      if (q.length < 2) { box.hidden = true; box.replaceChildren(); return; }
      timer = setTimeout(async () => {
        const mySeq = ++seq;
        try {
          const res = await fetch(`/api/v1/public/web/search?q=${encodeURIComponent(q)}&lang=${encodeURIComponent(LOCALE)}`);
          if (!res.ok || mySeq !== seq) return;
          const items = await res.json();
          box.replaceChildren();
          if (!items.length) { box.hidden = true; return; }
          items.slice(0, 10).forEach((it) => {
            const a = document.createElement("a");
            a.className = "suggest-item";
            a.href = it.href;
            a.setAttribute("role", "option");
            const left = document.createElement("span");
            left.textContent = it.title;
            const right = document.createElement("span");
            right.className = "muted small";
            right.textContent = it.group;
            a.append(left, right);
            box.append(a);
          });
          box.hidden = false;
        } catch (_) {
          box.hidden = true;
        }
      }, 160);
    });
    document.addEventListener("click", (e) => {
      if (!box.contains(e.target) && e.target !== input) box.hidden = true;
    });
    input.addEventListener("keydown", (e) => {
      if (e.key === "Escape") { box.hidden = true; input.blur(); }
    });
  }

  // --- Durable Guest -> Account Merge Panel (A1 & A2) ---
  const mergePanel = document.getElementById("guest-merge-panel");
  const saveTrigger = document.getElementById("vc-save-account");
  if (mergePanel && saveTrigger) {
    const statusEl = document.getElementById("guest-merge-status");
    const diffEl = document.getElementById("guest-merge-diff");
    const optInRow = document.getElementById("guest-merge-optin-row");
    const optInCb = document.getElementById("guest-merge-optin");
    const previewBtn = document.getElementById("guest-merge-preview-btn");
    const confirmBtn = document.getElementById("guest-merge-confirm-btn");
    const clearSavedBtn = document.getElementById("guest-merge-clear-saved-btn");
    const signinLink = document.getElementById("guest-merge-signin-link");
    const cancelBtn = document.getElementById("guest-merge-cancel-btn");

    let lastPreview = null;
    let inFlight = false;
    let reqSeq = 0;

    function resetPreviewUi() {
      lastPreview = null;
      if (diffEl) { diffEl.replaceChildren(); diffEl.hidden = true; }
      if (optInRow) optInRow.hidden = true;
      if (optInCb) optInCb.checked = false;
      if (confirmBtn) confirmBtn.hidden = true;
      if (clearSavedBtn) clearSavedBtn.hidden = true;
      if (signinLink) signinLink.hidden = true;
    }

    function renderDiff(data, st) {
      if (!diffEl) return;
      diffEl.replaceChildren();
      const cAdd = data.countriesToAdd || [];
      const cExist = data.countriesAlreadyVisited || [];
      const cUnsup = data.countriesUnsupported || [];
      const wAdd = data.wishlistToAdd || [];
      const wExist = data.wishlistAlreadyWanted || [];
      const wUnsup = data.wishlistUnsupported || [];

      const summary = document.createElement("p");
      summary.className = "small";
      summary.textContent = t("js.merge.diff_header", cAdd.length, cExist.length, cUnsup.length, wAdd.length, wExist.length, wUnsup.length);
      diffEl.appendChild(summary);

      const nameOf = (item) => LOCALE === "pl" ? (item.namePl || item.nameEn || item.mapKey || item.slug) : (item.nameEn || item.mapKey || item.slug);

      if (cAdd.length) {
        const h = document.createElement("h4"); h.className = "small"; h.textContent = t("js.merge.countries_section");
        const list = document.createElement("div"); list.className = "merge-item-list";
        cAdd.forEach((c) => {
          const lbl = document.createElement("label"); lbl.className = "check-row";
          const cb = document.createElement("input"); cb.type = "checkbox"; cb.checked = true;
          cb.setAttribute("data-merge-country", c.mapKey);
          const span = document.createElement("span"); span.textContent = nameOf(c);
          lbl.append(cb, span); list.appendChild(lbl);
        });
        diffEl.append(h, list);
      }

      if (wAdd.length) {
        const h = document.createElement("h4"); h.className = "small"; h.textContent = t("js.merge.wishlist_section");
        const list = document.createElement("div"); list.className = "merge-item-list";
        wAdd.forEach((w) => {
          const lbl = document.createElement("label"); lbl.className = "check-row";
          const cb = document.createElement("input"); cb.type = "checkbox"; cb.checked = true;
          cb.setAttribute("data-merge-wish", w.slug);
          const span = document.createElement("span");
          span.textContent = nameOf(w) + (w.alreadyVisited ? ` (${t("js.merge.visited_notice")})` : "");
          lbl.append(cb, span); list.appendChild(lbl);
        });
        diffEl.append(h, list);
      }

      if (cExist.length || wExist.length) {
        const p = document.createElement("p"); p.className = "micro muted";
        const parts = [];
        if (cExist.length) parts.push(`${t("js.merge.already_visited")}: ${cExist.map(nameOf).join(", ")}`);
        if (wExist.length) parts.push(`${t("js.merge.already_wanted")}: ${wExist.map(nameOf).join(", ")}`);
        p.textContent = parts.join(" · ");
        diffEl.appendChild(p);
      }

      if (cUnsup.length || wUnsup.length) {
        const p = document.createElement("p"); p.className = "micro";
        p.style.color = "#FFB96D";
        p.textContent = `${t("js.merge.unsupported_section")}: ${[...cUnsup, ...wUnsup].join(", ")}`;
        diffEl.appendChild(p);
      }

      diffEl.hidden = false;
      const nothingNew = cAdd.length === 0 && wAdd.length === 0;
      const hasAlreadySaved = cExist.length > 0 || wExist.length > 0;
      if (confirmBtn) confirmBtn.hidden = nothingNew;
      if (clearSavedBtn) clearSavedBtn.hidden = !(nothingNew && hasAlreadySaved);
      if (nothingNew && hasAlreadySaved && statusEl) {
        statusEl.textContent = t("js.merge.already_all_saved");
      }
      if (optInRow) optInRow.hidden = !data.requiresManualCountryOptIn;
      if (optInCb) optInCb.checked = false;
    }

    function reconcileRemovedItems(verifiedCountries, verifiedWish, submittedCountryRevs, submittedWishRevs) {
      const fresh = loadState();
      const cSet = new Set(verifiedCountries.map((k) => String(k).toUpperCase()));
      const wSet = new Set(verifiedWish.map((s) => String(s)));
      fresh.selected = fresh.selected.filter((k) => {
        if (!cSet.has(k)) return true;
        // Preserve item if another tab removed & re-added it with a newer revision (A2).
        return fresh.itemRevs[k] !== submittedCountryRevs[k];
      });
      fresh.wishlist = fresh.wishlist.filter((w) => {
        if (!wSet.has(w.slug)) return true;
        return fresh.wishlistRevs[w.slug] !== submittedWishRevs[w.slug];
      });
      fresh.pendingOp = null;
      fresh._preserveRevs = true;
      saveState(fresh);
      window.dispatchEvent(new CustomEvent("tv:guest-changed"));
    }

    async function runPreview() {
      if (inFlight) return;
      inFlight = true;
      const mySeq = ++reqSeq;
      resetPreviewUi();
      const st = loadState();
      const wishSlugs = st.wishlist.map((w) => w.slug);
      try {
        const res = await authedFetch("/api/v1/public/guest-merge/preview", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            selectedMapKeys: st.selected,
            definition: st.definition,
            wishlistSlugs: wishSlugs,
          }),
        });
        if (mySeq !== reqSeq) return;
        if (res.status === 401) {
          const opId = st.pendingOp?.opId || makeUuid();
          recordPendingImport(opId);
          statusEl.textContent = t("js.merge.signin_required");
          if (signinLink) signinLink.hidden = false;
          return;
        }
        if (res.status === 403) {
          statusEl.textContent = t("js.merge.demo_forbidden");
          return;
        }
        if (res.status === 400) {
          statusEl.textContent = t("js.merge.validation_error");
          return;
        }
        if (!res.ok) {
          statusEl.textContent = t("js.merge.error");
          return;
        }
        const data = await res.json();
        clearPendingImport();
        const submittedCountryRevs = {};
        (data.countriesToAdd || []).forEach((c) => { submittedCountryRevs[c.mapKey] = st.itemRevs[c.mapKey]; });
        (data.countriesAlreadyVisited || []).forEach((c) => { submittedCountryRevs[c.mapKey] = st.itemRevs[c.mapKey]; });
        const submittedWishRevs = {};
        (data.wishlistToAdd || []).forEach((w) => { submittedWishRevs[w.slug] = st.wishlistRevs[w.slug]; });
        (data.wishlistAlreadyWanted || []).forEach((w) => { submittedWishRevs[w.slug] = st.wishlistRevs[w.slug]; });

        lastPreview = { data, submittedCountryRevs, submittedWishRevs };
        statusEl.textContent = "";
        renderDiff(data, st);
      } catch (_) {
        if (mySeq === reqSeq) statusEl.textContent = t("js.merge.error");
      } finally {
        inFlight = false;
      }
    }

    async function runCommit() {
      if (!lastPreview || inFlight) return;
      inFlight = true;
      const mySeq = ++reqSeq;
      const chosenCountries = Array.from(diffEl?.querySelectorAll("[data-merge-country]:checked") || [])
        .map((el) => el.getAttribute("data-merge-country"));
      const chosenWish = Array.from(diffEl?.querySelectorAll("[data-merge-wish]:checked") || [])
        .map((el) => el.getAttribute("data-merge-wish"));
      if (!chosenCountries.length && !chosenWish.length) { inFlight = false; return; }

      const st = loadState();
      const hash = payloadHash(chosenCountries, chosenWish);
      let op = st.pendingOp;
      if (!op || op.payloadHash !== hash) {
        op = {
          opId: makeUuid(),
          payloadHash: hash,
          submittedCountryRevs: Object.fromEntries(chosenCountries.map((k) => [k, lastPreview.submittedCountryRevs[k]])),
          submittedWishRevs: Object.fromEntries(chosenWish.map((s) => [s, lastPreview.submittedWishRevs[s]])),
          createdAt: Date.now(),
        };
        st.pendingOp = op;
        saveState(st);
      }
      if (confirmBtn) confirmBtn.disabled = true;
      try {
        const res = await authedFetch("/api/v1/public/guest-merge/commit", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            clientMutationId: op.opId,
            expectedAccountId: lastPreview.data.accountId,
            selectedMapKeys: chosenCountries,
            wishlistSlugs: chosenWish,
            enableManualCountryMarking: !!(optInCb && optInCb.checked),
          }),
        });
        if (mySeq !== reqSeq) return;
        if (res.status === 401) {
          recordPendingImport(op.opId);
          statusEl.textContent = t("js.merge.signin_required");
          if (signinLink) signinLink.hidden = false;
          return;
        }
        if (res.status === 403) {
          statusEl.textContent = t("js.merge.demo_forbidden");
          return;
        }
        if (res.status === 400) {
          statusEl.textContent = t("js.merge.validation_error");
          return;
        }
        if (res.status === 409) {
          const errBody = await res.json().catch(() => ({}));
          if (errBody.error === "manual_country_opt_in_required") {
            statusEl.textContent = t("js.merge.optin_required");
            if (optInRow) optInRow.hidden = false;
          } else {
            // account_mismatch — clear stale preview and require fresh confirmation.
            resetPreviewUi();
            statusEl.textContent = t("js.merge.account_mismatch");
          }
          return;
        }
        if (!res.ok) {
          statusEl.textContent = t("js.merge.error");
          return;
        }
        const data = await res.json();
        const verifiedCountries = [...(data.committedCountries || []), ...(data.skippedExistingCountries || [])];
        const verifiedWish = [...(data.committedWishlist || []), ...(data.skippedExistingWishlist || [])];
        const failedCount = (data.failedCountries || []).length + (data.failedWishlist || []).length;

        if (verifiedCountries.length || verifiedWish.length) {
          reconcileRemovedItems(verifiedCountries, verifiedWish, op.submittedCountryRevs, op.submittedWishRevs);
        }
        if (data.status === "ok") {
          const msg = t("js.merge.success_full", data.persistedCountryCount || 0, data.persistedWishlistCount || 0);
          statusEl.textContent = msg;
          toast(msg);
          resetPreviewUi();
        } else if (data.status === "partial") {
          statusEl.textContent = t("js.merge.partial_failure", data.persistedCountryCount || 0, data.persistedWishlistCount || 0, failedCount);
          lastPreview = null;
          if (confirmBtn) confirmBtn.hidden = true;
        } else {
          statusEl.textContent = t("js.merge.failed_none", failedCount);
        }
      } catch (_) {
        if (mySeq === reqSeq) statusEl.textContent = t("js.merge.error");
      } finally {
        if (confirmBtn) confirmBtn.disabled = false;
        inFlight = false;
      }
    }

    saveTrigger.addEventListener("click", () => {
      mergePanel.hidden = false;
      mergePanel.scrollIntoView({ behavior: "smooth", block: "nearest" });
    });
    cancelBtn?.addEventListener("click", () => {
      reqSeq++;
      clearPendingImport();
      resetPreviewUi();
      if (statusEl) statusEl.textContent = "";
      mergePanel.hidden = true;
    });
    previewBtn?.addEventListener("click", runPreview);
    confirmBtn?.addEventListener("click", runCommit);
    clearSavedBtn?.addEventListener("click", () => {
      if (!lastPreview) return;
      const existC = (lastPreview.data.countriesAlreadyVisited || []).map((c) => c.mapKey);
      const existW = (lastPreview.data.wishlistAlreadyWanted || []).map((w) => w.slug);
      reconcileRemovedItems(existC, existW, lastPreview.submittedCountryRevs, lastPreview.submittedWishRevs);
      resetPreviewUi();
      if (statusEl) statusEl.textContent = t("js.merge.already_all_saved");
    });

    // Auto-resume preview when returning from sign-in with an active opaque pending-import marker.
    const pending = getActivePendingImport();
    if (pending) {
      mergePanel.hidden = false;
      runPreview();
    }
  }
})();
