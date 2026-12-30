package io.tripventory.flightshare.application

import io.tripventory.shared.api.PublicFlightShareDto
import io.tripventory.shared.api.SharedFlightStatusKind
import io.tripventory.shared.flight.share.FlightShareCardModel
import io.tripventory.shared.flight.share.QrCodeMatrix
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Lightweight, mobile-first standalone HTML renderer for `/f/{token}`.
 * Renders complete guest experience before heavy app bundles load:
 * - Safe branded Open Graph metadata (zero PII, zero booking codes, zero attendee lists)
 * - Dark-first Tripventory palette (#101522 / #202A3C / #879CF3 / #48B591) + clean light-mode media query
 * - Inline SVG illustrative great-circle route arc (no third-party JS/fonts/trackers)
 * - Full guest persistence via `localStorage` + `Tripventory-Guest-Token` header (never in URL/QR):
 *   restore state on reload, switch role in place, explicit Leave, disabled-storage honest notice
 * - Multi-leg checkboxes when more than one segment is shared
 * - Day-offset (+1d), delayed revised/original time, gate/terminal, honest freshness & gender-neutral PL/EN
 * - Neutral unavailable page for expired/revoked tokens
 */
@Component
class GuestFlightShareHtmlRenderer {
    fun render(token: String, share: PublicFlightShareDto, languageTag: String?, publicBaseUrl: String?): String {
        val isPl = languageTag?.lowercase()?.startsWith("pl") == true
        val safeToken = escapeAttr(token)
        if (!share.available || share.legs.isEmpty()) {
            val title = if (isPl) "Udostępnienie lotu wygasło" else "Flight share unavailable"
            val body = if (isPl) {
                "Ten link wygasł lub został cofnięty. Prywatne zapisy podróżnych pozostają bez zmian."
            } else {
                "This link has expired or been revoked. Personal travel records remain unchanged."
            }
            return """<!doctype html>
<html lang="${if (isPl) "pl" else "en"}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex,nofollow">
<meta name="referrer" content="no-referrer">
<link rel="icon" href="data:,">
<title>${escapeHtml(title)} · Tripventory</title>
<style>${baseCss()}</style>
</head>
<body>
<main class="wrap">
  <header class="brand">Tripventory</header>
  <section class="card unavailable">
    <p class="eyebrow">${if (isPl) "LOT NIEDOSTĘPNY" else "LINK UNAVAILABLE"}</p>
    <h1>${escapeHtml(title)}</h1>
    <p class="muted">${escapeHtml(body)}</p>
    <a class="btn secondary" href="/">Tripventory</a>
  </section>
</main>
</body>
</html>"""
        }

        val leg = share.legs.first()
        val last = share.legs.last()
        val route = "${leg.originIata} → ${last.destinationIata}"
        val ogTitle = if (isPl) "Lot $route · Tripventory" else "Flight $route · Tripventory"
        val ogDesc = if (isPl) {
            "Sprawdź status lotu, obserwuj przylot lub dołącz — bez zakładania konta."
        } else {
            "Check flight status, follow arrival, or join — no signup required."
        }
        val senderLine = share.senderDisplayName?.takeIf { it.isNotBlank() }?.let { name ->
            val localizedName = if (isPl && name.equals("Traveller", ignoreCase = true)) "Osoba podróżująca" else name
            if (isPl) "$localizedName udostępnia ten lot" else "$localizedName is sharing this flight"
        } ?: if (isPl) "Udostępniony lot" else "Shared flight"

        val status = share.status
        val statusLabel = statusLabel(status?.kind, isPl, status?.personalConfirmedByName)
        val statusClass = when (status?.kind) {
            SharedFlightStatusKind.PERSONALLY_CONFIRMED, SharedFlightStatusKind.LANDED -> "ok"
            SharedFlightStatusKind.CANCELLED, SharedFlightStatusKind.DIVERTED -> "err"
            SharedFlightStatusKind.DELAYED -> "warn"
            else -> "neutral"
        }
        val depTime = leg.scheduledDepartureLocal?.substringAfter('T', "")?.take(5).orEmpty().ifEmpty { "—" }
        val arrTime = last.scheduledArrivalLocal?.substringAfter('T', "")?.take(5).orEmpty().ifEmpty { "—" }
        val depDate = leg.scheduledDepartureLocal?.take(10).orEmpty()
        val dayOffset = computeDayOffset(leg.scheduledDepartureLocal, last.scheduledArrivalLocal)
        val arrDaySuffix = if (dayOffset > 0) " +${dayOffset}d" else if (dayOffset < 0) " ${dayOffset}d" else ""
        val routeSvg = buildInlineRouteSvg(leg.originLat, leg.originLon, last.destLat, last.destLon, leg.originIata, last.destinationIata)
        val qrSvg = runCatching {
            val url = if (!publicBaseUrl.isNullOrBlank()) "${publicBaseUrl.trimEnd('/')}/f/$token" else "/f/$token"
            QrCodeMatrix.encode(url).toSvg(quietZone = 4, modulePx = 3, darkHex = "#101522", lightHex = "#FFFFFF")
        }.getOrNull()
        val admissionsOpen = share.state == "ACTIVE"
        val appHref = "/#/fly/$safeToken"
        val icsHref = "/api/v1/public/flights/$safeToken/calendar.ics"

        val delayedHtml = if (status?.kind == SharedFlightStatusKind.DELAYED && !status.primaryTimeLocal.isNullOrBlank()) {
            val revised = escapeHtml(status.primaryTimeLocal!!.substringAfter('T', status.primaryTimeLocal!!).take(5))
            val orig = status.originalTimeLocal?.let { escapeHtml(it.substringAfter('T', it).take(5)) }
            val line = if (orig != null) {
                if (isPl) "Nowa godzina: $revised (plan: $orig)" else "Revised: $revised (was $orig)"
            } else {
                if (isPl) "Nowa godzina: $revised" else "Revised: $revised"
            }
            """<p class="warn-note tnum">$line</p>"""
        } else ""

        val divertedHtml = if (status?.kind == SharedFlightStatusKind.DIVERTED && !status.actualDestinationIata.isNullOrBlank()) {
            val actual = escapeHtml(status.actualDestinationIata!!)
            val line = if (isPl) "Przekierowano do $actual" else "Diverted to $actual"
            """<p class="err-note">$line</p>"""
        } else ""

        val connectionHtml = if (status?.kind == SharedFlightStatusKind.CONNECTION && !status.connectionAirportIata.isNullOrBlank()) {
            val ap = escapeHtml(status.connectionAirportIata!!)
            val wait = status.connectionWaitMinutes?.let { if (isPl) "$it min" else "${it}m" }.orEmpty()
            val nextDep = status.connectionNextDepartureLocal?.substringAfter('T', "")?.take(5).orEmpty()
            val line = if (isPl) {
                "Przesiadka: $ap${if (wait.isNotBlank()) " · $wait" else ""}${if (nextDep.isNotBlank()) " · odlot $nextDep" else ""}"
            } else {
                "Connection: $ap${if (wait.isNotBlank()) " · $wait" else ""}${if (nextDep.isNotBlank()) " · departs $nextDep" else ""}"
            }
            """<p class="muted small tnum">$line</p>"""
        } else ""

        val gateTermParts = listOfNotNull(
            status?.terminal?.takeIf { it.isNotBlank() }?.let { if (isPl) "Terminal $it" else "Terminal $it" },
            status?.gate?.takeIf { it.isNotBlank() }?.let { if (isPl) "Bramka $it" else "Gate $it" },
        )
        val gateTermHtml = if (gateTermParts.isNotEmpty()) {
            """<p class="muted small tnum">${escapeHtml(gateTermParts.joinToString(" · "))}</p>"""
        } else ""

        val multiLegHtml = if (share.legs.size > 1) {
            val items = share.legs.joinToString("") { item ->
                val lid = escapeAttr(item.legId)
                val routePart = escapeHtml("${item.originIata} → ${item.destinationIata} · ${item.flightNumber}")
                val datePart = item.scheduledDepartureLocal?.take(10)?.takeIf { it.isNotBlank() }?.let { " · <span class=\"nowrap\">${escapeHtml(it)}</span>" }.orEmpty()
                """<label class="leg-check"><input type="checkbox" class="leg-cb" value="$lid" checked data-testid="guest-leg-checkbox"><span>$routePart$datePart</span></label>"""
            }
            """<div class="leg-list" data-testid="guest-leg-list"><p class="field-label">${if (isPl) "Wybierz odcinki" else "Choose segments"}</p>$items</div>"""
        } else ""

        val freshnessText = when {
            status?.kind == SharedFlightStatusKind.STALE_OR_UNKNOWN && status.freshnessMinutes != null ->
                if (isPl) "Dane nieaktualne (${status.freshnessMinutes} min temu) · pokazano rozkład" else "Stale data (${status.freshnessMinutes}m ago) · showing schedule"
            status?.freshnessMinutes != null ->
                if (isPl) "Aktualizacja: ${status.freshnessMinutes} min temu" else "Updated ${status.freshnessMinutes}m ago"
            else ->
                if (isPl) "Rozkład · brak danych na żywo" else "Schedule only · no live feed"
        }

        return """<!doctype html>
<html lang="${if (isPl) "pl" else "en"}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex,nofollow">
<meta name="referrer" content="no-referrer">
<meta property="og:title" content="${escapeAttr(ogTitle)}">
<meta property="og:description" content="${escapeAttr(ogDesc)}">
<meta property="og:type" content="website">
<meta property="og:site_name" content="Tripventory">
<meta name="theme-color" content="#101522">
<link rel="icon" href="data:,">
<title>${escapeHtml(ogTitle)}</title>
<style>${baseCss()}</style>
</head>
<body>
<main class="wrap" data-testid="guest-flight-page">
  <header class="brand-row">
    <span class="brand">Tripventory</span>
    <span class="badge $statusClass" data-testid="guest-flight-status">${escapeHtml(statusLabel)}</span>
  </header>

  <section class="card pass" data-testid="guest-flight-card">
    <p class="eyebrow">${escapeHtml(senderLine)}</p>
    <div class="route-row">
      <div class="airport">
        <span class="iata">${escapeHtml(leg.originIata)}</span>
        <span class="city">${escapeHtml(leg.originCity ?: leg.originIata)}</span>
        <span class="time tnum">${escapeHtml(depTime)}</span>
      </div>
      <div class="arc-slot" aria-hidden="true">$routeSvg</div>
      <div class="airport right">
        <span class="iata">${escapeHtml(last.destinationIata)}</span>
        <span class="city">${escapeHtml(last.destinationCity ?: last.destinationIata)}</span>
        <span class="time tnum">${escapeHtml(arrTime)}${escapeHtml(arrDaySuffix)}</span>
      </div>
    </div>
    <div class="meta-strip">
      <span class="tnum">${escapeHtml(listOf(leg.flightNumber, depDate).filter { it.isNotBlank() }.joinToString(" · "))}</span>
      <span>${if (isPl) "Czasy lokalne" else "Local times"}</span>
    </div>
    $delayedHtml
    $divertedHtml
    $connectionHtml
    $gateTermHtml
    ${if (status?.personalConfirmedAtUtc != null) """<p class="confirmed-note">${escapeHtml(if (isPl) "${status.personalConfirmedByName ?: "Osoba podróżująca"} potwierdza dotarcie na miejsce." else "${status.personalConfirmedByName ?: "Traveller"} confirmed safe arrival.")}</p>""" else ""}
    ${if (status?.aircraftLandedAtUtc != null && status.personalConfirmedAtUtc == null) """<p class="muted small">${escapeHtml(if (isPl) "Potwierdzone lądowanie samolotu (osobno od potwierdzenia osobistego)." else "Confirmed aircraft landing (separate from personal confirmation).")}</p>""" else ""}
    <p class="muted small">${escapeHtml(freshnessText)}</p>
  </section>

  <section class="card actions" data-testid="guest-actions">
    <p id="storage-warning" class="warn-note hidden" data-testid="guest-storage-warning"></p>
    <div id="guest-active-banner" class="active-banner hidden" data-testid="guest-active-banner">
      <span id="guest-active-label"></span>
      <button type="button" class="link-btn danger-link" id="btn-leave" data-testid="guest-leave-btn">${if (isPl) "Opuść" else "Leave"}</button>
    </div>
    ${if (admissionsOpen) """
    $multiLegHtml
    <label class="field-label" for="guest-nick">${if (isPl) "Opcjonalne imię lub pseudonim (niezweryfikowany)" else "Optional nickname (unverified guest)"}</label>
    <input id="guest-nick" name="nickname" maxlength="48" placeholder="${if (isPl) "np. Kasia" else "e.g. Alex"}">
    <div class="btn-row">
      <button type="button" class="btn primary" id="btn-follow" data-role="FOLLOWER" data-testid="guest-follow-btn">${if (isPl) "Obserwuj lot" else "Follow flight"}</button>
      <button type="button" class="btn secondary" id="btn-join" data-role="GUEST_PARTICIPANT" data-testid="guest-join-btn">${if (isPl) "Lecę z Tobą" else "I'm flying too"}</button>
    </div>
    """ else """
    <p id="closed-note" class="muted">${if (isPl) "Nowe dołączenia zostały zakończone. Zapisany lot nadal możesz pobrać do kalendarza." else "New admissions are closed. You can still save the flight to your calendar."}</p>
    <div id="guest-switch-row" class="btn-row hidden">
      <button type="button" class="btn primary" id="btn-follow" data-role="FOLLOWER" data-testid="guest-follow-btn">${if (isPl) "Obserwuj lot" else "Follow flight"}</button>
      <button type="button" class="btn secondary" id="btn-join" data-role="GUEST_PARTICIPANT" data-testid="guest-join-btn">${if (isPl) "Lecę z Tobą" else "I'm flying too"}</button>
    </div>
    """}
    <p id="action-result" class="result" role="status" aria-live="polite" data-testid="guest-action-result"></p>
    <div class="links-row">
      <a class="link-btn" href="$icsHref" download data-testid="guest-calendar-link">${if (isPl) "Zapisz w kalendarzu (.ics)" else "Save to calendar (.ics)"}</a>
      <button type="button" class="link-btn" id="btn-copy">${if (isPl) "Kopiuj szczegóły" else "Copy flight"}</button>
      <a class="link-btn" href="$appHref" data-testid="guest-open-app-link">${if (isPl) "Otwórz w aplikacji" else "Open in Tripventory"}</a>
    </div>
  </section>

  ${if (qrSvg != null) """<details class="card quiet-disclosure"><summary>${if (isPl) "Pokaż kod QR tego lotu" else "Show QR for this flight"}</summary><div class="qr-plate">$qrSvg</div></details>""" else ""}
  <footer class="foot muted small">${if (isPl) "Brak kodu rezerwacji, danych osobowych i listy innych uczestników. Strona nie jest indeksowana." else "No booking code, contact details, or attendee list are exposed. Not indexed."}</footer>
</main>
<script>
(function(){
  const token = ${jsString(token)};
  const key = 'tv_guest_' + token;
  const out = document.getElementById('action-result');
  const nickInput = document.getElementById('guest-nick');
  const activeBanner = document.getElementById('guest-active-banner');
  const activeLabel = document.getElementById('guest-active-label');
  const switchRow = document.getElementById('guest-switch-row');
  const storageWarn = document.getElementById('storage-warning');
  const leaveBtn = document.getElementById('btn-leave');
  const isPl = ${if (isPl) "true" else "false"};

  function storageWorks(){
    try {
      const probe = '__tv_probe__';
      window.localStorage.setItem(probe, '1');
      window.localStorage.removeItem(probe);
      return true;
    } catch (_) { return false; }
  }
  const hasStorage = storageWorks();
  let currentGuestToken = null;
  if (hasStorage) {
    try { currentGuestToken = window.localStorage.getItem(key); } catch(_) { currentGuestToken = null; }
  } else if (storageWarn) {
    storageWarn.textContent = isPl
      ? 'Pamięć przeglądarki jest wyłączona — dostęp gościa nie zostanie zapamiętany po odświeżeniu.'
      : 'Browser storage is disabled — guest access will not persist after reload.';
    storageWarn.classList.remove('hidden');
  }

  function saved(msg, isErr){
    if(!out){ return; }
    out.textContent = msg || '';
    out.classList.toggle('is-error', Boolean(isErr));
  }
  function roleText(role){
    if (role === 'FOLLOWER') return isPl ? 'Obserwujesz ten lot (gość, bez konta).' : 'Following this flight (guest, no account).';
    return isPl ? 'Dołączono jako gość (niezweryfikowany).' : 'Joined as an unverified guest.';
  }
  function showActive(role, nick, legIds){
    if (activeBanner && activeLabel) {
      const suffix = nick ? ' · ' + nick : '';
      activeLabel.textContent = roleText(role) + suffix;
      activeBanner.classList.remove('hidden');
    }
    if (switchRow) switchRow.classList.remove('hidden');
    if (nickInput && nick) nickInput.value = nick;
    if (Array.isArray(legIds) && legIds.length > 0) {
      const set = new Set(legIds);
      document.querySelectorAll('.leg-cb').forEach(cb => { cb.checked = set.has(cb.value); });
    }
  }
  function clearActive(){
    currentGuestToken = null;
    if (hasStorage) { try { window.localStorage.removeItem(key); } catch(_) {} }
    if (activeBanner) activeBanner.classList.add('hidden');
    if (switchRow) switchRow.classList.add('hidden');
  }
  function selectedLegIds(){
    const cbs = Array.from(document.querySelectorAll('.leg-cb'));
    if (cbs.length === 0) return [];
    return cbs.filter(cb => cb.checked).map(cb => cb.value);
  }

  async function restoreState(){
    if (!currentGuestToken) return;
    try {
      const res = await fetch('/api/v1/public/flights/' + encodeURIComponent(token), {
        headers: { 'Tripventory-Guest-Token': currentGuestToken },
        cache: 'no-store'
      });
      if (!res.ok) {
        clearActive();
        saved(isPl ? 'Poprzedni dostęp gościa nie jest już aktywny.' : 'Your previous guest access is no longer active.', true);
        return;
      }
      const data = await res.json();
      if (data.guestRole) {
        showActive(data.guestRole, data.guestNickname || '', data.acceptedLegIds || []);
      } else {
        clearActive();
        saved(isPl ? 'Poprzedni dostęp gościa został zakończony.' : 'Your previous guest access has ended.', true);
      }
    } catch (_) {
      saved(isPl ? 'Offline — nie udało się odświeżyć statusu gościa.' : 'Offline — could not refresh guest status.', true);
    }
  }

  async function join(role){
    const legIds = selectedLegIds();
    const allCbs = document.querySelectorAll('.leg-cb');
    if (allCbs.length > 0 && legIds.length === 0) {
      saved(isPl ? 'Wybierz co najmniej jeden odcinek.' : 'Select at least one segment.', true);
      return;
    }
    try {
      const headers = {'Content-Type': 'application/json'};
      if (currentGuestToken) headers['Tripventory-Guest-Token'] = currentGuestToken;
      const res = await fetch('/api/v1/public/flights/' + encodeURIComponent(token) + '/guest-join', {
        method: 'POST',
        headers: headers,
        body: JSON.stringify({
          role: role,
          nickname: nickInput ? nickInput.value.trim() : '',
          acceptedLegIds: legIds
        })
      });
      if (res.status === 409) {
        saved(isPl ? 'Nowe dołączenia do tej sesji zostały zamknięte.' : 'Admissions for this session are closed.', true);
        return;
      }
      if (!res.ok) {
        saved(isPl ? 'Nie udało się zapisać. Spróbuj ponownie.' : 'Could not save. Please try again.', true);
        return;
      }
      const data = await res.json();
      currentGuestToken = data.guestToken;
      if (hasStorage) { try { window.localStorage.setItem(key, data.guestToken); } catch(_) {} }
      showActive(data.role || role, data.nickname || '', legIds);
      saved(role === 'FOLLOWER'
        ? (isPl ? 'Obserwujesz ten lot. Żadne konto nie jest wymagane.' : 'You are following this flight. No signup required.')
        : (isPl ? 'Dołączono jako gość (niezweryfikowany).' : 'Joined as an unverified guest.'), false);
    } catch (_) {
      saved(isPl ? 'Brak połączenia.' : 'Offline — try again.', true);
    }
  }

  async function leave(){
    if (!currentGuestToken) return;
    try {
      const res = await fetch('/api/v1/public/flights/' + encodeURIComponent(token) + '/guest-join', {
        method: 'DELETE',
        headers: { 'Tripventory-Guest-Token': currentGuestToken }
      });
      if (!res.ok && res.status !== 204 && res.status !== 404) {
        saved(isPl ? 'Nie udało się opuścić. Spróbuj ponownie.' : 'Could not leave. Please try again.', true);
        return;
      }
      clearActive();
      saved(isPl ? 'Opuszczono ten lot.' : 'You left this flight.', false);
    } catch (_) {
      saved(isPl ? 'Brak połączenia.' : 'Offline — try again.', true);
    }
  }

  const bf = document.getElementById('btn-follow');
  const bj = document.getElementById('btn-join');
  if (bf) bf.addEventListener('click', () => join('FOLLOWER'));
  if (bj) bj.addEventListener('click', () => join('GUEST_PARTICIPANT'));
  if (leaveBtn) leaveBtn.addEventListener('click', leave);
  const bc = document.getElementById('btn-copy');
  if (bc) bc.addEventListener('click', async () => {
    const text = ${jsString("${leg.flightNumber} ${leg.originIata} → ${last.destinationIata} ($depDate)")};
    try { await navigator.clipboard.writeText(text); saved(isPl ? 'Skopiowano bezpieczne dane lotu.' : 'Copied safe flight details.', false); }
    catch (_) { saved(text, false); }
  });
  restoreState();
})();
</script>
</body>
</html>"""
    }

    private fun computeDayOffset(depLocal: String?, arrLocal: String?): Long {
        val depDate = depLocal?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return 0
        val arrDate = arrLocal?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return 0
        return ChronoUnit.DAYS.between(depDate, arrDate)
    }

    private fun statusLabel(kind: SharedFlightStatusKind?, isPl: Boolean, name: String?): String = when (kind) {
        SharedFlightStatusKind.PERSONALLY_CONFIRMED -> if (isPl) "Na miejscu (${name ?: "potwierdzone"})" else "Arrived (${name ?: "confirmed"})"
        SharedFlightStatusKind.LANDED -> if (isPl) "Wylądował" else "Landed"
        SharedFlightStatusKind.IN_FLIGHT -> if (isPl) "W locie" else "In flight"
        SharedFlightStatusKind.DELAYED -> if (isPl) "Opóźniony" else "Delayed"
        SharedFlightStatusKind.CANCELLED -> if (isPl) "Odwołany" else "Cancelled"
        SharedFlightStatusKind.DIVERTED -> if (isPl) "Przekierowany" else "Diverted"
        SharedFlightStatusKind.CONNECTION -> if (isPl) "Przesiadka" else "Connection"
        SharedFlightStatusKind.STALE_OR_UNKNOWN -> if (isPl) "Nieaktualne" else "Stale"
        else -> if (isPl) "Planowany" else "Scheduled"
    }

    private fun buildInlineRouteSvg(lat1: Double?, lon1: Double?, lat2: Double?, lon2: Double?, origin: String, dest: String): String {
        val label = if (lat1 != null && lon1 != null && lat2 != null && lon2 != null) {
            FlightShareCardModel.illustrativeGreatCircle(lat1, lon1, lat2, lon2, 16)
            "Illustrative route arc"
        } else "Route"
        return """<svg viewBox="0 0 120 40" width="100%" height="40" role="img" aria-label="$label $origin to $dest">
  <path d="M 8 30 Q 60 2 112 30" fill="none" stroke="var(--accent)" stroke-width="2" stroke-dasharray="4 3" opacity="0.85"/>
  <circle cx="8" cy="30" r="3.5" fill="var(--accent)"/>
  <circle cx="112" cy="30" r="3.5" fill="var(--success)"/>
  <path d="M60 12 l6 4 l-6 4 l1.5 -4 z" fill="var(--text)"/>
</svg>"""
    }

    private fun baseCss(): String = """
:root{--bg:#101522;--surface:#1C2535;--surface-hi:#202A3C;--line:#343D52;--text:#E8EBF5;--muted:#C2C9DA;--accent:#879CF3;--on-accent:#101522;--success:#48B591;--warn:#FFB96D;--err:#FFB4AB;}
@media(prefers-color-scheme:light){:root{--bg:#F4F6FB;--surface:#FFFFFF;--surface-hi:#EDF1F9;--line:#D4DCEB;--text:#141C2E;--muted:#4B5670;--accent:#3A56D4;--on-accent:#FFFFFF;--success:#1E7E5F;--warn:#A65A00;--err:#B3261E;}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;line-height:1.45;}
.wrap{max-width:460px;margin:0 auto;padding:20px 16px 36px;display:flex;flex-direction:column;gap:14px;}
.brand-row{display:flex;justify-content:space-between;align-items:center;gap:8px;}
.brand{font-weight:800;letter-spacing:-.02em;font-size:1.1rem;}
.card{background:var(--surface);border:1px solid var(--line);border-radius:20px;padding:18px;}
.eyebrow{margin:0 0 10px;font-size:.78rem;text-transform:uppercase;letter-spacing:.08em;color:var(--muted);font-weight:600;}
.route-row{display:grid;grid-template-columns:1fr 1.1fr 1fr;align-items:center;gap:6px;}
.airport{display:flex;flex-direction:column;gap:2px;}
.airport.right{text-align:right;align-items:flex-end;}
.iata{font-size:1.9rem;font-weight:800;letter-spacing:-.04em;line-height:1.05;}
.city{font-size:.82rem;color:var(--muted);}
.time{font-size:1.05rem;font-weight:700;margin-top:4px;white-space:nowrap;}
.tnum{font-variant-numeric:tabular-nums;}
.meta-strip{display:flex;justify-content:space-between;gap:8px;margin-top:14px;padding-top:12px;border-top:1px solid var(--line);font-size:.88rem;color:var(--muted);}
.badge{font-size:.78rem;font-weight:700;padding:4px 10px;border-radius:999px;border:1px solid var(--line);white-space:nowrap;}
.badge.ok{color:var(--success);border-color:var(--success);}
.badge.warn{color:var(--warn);border-color:var(--warn);}
.badge.err{color:var(--err);border-color:var(--err);}
.badge.neutral{color:var(--accent);border-color:var(--accent);}
.field-label{display:block;font-size:.82rem;color:var(--muted);margin-bottom:6px;}
input[type="text"],input:not([type]){width:100%;padding:12px 14px;border-radius:12px;border:1px solid var(--line);background:var(--surface-hi);color:var(--text);font-size:1rem;margin-bottom:12px;}
.leg-list{display:flex;flex-direction:column;gap:6px;margin-bottom:12px;}
.leg-check{display:flex;align-items:center;gap:8px;font-size:.88rem;padding:8px 10px;border-radius:10px;background:var(--surface-hi);border:1px solid var(--line);cursor:pointer;}
.leg-check input{width:18px;height:18px;margin:0;accent-color:var(--accent);}
.btn-row{display:grid;grid-template-columns:1fr 1fr;gap:10px;}
.btn{min-height:48px;border-radius:999px;border:1px solid transparent;font-weight:700;font-size:.95rem;cursor:pointer;padding:10px 14px;display:inline-flex;align-items:center;justify-content:center;text-decoration:none;}
.btn.primary{background:var(--accent);color:var(--on-accent);}
.btn.secondary{background:var(--surface-hi);color:var(--text);border-color:var(--line);}
.links-row{display:flex;flex-wrap:wrap;gap:10px 18px;margin-top:14px;padding-top:12px;border-top:1px solid var(--line);justify-content:center;}
.link-btn{background:none;border:0;color:var(--accent);font:inherit;font-size:.86rem;font-weight:600;padding:4px 0;text-decoration:none;cursor:pointer;white-space:nowrap;}
.danger-link{color:var(--err);flex-shrink:0;}
.nowrap{white-space:nowrap;}
.active-banner{display:flex;justify-content:space-between;align-items:center;gap:12px;padding:10px 12px;margin-bottom:12px;border-radius:12px;background:rgba(72,181,145,.12);border:1px solid rgba(72,181,145,.35);font-size:.86rem;font-weight:600;color:var(--success);}
.result{margin:12px 0 0;padding:9px 12px;border-radius:10px;background:rgba(72,181,145,.12);font-size:.86rem;font-weight:600;color:var(--success);text-align:center;}
.result.is-error{background:rgba(255,180,171,.12);color:var(--err);}
.result:empty{display:none;}
.warn-note{margin:10px 0 0;padding:8px 12px;border-radius:10px;background:rgba(255,185,109,.12);color:var(--warn);font-weight:600;font-size:.86rem;}
.err-note{margin:10px 0 0;padding:8px 12px;border-radius:10px;background:rgba(255,180,171,.12);color:var(--err);font-weight:600;font-size:.86rem;}
.confirmed-note{margin:10px 0 0;padding:10px 12px;border-radius:12px;background:rgba(72,181,145,.12);color:var(--success);font-weight:600;font-size:.9rem;}
.hidden{display:none!important;}
.muted{color:var(--muted);} .small{font-size:.8rem;margin:8px 0 0;}
.quiet-disclosure summary{cursor:pointer;font-weight:600;font-size:.9rem;color:var(--muted);}
.qr-plate{background:#FFFFFF;border:1px solid var(--line);border-radius:14px;padding:14px;margin-top:12px;display:flex;justify-content:center;}
.qr-plate svg{display:block;max-width:100%;height:auto;}
.foot{text-align:center;}
.unavailable h1{margin:0 0 8px;font-size:1.35rem;}
@media(max-width:340px){.wrap{padding:14px 12px 28px;}.iata{font-size:1.55rem;}.btn-row{grid-template-columns:1fr;}}
"""

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun escapeAttr(raw: String): String = escapeHtml(raw).replace("\"", "&quot;").replace("'", "&#39;")

    private fun jsString(raw: String): String = "\"" + raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "")
        .replace("<", "\\u003C") + "\""
}
