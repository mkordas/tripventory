package io.tripventory.countries.application

import io.tripventory.shared.resources.Utf8Properties
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper

/**
 * Multi-label country classification and special-territory visit attribution rules.
 *
 * Static reference sets are loaded from `catalogue/country-classifications.properties`
 * and structured attribution geometries/rules from `catalogue/special-territory-rules.json`.
 * Category membership describes selectable travel-log definitions; it is deliberately not
 * a legal statement about sovereignty or international recognition.
 */
internal object CountryCategoryRules {
    private const val CLASSIFICATIONS_RESOURCE = "catalogue/country-classifications.properties"
    private const val SPECIAL_TERRITORIES_RESOURCE = "catalogue/special-territory-rules.json"

    private data class NearRule(val latitude: Double, val longitude: Double, val radiusDegrees: Double)
    private data class BoundingBoxRule(val minLat: Double, val maxLat: Double, val minLon: Double, val maxLon: Double)
    private data class SpecialTerritoryRule(
        val territoryKey: String,
        val countryAlpha2: String,
        val admin1Codes: Set<String>,
        val excludedGeonameIds: Set<Long>,
        val polygon: List<Pair<Double, Double>>?,
        val near: NearRule?,
        val boundingBox: BoundingBoxRule?,
        val matchAnyPredicate: Boolean
    )

    private val classifications: Map<String, String> by lazy {
        val text = readClasspathResource(CLASSIFICATIONS_RESOURCE)
        Utf8Properties.parseStrict(text)
    }

    private val totalIsoEntries: Int by lazy {
        classifications.requireValue("iso.total_assigned_entries").toInt()
    }
    private val nonIsoOperationalCodes: Set<String> by lazy { classifications.csvSet("non_iso.operational") }
    private val unNonMemberIsoCodes: Set<String> by lazy { classifications.csvSet("un.non_member.iso2") }
    private val unObserverIsoCodes: Set<String> by lazy { classifications.csvSet("un.observer.iso2") }
    private val dependentAlpha2: Set<String> by lazy { classifications.csvSet("dependent.iso2") }
    private val crownDependencyIsoCodes: Set<String> by lazy { classifications.csvSet("crown_dependency.iso2") }
    private val associatedStateIsoCodes: Set<String> by lazy { classifications.csvSet("associated_state.iso2") }
    private val specialAdminRegionIsoCodes: Set<String> by lazy { classifications.csvSet("special_admin_region.iso2") }
    private val deFactoIsoCodes: Set<String> by lazy { classifications.csvSet("de_facto.iso2") }
    private val disputedIsoCodes: Set<String> by lazy { classifications.csvSet("disputed.iso2") }
    private val specialAreaIsoCodes: Set<String> by lazy { classifications.csvSet("special_area.iso2") }
    private val unitKindOverrides: Map<String, String> by lazy {
        classifications.entries
            .filter { (key, _) -> key.startsWith("unit_kind.override.") }
            .associate { (key, value) -> key.removePrefix("unit_kind.override.") to value }
    }

    private val specialTerritoryRules: List<SpecialTerritoryRule> by lazy {
        val mapper = jacksonObjectMapper()
        val root = mapper.readTree(readClasspathResource(SPECIAL_TERRITORIES_RESOURCE))
        val rulesNode = requireNotNull(root.get("rules")) {
            "Missing 'rules' array in $SPECIAL_TERRITORIES_RESOURCE"
        }
        (0 until rulesNode.size()).map { parseRule(rulesNode.get(it)) }
    }

    fun unitKind(iso2: String): String =
        unitKindOverrides[iso2]
            ?: if (iso2 in dependentAlpha2) "DEPENDENT_TERRITORY" else "SOVEREIGN_STATE"

    fun categoryCodes(iso2: String): List<String> = buildList {
        val isIso = iso2 !in nonIsoOperationalCodes
        val isUnMember = isIso && iso2 !in unNonMemberIsoCodes
        val isUnObserver = iso2 in unObserverIsoCodes
        // Antarctica has an ISO code but is no country: it is reachable only through the opt-in special areas category.
        if (isIso && iso2 !in specialAreaIsoCodes) add("ISO_3166_1_ENTITY")
        if (isUnMember) add("UN_MEMBER_STATE")
        if (isUnObserver) add("UN_OBSERVER_STATE")
        if (isUnMember || isUnObserver) add("SOVEREIGN_STATE")
        if (iso2 in dependentAlpha2) add("DEPENDENT_TERRITORY")
        if (iso2 in crownDependencyIsoCodes) add("CROWN_DEPENDENCY")
        if (iso2 in associatedStateIsoCodes) add("ASSOCIATED_STATE")
        if (iso2 in specialAdminRegionIsoCodes) add("SPECIAL_ADMINISTRATIVE_REGION")
        if (iso2 in deFactoIsoCodes) add("DE_FACTO_ENTITY")
        if (iso2 == "TW") add("DE_FACTO_TAIWAN")
        if (iso2 == "XK") add("DE_FACTO_KOSOVO")
        if (iso2 in disputedIsoCodes) add("DISPUTED_AREA")
        if (iso2 in specialAreaIsoCodes) add("SPECIAL_AREA")
    }

    fun unMemberStateCount(): Int = totalIsoEntries - unNonMemberIsoCodes.size

    /**
     * Resolves a populated-place centroid to a separately selectable constituent/expanded unit.
     * This is intentionally a visit-attribution rule, not a legal boundary assertion.
     */
    fun specialTerritoryForPopulatedPlace(
        countryAlpha2: String?,
        admin1Code: String?,
        geonameId: Long,
        latitude: Double,
        longitude: Double
    ): String? {
        if (countryAlpha2 == null) return null
        val admin = admin1Code?.uppercase()?.substringAfterLast('.')
        return specialTerritoryRules.firstOrNull { rule ->
            matchesRule(rule, countryAlpha2, admin, geonameId, latitude, longitude)
        }?.territoryKey
    }

    private fun matchesRule(
        rule: SpecialTerritoryRule,
        countryAlpha2: String,
        admin: String?,
        geonameId: Long,
        latitude: Double,
        longitude: Double
    ): Boolean {
        if (rule.countryAlpha2 != countryAlpha2) return false
        if (geonameId in rule.excludedGeonameIds) return false

        val predicates = buildList<Boolean> {
            if (rule.admin1Codes.isNotEmpty()) {
                add(admin != null && admin in rule.admin1Codes)
            }
            rule.polygon?.let { outline ->
                add(isInsidePolygon(longitude, latitude, outline))
            }
            rule.near?.let { near ->
                add(isNear(latitude, longitude, near.latitude, near.longitude, near.radiusDegrees))
            }
            rule.boundingBox?.let { box ->
                add(latitude in box.minLat..box.maxLat && longitude in box.minLon..box.maxLon)
            }
        }
        if (predicates.isEmpty()) return true
        return if (rule.matchAnyPredicate) predicates.any { it } else predicates.all { it }
    }

    private fun parseRule(node: JsonNode): SpecialTerritoryRule {
        val territoryKey = node.requiredText("territoryKey")
        val countryAlpha2 = node.requiredText("countryAlpha2")
        val admin1Codes = node.get("admin1Codes")?.let { arr ->
            (0 until arr.size()).mapTo(linkedSetOf()) { arr.get(it).asText().uppercase() }
        } ?: emptySet()
        val excludedGeonameIds = node.get("excludedGeonameIds")?.let { arr ->
            (0 until arr.size()).mapTo(linkedSetOf()) { arr.get(it).asLong() }
        } ?: emptySet()
        val polygon = node.get("polygon")?.let { arr ->
            (0 until arr.size()).map { idx ->
                val pair = arr.get(idx)
                require(pair.size() == 2) { "Polygon vertex for $territoryKey must have [lon, lat]" }
                pair.get(0).asDouble() to pair.get(1).asDouble()
            }
        }
        val near = node.get("near")?.let { n ->
            NearRule(
                latitude = n.get("latitude").asDouble(),
                longitude = n.get("longitude").asDouble(),
                radiusDegrees = n.get("radiusDegrees").asDouble()
            )
        }
        val boundingBox = node.get("boundingBox")?.let { b ->
            BoundingBoxRule(
                minLat = b.get("minLat").asDouble(),
                maxLat = b.get("maxLat").asDouble(),
                minLon = b.get("minLon").asDouble(),
                maxLon = b.get("maxLon").asDouble()
            )
        }
        val matchAnyPredicate = node.get("matchMode")?.asText()?.equals("ANY", ignoreCase = true) == true
        return SpecialTerritoryRule(
            territoryKey = territoryKey,
            countryAlpha2 = countryAlpha2,
            admin1Codes = admin1Codes,
            excludedGeonameIds = excludedGeonameIds,
            polygon = polygon,
            near = near,
            boundingBox = boundingBox,
            matchAnyPredicate = matchAnyPredicate
        )
    }

    private fun JsonNode.requiredText(field: String): String =
        get(field)?.asText()?.takeIf { it.isNotBlank() }
            ?: error("Missing required field '$field' in $SPECIAL_TERRITORIES_RESOURCE")

    private fun Map<String, String>.requireValue(key: String): String =
        this[key]?.takeIf { it.isNotBlank() }
            ?: error("Missing required key '$key' in $CLASSIFICATIONS_RESOURCE")

    private fun Map<String, String>.csvSet(key: String): Set<String> =
        requireValue(key).split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()

    private fun readClasspathResource(path: String): String {
        val stream = requireNotNull(CountryCategoryRules::class.java.classLoader.getResourceAsStream(path)) {
            "Required static catalogue resource not found on classpath: $path"
        }
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun isNear(latitude: Double, longitude: Double, centerLat: Double, centerLon: Double, radiusDegrees: Double): Boolean {
        val latScale = kotlin.math.cos(Math.toRadians(centerLat)).coerceAtLeast(0.1)
        val dx = (longitude - centerLon) * latScale
        val dy = latitude - centerLat
        return dx * dx + dy * dy <= radiusDegrees * radiusDegrees
    }

    private fun isInsidePolygon(longitude: Double, latitude: Double, polygon: List<Pair<Double, Double>>): Boolean {
        var inside = false
        var j = polygon.lastIndex
        for (i in polygon.indices) {
            val (xi, yi) = polygon[i]
            val (xj, yj) = polygon[j]
            val crosses = (yi > latitude) != (yj > latitude) &&
                longitude < (xj - xi) * (latitude - yi) / ((yj - yi).takeIf { it != 0.0 } ?: 1e-12) + xi
            if (crosses) inside = !inside
            j = i
        }
        return inside
    }

    fun uniqueVisitedCount(countries: Iterable<CountryItem>, includedCodes: Set<String>): Int =
        countries.asSequence()
            .filter { it.visited && it.counts(includedCodes) }
            .distinctBy(CountryItem::geoEntityId)
            .count()
}
