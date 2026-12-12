package io.tripventory.geography.application

import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper

/** One canonical territory's UN M49 placement; [continent] and [subregion] are null only when [unassignedReason] is set. */
data class ContinentAssignment(
    val iso3: String,
    val continent: String?,
    val subregion: String?,
    val unassignedReason: String?
)

data class M49Region(val code: String, val name: String, val continent: String?)

/** The reviewed UN M49 continent and subregion catalogue (TV-395). Pure data: no scoring, no identities. */
data class ContinentCatalog(
    val source: String,
    val continents: Map<String, M49Region>,
    val subregions: Map<String, M49Region>,
    val territories: List<ContinentAssignment>
) {
    /** Every referential-integrity problem; empty when the catalogue is consistent with [territoryIso3]. */
    fun integrityErrors(territoryIso3: Set<String>): List<String> {
        val errors = mutableListOf<String>()
        territories.groupBy { it.iso3 }.filterValues { it.size > 1 }.keys.forEach {
            errors += "Duplicate M49 entry for $it"
        }
        val covered = territories.map { it.iso3 }.toSet()
        (territoryIso3 - covered).sorted().forEach { errors += "No M49 entry (assigned or unassigned) for $it" }
        (covered - territoryIso3).sorted().forEach { errors += "M49 entry for unknown territory $it" }
        subregions.values.forEach { sub ->
            if (sub.continent == null || sub.continent !in continents) {
                errors += "Subregion ${sub.code} has no known continent"
            }
        }
        territories.forEach { t ->
            val hasContinent = t.continent != null
            val hasReason = t.unassignedReason != null
            if (hasContinent == hasReason) {
                errors += "${t.iso3} must have exactly one of a continent or an unassigned reason"
            }
            if (t.continent != null && t.continent !in continents) {
                errors += "${t.iso3} references unknown continent ${t.continent}"
            }
            if (t.subregion != null) {
                val sub = subregions[t.subregion]
                when {
                    sub == null -> errors += "${t.iso3} references unknown subregion ${t.subregion}"
                    sub.continent != t.continent -> errors += "${t.iso3} subregion ${t.subregion} is not in continent ${t.continent}"
                }
            }
            if (t.continent != null && t.subregion == null && t.iso3 != "ATA") {
                errors += "${t.iso3} has a continent but no subregion"
            }
        }
        return errors
    }

    fun assignmentOf(iso3: String): ContinentAssignment? = territories.firstOrNull { it.iso3 == iso3 }
}

/** Parses `catalogue/continents-m49.json`. Strict: any malformed entry fails the load rather than being skipped. */
object ContinentCatalogLoader {
    const val RESOURCE = "catalogue/continents-m49.json"

    private val mapper = jacksonObjectMapper()

    fun loadResource(): ContinentCatalog {
        val stream = checkNotNull(ContinentCatalogLoader::class.java.classLoader.getResourceAsStream(RESOURCE)) {
            "Missing $RESOURCE"
        }
        return parse(String(stream.use { it.readBytes() }, Charsets.UTF_8))
    }

    fun parse(json: String): ContinentCatalog {
        val root = mapper.readTree(json)
        require(root.requiredInt("schemaVersion") == 1) { "Unsupported continents-m49 schemaVersion" }
        val source = root.requiredText("source")
        val continents = root.requiredArray("continents").associate { node ->
            val code = node.requiredText("code")
            code to M49Region(code, node.requiredText("name"), continent = null)
        }
        val subregions = root.requiredArray("subregions").associate { node ->
            val code = node.requiredText("code")
            code to M49Region(code, node.requiredText("name"), node.requiredText("continent"))
        }
        val unassigned = root.get("unassigned")?.properties()?.associate { it.key to it.value.asText() }.orEmpty()
        val territories = root.requiredArray("territories").map { node ->
            val iso3 = node.requiredText("isoAlpha3")
            ContinentAssignment(
                iso3 = iso3,
                continent = node.optionalText("continent"),
                subregion = node.optionalText("subregion"),
                unassignedReason = unassigned[iso3]
            )
        }
        return ContinentCatalog(source, continents, subregions, territories)
    }

    private fun JsonNode.requiredText(field: String): String {
        val value = get(field)
        require(value != null && value.isString && value.asText().isNotBlank()) { "Missing text field '$field'" }
        return value.asText()
    }

    private fun JsonNode.optionalText(field: String): String? {
        val value = get(field) ?: return null
        return if (value.isNull) null else value.asText()
    }

    private fun JsonNode.requiredInt(field: String): Int {
        val value = get(field)
        require(value != null && value.isNumber) { "Missing numeric field '$field'" }
        return value.asInt()
    }

    private fun JsonNode.requiredArray(field: String): List<JsonNode> {
        val value = get(field)
        require(value != null && value.isArray) { "Missing array field '$field'" }
        return value.toList()
    }
}
