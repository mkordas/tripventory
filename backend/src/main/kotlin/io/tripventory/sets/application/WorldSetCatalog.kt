package io.tripventory.sets.application

import io.tripventory.countries.application.CountryCategoryRules
import io.tripventory.shared.offline.places.PlaceSearchIndex
import io.tripventory.shared.resources.Utf8Properties
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import tools.jackson.module.kotlin.jacksonObjectMapper

/** One row of a world set: an ISO 3166-1 alpha-3 country code plus the English place name. */
data class WorldSetEntry(val iso3: String, val name: String, val geonameId: Long? = null)

enum class MicrostateKind { MICROSTATE, ENCLAVE, MICROSTATE_ENCLAVE }

/** A microstate, an enclave, or both; [enclaveOf] names the surrounding country. */
data class MicrostateEntry(val iso3: String, val kind: MicrostateKind, val enclaveOf: String?)

/** One Country Seal definition loaded from `catalogue/sets/country-seals.json` (TV-349). */
data class CountrySealEntry(
    val slug: String,
    val region: String,
    val scope: String,
    val source: String,
    val icon: String,
    val memberIso3: List<String>,
    val status: String,
    val withdrawn: Boolean = false,
) {
    val isPublished: Boolean get() = status == "OK" && !withdrawn
    val systemCode: String get() = "COUNTRY_SEAL_${slug.uppercase()}"
    val nameKey: String get() = "set.$systemCode.name"
}

/** The static world sets (OD-11): national capitals, the editorial Top Cities 250, microstates/enclaves and country seals. */
data class WorldSetCatalog(
    val capitals: List<WorldSetEntry>,
    val topCities: List<WorldSetEntry>,
    val microstates: List<MicrostateEntry>,
    val labelsByLanguage: Map<String, Map<String, String>>,
    val unresolvedIdentityReviews: Set<Pair<String, String>> = emptySet(),
    val countrySealsEdition: String = "",
    val countrySeals: List<CountrySealEntry> = emptyList(),
) {
    /** Country seals eligible for publication (TV-348 status OK and not withdrawn). */
    val publishedCountrySeals: List<CountrySealEntry> get() = countrySeals.filter(CountrySealEntry::isPublished)
    private val capitalIdsByCountry = capitals.mapNotNull { entry -> entry.geonameId?.let { entry.iso3 to it } }.toMap()
    private val topCityIdsByCountry = topCities
        .groupBy({ it.iso3 }, { it.geonameId })
        .mapValues { (_, ids) -> ids.filterNotNull().toSet() }
    private val pendingTopCityNamesByCountry = topCities
        .filter { it.geonameId == null && (it.iso3 to it.name) !in unresolvedIdentityReviews }
        .groupBy({ it.iso3 }, { PlaceSearchIndex.fold(it.name) })

    /** Capital membership is a country-and-source identity match, independent of display names. */
    fun isNationalCapital(countryIso3s: Collection<String>, geoNamesIds: Set<Long>): Boolean =
        countryIso3s.any { iso3 -> capitalIdsByCountry[iso3]?.let(geoNamesIds::contains) == true }

    /** Resolved Top Cities use country-and-source identity; only unprocessed pending rows retain the legacy name fallback. */
    fun isTopCity(countryIso3s: Collection<String>, geoNamesIds: Set<Long>, names: Set<String>): Boolean =
        countryIso3s.any { iso3 ->
            topCityIdsByCountry[iso3].orEmpty().any(geoNamesIds::contains) ||
                names.any { name -> PlaceSearchIndex.fold(name) in pendingTopCityNamesByCountry[iso3].orEmpty() }
        }

    /** Every referential-integrity problem found; empty when the catalogue is consistent. */
    fun integrityErrors(
        territoryIso3: Set<String>,
        territoryAlpha2ByAlpha3: Map<String, String> = emptyMap(),
    ): List<String> {
        val errors = mutableListOf<String>()
        if (capitals.size != WorldSetCatalogLoader.CAPITAL_COUNT) {
            errors += "Expected ${WorldSetCatalogLoader.CAPITAL_COUNT} capitals, found ${capitals.size}"
        }
        if (topCities.size != WorldSetCatalogLoader.TOP_CITY_COUNT) {
            errors += "Expected ${WorldSetCatalogLoader.TOP_CITY_COUNT} top cities, found ${topCities.size}"
        }
        capitals.groupBy { it.iso3 }.filterValues { it.size > 1 }.keys.forEach {
            errors += "More than one capital for $it"
        }
        capitals.filter { it.geonameId != null }.groupBy { it.geonameId }
            .filterValues { it.size > 1 }.forEach { (id, entries) ->
                errors += "Duplicate GeoNames capital id $id: ${entries.map { it.iso3 }.sorted().joinToString()}"
            }
        topCities.groupBy { it.iso3 to it.name }.filterValues { it.size > 1 }.keys.forEach {
            errors += "Duplicate top city ${it.second} in ${it.first}"
        }
        topCities.filter { it.geonameId != null }.groupBy { it.geonameId }
            .filterValues { it.size > 1 }.forEach { (id, entries) ->
                errors += "Duplicate GeoNames top-city id $id: ${entries.map { it.iso3 }.sorted().joinToString()}"
            }
        capitals.forEach { entry ->
            if (entry.iso3 !in territoryIso3) errors += "Unknown country ${entry.iso3} for '${entry.name}'"
            if (entry.name.isBlank()) errors += "Blank name for ${entry.iso3}"
            if (entry.geonameId == null || entry.geonameId <= 0) errors += "Missing GeoNames id for capital ${entry.iso3}"
        }
        topCities.take(125).filter { it.geonameId == null }.forEach { entry ->
            if ((entry.iso3 to entry.name) !in unresolvedIdentityReviews) {
                errors += "Processed top city lacks an identity review: ${entry.iso3} ${entry.name}"
            }
        }
        topCities.forEach { entry ->
            if (entry.iso3 !in territoryIso3) errors += "Unknown country ${entry.iso3} for '${entry.name}'"
            if (entry.name.isBlank()) errors += "Blank name for ${entry.iso3}"
        }
        microstates.groupBy { it.iso3 }.filterValues { it.size > 1 }.keys.forEach {
            errors += "Duplicate microstate $it"
        }
        microstates.forEach { m ->
            if (m.iso3 !in territoryIso3) errors += "Unknown microstate country ${m.iso3}"
            when (m.kind) {
                MicrostateKind.ENCLAVE, MicrostateKind.MICROSTATE_ENCLAVE -> {
                    val parent = m.enclaveOf
                    if (parent == null || parent !in territoryIso3 || parent == m.iso3) errors += "Enclave ${m.iso3} has no known enclaveOf"
                }
                MicrostateKind.MICROSTATE -> if (m.enclaveOf != null) errors += "Microstate ${m.iso3} must not set enclaveOf"
            }
        }
        if (countrySeals.isNotEmpty() && countrySealsEdition.isBlank()) {
            errors += "Missing country seals edition"
        }
        countrySeals.groupBy { it.slug }.filterValues { it.size > 1 }.keys.forEach {
            errors += "Duplicate country seal slug $it"
        }
        countrySeals.groupBy { it.icon }.filterValues { it.size > 1 }.keys.forEach {
            errors += "Duplicate country seal icon $it"
        }
        publishedCountrySeals.groupBy { it.memberIso3.toSet() }.filterValues { it.size > 1 }.values.forEach { entries ->
            errors += "Duplicate published country seal member set: ${entries.joinToString { it.slug }}"
        }
        countrySeals.forEach { seal ->
            if (!seal.slug.matches(Regex("[a-z][a-z0-9_]*"))) errors += "Invalid country seal slug ${seal.slug}"
            if (seal.memberIso3.isEmpty()) errors += "Empty country seal ${seal.slug}"
            if (seal.memberIso3.size != seal.memberIso3.toSet().size) errors += "Duplicate member in country seal ${seal.slug}"
            seal.memberIso3.forEach { iso3 ->
                if (iso3 !in territoryIso3) errors += "Unknown country $iso3 in country seal ${seal.slug}"
                val alpha2 = territoryAlpha2ByAlpha3[iso3]
                if (alpha2 != null && "ISO_3166_1_ENTITY" !in CountryCategoryRules.categoryCodes(alpha2)) {
                    errors += "Non-ISO-249 country $iso3 in country seal ${seal.slug}"
                }
            }
        }
        WorldSetCatalogLoader.SUPPORTED_LOCALES.forEach { lang ->
            val labels = labelsByLanguage[lang].orEmpty()
            WorldSetCatalogLoader.LABEL_KEYS.filterNot { labels.containsKey(it) }.forEach {
                errors += "Missing '$it' in catalogue/sets-i18n/$lang.properties"
            }
            publishedCountrySeals.filterNot { !labels[it.nameKey].isNullOrBlank() }.forEach { seal ->
                errors += "Missing '${seal.nameKey}' in catalogue/sets-i18n/$lang.properties"
            }
        }
        return errors
    }
}

/**
 * Loads the World Sets from the `catalogue/sets` folder and `catalogue/sets-i18n/<lang>.properties` (TV-231).
 *
 * Pure parsing and validation: no database access. The GeoNames `CITY` linkage happens at sync time (TV-234).
 * Static data follows `docs/architecture/STATIC_DATA_STORAGE.md`: TSV/JSON resources, no Kotlin literals.
 */
@Component
class WorldSetCatalogLoader {
    companion object {
        const val CAPITAL_COUNT = 195
        const val TOP_CITY_COUNT = 250
        val SUPPORTED_LOCALES = listOf("en", "pl", "de", "es", "fr", "it", "pt")
        val LABEL_KEYS = listOf(
            "set.world-capitals.name",
            "set.world-capitals.description",
            "set.world-top-cities-250.name",
            "set.world-top-cities-250.description",
            "set.microstates.name",
            "set.microstates.description"
        )
        private const val TerritoriesResource = "catalogue/iso-territories.json"
        private const val CapitalsResource = "catalogue/sets/world-capitals.tsv"
        private const val TopCitiesResource = "catalogue/sets/top-cities.tsv"
        private const val MicrostatesResource = "catalogue/sets/microstates.json"
        private const val CountrySealsResource = "catalogue/sets/country-seals.json"
        private const val IdentityReviewResource = "catalogue/sets/city-identity-review.tsv"

        /** Parses `iso3<TAB>capital<TAB>geoname_id` for national capitals. */
        fun parseCapitalsTsv(text: String): List<WorldSetEntry> {
            val lines = text.lineSequence()
                .map { it.trimEnd('\r') }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .iterator()
            require(lines.hasNext() && lines.next() == "iso3\tcapital\tgeoname_id") {
                "Expected national capitals TSV header: iso3, capital, geoname_id"
            }
            return lines.asSequence().map { line ->
                    val parts = line.split('\t')
                    require(parts.size == 3) { "Expected 3 tab-separated columns: '$line'" }
                    val rawId = parts[2].trim()
                    val geonameId = rawId.toLongOrNull()
                    require(geonameId != null && geonameId > 0 && geonameId.toString() == rawId) {
                        "Invalid GeoNames id on '$line'"
                    }
                    WorldSetEntry(iso3 = parts[0].trim(), name = parts[1].trim(), geonameId = geonameId)
                }
                .toList()
        }

        /** Parses `iso3<TAB>city<TAB>geoname_id`; unresolved rows use the `PENDING` sentinel. */
        fun parseTopCitiesTsv(text: String): List<WorldSetEntry> =
            text.lineSequence()
                .map { it.trimEnd('\r') }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .iterator()
                .let { lines ->
                    require(lines.hasNext() && lines.next() == "iso3\tcity\tgeoname_id") {
                        "Expected top cities TSV header: iso3, city, geoname_id"
                    }
                    lines.asSequence()
                }
                .map { line ->
                    val parts = line.split('\t')
                    require(parts.size == 3) { "Expected 3 tab-separated columns: '$line'" }
                    val rawId = parts[2].trim()
                    val geonameId = if (rawId == "PENDING") null else rawId.toLongOrNull()
                    require(rawId == "PENDING" || (geonameId != null && geonameId > 0 && geonameId.toString() == rawId)) {
                        "Invalid GeoNames id on '$line'"
                    }
                    WorldSetEntry(iso3 = parts[0].trim(), name = parts[1].trim(), geonameId = geonameId)
                }
                .toList()

        /** Only unresolved review rows are quarantined. A pinned reviewed identity stays usable. */
        fun parseUnresolvedIdentityReviews(text: String): Set<Pair<String, String>> {
            val lines = text.lineSequence().map { it.trimEnd('\r') }
                .filter { it.isNotBlank() && !it.startsWith("#") }.iterator()
            require(lines.hasNext() && lines.next() ==
                "iso3\tcapital\tstatus\tchosen_geoname_id\tcandidate_geoname_ids\trule\tsnapshot") {
                "Invalid city identity review header"
            }
            return lines.asSequence().mapNotNull { line ->
                val fields = line.split('\t')
                require(fields.size == 7) { "Invalid city identity review row: $line" }
                val status = fields[2].trim()
                val chosen = fields[3].trim()
                if (status in setOf("ambiguous", "unmatched")) {
                    require(chosen.isEmpty()) { "Unresolved city review cannot select an identity: $line" }
                    fields[0].trim() to fields[1].trim()
                } else {
                    require(chosen.toLongOrNull()?.let { it > 0 } == true) { "Resolved city review lacks an identity: $line" }
                    null
                }
            }.toSet()
        }

        fun parseMicrostates(json: String): List<MicrostateEntry> {
            val root = jacksonObjectMapper().readTree(json)
            val entries = mutableListOf<MicrostateEntry>()
            val nodes = requireNotNull(root.get("entries")) { "Missing 'entries' array in catalogue/sets/microstates.json" }
            for (node in nodes) {
                val enclave = node.get("enclaveOf")
                entries += MicrostateEntry(
                    iso3 = node.get("iso3").asString(),
                    kind = MicrostateKind.valueOf(node.get("kind").asString()),
                    enclaveOf = if (enclave == null || enclave.isNull) null else enclave.asString()
                )
            }
            return entries
        }

        fun parseCountrySeals(json: String): Pair<String, List<CountrySealEntry>> {
            val root = jacksonObjectMapper().readTree(json)
            val edition = requireNotNull(root.get("edition")) { "Missing 'edition' in catalogue/sets/country-seals.json" }.asString()
            val nodes = requireNotNull(root.get("groups")) { "Missing 'groups' array in catalogue/sets/country-seals.json" }
            val entries = (0 until nodes.size()).map { i ->
                val node = nodes.get(i)
                val membersNode = node.get("members")
                val members = (0 until membersNode.size()).map { j -> membersNode.get(j).asString() }
                CountrySealEntry(
                    slug = node.get("slug").asString(),
                    region = node.get("region").asString(),
                    scope = node.get("scope").asString(),
                    source = node.get("source").asString(),
                    icon = node.get("icon").asString(),
                    memberIso3 = members,
                    status = node.get("status").asString(),
                    withdrawn = node.get("withdrawn")?.asBoolean() ?: false,
                )
            }
            return edition to entries
        }
    }

    val catalog: WorldSetCatalog by lazy { load() }

    init {
        // Validate the static data at startup so a broken catalogue file stops the backend from booting.
        catalog
    }

    fun load(): WorldSetCatalog {
        val (sealsEdition, seals) = parseCountrySeals(readResource(CountrySealsResource))
        val built = WorldSetCatalog(
            capitals = parseCapitalsTsv(readResource(CapitalsResource)),
            topCities = parseTopCitiesTsv(readResource(TopCitiesResource)),
            microstates = parseMicrostates(readResource(MicrostatesResource)),
            unresolvedIdentityReviews = parseUnresolvedIdentityReviews(readResource(IdentityReviewResource)),
            labelsByLanguage = SUPPORTED_LOCALES.associateWith { lang ->
                Utf8Properties.parseStrict(readResource("catalogue/sets-i18n/$lang.properties"))
            },
            countrySealsEdition = sealsEdition,
            countrySeals = seals,
        )
        val alpha2ByAlpha3 = territoryAlpha2ByAlpha3()
        val errors = built.integrityErrors(alpha2ByAlpha3.keys, alpha2ByAlpha3)
        check(errors.isEmpty()) { "World set catalogue is inconsistent:\n" + errors.joinToString("\n") }
        return built
    }

    private fun territoryAlpha2ByAlpha3(): Map<String, String> {
        val root = jacksonObjectMapper().readTree(readResource(TerritoriesResource))
        val map = mutableMapOf<String, String>()
        for (node in root.get("territories")) {
            map[node.get("isoAlpha3").asString()] = node.get("isoAlpha2").asString()
        }
        return map
    }

    private fun readResource(path: String): String =
        ClassPathResource(path).inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
}
