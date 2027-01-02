package io.tripventory.briefing

import io.tripventory.shared.api.AirportBriefingDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * Reads deterministically packaged Airport Briefing v1 shards from `catalogue/airport-briefing/`.
 * Never loads withheld identities or mixes details across mismatched physical airport UUIDs.
 */
@Component
class AirportBriefingCatalogueSource(
    private val readResource: (String) -> String? = ::defaultClasspathRead,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private data class ManifestEntry(val shard: String, val airportId: String)

    private data class LoadedManifest(
        val catalogueVersion: String,
        val entries: Map<String, ManifestEntry>,
    )

    private val manifest: LoadedManifest? by lazy {
        val raw = readResource("catalogue/airport-briefing/manifest.json") ?: return@lazy null
        val obj = json.parseToJsonElement(raw).jsonObject
        val version = obj["catalogueVersion"]?.jsonPrimitive?.content ?: return@lazy null
        val airportsObj = obj["airports"]?.jsonObject ?: return@lazy null
        val entries = linkedMapOf<String, ManifestEntry>()
        for ((iata, elem) in airportsObj) {
            val e = elem.jsonObject
            val shard = e["shard"]?.jsonPrimitive?.content ?: continue
            val aid = e["airportId"]?.jsonPrimitive?.content ?: continue
            entries[iata.uppercase()] = ManifestEntry(shard, aid)
        }
        LoadedManifest(version, entries)
    }

    private val shardCache = mutableMapOf<String, Map<String, AirportBriefingDto>>()

    fun catalogueVersion(): String? = manifest?.catalogueVersion

    fun allIataCodes(): Set<String> = manifest?.entries?.keys.orEmpty()

    fun airportIdFor(iata: String): UUID? =
        manifest?.entries?.get(iata.uppercase())?.airportId?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    /** Returns the detailed briefing only if its canonical physical [airportId] matches (when supplied). */
    fun briefingFor(iata: String, expectedAirportId: UUID? = null): AirportBriefingDto? {
        val key = iata.uppercase()
        val entry = manifest?.entries?.get(key) ?: return null
        if (expectedAirportId != null && !entry.airportId.equals(expectedAirportId.toString(), ignoreCase = true)) {
            return null
        }
        val shardMap = synchronized(shardCache) {
            shardCache.getOrPut(entry.shard) { loadShard(entry.shard) }
        }
        val dto = shardMap[key] ?: return null
        if (expectedAirportId != null && !dto.airportId.equals(expectedAirportId.toString(), ignoreCase = true)) {
            return null
        }
        return dto.copy(catalogueVersion = manifest?.catalogueVersion)
    }

    private fun loadShard(shardFile: String): Map<String, AirportBriefingDto> {
        val raw = readResource("catalogue/airport-briefing/$shardFile") ?: return emptyMap()
        val root = json.parseToJsonElement(raw).jsonObject
        val airportsObj = root["airports"] as? JsonObject ?: return emptyMap()
        val map = linkedMapOf<String, AirportBriefingDto>()
        for ((iata, elem) in airportsObj) {
            map[iata.uppercase()] = json.decodeFromJsonElement<AirportBriefingDto>(elem)
        }
        return map
    }

    companion object {
        private fun defaultClasspathRead(path: String): String? =
            AirportBriefingCatalogueSource::class.java.classLoader.getResourceAsStream(path)
                ?.use { String(it.readBytes(), Charsets.UTF_8) }
    }
}
