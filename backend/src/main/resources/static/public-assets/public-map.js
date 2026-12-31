/* Tripventory Public Map, Personal Fingerprint & 12-Theme Poster Studio (A5/A6 R4, zero WebGL required) */
(function () {
  "use strict";
  const G = window.TripventoryGuest;
  if (!G) return;
  const { t } = G;

  const THEMES = {
    "champagne-gold": { bg: "#08111F", fg: "#D9B978", ink: "#F8F7F3", sub: "#B6C2D6", ring: "#D9B978", style: "medallion", accent: "#78C9F5" },
    "arctic": { bg: "#0B1E2D", fg: "#78C9F5", ink: "#F0F8FF", sub: "#9CC3DC", ring: "#78C9F5", style: "contours", accent: "#FFFFFF" },
    "midnight": { bg: "#050A14", fg: "#879CF3", ink: "#E8EBF5", sub: "#9EAAC5", ring: "#879CF3", style: "radial", accent: "#32C49A" },
    "vintage-explorer": { bg: "#211B14", fg: "#E2C185", ink: "#F6EFE2", sub: "#C7B69B", ring: "#C99F57", style: "compass", accent: "#C99F57" },
    "passport": { bg: "#1B1226", fg: "#DEB878", ink: "#F8F4EC", sub: "#C3B3D1", ring: "#DEB878", style: "stamp", accent: "#E5A9B8" },
    "minimal": { bg: "#F8F7F3", fg: "#0D1624", ink: "#0D1624", sub: "#4D5B70", ring: "#9A7120", style: "grid", accent: "#9A7120" },
    "travel-dna": { bg: "#0B1F1B", fg: "#32C49A", ink: "#F1FAF7", sub: "#9CCBB9", ring: "#32C49A", style: "radar", accent: "#D9B978" },
    "boarding-pass": { bg: "#0E1B2E", fg: "#FFB96D", ink: "#F8F7F3", sub: "#B6C2D6", ring: "#78C9F5", style: "ticket", accent: "#FFB96D" },
    "museum": { bg: "#171412", fg: "#D6C4A1", ink: "#F5F2EC", sub: "#B5ABA0", ring: "#D6C4A1", style: "frame", accent: "#D6C4A1" },
    "wrapped": { bg: "#13172B", fg: "#D9B978", ink: "#FFFFFF", sub: "#B9C4E4", ring: "#32C49A", style: "banner", accent: "#32C49A" },
    "couple-edition": { bg: "#1D1320", fg: "#E5A9B8", ink: "#FDF4F6", sub: "#CBB0B9", ring: "#D9B978", style: "dual", accent: "#D9B978" },
    "world-collector": { bg: "#08111F", fg: "#32C49A", ink: "#F8F7F3", sub: "#D9B978", ring: "#D9B978", style: "crown", accent: "#D9B978" },
  };

  function formatStatsLine(stats) {
    if (stats.status === "ready" || stats.status === "stale") {
      return `${stats.count} / ${stats.denom} (${stats.pct}%)`;
    }
    if (stats.status === "unavailable") {
      return t("js.stats.unavailable", stats.totalSelected);
    }
    return t("js.stats.loading", stats.totalSelected);
  }

  // --- Homepage Hero Interactive Map (A5 honest stats) ---
  const heroMap = document.getElementById("hero-world-map");
  if (heroMap) {
    const badge = document.getElementById("hero-map-badge");
    const counter = document.getElementById("hero-counter");
    const undoBtn = document.getElementById("hero-undo");
    const saveLink = document.getElementById("hero-save");
    let indexData = null;
    let st = G.loadState();
    let isPreview = st.selected.length === 0;
    let history = [];
    const previewKeys = new Set(Array.from(heroMap.querySelectorAll(".map-land.is-preview")).map((el) => el.getAttribute("data-key")));
    const initialBadgeText = badge ? badge.textContent : t("js.preview_badge");
    const initialCounterText = counter ? counter.textContent : `${previewKeys.size}`;

    function renderHero() {
      const activeSet = new Set(st.selected);
      heroMap.querySelectorAll(".map-land").forEach((el) => {
        const key = el.getAttribute("data-key");
        if (isPreview) {
          el.classList.remove("is-selected");
          el.classList.toggle("is-preview", previewKeys.has(key));
        } else {
          el.classList.remove("is-preview");
          el.classList.toggle("is-selected", activeSet.has(key));
        }
      });
      document.querySelectorAll("#hero-quick-chips [data-pick-key]").forEach((btn) => {
        btn.setAttribute("aria-pressed", (!isPreview && activeSet.has(btn.getAttribute("data-pick-key"))) ? "true" : "false");
      });
      if (isPreview) {
        if (badge) { badge.textContent = initialBadgeText; badge.classList.remove("is-live"); }
        if (counter) counter.textContent = initialCounterText;
        if (undoBtn) undoBtn.hidden = true;
        if (saveLink) saveLink.hidden = true;
      } else {
        const stats = G.computeStats(st.selected, st.definition, indexData);
        if (badge) { badge.textContent = t("js.your_map"); badge.classList.add("is-live"); }
        if (counter) counter.textContent = (stats.status === "ready" || stats.status === "stale")
          ? `${stats.count} / ${stats.denom}`
          : `${stats.totalSelected}…`;
        if (undoBtn) undoBtn.hidden = history.length === 0;
        if (saveLink) saveLink.hidden = false;
      }
    }

    function toggleCountry(key) {
      const upper = String(key || "").trim().toUpperCase();
      if (!upper) return;
      if (isPreview) {
        isPreview = false;
        history.push({ undo: { removeCountries: [upper] }, redo: { addCountries: [upper] } });
        G.applyDelta({ addCountries: [upper] });
      } else {
        const exists = st.selected.includes(upper);
        history.push(exists
          ? { undo: { addCountries: [upper] }, redo: { removeCountries: [upper] } }
          : { undo: { removeCountries: [upper] }, redo: { addCountries: [upper] } });
        G.applyDelta(exists ? { removeCountries: [upper] } : { addCountries: [upper] });
      }
      st = G.loadState();
      renderHero();
    }

    heroMap.addEventListener("click", (e) => {
      const path = e.target.closest(".map-land");
      if (path) toggleCountry(path.getAttribute("data-key"));
    });
    heroMap.addEventListener("keydown", (e) => {
      if (e.key === "Enter" || e.key === " ") {
        const path = e.target.closest(".map-land");
        if (path) { e.preventDefault(); toggleCountry(path.getAttribute("data-key")); }
      }
    });
    document.querySelectorAll("#hero-quick-chips [data-pick-key]").forEach((btn) => {
      btn.addEventListener("click", () => toggleCountry(btn.getAttribute("data-pick-key")));
    });
    undoBtn?.addEventListener("click", () => {
      if (!history.length) return;
      const entry = history.pop();
      G.applyDelta(entry.undo);
      st = G.loadState();
      if (st.selected.length === 0) isPreview = true;
      renderHero();
    });
    window.addEventListener("tv:guest-changed", () => {
      st = G.loadState();
      isPreview = st.selected.length === 0;
      renderHero();
    });
    G.loadCountriesIndex(false).then((d) => { indexData = d; renderHero(); }).catch(() => { renderHero(); });
    renderHero();
  }

  // Country detail "I've been here" button
  document.querySelectorAll(".hero-country [data-pick-key]").forEach((btn) => {
    const key = String(btn.getAttribute("data-pick-key") || "").trim().toUpperCase();
    const sync = () => {
      const on = G.loadState().selected.includes(key);
      btn.setAttribute("aria-pressed", on ? "true" : "false");
      btn.textContent = on ? t("js.visited") : t("js.been_here");
    };
    sync();
    window.addEventListener("tv:guest-changed", sync);
    btn.addEventListener("click", () => {
      const exists = G.loadState().selected.includes(key);
      G.applyDelta(exists ? { removeCountries: [key] } : { addCountries: [key] });
      sync();
      G.toast(exists ? t("js.toast.country_removed") : t("js.toast.country_added"));
    });
  });

  // --- /visited-countries Workspace (A5 honest stats, offline fallback & retry) ---
  const vcApp = document.getElementById("visited-countries-app");
  if (vcApp) {
    const svg = document.getElementById("vc-world-map");
    const countEl = document.getElementById("vc-count");
    const denomWrap = document.getElementById("vc-denom-wrap");
    const denomEl = document.getElementById("vc-denom");
    const pctEl = document.getElementById("vc-pct");
    const statusEl = document.getElementById("vc-stats-status");
    const retryBtn = document.getElementById("vc-stats-retry");
    const outOfDefEl = document.getElementById("vc-out-of-def");
    const defSelect = document.getElementById("vc-definition");
    const filterInput = document.getElementById("vc-filter");
    const pasteInput = document.getElementById("vc-paste-input");
    const pasteBtn = document.getElementById("vc-paste-btn");
    const pastePreview = document.getElementById("vc-paste-preview");
    const pngBtn = document.getElementById("vc-export-png");
    const svgBtn = document.getElementById("vc-export-svg");

    let indexData = null;
    let st = G.loadState();
    let undoStack = [];
    let redoStack = [];
    if (defSelect && st.definition) defSelect.value = st.definition;

    function renderVc() {
      const set = new Set(st.selected);
      if (defSelect && st.definition && defSelect.value !== st.definition) defSelect.value = st.definition;
      svg.querySelectorAll(".map-land").forEach((el) => el.classList.toggle("is-selected", set.has(el.getAttribute("data-key"))));
      document.querySelectorAll("[data-pick-checkbox]").forEach((cb) => { cb.checked = set.has(cb.getAttribute("data-pick-checkbox")); });
      const def = defSelect ? defSelect.value : "UN_193";
      const stats = G.computeStats(st.selected, def, indexData);
      if (countEl) countEl.textContent = String(stats.status === "ready" || stats.status === "stale" ? stats.count : stats.totalSelected);
      if (stats.status === "ready" || stats.status === "stale") {
        if (denomWrap) denomWrap.hidden = false;
        if (denomEl) denomEl.textContent = String(stats.denom);
        if (pctEl) pctEl.textContent = `${stats.pct}%`;
        if (statusEl) {
          statusEl.textContent = stats.status === "stale" ? t("js.stats.stale") : "";
          statusEl.hidden = stats.status !== "stale";
        }
        if (retryBtn) retryBtn.hidden = stats.status !== "stale";
        if (outOfDefEl) {
          if (stats.outOfDefCount > 0) {
            outOfDefEl.textContent = t("js.stats.out_of_def", stats.outOfDefCount, def);
            outOfDefEl.hidden = false;
          } else {
            outOfDefEl.hidden = true;
          }
        }
        if (pngBtn) { pngBtn.disabled = false; pngBtn.removeAttribute("title"); }
        if (svgBtn) { svgBtn.disabled = false; svgBtn.removeAttribute("title"); }
      } else {
        if (denomWrap) denomWrap.hidden = true;
        if (outOfDefEl) outOfDefEl.hidden = true;
        if (statusEl) {
          statusEl.textContent = stats.status === "unavailable"
            ? t("js.stats.unavailable", stats.totalSelected)
            : t("js.stats.loading", stats.totalSelected);
          statusEl.hidden = false;
        }
        if (retryBtn) retryBtn.hidden = stats.status !== "unavailable";
        if (pngBtn) { pngBtn.disabled = true; pngBtn.title = t("js.stats.export_blocked"); }
        if (svgBtn) { svgBtn.disabled = false; }
      }
    }

    function loadIndex(force) {
      G.loadCountriesIndex(force).then((d) => { indexData = d; renderVc(); }).catch(() => { indexData = null; renderVc(); });
    }

    function applyUndoable(delta, undoDelta) {
      undoStack.push({ undo: undoDelta, redo: delta });
      redoStack = [];
      G.applyDelta(delta);
      st = G.loadState();
      renderVc();
    }

    function toggleVcCountry(rawKey, forceAdd) {
      const key = String(rawKey || "").trim().toUpperCase();
      if (!key) return;
      const exists = st.selected.includes(key);
      const shouldAdd = typeof forceAdd === "boolean" ? forceAdd : !exists;
      if (shouldAdd && !exists) {
        applyUndoable({ addCountries: [key] }, { removeCountries: [key] });
      } else if (!shouldAdd && exists) {
        applyUndoable({ removeCountries: [key] }, { addCountries: [key] });
      }
    }

    window.addEventListener("tv:guest-changed", () => { st = G.loadState(); renderVc(); });
    retryBtn?.addEventListener("click", () => loadIndex(true));

    svg.addEventListener("click", (e) => {
      const path = e.target.closest(".map-land");
      if (!path) return;
      toggleVcCountry(path.getAttribute("data-key"));
    });
    svg.addEventListener("keydown", (e) => {
      if (e.key === "Enter" || e.key === " ") {
        const path = e.target.closest(".map-land");
        if (!path) return;
        e.preventDefault();
        toggleVcCountry(path.getAttribute("data-key"));
      }
    });
    document.querySelectorAll("[data-pick-checkbox]").forEach((cb) => {
      cb.addEventListener("change", () => {
        toggleVcCountry(cb.getAttribute("data-pick-checkbox"), cb.checked);
      });
    });
    defSelect?.addEventListener("change", () => {
      G.applyDelta({ setDefinition: defSelect.value });
      st = G.loadState();
      renderVc();
    });
    filterInput?.addEventListener("input", () => {
      const q = filterInput.value.trim().toLowerCase();
      document.querySelectorAll("[data-country-row]").forEach((row) => {
        row.hidden = !!(q && !(row.getAttribute("data-search") || "").includes(q));
      });
    });
    document.getElementById("vc-undo")?.addEventListener("click", () => {
      if (!undoStack.length) return;
      const entry = undoStack.pop();
      redoStack.push(entry);
      G.applyDelta(entry.undo);
      st = G.loadState();
      renderVc();
    });
    document.getElementById("vc-redo")?.addEventListener("click", () => {
      if (!redoStack.length) return;
      const entry = redoStack.pop();
      undoStack.push(entry);
      G.applyDelta(entry.redo);
      st = G.loadState();
      renderVc();
    });
    document.getElementById("vc-clear")?.addEventListener("click", () => {
      if (st.selected.length && confirm(t("js.toast.clear_confirm"))) {
        const snapshotKeys = [...st.selected];
        const beforeRev = st.rev;
        applyUndoable({ clearCountries: { beforeRev } }, { addCountries: snapshotKeys });
      }
    });
    pasteBtn?.addEventListener("click", async () => {
      if (!indexData) indexData = await G.loadCountriesIndex(true);
      if (!indexData) { G.toast(t("js.stats.unavailable", st.selected.length)); return; }
      const tokens = pasteInput.value.split(/[,;\n]+/).map((s) => s.trim()).filter(Boolean);
      const matched = new Set();
      const unmatched = [];
      tokens.forEach((tok) => {
        const key = G.resolveAlias(tok, indexData);
        if (key) matched.add(key);
        else unmatched.push(tok);
      });
      pastePreview.replaceChildren();
      const p = document.createElement("p");
      p.textContent = t("js.paste.summary", matched.size) + (unmatched.length ? ` · ${t("js.paste.unmatched", unmatched.join(", "))}` : "");
      const apply = document.createElement("button");
      apply.type = "button";
      apply.className = "btn-mini gold";
      apply.textContent = t("js.paste.apply");
      apply.addEventListener("click", () => {
        const curSet = new Set(G.loadState().selected);
        const newlyAdded = [...matched].filter((k) => !curSet.has(k));
        if (newlyAdded.length) {
          applyUndoable({ addCountries: newlyAdded }, { removeCountries: newlyAdded });
        }
        pastePreview.hidden = true;
        G.toast(t("js.toast.countries_added", matched.size));
      });
      pastePreview.append(p, apply);
      pastePreview.hidden = false;
    });
    svgBtn?.addEventListener("click", () => {
      if (!st.selected.length) { G.toast(t("js.toast.empty_export")); return; }
      downloadStandaloneMapSvg(svg, THEMES["champagne-gold"], "tripventory-world-map.svg");
    });
    pngBtn?.addEventListener("click", () => {
      if (!st.selected.length) { G.toast(t("js.toast.empty_export")); return; }
      const stats = G.computeStats(st.selected, st.definition, indexData);
      if (stats.status !== "ready" && stats.status !== "stale") { G.toast(t("js.stats.export_blocked")); return; }
      exportSvgToPng(svg, 1600, 900, `Tripventory — ${stats.count} / ${stats.denom} (${stats.pct}%)`, THEMES["champagne-gold"], "tripventory-world-map.png", true);
    });
    loadIndex(false);
    renderVc();
  }

  // --- Personal Dynamic Fingerprint & 12-Theme Poster Studio (A5 + A6 R4) ---
  const dynSvg = document.getElementById("fp-dynamic-svg");
  if (dynSvg) {
    const themeSel = document.getElementById("studio-theme");
    const sizeSel = document.getElementById("studio-size");
    const nameInput = document.getElementById("studio-name");
    const showStatsCb = document.getElementById("studio-show-stats");
    const countHeading = document.getElementById("fp-count-heading");
    const summaryEl = document.getElementById("fp-summary");
    const badgeEl = document.getElementById("fp-live-badge");
    const legendEl = document.getElementById("fp-legend");
    const errRow = document.getElementById("fp-error-row");
    const errMsg = document.getElementById("fp-error-msg");
    const retryBtn = document.getElementById("fp-retry-btn");
    const exportBtns = [
      document.getElementById("fp-export-svg"),
      document.getElementById("fp-export-png"),
      document.getElementById("studio-export-svg"),
      document.getElementById("studio-export-png"),
    ].filter(Boolean);

    let mapData = null;
    let indexData = null;
    let listenersBound = false;

    function addThemeDecoration(svgNS, theme) {
      const bg = document.createElementNS(svgNS, "rect");
      bg.setAttribute("width", "400"); bg.setAttribute("height", "400"); bg.setAttribute("rx", "20"); bg.setAttribute("fill", theme.bg);
      dynSvg.appendChild(bg);

      if (theme.style === "frame") {
        const outer = document.createElementNS(svgNS, "rect");
        outer.setAttribute("x", "14"); outer.setAttribute("y", "14"); outer.setAttribute("width", "372"); outer.setAttribute("height", "372");
        outer.setAttribute("fill", "none"); outer.setAttribute("stroke", theme.ring); outer.setAttribute("stroke-width", "1.5");
        const inner = document.createElementNS(svgNS, "rect");
        inner.setAttribute("x", "22"); inner.setAttribute("y", "22"); inner.setAttribute("width", "356"); inner.setAttribute("height", "356");
        inner.setAttribute("fill", "none"); inner.setAttribute("stroke", theme.ring); inner.setAttribute("stroke-opacity", "0.4");
        dynSvg.append(outer, inner);
      } else if (theme.style === "stamp") {
        const border = document.createElementNS(svgNS, "rect");
        border.setAttribute("x", "16"); border.setAttribute("y", "16"); border.setAttribute("width", "368"); border.setAttribute("height", "368");
        border.setAttribute("rx", "12"); border.setAttribute("fill", "none"); border.setAttribute("stroke", theme.ring);
        border.setAttribute("stroke-width", "2"); border.setAttribute("stroke-dasharray", "8 6");
        dynSvg.appendChild(border);
      } else if (theme.style === "ticket") {
        const line = document.createElementNS(svgNS, "line");
        line.setAttribute("x1", "18"); line.setAttribute("y1", "386"); line.setAttribute("x2", "382"); line.setAttribute("y2", "386");
        line.setAttribute("stroke", theme.ring); line.setAttribute("stroke-dasharray", "5 5"); line.setAttribute("stroke-opacity", "0.65");
        const band = document.createElementNS(svgNS, "rect");
        band.setAttribute("x", "0"); band.setAttribute("y", "0"); band.setAttribute("width", "400"); band.setAttribute("height", "12");
        band.setAttribute("fill", theme.accent); band.setAttribute("fill-opacity", "0.45");
        dynSvg.append(band, line);
      } else if (theme.style === "grid") {
        for (let x = 40; x < 400; x += 40) {
          const l1 = document.createElementNS(svgNS, "line");
          l1.setAttribute("x1", String(x)); l1.setAttribute("y1", "0"); l1.setAttribute("x2", String(x)); l1.setAttribute("y2", "400");
          l1.setAttribute("stroke", theme.ink); l1.setAttribute("stroke-opacity", "0.06");
          const l2 = document.createElementNS(svgNS, "line");
          l2.setAttribute("x1", "0"); l2.setAttribute("y1", String(x)); l2.setAttribute("x2", "400"); l2.setAttribute("y2", String(x));
          l2.setAttribute("stroke", theme.ink); l2.setAttribute("stroke-opacity", "0.06");
          dynSvg.append(l1, l2);
        }
      } else if (theme.style === "radar" || theme.style === "compass") {
        [0, 45, 90, 135].forEach((deg) => {
          const rad = (deg * Math.PI) / 180;
          const l = document.createElementNS(svgNS, "line");
          l.setAttribute("x1", String(200 - Math.cos(rad) * 182)); l.setAttribute("y1", String(200 - Math.sin(rad) * 182));
          l.setAttribute("x2", String(200 + Math.cos(rad) * 182)); l.setAttribute("y2", String(200 + Math.sin(rad) * 182));
          l.setAttribute("stroke", theme.ring); l.setAttribute("stroke-opacity", "0.18");
          dynSvg.appendChild(l);
        });
      } else if (theme.style === "dual") {
        const c1 = document.createElementNS(svgNS, "circle");
        c1.setAttribute("cx", "184"); c1.setAttribute("cy", "200"); c1.setAttribute("r", "158");
        c1.setAttribute("fill", "none"); c1.setAttribute("stroke", theme.fg); c1.setAttribute("stroke-opacity", "0.35");
        const c2 = document.createElementNS(svgNS, "circle");
        c2.setAttribute("cx", "216"); c2.setAttribute("cy", "200"); c2.setAttribute("r", "158");
        c2.setAttribute("fill", "none"); c2.setAttribute("stroke", theme.accent); c2.setAttribute("stroke-opacity", "0.35");
        dynSvg.append(c1, c2);
      } else if (theme.style === "banner") {
        const top = document.createElementNS(svgNS, "rect");
        top.setAttribute("x", "0"); top.setAttribute("y", "0"); top.setAttribute("width", "400"); top.setAttribute("height", "12");
        top.setAttribute("fill", theme.accent);
        const bot = document.createElementNS(svgNS, "rect");
        bot.setAttribute("x", "0"); bot.setAttribute("y", "388"); bot.setAttribute("width", "400"); bot.setAttribute("height", "12");
        bot.setAttribute("fill", theme.fg);
        dynSvg.append(top, bot);
      }

      const radii = theme.style === "contours" ? [44, 78, 112, 146, 178] : [58, 104, 148, 180];
      radii.forEach((r) => {
        const c = document.createElementNS(svgNS, "circle");
        c.setAttribute("cx", "200"); c.setAttribute("cy", "200"); c.setAttribute("r", String(r));
        c.setAttribute("fill", "none"); c.setAttribute("stroke", theme.ring);
        c.setAttribute("stroke-opacity", theme.style === "minimal" ? "0.18" : "0.22");
        if (theme.style === "stamp") c.setAttribute("stroke-dasharray", "3 4");
        dynSvg.appendChild(c);
      });
    }

    // One self-contained scene for the editor and both file formats.
    function composePoster(theme, stats, ready) {
      const [w, h] = sizeSel.value.split("x").map(Number);
      const art = document.createElementNS(dynSvg.namespaceURI, "svg");
      art.append(...Array.from(dynSvg.childNodes));
      const size = Math.min(w - 96, h * 0.73);
      art.setAttribute("viewBox", "0 0 400 400");
      art.setAttribute("width", size);
      art.setAttribute("height", size);
      art.setAttribute("x", (w - size) / 2);
      art.setAttribute("y", (h - size) / 2 + h * 0.035);
      dynSvg.setAttribute("viewBox", `0 0 ${w} ${h}`);
      dynSvg.setAttribute("width", w);
      dynSvg.setAttribute("height", h);
      function add(tag, attrs, value) {
        const node = document.createElementNS(dynSvg.namespaceURI, tag);
        for (const [k, v] of Object.entries(attrs)) node.setAttribute(k, v);
        if (value) node.textContent = value;
        dynSvg.append(node);
        return node;
      }
      add("rect", { width: w, height: h, fill: theme.bg });
      dynSvg.append(art);
      const left = ["ticket", "banner", "stamp"].includes(theme.style);
      const x = left ? 60 : w / 2;
      const font = { x, "text-anchor": left ? "start" : "middle", "font-family": "sans-serif", "font-weight": 700 };
      const name = Array.from(nameInput.value.trim()).slice(0, 40).join("") || "Tripventory";
      const title = add("text", { ...font, y: h * 0.085, fill: theme.ink, "font-size": 62 }, name);
      const length = title.getComputedTextLength();
      if (length > w - 136) title.setAttribute("font-size", Math.floor(62 * (w - 136) / length));
      if (showStatsCb.checked && ready) {
        add("text", { ...font, y: h * 0.14, fill: theme.fg, "font-size": 40 }, formatStatsLine(stats));
      }
      if (theme.style === "ticket") {
        add("path", { d: `M0 ${h * 0.17}h1080`, stroke: theme.ring, "stroke-width": 3, "stroke-dasharray": "14 10" });
      } else if (theme.style === "banner") {
        add("rect", { width: w, height: 22, fill: theme.accent });
      } else if (["frame", "stamp"].includes(theme.style)) {
        add("rect", { x: 22, y: 22, width: w - 44, height: h - 44, fill: "none", stroke: theme.ring,
          "stroke-width": 3, "stroke-dasharray": theme.style === "stamp" ? "14 10" : "none" });
      }
      add("text", { ...font, y: h - 48, fill: theme.sub, "font-size": 26 }, "tripventory.app");
    }

    function renderFingerprint() {
      const st = G.loadState();
      const theme = THEMES[themeSel?.value || "champagne-gold"] || THEMES["champagne-gold"];
      // A5: Compute stats from FULL selection, NEVER filtered by drawable geometry!
      const allKeys = [...new Set(st.selected.map((k) => String(k).toUpperCase()))].sort();
      const stats = G.computeStats(allKeys, st.definition, indexData);
      const svgNS = "http://www.w3.org/2000/svg";
      dynSvg.replaceChildren();
      addThemeDecoration(svgNS, theme);

      let drawableCount = 0;
      let markerOnlyCount = 0;
      const total = Math.max(1, allKeys.length);

      allKeys.forEach((key, idx) => {
        // R4: Continuous Vogel golden-angle spiral so 60, 61, 133, and 270 pack smoothly with no abrupt ring wall.
        const maxR = total <= 1 ? 0 : total <= 12 ? 120 : total <= 65 ? 162 : 172;
        const r = total === 1 ? 0 : 32 + (maxR - 32) * Math.sqrt((idx + 0.5) / total);
        const angle = idx * 2.399963229728653;
        const cx = 200 + Math.cos(angle) * r;
        const cy = 200 + Math.sin(angle) * r;
        const cellSize = total === 1 ? 190 : Math.max(10, Math.min(44, 155 / Math.sqrt(total)));

        const pathD = mapData?.paths?.[key];
        const b = mapData?.bboxes?.[key];
        const isMarkerDiamond = !!(pathD && b && (
          pathD.includes("l1.8,-1.8l1.8,1.8l-1.8,1.8Z") ||
          ((b[2] - b[0]) < 1.8 && (b[3] - b[1]) < 1.8)
        ));
        if (pathD && b && !isMarkerDiamond) {
          drawableCount++;
          const bw = Math.max(1, b[2] - b[0]);
          const bh = Math.max(1, b[3] - b[1]);
          const rawScale = Math.min(cellSize / bw, cellSize / bh);
          const scale = total === 1 ? rawScale : Math.min(3.5, rawScale);
          const bx = (b[0] + b[2]) * 0.5;
          const by = (b[1] + b[3]) * 0.5;
          const g = document.createElementNS(svgNS, "g");
          g.setAttribute("transform", `translate(${cx.toFixed(1)},${cy.toFixed(1)}) scale(${scale.toFixed(3)}) translate(${(-bx).toFixed(1)},${(-by).toFixed(1)})`);
          const p = document.createElementNS(svgNS, "path");
          p.setAttribute("data-key", key);
          p.setAttribute("d", pathD);
          p.setAttribute("fill", theme.fg);
          p.setAttribute("fill-opacity", (0.55 + 0.42 * (1 - idx / total)).toFixed(2));
          p.setAttribute("stroke", theme.ink);
          p.setAttribute("stroke-opacity", "0.35");
          p.setAttribute("stroke-width", (0.65 / scale).toFixed(3));
          g.appendChild(p);
          dynSvg.appendChild(g);
        } else {
          // A5: Deliberate visual medallion fallback for missing silhouette or tiny island — never silently dropped or blown up into a giant square.
          markerOnlyCount++;
          const dotR = total === 1 ? 20 : Math.max(3.0, Math.min(6.0, cellSize * 0.28));
          const circ = document.createElementNS(svgNS, "circle");
          circ.setAttribute("data-key", key);
          circ.setAttribute("data-fallback-marker", "true");
          circ.setAttribute("cx", cx.toFixed(1)); circ.setAttribute("cy", cy.toFixed(1)); circ.setAttribute("r", dotR.toFixed(1));
          circ.setAttribute("fill", theme.fg);
          circ.setAttribute("fill-opacity", "0.9");
          circ.setAttribute("stroke", theme.accent || theme.ink); circ.setAttribute("stroke-width", "0.8");
          dynSvg.appendChild(circ);
          if (total <= 30) {
            const lbl = document.createElementNS(svgNS, "text");
            lbl.setAttribute("x", cx.toFixed(1)); lbl.setAttribute("y", (cy + dotR + (total === 1 ? 20 : 8)).toFixed(1));
            lbl.setAttribute("text-anchor", "middle"); lbl.setAttribute("fill", theme.ink);
            lbl.setAttribute("font-size", total === 1 ? "15" : "6.5"); lbl.setAttribute("font-family", "sans-serif");
            lbl.textContent = key.slice(0, 3);
            dynSvg.appendChild(lbl);
          }
        }
      });

      const core = document.createElementNS(svgNS, "circle");
      core.setAttribute("cx", "200"); core.setAttribute("cy", "200"); core.setAttribute("r", "19");
      core.setAttribute("fill", theme.bg); core.setAttribute("stroke", theme.ring); core.setAttribute("stroke-width", "1.8");
      const label = document.createElementNS(svgNS, "text");
      label.setAttribute("x", "200"); label.setAttribute("y", "204.5"); label.setAttribute("text-anchor", "middle");
      label.setAttribute("fill", theme.fg); label.setAttribute("font-size", "12"); label.setAttribute("font-weight", "700");
      label.setAttribute("font-family", "sans-serif");
      label.textContent = String(allKeys.length);
      if (allKeys.length > 1 && (!showStatsCb || showStatsCb.checked)) dynSvg.append(core, label);

      if (countHeading) countHeading.textContent = formatStatsLine(stats);
      if (summaryEl) summaryEl.textContent = allKeys.length ? G.pluralCountries(allKeys.length) : t("js.fp.empty");
      if (badgeEl) {
        badgeEl.textContent = allKeys.length ? t("js.your_map") : t("js.fp.empty");
        badgeEl.classList.toggle("is-live", allKeys.length > 0);
      }
      if (legendEl) {
        if (markerOnlyCount > 0) {
          legendEl.textContent = t("js.fp.selected_legend", allKeys.length, drawableCount, markerOnlyCount);
          legendEl.hidden = false;
        } else {
          legendEl.hidden = true;
        }
      }
      const statsReady = stats.status === "ready" || stats.status === "stale";
      const start = document.getElementById("studio-start");
      if (start) start.hidden = allKeys.length > 0;
      if (sizeSel) composePoster(theme, stats, statsReady && allKeys.length > 0);
      exportBtns.forEach((b) => {
        if (!allKeys.length || ((b.id.endsWith("-png") || showStatsCb?.checked) && !statsReady)) {
          b.disabled = true;
          b.title = t(allKeys.length ? "js.stats.export_blocked" : "js.toast.empty_export");
        } else {
          b.disabled = false;
          b.removeAttribute("title");
        }
      });
    }

    function bindStudioListenersOnce() {
      if (listenersBound) return;
      listenersBound = true;
      nameInput?.addEventListener("input", renderFingerprint);
      sizeSel?.addEventListener("change", renderFingerprint);
      showStatsCb?.addEventListener("change", renderFingerprint);
      themeSel?.addEventListener("change", renderFingerprint);
      window.addEventListener("tv:guest-changed", renderFingerprint);
      retryBtn?.addEventListener("click", () => loadStudioData(true));

      const handleExportSvg = () => {
        if (!G.loadState().selected.length) { G.toast(t("js.toast.empty_export")); return; }
        downloadSvg(dynSvg, sizeSel ? "tripventory-card.svg" : "tripventory-fingerprint.svg");
      };
      const handleExportPng = () => {
        const st = G.loadState();
        if (!st.selected.length) { G.toast(t("js.toast.empty_export")); return; }
        const stats = G.computeStats(st.selected, st.definition, indexData);
        if (stats.status !== "ready" && stats.status !== "stale") { G.toast(t("js.stats.export_blocked")); return; }
        const theme = THEMES[themeSel?.value || "champagne-gold"] || THEMES["champagne-gold"];
        const [w, h] = (sizeSel?.value || "1080x1350").split("x").map((n) => parseInt(n, 10));
        const rawName = (nameInput?.value || "").trim().slice(0, 40) || "Tripventory";
        const showStats = showStatsCb ? showStatsCb.checked : true;
        const caption = showStats ? `${rawName} — ${stats.count} / ${stats.denom} (${stats.pct}%)` : rawName;
        exportSvgToPng(dynSvg, w, h, caption, theme, `tripventory-card-${w}x${h}.png`, false);
      };
      document.getElementById("fp-export-svg")?.addEventListener("click", handleExportSvg);
      document.getElementById("fp-export-png")?.addEventListener("click", handleExportPng);
      document.getElementById("studio-export-svg")?.addEventListener("click", handleExportSvg);
      document.getElementById("studio-export-png")?.addEventListener("click", handleExportPng);
    }

    function loadStudioData(force) {
      Promise.all([G.loadWorldMapData(force), G.loadCountriesIndex(force)])
        .then(([md, id]) => {
          mapData = md;
          indexData = id;
          if (errRow) errRow.hidden = !!id;
          if (!id && errMsg) errMsg.textContent = t("js.stats.unavailable", G.loadState().selected.length);
          renderFingerprint();
        })
        .catch(() => {
          if (errRow) errRow.hidden = false;
          if (errMsg) errMsg.textContent = t("js.stats.unavailable", G.loadState().selected.length);
          renderFingerprint();
        });
    }

    bindStudioListenersOnce();
    loadStudioData(false);
  }

  function downloadStandaloneMapSvg(svgEl, theme, filename) {
    const clone = svgEl.cloneNode(true);
    clone.setAttribute("xmlns", "http://www.w3.org/2000/svg");
    const bg = document.createElementNS("http://www.w3.org/2000/svg", "rect");
    bg.setAttribute("width", "1000"); bg.setAttribute("height", "500"); bg.setAttribute("fill", theme.bg);
    clone.insertBefore(bg, clone.firstChild);
    clone.querySelectorAll(".map-land").forEach((el) => {
      el.setAttribute("fill", el.classList.contains("is-selected") ? theme.fg : "#1A2F49");
      el.setAttribute("stroke", theme.bg);
      el.setAttribute("stroke-width", "0.5");
    });
    downloadSvg(clone, filename);
  }

  function downloadSvg(svgEl, filename) {
    const clone = svgEl.cloneNode(true);
    clone.setAttribute("xmlns", "http://www.w3.org/2000/svg");
    triggerDownload(new Blob([new XMLSerializer().serializeToString(clone)], { type: "image/svg+xml;charset=utf-8" }), filename);
    G.toast(t("js.toast.svg_exported"));
  }

  function exportSvgToPng(svgEl, width, height, caption, theme, filename, isWorldMap) {
    const clone = svgEl.cloneNode(true);
    clone.setAttribute("xmlns", "http://www.w3.org/2000/svg");
    if (isWorldMap) {
      clone.querySelectorAll(".map-land").forEach((el) => {
        el.setAttribute("fill", el.classList.contains("is-selected") ? theme.fg : "#1A2F49");
        el.setAttribute("stroke", theme.bg);
        el.setAttribute("stroke-width", "0.5");
      });
    }
    const svgText = new XMLSerializer().serializeToString(clone);
    const img = new Image();
    const url = URL.createObjectURL(new Blob([svgText], { type: "image/svg+xml;charset=utf-8" }));
    img.onload = () => {
      const canvas = document.createElement("canvas");
      canvas.width = width; canvas.height = height;
      const ctx = canvas.getContext("2d");
      ctx.fillStyle = theme.bg;
      ctx.fillRect(0, 0, width, height);

      if (svgEl.id === "fp-dynamic-svg" && svgEl.hasAttribute("width")) {
        ctx.drawImage(img, 0, 0, width, height);
      } else {
        // Theme-specific poster accents on canvas
        if (theme.style === "banner") {
          ctx.fillStyle = theme.accent; ctx.fillRect(0, 0, width, 18);
          ctx.fillStyle = theme.fg; ctx.fillRect(0, height - 18, width, 18);
        } else if (theme.style === "frame") {
          ctx.strokeStyle = theme.ring; ctx.lineWidth = 3;
          ctx.strokeRect(32, 32, width - 64, height - 64);
        } else if (theme.style === "stamp") {
          ctx.strokeStyle = theme.ring; ctx.lineWidth = 4; ctx.setLineDash([14, 10]);
          ctx.strokeRect(28, 28, width - 56, height - 56);
          ctx.setLineDash([]);
        }

        // Auto-fit font size so long names and Polish diacritics never clip (R4)
        ctx.fillStyle = theme.ink;
        const maxTextW = width - 120;
        let fontSize = Math.round(Math.min(48, width * 0.044));
        ctx.font = `700 ${fontSize}px sans-serif`;
        while (fontSize > 22 && ctx.measureText(caption).width > maxTextW) {
          fontSize -= 2;
          ctx.font = `700 ${fontSize}px sans-serif`;
        }
        ctx.fillText(caption, 60, Math.round(height * 0.085) + fontSize * 0.35);

        const topPad = Math.round(height * 0.14);
        const bottomPad = Math.round(height * 0.09);
        const imgW = isWorldMap ? 1000 : (img.width || 400);
        const imgH = isWorldMap ? 500 : (img.height || 400);
        const scale = Math.min((width - 120) / imgW, (height - topPad - bottomPad) / imgH);
        const dw = imgW * scale;
        const dh = imgH * scale;
        ctx.drawImage(img, (width - dw) / 2, topPad + (height - topPad - bottomPad - dh) / 2, dw, dh);

        ctx.fillStyle = theme.sub;
        ctx.font = "600 24px sans-serif";
        ctx.fillText("tripventory.app", width - 250, height - 42);
      }
      URL.revokeObjectURL(url);
      canvas.toBlob((blob) => {
        if (blob) { triggerDownload(blob, filename); G.toast(t("js.toast.png_exported")); }
      }, "image/png");
    };
    img.src = url;
  }

  function triggerDownload(blob, filename) {
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    setTimeout(() => { URL.revokeObjectURL(a.href); a.remove(); }, 1000);
  }
})();
