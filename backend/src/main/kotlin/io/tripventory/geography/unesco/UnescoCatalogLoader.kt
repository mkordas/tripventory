package io.tripventory.geography.unesco

import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.resources.Utf8Properties
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.util.UUID

data class UnescoComponent(val ref: String, val latitude: Double, val longitude: Double)

data class UnescoSite(
    val unescoRef: String,
    val wikidataId: String?,
    val latitude: Double?,
    val longitude: Double?,
    val countryCodes: List<String>,
    val components: List<UnescoComponent>,
    val localizedNames: Map<String, String>,
    val kind: UnescoKind
) {
    val englishName: String get() = localizedNames.getValue("en")
}

/** A reviewed link from a curated World Set sight (by slug) to the UNESCO property it is (TV-294). */
data class UnescoCuratedLink(val slug: String, val unescoRef: String)

/**
 * Parses the committed UNESCO whc001 snapshot (TV-232): `catalogue/sets/unesco-sites.tsv`, `unesco-components.tsv`
 * and `unesco-i18n/<lang>.properties` (keys `unesco.<id>.name`). Pure parsing: no database, no network.
 */
@Component
class UnescoCatalogLoader {
    companion object {
        const val SOURCE_CODE = "UNESCO_WHC"
        val LOCALES = listOf("en", "pl", "de", "es", "fr", "it", "pt")

        fun entityId(unescoRef: String): UUID = uuid("UNESCO_WHC:SITE:$unescoRef")
        fun uuid(seed: String): UUID = UUID.nameUUIDFromBytes(seed.toByteArray(StandardCharsets.UTF_8))

        private fun resource(path: String): String =
            checkNotNull(UnescoCatalogLoader::class.java.classLoader.getResourceAsStream(path)) { "missing resource $path" }
                .use { String(it.readBytes(), StandardCharsets.UTF_8) }

        private fun rows(path: String): List<List<String>> =
            resource(path).lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }

        /** Curated places that keep the record of their UNESCO property (`unesco-primary.tsv`): slug to UNESCO id. */
        val primaryRefsBySlug: Map<String, String> by lazy {
            val records = rows("catalogue/sets/unesco-primary.tsv")
            require(records.first() == listOf("slug", "unesco_ref", "source"))
            val links = records.drop(1).map { cols ->
                require(cols.size == 3 && cols[2] == "https://whc.unesco.org/en/list/${cols[1]}/")
                cols[0] to cols[1]
            }
            require(links.map { it.first }.distinct().size == links.size && links.map { it.second }.distinct().size == links.size) {
                "A slug or a UNESCO id appears twice in unesco-primary.tsv"
            }
            links.toMap()
        }
    }

    val sites: List<UnescoSite> by lazy { load() }
    val kindsByRef: Map<String, UnescoKind> by lazy { sites.associate { it.unescoRef to it.kind } }

    /** The reviewed slug-to-UNESCO-id mapping (`unesco-curated-map.tsv`); never derived from names or distances. */
    val curatedLinks: List<UnescoCuratedLink> by lazy { loadCuratedLinks(sites.mapTo(hashSetOf()) { it.unescoRef }) }

    /** Reviewed geographic associations; intentionally separate from identity links and progress. */
    val relatedRefsBySlug: Map<String, List<String>> by lazy {
        val records = rows("catalogue/sets/unesco-curated-related.tsv")
        require(records.first() == listOf("slug", "unesco_ref", "source"))
        val links = records.drop(1).map { cols ->
            require(cols.size == 3 && cols[2] == "https://whc.unesco.org/en/list/${cols[1]}/")
            require(cols[1] in kindsByRef)
            UnescoCuratedLink(cols[0], cols[1])
        }
        require(links.distinct().size == links.size)
        val identitySlugs = curatedLinks.mapTo(hashSetOf()) { it.slug }
        require(links.none { it.slug in identitySlugs || it.slug in primaryRefsBySlug })
        links.groupBy({ it.slug }, { it.unescoRef })
    }

    fun relatedRefs(slug: String?): List<String> = slug?.let { relatedRefsBySlug[it] }.orEmpty()

    fun relatedKind(slug: String?): UnescoKind? =
        relatedRefs(slug).map { kindsByRef.getValue(it) }.distinct().singleOrNull()

    private val relatedSitesByRef: Map<String, UnescoSite> by lazy {
        val refs = relatedRefsBySlug.values.flatten().toSet()
        sites.filter { it.unescoRef in refs }.associateBy { it.unescoRef }
    }

    private val relatedCountryNames: Map<String, Map<String, String>> by lazy {
        val countries = relatedSitesByRef.values.flatMap { it.countryCodes }.toSet()
        LOCALES.associateWith { lang ->
            Utf8Properties.parseStrict(resource("catalogue/territories-i18n/$lang.properties"))
                .filterKeys { it in countries }
        }
    }

    /** Localized labels for the explicit associations, retaining each property's own country. */
    fun relatedLabels(slug: String?, language: String): Map<String, String> {
        val refs = relatedRefs(slug)
        if (refs.isEmpty()) return emptyMap()
        val lang = language.takeIf { it in LOCALES } ?: "en"
        val countries = relatedCountryNames.getValue(lang)
        return refs.associateWith { ref ->
            val site = relatedSitesByRef.getValue(ref)
            val name = site.localizedNames.getValue(lang)
            val countryLabel = site.countryCodes.joinToString(", ") { countries[it] ?: it }
            "$name · $countryLabel"
        }
    }

    fun loadCuratedLinks(knownRefs: Set<String>): List<UnescoCuratedLink> {
        val rows = rows("catalogue/sets/unesco-curated-map.tsv")
        require(rows.first().take(2) == listOf("slug", "unesco_ref")) { "Unexpected unesco-curated-map.tsv header" }
        val links = rows.drop(1).map { UnescoCuratedLink(it[0].trim(), it[1].trim()) }
        links.groupBy { it.slug }.filterValues { it.size > 1 }.keys.forEach { error("Duplicate curated slug $it in unesco-curated-map.tsv") }
        links.groupBy { it.unescoRef }.filterValues { it.size > 1 }.keys.forEach { error("UNESCO id $it is mapped to more than one curated slug") }
        links.forEach { require(it.unescoRef in knownRefs) { "Unknown UNESCO id ${it.unescoRef} for '${it.slug}'" } }
        require(primaryRefsBySlug.values.all { it in knownRefs }) { "Unknown UNESCO id in unesco-primary.tsv" }
        require(links.none { it.slug in primaryRefsBySlug || it.unescoRef in primaryRefsBySlug.values }) { "A place cannot keep both ids" }
        return links
    }

    fun load(): List<UnescoSite> {
        val names = LOCALES.associateWith { Utf8Properties.parseStrict(resource("catalogue/sets/unesco-i18n/$it.properties")) }
        val siteRows = rows("catalogue/sets/unesco-sites.tsv")
        require(siteRows.first().take(7) == listOf(
            "unesco_ref", "wikidata_id", "latitude", "longitude", "country_codes", "city_geonames_id", "component_count"
        )) { "Unexpected unesco-sites.tsv header" }
        val compRows = rows("catalogue/sets/unesco-components.tsv")
        require(compRows.first() == listOf("unesco_ref", "component_ref", "latitude", "longitude")) { "Unexpected unesco-components.tsv header" }
        val components = parseComponents(siteRows.drop(1), compRows.drop(1))
        val kindRows = rows("catalogue/sets/unesco-kinds.tsv")
        require(kindRows.first() == listOf("unesco_ref", "unesco_kind")) { "Unexpected unesco-kinds.tsv header" }
        val kinds = mutableMapOf<String, UnescoKind>()
        kindRows.drop(1).forEach { cols ->
            require(cols.size == 2) { "Malformed UNESCO category row: $cols" }
            val kind = UnescoKind.entries.firstOrNull { it.name == cols[1] }
                ?: error("Invalid UNESCO category for ${cols[0]}: ${cols[1]}")
            require(kinds.put(cols[0], kind) == null) { "Duplicate UNESCO category for ${cols[0]}" }
        }
        require(kinds.keys == siteRows.drop(1).map { it[0] }.toSet()) { "UNESCO category coverage differs from the site manifest" }
        val seen = hashSetOf<String>()
        return siteRows.drop(1).map { cols ->
            val ref = cols[0]
            require(seen.add(ref)) { "duplicate UNESCO id $ref" }
            val lat = cols[2].toDoubleOrNull()
            val lon = cols[3].toDoubleOrNull()
            val localized = LOCALES.associateWith { lang ->
                requireNotNull(names.getValue(lang)["unesco.$ref.name"]?.takeIf(String::isNotBlank)) { "missing $lang name for UNESCO $ref" }
            }
            UnescoSite(
                unescoRef = ref,
                wikidataId = cols[1].takeIf(String::isNotBlank),
                latitude = lat,
                longitude = lon,
                countryCodes = cols[4].split('|').filter(String::isNotBlank).distinct(),
                components = components[ref].orEmpty(),
                localizedNames = localized,
                kind = kinds.getValue(ref)
            )
        }
    }

    /** The importer derives geometry UUIDs from component IDs alone; enforce global uniqueness before any writes. */
    internal fun parseComponents(
        siteRows: List<List<String>>,
        componentRows: List<List<String>>
    ): Map<String, List<UnescoComponent>> {
        val expected = mutableMapOf<String, Int>()
        siteRows.forEach { cols ->
            require(cols.size == 7) { "Malformed UNESCO site row: $cols" }
            val ref = cols[0]
            val count = cols[6].toIntOrNull()
            require(count != null && count >= 0) { "Invalid component count for UNESCO $ref" }
            require(expected.put(ref, count) == null) { "Duplicate UNESCO site $ref" }
        }
        val seen = hashSetOf<String>()
        val components = componentRows.groupBy({ cols ->
            require(cols.size == 4) { "Malformed UNESCO component row: $cols" }
            val ref = cols[0]
            require(ref in expected) { "Unknown UNESCO component parent $ref" }
            ref
        }) { cols ->
            val component = cols[1]
            require(component.startsWith("${cols[0]}-") && component.substringAfter('-').let { it.isNotEmpty() && it.all(Char::isDigit) }) {
                "Invalid UNESCO component identity $component for ${cols[0]}"
            }
            require(seen.add(component)) { "Duplicate UNESCO component $component" }
            val lat = requireNotNull(cols[2].toDoubleOrNull()) { "bad latitude for component $component" }
            val lon = requireNotNull(cols[3].toDoubleOrNull()) { "bad longitude for component $component" }
            require(lat in -90.0..90.0 && lon in -180.0..180.0) { "component $component out of range" }
            UnescoComponent(component, lat, lon)
        }
        expected.forEach { (ref, count) ->
            require(components[ref].orEmpty().size == count) { "UNESCO $ref component count mismatch: expected $count" }
        }
        return components
    }
}
