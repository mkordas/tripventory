/* Tripventory Public Tools — Where Next, Compare (map+aliases), DNA, Flight Map, Quizzes, Explore, Nearby */
(function () {
  "use strict";
  const G = window.TripventoryGuest;
  if (!G) return;
  const { t, LOCALE, PREFIX } = G;

  // --- Compare Our Worlds (R6: aliases, unknowns, definition, hatched SVG map, fragment invite link) ---
  const cmpRun = document.getElementById("cmp-run");
  if (cmpRun) {
    const aEl = document.getElementById("cmp-a");
    const bEl = document.getElementById("cmp-b");
    const defEl = document.getElementById("cmp-def");
    const unkEl = document.getElementById("cmp-unknown");
    const mapEl = document.getElementById("cmp-map");
    if (location.hash.startsWith("#cmp=")) {
      try {
        const payload = JSON.parse(decodeURIComponent(location.hash.slice(5)));
        if (payload.a && aEl) aEl.value = payload.a;
        if (payload.def && defEl) defEl.value = payload.def;
      } catch (_) {}
    } else {
      const st = G.loadState();
      if (st.selected.length && aEl && !aEl.value) aEl.value = st.selected.join(", ");
    }

    async function runCompare() {
      const aVal = (aEl?.value || "").trim();
      const bVal = (bEl?.value || "").trim();
      if (!aVal && !bVal) { G.toast(t("js.compare.empty")); return; }
      const def = defEl?.value || "UN_193";
      const res = await fetch(`/api/v1/public/web/compare?a=${encodeURIComponent(aVal)}&b=${encodeURIComponent(bVal)}&def=${encodeURIComponent(def)}`);
      if (!res.ok) return;
      const d = await res.json();
      document.getElementById("cmp-only-a").textContent = String(d.onlyACount);
      document.getElementById("cmp-inter").textContent = String(d.intersectionCount);
      document.getElementById("cmp-only-b").textContent = String(d.onlyBCount);
      document.getElementById("cmp-union").textContent = String(d.unionCount);
      document.getElementById("cmp-lists").textContent = t("js.compare.summary", `${d.totalA}/${d.denominator}`, `${d.totalB}/${d.denominator}`, d.intersectionCount);
      if (unkEl) {
        if (d.unknownTokens && d.unknownTokens.length) {
          unkEl.textContent = t("js.compare.unknown", d.unknownTokens.join(", "));
          unkEl.hidden = false;
        } else {
          unkEl.hidden = true;
        }
      }
      if (mapEl) {
        const setA = new Set(d.onlyA || []);
        const setB = new Set(d.onlyB || []);
        const setBoth = new Set(d.intersection || []);
        mapEl.querySelectorAll(".cmp-land").forEach((el) => {
          const k = el.getAttribute("data-key");
          if (setBoth.has(k)) el.setAttribute("fill", "url(#pat-both)");
          else if (setA.has(k)) el.setAttribute("fill", "url(#pat-a)");
          else if (setB.has(k)) el.setAttribute("fill", "url(#pat-b)");
          else el.removeAttribute("fill");
        });
      }
    }
    cmpRun.addEventListener("click", runCompare);
    defEl?.addEventListener("change", runCompare);
    document.getElementById("cmp-invite")?.addEventListener("click", async () => {
      const frag = "#cmp=" + encodeURIComponent(JSON.stringify({ a: aEl.value, def: defEl?.value || "UN_193" }));
      const url = location.origin + location.pathname + frag;
      try { await navigator.clipboard.writeText(url); } catch (_) {}
      G.toast(t("js.compare.invite_copied"));
    });
    document.getElementById("cmp-revoke")?.addEventListener("click", () => {
      history.replaceState(null, "", location.pathname);
    });
  }

  // --- Where Next (R5: deterministic eligibility, exclude, refresh, exhaustion) ---
  const wnApp = document.getElementById("where-next-app");
  if (wnApp) {
    const results = document.getElementById("wn-results");
    let excluded = new Set();
    let offset = 0;

    async function loadWhereNext() {
      const sel = G.loadState().selected.join(",");
      const excl = Array.from(excluded).join(",");
      const res = await fetch(`/api/v1/public/web/where-next?selected=${encodeURIComponent(sel)}&exclude=${encodeURIComponent(excl)}&offset=${offset}&lang=${encodeURIComponent(LOCALE)}`);
      if (!res.ok) return;
      const slots = await res.json();
      results.replaceChildren();
      slots.forEach((s) => {
        const card = document.createElement("div");
        card.className = "atlas-card";
        const ey = document.createElement("span");
        ey.className = "eyebrow";
        ey.textContent = t(`js.wn.${s.slot}`);
        const h = document.createElement("h3");
        const p = document.createElement("p");
        p.className = "small muted";
        if (s.exhausted || !s.place) {
          h.textContent = "—";
          p.textContent = t("js.wn.exhausted");
          card.append(ey, h, p);
        } else {
          const a = document.createElement("a");
          a.href = s.place.href;
          a.textContent = s.place.name;
          h.appendChild(a);
          p.textContent = s.reason;
          const btn = document.createElement("button");
          btn.type = "button";
          btn.className = "btn-mini";
          btn.textContent = t("js.wn.exclude");
          btn.addEventListener("click", () => { excluded.add(s.place.slug); loadWhereNext(); });
          card.append(ey, h, p, btn);
        }
        results.appendChild(card);
      });
    }
    results.addEventListener("click", (e) => {
      const ex = e.target.closest("[data-wn-exclude]");
      if (ex) { excluded.add(ex.getAttribute("data-wn-exclude")); loadWhereNext(); }
    });
    document.getElementById("wn-refresh")?.addEventListener("click", () => { offset++; loadWhereNext(); });
    document.getElementById("wn-reset")?.addEventListener("click", () => { excluded.clear(); offset = 0; loadWhereNext(); });
  }

  // --- Travel DNA (R7: evidence-based server engine) ---
  const dnaEl = document.getElementById("dna-results");
  if (dnaEl) {
    const sel = G.loadState().selected;
    if (sel.length > 0) {
      fetch(`/api/v1/public/web/dna?selected=${encodeURIComponent(sel.join(","))}&lang=${encodeURIComponent(LOCALE)}`)
        .then((r) => r.ok ? r.json() : [])
        .then((items) => {
          if (!items.length) return;
          dnaEl.replaceChildren();
          items.forEach((it) => {
            const card = document.createElement("div");
            card.className = "atlas-card";
            const h = document.createElement("h3"); h.textContent = it.title;
            const p = document.createElement("p"); p.className = "muted small"; p.textContent = it.explanation;
            card.append(h, p);
            dnaEl.appendChild(card);
          });
        }).catch(() => {});
    }
  }

  // --- Flight Distance Calculator ---
  const fdCalc = document.getElementById("fd-calc");
  if (fdCalc) {
    fdCalc.addEventListener("click", async () => {
      const [lat1, lon1] = (document.getElementById("fd-from").value || "").split(",").map((s) => parseFloat(s.trim()));
      const [lat2, lon2] = (document.getElementById("fd-to").value || "").split(",").map((s) => parseFloat(s.trim()));
      const resEl = document.getElementById("fd-result");
      if (![lat1, lon1, lat2, lon2].every(Number.isFinite)) { resEl.textContent = t("js.fd.invalid"); return; }
      try {
        const res = await fetch(`/api/v1/public/web/flight-distance?lat1=${lat1}&lon1=${lon1}&lat2=${lat2}&lon2=${lon2}`);
        const data = await res.json();
        resEl.textContent = res.ok ? `${data.km.toLocaleString()} km (${data.mi.toLocaleString()} mi)` : t("js.fd.invalid");
      } catch (_) { resEl.textContent = t("js.fd.offline"); }
    });
  }

  // --- Multi-leg Antimeridian-Safe Flight Map Editor (R8) ---
  const fmApp = document.getElementById("flight-map-app");
  if (fmApp) {
    const arcsG = document.getElementById("fm-arcs");
    const totalEl = document.getElementById("fm-total");
    const legsEl = document.getElementById("fm-legs");
    const svgNS = "http://www.w3.org/2000/svg";
    let airports = {};
    let legs = [];

    const ROB = [[0,1,0],[5,0.9986,0.062],[10,0.9954,0.124],[15,0.99,0.186],[20,0.9822,0.248],[25,0.973,0.31],[30,0.96,0.372],[35,0.9427,0.434],[40,0.9216,0.4958],[45,0.8962,0.5571],[50,0.8679,0.6176],[55,0.835,0.6769],[60,0.7986,0.7346],[65,0.7597,0.7903],[70,0.7186,0.8435],[75,0.6732,0.8936],[80,0.6213,0.9394],[85,0.5722,0.9761],[90,0.5322,1]];
    function project(lon, lat) {
      const alat = Math.min(90, Math.max(0, Math.abs(lat)));
      const i = Math.min(17, Math.floor(alat / 5));
      const f = (alat - i * 5) / 5;
      const xlen = ROB[i][1] + f * (ROB[i + 1][1] - ROB[i][1]);
      const ypdf = ROB[i][2] + f * (ROB[i + 1][2] - ROB[i][2]);
      return [500 + (0.8487 * xlen * (lon * Math.PI / 180) / (0.8487 * Math.PI)) * 485, 260 - (1.3523 * ypdf * (lat < 0 ? -1 : 1) / 1.3523) * 230];
    }
    function haversineKm(a, b) {
      const R = 6371.0088;
      const dLat = (b.lat - a.lat) * Math.PI / 180;
      const dLon = (b.lon - a.lon) * Math.PI / 180;
      const h = Math.sin(dLat / 2) ** 2 + Math.cos(a.lat * Math.PI / 180) * Math.cos(b.lat * Math.PI / 180) * Math.sin(dLon / 2) ** 2;
      return 2 * R * Math.asin(Math.min(1, Math.sqrt(h)));
    }
    function parseEndpoint(raw) {
      const v = (raw || "").trim().toUpperCase();
      if (airports[v]) return { label: v, ...airports[v] };
      const parts = v.split(",").map((s) => parseFloat(s.trim()));
      if (parts.length === 2 && parts.every(Number.isFinite)) return { label: `${parts[0].toFixed(1)},${parts[1].toFixed(1)}`, lat: parts[0], lon: parts[1] };
      return null;
    }
    function renderLegs() {
      arcsG.replaceChildren();
      legsEl.replaceChildren();
      if (!legs.length) { totalEl.textContent = t("js.fm.empty"); return; }
      let sumKm = 0;
      legs.forEach((leg) => {
        const km = haversineKm(leg.from, leg.to);
        sumKm += km;
        // Split antimeridian-crossing arcs safely into separate SVG subpaths
        const steps = 32;
        const pts = [];
        for (let i = 0; i <= steps; i++) {
          const frac = i / steps;
          let dLon = leg.to.lon - leg.from.lon;
          if (dLon > 180) dLon -= 360;
          if (dLon < -180) dLon += 360;
          let lon = leg.from.lon + dLon * frac;
          if (lon > 180) lon -= 360;
          if (lon < -180) lon += 360;
          const lat = leg.from.lat + (leg.to.lat - leg.from.lat) * frac;
          pts.push({ lon, lat, xy: project(lon, lat) });
        }
        let dStr = "";
        for (let i = 0; i < pts.length; i++) {
          const jump = i > 0 && Math.abs(pts[i].lon - pts[i - 1].lon) > 180;
          dStr += `${i === 0 || jump ? "M" : "L"}${pts[i].xy[0].toFixed(1)},${pts[i].xy[1].toFixed(1)}`;
        }
        const path = document.createElementNS(svgNS, "path");
        path.setAttribute("d", dStr); path.setAttribute("fill", "none"); path.setAttribute("stroke", "#78C9F5"); path.setAttribute("stroke-width", "2");
        arcsG.appendChild(path);
        const row = document.createElement("div");
        row.className = "list-row";
        row.textContent = `${leg.from.label} → ${leg.to.label} · ${Math.round(km).toLocaleString()} km`;
        legsEl.appendChild(row);
      });
      totalEl.textContent = t("js.fm.total", Math.round(sumKm).toLocaleString(), Math.round(sumKm * 0.621371).toLocaleString(), legs.length);
    }
    fetch("/api/v1/public/web/airports").then((r) => r.json()).then((list) => {
      list.forEach((a) => { airports[a.iata] = { lat: a.lat, lon: a.lon }; });
    }).catch(() => {});
    document.getElementById("fm-add")?.addEventListener("click", () => {
      const from = parseEndpoint(document.getElementById("fm-origin").value);
      const to = parseEndpoint(document.getElementById("fm-dest").value);
      if (!from || !to) { G.toast(t("js.fd.invalid")); return; }
      legs.push({ from, to });
      renderLegs();
    });
    document.getElementById("fm-reverse")?.addEventListener("click", () => {
      legs = legs.map((l) => ({ from: l.to, to: l.from })).reverse();
      renderLegs();
    });
    document.getElementById("fm-clear")?.addEventListener("click", () => { legs = []; renderLegs(); });
    document.getElementById("fm-export-svg")?.addEventListener("click", () => {
      const svg = document.getElementById("fm-svg").cloneNode(true);
      svg.setAttribute("xmlns", "http://www.w3.org/2000/svg");
      const a = document.createElement("a");
      a.href = URL.createObjectURL(new Blob([new XMLSerializer().serializeToString(svg)], { type: "image/svg+xml;charset=utf-8" }));
      a.download = "tripventory-flight-map.svg";
      document.body.appendChild(a); a.click(); setTimeout(() => { URL.revokeObjectURL(a.href); a.remove(); }, 800);
    });
  }

  // --- Explore Synchronized Filters (R12) ---
  const expFilters = document.getElementById("explore-filters");
  if (expFilters) {
    const contSel = document.getElementById("exp-cont");
    const catSel = document.getElementById("exp-cat");
    const qInput = document.getElementById("exp-q");
    const countEl = document.getElementById("exp-count");
    function applyExplore() {
      const cont = contSel.value;
      const cat = catSel.value;
      const q = (qInput.value || "").trim().toLowerCase();
      let vis = 0;
      document.querySelectorAll("[data-explore-card]").forEach((el) => {
        const ok = (!cont || (el.getAttribute("data-cont") || "").split(",").includes(cont)) &&
          (!cat || el.getAttribute("data-cat") === cat) &&
          (!q || (el.getAttribute("data-name") || "").includes(q));
        el.hidden = !ok;
        if (ok) vis++;
      });
      document.querySelectorAll(".explore-dot").forEach((el) => {
        const ok = (!cont || (el.getAttribute("data-cont") || "").split(",").includes(cont)) &&
          (!cat || el.getAttribute("data-cat") === cat) &&
          (!q || (el.getAttribute("data-name") || "").includes(q));
        el.style.display = ok ? "" : "none";
      });
      if (countEl) countEl.textContent = `${vis}`;
    }
    contSel?.addEventListener("change", applyExplore);
    catSel?.addEventListener("change", applyExplore);
    qInput?.addEventListener("input", applyExplore);
    applyExplore();
  }

  // --- Nearby Lookup (R12) ---
  const nbBtn = document.getElementById("nb-search");
  if (nbBtn) {
    const nbRes = document.getElementById("nb-results");
    async function runNearby() {
      const lat = document.getElementById("nb-lat").value;
      const lon = document.getElementById("nb-lon").value;
      const rad = document.getElementById("nb-radius").value;
      const r = await fetch(`/api/v1/public/web/nearby?lat=${encodeURIComponent(lat)}&lon=${encodeURIComponent(lon)}&radiusKm=${encodeURIComponent(rad)}&lang=${encodeURIComponent(LOCALE)}`);
      nbRes.replaceChildren();
      if (!r.ok) return;
      const items = await r.json();
      if (!items.length) {
        const p = document.createElement("p"); p.className = "muted small"; p.textContent = t("js.nearby.empty");
        nbRes.appendChild(p); return;
      }
      items.forEach((m) => {
        const a = document.createElement("a");
        a.className = "list-row"; a.href = m.href;
        const left = document.createElement("strong"); left.textContent = m.name;
        const right = document.createElement("span"); right.className = "tnum small muted"; right.textContent = `${m.distanceKm} km · ≤${m.bandKm} km`;
        a.append(left, right); nbRes.appendChild(a);
      });
    }
    nbBtn.addEventListener("click", runNearby);
    runNearby();
  }

  // --- Simple Tools Mount (Bingo, Bucket List with locale prefix, Playable Seeded Quizzes R10) ---
  const toolPage = document.querySelector("[data-tool-page]");
  const mount = document.getElementById("tool-mount");
  if (toolPage && mount) {
    const page = toolPage.getAttribute("data-tool-page");
    if (page === "/travel-bingo") {
      const tiles = ["Window seat sunrise", "Night train", "UNESCO site", "Ferry crossing", "Street market", "High mountain pass", "New continent", "Regional airport", "Solo meal", "Island hop", "Historical ruin", "Rainy museum"];
      const st = G.loadState();
      mount.className = "bingo-grid";
      mount.replaceChildren();
      tiles.forEach((label, idx) => {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "bingo-tile" + (st.bingo.includes(idx) ? " is-done" : "");
        b.textContent = label;
        b.addEventListener("click", () => {
          const cur = G.loadState();
          const i = cur.bingo.indexOf(idx);
          if (i >= 0) cur.bingo.splice(i, 1); else cur.bingo.push(idx);
          G.saveState(cur);
          b.classList.toggle("is-done");
        });
        mount.append(b);
      });
    } else if (page === "/bucket-list") {
      const list = G.loadState().wishlist;
      mount.replaceChildren();
      if (!list.length) {
        const p = document.createElement("p"); p.className = "muted"; p.textContent = t("js.bucket.empty");
        mount.append(p);
      } else {
        const wrap = document.createElement("div"); wrap.className = "list-rows";
        list.forEach((w) => {
          const a = document.createElement("a"); a.className = "list-row";
          a.href = `${PREFIX}/places/${w.slug}`;
          a.textContent = w.name; wrap.append(a);
        });
        mount.append(wrap);
      }
    } else if (page === "/quiz/flags" || page === "/quiz/airports") {
      const kind = page === "/quiz/airports" ? "airports" : "flags";
      async function startQuiz() {
        const r = await fetch(`/api/v1/public/web/quiz/${kind}?lang=${encodeURIComponent(LOCALE)}&count=10`);
        if (!r.ok) return;
        const data = await r.json();
        const qs = data.questions || [];
        let idx = 0; let score = 0;
        function renderQ() {
          mount.replaceChildren();
          if (idx >= qs.length) {
            const h = document.createElement("h2"); h.className = "tnum"; h.textContent = t("js.quiz.score", score, qs.length);
            const btn = document.createElement("button"); btn.type = "button"; btn.className = "btn-primary"; btn.textContent = t("js.quiz.play_again");
            btn.addEventListener("click", startQuiz);
            mount.append(h, btn); return;
          }
          const q = qs[idx];
          const prog = document.createElement("p"); prog.className = "small muted tnum"; prog.textContent = `${idx + 1} / ${qs.length} · ${t("js.quiz.score", score, qs.length)}`;
          const prompt = document.createElement("h2"); prompt.style.fontSize = kind === "flags" ? "3.2rem" : "1.4rem"; prompt.textContent = q.prompt;
          const grid = document.createElement("div"); grid.className = "card-grid";
          const feedback = document.createElement("p"); feedback.className = "small"; feedback.hidden = true;
          const nextBtn = document.createElement("button"); nextBtn.type = "button"; nextBtn.className = "btn-primary"; nextBtn.textContent = t("js.quiz.next"); nextBtn.hidden = true;
          nextBtn.addEventListener("click", () => { idx++; renderQ(); });
          q.choices.forEach((choice, ci) => {
            const b = document.createElement("button"); b.type = "button"; b.className = "btn-secondary"; b.textContent = choice;
            b.addEventListener("click", () => {
              grid.querySelectorAll("button").forEach((x) => { x.disabled = true; });
              if (ci === q.answerIndex) { score++; feedback.textContent = `${t("js.quiz.correct")} ${q.explanation}`; }
              else { feedback.textContent = `${t("js.quiz.wrong", q.choices[q.answerIndex])} · ${q.explanation}`; }
              feedback.hidden = false; nextBtn.hidden = false;
            });
            grid.appendChild(b);
          });
          mount.append(prog, prompt, grid, feedback, nextBtn);
        }
        renderQ();
      }
      startQuiz();
    }
  }
})();
