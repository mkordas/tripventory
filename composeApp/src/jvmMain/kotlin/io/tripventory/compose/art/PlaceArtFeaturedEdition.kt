package io.tripventory.compose.art

import kotlinx.serialization.json.Json
import io.tripventory.shared.art.PlaceArtAuthoring
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtPackIndex
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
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
        val fields = setOf("schemaVersion", "ticket", "edition", "denominator", "artKeys")
        if (parsed.keys != fields) errors += "Featured edition manifest fields must be exactly $fields"
        fun integer(name: String): Int? =
            (parsed[name] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        fun string(name: String): String? =
            (parsed[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (integer("schemaVersion") != 1) errors += "Featured edition schemaVersion must be 1"
        if (string("ticket") != "TV-817") errors += "Featured edition ticket must be TV-817"
        if (string("edition") != "golden") errors += "Featured edition must name the fixed golden edition"
        val denominator = integer("denominator")
        if (denominator != DENOMINATOR) errors += "Featured edition denominator must be $DENOMINATOR, found $denominator"
        val entries = parsed["artKeys"] as? JsonArray
        val keys = entries?.mapNotNull { (it as? JsonPrimitive)?.takeIf { v -> v.isString }?.content }.orEmpty()
        if (entries == null || entries.size != keys.size) errors += "Featured edition artKeys must be an array of strings"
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

    data class RuntimeCoverage(val verifiedKeys: Set<String>, val errors: List<String>) {
        val missingKeys: List<String> get() = CANONICAL_KEYS.filterNot { it in verifiedKeys }
        val releaseReady: Boolean get() = errors.isEmpty() && missingKeys.isEmpty()
    }

    /** Source review is not proof of bundled art. Recompile production source and
     * compare every shipped pack/index byte; count only the exact reviewed drawing.
     * This read-only check never publishes or promotes artwork. */
    fun runtimeCoverage(edition: LoadedEdition): RuntimeCoverage {
        val production = File(edition.repoRoot.canonicalFile, "catalogue-art/places/production")
        val pack = File(edition.repoRoot.canonicalFile, "composeApp/src/commonMain/composeResources/files/art")
        if (edition.artRoot.canonicalFile != File(edition.repoRoot, "catalogue-art").canonicalFile) {
            return RuntimeCoverage(emptySet(), listOf("Release coverage requires the canonical art root"))
        }
        return try {
            val files = production.walkTopDown().filter { it.isFile && it.extension.equals("svg", true) }.toList()
            val sources = files.associateBy { it.nameWithoutExtension }
            if (sources.size != files.size || files.any { it.canonicalFile != it.absoluteFile.normalize() }) {
                return RuntimeCoverage(emptySet(), listOf("Invalid or duplicate production SVG sources"))
            }
            val indexFile = File(pack, PlaceArtPackIndex.INDEX_FILE_NAME)
            val index = PlaceArtPackIndex.decode(indexFile.readBytes())
            val compiled = PlaceArtPack.write(sources.map { (key, file) ->
                PlaceArtAuthoring.parse(key, file.readText(Charsets.UTF_8))
            })
            val expectedNames = compiled.chunks.map { it.fileName }.toSet() + PlaceArtPackIndex.INDEX_FILE_NAME
            val actualNames = pack.listFiles()?.filter { it.isFile }?.map { it.name }?.toSet().orEmpty()
            if (actualNames != expectedNames || !compiled.indexBytes.contentEquals(indexFile.readBytes()) ||
                compiled.chunks.any { !it.bytes.contentEquals(File(pack, it.fileName).readBytes()) }) {
                return RuntimeCoverage(emptySet(), listOf("Bundled place-art pack/index does not match canonical production SVGs"))
            }
            // Same lookup precedence as the runtime store, including the historic Taj Mahal alias.
            fun packedKey(key: String): String? {
                if (index.entryFor(key) != null) return key
                if (key == "sight-taj-mahal") return listOf("unesco-0252", "unesco-252").firstOrNull { index.entryFor(it) != null }
                if (!key.startsWith("unesco-")) return null
                val padded = "unesco-" + key.removePrefix("unesco-").padStart(4, '0')
                return padded.takeIf { index.entryFor(it) != null }
            }
            val verified = CANONICAL_KEYS.filterTo(linkedSetOf()) { key ->
                val packed = packedKey(key) ?: return@filterTo false
                val source = sources[packed] ?: return@filterTo false
                val shard = edition.findShardForArtKey(key) ?: return@filterTo false
                val reviewed = edition.svgFile(shard, key)
                reviewed.isFile && source.readBytes().contentEquals(reviewed.readBytes())
            }
            RuntimeCoverage(verified, emptyList())
        } catch (_: Exception) {
            RuntimeCoverage(emptySet(), listOf("Missing or malformed bundled production place-art source or pack"))
        }
    }

}
