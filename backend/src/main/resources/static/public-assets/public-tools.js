/* Tripventory Public Tools — 100% local DNA/Compare/WhereNext/Distance/Nearby (A3), revocable invitations & QR (A4), quizzes & Explore */
(function () {
  "use strict";
  const G = window.TripventoryGuest;
  if (!G) return;
  const { t, LOCALE, PREFIX, foldToken, greatCircleKm } = G;
  const INVITE_STORE_V1 = "tripventory.compare_invite.v1";
  const INVITE_STORE_KEY = "tripventory.compare_invites.v2";
  const INVITE_PROBE_KEY = "tripventory.compare_invite._probe";

  // Shared DNA predicates match server PublicCatalogueEngines exactly (A3 parity).
  function evaluateTravelDnaLocal(selectedKeys, indexData) {
    const byKey = new Map(indexData.countries.map((c) => [c.mapKey.toUpperCase(), c]));
    const selected = Array.from(new Set(selectedKeys.map((k) => String(k).toUpperCase())))
      .map((k) => byKey.get(k))
      .filter(Boolean);
    if (!selected.length) return [];

    const byCont = {};
    let microCount = 0;
    let islandCount = 0;
    let remoteCount = 0;
    let nordicCount = 0;
    selected.forEach((c) => {
      byCont[c.continent] = (byCont[c.continent] || 0) + 1;
      if (c.isMicrostate) microCount++;
      if (c.isIsland) islandCount++;
      if (c.isRemote) remoteCount++;
      if (c.isNordic) nordicCount++;
    });
    const contCount = Object.keys(byCont).length;
    const europeCount = byCont.EU || 0;
    const asiaCount = byCont.AS || 0;
    const pl = LOCALE === "pl";
    const out = [];

    if (selected.length >= 50) {
      out.push({
        id: "world-collector",
        title: pl ? "Kolekcjoner świata" : "World Collector",
        explanation: pl ? `Odwiedzone terytoria: ${selected.length} na ${contCount} kontynentach.` : `${selected.length} territories reached across ${contCount} continents.`,
        evidenceCount: selected.length,
      });
    }
    if (contCount >= 4) {
      out.push({
        id: "continental-explorer",
        title: pl ? "Odkrywca kontynentów" : "Continental Explorer",
        explanation: pl ? `Podróże obejmują ${contCount} różne kontynenty.` : `Travels span ${contCount} distinct continents.`,
        evidenceCount: contCount,
      });
    }
    if (islandCount >= 3 && islandCount / selected.length >= 0.35) {
      out.push({
        id: "island-collector",
        title: pl ? "Kolekcjoner wysp" : "Island Collector",
        explanation: pl ? `${islandCount} z ${selected.length} wybranych terytoriów to wyspy lub archipelagi.` : `${islandCount} of ${selected.length} selected territories are island states or archipelagos.`,
        evidenceCount: islandCount,
      });
    }
    if (remoteCount >= 2) {
      out.push({
        id: "remote-explorer",
        title: pl ? "Odkrywca krańców świata" : "Remote Explorer",
        explanation: pl ? `Obejmuje ${remoteCount} odległe lub słabo zaludnione terytoria.` : `Includes ${remoteCount} remote or sparsely populated territories.`,
        evidenceCount: remoteCount,
      });
    }
    if (microCount >= 3) {
      out.push({
        id: "microstate-hunter",
        title: pl ? "Łowca mikropaństw" : "Microstate Hunter",
        explanation: pl ? `Obejmuje ${microCount} mikropaństw lub enklaw z kanonicznego zestawu.` : `Includes ${microCount} microstates or enclaves from Tripventory's canonical set.`,
        evidenceCount: microCount,
      });
    }
    if (nordicCount >= 3) {
      out.push({
        id: "northern-soul",
        title: pl ? "Dusza północy" : "Northern Soul",
        explanation: pl ? `Odwiedzono ${nordicCount} nordyckich lub północnych terytoriów.` : `Reached ${nordicCount} Nordic or high-latitude territories.`,
        evidenceCount: nordicCount,
      });
    }
    if (europeCount >= 6 && europeCount / selected.length >= 0.55) {
      out.push({
        id: "european-specialist",
        title: pl ? "Specjalista od Europy" : "European Specialist",
        explanation: pl ? `${europeCount} z ${selected.length} wybranych terytoriów leży w Europie.` : `${europeCount} of ${selected.length} selected territories are in Europe.`,
        evidenceCount: europeCount,
      });
    }
    if (asiaCount >= 5 && asiaCount / selected.length >= 0.45) {
      out.push({
        id: "asia-explorer",
        title: pl ? "Specjalista od Azji" : "Asia Specialist",
        explanation: pl ? `${asiaCount} z ${selected.length} wybranych terytoriów leży w Azji.` : `${asiaCount} of ${selected.length} selected territories are in Asia.`,
        evidenceCount: asiaCount,
      });
    }
    if (!out.length) {
      let topCont = null; let topVal = -1;
      Object.entries(byCont).forEach(([k, v]) => { if (v > topVal) { topVal = v; topCont = k; } });
      const contObj = (indexData.continents || []).find((c) => c.code === topCont);
      const contLabel = contObj ? (pl ? contObj.namePl : contObj.nameEn) : (pl ? "Świat" : "World");
      out.push({
        id: "emerging-atlas",
        title: pl ? "Początkujący odkrywca" : "Early Explorer",
        explanation: pl ? `Początek atlasu: ${selected.length} wybranych terytoriów, najsilniejszy ślad: ${contLabel}.` : `Starting with ${selected.length} selected territories, strongest footprint in ${contLabel}.`,
        evidenceCount: selected.length,
      });
    }
    return out.sort((a, b) => (b.evidenceCount - a.evidenceCount) || a.id.localeCompare(b.id));
  }

  // --- Compare Our Worlds (A3 local comparison + multi-invite revocable invitations & pure-JS QR) ---
  const cmpRun = document.getElementById("cmp-run");
  if (cmpRun) {
    const aEl = document.getElementById("cmp-a");
    const bEl = document.getElementById("cmp-b");
    const defEl = document.getElementById("cmp-def");
    const unkEl = document.getElementById("cmp-unknown");
    const mapEl = document.getElementById("cmp-map");
    const discEl = document.getElementById("cmp-invite-disclosure");
    const createBtn = document.getElementById("cmp-create-invite");
    const inviteStatus = document.getElementById("cmp-invite-status");
    const inviteListWrap = document.getElementById("cmp-invite-list-wrap");
    const inviteListEl = document.getElementById("cmp-invite-list");
    const inviteBanner = document.getElementById("cmp-invite-banner");
    const inviteBannerText = document.getElementById("cmp-invite-banner-text");
    const legacyBanner = document.getElementById("cmp-legacy-banner");
    const legacyImportBtn = document.getElementById("cmp-legacy-import");
    const legacyDismissBtn = document.getElementById("cmp-legacy-dismiss");

    let indexData = null;
    let pendingLegacyPayload = null;
    let createInFlight = false;
    let openQrToken = null;
    let activeRecipientToken = null;
    let recipientBannerActive = false;

    function parseTokens(raw) {
      return String(raw || "").split(/[,;\n]+/).map((s) => s.trim()).filter(Boolean);
    }

    function canPersistInvites() {
      try {
        const probeVal = "ok:" + Date.now();
        localStorage.setItem(INVITE_PROBE_KEY, probeVal);
        const readBack = localStorage.getItem(INVITE_PROBE_KEY);
        localStorage.removeItem(INVITE_PROBE_KEY);
        return readBack === probeVal;
      } catch (_) {
        return false;
      }
    }

    function readStoredInvites() {
      let list = [];
      try {
        const raw = localStorage.getItem(INVITE_STORE_KEY);
        if (raw) {
          const parsed = JSON.parse(raw);
          if (Array.isArray(parsed)) {
            list = parsed.filter((o) => o && typeof o.shareToken === "string" && o.shareToken && typeof o.manageToken === "string" && o.manageToken);
          }
        }
      } catch (_) {}

      // Seamless legacy v1 migration without dropping previously issued active invite.
      try {
        const rawV1 = localStorage.getItem(INVITE_STORE_V1);
        if (rawV1) {
          const v1 = JSON.parse(rawV1);
          if (v1 && v1.shareToken && v1.manageToken && !list.some((x) => x.shareToken === v1.shareToken)) {
            list.unshift({
              shareToken: v1.shareToken,
              manageToken: v1.manageToken,
              expiresAt: v1.expiresAt || "",
              definition: v1.definition || "UN_193",
              count: Number.isInteger(v1.count) ? v1.count : null,
            });
            if (writeStoredInvites(list)) {
              localStorage.removeItem(INVITE_STORE_V1);
            }
          } else {
            localStorage.removeItem(INVITE_STORE_V1);
          }
        }
      } catch (_) {}
      return list;
    }

    function writeStoredInvites(list) {
      try {
        const serialized = JSON.stringify(list);
        localStorage.setItem(INVITE_STORE_KEY, serialized);
        const readBack = localStorage.getItem(INVITE_STORE_KEY);
        if (readBack !== serialized) return false;
        return true;
      } catch (_) {
        return false;
      }
    }

    function updateDisclosure() {
      if (!discEl) return;
      const count = parseTokens(aEl?.value).length;
      const def = defEl?.value || "UN_193";
      discEl.textContent = t("js.compare.invite_disclosure", count, def, 7);
    }

    function formatExpiry(raw) {
      const d = new Date(raw);
      return Number.isNaN(d.getTime()) ? String(raw || "") : d.toLocaleDateString(LOCALE, { dateStyle: "medium" });
    }

    function shareUrlFor(inv) {
      return `${location.origin}${location.pathname}#invite=${encodeURIComponent(inv.shareToken)}`;
    }

    function renderInviteList(invites) {
      if (!inviteListWrap || !inviteListEl) return;
      inviteListEl.replaceChildren();
      if (!invites.length) {
        inviteListWrap.hidden = true;
        return;
      }
      inviteListWrap.hidden = false;
      invites.forEach((inv, idx) => {
        const card = document.createElement("div");
        card.className = "invite-card";
        card.setAttribute("data-invite-index", String(idx));

        const head = document.createElement("div");
        head.className = "invite-card-head";
        const meta = document.createElement("strong");
        meta.className = "small";
        const countLabel = Number.isInteger(inv.count) ? `${inv.count} · ` : "";
        meta.textContent = `${countLabel}${inv.definition || "UN_193"}`;
        const exp = document.createElement("span");
        exp.className = "micro muted";
        exp.textContent = t("js.compare.invite_expires", formatExpiry(inv.expiresAt));
        head.append(meta, exp);

        const url = shareUrlFor(inv);
        const actions = document.createElement("div");
        actions.className = "cta-row";

        const copyBtn = document.createElement("button");
        copyBtn.type = "button";
        copyBtn.className = "btn-mini";
        copyBtn.textContent = t("js.compare.invite_copy");
        copyBtn.setAttribute("data-invite-copy", String(idx));

        const qrToggleBtn = document.createElement("button");
        qrToggleBtn.type = "button";
        qrToggleBtn.className = "btn-mini";
        const isQrOpen = openQrToken === inv.shareToken;
        qrToggleBtn.textContent = isQrOpen ? t("js.compare.invite_hide_qr") : t("js.compare.invite_show_qr");
        qrToggleBtn.setAttribute("aria-expanded", isQrOpen ? "true" : "false");

        const revokeBtn = document.createElement("button");
        revokeBtn.type = "button";
        revokeBtn.className = "btn-ghost";
        revokeBtn.textContent = t("js.compare.invite_revoke");
        revokeBtn.setAttribute("data-invite-revoke", String(idx));

        actions.append(copyBtn, qrToggleBtn);
        if (typeof navigator.share === "function") {
          const shareBtn = document.createElement("button");
          shareBtn.type = "button";
          shareBtn.className = "btn-mini";
          shareBtn.textContent = t("js.compare.invite_share");
          shareBtn.addEventListener("click", async () => {
            try { await navigator.share({ title: "Tripventory", url }); } catch (_) {}
          });
          actions.appendChild(shareBtn);
        }
        actions.appendChild(revokeBtn);

        const qrWrap = document.createElement("div");
        qrWrap.className = "qr-box";
        qrWrap.hidden = !isQrOpen;
        if (isQrOpen && window.TripventoryQR) {
          try { qrWrap.appendChild(window.TripventoryQR.toSvgElement(url, 188)); } catch (_) {}
        }

        const manualWrap = document.createElement("div");
        manualWrap.hidden = true;
        const manualLbl = document.createElement("p");
        manualLbl.className = "micro muted";
        manualLbl.textContent = t("js.compare.invite_copy_fallback");
        const manualInput = document.createElement("input");
        manualInput.type = "text";
        manualInput.readOnly = true;
        manualInput.className = "mono-input";
        manualInput.value = url;
        manualWrap.append(manualLbl, manualInput);

        copyBtn.addEventListener("click", async () => {
          try {
            if (!navigator.clipboard || typeof navigator.clipboard.writeText !== "function") throw new Error("no_clipboard");
            await navigator.clipboard.writeText(url);
            manualWrap.hidden = true;
            if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_copied_ok");
            G.toast(t("js.compare.invite_copied_ok"));
          } catch (_) {
            manualWrap.hidden = false;
            manualInput.focus();
            manualInput.select();
            if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_copy_fallback");
          }
        });

        qrToggleBtn.addEventListener("click", () => {
          openQrToken = openQrToken === inv.shareToken ? null : inv.shareToken;
          renderInviteList(readStoredInvites());
        });

        revokeBtn.addEventListener("click", async () => {
          revokeBtn.disabled = true;
          try {
            const res = await fetch("/api/v1/public/compare-invitations/revoke", {
              method: "POST",
              cache: "no-store",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({ shareToken: inv.shareToken, manageToken: inv.manageToken }),
            });
            if (res.status === 204 || res.status === 404) {
              const remaining = readStoredInvites().filter((x) => x.shareToken !== inv.shareToken);
              writeStoredInvites(remaining);
              if (openQrToken === inv.shareToken) openQrToken = null;
              renderInviteList(remaining);
              if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_revoked");
            } else {
              if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_revoke_failed");
            }
          } catch (_) {
            if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_revoke_failed");
          } finally {
            revokeBtn.disabled = false;
          }
        });

        card.append(head, actions, qrWrap, manualWrap);
        inviteListEl.appendChild(card);
      });
    }

    async function revalidateStoredInvites() {
      const stored = readStoredInvites();
      if (!stored.length) {
        renderInviteList([]);
        return;
      }
      // Hide stale QR/copy controls while revalidating expiry and revocation.
      if (inviteListWrap) inviteListWrap.hidden = true;
      try {
        const res = await fetch("/api/v1/public/compare-invitations/status", {
          method: "POST",
          cache: "no-store",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ shareTokens: stored.map((i) => i.shareToken) }),
        });
        if (!res.ok) {
          renderInviteList(stored);
          return;
        }
        const data = await res.json();
        const activeSet = new Set(Array.isArray(data.activeTokens) ? data.activeTokens : []);
        const filtered = stored.filter((i) => activeSet.has(i.shareToken));
        if (filtered.length !== stored.length) {
          writeStoredInvites(filtered);
          if (openQrToken && !activeSet.has(openQrToken)) openQrToken = null;
          if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_pruned");
        }
        renderInviteList(filtered);
      } catch (_) {
        // Offline: keep local management keys intact so owner can revoke later.
        renderInviteList(stored);
      }
    }

    function clearRecipientDisplay() {
      if (!recipientBannerActive) return;
      recipientBannerActive = false;
      if (aEl) aEl.value = "";
      if (inviteBanner) inviteBanner.hidden = true;
      if (inviteBannerText) inviteBannerText.textContent = "";
    }

    async function resolveRecipientToken(shareToken) {
      if (!inviteBanner || !inviteBannerText || !shareToken) return;
      try {
        const res = await fetch("/api/v1/public/compare-invitations/resolve", {
          method: "POST",
          cache: "no-store",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ shareToken }),
        });
        if (!res.ok) {
          if (aEl) aEl.value = "";
          recipientBannerActive = false;
          inviteBannerText.textContent = t("js.compare.invite_unavailable");
          inviteBanner.hidden = false;
          return;
        }
        const data = await res.json();
        if (aEl) aEl.value = (data.countryKeys || []).join(", ");
        if (defEl && data.definition) defEl.value = data.definition;
        recipientBannerActive = true;
        activeRecipientToken = shareToken;
        const localSt = G.loadState();
        if (localSt.selected.length && bEl && !bEl.value) bEl.value = localSt.selected.join(", ");
        inviteBannerText.textContent = t("js.compare.invite_loaded", (data.countryKeys || []).length, data.definition);
        inviteBanner.hidden = false;
        updateDisclosure();
        if (bEl && bEl.value.trim()) runCompare();
      } catch (_) {
        if (aEl) aEl.value = "";
        recipientBannerActive = false;
        inviteBannerText.textContent = t("js.compare.invite_unavailable");
        inviteBanner.hidden = false;
      }
    }

    async function runCompare() {
      if (!indexData) indexData = await G.loadCountriesIndex(false);
      if (!indexData) { G.toast(t("js.stats.unavailable", 0)); return; }
      const rawA = parseTokens(aEl?.value);
      const rawB = parseTokens(bEl?.value);
      if (!rawA.length && !rawB.length) { G.toast(t("js.compare.empty")); return; }
      const def = defEl?.value || "UN_193";
      const memberSet = new Set(indexData.countries.filter((c) => c.defs.includes(def)).map((c) => c.mapKey.toUpperCase()));
      const denom = indexData.denominators[def] || memberSet.size;

      const setA = new Set();
      const setB = new Set();
      const unknowns = new Set();
      rawA.forEach((tok) => {
        const k = G.resolveAlias(tok, indexData);
        if (!k) unknowns.add(tok);
        else if (memberSet.has(k)) setA.add(k);
      });
      rawB.forEach((tok) => {
        const k = G.resolveAlias(tok, indexData);
        if (!k) unknowns.add(tok);
        else if (memberSet.has(k)) setB.add(k);
      });
      const inter = new Set([...setA].filter((k) => setB.has(k)));
      const onlyA = new Set([...setA].filter((k) => !setB.has(k)));
      const onlyB = new Set([...setB].filter((k) => !setA.has(k)));
      const union = new Set([...setA, ...setB]);

      document.getElementById("cmp-only-a").textContent = String(onlyA.size);
      document.getElementById("cmp-inter").textContent = String(inter.size);
      document.getElementById("cmp-only-b").textContent = String(onlyB.size);
      document.getElementById("cmp-union").textContent = String(union.size);
      document.getElementById("cmp-lists").textContent = t("js.compare.summary", `${setA.size}/${denom}`, `${setB.size}/${denom}`, inter.size);
      if (unkEl) {
        if (unknowns.size) {
          unkEl.textContent = t("js.compare.unknown", Array.from(unknowns).join(", "));
          unkEl.hidden = false;
        } else {
          unkEl.hidden = true;
        }
      }
      if (mapEl) {
        mapEl.querySelectorAll(".cmp-land").forEach((el) => {
          const k = el.getAttribute("data-key");
          if (inter.has(k)) el.setAttribute("fill", "url(#pat-both)");
          else if (onlyA.has(k)) el.setAttribute("fill", "url(#pat-a)");
          else if (onlyB.has(k)) el.setAttribute("fill", "url(#pat-b)");
          else el.removeAttribute("fill");
        });
      }
      updateDisclosure();
    }

    async function handleIncomingHash() {
      const h = location.hash || "";
      if (h.startsWith("#invite=")) {
        const shareToken = decodeURIComponent(h.slice(8)).trim();
        history.replaceState(null, "", location.pathname);
        await resolveRecipientToken(shareToken);
      } else if (h.startsWith("#cmp=")) {
        try {
          pendingLegacyPayload = JSON.parse(decodeURIComponent(h.slice(5)));
          if (legacyBanner) legacyBanner.hidden = false;
        } catch (_) {}
        history.replaceState(null, "", location.pathname);
      } else {
        const st = G.loadState();
        if (st.selected.length && aEl && !aEl.value) aEl.value = st.selected.join(", ");
        updateDisclosure();
      }
    }

    legacyImportBtn?.addEventListener("click", () => {
      if (pendingLegacyPayload?.a && aEl) aEl.value = String(pendingLegacyPayload.a);
      if (pendingLegacyPayload?.def && defEl) defEl.value = String(pendingLegacyPayload.def);
      pendingLegacyPayload = null;
      if (legacyBanner) legacyBanner.hidden = true;
      updateDisclosure();
    });
    legacyDismissBtn?.addEventListener("click", () => {
      pendingLegacyPayload = null;
      if (legacyBanner) legacyBanner.hidden = true;
    });

    createBtn?.addEventListener("click", async () => {
      if (createInFlight) return;
      if (!indexData) indexData = await G.loadCountriesIndex(false);
      // Strict explicit #cmp-a input — NEVER silently substitute G.loadState().selected when cleared (A3).
      const keys = parseTokens(aEl?.value);
      const def = defEl?.value || "UN_193";
      if (!keys.length) {
        if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_empty_input");
        G.toast(t("js.compare.invite_empty_input"));
        return;
      }
      // Establish recoverable management path BEFORE creating any server invitation (A3).
      if (!canPersistInvites()) {
        createBtn.disabled = true;
        if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_storage_blocked");
        return;
      }

      createInFlight = true;
      createBtn.disabled = true;
      try {
        const res = await fetch("/api/v1/public/compare-invitations", {
          method: "POST",
          cache: "no-store",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ countryKeys: keys, definition: def, ttlDays: 7 }),
        });
        if (!res.ok) {
          if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_failed");
          return;
        }
        const data = await res.json();
        const saved = {
          shareToken: data.shareToken,
          manageToken: data.manageToken,
          expiresAt: data.expiresAt,
          definition: data.definition || def,
          count: Number.isInteger(data.count) ? data.count : keys.length,
        };
        const currentList = readStoredInvites().filter((x) => x.shareToken !== saved.shareToken);
        const nextList = [saved, ...currentList];
        if (!writeStoredInvites(nextList)) {
          // Persistence failed AFTER create -> immediately auto-revoke so no unmanageable link stays alive!
          let autoRevoked = false;
          try {
            const revRes = await fetch("/api/v1/public/compare-invitations/revoke", {
              method: "POST",
              cache: "no-store",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({ shareToken: saved.shareToken, manageToken: saved.manageToken }),
            });
            autoRevoked = revRes.status === 204 || revRes.status === 404;
          } catch (_) {}
          if (inviteStatus) {
            inviteStatus.textContent = t(autoRevoked ? "js.compare.invite_persist_revoked" : "js.compare.invite_persist_unrevoked");
          }
          return;
        }
        openQrToken = saved.shareToken;
        renderInviteList(nextList);
        if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_created");
      } catch (_) {
        if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_failed");
      } finally {
        createInFlight = false;
        createBtn.disabled = !canPersistInvites();
      }
    });

    window.addEventListener("hashchange", () => {
      if ((location.hash || "").startsWith("#invite=") || (location.hash || "").startsWith("#cmp=")) {
        handleIncomingHash();
      }
    });
    window.addEventListener("pageshow", (ev) => {
      if (ev.persisted) {
        const tok = activeRecipientToken;
        clearRecipientDisplay();
        if (tok) resolveRecipientToken(tok);
        revalidateStoredInvites();
      }
    });
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "visible") {
        revalidateStoredInvites();
      }
    });

    if (!canPersistInvites() && createBtn) {
      createBtn.disabled = true;
      if (inviteStatus) inviteStatus.textContent = t("js.compare.invite_storage_blocked");
    }

    cmpRun.addEventListener("click", runCompare);
    defEl?.addEventListener("change", () => { updateDisclosure(); if (aEl?.value && bEl?.value) runCompare(); });
    aEl?.addEventListener("input", updateDisclosure);
    renderInviteList(readStoredInvites());
    revalidateStoredInvites();
    updateDisclosure();
    G.loadCountriesIndex(false).then((d) => { indexData = d; handleIncomingHash(); });
  }

  // --- Where Next (A3 100% local ranking + R5 personal badge & immediate load) ---
  const wnApp = document.getElementById("where-next-app");
  if (wnApp) {
    const results = document.getElementById("wn-results");
    const modeBadge = document.getElementById("wn-mode-badge");
    let candidates = null;
    let indexData = null;
    const excluded = new Set();
    let offset = 0;

    function renderWhereNext() {
      if (!candidates || !indexData) return;
      const selSet = new Set(G.loadState().selected.map((k) => k.toUpperCase()));
      const isPersonal = selSet.size > 0;
      if (modeBadge) {
        modeBadge.textContent = isPersonal ? t("js.wn.personal_badge") : t("js.wn.preview_badge");
        modeBadge.classList.toggle("is-live", isPersonal);
      }
      const contByKey = new Map(indexData.countries.map((c) => [c.mapKey.toUpperCase(), c.continent]));
      const visitedConts = new Set([...selSet].map((k) => contByKey.get(k)).filter(Boolean));
      const eligible = candidates.filter((p) => !excluded.has(p.slug) && !(p.countryKeys || []).some((k) => selSet.has(k.toUpperCase())));

      const familiarPool = eligible.filter((p) => visitedConts.size === 0 || (p.continents || []).some((c) => visitedConts.has(c)));
      let differentPool = eligible.filter((p) => visitedConts.size > 0 && (p.continents || []).every((c) => !visitedConts.has(c)));
      if (!differentPool.length) differentPool = eligible.filter((p) => p.category !== familiarPool[0]?.category);

      const fam = familiarPool[offset] || null;
      const diff = differentPool.filter((p) => p.slug !== fam?.slug)[offset] || null;
      const extra = eligible.filter((p) => p.slug !== fam?.slug && p.slug !== diff?.slug)[offset] || null;

      const pl = LOCALE === "pl";
      const slots = [
        { slot: "familiar", place: fam, reason: visitedConts.size === 0 ? (pl ? "Najwyżej ocenione miejsce w katalogu na dobry początek." : "Highest-rated place in Tripventory's catalogue to begin.") : (pl ? "Nieodwiedzone miejsce na kontynencie, który już znasz." : "Unvisited highlight inside a continent you already know.") },
        { slot: "different", place: diff, reason: visitedConts.size > 0 ? (pl ? "Na kontynencie spoza Twojego obecnego wyboru." : "Inside a continent outside your current selection.") : (pl ? "Odmienny charakter krajobrazu dla kontrastu." : "Distinct landscape category for contrast.") },
        { slot: "extraordinary", place: extra, reason: pl ? "Najwyżej ocenione pozostałe nieodwiedzone miejsce w katalogu." : "Top remaining unvisited editorial score across the catalogue." },
      ];
      results.replaceChildren();
      slots.forEach((s) => {
        const card = document.createElement("div"); card.className = "atlas-card";
        const ey = document.createElement("span"); ey.className = "eyebrow"; ey.textContent = t(`js.wn.${s.slot}`);
        const h = document.createElement("h3");
        const p = document.createElement("p"); p.className = "small muted";
        if (!s.place) {
          h.textContent = "—"; p.textContent = t("js.wn.exhausted"); card.append(ey, h, p);
        } else {
          const a = document.createElement("a"); a.href = s.place.href; a.textContent = s.place.name;
          h.appendChild(a); p.textContent = s.reason;
          const btn = document.createElement("button"); btn.type = "button"; btn.className = "btn-mini";
          btn.textContent = t("js.wn.exclude");
          btn.addEventListener("click", () => { excluded.add(s.place.slug); renderWhereNext(); });
          card.append(ey, h, p, btn);
        }
        results.appendChild(card);
      });
    }

    async function ensureData() {
      const [candRes, idx] = await Promise.all([
        fetch(`/api/v1/public/web/where-next-candidates.json?lang=${encodeURIComponent(LOCALE)}`).then((r) => r.ok ? r.json() : null).catch(() => null),
        G.loadCountriesIndex(false),
      ]);
      candidates = candRes?.candidates || null;
      indexData = idx;
      if (candidates && indexData && G.loadState().selected.length > 0) renderWhereNext();
    }

    results.addEventListener("click", (e) => {
      const ex = e.target.closest("[data-wn-exclude]");
      if (ex) { excluded.add(ex.getAttribute("data-wn-exclude")); renderWhereNext(); }
    });
    document.getElementById("wn-refresh")?.addEventListener("click", () => { offset++; renderWhereNext(); });
    document.getElementById("wn-reset")?.addEventListener("click", () => { excluded.clear(); offset = 0; renderWhereNext(); });
    window.addEventListener("tv:guest-changed", renderWhereNext);
    ensureData();
  }

  // --- Travel DNA (A3 100% local calculation, zero query string upload) ---
  const dnaEl = document.getElementById("dna-results");
  if (dnaEl) {
    async function renderDna() {
      const sel = G.loadState().selected;
      if (!sel.length) return;
      const idx = await G.loadCountriesIndex(false);
      if (!idx) return;
      const items = evaluateTravelDnaLocal(sel, idx);
      if (!items.length) return;
      dnaEl.replaceChildren();
      items.forEach((it) => {
        const card = document.createElement("div"); card.className = "atlas-card";
        const h = document.createElement("h3"); h.textContent = it.title;
        const p = document.createElement("p"); p.className = "muted small"; p.textContent = it.explanation;
        card.append(h, p);
        dnaEl.appendChild(card);
      });
    }
    window.addEventListener("tv:guest-changed", renderDna);
    renderDna();
  }

  // --- Flight Distance Calculator (A3 100% local WGS-84 great-circle compute) ---
  const fdCalc = document.getElementById("fd-calc");
  if (fdCalc) {
    fdCalc.addEventListener("click", () => {
      const [lat1, lon1] = (document.getElementById("fd-from").value || "").split(",").map((s) => parseFloat(s.trim()));
      const [lat2, lon2] = (document.getElementById("fd-to").value || "").split(",").map((s) => parseFloat(s.trim()));
      const resEl = document.getElementById("fd-result");
      if (![lat1, lon1, lat2, lon2].every(Number.isFinite) || Math.abs(lat1) > 90 || Math.abs(lat2) > 90 || Math.abs(lon1) > 180 || Math.abs(lon2) > 180) {
        resEl.textContent = t("js.fd.invalid");
        return;
      }
      const km = greatCircleKm(lat1, lon1, lat2, lon2);
      const mi = km * 0.621371;
      resEl.textContent = `${(Math.round(km * 10) / 10).toLocaleString()} km (${(Math.round(mi * 10) / 10).toLocaleString()} mi)`;
    });
  }

  // --- Multi-leg Antimeridian-Safe Flight Map Editor (R8) ---
  const fmApp = document.getElementById("flight-map-app");
  if (fmApp) {
    const arcsG = document.getElementById("fm-arcs");
    const totalEl = document.getElementById("fm-total");
    const legsEl = document.getElementById("fm-legs");
    const svgNS = "http://www.w3.org/2000/svg";
    const airports = {};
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
    function parseEndpoint(raw) {
      const v = (raw || "").trim().toUpperCase();
      if (airports[v]) return { label: v, ...airports[v] };
      const parts = v.split(",").map((s) => parseFloat(s.trim()));
      if (parts.length === 2 && parts.every(Number.isFinite) && Math.abs(parts[0]) <= 90 && Math.abs(parts[1]) <= 180) {
        return { label: `${parts[0].toFixed(1)},${parts[1].toFixed(1)}`, lat: parts[0], lon: parts[1] };
      }
      return null;
    }
    function renderLegs() {
      arcsG.replaceChildren();
      legsEl.replaceChildren();
      if (!legs.length) { totalEl.textContent = t("js.fm.empty"); return; }
      let sumKm = 0;
      legs.forEach((leg) => {
        const km = greatCircleKm(leg.from.lat, leg.from.lon, leg.to.lat, leg.to.lon);
        sumKm += km;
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
        const row = document.createElement("div"); row.className = "list-row";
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

  // --- Explore Synchronized Filters ---
  const expFilters = document.getElementById("explore-filters");
  if (expFilters) {
    const contSel = document.getElementById("exp-cont");
    const catSel = document.getElementById("exp-cat");
    const qInput = document.getElementById("exp-q");
    const countEl = document.getElementById("exp-count");
    function applyExplore() {
      const cont = contSel.value;
      const cat = catSel.value;
      const q = foldToken(qInput.value || "");
      let vis = 0;
      document.querySelectorAll("[data-explore-card]").forEach((el) => {
        const ok = (!cont || (el.getAttribute("data-cont") || "").split(",").includes(cont)) &&
          (!cat || el.getAttribute("data-cat") === cat) &&
          (!q || foldToken(el.getAttribute("data-name") || "").includes(q));
        el.hidden = !ok;
        if (ok) vis++;
      });
      document.querySelectorAll(".explore-dot").forEach((el) => {
        const ok = (!cont || (el.getAttribute("data-cont") || "").split(",").includes(cont)) &&
          (!cat || el.getAttribute("data-cat") === cat) &&
          (!q || foldToken(el.getAttribute("data-name") || "").includes(q));
        el.style.display = ok ? "" : "none";
      });
      if (countEl) countEl.textContent = `${vis}`;
    }
    contSel?.addEventListener("change", applyExplore);
    catSel?.addEventListener("change", applyExplore);
    qInput?.addEventListener("input", applyExplore);
    applyExplore();
  }

  // --- Nearby Lookup (A3 100% local calculation — user coordinates NEVER leave the device!) ---
  const nbBtn = document.getElementById("nb-search");
  if (nbBtn) {
    const nbRes = document.getElementById("nb-results");
    const nbStatus = document.getElementById("nb-status");
    const nbLocate = document.getElementById("nb-locate");
    let placesGeo = null;

    async function ensurePlacesGeo() {
      if (placesGeo) return placesGeo;
      try {
        const r = await fetch(`/api/v1/public/web/places-geo.json?lang=${encodeURIComponent(LOCALE)}`);
        if (!r.ok) throw new Error("http_" + r.status);
        const data = await r.json();
        placesGeo = Array.isArray(data.places) ? data.places : [];
        return placesGeo;
      } catch (_) {
        if (nbStatus) nbStatus.textContent = t("js.nearby.load_error");
        return null;
      }
    }

    async function runNearby() {
      const lat = parseFloat(document.getElementById("nb-lat").value);
      const lon = parseFloat(document.getElementById("nb-lon").value);
      const rad = parseInt(document.getElementById("nb-radius").value, 10) || 200;
      if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
        if (nbStatus) nbStatus.textContent = t("js.fd.invalid");
        return;
      }
      const places = await ensurePlacesGeo();
      if (!places) return;
      nbRes.replaceChildren();
      if (nbStatus) nbStatus.textContent = "";
      const bands = [25, 50, 100, 200];
      const matches = places
        .map((p) => {
          const d = greatCircleKm(lat, lon, p.lat, p.lon);
          const band = bands.find((b) => d <= b) || rad;
          return { ...p, distanceKm: Math.round(d * 10) / 10, bandKm: band };
        })
        .filter((p) => p.distanceKm <= rad)
        .sort((a, b) => a.distanceKm - b.distanceKm)
        .slice(0, 30);
      if (!matches.length) {
        const p = document.createElement("p"); p.className = "muted small"; p.textContent = t("js.nearby.empty");
        nbRes.appendChild(p);
        return;
      }
      matches.forEach((m) => {
        const a = document.createElement("a"); a.className = "list-row"; a.href = m.href;
        const left = document.createElement("strong"); left.textContent = m.name;
        const right = document.createElement("span"); right.className = "tnum small muted"; right.textContent = `${m.distanceKm} km · ≤${m.bandKm} km`;
        a.append(left, right);
        nbRes.appendChild(a);
      });
    }

    nbBtn.addEventListener("click", runNearby);
    nbLocate?.addEventListener("click", () => {
      if (!navigator.geolocation) {
        if (nbStatus) nbStatus.textContent = t("js.nearby.denied");
        return;
      }
      if (nbStatus) nbStatus.textContent = t("js.nearby.locating");
      navigator.geolocation.getCurrentPosition(
        (pos) => {
          document.getElementById("nb-lat").value = pos.coords.latitude.toFixed(4);
          document.getElementById("nb-lon").value = pos.coords.longitude.toFixed(4);
          runNearby();
        },
        () => { if (nbStatus) nbStatus.textContent = t("js.nearby.denied"); },
        { enableHighAccuracy: false, timeout: 8000 }
      );
    });
  }

  // --- Simple Tools Mount (Localized Bingo, Bucket List, Keyboard-Accessible Quizzes) ---
  const toolPage = document.querySelector("[data-tool-page]");
  const mount = document.getElementById("tool-mount");
  if (toolPage && mount) {
    const page = toolPage.getAttribute("data-tool-page");
    if (page === "/travel-bingo") {
      mount.className = "bingo-grid";
      mount.replaceChildren();
      const buttons = [];
      const syncBingo = () => {
        const doneSet = new Set(G.loadState().bingo);
        buttons.forEach((b, idx) => {
          const done = doneSet.has(idx);
          b.classList.toggle("is-done", done);
          b.setAttribute("aria-pressed", done ? "true" : "false");
        });
      };
      for (let idx = 0; idx < 12; idx++) {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "bingo-tile";
        b.textContent = t(`js.bingo.tile.${idx}`);
        b.addEventListener("click", () => {
          G.applyDelta({ toggleBingo: { index: idx } });
          syncBingo();
        });
        buttons.push(b);
        mount.append(b);
      }
      syncBingo();
      window.addEventListener("tv:guest-changed", syncBingo);
    } else if (page === "/bucket-list") {
      const renderBucket = () => {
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
            a.textContent = w.name;
            wrap.append(a);
          });
          mount.append(wrap);
        }
      };
      window.addEventListener("tv:guest-changed", renderBucket);
      renderBucket();
    } else if (page === "/quiz/flags" || page === "/quiz/airports") {
      const kind = page === "/quiz/airports" ? "airports" : "flags";
      async function startQuiz() {
        try {
          const r = await fetch(`/api/v1/public/web/quiz/${kind}?lang=${encodeURIComponent(LOCALE)}&count=10`);
          if (!r.ok) throw new Error("quiz_http_" + r.status);
          const data = await r.json();
          const qs = data.questions || [];
          let idx = 0; let score = 0;
          function renderQ() {
            mount.replaceChildren();
            if (idx >= qs.length) {
              const h = document.createElement("h2"); h.className = "tnum"; h.textContent = t("js.quiz.score", score, qs.length);
              const btn = document.createElement("button"); btn.type = "button"; btn.className = "btn-primary"; btn.textContent = t("js.quiz.play_again");
              btn.addEventListener("click", startQuiz);
              mount.append(h, btn);
              return;
            }
            const q = qs[idx];
            const prog = document.createElement("p"); prog.className = "small muted tnum"; prog.textContent = `${idx + 1} / ${qs.length} · ${t("js.quiz.score", score, qs.length)}`;
            const prompt = document.createElement("h2"); prompt.style.fontSize = kind === "flags" ? "3.2rem" : "1.4rem"; prompt.textContent = q.prompt;
            const grid = document.createElement("div"); grid.className = "card-grid";
            const feedback = document.createElement("p"); feedback.className = "small"; feedback.setAttribute("role", "status"); feedback.setAttribute("aria-live", "polite"); feedback.hidden = true;
            const nextBtn = document.createElement("button"); nextBtn.type = "button"; nextBtn.className = "btn-primary"; nextBtn.textContent = t("js.quiz.next"); nextBtn.hidden = true;
            nextBtn.addEventListener("click", () => { idx++; renderQ(); });
            q.choices.forEach((choice, ci) => {
              const b = document.createElement("button"); b.type = "button"; b.className = "btn-secondary"; b.textContent = choice;
              b.addEventListener("click", () => {
                grid.querySelectorAll("button").forEach((x) => { x.disabled = true; });
                if (ci === q.answerIndex) { score++; feedback.textContent = `${t("js.quiz.correct")} ${q.explanation}`; }
                else { feedback.textContent = `${t("js.quiz.wrong", q.choices[q.answerIndex])} · ${q.explanation}`; }
                feedback.hidden = false; nextBtn.hidden = false; nextBtn.focus();
              });
              grid.appendChild(b);
            });
            mount.append(prog, prompt, grid, feedback, nextBtn);
          }
          renderQ();
        } catch (_) {
          mount.replaceChildren();
          const p = document.createElement("p"); p.className = "muted small"; p.textContent = t("js.quiz.load_error");
          const retry = document.createElement("button"); retry.type = "button"; retry.className = "btn-secondary"; retry.textContent = t("js.stats.retry");
          retry.addEventListener("click", startQuiz);
          mount.append(p, retry);
        }
      }
      startQuiz();
    }
  }
})();
