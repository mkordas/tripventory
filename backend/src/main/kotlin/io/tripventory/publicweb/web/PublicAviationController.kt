package io.tripventory.publicweb.web

import io.tripventory.briefing.AirportBriefingCatalogueSource
import io.tripventory.briefing.currentVerifiedDetails
import io.tripventory.briefing.verifiedClaimFields
import io.tripventory.briefing.verifiedClaimSources
import io.tripventory.geography.domain.ourAirportsEntityId
import io.tripventory.publicweb.catalogue.PublicAirport
import java.time.Clock
import java.time.LocalDate
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.publicweb.config.PublicWebProperties
import io.tripventory.publicweb.seo.JsonLdBuilder
import io.tripventory.publicweb.seo.PublicUrlCanonicalizer
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit

@RestController
class PublicAviationController(
    private val catalogue: PublicCatalogueFacade,
    private val layout: PublicHtmlLayout,
    private val i18n: PublicWebI18n,
    private val canonicalizer: PublicUrlCanonicalizer,
    private val properties: PublicWebProperties,
    private val briefingSource: AirportBriefingCatalogueSource? = null,
    private val clock: Clock = Clock.systemUTC(),
) {
    @GetMapping("/airports/map", "/pl/airports/map")
    fun mapAlias(): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY).header("Location", "/airports").build()

    @GetMapping("/airports", produces = [MediaType.TEXT_HTML_VALUE])
    fun airportsEn(): ResponseEntity<String> = renderAirports(PublicLocale.EN)

    @GetMapping("/pl/airports", produces = [MediaType.TEXT_HTML_VALUE])
    fun airportsPl(): ResponseEntity<String> = renderAirports(PublicLocale.PL)

    private fun renderAirports(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val cards = catalogue.airports.joinToString("") { a ->
            val scorePill = a.score?.let { """<span class="score-pill tnum">${"%.1f".format(it.totalOutOf100)}</span>""" }.orEmpty()
            """<a class="atlas-card compact" href="$pfx/airports/${a.slug}"><div class="card-top"><span class="eyebrow tnum">${layout.escapeHtml(a.iata)}</span>$scorePill</div><h3>${layout.escapeHtml(a.name)}</h3></a>"""
        }
        val body = """
        <section class="page-head compact-start-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.aviation") to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "aviation.airports.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "aviation.airports.subtitle"))} <span class="small">${layout.escapeHtml(i18n.get(loc, "aviation.caveat"))}</span></p>
          <div class="chip-grid">
            <a class="chip-link" href="$pfx/airlines">${layout.escapeHtml(i18n.get(loc, "aviation.airlines.h1"))} (${catalogue.airlines.size})</a>
            <a class="chip-link" href="$pfx/aircraft">${layout.escapeHtml(i18n.get(loc, "aviation.aircraft.h1"))} (${catalogue.aircraft.size})</a>
            <a class="chip-link" href="$pfx/flight-distance">${layout.escapeHtml(i18n.get(loc, "footer.tools"))}</a>
          </div>
        </section>
        <section class="story-section compact-start-content"><div class="card-grid airport-directory-grid">$cards</div></section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/airports", i18n.get(loc, "aviation.airports.title"), i18n.get(loc, "aviation.airports.subtitle")), body))
    }

    @GetMapping("/airports/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun airportEn(
        @PathVariable slug: String,
        @RequestParam(name = "terminal", defaultValue = "all") terminal: String = "all",
    ): ResponseEntity<String> = renderAirport(PublicLocale.EN, slug, terminal)

    @GetMapping("/pl/airports/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun airportPl(
        @PathVariable slug: String,
        @RequestParam(name = "terminal", defaultValue = "all") terminal: String = "all",
    ): ResponseEntity<String> = renderAirport(PublicLocale.PL, slug, terminal)

    private fun renderAirport(loc: PublicLocale, slug: String, terminalParam: String = "all"): ResponseEntity<String> {
        val a = catalogue.airportsBySlug[slug.lowercase()] ?: return notFound(loc)
        val pfx = loc.pathPrefix
        val canonicalUrl = canonicalizer.canonicalUrl(canonicalizer.localizedPath(loc, "/airports/${a.slug}"))
        val jsonLd = JsonLdBuilder.graph(
            JsonLdBuilder.breadcrumb(listOf("Tripventory" to "${properties.normalizedBaseUrl}${if (pfx.isEmpty()) "/" else "$pfx/"}", i18n.get(loc, "nav.aviation") to "${properties.normalizedBaseUrl}$pfx/airports", a.iata to canonicalUrl)),
            JsonLdBuilder.airport(canonicalUrl, a.name, a.iata),
        )
        val metaItems = buildList {
            a.icao?.let { add(i18n.get(loc, "aviation.icao") to it) }
            add(i18n.get(loc, "aviation.label.status") to a.lifecycle)
            a.vaultedTier?.let { add(i18n.get(loc, "aviation.label.vaulted_tier") to it) }
            a.specialApproach?.let { add(i18n.get(loc, "aviation.label.special_approach") to it.replace('_', ' ')) }
            if (a.latitude != null && a.longitude != null) add(i18n.get(loc, "aviation.label.coordinates") to "${"%.4f".format(a.latitude)}, ${"%.4f".format(a.longitude)}")
            a.countryKey?.let { key -> catalogue.countriesByKey[key]?.let { add(i18n.get(loc, "aviation.label.country") to it.name(loc)) } }
        }
        val metaHtml = """<div class="facts-grid">""" + metaItems.joinToString("") { (k, v) ->
            """<div class="fact-item"><span class="muted small">${layout.escapeHtml(k)}</span><strong class="tnum">${layout.escapeHtml(v)}</strong></div>"""
        } + "</div>"
        val lineageHtml = if (a.historicalLineage.isNotEmpty()) {
            """<div class="story-section card-surface"><h2>${layout.escapeHtml(i18n.get(loc, "aviation.label.lineage", a.iata))}</h2><div class="list-rows">""" +
                a.historicalLineage.joinToString("") { l ->
                    """<div class="list-row"><span><strong>${layout.escapeHtml(l.name)}</strong> <span class="muted small tnum">(${layout.escapeHtml(l.ident)} · ${layout.escapeHtml(l.lifecycle)})</span></span><span class="tnum small muted">${layout.escapeHtml(l.validFrom.ifBlank { "…" })} → ${layout.escapeHtml(l.validTo.ifBlank { i18n.get(loc, "aviation.present") })}</span></div>"""
                } + "</div></div>"
        } else ""
        val locationHtml = a.countryKey?.let { catalogue.countriesByKey[it] }?.let { country ->
            val shape = catalogue.mapGeometry.countrySilhouetteSvg(country.mapKey, country.name(loc), "airport-country")
            """<a class="airport-location" href="$pfx/countries/${country.slug}">$shape<span>${layout.escapeHtml(country.name(loc))} →</span></a>"""
        }.orEmpty()
        val factsHtml = if (a.facts.isEmpty()) {
            """<p class="muted small">${layout.escapeHtml(i18n.get(loc, "aviation.terminal_empty"))}</p>"""
        } else {
            """<div class="facts-grid">""" + a.facts.joinToString("") { (k, v) ->
                val label = if (k.uppercase() == "OPEN_24H") i18n.get(loc, "aviation.hours") else k.replace('_', ' ')
                val value = when (v.uppercase()) {
                    "YES" -> i18n.get(loc, "aviation.yes")
                    "NO" -> i18n.get(loc, "aviation.no")
                    else -> v
                }
                """<div class="fact-item"><span class="muted small">${layout.escapeHtml(label)}</span><strong>${layout.escapeHtml(value)}</strong></div>"""
            } + "</div>"
        }
        val scoreHtml = a.score?.let { s ->
            """<div class="score-panel card-surface"><div class="score-big tnum">${"%.1f".format(s.totalOutOf100)}<span>/100</span></div><p class="muted small">${layout.escapeHtml(s.rationaleEn)}</p><p class="micro muted">${layout.escapeHtml(i18n.get(loc, "aviation.score_label"))} (v0.4) — <a href="$pfx/methodology">${layout.escapeHtml(i18n.get(loc, "common.methodology_link"))}</a></p></div>"""
        }.orEmpty()
        val briefingHtml = renderPublicBriefingSection(loc, a, terminalParam)
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.aviation") to "$pfx/airports", a.iata to null))}
          <p class="kicker tnum">${layout.escapeHtml(a.iata)}${a.icao?.takeIf { it != a.iata }?.let { " / $it" }.orEmpty()}${if (a.vaultedTier != null) " · VAULTED" else ""}</p>
          <h1>${layout.escapeHtml(a.name)}</h1>
          <p class="small muted">${layout.escapeHtml(i18n.get(loc, "aviation.caveat"))}</p>
          $metaHtml
        </section>
        $lineageHtml
        <section class="detail-grid airport-detail-grid${if (a.score == null) " airport-detail-grid--unrated" else ""}">
          ${if (a.score != null) """<div class="airport-score-column">$scoreHtml</div>""" else ""}
          <div class="card-surface airport-facts-column"><h2>${layout.escapeHtml(i18n.get(loc, "aviation.terminal_heading"))}</h2>$locationHtml$factsHtml</div>
        </section>
        $briefingHtml
        """.trimIndent()
        return okHtml(
            layout.render(
                PublicPageMeta(
                    locale = loc,
                    logicalPath = "/airports/${a.slug}",
                    title = "${a.name} (${a.iata}) — ${i18n.get(loc, "aviation.details_suffix")} | Tripventory",
                    description = a.score?.rationaleEn?.take(150) ?: i18n.get(loc, "aviation.airport_meta", a.name, a.iata),
                    ogImagePath = "/public-assets/og/airport/${a.slug}.png",
                    jsonLd = jsonLd,
                ),
                body,
            )
        )
    }

    private fun renderPublicBriefingSection(loc: PublicLocale, airport: PublicAirport, terminalParam: String): String {
        // Static SEO pages must not attach briefing records to a reused passenger code.
        if (airport.lifecycle != "ACTIVE" || !airport.nameIsVerified) return ""
        val ident = (airport.briefingSourceIdent ?: airport.icao)?.takeIf { it.matches(Regex("[A-Z0-9]{4}")) } ?: return ""
        if (airport.historicalLineage.isNotEmpty() &&
            airport.historicalLineage.filter { it.lifecycle == "ACTIVE" }.singleOrNull()?.ident != ident) return ""
        val briefing = briefingSource?.briefingFor(airport.iata, ourAirportsEntityId(ident))
            ?.currentVerifiedDetails(LocalDate.now(clock)) ?: return ""
        val slug = airport.slug
        val pfx = loc.pathPrefix
        val isPl = loc == PublicLocale.PL
        val terminals = briefing.terminals.filter { it.active && it.id != "unspecified" }
        val activeTerm = terminalParam.trim().lowercase().takeIf { key -> key == "all" || terminals.any { it.id.equals(key, true) } } ?: "all"
        val allLabel = if (isPl) "Wszystkie terminale" else "All terminals"
        val heading = if (isPl) "Przewodnik po lotnisku" else "Airport Briefing"
        val flightCta = if (isPl) "Pokaż dla mojego lotu" else "Show for my flight"
        val resetLabel = if (isPl) "Resetuj filtr" else "Reset filter"

        fun matchesTerm(term: String?): Boolean =
            activeTerm == "all" || term.equals(activeTerm, ignoreCase = true) || term.equals("all", ignoreCase = true)

        val security = briefing.securityRules.filter { matchesTerm(it.terminal) }
        val lounges = briefing.loungeProfiles.filter { matchesTerm(it.terminal) }
        val wifi = briefing.wifiNetworks.filter { matchesTerm(it.terminal) }
        val transfers = briefing.terminalTransfers.filter { activeTerm == "all" || it.fromTerminal.equals(activeTerm, true) || it.toTerminal.equals(activeTerm, true) }
        val placesById = briefing.places.associateBy { it.id }
        fun verifiedPlace(subject: String, field: String, placeId: String?): io.tripventory.shared.api.BriefingPlaceDto? =
            placeId?.takeIf { field in briefing.verifiedClaimFields(subject) }?.let(placesById::get)
        fun verifiedTerminal(place: io.tripventory.shared.api.BriefingPlaceDto?): String? =
            place?.terminal?.takeIf { "terminal" in briefing.verifiedClaimFields(place.id) }
        val services = briefing.services.filter { svc ->
            "category" in briefing.verifiedClaimFields(svc.id) &&
                matchesTerm(verifiedTerminal(verifiedPlace(svc.id, "placeId", svc.placeId)))
        }
        val journeys = briefing.journeys.filter { journey ->
            val fields = briefing.verifiedClaimFields(journey.id)
            "destination" in fields && "modes" in fields &&
                matchesTerm(verifiedTerminal(verifiedPlace(journey.id, "origin", journey.origin)))
        }
        val totalItems = security.size + lounges.size + wifi.size + transfers.size + services.size + journeys.size
        if (totalItems == 0 && activeTerm == "all") return ""
        val sourceLabel = if (isPl) "Źródło" else "Source"
        fun sourceLinks(ids: List<String>): String = briefing.evidence.filter { it.id in ids }.distinctBy { it.url }
            .joinToString(" ") { e ->
                """<a class="small" href="${layout.escapeHtml(e.url)}" rel="noopener noreferrer">${layout.escapeHtml("$sourceLabel: ${e.publisher} (${e.verifiedOn})")}</a>"""
            }

        val navLinks = buildString {
            val clsAll = if (activeTerm == "all") "chip-link active" else "chip-link"
            append("""<a class="$clsAll" href="$pfx/airports/$slug#briefing">${layout.escapeHtml(allLabel)}</a>""")
            for (t in terminals) {
                val cls = if (activeTerm.equals(t.id, true)) "chip-link active" else "chip-link"
                append("""<a class="$cls" href="$pfx/airports/$slug?terminal=${layout.escapeHtml(t.id)}#briefing">${layout.escapeHtml(t.id.uppercase())}</a>""")
            }
            if (activeTerm != "all") {
                append("""<a class="chip-link" href="$pfx/airports/$slug#briefing">${layout.escapeHtml(resetLabel)}</a>""")
            }
        }

        val sections = buildString {
            if (totalItems == 0) append("""<p class="muted">${if (isPl) "Brak zweryfikowanych informacji dla tego terminala." else "No verified details for this terminal."}</p>""")
            if (security.isNotEmpty()) {
                append("""<details open><summary><strong>${if (isPl) "Kontrola i płyny" else "Security & liquids"} (${security.size})</strong></summary><div class="list-rows">""")
                for (r in security) {
                    val lim = r.containerLimitMl?.let { if (it >= 1000 && it % 1000 == 0) "${it / 1000} L" else "$it ml" } ?: (if (isPl) "Nie ustalono" else "Unknown")
                    val conditional = !r.notesEn.isNullOrBlank()
                    val limitLabel = when {
                        r.queue.equals("ALL", true) || r.additionalContainerLimitMl != null -> if (isPl) "Na pojemnik: $lim" else "Per container: $lim"
                        conditional -> if (isPl) "Limit warunkowy: $lim" else "Conditional limit: $lim"
                        else -> lim
                    }
                    val extra = r.additionalContainerLimitMl
                    val extraCount = r.additionalContainerCount
                    val extraLabel = if (extra != null && extraCount != null) {
                        val size = if (extra % 1000 == 0) "${extra / 1000} L" else "$extra ml"
                        if (isPl) "Limit warunkowy: $size ($extraCount dodatkowy pojemnik na osobę)"
                        else "Conditional limit: $size ($extraCount additional container per person)"
                    } else null
                    val bagLabel = r.bagCapacityMl?.let { size ->
                        val volume = if (size % 1000 == 0) "${size / 1000} L" else "$size ml"
                        if (r.requiresTransparentBag == true) {
                            if (isPl) "Przezroczysta torebka: $volume" else "Transparent bag: $volume"
                        } else if (isPl) "Pojemność torebki: $volume" else "Bag capacity: $volume"
                    }
                    val additional = listOfNotNull(extraLabel, bagLabel).joinToString(" · ").takeIf { it.isNotEmpty() }
                        ?.let { "<span class=\"small muted\">${layout.escapeHtml(it)}</span>" }.orEmpty()
                    val note = r.notesEn?.takeIf { it.isNotBlank() }?.let { "<span class=\"small muted\">${if (isPl) "Uwaga źródłowa (po angielsku)" else "Source note (English)"}: ${layout.escapeHtml(it)}</span>" }.orEmpty()
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(r.terminal.uppercase())}</strong> · ${layout.escapeHtml(r.queue)}$note <span class="muted small">${sourceLinks(r.evidenceIds)}</span></span><span class="tnum">${layout.escapeHtml(limitLabel)}$additional</span></div>""")
                }
                append("</div></details>")
            }
            if (lounges.isNotEmpty()) {
                append("""<details open><summary><strong>${if (isPl) "Saloniki" else "Lounges"} (${lounges.size})</strong></summary><div class="list-rows">""")
                for (l in lounges) {
                    val zone = "${l.terminal.uppercase()} · ${l.zone} · ${l.borderZone}"
                    val hrs = l.hoursLocal ?: (if (isPl) "Godziny nieustalone" else "Hours unknown")
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(l.name)}</strong> <span class="muted small">(${layout.escapeHtml(zone)})</span> <span class="muted small">${sourceLinks(l.evidenceIds)}</span></span><span class="small tnum">${layout.escapeHtml(hrs)}</span></div>""")
                }
                append("</div></details>")
            }
            if (wifi.isNotEmpty()) {
                append("""<details open><summary><strong>Wi-Fi (${wifi.size})</strong></summary><div class="list-rows">""")
                for (w in wifi) {
                    val ssidLabel = w.ssid ?: w.networkLabel ?: (if (isPl) "Nazwa nieustalona" else "Network name unknown")
                    val login = when (w.passwordPolicy) {
                        "NONE" -> if (isPl) "Bez hasła" else "No password required"
                        "PUBLIC_SHARED" -> if (isPl) "Publiczne hasło" else "Shared public password"
                        "PERSONAL_CODE" -> if (isPl) "Kod indywidualny" else "Personal code"
                        "SMS_OTP" -> if (isPl) "Weryfikacja SMS" else "SMS verification"
                        "EMAIL_REQUIRED" -> if (isPl) "Wymagany e-mail" else "Email required"
                        else -> if (isPl) "Logowanie nieustalone" else "Sign-in unknown"
                    }
                    val cost = when (w.isFree) {
                        true -> if (isPl) "Bezpłatne" else "Free"
                        false -> if (isPl) "Płatne" else "Paid"
                        null -> if (isPl) "Cena nieustalona" else "Cost unknown"
                    }
                    val pass = w.publicPassword?.takeIf { w.passwordPolicy == "PUBLIC_SHARED" && it.isNotBlank() }
                    val ads = when (w.adsType) {
                        "NONE" -> if (isPl) "Bez reklam" else "No ads"
                        "BANNER" -> if (isPl) "Banery" else "Banner ads"
                        "MANDATORY_VIDEO" -> if (isPl) "Obowiązkowy film" else "Mandatory video"
                        "RECURRING" -> if (isPl) "Powtarzające się reklamy" else "Repeated ads"
                        else -> if (isPl) "Reklamy nieustalone" else "Advertising unknown"
                    }
                    val conditions = listOfNotNull(cost, login, pass, ads).joinToString(" · ")
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(ssidLabel)}</strong> <span class="muted small">${sourceLinks(w.evidenceIds)}</span></span><span class="small muted">${layout.escapeHtml(conditions)}</span></div>""")
                }
                append("</div></details>")
            }
            if (transfers.isNotEmpty()) {
                append("""<details><summary><strong>${if (isPl) "Przejścia między terminalami" else "Terminal transfers"} (${transfers.size})</strong></summary><div class="list-rows">""")
                for (tr in transfers) {
                    val status = when (tr.status) {
                        "ACTIVE" -> if (isPl) "Działa" else "Operating"
                        "SUSPENDED" -> if (isPl) "Wstrzymane" else "Suspended"
                        else -> if (isPl) "Status nieustalony" else "Status unknown"
                    }
                    val freq = if (tr.status == "ACTIVE") {
                        listOfNotNull(
                            tr.frequencyDayMin?.let { if (isPl) "W dzień co $it min" else "Daytime every $it min" },
                            tr.frequencyNightMin?.let { if (isPl) "W nocy co $it min" else "Nighttime every $it min" },
                            tr.nightWindowLocal,
                            tr.boardingPoint,
                            tr.freeOfCharge?.let { if (it) (if (isPl) "Bezpłatne" else "Free") else (if (isPl) "Płatne" else "Paid") },
                            tr.requiresRecheckSecurity?.let { if (it) (if (isPl) "Ponowna kontrola bezpieczeństwa" else "Security recheck required") else (if (isPl) "Bez ponownej kontroli bezpieczeństwa" else "No security recheck") },
                        ).joinToString(" · ").ifBlank { status }
                    } else status
                    val note = tr.notesEn?.takeIf { it.isNotBlank() }?.let {
                        " <span class=\"muted small\">${layout.escapeHtml(if (isPl) "Uwaga źródłowa (po angielsku): $it" else "Source note (English): $it")}</span>"
                    }.orEmpty()
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(tr.fromTerminal.uppercase())} → ${layout.escapeHtml(tr.toTerminal.uppercase())}</strong> · ${layout.escapeHtml(tr.mode)}$note <span class="muted small">${sourceLinks(tr.evidenceIds)}</span></span><span class="small tnum">${layout.escapeHtml(freq)}</span></div>""")
                }
                append("</div></details>")
            }
            if (services.isNotEmpty()) {
                append("""<details><summary><strong>${if (isPl) "Usługi i udogodnienia" else "Services & amenities"} (${services.size})</strong></summary><div class="list-rows">""")
                for (s in services) {
                    val p = verifiedPlace(s.id, "placeId", s.placeId)
                    val placeFields = p?.let { briefing.verifiedClaimFields(it.id) }.orEmpty()
                    val locText = listOfNotNull(
                        verifiedTerminal(p)?.uppercase(),
                        p?.securitySide?.takeIf { "securitySide" in placeFields && it != "UNKNOWN" },
                        p?.gateOrLandmark?.takeIf { "gateOrLandmark" in placeFields },
                    ).joinToString(" · ")
                    val ids = briefing.verifiedClaimSources(s.id, setOf("category", "placeId")) +
                        p?.let { briefing.verifiedClaimSources(it.id, setOf("terminal", "securitySide", "gateOrLandmark")) }.orEmpty()
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(s.category.replace('_', ' '))}</strong> <span class="muted small">${sourceLinks(ids)}</span></span><span class="small muted">${layout.escapeHtml(locText)}</span></div>""")
                }
                append("</div></details>")
            }
            if (journeys.isNotEmpty()) {
                append("""<details><summary><strong>${if (isPl) "Dojazd do miasta" else "City transit"} (${journeys.size})</strong></summary><div class="list-rows">""")
                for (j in journeys) {
                    val modes = j.modes.joinToString(" + ")
                    val freq = j.frequency?.takeIf { "frequency" in briefing.verifiedClaimFields(j.id) }.orEmpty()
                    val origin = verifiedPlace(j.id, "origin", j.origin)
                    val ids = briefing.verifiedClaimSources(j.id, setOf("destination", "modes", "frequency", "origin")) +
                        origin?.let { briefing.verifiedClaimSources(it.id, setOf("terminal")) }.orEmpty()
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(j.destination)}</strong> <span class="muted small">(${layout.escapeHtml(modes)}) ${sourceLinks(ids)}</span></span><span class="small muted">${layout.escapeHtml(freq)}</span></div>""")
                }
                append("</div></details>")
            }
        }

        return """
        <section id="briefing" class="story-section card-surface">
          <div class="card-top"><h2>${layout.escapeHtml(heading)} ($totalItems)</h2><a class="chip-link" href="/app/">${layout.escapeHtml(flightCta)} →</a></div>
          <div class="chip-grid">$navLinks</div>
          $sections
        </section>
        """.trimIndent()
    }

    @GetMapping("/airlines", produces = [MediaType.TEXT_HTML_VALUE])
    fun airlinesEn(): ResponseEntity<String> = renderAirlines(PublicLocale.EN)

    @GetMapping("/pl/airlines", produces = [MediaType.TEXT_HTML_VALUE])
    fun airlinesPl(): ResponseEntity<String> = renderAirlines(PublicLocale.PL)

    private fun renderAirlines(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val rows = catalogue.airlines.joinToString("") { a ->
            """<a class="list-row" href="$pfx/airlines/${a.slug}"><span><strong>${layout.escapeHtml(a.name)}</strong> <span class="muted small tnum">${layout.escapeHtml(a.iata.ifBlank { a.icao })}</span></span><span class="small muted tnum">${layout.escapeHtml(a.countryCode)} · ${layout.escapeHtml(a.activeFrom)}–${layout.escapeHtml(a.activeTo.ifBlank { i18n.get(loc, "aviation.present") })}</span></a>"""
        }
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.aviation") to "$pfx/airports", i18n.get(loc, "aviation.airlines.h1") to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "aviation.airlines.h1"))}</h1>
          <p class="muted tnum">${layout.escapeHtml(i18n.get(loc, "aviation.airlines_subtitle", catalogue.airlines.size))}</p>
        </section>
        <section class="story-section"><div class="list-rows">$rows</div></section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/airlines", i18n.get(loc, "aviation.airlines.title"), i18n.get(loc, "aviation.airlines_meta", catalogue.airlines.size)), body))
    }

    @GetMapping("/airlines/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun airlineEn(@PathVariable slug: String): ResponseEntity<String> = renderAirline(PublicLocale.EN, slug)

    @GetMapping("/pl/airlines/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun airlinePl(@PathVariable slug: String): ResponseEntity<String> = renderAirline(PublicLocale.PL, slug)

    private fun renderAirline(loc: PublicLocale, slug: String): ResponseEntity<String> {
        val a = catalogue.airlinesBySlug[slug] ?: return notFound(loc)
        val pfx = loc.pathPrefix
        val canonicalUrl = canonicalizer.canonicalUrl(canonicalizer.localizedPath(loc, "/airlines/${a.slug}"))
        val jsonLd = JsonLdBuilder.graph(JsonLdBuilder.airline(canonicalUrl, a.name, a.iata, a.icao))
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "aviation.airlines.h1") to "$pfx/airlines", a.name to null))}
          <h1>${layout.escapeHtml(a.name)}</h1>
          <div class="facts-grid">
            <div class="fact-item"><span class="muted small">${i18n.get(loc, "aviation.iata")}</span><strong class="tnum">${layout.escapeHtml(a.iata.ifBlank { "—" })}</strong></div>
            <div class="fact-item"><span class="muted small">${i18n.get(loc, "aviation.icao")}</span><strong class="tnum">${layout.escapeHtml(a.icao)}</strong></div>
            <div class="fact-item"><span class="muted small">${i18n.get(loc, "aviation.country")}</span><strong>${layout.escapeHtml(a.countryCode)}</strong></div>
            <div class="fact-item"><span class="muted small">${i18n.get(loc, "aviation.active_years")}</span><strong class="tnum">${layout.escapeHtml(a.activeFrom)}–${layout.escapeHtml(a.activeTo.ifBlank { i18n.get(loc, "aviation.present") })}</strong></div>
          </div>
          <p class="micro muted">${layout.escapeHtml(i18n.get(loc, "aviation.airlines_note", a.source))}</p>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/airlines/${a.slug}", "${a.name} (${a.iata.ifBlank { a.icao }}) | Tripventory", i18n.get(loc, "aviation.airline_meta", a.name), jsonLd = jsonLd), body))
    }

    @GetMapping("/aircraft", produces = [MediaType.TEXT_HTML_VALUE])
    fun aircraftListEn(): ResponseEntity<String> = renderAircraftList(PublicLocale.EN)

    @GetMapping("/pl/aircraft", produces = [MediaType.TEXT_HTML_VALUE])
    fun aircraftListPl(): ResponseEntity<String> = renderAircraftList(PublicLocale.PL)

    private fun renderAircraftList(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val rows = catalogue.aircraft.joinToString("") { a ->
            """<a class="list-row" href="$pfx/aircraft/${a.slug}"><span><strong>${layout.escapeHtml(a.manufacturer)} ${layout.escapeHtml(a.model)}</strong> <span class="muted small tnum">${layout.escapeHtml(a.icao)}</span></span><span class="small muted tnum">${a.approxProduced?.let { layout.escapeHtml(i18n.get(loc, "aviation.built_count", "%,d".format(it))) }.orEmpty()} · ${layout.escapeHtml(a.status.replace('_', ' '))}</span></a>"""
        }
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.aviation") to "$pfx/airports", i18n.get(loc, "aviation.aircraft.h1") to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "aviation.aircraft.h1"))}</h1>
          <p class="muted tnum">${layout.escapeHtml(i18n.get(loc, "aviation.aircraft_subtitle", catalogue.aircraft.size))}</p>
        </section>
        <section class="story-section"><div class="list-rows">$rows</div></section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/aircraft", i18n.get(loc, "aviation.aircraft.title"), i18n.get(loc, "aviation.aircraft_meta", catalogue.aircraft.size)), body))
    }

    @GetMapping("/aircraft/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun aircraftEn(@PathVariable slug: String): ResponseEntity<String> = renderAircraft(PublicLocale.EN, slug)

    @GetMapping("/pl/aircraft/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun aircraftPl(@PathVariable slug: String): ResponseEntity<String> = renderAircraft(PublicLocale.PL, slug)

    private fun renderAircraft(loc: PublicLocale, slug: String): ResponseEntity<String> {
        val a = catalogue.aircraftBySlug[slug] ?: return notFound(loc)
        val pfx = loc.pathPrefix
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "aviation.aircraft.h1") to "$pfx/aircraft", "${a.manufacturer} ${a.model}" to null))}
          <p class="kicker tnum">${layout.escapeHtml(a.icao)}</p>
          <h1>${layout.escapeHtml(a.manufacturer)} ${layout.escapeHtml(a.model)}</h1>
          <div class="facts-grid">
            <div class="fact-item"><span class="muted small">${i18n.get(loc, "aviation.manufacturer")}</span><strong>${layout.escapeHtml(a.manufacturer)}</strong></div>
            <div class="fact-item"><span class="muted small">${i18n.get(loc, "aviation.family")}</span><strong>${layout.escapeHtml(a.family)}</strong></div>
            <div class="fact-item"><span class="muted small">${i18n.get(loc, "aviation.produced")}</span><strong class="tnum">${a.approxProduced?.let { "~%,d".format(it) } ?: i18n.get(loc, "aviation.unknown")}</strong></div>
            <div class="fact-item"><span class="muted small">${i18n.get(loc, "aviation.status")}</span><strong>${layout.escapeHtml(a.status.replace('_', ' '))}</strong></div>
          </div>
          <p class="micro muted">${layout.escapeHtml(i18n.get(loc, "aviation.aircraft_note", a.source))}</p>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/aircraft/${a.slug}", "${a.manufacturer} ${a.model} (${a.icao}) | Tripventory", i18n.get(loc, "aviation.aircraft_item_meta", a.manufacturer, a.model)), body))
    }

    private fun okHtml(html: String): ResponseEntity<String> =
        ResponseEntity.ok().cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic()).body(html)

    private fun notFound(loc: PublicLocale): ResponseEntity<String> =
        ResponseEntity.status(HttpStatus.NOT_FOUND).body(
            layout.render(
                PublicPageMeta(loc, "/404", i18n.get(loc, "error.not_found.title"), i18n.get(loc, "error.not_found.body"), robots = "noindex, follow", hasAlternateLocale = false),
                """<section class="page-head"><h1>${layout.escapeHtml(i18n.get(loc, "error.not_found.h1"))}</h1><p class="muted">${layout.escapeHtml(i18n.get(loc, "error.not_found.body"))}</p><a class="btn-primary" href="${loc.pathPrefix}/airports">${layout.escapeHtml(i18n.get(loc, "nav.aviation"))}</a></section>""",
            )
        )
}
