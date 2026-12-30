/* Tripventory Public Web Core — localized copy, canonical counting model, guest storage & merge flow */
(function () {
  "use strict";
  const STORAGE_KEY = "tripventory.guest.v1";
  let memoryState = null;
  let cachedIndex = null;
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
      v: 1,
      selected: [],
      definition: "UN_193",
      wishlist: [],
      bingo: [],
      theme: "dark",
      updatedAt: new Date().toISOString(),
    };
  }

  function loadState() {
    if (memoryState) return memoryState;
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return defaultState();
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== "object" || !Array.isArray(parsed.selected)) return defaultState();
      return { ...defaultState(), ...parsed, selected: Array.from(new Set(parsed.selected.map((k) => String(k).toUpperCase()))) };
    } catch (_) {
      return defaultState();
    }
  }

  function saveState(state) {
    state.selected = Array.from(new Set((state.selected || []).map((k) => String(k).toUpperCase())));
    state.updatedAt = new Date().toISOString();
    memoryState = state;
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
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
    toast._t = setTimeout(() => { el.hidden = true; }, 3200);
  }

  async function loadCountriesIndex() {
    if (cachedIndex) return cachedIndex;
    const res = await fetch("/api/v1/public/web/countries-index.json");
    if (!res.ok) return null;
    cachedIndex = await res.json();
    return cachedIndex;
  }

  async function loadWorldMapData() {
    if (cachedMapData) return cachedMapData;
    const res = await fetch("/api/v1/public/web/world-map.json");
    if (!res.ok) return null;
    cachedMapData = await res.json();
    return cachedMapData;
  }

  /**
   * Single canonical counting calculation shared across hero, /visited-countries,
   * /fingerprint, /travel-card, /compare, and PNG/SVG exports (R2).
   * Preserves valid out-of-definition selections and never clamps percentages.
   */
  function computeStats(selectedKeys, definition, indexData) {
    const def = definition || "UN_193";
    const uniqueSel = Array.from(new Set((selectedKeys || []).map((k) => String(k).toUpperCase())));
    if (!indexData || !Array.isArray(indexData.countries)) {
      return { count: uniqueSel.length, denom: def === "ISO_249" ? 249 : def === "UN_195" ? 195 : def === "EXPANDED_270" ? 270 : 193, pct: 0, countedKeys: uniqueSel };
    }
    const memberSet = new Set();
    indexData.countries.forEach((c) => {
      if (Array.isArray(c.defs) && c.defs.includes(def)) memberSet.add(c.mapKey);
    });
    const denom = (indexData.denominators && indexData.denominators[def]) || memberSet.size;
    const countedKeys = uniqueSel.filter((k) => memberSet.has(k));
    const pct = denom > 0 ? Math.round((countedKeys.length / denom) * 100) : 0;
    return { count: countedKeys.length, denom, pct, countedKeys, totalSelected: uniqueSel.length };
  }

  function resolveAlias(raw, indexData) {
    if (!raw) return null;
    const q = String(raw).trim().toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/ł/g, "l");
    if (!q || !indexData || !Array.isArray(indexData.countries)) return null;
    const hit = indexData.countries.find((c) => {
      const en = (c.nameEn || "").toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/ł/g, "l");
      const pl = (c.namePl || "").toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/ł/g, "l");
      return (c.mapKey || "").toLowerCase() === q ||
        (c.iso2 || "").toLowerCase() === q ||
        (c.iso3 || "").toLowerCase() === q ||
        en === q || pl === q;
    });
    return hit ? hit.mapKey : null;
  }

  window.TripventoryGuest = {
    t, pluralCountries, LOCALE, PREFIX,
    loadState, saveState, toast,
    loadCountriesIndex, loadWorldMapData,
    computeStats, resolveAlias,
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

  // Wishlist ("Want to go") buttons — localized via #tv-i18n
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

  // Global search autocomplete (preserves locale prefix)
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

  // Transactional Guest -> Account Merge Panel (R3)
  const mergePanel = document.getElementById("guest-merge-panel");
  const saveTrigger = document.getElementById("vc-save-account");
  if (mergePanel && saveTrigger) {
    const statusEl = document.getElementById("guest-merge-status");
    const optInRow = document.getElementById("guest-merge-optin-row");
    const optInCb = document.getElementById("guest-merge-optin");
    const previewBtn = document.getElementById("guest-merge-preview-btn");
    const confirmBtn = document.getElementById("guest-merge-confirm-btn");
    const cancelBtn = document.getElementById("guest-merge-cancel-btn");
    let lastPreview = null;
    let pendingMutationId = null;

    saveTrigger.addEventListener("click", () => {
      mergePanel.hidden = false;
      mergePanel.scrollIntoView({ behavior: "smooth", block: "nearest" });
    });
    cancelBtn?.addEventListener("click", () => {
      mergePanel.hidden = true;
      confirmBtn.hidden = true;
      optInRow.hidden = true;
      lastPreview = null;
    });
    previewBtn?.addEventListener("click", async () => {
      const st = loadState();
      try {
        const res = await fetch("/api/v1/public/guest-merge/preview", {
          method: "POST",
          credentials: "same-origin",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ selectedMapKeys: st.selected, definition: st.definition, wishlistSlugs: st.wishlist.map((w) => w.slug) }),
        });
        if (!res.ok) {
          statusEl.textContent = t("js.merge.error");
          return;
        }
        const data = await res.json();
        lastPreview = { ...data, snapshotKeys: [...st.selected] };
        pendingMutationId = (crypto && crypto.randomUUID) ? crypto.randomUUID() : String(Date.now());
        statusEl.textContent = t("js.merge.summary", data.toAdd.length, data.alreadyVisited.length, data.unknownKeys.length, data.wishlistKeptLocalCount);
        optInRow.hidden = !data.requiresManualCountryOptIn;
        confirmBtn.hidden = data.toAdd.length === 0;
      } catch (_) {
        statusEl.textContent = t("js.merge.error");
      }
    });
    confirmBtn?.addEventListener("click", async () => {
      if (!lastPreview) return;
      try {
        const res = await fetch("/api/v1/public/guest-merge/commit", {
          method: "POST",
          credentials: "same-origin",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            clientMutationId: pendingMutationId,
            expectedAccountId: lastPreview.accountId,
            selectedMapKeys: lastPreview.toAdd,
            enableManualCountryMarking: !!(optInCb && optInCb.checked),
          }),
        });
        if (res.status === 409) {
          statusEl.textContent = t("js.merge.conflict_account");
          confirmBtn.hidden = true;
          return;
        }
        if (!res.ok) {
          statusEl.textContent = t("js.merge.error");
          return;
        }
        const data = await res.json();
        // Clear ONLY acknowledged migrated keys; preserve newer concurrent edits and failed items.
        const ack = new Set([...(data.committedKeys || []), ...(data.skippedExistingKeys || [])]);
        const fresh = loadState();
        fresh.selected = fresh.selected.filter((k) => !ack.has(k));
        saveState(fresh);
        window.dispatchEvent(new CustomEvent("tv:guest-changed"));
        statusEl.textContent = t("js.merge.success", data.persistedCount || 0);
        toast(t("js.merge.success", data.persistedCount || 0));
        confirmBtn.hidden = true;
        lastPreview = null;
      } catch (_) {
        statusEl.textContent = t("js.merge.error");
      }
    });
  }
})();
