package io.tripventory.publicweb.web

import io.tripventory.briefing.AirportBriefingCatalogueSource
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
        val briefingHtml = renderPublicBriefingSection(loc, a.slug, a.iata, terminalParam)
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.aviation") to "$pfx/airports", a.iata to null))}
          <p class="kicker tnum">${layout.escapeHtml(a.iata)}${a.icao?.takeIf { it != a.iata }?.let { " / $it" }.orEmpty()}${if (a.vaultedTier != null) " · VAULTED" else ""}</p>
          <h1>${layout.escapeHtml(a.name)}</h1>
          <p class="small muted">${layout.escapeHtml(i18n.get(loc, "aviation.caveat"))}</p>
          $metaHtml
        </section>
        $lineageHtml
        <section class="detail-grid">
          <div>$scoreHtml</div>
          <div class="card-surface"><h2>${layout.escapeHtml(i18n.get(loc, "aviation.terminal_heading"))}</h2>$locationHtml$factsHtml</div>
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

    private fun renderPublicBriefingSection(loc: PublicLocale, slug: String, iata: String, terminalParam: String): String {
        val briefing = briefingSource?.briefingFor(iata) ?: return ""
        val pfx = loc.pathPrefix
        val isPl = loc == PublicLocale.PL
        val activeTerm = terminalParam.trim().lowercase().takeIf { it.isNotEmpty() } ?: "all"
        val terminals = briefing.terminals.filter { it.active && it.id != "unspecified" }
        val allLabel = if (isPl) "Wszystkie terminale" else "All terminals"
        val heading = if (isPl) "Przewodnik po lotnisku" else "Airport Briefing"
        val flightCta = if (isPl) "Pokaż dla mojego lotu" else "Show for my flight"
        val resetLabel = if (isPl) "Resetuj filtr" else "Reset filter"

        fun matchesTerm(term: String?): Boolean =
            activeTerm == "all" || term.isNullOrBlank() || term.equals(activeTerm, ignoreCase = true) || term.equals("all", ignoreCase = true)

        val security = briefing.securityRules.filter { matchesTerm(it.terminal) }
        val lounges = briefing.loungeProfiles.filter { matchesTerm(it.terminal) }
        val wifi = briefing.wifiNetworks.filter { matchesTerm(it.terminal) }
        val transfers = briefing.terminalTransfers.filter { activeTerm == "all" || it.fromTerminal.equals(activeTerm, true) || it.toTerminal.equals(activeTerm, true) }
        val placesById = briefing.places.associateBy { it.id }
        val services = briefing.services.filter { svc ->
            val p = svc.placeId?.let { placesById[it] }
            matchesTerm(p?.terminal)
        }
        val totalItems = security.size + lounges.size + wifi.size + transfers.size + services.size + briefing.journeys.size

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
            if (security.isNotEmpty()) {
                append("""<details open><summary><strong>${if (isPl) "Kontrola i płyny" else "Security & liquids"} (${security.size})</strong></summary><div class="list-rows">""")
                for (r in security) {
                    val lim = r.containerLimitMl?.let { if (it >= 1000 && it % 1000 == 0) "${it / 1000} L" else "$it ml" } ?: (if (isPl) "Nie ustalono" else "Unknown")
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(r.terminal.uppercase())}</strong> · ${layout.escapeHtml(r.queue)}</span><span class="tnum">${layout.escapeHtml(lim)}</span></div>""")
                }
                append("</div></details>")
            }
            if (lounges.isNotEmpty()) {
                append("""<details open><summary><strong>${if (isPl) "Saloniki" else "Lounges"} (${lounges.size})</strong></summary><div class="list-rows">""")
                for (l in lounges) {
                    val zone = "${l.terminal.uppercase()} · ${l.zone} · ${l.borderZone}"
                    val hrs = l.hoursLocal ?: (if (isPl) "Godziny nieustalone" else "Hours unknown")
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(l.name)}</strong> <span class="muted small">(${layout.escapeHtml(zone)})</span></span><span class="small tnum">${layout.escapeHtml(hrs)}</span></div>""")
                }
                append("</div></details>")
            }
            if (wifi.isNotEmpty()) {
                append("""<details open><summary><strong>Wi-Fi (${wifi.size})</strong></summary><div class="list-rows">""")
                for (w in wifi) {
                    val ssidLabel = w.ssid ?: (w.networkLabel ?: w.networkId)
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(ssidLabel)}</strong></span><span class="small muted">${if (w.isFree == true) (if (isPl) "Bezpłatne" else "Free") else (if (isPl) "Sprawdź warunki" else "Check terms")}</span></div>""")
                }
                append("</div></details>")
            }
            if (transfers.isNotEmpty()) {
                append("""<details><summary><strong>${if (isPl) "Przejścia między terminalami" else "Terminal transfers"} (${transfers.size})</strong></summary><div class="list-rows">""")
                for (tr in transfers) {
                    val freq = tr.frequencyDayMin?.let { "${it} min" } ?: tr.status
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(tr.fromTerminal.uppercase())} → ${layout.escapeHtml(tr.toTerminal.uppercase())}</strong> · ${layout.escapeHtml(tr.mode)}</span><span class="small tnum">${layout.escapeHtml(freq)}</span></div>""")
                }
                append("</div></details>")
            }
            if (services.isNotEmpty()) {
                append("""<details><summary><strong>${if (isPl) "Usługi i udogodnienia" else "Services & amenities"} (${services.size})</strong></summary><div class="list-rows">""")
                for (s in services) {
                    val p = s.placeId?.let { placesById[it] }
                    val locText = listOfNotNull(p?.terminal?.uppercase(), p?.securitySide, p?.gateOrLandmark).joinToString(" · ")
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(s.category.replace('_', ' '))}</strong></span><span class="small muted">${layout.escapeHtml(locText)}</span></div>""")
                }
                append("</div></details>")
            }
            if (briefing.journeys.isNotEmpty()) {
                append("""<details><summary><strong>${if (isPl) "Dojazd do miasta" else "City transit"} (${briefing.journeys.size})</strong></summary><div class="list-rows">""")
                for (j in briefing.journeys) {
                    val modes = j.modes.joinToString(" + ")
                    append("""<div class="list-row"><span><strong>${layout.escapeHtml(j.destination)}</strong> <span class="muted small">(${layout.escapeHtml(modes)})</span></span><span class="small muted">${layout.escapeHtml(j.frequency.orEmpty())}</span></div>""")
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
