/* Tripventory Public Map, Personal Fingerprint & 12-Theme Poster Studio (zero WebGL required) */
(function () {
  "use strict";
  const G = window.TripventoryGuest;
  if (!G) return;
  const { t } = G;

  const THEMES = {
    "champagne-gold": { bg: "#08111F", fg: "#D9B978", ink: "#F8F7F3", sub: "#B6C2D6", ring: "#D9B978" },
    "arctic": { bg: "#0B1E2D", fg: "#78C9F5", ink: "#F0F8FF", sub: "#9CC3DC", ring: "#78C9F5" },
    "midnight": { bg: "#050A14", fg: "#879CF3", ink: "#E8EBF5", sub: "#9EAAC5", ring: "#879CF3" },
    "vintage-explorer": { bg: "#211B14", fg: "#E2C185", ink: "#F6EFE2", sub: "#C7B69B", ring: "#C99F57" },
    "passport": { bg: "#1B1226", fg: "#DEB878", ink: "#F8F4EC", sub: "#C3B3D1", ring: "#DEB878" },
    "minimal": { bg: "#F8F7F3", fg: "#0D1624", ink: "#0D1624", sub: "#4D5B70", ring: "#9A7120" },
    "travel-dna": { bg: "#0B1F1B", fg: "#32C49A", ink: "#F1FAF7", sub: "#9CCBB9", ring: "#32C49A" },
    "boarding-pass": { bg: "#0E1B2E", fg: "#FFB96D", ink: "#F8F7F3", sub: "#B6C2D6", ring: "#78C9F5" },
    "museum": { bg: "#171412", fg: "#D6C4A1", ink: "#F5F2EC", sub: "#B5ABA0", ring: "#D6C4A1" },
    "wrapped": { bg: "#13172B", fg: "#D9B978", ink: "#FFFFFF", sub: "#B9C4E4", ring: "#32C49A" },
    "couple-edition": { bg: "#1D1320", fg: "#E5A9B8", ink: "#FDF4F6", sub: "#CBB0B9", ring: "#D9B978" },
    "world-collector": { bg: "#08111F", fg: "#32C49A", ink: "#F8F7F3", sub: "#D9B978", ring: "#D9B978" },
  };

  // --- Homepage Hero Interactive Map (respects saved definition, R2) ---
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
    const initialCounterText = counter ? counter.textContent : `${previewKeys.size} / 193`;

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
        if (counter) counter.textContent = `${stats.count} / ${stats.denom}`;
        if (undoBtn) undoBtn.hidden = history.length === 0;
        if (saveLink) saveLink.hidden = false;
      }
    }

    function toggleCountry(key) {
      history.push([...st.selected]);
      if (isPreview) { isPreview = false; st.selected = [key]; }
      else {
        const idx = st.selected.indexOf(key);
        if (idx >= 0) st.selected.splice(idx, 1);
        else st.selected.push(key);
      }
      G.saveState(st);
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
      st.selected = history.pop();
      if (st.selected.length === 0) isPreview = true;
      G.saveState(st);
      renderHero();
    });
    G.loadCountriesIndex().then((d) => { indexData = d; renderHero(); }).catch(() => {});
    renderHero();
  }

  // Country detail "I've been here" button
  document.querySelectorAll(".hero-country [data-pick-key]").forEach((btn) => {
    const key = btn.getAttribute("data-pick-key");
    const sync = () => {
      const on = G.loadState().selected.includes(key);
      btn.setAttribute("aria-pressed", on ? "true" : "false");
      btn.textContent = on ? t("js.visited") : t("js.been_here");
    };
    sync();
    btn.addEventListener("click", () => {
      const st = G.loadState();
      const idx = st.selected.indexOf(key);
      if (idx >= 0) st.selected.splice(idx, 1);
      else st.selected.push(key);
      G.saveState(st);
      sync();
      G.toast(idx >= 0 ? t("js.toast.country_removed") : t("js.toast.country_added"));
    });
  });

  // --- /visited-countries Workspace (R2 canonical counting) ---
  const vcApp = document.getElementById("visited-countries-app");
  if (vcApp) {
    const svg = document.getElementById("vc-world-map");
    const countEl = document.getElementById("vc-count");
    const denomEl = document.getElementById("vc-denom");
    const pctEl = document.getElementById("vc-pct");
    const defSelect = document.getElementById("vc-definition");
    const filterInput = document.getElementById("vc-filter");
    const pasteInput = document.getElementById("vc-paste-input");
    const pasteBtn = document.getElementById("vc-paste-btn");
    const pastePreview = document.getElementById("vc-paste-preview");
    let indexData = null;
    let st = G.loadState();
    let undoStack = [];
    let redoStack = [];
    if (defSelect && st.definition) defSelect.value = st.definition;

    function renderVc() {
      const set = new Set(st.selected);
      svg.querySelectorAll(".map-land").forEach((el) => el.classList.toggle("is-selected", set.has(el.getAttribute("data-key"))));
      document.querySelectorAll("[data-pick-checkbox]").forEach((cb) => { cb.checked = set.has(cb.getAttribute("data-pick-checkbox")); });
      const def = defSelect ? defSelect.value : "UN_193";
      const stats = G.computeStats(st.selected, def, indexData);
      if (countEl) countEl.textContent = String(stats.count);
      if (denomEl) denomEl.textContent = String(stats.denom);
      if (pctEl) pctEl.textContent = `${stats.pct}%`;
    }

    function mutate(nextSelected) {
      undoStack.push([...st.selected]);
      redoStack = [];
      st.selected = Array.from(new Set(nextSelected));
      G.saveState(st);
      renderVc();
    }

    window.addEventListener("tv:guest-changed", () => { st = G.loadState(); renderVc(); });

    svg.addEventListener("click", (e) => {
      const path = e.target.closest(".map-land");
      if (!path) return;
      const key = path.getAttribute("data-key");
      mutate(st.selected.includes(key) ? st.selected.filter((k) => k !== key) : [...st.selected, key]);
    });
    svg.addEventListener("keydown", (e) => {
      if (e.key === "Enter" || e.key === " ") {
        const path = e.target.closest(".map-land");
        if (!path) return;
        e.preventDefault();
        const key = path.getAttribute("data-key");
        mutate(st.selected.includes(key) ? st.selected.filter((k) => k !== key) : [...st.selected, key]);
      }
    });
    document.querySelectorAll("[data-pick-checkbox]").forEach((cb) => {
      cb.addEventListener("change", () => {
        const key = cb.getAttribute("data-pick-checkbox");
        mutate(cb.checked ? [...st.selected, key] : st.selected.filter((k) => k !== key));
      });
    });
    defSelect?.addEventListener("change", () => {
      st.definition = defSelect.value;
      G.saveState(st);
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
      redoStack.push([...st.selected]);
      st.selected = undoStack.pop();
      G.saveState(st);
      renderVc();
    });
    document.getElementById("vc-redo")?.addEventListener("click", () => {
      if (!redoStack.length) return;
      undoStack.push([...st.selected]);
      st.selected = redoStack.pop();
      G.saveState(st);
      renderVc();
    });
    document.getElementById("vc-clear")?.addEventListener("click", () => {
      if (st.selected.length && confirm(t("js.toast.clear_confirm"))) mutate([]);
    });
    pasteBtn?.addEventListener("click", async () => {
      if (!indexData) indexData = await G.loadCountriesIndex();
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
        mutate([...st.selected, ...matched]);
        pastePreview.hidden = true;
        G.toast(t("js.toast.countries_added", matched.size));
      });
      pastePreview.append(p, apply);
      pastePreview.hidden = false;
    });
    document.getElementById("vc-export-svg")?.addEventListener("click", () => {
      if (!st.selected.length) { G.toast(t("js.toast.empty_export")); return; }
      downloadSvg(svg, "tripventory-world-map.svg");
    });
    document.getElementById("vc-export-png")?.addEventListener("click", () => {
      if (!st.selected.length) { G.toast(t("js.toast.empty_export")); return; }
      const stats = G.computeStats(st.selected, st.definition, indexData);
      exportSvgToPng(svg, 1600, 900, `Tripventory — ${stats.count} / ${stats.denom} (${stats.pct}%)`, THEMES["champagne-gold"], "tripventory-world-map.png");
    });
    G.loadCountriesIndex().then((d) => { indexData = d; renderVc(); }).catch(() => {});
    renderVc();
  }

  // --- Personal Dynamic Fingerprint & 12-Theme Poster Studio (R4) ---
  const dynSvg = document.getElementById("fp-dynamic-svg");
  if (dynSvg) {
    const themeSel = document.getElementById("studio-theme");
    const sizeSel = document.getElementById("studio-size");
    const nameInput = document.getElementById("studio-name");
    const showStatsCb = document.getElementById("studio-show-stats");
    const countHeading = document.getElementById("fp-count-heading");
    const summaryEl = document.getElementById("fp-summary");
    const badgeEl = document.getElementById("fp-live-badge");

    Promise.all([G.loadWorldMapData(), G.loadCountriesIndex()]).then(([mapData, indexData]) => {
      function renderFingerprint() {
        const st = G.loadState();
        const theme = THEMES[themeSel?.value || "champagne-gold"] || THEMES["champagne-gold"];
        // Canonical sort ensures identical sets in any order yield identical SVG geometry.
        const sortedKeys = [...new Set(st.selected)].filter((k) => mapData?.paths?.[k]).sort();
        const stats = G.computeStats(sortedKeys, st.definition, indexData);
        const svgNS = "http://www.w3.org/2000/svg";
        dynSvg.replaceChildren();
        const bg = document.createElementNS(svgNS, "rect");
        bg.setAttribute("width", "400"); bg.setAttribute("height", "400"); bg.setAttribute("rx", "20"); bg.setAttribute("fill", theme.bg);
        dynSvg.appendChild(bg);
        [58, 102, 144, 178].forEach((r) => {
          const c = document.createElementNS(svgNS, "circle");
          c.setAttribute("cx", "200"); c.setAttribute("cy", "200"); c.setAttribute("r", String(r));
          c.setAttribute("fill", "none"); c.setAttribute("stroke", theme.ring); c.setAttribute("stroke-opacity", "0.22");
          dynSvg.appendChild(c);
        });
        const total = Math.max(1, sortedKeys.length);
        sortedKeys.forEach((key, idx) => {
          const ring = sortedKeys.length === 1 ? 0 : idx < 6 ? 68 : idx < 18 ? 110 : idx < 50 ? 142 : 164;
          const angle = idx * 2.399963229728653;
          const cx = 200 + Math.cos(angle) * ring;
          const cy = 200 + Math.sin(angle) * ring;
          const b = mapData.bboxes[key] || [0, 0, 10, 10];
          const bw = Math.max(1, b[2] - b[0]);
          const bh = Math.max(1, b[3] - b[1]);
          const scale = sortedKeys.length === 1 ? Math.min(200 / bw, 200 / bh) : Math.min((sortedKeys.length > 60 ? 18 : 32) / bw, (sortedKeys.length > 60 ? 18 : 32) / bh);
          const bx = (b[0] + b[2]) * 0.5;
          const by = (b[1] + b[3]) * 0.5;
          const g = document.createElementNS(svgNS, "g");
          g.setAttribute("transform", `translate(${cx.toFixed(1)},${cy.toFixed(1)}) scale(${scale.toFixed(3)}) translate(${(-bx).toFixed(1)},${(-by).toFixed(1)})`);
          const p = document.createElementNS(svgNS, "path");
          p.setAttribute("data-key", key);
          p.setAttribute("d", mapData.paths[key]);
          p.setAttribute("fill", theme.fg);
          p.setAttribute("fill-opacity", (0.5 + 0.45 * (1 - idx / total)).toFixed(2));
          p.setAttribute("stroke", theme.ink);
          p.setAttribute("stroke-opacity", "0.35");
          p.setAttribute("stroke-width", (0.7 / scale).toFixed(3));
          g.appendChild(p);
          dynSvg.appendChild(g);
        });
        const core = document.createElementNS(svgNS, "circle");
        core.setAttribute("cx", "200"); core.setAttribute("cy", "200"); core.setAttribute("r", "18");
        core.setAttribute("fill", theme.bg); core.setAttribute("stroke", theme.ring); core.setAttribute("stroke-width", "1.6");
        const label = document.createElementNS(svgNS, "text");
        label.setAttribute("x", "200"); label.setAttribute("y", "205"); label.setAttribute("text-anchor", "middle");
        label.setAttribute("fill", theme.fg); label.setAttribute("font-size", "12"); label.setAttribute("font-weight", "700");
        label.textContent = String(sortedKeys.length);
        dynSvg.append(core, label);

        if (countHeading) countHeading.textContent = `${stats.count} / ${stats.denom} (${stats.pct}%)`;
        if (summaryEl) summaryEl.textContent = sortedKeys.length ? G.pluralCountries(sortedKeys.length) : t("js.fp.empty");
        if (badgeEl) {
          badgeEl.textContent = sortedKeys.length ? t("js.your_map") : t("js.fp.empty");
          badgeEl.classList.toggle("is-live", sortedKeys.length > 0);
        }
      }
      renderFingerprint();
      themeSel?.addEventListener("change", renderFingerprint);
      window.addEventListener("tv:guest-changed", renderFingerprint);

      const handleExportSvg = () => {
        if (!G.loadState().selected.length) { G.toast(t("js.toast.empty_export")); return; }
        downloadSvg(dynSvg, "tripventory-fingerprint.svg");
      };
      const handleExportPng = () => {
        const st = G.loadState();
        if (!st.selected.length) { G.toast(t("js.toast.empty_export")); return; }
        const theme = THEMES[themeSel?.value || "champagne-gold"] || THEMES["champagne-gold"];
        const [w, h] = (sizeSel?.value || "1080x1350").split("x").map((n) => parseInt(n, 10));
        const stats = G.computeStats(st.selected, st.definition, indexData);
        const rawName = (nameInput?.value || "").trim().slice(0, 40) || "Tripventory";
        const showStats = showStatsCb ? showStatsCb.checked : true;
        const caption = showStats ? `${rawName} — ${stats.count} / ${stats.denom} (${stats.pct}%)` : rawName;
        exportSvgToPng(dynSvg, w, h, caption, theme, `tripventory-card-${w}x${h}.png`);
      };
      document.getElementById("fp-export-svg")?.addEventListener("click", handleExportSvg);
      document.getElementById("fp-export-png")?.addEventListener("click", handleExportPng);
      document.getElementById("studio-export-svg")?.addEventListener("click", handleExportSvg);
      document.getElementById("studio-export-png")?.addEventListener("click", handleExportPng);
    }).catch(() => {});
  }

  function downloadSvg(svgEl, filename) {
    const clone = svgEl.cloneNode(true);
    clone.setAttribute("xmlns", "http://www.w3.org/2000/svg");
    triggerDownload(new Blob([new XMLSerializer().serializeToString(clone)], { type: "image/svg+xml;charset=utf-8" }), filename);
    G.toast(t("js.toast.svg_exported"));
  }

  function exportSvgToPng(svgEl, width, height, caption, theme, filename) {
    const clone = svgEl.cloneNode(true);
    clone.setAttribute("xmlns", "http://www.w3.org/2000/svg");
    clone.querySelectorAll(".map-land").forEach((el) => {
      el.setAttribute("fill", el.classList.contains("is-selected") ? theme.fg : "#1A2F49");
      el.setAttribute("stroke", theme.bg);
    });
    const svgText = new XMLSerializer().serializeToString(clone);
    const img = new Image();
    const url = URL.createObjectURL(new Blob([svgText], { type: "image/svg+xml;charset=utf-8" }));
    img.onload = () => {
      const canvas = document.createElement("canvas");
      canvas.width = width; canvas.height = height;
      const ctx = canvas.getContext("2d");
      ctx.fillStyle = theme.bg;
      ctx.fillRect(0, 0, width, height);
      ctx.fillStyle = theme.ink;
      ctx.font = "700 44px sans-serif";
      ctx.fillText(caption, 60, 88);
      const scale = Math.min((width - 120) / (img.width || 1000), (height - 220) / (img.height || 1000));
      const dw = (img.width || 1000) * scale;
      const dh = (img.height || 1000) * scale;
      ctx.drawImage(img, (width - dw) / 2, (height - dh) / 2 + 24, dw, dh);
      ctx.fillStyle = theme.sub;
      ctx.font = "600 24px sans-serif";
      ctx.fillText("tripventory.app", width - 240, height - 42);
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
