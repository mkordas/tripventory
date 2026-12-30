package io.tripventory.publicweb.seo

import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.config.PublicWebProperties
import org.springframework.stereotype.Component

data class PublicationExclusion(
    val urlPath: String,
    val locale: String,
    val reason: String,
)

data class PublicationEntry(
    val locale: PublicLocale,
    val family: String,
    val logicalPath: String,
    val fullPath: String,
    val lastMod: String?,
)

data class PublicationReport(
    val snapshotVersion: String,
    val eligible: List<PublicationEntry>,
    val exclusions: List<PublicationExclusion>,
) {
    val eligiblePaths: Set<String> = eligible.mapTo(HashSet()) { it.fullPath }
    fun countByFamily(): Map<String, Int> = eligible.groupingBy { "${it.locale.code}-${it.family}" }.eachCount()
    fun exclusionReasons(): Map<String, Int> = exclusions.groupingBy { it.reason }.eachCount()
}

/**
 * Per-template & per-locale publication validator.
 * Checks canonical identity, coordinates/facts, translation completeness (rejects English
 * body copy under `/pl/`), duplicate URLs, duplicate place titles, and draft/withdrawn flags.
 * Controllers, hreflang tags, and sitemaps all consume this single source of truth.
 */
@Component
class PublicationValidator(
    private val catalogue: PublicCatalogueFacade,
    private val canonicalizer: PublicUrlCanonicalizer,
    private val properties: PublicWebProperties,
) {
    val currentSnapshot: PublicationReport by lazy { buildSnapshot() }

    fun buildSnapshot(): PublicationReport {
        val eligible = mutableListOf<PublicationEntry>()
        val exclusions = mutableListOf<PublicationExclusion>()
        val flags = properties.routeFamilyFlags
        val seenPaths = HashSet<String>()
        val seenPlaceTitles = HashSet<String>()

        fun add(
            locale: PublicLocale,
            family: String,
            logicalPath: String,
            lastMod: String?,
            valid: Boolean,
            reason: String? = null,
            dedupeTitleKey: String? = null,
        ) {
            val fullPath = canonicalizer.localizedPath(locale, logicalPath)
            if (!valid) {
                exclusions += PublicationExclusion(fullPath, locale.code, reason ?: "quality_gate_failed")
                return
            }
            if (!seenPaths.add(fullPath)) {
                exclusions += PublicationExclusion(fullPath, locale.code, "duplicate_url")
                return
            }
            if (dedupeTitleKey != null && !seenPlaceTitles.add("${locale.code}:${dedupeTitleKey.lowercase()}")) {
                exclusions += PublicationExclusion(fullPath, locale.code, "duplicate_intent_title")
                return
            }
            eligible += PublicationEntry(locale, family, logicalPath, fullPath, lastMod?.takeIf { it.isNotBlank() })
        }

        val ver = catalogue.snapshotVersion
        for (locale in PublicLocale.entries) {
            if (flags.home) {
                add(locale, "core", "/", ver, true)
            }
            if (flags.geo) {
                add(locale, "core", "/explore", ver, true)
                add(locale, "core", "/places", ver, true)
                add(locale, "core", "/countries", ver, true)
                catalogue.continents.forEach { c ->
                    add(locale, "geo", "/continents/${c.slug}", ver, true)
                }
                catalogue.countries.forEach { c ->
                    val ok = c.name(locale).isNotBlank() && c.slug.isNotBlank()
                    add(locale, "geo", "/countries/${c.slug}", c.lastReviewed, ok, "missing_localized_name")
                }
                catalogue.places.forEach { p ->
                    val localizedOk = p.isFullyLocalized(locale)
                    val hasFacts = p.latitude in -90.0..90.0 && p.longitude in -180.0..180.0
                    val hasDistinctContent = !p.description(locale).isNullOrBlank() || p.score != null
                    add(
                        locale,
                        "places",
                        "/places/${p.slug}",
                        p.lastReviewed,
                        localizedOk && hasFacts && hasDistinctContent,
                        when {
                            !localizedOk -> "missing_translation_body"
                            !hasFacts -> "missing_coordinates"
                            !hasDistinctContent -> "insufficient_distinct_content"
                            else -> null
                        },
                        dedupeTitleKey = p.name(locale),
                    )
                }
            }
            if (flags.collections) {
                add(locale, "collections", "/collections", ver, true)
                catalogue.collections.forEach { col ->
                    add(locale, "collections", "/collections/${col.slug}", col.lastReviewed, col.memberCount > 0, "empty_collection")
                }
                add(locale, "collections", "/achievements", ver, true)
                catalogue.achievements.forEach { a ->
                    add(locale, "collections", "/achievements/${a.slug}", null, a.title(locale).isNotBlank(), "missing_title")
                }
            }
            if (flags.aviation) {
                listOf("/airports", "/airlines", "/aircraft").forEach { add(locale, "aviation", it, null, true) }
                catalogue.airports.forEach { a ->
                    val ok = a.iata.isNotBlank() && (a.nameIsVerified || a.score != null)
                    add(locale, "aviation", "/airports/${a.slug}", a.lastReviewed, ok, "insufficient_airport_data")
                }
                catalogue.airlines.forEach { a ->
                    add(locale, "aviation", "/airlines/${a.slug}", null, a.name.isNotBlank(), "missing_name")
                }
                catalogue.aircraft.forEach { a ->
                    add(locale, "aviation", "/aircraft/${a.slug}", null, a.model.isNotBlank(), "missing_model")
                }
            }
            if (flags.tools) {
                listOf(
                    "/visited-countries", "/fingerprint", "/travel-card", "/compare",
                    "/where-next", "/travel-personality", "/tools", "/flight-distance",
                    "/flight-map", "/travel-bingo", "/bucket-list", "/nearby",
                    "/quiz/flags", "/quiz/airports",
                ).forEach { add(locale, "tools", it, null, true) }
            }
            if (flags.product) {
                listOf(
                    "/features", "/features/atlas", "/features/flights", "/features/collections",
                    "/features/sharing", "/features/wrapped", "/methodology", "/about",
                    "/help", "/download", "/changelog",
                ).forEach { add(locale, "product", it, null, true) }
                add(locale, "product", "/privacy", null, false, "draft_legal_pending_tv1009")
                add(locale, "product", "/terms", null, false, "draft_legal_pending_tv1009")
            }
        }
        return PublicationReport(ver, eligible, exclusions)
    }

    fun isEligible(logicalPath: String, locale: PublicLocale): Boolean =
        canonicalizer.localizedPath(locale, logicalPath) in currentSnapshot.eligiblePaths

    fun hasIndexableEquivalent(logicalPath: String, locale: PublicLocale): Boolean =
        isEligible(logicalPath, locale)
}
