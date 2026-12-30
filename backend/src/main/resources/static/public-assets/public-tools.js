/* Tripventory Public Tools — Compare, Flight Distance, Travel DNA, Bingo, Bucket List, Quizzes */
(function () {
  "use strict";
  const G = window.TripventoryGuest;

  // --- Compare Our Worlds ---
  const cmpRun = document.getElementById("cmp-run");
  if (cmpRun) {
    const parse = (el) => Array.from(new Set((el.value || "").split(/[\s,;]+/).map((s) => s.trim().toUpperCase()).filter(Boolean)));
    const run = () => {
      const a = parse(document.getElementById("cmp-a"));
      const b = parse(document.getElementById("cmp-b"));
      const setB = new Set(b);
      const setA = new Set(a);
      const inter = a.filter((x) => setB.has(x));
      const onlyA = a.filter((x) => !setB.has(x));
      const onlyB = b.filter((x) => !setA.has(x));
      const union = Array.from(new Set([...a, ...b]));
      document.getElementById("cmp-only-a").textContent = String(onlyA.length);
      document.getElementById("cmp-inter").textContent = String(inter.length);
      document.getElementById("cmp-only-b").textContent = String(onlyB.length);
      document.getElementById("cmp-union").textContent = String(union.length);
      document.getElementById("cmp-lists").textContent = `A total: ${a.length} · B total: ${b.length} · Shared: ${inter.join(", ") || "—"}`;
    };
    cmpRun.addEventListener("click", run);
    const st = G ? G.loadState() : null;
    if (st && st.selected.length) {
      document.getElementById("cmp-a").value = st.selected.join(", ");
    }
  }

  // --- Flight Distance Calculator ---
  const fdCalc = document.getElementById("fd-calc");
  if (fdCalc) {
    fdCalc.addEventListener("click", async () => {
      const [lat1, lon1] = (document.getElementById("fd-from").value || "").split(",").map((s) => parseFloat(s.trim()));
      const [lat2, lon2] = (document.getElementById("fd-to").value || "").split(",").map((s) => parseFloat(s.trim()));
      const resEl = document.getElementById("fd-result");
      if (![lat1, lon1, lat2, lon2].every(Number.isFinite)) { resEl.textContent = "Invalid coordinates"; return; }
      try {
        const res = await fetch(`/api/v1/public/web/flight-distance?lat1=${lat1}&lon1=${lon1}&lat2=${lat2}&lon2=${lon2}`);
        const data = await res.json();
        resEl.textContent = res.ok ? `${data.km.toLocaleString()} km (${data.mi.toLocaleString()} mi)` : "Invalid coordinates";
      } catch (_) {
        resEl.textContent = "Offline";
      }
    });
  }

  // --- Travel DNA ---
  const dnaEl = document.getElementById("dna-results");
  if (dnaEl && G) {
    const sel = G.loadState().selected;
    if (sel.length > 0) {
      dnaEl.replaceChildren();
      const card = document.createElement("div");
      card.className = "atlas-card";
      const h = document.createElement("h3");
      h.textContent = sel.length >= 50 ? "World Collector" : sel.length >= 15 ? "Continental Explorer" : "Early Explorer";
      const p = document.createElement("p");
      p.className = "muted small";
      p.textContent = `Derived transparently from your ${sel.length} locally selected territories. No fabricated percentiles.`;
      card.append(h, p);
      dnaEl.append(card);
    }
  }

  // --- Simple Tools Mount (Bingo, Bucket List, Quizzes) ---
  const toolPage = document.querySelector("[data-tool-page]");
  const mount = document.getElementById("tool-mount");
  if (toolPage && mount && G) {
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
        const p = document.createElement("p");
        p.className = "muted";
        p.textContent = "Your local wishlist is empty. Tap 'Want to go' on any place page.";
        mount.append(p);
      } else {
        const wrap = document.createElement("div");
        wrap.className = "list-rows";
        list.forEach((w) => {
          const a = document.createElement("a");
          a.className = "list-row";
          a.href = `/places/${w.slug}`;
          a.textContent = w.name;
          wrap.append(a);
        });
        mount.append(wrap);
      }
    } else if (page === "/quiz/airports") {
      const qs = [
        { code: "KRK", answer: "Kraków John Paul II" },
        { code: "NRT", answer: "Tokyo Narita" },
        { code: "AMS", answer: "Amsterdam Schiphol" },
      ];
      mount.replaceChildren();
      qs.forEach((q) => {
        const row = document.createElement("div");
        row.className = "list-row";
        const strong = document.createElement("strong");
        strong.className = "tnum";
        strong.textContent = q.code;
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "btn-mini";
        btn.textContent = "Reveal airport";
        btn.addEventListener("click", () => { btn.textContent = q.answer; });
        row.append(strong, btn);
        mount.append(row);
      });
    } else if (page === "/quiz/flags") {
      const qs = [
        { flag: "🇵🇱", answer: "Poland (PL)" },
        { flag: "🇯🇵", answer: "Japan (JP)" },
        { flag: "🇮🇸", answer: "Iceland (IS)" },
      ];
      mount.replaceChildren();
      qs.forEach((q) => {
        const row = document.createElement("div");
        row.className = "list-row";
        const strong = document.createElement("strong");
        strong.textContent = q.flag;
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "btn-mini";
        btn.textContent = "Reveal country";
        btn.addEventListener("click", () => { btn.textContent = q.answer; });
        row.append(strong, btn);
        mount.append(row);
      });
    }
  }
})();
