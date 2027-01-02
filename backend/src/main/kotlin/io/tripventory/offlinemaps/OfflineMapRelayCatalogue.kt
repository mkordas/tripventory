package io.tripventory.offlinemaps

import org.springframework.core.io.ClassPathResource
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal const val OFFLINE_MAP_RELAY_PATH = "/api/v1/offline-maps/countries"
internal const val OFFLINE_MAP_MAX_RANGE = 3 * 1024 * 1024
private const val MAX_INDEX_BYTES = 2 * 1024 * 1024
private const val MAX_PACK_BYTES = 64L * 1024 * 1024 - 1
private const val MAX_EDITION_BYTES = 6_000_000_000L
private val country = Regex("[A-Z][A-Z_]{1,39}")
private val edition = Regex("20[0-9]{6}")
private val digest = Regex("[a-f0-9]{64}")

internal data class ApprovedCountryPack(val edition: String, val key: String, val bytes: Long) {
    init { require(edition.matches(Regex("20[0-9]{6}")) && country.matches(key) && bytes in 10L..MAX_PACK_BYTES) }
}

internal class OfflineMapRelayCatalogue private constructor(
    private val packs: Map<Pair<String, String>, ApprovedCountryPack>,
) {
    fun find(edition: String, key: String): ApprovedCountryPack? = packs[edition to key]

    companion object {
        private val mapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build()

        fun disabled() = OfflineMapRelayCatalogue(emptyMap())

        /** Country identity comes from the canonical outline generator, not the reviewed index itself. */
        fun bundledCountryKeys(): Set<String> = ClassPathResource("offline-maps/current/country-keys.txt")
            .inputStream.use { decodeCountryKeys(it.readNBytes(16 * 1024 + 1)) }

        fun decodeCountryKeys(bytes: ByteArray): Set<String> {
            require(bytes.size in 1..16 * 1024)
            val lines = bytes.decodeToString(throwOnInvalidSequence = true).removeSuffix("\n").split('\n')
            require(lines.size == 254 && lines.all(country::matches))
            val keys = lines.toSet()
            require(keys.size == 254)
            return keys
        }

        /** The only live input is the exact bundled Compose index. Retained editions are separately reviewed resources. */
        fun bundled(): OfflineMapRelayCatalogue {
            val current = ClassPathResource("offline-maps/current/offline_countries.json")
            val archived = PathMatchingResourcePatternResolver().getResources("classpath*:offline-maps/archived/*.json")
            require(archived.size <= 8) { "Too many retained offline map editions" }
            val indexes = listOf(null to current.inputStream.use { it.readNBytes(MAX_INDEX_BYTES + 1) }) +
                archived.map { resource ->
                    checkNotNull(resource.filename).removeSuffix(".json") to
                        resource.inputStream.use { it.readNBytes(MAX_INDEX_BYTES + 1) }
                }
            return decode(indexes, bundledCountryKeys())
        }

        /** Archive entry name is its exact edition. Conflicting content for one edition invalidates the entire relay. */
        fun decode(indexes: List<Pair<String?, ByteArray>>, requiredCountries: Set<String>): OfflineMapRelayCatalogue {
            require(requiredCountries.size in 1..254 && requiredCountries.all(country::matches))
            val result = mutableMapOf<Pair<String, String>, ApprovedCountryPack>()
            val editions = mutableMapOf<String, String>()
            for ((archive, bytes) in indexes) {
                require(bytes.size in 1..MAX_INDEX_BYTES)
                val root = mapper.readTree(bytes)
                require(root.isObject)
                val hosting = root.path("hosting")
                // Existing empty/GCS current index never enables the GitHub relay.
                if (hosting.asText() != "github-release-proxy") {
                    require(archive == null)
                    require(hosting.isMissingNode || hosting.isNull || hosting.asText() == "gcs")
                    continue
                }
                require(root.path("approvedBucket").isNull)
                val base = root.path("baseUrl").asText()
                val date = base.substringAfterLast('/')
                require(edition.matches(date) && LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE).format(DateTimeFormatter.BASIC_ISO_DATE) == date)
                require(base == "https://tripventory.app$OFFLINE_MAP_RELAY_PATH/$date")
                require(archive == null || archive == date)
                val identity = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
                val previous = editions.putIfAbsent(date, identity)
                require(previous == null || previous == identity) { "Conflicting reviewed offline map edition" }
                if (previous != null) continue
                val entries = root.path("countries")
                require(entries.isObject && entries.properties().map { it.key }.toSet() == requiredCountries)
                var total = 0L
                for ((key, entry) in entries.properties()) {
                    require(country.matches(key) && entry.isObject && entry.path("edition").asText() == date)
                    val head = entry.path("head").boundedLong(9, 2L * 1024 * 1024)
                    val packBytes = entry.path("packBytes").boundedLong(head + 1, MAX_PACK_BYTES)
                    require(digest.matches(entry.path("headSha256").asText()) && digest.matches(entry.path("packSha256").asText()))
                    val levels = entry.path("levels")
                    require(levels.isArray && levels.size() in 1..11)
                    var expected = head
                    var tiles = 0L
                    for (i in 0 until levels.size()) {
                        val level = levels.get(i)
                        require(level.isArray && level.size() == 3)
                        require(level.get(0).boundedLong(3, 13) == i + 3L)
                        val count = level.get(1).boundedLong(1, 2000)
                        tiles += count
                        require(tiles <= 2000)
                        expected += level.get(2).boundedLong(1, count * 2 * 1024 * 1024L)
                    }
                    require(expected == packBytes)
                    total += packBytes
                    require(total <= MAX_EDITION_BYTES)
                    result[date to key] = ApprovedCountryPack(date, key, packBytes)
                }
            }
            return OfflineMapRelayCatalogue(result.toMap())
        }

        private fun JsonNode.boundedLong(min: Long, max: Long): Long {
            require(isIntegralNumber && canConvertToLong())
            return asLong().also { require(it in min..max) }
        }
    }
}
