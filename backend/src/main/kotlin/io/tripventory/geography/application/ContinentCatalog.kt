package io.tripventory.geography.application

import io.tripventory.shared.domain.TravelContinent
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** M49 territory classification; the product continent is a separate, derived value. */
data class ContinentAssignment(
    val iso3: String,
    val m49Region: String?,
    val m49Subregion: String?,
    val unassignedReason: String?,
    val extensionReason: String?
) {
    val productContinent: TravelContinent?
        get() = when (m49Region) {
            "002" -> TravelContinent.AF
            "142" -> TravelContinent.AS
            "150" -> TravelContinent.EU
            "009" -> TravelContinent.OC
            "010" -> TravelContinent.AN
            "019" -> when (m49Subregion) {
                "021", "013", "029" -> TravelContinent.NA
                "005" -> TravelContinent.SA
                else -> null
            }
            else -> null
        }
}

data class M49Region(val code: String, val name: String, val parentRegion: String?)

data class ContinentCatalog(
    val source: String,
    val sourceSnapshotGitBlobSha: String,
    val m49Regions: Map<String, M49Region>,
    val m49Subregions: Map<String, M49Region>,
    val territories: List<ContinentAssignment>
) {
    private val byIso3 = territories.associateBy { it.iso3 }

    fun assignmentOf(iso3: String): ContinentAssignment? = byIso3[iso3]

    /** All integrity problems, including missing/extra canonical codes and invalid parent links. */
    fun integrityErrors(territoryIso3: Set<String>): List<String> {
        val errors = mutableListOf<String>()
        territories.groupBy { it.iso3 }.filterValues { it.size > 1 }.keys.forEach {
            errors += "Duplicate M49 entry for $it"
        }
        val covered = byIso3.keys
        (territoryIso3 - covered).sorted().forEach { errors += "No M49 entry for $it" }
        (covered - territoryIso3).sorted().forEach { errors += "M49 entry for unknown territory $it" }
        if (m49Regions.keys != setOf("002", "019", "142", "150", "009", "010")) {
            errors += "Unexpected M49 top-level geography"
        }
        m49Regions.forEach { (key, region) ->
            if (key != region.code || region.parentRegion != null) errors += "Invalid M49 region $key"
        }
        m49Subregions.forEach { (key, sub) ->
            if (key != sub.code || key in m49Regions || sub.parentRegion !in m49Regions) {
                errors += "Invalid M49 subregion $key"
            }
        }
        territories.forEach { t ->
            if (t.m49Region == null) {
                if (t.m49Subregion != null || t.unassignedReason.isNullOrBlank() || t.extensionReason != null) {
                    errors += "${t.iso3} must be an explicit, fully unassigned territory"
                }
            } else {
                if (t.unassignedReason != null || t.m49Region !in m49Regions || t.productContinent == null) {
                    errors += "${t.iso3} has an invalid assigned region"
                }
                if (t.iso3 == "ATA") {
                    if (t.m49Region != "010" || t.m49Subregion != null) errors += "Invalid Antarctica assignment"
                } else {
                    if (t.m49Region == "010" || t.m49Subregion == null ||
                        m49Subregions[t.m49Subregion]?.parentRegion != t.m49Region
                    ) {
                        errors += "${t.iso3} has an invalid subregion"
                    }
                }
            }
        }
        if (byIso3["ATA"]?.productContinent != TravelContinent.AN && "ATA" in territoryIso3) {
            errors += "Antarctica must be assigned"
        }
        return errors
    }
}

/** Strict, offline catalogue loader. No database or network access. */
object ContinentCatalogLoader {
    const val RESOURCE = "catalogue/continents-m49.json"
    private const val ISO_RESOURCE = "catalogue/iso-territories.json"
    private val mapper = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
        .build()
    private val isoPattern = Regex("[A-Z]{3}")
    private val m49Pattern = Regex("[0-9]{3}")
    private val shaPattern = Regex("[0-9a-f]{40}")

    fun loadResource(): ContinentCatalog = parse(readResource(RESOURCE), canonicalTerritoryCodes())

    fun canonicalTerritoryCodes(): Set<String> {
        val root = mapper.readTree(readResource(ISO_RESOURCE))
        val codes = root.requiredArray("territories").map { it.requiredText("isoAlpha3").also(::validateIso) }
        require(codes.size == codes.toSet().size) { "Duplicate canonical ISO territory" }
        return codes.toSet()
    }

    private fun readResource(name: String): String =
        checkNotNull(ContinentCatalogLoader::class.java.classLoader.getResourceAsStream(name)) {
            "Missing $name"
        }.bufferedReader(Charsets.UTF_8).use { it.readText() }

    fun parse(json: String, territoryIso3: Set<String>): ContinentCatalog {
        val root = mapper.readTree(json)
        require(root.isObject) { "Expected catalogue object" }
        val version = root.get("schemaVersion")
        require(version != null && version.isIntegralNumber && version.asText() == "1") {
            "Unsupported continents-m49 schemaVersion"
        }
        val source = root.requiredText("source")
        root.requiredText("reviewedAt")
        val snapshotSha = root.requiredText("sourceSnapshotGitBlobSha")
        require(shaPattern.matches(snapshotSha)) { "Invalid snapshot checksum" }
        val regions = readRegions(root, "m49Regions", false)
        val subregions = readRegions(root, "m49Subregions", true)
        val unassigned = root.reasonMap("unassigned")
        val extensions = root.reasonMap("extensions")
        require((unassigned.keys + extensions.keys).all { it in territoryIso3 }) { "Unknown reason-map ISO code" }
        require(unassigned.keys.intersect(extensions.keys).isEmpty()) { "Conflicting reason maps" }
        val territories = root.requiredArray("territories").map { node ->
            val iso3 = node.requiredText("isoAlpha3").also(::validateIso)
            ContinentAssignment(
                iso3 = iso3,
                m49Region = node.nullableCode("m49Region"),
                m49Subregion = node.nullableCode("m49Subregion"),
                unassignedReason = unassigned[iso3],
                extensionReason = extensions[iso3]
            )
        }
        val catalog = ContinentCatalog(source, snapshotSha, regions, subregions, territories)
        val errors = catalog.integrityErrors(territoryIso3)
        require(errors.isEmpty()) { errors.joinToString("; ") }
        return catalog
    }

    private fun readRegions(root: JsonNode, field: String, hasParent: Boolean): Map<String, M49Region> {
        val regions = root.requiredArray(field).map { node ->
            val code = node.requiredText("code").also(::validateM49)
            val parent = if (hasParent) node.requiredText("m49Region").also(::validateM49) else null
            M49Region(code, node.requiredText("name"), parent)
        }
        require(regions.size == regions.map { it.code }.toSet().size) { "Duplicate code in $field" }
        return regions.associateBy { it.code }
    }

    private fun validateIso(code: String) {
        require(isoPattern.matches(code)) { "Invalid ISO alpha-3 code: $code" }
    }

    private fun validateM49(code: String) {
        require(m49Pattern.matches(code)) { "Invalid M49 code: $code" }
    }

    private fun JsonNode.reasonMap(field: String): Map<String, String> {
        val node = get(field)
        require(node != null && node.isObject) { "Expected object '$field'" }
        return node.properties().associate { (key, value) ->
            validateIso(key)
            require(value.isString && value.asText().isNotBlank()) { "Invalid reason for $key in $field" }
            key to value.asText()
        }
    }

    private fun JsonNode.requiredText(field: String): String {
        val value = get(field)
        require(value != null && value.isString && value.asText().isNotBlank()) { "Missing text field '$field'" }
        return value.asText()
    }

    private fun JsonNode.nullableCode(field: String): String? {
        val value = get(field)
        require(value != null) { "Missing field '$field'" }
        if (value.isNull) return null
        require(value.isString) { "Expected text or null for '$field'" }
        return value.asText().also(::validateM49)
    }

    private fun JsonNode.requiredArray(field: String): List<JsonNode> {
        val value = get(field)
        require(value != null && value.isArray) { "Missing array field '$field'" }
        return value.toList()
    }
}
