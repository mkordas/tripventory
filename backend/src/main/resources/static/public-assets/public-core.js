/* Tripventory Public Web Core — i18n, v2 guest state, canonical stats cache, real auth refresh & durable merge */
(function () {
  "use strict";
  const STORAGE_KEY = "tripventory.guest.v1";
  const IDB_NAME = "tripventory_public_guest_db";
  const IDB_STORE = "state";
  const IDB_KEY = "guest";
  const IDB_VERSION = 1;
  const MAX_TOMBSTONES = 300;
  const INDEX_CACHE_KEY = "tripventory.countries_index.v1";
  const PENDING_IMPORT_KEY = "tripventory.pending_import.v1";
  const ALLOWLISTED_RETURN_PATHS = new Set(["/visited-countries", "/pl/visited-countries", "/fingerprint", "/pl/fingerprint", "/travel-card", "/pl/travel-card"]);

  let memoryState = null;
  let idbDb = null;
  let idbPromise = null;
  let persistenceMode = "initializing"; // initializing | idb | memory-only
  let degradedWarned = false;
  let opChain = Promise.resolve();
  let inMemoryAccessToken = null; // NEVER persisted to localStorage, sessionStorage, URL, or logs (A1).
  let cachedIndex = null;
  let indexStatus = "idle"; // idle | loading | ready | stale | unavailable
  let cachedMapData = null;

  const syncChannel = (() => {
    try {
      return typeof BroadcastChannel === "function" ? new BroadcastChannel("tripventory.guest.sync") : null;
    } catch (_) {
      return null;
    }
  })();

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
      v: 3,
      rev: 0,
      selected: [],
      itemRevs: {},
      deletedCountryRevs: {},
      definition: "UN_193",
      wishlist: [],
      wishlistRevs: {},
      deletedWishRevs: {},
      bingo: [],
      theme: "dark",
      pendingOps: {},
      pendingOp: null,
      updatedAt: new Date().toISOString(),
    };
  }

  function pruneTombstones(map) {
    const entries = Object.entries(map || {}).filter(([, v]) => Number.isInteger(v) && v >= 0);
    if (entries.length <= MAX_TOMBSTONES) return Object.fromEntries(entries);
    entries.sort((a, b) => b[1] - a[1]);
    return Object.fromEntries(entries.slice(0, MAX_TOMBSTONES));
  }

  function normalizePendingOps(parsed) {
    const out = {};
    if (parsed.pendingOps && typeof parsed.pendingOps === "object") {
      Object.entries(parsed.pendingOps).forEach(([k, v]) => {
        if (v && typeof v === "object" && typeof v.opId === "string" && v.opId) {
          out[v.opId] = { ...v };
        }
      });
    }
    if (parsed.pendingOp && typeof parsed.pendingOp === "object" && typeof parsed.pendingOp.opId === "string" && parsed.pendingOp.opId) {
      if (!out[parsed.pendingOp.opId]) out[parsed.pendingOp.opId] = { ...parsed.pendingOp };
    }
    return out;
  }

  function latestPendingOp(ops) {
    const vals = Object.values(ops || {});
    if (!vals.length) return null;
    vals.sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0));
    return vals[0];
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
    Object.keys(itemRevs).forEach((k) => {
      const up = String(k).trim().toUpperCase();
      if (up !== k && Number.isInteger(itemRevs[k])) itemRevs[up] = itemRevs[k];
      if (!selected.includes(k)) delete itemRevs[k];
    });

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

    const pendingOps = normalizePendingOps(parsed);
    const deletedCountryRevs = pruneTombstones(
      parsed.deletedCountryRevs && typeof parsed.deletedCountryRevs === "object" ? parsed.deletedCountryRevs : {}
    );
    const deletedWishRevs = pruneTombstones(
      parsed.deletedWishRevs && typeof parsed.deletedWishRevs === "object" ? parsed.deletedWishRevs : {}
    );

    return {
      ...base,
      v: 3,
      rev,
      selected,
      itemRevs,
      deletedCountryRevs,
      wishlist,
      wishlistRevs,
      deletedWishRevs,
      bingo: Array.isArray(parsed.bingo)
        ? Array.from(new Set(parsed.bingo.filter((n) => Number.isInteger(n) && n >= 0))).sort((a, b) => a - b)
        : [],
      definition: typeof parsed.definition === "string" && parsed.definition ? parsed.definition : "UN_193",
      theme: typeof parsed.theme === "string" && parsed.theme ? parsed.theme : "dark",
      pendingOps,
      pendingOp: latestPendingOp(pendingOps),
      updatedAt: typeof parsed.updatedAt === "string" ? parsed.updatedAt : new Date().toISOString(),
    };
  }

  function cloneState(st) {
    return normalizeState(JSON.parse(JSON.stringify(st || defaultState())));
  }

  function readLegacyLocalState() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== "object") return null;
      return normalizeState(parsed);
    } catch (_) {
      return null;
    }
  }

  function setDegradedMode() {
    persistenceMode = "memory-only";
    window.dispatchEvent(new CustomEvent("tv:storage-status", { detail: { mode: persistenceMode } }));
    if (!degradedWarned) {
      degradedWarned = true;
      toast(t("js.storage.degraded_memory"));
    }
  }

  function getPersistenceMode() {
    return persistenceMode;
  }

  function applyDeltaToState(current, delta) {
    const base = normalizeState(current);
    if (!delta || typeof delta !== "object") return base;
    const nextRev = base.rev + 1;
    let selected = [...base.selected];
    const itemRevs = { ...base.itemRevs };
    const deletedCountryRevs = { ...base.deletedCountryRevs };
    let wishlist = base.wishlist.map((w) => ({ ...w }));
    const wishlistRevs = { ...base.wishlistRevs };
    const deletedWishRevs = { ...base.deletedWishRevs };
    let bingo = [...base.bingo];
    let definition = base.definition;
    let theme = base.theme;
    const pendingOps = { ...base.pendingOps };
    let changed = false;

    const addCountryKey = (raw) => {
      const k = String(raw || "").trim().toUpperCase();
      if (!k) return;
      if (!selected.includes(k)) {
        selected.push(k);
        itemRevs[k] = nextRev;
        changed = true;
      }
    };

    const removeCountryKey = (raw) => {
      const k = String(raw || "").trim().toUpperCase();
      if (!k) return;
      if (selected.includes(k)) {
        selected = selected.filter((x) => x !== k);
        delete itemRevs[k];
        deletedCountryRevs[k] = nextRev;
        changed = true;
      } else if ((deletedCountryRevs[k] || 0) < nextRev) {
        deletedCountryRevs[k] = nextRev;
      }
    };

    if (delta.clearCountries && typeof delta.clearCountries === "object") {
      const beforeRev = Number.isInteger(delta.clearCountries.beforeRev) ? delta.clearCountries.beforeRev : base.rev;
      const toRemove = selected.filter((k) => (itemRevs[k] || 0) <= beforeRev);
      toRemove.forEach(removeCountryKey);
    }

    if (Array.isArray(delta.removeCountries)) {
      delta.removeCountries.forEach(removeCountryKey);
    }
    if (Array.isArray(delta.addCountries)) {
      delta.addCountries.forEach(addCountryKey);
    }

    if (Array.isArray(delta.removeWishlist)) {
      delta.removeWishlist.forEach((raw) => {
        const slug = String(raw || "").trim();
        if (!slug) return;
        const idx = wishlist.findIndex((w) => w.slug === slug);
        if (idx >= 0) {
          wishlist.splice(idx, 1);
          delete wishlistRevs[slug];
          deletedWishRevs[slug] = nextRev;
          changed = true;
        }
      });
    }
    if (Array.isArray(delta.addWishlist)) {
      delta.addWishlist.forEach((w) => {
        if (!w || !w.slug) return;
        const slug = String(w.slug).trim();
        if (!slug) return;
        const name = String(w.name || slug);
        const existing = wishlist.find((x) => x.slug === slug);
        if (!existing) {
          wishlist.push({ slug, name });
          wishlistRevs[slug] = nextRev;
          changed = true;
        } else if (name && name !== slug && existing.name === existing.slug) {
          existing.name = name;
          changed = true;
        }
      });
    }

    if (delta.toggleBingo && Number.isInteger(delta.toggleBingo.index)) {
      const idxVal = delta.toggleBingo.index;
      const exists = bingo.includes(idxVal);
      const wantDone = typeof delta.toggleBingo.done === "boolean" ? delta.toggleBingo.done : !exists;
      if (wantDone && !exists) {
        bingo.push(idxVal);
        bingo.sort((a, b) => a - b);
        changed = true;
      } else if (!wantDone && exists) {
        bingo = bingo.filter((x) => x !== idxVal);
        changed = true;
      }
    }

    if (typeof delta.setDefinition === "string" && delta.setDefinition && delta.setDefinition !== definition) {
      definition = delta.setDefinition;
      changed = true;
    }

    if (typeof delta.setTheme === "string" && delta.setTheme && delta.setTheme !== theme) {
      theme = delta.setTheme;
      changed = true;
    }

    if (delta.setPendingOp && typeof delta.setPendingOp === "object" && delta.setPendingOp.opId) {
      pendingOps[delta.setPendingOp.opId] = { ...delta.setPendingOp };
      changed = true;
    }

    if (typeof delta.removePendingOpId === "string" && delta.removePendingOpId && pendingOps[delta.removePendingOpId]) {
      delete pendingOps[delta.removePendingOpId];
      changed = true;
    }

    if (delta.reconcileVerified && typeof delta.reconcileVerified === "object") {
      const rv = delta.reconcileVerified;
      const subC = rv.submittedCountryRevs || {};
      const subW = rv.submittedWishRevs || {};
      if (Array.isArray(rv.verifiedCountries)) {
        rv.verifiedCountries.forEach((raw) => {
          const k = String(raw || "").trim().toUpperCase();
          if (!k || !selected.includes(k)) return;
          // Preserve item if another tab removed and re-added it at a newer revision (A1/A2).
          if (Object.prototype.hasOwnProperty.call(subC, k) && itemRevs[k] === subC[k]) {
            selected = selected.filter((x) => x !== k);
            delete itemRevs[k];
            deletedCountryRevs[k] = nextRev;
            changed = true;
          }
        });
      }
      if (Array.isArray(rv.verifiedWishlist)) {
        rv.verifiedWishlist.forEach((raw) => {
          const slug = String(raw || "").trim();
          if (!slug) return;
          const idx = wishlist.findIndex((w) => w.slug === slug);
          if (idx < 0) return;
          if (Object.prototype.hasOwnProperty.call(subW, slug) && wishlistRevs[slug] === subW[slug]) {
            wishlist.splice(idx, 1);
            delete wishlistRevs[slug];
            deletedWishRevs[slug] = nextRev;
            changed = true;
          }
        });
      }
      if (rv.removeOpIfComplete && rv.opId && pendingOps[rv.opId]) {
        delete pendingOps[rv.opId];
        changed = true;
      }
    }

    if (!changed) return base;

    const prunedC = pruneTombstones(deletedCountryRevs);
    const prunedW = pruneTombstones(deletedWishRevs);
    return {
      v: 3,
      rev: nextRev,
      selected,
      itemRevs,
      deletedCountryRevs: prunedC,
      wishlist,
      wishlistRevs,
      deletedWishRevs: prunedW,
      bingo,
      definition,
      theme,
      pendingOps,
      pendingOp: latestPendingOp(pendingOps),
      updatedAt: new Date().toISOString(),
    };
  }

  function openGuestDb() {
    if (idbDb) return Promise.resolve(idbDb);
    if (idbPromise) return idbPromise;
    let idb = null;
    try {
      idb = typeof window !== "undefined" ? window.indexedDB : null;
    } catch (_) {
      idb = null;
    }
    if (!idb) {
      setDegradedMode();
      return Promise.resolve(null);
    }
    idbPromise = new Promise((resolve) => {
      let settled = false;
      const done = (db) => {
        if (settled) return;
        settled = true;
        resolve(db);
      };
      try {
        const req = idb.open(IDB_NAME, IDB_VERSION);
        req.onupgradeneeded = (ev) => {
          const db = ev.target.result;
          if (!db.objectStoreNames.contains(IDB_STORE)) {
            db.createObjectStore(IDB_STORE);
          }
        };
        req.onsuccess = (ev) => {
          idbDb = ev.target.result;
          idbDb.onversionchange = () => {
            try { idbDb.close(); } catch (_) {}
            idbDb = null;
            idbPromise = null;
          };
          persistenceMode = "idb";
          window.dispatchEvent(new CustomEvent("tv:storage-status", { detail: { mode: persistenceMode } }));
          done(idbDb);
        };
        req.onerror = () => {
          idbPromise = null;
          setDegradedMode();
          done(null);
        };
        req.onblocked = () => {
          setDegradedMode();
          done(null);
        };
      } catch (_) {
        idbPromise = null;
        setDegradedMode();
        done(null);
      }
    });
    return idbPromise;
  }

  function mirrorLegacySnapshotSafe(state) {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (raw) {
        const cur = JSON.parse(raw);
        if (cur && Number.isInteger(cur.rev) && cur.rev > state.rev) return;
      }
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
    } catch (_) {
      // Never fail committed IDB operation if localStorage quota is exhausted.
    }
  }

  function idbReadOrMigrate(db) {
    return new Promise((resolve, reject) => {
      let tx;
      let resultState = null;
      try {
        tx = db.transaction([IDB_STORE], "readwrite");
        const store = tx.objectStore(IDB_STORE);
        const getReq = store.get(IDB_KEY);
        getReq.onsuccess = () => {
          if (getReq.result && typeof getReq.result === "object") {
            resultState = normalizeState(getReq.result);
            if (getReq.result.v !== 3) {
              store.put(resultState, IDB_KEY);
            }
          } else {
            const legacy = readLegacyLocalState();
            resultState = legacy ? normalizeState(legacy) : defaultState();
            if (legacy) {
              store.put(resultState, IDB_KEY);
            }
          }
        };
        getReq.onerror = () => reject(getReq.error || new Error("idb_get_failed"));
        tx.oncomplete = () => resolve(resultState || defaultState());
        tx.onerror = () => reject(tx.error || new Error("idb_tx_failed"));
        tx.onabort = () => reject(tx.error || new Error("idb_tx_aborted"));
      } catch (err) {
        reject(err);
      }
    });
  }

  function notifyOtherTabs(rev) {
    try {
      syncChannel?.postMessage({ type: "guest-changed", rev });
    } catch (_) {}
  }

  function initAndReady() {
    if (!memoryState) {
      memoryState = readLegacyLocalState() || defaultState();
    }
    return openGuestDb().then((db) => {
      if (!db) return cloneState(memoryState);
      return idbReadOrMigrate(db).then((st) => {
        // Keep legacy localStorage intact until IDB tx committed cleanly; never erase before verify.
        memoryState = st;
        if (st.rev > 0) mirrorLegacySnapshotSafe(st);
        window.dispatchEvent(new CustomEvent("tv:guest-changed"));
        return cloneState(st);
      }).catch(() => {
        setDegradedMode();
        return cloneState(memoryState);
      });
    });
  }

  const readyPromise = initAndReady();

  function ready() {
    return readyPromise;
  }

  function loadState() {
    if (memoryState) return cloneState(memoryState);
    const legacy = readLegacyLocalState();
    memoryState = legacy || defaultState();
    return cloneState(memoryState);
  }

  let deltaSeq = 0;
  let pendingDeltas = [];

  function replayPendingDeltas(baseState) {
    return pendingDeltas.reduce((acc, entry) => applyDeltaToState(acc, entry.delta), baseState);
  }

  function refreshFromStore() {
    return openGuestDb().then((db) => {
      if (!db) return loadState();
      return new Promise((resolve) => {
        try {
          const tx = db.transaction([IDB_STORE], "readonly");
          const req = tx.objectStore(IDB_STORE).get(IDB_KEY);
          req.onsuccess = () => {
            if (req.result && typeof req.result === "object") {
              memoryState = replayPendingDeltas(normalizeState(req.result));
            }
            window.dispatchEvent(new CustomEvent("tv:guest-changed"));
            resolve(cloneState(memoryState));
          };
          req.onerror = () => resolve(loadState());
        } catch (_) {
          resolve(loadState());
        }
      });
    });
  }

  /**
   * Concurrency-safe operation-level state update (A1/A4).
   * Executes read-modify-write inside a single IndexedDB `readwrite` transaction so concurrent tabs
   * can NEVER clobber each other, and replays newer in-flight optimistic deltas so an earlier tx
   * completion never rolls back rapid subsequent user edits.
   */
  function applyDelta(delta) {
    const deltaId = ++deltaSeq;
    pendingDeltas.push({ id: deltaId, delta });
    const optimistic = applyDeltaToState(loadState(), delta);
    memoryState = optimistic;
    window.dispatchEvent(new CustomEvent("tv:guest-changed"));

    const run = async () => {
      const db = await openGuestDb();
      if (!db) {
        // Degraded memory-only mode: keep delta strictly in memory, never claim durability.
        pendingDeltas = pendingDeltas.filter((entry) => entry.id !== deltaId);
        return { state: cloneState(memoryState), persisted: false, mode: persistenceMode };
      }
      try {
        const committed = await new Promise((resolve, reject) => {
          let tx;
          let nextState = null;
          try {
            tx = db.transaction([IDB_STORE], "readwrite");
            const store = tx.objectStore(IDB_STORE);
            const getReq = store.get(IDB_KEY);
            getReq.onsuccess = () => {
              const base = (getReq.result && typeof getReq.result === "object")
                ? normalizeState(getReq.result)
                : (readLegacyLocalState() || defaultState());
              nextState = applyDeltaToState(base, delta);
              const putReq = store.put(nextState, IDB_KEY);
              putReq.onerror = () => reject(putReq.error || new Error("idb_put_failed"));
            };
            getReq.onerror = () => reject(getReq.error || new Error("idb_get_failed"));
            tx.oncomplete = () => resolve(nextState);
            tx.onerror = () => reject(tx.error || new Error("idb_tx_failed"));
            tx.onabort = () => reject(tx.error || new Error("idb_tx_aborted"));
          } catch (err) {
            reject(err);
          }
        });
        pendingDeltas = pendingDeltas.filter((entry) => entry.id !== deltaId);
        memoryState = replayPendingDeltas(committed);
        persistenceMode = "idb";
        mirrorLegacySnapshotSafe(committed);
        notifyOtherTabs(committed.rev);
        window.dispatchEvent(new CustomEvent("tv:guest-changed"));
        return { state: cloneState(memoryState), persisted: true, mode: persistenceMode };
      } catch (_) {
        pendingDeltas = pendingDeltas.filter((entry) => entry.id !== deltaId);
        setDegradedMode();
        return { state: cloneState(memoryState), persisted: false, mode: persistenceMode };
      }
    };

    const p = opChain.then(run, run);
    opChain = p.catch(() => {});
    return p;
  }

  // Backward-compatible diff shim in case any caller invokes saveState(next).
  function saveState(state) {
    const cur = loadState();
    const next = normalizeState(state);
    const delta = {};
    const addC = next.selected.filter((k) => !cur.selected.includes(k));
    const remC = cur.selected.filter((k) => !next.selected.includes(k));
    if (addC.length) delta.addCountries = addC;
    if (remC.length) delta.removeCountries = remC;
    const curW = new Set(cur.wishlist.map((w) => w.slug));
    const nextW = new Set(next.wishlist.map((w) => w.slug));
    const addW = next.wishlist.filter((w) => !curW.has(w.slug));
    const remW = cur.wishlist.filter((w) => !nextW.has(w.slug)).map((w) => w.slug);
    if (addW.length) delta.addWishlist = addW;
    if (remW.length) delta.removeWishlist = remW;
    if (next.definition !== cur.definition) delta.setDefinition = next.definition;
    if (next.theme !== cur.theme) delta.setTheme = next.theme;
    if (next.pendingOp && next.pendingOp.opId) delta.setPendingOp = next.pendingOp;
    return applyDelta(delta);
  }

  syncChannel?.addEventListener("message", (e) => {
    if (e.data && e.data.type === "guest-changed") {
      refreshFromStore();
    }
  });

  window.addEventListener("storage", (e) => {
    if (e.key === STORAGE_KEY) {
      refreshFromStore();
    }
  });

  window.addEventListener("pageshow", (ev) => {
    if (ev.persisted) refreshFromStore();
  });

  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "visible") refreshFromStore();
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
        locale: LOCALE,
        autoReturnPending: true,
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

  function consumePendingImportAutoReturn() {
    const p = getActivePendingImport();
    if (!p) return null;
    // Mark autoReturnPending false immediately on return so there is never a redirect loop.
    if (p.autoReturnPending) {
      try {
        localStorage.setItem(PENDING_IMPORT_KEY, JSON.stringify({ ...p, autoReturnPending: false }));
      } catch (_) {}
    }
    return p;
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
    ready, loadState, applyDelta, saveState, getPersistenceMode, toast,
    loadCountriesIndex, getIndexStatus, loadWorldMapData,
    computeStats, resolveAlias, foldToken, greatCircleKm,
    acquireAccessToken, authedFetch,
    recordPendingImport, clearPendingImport, getActivePendingImport, consumePendingImportAutoReturn,
  };

  // Theme toggle
  const root = document.documentElement;
  const savedTheme = (() => { try { return localStorage.getItem("tripventory.theme") || "dark"; } catch (_) { return "dark"; } })();
  root.setAttribute("data-theme", savedTheme);
  document.getElementById("theme-toggle")?.addEventListener("click", () => {
    const next = root.getAttribute("data-theme") === "dark" ? "light" : "dark";
    root.setAttribute("data-theme", next);
    try { localStorage.setItem("tripventory.theme", next); } catch (_) {}
    applyDelta({ setTheme: next });
  });

  // Wishlist ("Want to go") buttons (operation-level delta — A1)
  document.querySelectorAll("[data-wishlist-add]").forEach((btn) => {
    const slug = String(btn.getAttribute("data-wishlist-add") || "").trim();
    const name = btn.getAttribute("data-wishlist-name") || slug;
    const sync = () => {
      const exists = loadState().wishlist.some((w) => w.slug === slug);
      btn.setAttribute("aria-pressed", exists ? "true" : "false");
      btn.textContent = exists ? t("js.saved_wishlist") : t("js.want_to_go");
    };
    sync();
    window.addEventListener("tv:guest-changed", sync);
    btn.addEventListener("click", () => {
      const exists = loadState().wishlist.some((w) => w.slug === slug);
      applyDelta(exists ? { removeWishlist: [slug] } : { addWishlist: [{ slug, name }] });
      sync();
      toast(exists ? t("js.toast.wishlist_removed") : t("js.toast.wishlist_added"));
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

  // --- Durable Guest -> Account Merge Panel (A1, A2 & A4) ---
  const mergePanel = document.getElementById("guest-merge-panel");
  const saveTrigger = document.getElementById("vc-save-account");
  if (mergePanel && saveTrigger) {
    const statusEl = document.getElementById("guest-merge-status");
    const diffEl = document.getElementById("guest-merge-diff");
    const optInRow = document.getElementById("guest-merge-optin-row");
    const optInCb = document.getElementById("guest-merge-optin");
    const previewBtn = document.getElementById("guest-merge-preview-btn");
    const confirmBtn = document.getElementById("guest-merge-confirm-btn");
    const retryBtn = document.getElementById("guest-merge-retry-btn");
    const clearSavedBtn = document.getElementById("guest-merge-clear-saved-btn");
    const signinLink = document.getElementById("guest-merge-signin-link");
    const cancelBtn = document.getElementById("guest-merge-cancel-btn");

    let lastPreview = null;
    let unresolvedOp = null;
    let inFlight = false;
    let reqSeq = 0;

    function resetPreviewUi() {
      lastPreview = null;
      if (diffEl) { diffEl.replaceChildren(); diffEl.hidden = true; }
      if (optInRow) optInRow.hidden = true;
      if (optInCb) optInCb.checked = false;
      if (confirmBtn) confirmBtn.hidden = true;
      if (retryBtn) retryBtn.hidden = !unresolvedOp;
      if (clearSavedBtn) clearSavedBtn.hidden = true;
      if (signinLink) signinLink.hidden = true;
    }

    function renderDiff(data) {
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
      if (retryBtn) retryBtn.hidden = true;
      if (clearSavedBtn) clearSavedBtn.hidden = !(nothingNew && hasAlreadySaved);
      if (nothingNew && hasAlreadySaved && statusEl) {
        statusEl.textContent = t("js.merge.already_all_saved");
      }
      if (optInRow) optInRow.hidden = !data.requiresManualCountryOptIn;
      if (optInCb) optInCb.checked = false;
    }

    async function reconcileRemovedItems(verifiedCountries, verifiedWish, submittedCountryRevs, submittedWishRevs, opId, removeOpIfComplete) {
      await applyDelta({
        reconcileVerified: {
          opId,
          verifiedCountries,
          verifiedWishlist: verifiedWish,
          submittedCountryRevs,
          submittedWishRevs,
          removeOpIfComplete: !!removeOpIfComplete,
        },
      });
    }

    async function runPreview() {
      if (inFlight) return;
      inFlight = true;
      const mySeq = ++reqSeq;
      resetPreviewUi();
      await ready();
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
          const opId = unresolvedOp?.opId || st.pendingOp?.opId || makeUuid();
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
        renderDiff(data);
      } catch (_) {
        if (mySeq === reqSeq) statusEl.textContent = t("js.merge.error");
      } finally {
        inFlight = false;
      }
    }

    async function executeCommit(op, expectedAccountId, chosenCountries, chosenWish, enableOptIn) {
      if (inFlight) return;
      inFlight = true;
      const mySeq = ++reqSeq;
      if (confirmBtn) confirmBtn.disabled = true;
      if (retryBtn) retryBtn.disabled = true;
      try {
        const res = await authedFetch("/api/v1/public/guest-merge/commit", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            clientMutationId: op.opId,
            expectedAccountId,
            selectedMapKeys: chosenCountries,
            wishlistSlugs: chosenWish,
            enableManualCountryMarking: !!enableOptIn,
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
            resetPreviewUi();
            statusEl.textContent = t("js.merge.account_mismatch");
          }
          return;
        }
        if (!res.ok) {
          unresolvedOp = op;
          if (retryBtn) retryBtn.hidden = false;
          statusEl.textContent = t("js.merge.error");
          return;
        }
        const data = await res.json();
        const verifiedCountries = [...(data.verifiedCountries || data.committedCountries || [])];
        const existingCountries = [...(data.alreadyPresentCountries || data.skippedExistingCountries || [])];
        const unverifiedCountries = data.unverifiedCountries || [];
        const failedCountries = data.failedCountries || [];

        const verifiedWish = [...(data.verifiedWishlist || data.committedWishlist || [])];
        const existingWish = [...(data.alreadyPresentWishlist || data.skippedExistingWishlist || [])];
        const unverifiedWish = data.unverifiedWishlist || [];
        const failedWish = data.failedWishlist || [];

        const toClearCountries = [...verifiedCountries, ...existingCountries];
        const toClearWish = [...verifiedWish, ...existingWish];
        const unverifiedCount = unverifiedCountries.length + unverifiedWish.length;
        const failedCount = failedCountries.length + failedWish.length;
        const isFullyComplete = data.status === "ok" && unverifiedCount === 0 && failedCount === 0;

        // Strictly NEVER remove unverified or failed items from local storage (A2).
        if (toClearCountries.length || toClearWish.length || isFullyComplete) {
          await reconcileRemovedItems(
            toClearCountries,
            toClearWish,
            op.submittedCountryRevs,
            op.submittedWishRevs,
            op.opId,
            isFullyComplete
          );
        }

        if (isFullyComplete) {
          unresolvedOp = null;
          clearPendingImport();
          const msg = t("js.merge.success_full", data.persistedCountryCount || verifiedCountries.length, data.persistedWishlistCount || verifiedWish.length);
          statusEl.textContent = msg;
          toast(msg);
          resetPreviewUi();
          if (retryBtn) retryBtn.hidden = true;
        } else {
          // Retain pendingOp identity + unresolved items so retry is idempotent and never loses local data.
          const remainingCountries = [
            ...unverifiedCountries.map((x) => x.item),
            ...failedCountries.map((x) => x.item),
          ].filter((k) => chosenCountries.includes(k));
          const remainingWish = [
            ...unverifiedWish.map((x) => x.item),
            ...failedWish.map((x) => x.item),
          ].filter((s) => chosenWish.includes(s));

          const retainedOp = {
            ...op,
            expectedAccountId,
            enableManualCountryMarking: !!enableOptIn,
            selectedMapKeys: remainingCountries.length || remainingWish.length ? remainingCountries : chosenCountries,
            wishlistSlugs: remainingCountries.length || remainingWish.length ? remainingWish : chosenWish,
            status: data.status,
            unverifiedCount,
            failedCount,
          };
          unresolvedOp = retainedOp;
          await applyDelta({ setPendingOp: retainedOp });
          lastPreview = null;
          if (confirmBtn) confirmBtn.hidden = true;
          if (retryBtn) retryBtn.hidden = false;

          if (data.status === "pending_verification" && verifiedCountries.length === 0 && verifiedWish.length === 0 && failedCount === 0) {
            statusEl.textContent = t("js.merge.pending_verification", unverifiedCount);
          } else if (data.status === "partial" || unverifiedCount > 0) {
            statusEl.textContent = t(
              "js.merge.partial_verified",
              verifiedCountries.length,
              verifiedWish.length,
              unverifiedCount,
              failedCount
            );
          } else {
            statusEl.textContent = t("js.merge.failed_none", failedCount);
          }
        }
      } catch (_) {
        if (mySeq === reqSeq) {
          unresolvedOp = op;
          if (retryBtn) retryBtn.hidden = false;
          statusEl.textContent = t("js.merge.error");
        }
      } finally {
        if (confirmBtn) confirmBtn.disabled = false;
        if (retryBtn) retryBtn.disabled = false;
        inFlight = false;
      }
    }

    async function runCommit() {
      if (!lastPreview || inFlight) return;
      const chosenCountries = Array.from(diffEl?.querySelectorAll("[data-merge-country]:checked") || [])
        .map((el) => el.getAttribute("data-merge-country"));
      const chosenWish = Array.from(diffEl?.querySelectorAll("[data-merge-wish]:checked") || [])
        .map((el) => el.getAttribute("data-merge-wish"));
      if (!chosenCountries.length && !chosenWish.length) return;

      const st = loadState();
      const hash = payloadHash(chosenCountries, chosenWish);
      let op = Object.values(st.pendingOps || {}).find((p) => p.payloadHash === hash && p.expectedAccountId === lastPreview.data.accountId);
      if (!op) {
        op = {
          opId: makeUuid(),
          payloadHash: hash,
          expectedAccountId: lastPreview.data.accountId,
          enableManualCountryMarking: !!(optInCb && optInCb.checked),
          selectedMapKeys: chosenCountries,
          wishlistSlugs: chosenWish,
          submittedCountryRevs: Object.fromEntries(chosenCountries.map((k) => [k, lastPreview.submittedCountryRevs[k]])),
          submittedWishRevs: Object.fromEntries(chosenWish.map((s) => [s, lastPreview.submittedWishRevs[s]])),
          createdAt: Date.now(),
        };
        await applyDelta({ setPendingOp: op });
      }
      await executeCommit(op, lastPreview.data.accountId, chosenCountries, chosenWish, !!(optInCb && optInCb.checked));
    }

    async function runRetry() {
      const target = unresolvedOp || loadState().pendingOp;
      if (!target || !target.expectedAccountId || inFlight) {
        runPreview();
        return;
      }
      await executeCommit(
        target,
        target.expectedAccountId,
        target.selectedMapKeys || [],
        target.wishlistSlugs || [],
        !!target.enableManualCountryMarking
      );
    }

    saveTrigger.addEventListener("click", () => {
      mergePanel.hidden = false;
      mergePanel.scrollIntoView({ behavior: "smooth", block: "nearest" });
    });
    signinLink?.addEventListener("click", () => {
      const opId = unresolvedOp?.opId || loadState().pendingOp?.opId || makeUuid();
      recordPendingImport(opId);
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
    retryBtn?.addEventListener("click", runRetry);
    clearSavedBtn?.addEventListener("click", async () => {
      if (!lastPreview) return;
      const existC = (lastPreview.data.countriesAlreadyVisited || []).map((c) => c.mapKey);
      const existW = (lastPreview.data.wishlistAlreadyWanted || []).map((w) => w.slug);
      await reconcileRemovedItems(existC, existW, lastPreview.submittedCountryRevs, lastPreview.submittedWishRevs, null, false);
      resetPreviewUi();
      if (statusEl) statusEl.textContent = t("js.merge.already_all_saved");
    });

    // Wait for IDB hydration before restoring pending import state (never auto-commit, preview only — A4).
    ready().then((st) => {
      if (st.pendingOp && st.pendingOp.opId && st.pendingOp.unverifiedCount > 0) {
        unresolvedOp = st.pendingOp;
        if (retryBtn) retryBtn.hidden = false;
        if (statusEl && !statusEl.textContent) {
          statusEl.textContent = t("js.merge.pending_verification", st.pendingOp.unverifiedCount);
        }
        mergePanel.hidden = false;
      }
      const pending = consumePendingImportAutoReturn();
      if (pending) {
        mergePanel.hidden = false;
        runPreview();
      }
    });
  }
})();
