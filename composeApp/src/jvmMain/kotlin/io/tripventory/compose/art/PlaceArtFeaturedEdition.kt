package io.tripventory.compose.art

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * First-release featured edition: the exact TV-890 golden 24.
 * Category emblems never count toward this denominator.
 */
internal object PlaceArtFeaturedEdition {
    const val DENOMINATOR = 24
    const val MANIFEST_NAME = "featured-edition.json"

    val CANONICAL_KEYS: List<String> = listOf(
        "sight-eiffel-tower",
        "sight-cologne-cathedral",
        "sight-notre-dame-paris",
        "sight-sagrada-familia",
        "sight-colosseum",
        "sight-acropolis",
        "sight-machu-picchu",
        "sight-petra",
        "sight-taj-mahal",
        "sight-angkor-wat",
        "sight-dubrovnik-old-town",
        "sight-prague-castle",
        "sight-matterhorn",
        "sight-fuji",
        "sight-iguazu-falls",
        "sight-victoria-falls",
        "sight-grand-canyon",
        "sight-ha-long-bay",
        "sight-uluru",
        "sight-skocjan-caves",
        "sight-yosemite",
        "sight-santorini",
        "unesco-1363",
        "unesco-1194"
    )

    private val json = Json { ignoreUnknownKeys = false }

    fun identityErrors(edition: LoadedEdition): List<String> {
        val errors = mutableListOf<String>()
        val manifestFile = File(edition.artRoot, MANIFEST_NAME)
        if (!manifestFile.isFile) {
            return listOf("Missing featured edition manifest ${manifestFile.path}")
        }
        val parsed = try {
            json.parseToJsonElement(manifestFile.readText(Charsets.UTF_8)).jsonObject
        } catch (e: Exception) {
            return listOf("Featured edition manifest is not valid JSON: ${e.message}")
        }
        val schema = parsed["schemaVersion"]?.jsonPrimitive?.int
        if (schema != 1) errors += "Featured edition schemaVersion must be 1"
        val ticket = parsed["ticket"]?.jsonPrimitive?.content
        if (ticket != "TV-817") errors += "Featured edition ticket must be TV-817"
        val editionName = parsed["edition"]?.jsonPrimitive?.content
        if (editionName != "golden") errors += "Featured edition must name the fixed golden edition"
        val denominator = parsed["denominator"]?.jsonPrimitive?.int
        if (denominator != DENOMINATOR) {
            errors += "Featured edition denominator must be $DENOMINATOR, found $denominator"
        }
        val keys = parsed["artKeys"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        if (keys.size != DENOMINATOR) {
            errors += "Featured edition must list exactly $DENOMINATOR keys, found ${keys.size}"
        }
        val duplicates = keys.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        if (duplicates.isNotEmpty()) {
            errors += "Featured edition has duplicate keys: ${duplicates.sorted()}"
        }
        if (keys != CANONICAL_KEYS) {
            val missing = CANONICAL_KEYS.filterNot { it in keys }
            val extra = keys.filterNot { it in CANONICAL_KEYS }
            errors += "Featured edition keys must match the fixed golden 24; missing=$missing extra=$extra"
        }
        if (edition.goldenArtKeys != CANONICAL_KEYS.toSet()) {
            errors += "catalogue goldenArtKeys drifted from the fixed featured edition"
        }
        val registryKeys = edition.shards.values.flatMap { shard -> shard.registryRows.map { it.artKey } }.toSet()
        for (key in CANONICAL_KEYS) {
            if (key !in edition.placesByKey) errors += "$key: featured key is not a canonical place"
            if (key !in registryKeys) errors += "$key: featured key is missing from the registry"
        }
        return errors
    }
}
