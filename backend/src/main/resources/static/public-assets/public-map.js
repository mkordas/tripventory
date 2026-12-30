/* Tripventory Public Map & Social Studio — zero-WebGL SVG selection + Canvas PNG/SVG export */
(function () {
  "use strict";
  const G = window.TripventoryGuest;
  if (!G) return;

  // --- Homepage Hero Interactive Map ---
  const heroMap = document.getElementById("hero-world-map");
  if (heroMap) {
    const denom = parseInt(heroMap.getAttribute("data-denominator") || "193", 10);
    const badge = document.getElementById("hero-map-badge");
    const counter = document.getElementById("hero-counter");
    const undoBtn = document.getElementById("hero-undo");
    const saveLink = document.getElementById("hero-save");
    let st = G.loadState();
    let isPreview = st.selected.length === 0;
    let history = [];
    const previewKeys = new Set(Array.from(heroMap.querySelectorAll(".map-land.is-preview")).map((el) => el.getAttribute("data-key")));
    const initialBadgeText = badge ? badge.textContent : "Preview example";
    const initialCounterText = counter ? counter.textContent : `${previewKeys.size} / ${denom}`;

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
        const on = !isPreview && activeSet.has(btn.getAttribute("data-pick-key"));
        btn.setAttribute("aria-pressed", on ? "true" : "false");
      });
      if (isPreview) {
        if (badge) { badge.textContent = initialBadgeText; badge.classList.remove("is-live"); }
        if (counter) counter.textContent = initialCounterText;
        if (undoBtn) undoBtn.hidden = true;
        if (saveLink) saveLink.hidden = true;
      } else {
        if (badge) { badge.textContent = "Your map"; badge.classList.add("is-live"); }
        if (counter) counter.textContent = `${activeSet.size} / ${denom}`;
        if (undoBtn) undoBtn.hidden = history.length === 0;
        if (saveLink) saveLink.hidden = false;
      }
    }

    function toggleCountry(key) {
      history.push([...st.selected]);
      if (isPreview) {
        isPreview = false;
        st.selected = [key];
      } else {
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
    if (undoBtn) {
      undoBtn.addEventListener("click", () => {
        if (!history.length) return;
        st.selected = history.pop();
        if (st.selected.length === 0) isPreview = true;
        G.saveState(st);
        renderHero();
      });
    }
    renderHero();
  }

  // Country detail "I've been here" button
  document.querySelectorAll(".hero-country [data-pick-key]").forEach((btn) => {
    const key = btn.getAttribute("data-pick-key");
    const sync = () => {
      const on = G.loadState().selected.includes(key);
      btn.setAttribute("aria-pressed", on ? "true" : "false");
      btn.textContent = on ? "Visited ✓" : "I've been here";
    };
    sync();
    btn.addEventListener("click", () => {
      const st = G.loadState();
      const idx = st.selected.indexOf(key);
      if (idx >= 0) st.selected.splice(idx, 1);
      else st.selected.push(key);
      G.saveState(st);
      sync();
      G.toast(idx >= 0 ? "Removed from your map" : "Added locally to your map");
    });
  });

  // --- /visited-countries Full Workspace ---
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
    let st = G.loadState();
    let undoStack = [];
    let redoStack = [];
    if (defSelect && st.definition) defSelect.value = st.definition;

    function getDenom() {
      const opt = defSelect ? defSelect.selectedOptions[0] : null;
      return opt ? parseInt(opt.getAttribute("data-denom") || "193", 10) : 193;
    }

    function renderVc() {
      const set = new Set(st.selected);
      svg.querySelectorAll(".map-land").forEach((el) => {
        el.classList.toggle("is-selected", set.has(el.getAttribute("data-key")));
      });
      document.querySelectorAll("[data-pick-checkbox]").forEach((cb) => {
        cb.checked = set.has(cb.getAttribute("data-pick-checkbox"));
      });
      const def = defSelect ? defSelect.value : "UN_193";
      let counted = 0;
      document.querySelectorAll("[data-country-row]").forEach((row) => {
        const key = row.getAttribute("data-country-row");
        const inDef = def === "EXPANDED_270" ||
          (def === "UN_193" && row.getAttribute("data-un193") === "true") ||
          (def === "UN_195" && row.getAttribute("data-un195") === "true") ||
          (def === "ISO_249" && row.getAttribute("data-iso249") === "true");
        if (inDef && set.has(key)) counted++;
      });
      const denom = getDenom();
      if (countEl) countEl.textContent = String(counted);
      if (denomEl) denomEl.textContent = String(denom);
      if (pctEl) pctEl.textContent = denom ? `${Math.round((counted / denom) * 100)}%` : "0%";
    }

    function mutate(nextSelected) {
      undoStack.push([...st.selected]);
      redoStack = [];
      st.selected = Array.from(new Set(nextSelected));
      G.saveState(st);
      renderVc();
    }

    svg.addEventListener("click", (e) => {
      const path = e.target.closest(".map-land");
      if (!path) return;
      const key = path.getAttribute("data-key");
      const next = st.selected.includes(key) ? st.selected.filter((k) => k !== key) : [...st.selected, key];
      mutate(next);
    });
    svg.addEventListener("keydown", (e) => {
      if (e.key === "Enter" || e.key === " ") {
        const path = e.target.closest(".map-land");
        if (!path) return;
        e.preventDefault();
        const key = path.getAttribute("data-key");
        const next = st.selected.includes(key) ? st.selected.filter((k) => k !== key) : [...st.selected, key];
        mutate(next);
      }
    });
    document.querySelectorAll("[data-pick-checkbox]").forEach((cb) => {
      cb.addEventListener("change", () => {
        const key = cb.getAttribute("data-pick-checkbox");
        const next = cb.checked ? [...st.selected, key] : st.selected.filter((k) => k !== key);
        mutate(next);
      });
    });
    if (defSelect) {
      defSelect.addEventListener("change", () => {
        st.definition = defSelect.value;
        G.saveState(st);
        renderVc();
      });
    }
    if (filterInput) {
      filterInput.addEventListener("input", () => {
        const q = filterInput.value.trim().toLowerCase();
        document.querySelectorAll("[data-country-row]").forEach((row) => {
          row.hidden = q && !(row.getAttribute("data-search") || "").includes(q);
        });
      });
    }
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
      if (!st.selected.length) return;
      if (confirm("Clear all selected countries from this device?")) mutate([]);
    });

    // Paste-to-select with preview
    if (pasteBtn && pasteInput && pastePreview) {
      pasteBtn.addEventListener("click", () => {
        const tokens = pasteInput.value.split(/[,;\n]+/).map((s) => s.trim().toLowerCase()).filter(Boolean);
        const rows = Array.from(document.querySelectorAll("[data-country-row]"));
        const matched = new Set();
        const unmatched = [];
        tokens.forEach((tok) => {
          const hit = rows.find((r) => {
            const words = (r.getAttribute("data-search") || "").split(/\s+/);
            return r.getAttribute("data-country-row").toLowerCase() === tok ||
              words.includes(tok) ||
              (r.getAttribute("data-search") || "").includes(tok);
          });
          if (hit) matched.add(hit.getAttribute("data-country-row"));
          else unmatched.push(tok);
        });
        pastePreview.replaceChildren();
        const p = document.createElement("p");
        p.textContent = `Matched ${matched.size} territories${unmatched.length ? ` · Unmatched: ${unmatched.join(", ")}` : ""}`;
        const apply = document.createElement("button");
        apply.type = "button";
        apply.className = "btn-mini gold";
        apply.textContent = "Add matched countries";
        apply.addEventListener("click", () => {
          mutate([...st.selected, ...matched]);
          pastePreview.hidden = true;
          G.toast(`Added ${matched.size} countries`);
        });
        pastePreview.append(p, apply);
        pastePreview.hidden = false;
      });
    }

    // Export SVG & PNG (works with WebGL2 disabled!)
    document.getElementById("vc-export-svg")?.addEventListener("click", () => downloadSvg(svg, "tripventory-world-map.svg"));
    document.getElementById("vc-export-png")?.addEventListener("click", () => exportSvgToPng(svg, 1600, 900, "Tripventory — " + (countEl?.textContent || "0") + " / " + getDenom(), "tripventory-world-map.png"));
    renderVc();
  }

  // --- Social Studio / Fingerprint Export ---
  const studioApp = document.getElementById("social-studio-app");
  if (studioApp) {
    const preview = document.getElementById("studio-preview");
    const sizeSel = document.getElementById("studio-size");
    const nameInput = document.getElementById("studio-name");
    document.getElementById("studio-export-svg")?.addEventListener("click", () => {
      const svg = preview.querySelector("svg");
      if (svg) downloadSvg(svg, "tripventory-fingerprint.svg");
    });
    document.getElementById("studio-export-png")?.addEventListener("click", () => {
      const svg = preview.querySelector("svg");
      if (!svg) return;
      const [w, h] = (sizeSel?.value || "1080x1350").split("x").map((n) => parseInt(n, 10));
      const label = (nameInput?.value || "Tripventory Atlas").trim();
      exportSvgToPng(svg, w, h, label, `tripventory-card-${w}x${h}.png`);
    });
  }

  function downloadSvg(svgEl, filename) {
    const clone = svgEl.cloneNode(true);
    clone.setAttribute("xmlns", "http://www.w3.org/2000/svg");
    const blob = new Blob([new XMLSerializer().serializeToString(clone)], { type: "image/svg+xml;charset=utf-8" });
    triggerDownload(blob, filename);
    G.toast("SVG exported");
  }

  function exportSvgToPng(svgEl, width, height, caption, filename) {
    const clone = svgEl.cloneNode(true);
    clone.setAttribute("xmlns", "http://www.w3.org/2000/svg");
    // Resolve CSS variables for standalone canvas serialization
    clone.querySelectorAll(".map-land").forEach((el) => {
      el.setAttribute("fill", el.classList.contains("is-selected") ? "#D9B978" : "#1A2F49");
      el.setAttribute("stroke", "#08111F");
    });
    const svgText = new XMLSerializer().serializeToString(clone);
    const img = new Image();
    const url = URL.createObjectURL(new Blob([svgText], { type: "image/svg+xml;charset=utf-8" }));
    img.onload = () => {
      const canvas = document.createElement("canvas");
      canvas.width = width;
      canvas.height = height;
      const ctx = canvas.getContext("2d");
      ctx.fillStyle = "#08111F";
      ctx.fillRect(0, 0, width, height);
      ctx.fillStyle = "#D9B978";
      ctx.font = "700 42px sans-serif";
      ctx.fillText(caption, 60, 86);
      const scale = Math.min((width - 120) / (img.width || 1000), (height - 200) / (img.height || 500));
      const dw = (img.width || 1000) * scale;
      const dh = (img.height || 500) * scale;
      ctx.drawImage(img, (width - dw) / 2, (height - dh) / 2 + 24, dw, dh);
      ctx.fillStyle = "#B6C2D6";
      ctx.font = "600 22px sans-serif";
      ctx.fillText("tripventory.app", width - 220, height - 40);
      URL.revokeObjectURL(url);
      canvas.toBlob((blob) => {
        if (blob) { triggerDownload(blob, filename); G.toast("PNG exported"); }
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
