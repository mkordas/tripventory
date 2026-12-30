/* Tripventory Public Web Core — versioned guest state, search autocomplete, wishlist, theme toggle */
(function () {
  "use strict";
  const STORAGE_KEY = "tripventory.guest.v1";
  let memoryState = null;

  function defaultState() {
    return { v: 1, selected: [], definition: "UN_193", wishlist: [], bingo: [], theme: "dark", updatedAt: new Date().toISOString() };
  }

  function loadState() {
    if (memoryState) return memoryState;
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return defaultState();
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== "object" || !Array.isArray(parsed.selected)) return defaultState();
      return { ...defaultState(), ...parsed };
    } catch (_) {
      return defaultState();
    }
  }

  function saveState(state) {
    state.updatedAt = new Date().toISOString();
    memoryState = state;
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
      return true;
    } catch (_) {
      toast("Device storage unavailable — keeping changes in memory for this session.");
      return false;
    }
  }

  function toast(msg) {
    const el = document.getElementById("tv-toast");
    if (!el) return;
    el.textContent = msg;
    el.hidden = false;
    clearTimeout(toast._t);
    toast._t = setTimeout(() => { el.hidden = true; }, 2800);
  }

  window.TripventoryGuest = { loadState, saveState, toast };

  // Theme toggle (Midnight Dark default, optional Light mode)
  const root = document.documentElement;
  const savedTheme = (() => { try { return localStorage.getItem("tripventory.theme") || "dark"; } catch (_) { return "dark"; } })();
  root.setAttribute("data-theme", savedTheme);
  const toggleBtn = document.getElementById("theme-toggle");
  if (toggleBtn) {
    toggleBtn.addEventListener("click", () => {
      const next = root.getAttribute("data-theme") === "dark" ? "light" : "dark";
      root.setAttribute("data-theme", next);
      try { localStorage.setItem("tripventory.theme", next); } catch (_) {}
    });
  }

  // Wishlist ("Want to go") buttons on place pages
  document.querySelectorAll("[data-wishlist-add]").forEach((btn) => {
    const slug = btn.getAttribute("data-wishlist-add");
    const name = btn.getAttribute("data-wishlist-name") || slug;
    const sync = () => {
      const st = loadState();
      const exists = st.wishlist.some((w) => w.slug === slug);
      btn.setAttribute("aria-pressed", exists ? "true" : "false");
      btn.textContent = exists ? "Saved to wishlist" : "Want to go";
    };
    sync();
    btn.addEventListener("click", () => {
      const st = loadState();
      const idx = st.wishlist.findIndex((w) => w.slug === slug);
      if (idx >= 0) st.wishlist.splice(idx, 1);
      else st.wishlist.push({ slug, name });
      saveState(st);
      sync();
      toast(idx >= 0 ? "Removed from wishlist" : "Saved locally to your wishlist");
    });
  });

  // Global search autocomplete
  const input = document.getElementById("global-search-input");
  const box = document.getElementById("global-search-suggest");
  if (input && box) {
    const lang = document.body.getAttribute("data-locale") || "en";
    let timer = null;
    let seq = 0;
    input.addEventListener("input", () => {
      clearTimeout(timer);
      const q = input.value.trim();
      if (q.length < 2) { box.hidden = true; box.replaceChildren(); return; }
      timer = setTimeout(async () => {
        const mySeq = ++seq;
        try {
          const res = await fetch(`/api/v1/public/web/search?q=${encodeURIComponent(q)}&lang=${encodeURIComponent(lang)}`);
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
})();
