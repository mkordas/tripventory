package io.tripventory.story.signature

import io.tripventory.geography.unesco.UnescoCatalogLoader
import org.springframework.stereotype.Component

data class CityAttractionEquivalentRow(
    val cityCountryIso3: String,
    val cityName: String,
    val cityGeoNamesId: String?,
    val attractionUnescoRef: String,
    val rationale: String,
    val historicalFromYear: Int?,
    val exclusions: Set<String>,
    val version: Int,
    val reviewStatus: String
)

data class SignaturePlaceRuleRow(
    val cityCountryIso3: String,
    val cityName: String,
    val cityGeoNamesId: String?,
    val attractionUnescoRef: String?,
    val curatedSlug: String?,
    val associationClass: String,
    val preselectAllowed: Boolean,
    val rationale: String,
    val visitorEvidence: String,
    val historicalFromYear: Int?,
    val exclusions: Set<String>,
    val version: Int,
    val reviewStatus: String
)

/**
 * Loads and strictly validates the reviewed, versioned OD-62 / OD-64 Signature Places TSV catalogues
 * from `classpath:catalogue/signature-places/`.
 */
@Component
final class SignaturePlaceCatalogLoader(
    unescoCatalogLoader: UnescoCatalogLoader
) {
    private val validUnescoRefs = unescoCatalogLoader.sites.map { it.unescoRef }.toSet()
    val equivalents: List<CityAttractionEquivalentRow> = loadEquivalents(validUnescoRefs)
    val signatureRules: List<SignaturePlaceRuleRow> = loadSignatureRules(validUnescoRefs)
    val equivalentsByUnescoRef: Map<String, CityAttractionEquivalentRow> = equivalents.associateBy { it.attractionUnescoRef }

    private fun loadEquivalents(validUnescoRefs: Set<String>): List<CityAttractionEquivalentRow> {
        val lines = readResourceLines(EQUIVALENTS_RESOURCE)
        val seenRefs = mutableSetOf<String>()
        val seenCities = mutableSetOf<String>()
        return lines.map { cols ->
            require(cols.size >= 9) { "Invalid city-attraction-equivalents row (expected 9 cols): ${cols.joinToString("\t")}" }
            val iso3 = cols[0].trim().uppercase()
            val city = cols[1].trim()
            val gid = cols[2].trim().ifEmpty { null }
            val ref = cols[3].trim()
            val rationale = cols[4].trim()
            val fromYear = cols[5].trim().toIntOrNull()
            val exclusions = cols[6].split(';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            val version = cols[7].trim().toInt()
            val status = cols[8].trim().uppercase()

            require(ref !in EXCLUDED_CONFLATED_UNESCO_REFS) {
                "§4.6 / OD-53 violation: conflated UNESCO ref $ref must not be mapped in $EQUIVALENTS_RESOURCE"
            }
            require(ref in validUnescoRefs) {
                "Unknown UNESCO ref $ref in $EQUIVALENTS_RESOURCE for $city ($iso3)"
            }
            require(seenRefs.add(ref)) { "Duplicate UNESCO ref $ref in $EQUIVALENTS_RESOURCE" }
            val cityKey = "$iso3:${city.lowercase()}"
            require(seenCities.add(cityKey)) { "Duplicate city $cityKey in $EQUIVALENTS_RESOURCE" }
            require(status == "REVIEWED") { "Unreviewed row $city ($ref) is not permitted in $EQUIVALENTS_RESOURCE" }

            CityAttractionEquivalentRow(iso3, city, gid, ref, rationale, fromYear, exclusions, version, status)
        }
    }

    private fun loadSignatureRules(validUnescoRefs: Set<String>): List<SignaturePlaceRuleRow> {
        val lines = readResourceLines(RULES_RESOURCE)
        return lines.map { cols ->
            require(cols.size >= 13) { "Invalid signature-places row (expected 13 cols): ${cols.joinToString("\t")}" }
            val iso3 = cols[0].trim().uppercase()
            val city = cols[1].trim()
            val gid = cols[2].trim().ifEmpty { null }
            val ref = cols[3].trim().ifEmpty { null }
            val slug = cols[4].trim().ifEmpty { null }
            val assocClass = cols[5].trim().uppercase()
            val preselect = cols[6].trim().toBooleanStrict()
            val rationale = cols[7].trim()
            val evidence = cols[8].trim()
            val fromYear = cols[9].trim().toIntOrNull()
            val exclusions = cols[10].split(';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            val version = cols[11].trim().toInt()
            val status = cols[12].trim().uppercase()

            require(assocClass in VALID_CLASSES) { "Invalid association class $assocClass for $city" }
            if (ref != null) {
                require(ref in validUnescoRefs) { "Unknown UNESCO ref $ref in $RULES_RESOURCE for $city" }
                if (ref in EXCLUDED_CONFLATED_UNESCO_REFS) {
                    require(!preselect) { "§4.6 violation: conflated UNESCO ref $ref must never preselect" }
                }
            }
            if (preselect) {
                require(status == "REVIEWED") { "Only REVIEWED rows may preselect ($city / $ref)" }
                require(assocClass in setOf("DESTINATION_EQUIVALENT", "SIGNATURE_LANDMARK")) {
                    "Association class $assocClass may not preselect ($city / $ref)"
                }
            }
            SignaturePlaceRuleRow(iso3, city, gid, ref, slug, assocClass, preselect, rationale, evidence, fromYear, exclusions, version, status)
        }
    }

    private fun readResourceLines(path: String): List<List<String>> {
        val stream = javaClass.classLoader.getResourceAsStream(path)
            ?: error("Missing required signature-places catalogue resource: $path")
        return stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines
                .filter { it.isNotBlank() && !it.startsWith('#') }
                .drop(1) // header row
                .map { it.split('\t') }
                .toList()
        }
    }

    companion object {
        const val EQUIVALENTS_RESOURCE = "catalogue/signature-places/city-attraction-equivalents.tsv"
        const val RULES_RESOURCE = "catalogue/signature-places/signature-places.tsv"
        private val VALID_CLASSES = setOf("DESTINATION_EQUIVALENT", "SIGNATURE_LANDMARK", "LIKELY", "NONE")

        /** §4.6 / OD-53 monument-conflated UNESCO properties awaiting owner decision. */
        val EXCLUDED_CONFLATED_UNESCO_REFS: Set<String> = setOf(
            "91", "395", "174", "29", "616", "540", "313", "331", "148", "603", "116",
            "356", "400", "688", "545", "707"
        )
    }
}
