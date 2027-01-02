package io.tripventory.publicweb.web

import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.publicweb.config.PublicWebProperties
import io.tripventory.publicweb.seo.JsonLdBuilder
import io.tripventory.publicweb.seo.PublicUrlCanonicalizer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.springframework.stereotype.Component

data class PublicPageMeta(
    val locale: PublicLocale,
    val logicalPath: String,
    val title: String,
    val description: String,
    val robots: String = "index, follow",
    val hasAlternateLocale: Boolean = true,
    val ogImagePath: String = "/public-assets/og/brand-fallback.png",
    val ogImageAlt: String = "Tripventory — Collect the world",
    val jsonLd: String = "",
    val includeLegacyHashBootstrap: Boolean = false,
    val bodyClass: String = "",
    val canonicalOverrideQuery: String? = null,
    val includeMapScript: Boolean = false,
    val includeToolsScript: Boolean = false,
    val includeQrScript: Boolean = false,
    val referrerPolicy: String = "strict-origin-when-cross-origin",
)

@Component
class PublicHtmlLayout(
    private val i18n: PublicWebI18n,
    private val properties: PublicWebProperties,
    private val canonicalizer: PublicUrlCanonicalizer,
) {
    fun escapeHtml(text: String): String =
        text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    fun render(meta: PublicPageMeta, contentHtml: String): String {
        val loc = meta.locale
        val pfx = loc.pathPrefix
        val base = properties.normalizedBaseUrl
        val selfPath = canonicalizer.localizedPath(loc, meta.logicalPath)
        val query = meta.canonicalOverrideQuery?.takeIf { it.isNotBlank() }
        val canonical = canonicalizer.canonicalUrl(selfPath, query)
        val effectiveRobots = if (!properties.indexable) "noindex, nofollow" else meta.robots
        val otherLocale = if (loc == PublicLocale.EN) PublicLocale.PL else PublicLocale.EN
        val otherBaseHref = canonicalizer.localizedPath(otherLocale, meta.logicalPath)
        val otherHref = if (meta.hasAlternateLocale && query != null) "$otherBaseHref?$query" else otherBaseHref
        val enAbs = canonicalizer.canonicalUrl(canonicalizer.localizedPath(PublicLocale.EN, meta.logicalPath), query)
        val plAbs = canonicalizer.canonicalUrl(canonicalizer.localizedPath(PublicLocale.PL, meta.logicalPath), query)
        val ogImgAbs = if (meta.ogImagePath.startsWith("http")) meta.ogImagePath else "$base${meta.ogImagePath}"

        val hreflangTags = if (meta.hasAlternateLocale && meta.robots.startsWith("index")) {
            """
            <link rel="alternate" hreflang="en" href="${escapeHtml(enAbs)}">
            <link rel="alternate" hreflang="pl" href="${escapeHtml(plAbs)}">
            <link rel="alternate" hreflang="x-default" href="${escapeHtml(enAbs)}">
            """.trimIndent()
        } else {
            ""
        }

        val jsI18nJson = JsonLdBuilder.escapeForScript(
            buildJsonObject {
                put("_locale", loc.code)
                put("_prefix", loc.pathPrefix)
                i18n.jsBundle(loc).forEach { (k, v) -> put(k, v) }
            }.toString()
        )

        // Preserve legacy /#/s/{token}, /#/live/{token} and /#/overview links before analytics/redirects.
        // Never copies snapshot tokens into query strings.
        val legacyHashScript = if (meta.includeLegacyHashBootstrap) {
            """
            <script>
            (function(){
              var h = location.hash || "";
              if (h.indexOf("#/s/") === 0) {
                var tok = h.slice(4);
                if (tok && tok.indexOf("?") === -1) location.replace("/s/" + encodeURIComponent(decodeURIComponent(tok)));
              } else if (h.indexOf("#/live/") === 0 || h.indexOf("#/overview") === 0 || h.indexOf("#/flights") === 0 || h.indexOf("#/trips") === 0 || h.indexOf("#/explore") === 0 || h.indexOf("#/country/") === 0 || h.indexOf("#/achievements") === 0 || h.indexOf("#/settings") === 0 || h.indexOf("#/timeline") === 0) {
                location.replace("/app/" + h);
              }
            })();
            </script>
            """.trimIndent()
        } else {
            ""
        }

        val extraScripts = buildString {
            append("""<script src="/public-assets/public-core.js" defer></script>""")
            if (meta.includeQrScript) append("""<script src="/public-assets/public-qr.js" defer></script>""")
            if (meta.includeMapScript) append("""<script src="/public-assets/public-map.js" defer></script>""")
            if (meta.includeToolsScript) append("""<script src="/public-assets/public-tools.js" defer></script>""")
        }

        return """<!doctype html>
<html lang="${loc.code}" data-theme="dark">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>${escapeHtml(meta.title)}</title>
  <meta name="description" content="${escapeHtml(meta.description)}">
  <meta name="robots" content="${escapeHtml(effectiveRobots)}">
  <meta name="referrer" content="${escapeHtml(meta.referrerPolicy)}">
  <meta name="theme-color" content="#08111F">
  <link rel="canonical" href="${escapeHtml(canonical)}">
  $hreflangTags
  <meta property="og:type" content="website">
  <meta property="og:site_name" content="Tripventory">
  <meta property="og:locale" content="${loc.ogLocale}">
  <meta property="og:title" content="${escapeHtml(meta.title)}">
  <meta property="og:description" content="${escapeHtml(meta.description)}">
  <meta property="og:url" content="${escapeHtml(canonical)}">
  <meta property="og:image" content="${escapeHtml(ogImgAbs)}">
  <meta property="og:image:width" content="1200">
  <meta property="og:image:height" content="630">
  <meta property="og:image:alt" content="${escapeHtml(meta.ogImageAlt)}">
  <meta name="twitter:card" content="summary_large_image">
  <meta name="twitter:title" content="${escapeHtml(meta.title)}">
  <meta name="twitter:description" content="${escapeHtml(meta.description)}">
  <meta name="twitter:image" content="${escapeHtml(ogImgAbs)}">
  <link rel="icon" type="image/svg+xml" href="data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 32 32'%3E%3Crect width='32' height='32' rx='8' fill='%2308111F'/%3E%3Ccircle cx='16' cy='16' r='10' fill='none' stroke='%23D9B978' stroke-width='2'/%3E%3Cpath d='M10 17l5-7 7 12-5-2z' fill='%23D9B978'/%3E%3C/svg%3E">
  <link rel="stylesheet" href="/public-assets/public-web.css">
  $legacyHashScript
  ${meta.jsonLd}
</head>
<body class="${escapeHtml(meta.bodyClass)}" data-locale="${loc.code}">
  <a class="skip-link" href="#main-content">${escapeHtml(i18n.get(loc, "site.skip"))}</a>
  <header class="site-header" role="banner">
    <div class="header-inner">
      <a class="brand" href="${if (pfx.isEmpty()) "/" else "$pfx/"}" aria-label="Tripventory">
        <svg class="brand-mark" viewBox="0 0 32 32" width="28" height="28" aria-hidden="true">
          <rect width="32" height="32" rx="8" fill="#10283D" stroke="#D9B978" stroke-opacity="0.45"/>
          <circle cx="16" cy="16" r="9.5" fill="none" stroke="#D9B978" stroke-width="1.5"/>
          <path d="M10.5 17.5L16 9.5L22.5 21L16.5 18.2Z" fill="#D9B978"/>
        </svg>
        <span>Tripventory</span>
      </a>
      <nav class="primary-nav" aria-label="${escapeHtml(i18n.get(loc, "nav.primary_aria"))}">
        <a href="$pfx/explore">${escapeHtml(i18n.get(loc, "nav.explore"))}</a>
        <a href="$pfx/countries">${escapeHtml(i18n.get(loc, "nav.countries"))}</a>
        <a href="$pfx/collections">${escapeHtml(i18n.get(loc, "nav.collections"))}</a>
        <a href="$pfx/airports">${escapeHtml(i18n.get(loc, "nav.aviation"))}</a>
        <a href="$pfx/tools">${escapeHtml(i18n.get(loc, "nav.tools"))}</a>
        <a href="$pfx/features">${escapeHtml(i18n.get(loc, "nav.features"))}</a>
      </nav>
      <form class="header-search" action="$pfx/search" method="get" role="search">
        <label class="sr-only" for="global-search-input">${escapeHtml(i18n.get(loc, "nav.search.label"))}</label>
        <input id="global-search-input" name="q" type="search" placeholder="${escapeHtml(i18n.get(loc, "nav.search.placeholder"))}" autocomplete="off" aria-autocomplete="list" aria-controls="global-search-suggest">
        <button type="submit" class="search-submit" aria-label="${escapeHtml(i18n.get(loc, "nav.search.submit"))}">⌕</button>
        <div id="global-search-suggest" class="search-suggest" role="listbox" hidden></div>
      </form>
      <div class="header-actions">
        <button type="button" id="theme-toggle" class="btn-icon" aria-label="${escapeHtml(i18n.get(loc, "nav.theme_toggle"))}" title="${escapeHtml(i18n.get(loc, "nav.theme_title"))}">◐</button>
        <a class="btn-ghost" href="/app/" data-auth-link>${escapeHtml(i18n.get(loc, "nav.signin"))}</a>
        <a class="btn-primary" href="$pfx/visited-countries">${escapeHtml(i18n.get(loc, "nav.cta"))}</a>
      </div>
      <details class="mobile-menu">
        <summary aria-label="${escapeHtml(i18n.get(loc, "nav.menu"))}">☰</summary>
        <div class="mobile-menu-panel">
          <a href="$pfx/visited-countries" class="btn-primary full">${escapeHtml(i18n.get(loc, "nav.cta"))}</a>
          <a href="$pfx/explore">${escapeHtml(i18n.get(loc, "nav.explore"))}</a>
          <a href="$pfx/places">${escapeHtml(i18n.get(loc, "places.h1"))}</a>
          <a href="$pfx/countries">${escapeHtml(i18n.get(loc, "nav.countries"))}</a>
          <a href="$pfx/collections">${escapeHtml(i18n.get(loc, "nav.collections"))}</a>
          <a href="$pfx/airports">${escapeHtml(i18n.get(loc, "nav.aviation"))}</a>
          <a href="$pfx/tools">${escapeHtml(i18n.get(loc, "nav.tools"))}</a>
          <a href="$pfx/features">${escapeHtml(i18n.get(loc, "nav.features"))}</a>
          <a href="$otherHref">${escapeHtml(i18n.get(loc, "site.lang.switch"))}</a>
          <a href="/app/">${escapeHtml(i18n.get(loc, "nav.signin"))}</a>
        </div>
      </details>
    </div>
  </header>

  <main id="main-content" class="site-main" tabindex="-1">
    $contentHtml
  </main>

  <footer class="site-footer" role="contentinfo">
    <div class="footer-grid">
      <div class="footer-brand">
        <div class="brand">Tripventory</div>
        <p class="muted">${escapeHtml(i18n.get(loc, "site.tagline"))}</p>
        <p class="micro muted">${escapeHtml(i18n.get(loc, "footer.geo_credit"))}</p>
      </div>
      <div>
        <h4>${escapeHtml(i18n.get(loc, "nav.explore"))}</h4>
        <a href="$pfx/places">${escapeHtml(i18n.get(loc, "nav.explore"))}</a>
        <a href="$pfx/countries">${escapeHtml(i18n.get(loc, "nav.countries"))}</a>
        <a href="$pfx/collections">${escapeHtml(i18n.get(loc, "nav.collections"))}</a>
        <a href="$pfx/airports">${escapeHtml(i18n.get(loc, "nav.aviation"))}</a>
      </div>
      <div>
        <h4>${escapeHtml(i18n.get(loc, "footer.tools"))}</h4>
        <a href="$pfx/visited-countries">${escapeHtml(i18n.get(loc, "visited.h1"))}</a>
        <a href="$pfx/fingerprint">${escapeHtml(i18n.get(loc, "fingerprint.h1"))}</a>
        <a href="$pfx/compare">${escapeHtml(i18n.get(loc, "compare.h1"))}</a>
        <a href="$pfx/flight-distance">${escapeHtml(i18n.get(loc, "js.fd.title"))}</a>
      </div>
      <div>
        <h4>Tripventory</h4>
        <a href="$pfx/methodology">${escapeHtml(i18n.get(loc, "footer.methodology"))}</a>
        <a href="$pfx/about">${escapeHtml(i18n.get(loc, "footer.credits"))}</a>
        <a href="$pfx/help">${escapeHtml(i18n.get(loc, "footer.help"))}</a>
        <a href="$pfx/download">${escapeHtml(i18n.get(loc, "footer.download"))}</a>
        <a href="$pfx/changelog">${escapeHtml(i18n.get(loc, "footer.changelog"))}</a>
      </div>
      <div>
        <h4>${escapeHtml(i18n.get(loc, "site.lang.label"))}</h4>
        <a href="$otherHref" data-lang-switch>${escapeHtml(i18n.get(loc, "site.lang.switch"))}</a>
        <a href="$pfx/privacy">${escapeHtml(i18n.get(loc, "footer.privacy"))}</a>
        <a href="$pfx/terms">${escapeHtml(i18n.get(loc, "footer.terms"))}</a>
      </div>
    </div>
  </footer>
  <div id="tv-toast" class="toast" role="status" aria-live="polite" hidden></div>
  <script id="tv-i18n" type="application/json">$jsI18nJson</script>
  $extraScripts
</body>
</html>"""
    }

    fun breadcrumbsHtml(locale: PublicLocale, items: List<Pair<String, String?>>): String {
        val parts = items.mapIndexed { idx, (label, href) ->
            val esc = escapeHtml(label)
            if (href != null && idx < items.lastIndex) """<a href="$href">$esc</a>""" else """<span aria-current="page">$esc</span>"""
        }
        return """<nav class="breadcrumbs" aria-label="${escapeHtml(i18n.get(locale, "nav.breadcrumb_aria"))}">${parts.joinToString(" <span aria-hidden=\"true\">/</span> ")}</nav>"""
    }
}
