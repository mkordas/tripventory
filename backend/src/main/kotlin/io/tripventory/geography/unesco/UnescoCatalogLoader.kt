package io.tripventory.geography.unesco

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
    val localizedNames: Map<String, String>
) {
    val englishName: String get() = localizedNames.getValue("en")
}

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
    }

    val sites: List<UnescoSite> by lazy { load() }

    private fun resource(path: String): String =
        checkNotNull(javaClass.classLoader.getResourceAsStream(path)) { "missing resource $path" }
            .use { String(it.readBytes(), StandardCharsets.UTF_8) }

    private fun rows(path: String): List<List<String>> =
        resource(path).lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }

    fun load(): List<UnescoSite> {
        val names = LOCALES.associateWith { Utf8Properties.parseStrict(resource("catalogue/sets/unesco-i18n/$it.properties")) }
        val siteRows = rows("catalogue/sets/unesco-sites.tsv")
        require(siteRows.first().take(7) == listOf(
            "unesco_ref", "wikidata_id", "latitude", "longitude", "country_codes", "city_geonames_id", "component_count"
        )) { "Unexpected unesco-sites.tsv header" }
        val compRows = rows("catalogue/sets/unesco-components.tsv")
        require(compRows.first() == listOf("unesco_ref", "component_ref", "latitude", "longitude")) { "Unexpected unesco-components.tsv header" }
        val components = compRows.drop(1).groupBy({ it[0] }) { cols ->
            val lat = requireNotNull(cols[2].toDoubleOrNull()) { "bad latitude for component ${cols[1]}" }
            val lon = requireNotNull(cols[3].toDoubleOrNull()) { "bad longitude for component ${cols[1]}" }
            require(lat in -90.0..90.0 && lon in -180.0..180.0) { "component ${cols[1]} out of range" }
            UnescoComponent(cols[1], lat, lon)
        }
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
                localizedNames = localized
            )
        }
    }
}
