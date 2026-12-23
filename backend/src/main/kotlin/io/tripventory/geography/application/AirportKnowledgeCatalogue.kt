package io.tripventory.geography.application

import io.tripventory.shared.resources.Utf8Properties
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Value type of an Airport Knowledge fact code (TRAVEL_INTELLIGENCE, Airport Knowledge Engine). */
enum class AirportFactType { YES_NO, MINUTES_CONNECTION, LOUNGE_COUNT, RAIL_MINUTES, LOCALIZED_KEY }

enum class AirportFactCode(val type: AirportFactType) {
    AIRSIDE_TRANSFER(AirportFactType.YES_NO),
    TRANSIT_VISA_REQUIRED(AirportFactType.YES_NO),
    MIN_CONNECTION_MIN(AirportFactType.MINUTES_CONNECTION),
    AIRSIDE_SLEEP_AREA(AirportFactType.YES_NO),
    AIRSIDE_TRANSIT_HOTEL(AirportFactType.YES_NO),
    AIRSIDE_SHOWERS(AirportFactType.YES_NO),
    OPEN_24H(AirportFactType.YES_NO),
    AIRSIDE_LOUNGES(AirportFactType.LOUNGE_COUNT),
    PAY_PER_USE_LOUNGE(AirportFactType.YES_NO),
    CITY_RAIL_LINK(AirportFactType.YES_NO),
    CITY_RAIL_MIN(AirportFactType.RAIL_MINUTES),
    OBSERVATION_DECK(AirportFactType.YES_NO),
    ARCHITECTURE(AirportFactType.LOCALIZED_KEY),
    SIGNATURE_AMENITY(AirportFactType.LOCALIZED_KEY),
    FREE_WIFI(AirportFactType.YES_NO),
    WATER_REFILL(AirportFactType.YES_NO),
}

/** One verified fact row. [value] is `YES`/`NO`, an integer as text, or a localized key. */
data class AirportFactRecord(
    val iata: String,
    val code: AirportFactCode,
    val value: String,
    val sourceUrl: String,
    val verifiedOn: LocalDate,
    val localizedValues: Map<String, String> = emptyMap(),
)

/**
 * A packaged-content failure: a missing or invalid shipped file. Immutable for the life of the build, so it is safe to
 * cache. Runtime errors (for example a database failure during the ACTIVE check) are not this type and are never cached.
 */
class AirportKnowledgeContentException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** One TSV shard, named by its file name without the `.tsv` extension. */
data class AirportKnowledgeShard(val name: String, val text: String)

/**
 * The strict, read-only Airport Knowledge fact store. A missing `(iata, fact)` row is the unknown state.
 * [parse] fails on the first invalid row, so a broken shard never reaches the API.
 */
class AirportKnowledgeCatalogue private constructor(
    private val factsByIata: Map<String, Map<AirportFactCode, AirportFactRecord>>,
) {
    internal val recordedIataCodes: Set<String> get() = factsByIata.keys

    /** The recorded facts of an airport, in fact-code order. Empty when nothing is recorded. */
    fun factsOf(iata: String): List<AirportFactRecord> =
        factsByIata[iata].orEmpty().values.sortedBy { it.code.ordinal }

    companion object {
        const val HEADER = "iata\tfact\tvalue\tsource\tverified_on"
        const val MAX_SHARD_BYTES = 512 * 1024

        private val IATA = Regex("[A-Z0-9]{3}")
        private val LOCALIZED_KEY = Regex("[A-Za-z0-9._-]+")
        private fun validSource(source: String): Boolean = runCatching { URI(source) }
            .getOrNull()?.let { it.scheme == "https" && !it.host.isNullOrBlank() && it.rawUserInfo == null } == true
        private val PLAIN_INTEGER = Regex("0|[1-9][0-9]*")

        val SHIPPED_SHARDS = listOf("anchors", "top-001-050", "top-051-100", "top-101-200")
        val SHIPPED_LOCALES = listOf("de", "en", "es", "fr", "it", "pl", "pt")

        /**
         * Parses every shard in file-name order.
         * @param isActiveIata true when the code resolves to an ACTIVE airport.
         * @param hasLocalizedKey true when the key exists in every locale file of the shard.
         * @param today the request date; a verified_on after it is rejected.
         */
        fun parse(
            shards: List<AirportKnowledgeShard>,
            isActiveIata: (String) -> Boolean,
            hasLocalizedKey: (shard: String, key: String) -> Boolean,
            today: LocalDate,
            localizedValues: (shard: String, key: String) -> Map<String, String> = { _, _ -> emptyMap() },
        ): AirportKnowledgeCatalogue {
            val factsByIata = LinkedHashMap<String, MutableMap<AirportFactCode, AirportFactRecord>>()
            for (shard in shards.sortedBy { it.name }) {
                require(shard.text.toByteArray(Charsets.UTF_8).size <= MAX_SHARD_BYTES) {
                    "${shard.name}.tsv exceeds 512 KB"
                }
                val lines = shard.text.removePrefix("\uFEFF").split('\n').map { it.removeSuffix("\r") }
                require(lines.firstOrNull() == HEADER) { "${shard.name}.tsv header must be exactly: $HEADER" }
                lines.forEachIndexed { index, line ->
                    if (index == 0 || line.isEmpty()) return@forEachIndexed
                    val where = "${shard.name}.tsv line ${index + 1}"
                    val columns = line.split('\t')
                    require(columns.size == 5) { "$where: expected 5 tab-separated columns" }
                    val (iata, factName, value, source, verified) = columns

                    require(IATA.matches(iata)) { "$where: bad IATA code '$iata'" }
                    require(isActiveIata(iata)) { "$where: $iata resolves to no ACTIVE airport" }
                    val code = requireNotNull(AirportFactCode.entries.firstOrNull { it.name == factName }) {
                        "$where: unknown fact '$factName'"
                    }
                    validateValue(code, value, shard.name, hasLocalizedKey, where)
                    require(validSource(source)) { "$where: source must be an https URL with a host and without user info" }
                    val verifiedOn = try {
                        LocalDate.parse(verified)
                    } catch (e: DateTimeParseException) {
                        throw IllegalArgumentException("$where: verified_on must be yyyy-MM-dd", e)
                    }
                    require(!verifiedOn.isAfter(today)) { "$where: verified_on $verifiedOn is after $today" }

                    val facts = factsByIata.getOrPut(iata) { LinkedHashMap() }
                    require(code !in facts) { "$where: duplicate $iata $factName" }
                    facts[code] = AirportFactRecord(
                        iata, code, value, source, verifiedOn,
                        if (code.type == AirportFactType.LOCALIZED_KEY) localizedValues(shard.name, value) else emptyMap(),
                    )
                }
            }
            return AirportKnowledgeCatalogue(factsByIata)
        }

        private fun validateValue(
            code: AirportFactCode,
            value: String,
            shard: String,
            hasLocalizedKey: (String, String) -> Boolean,
            where: String,
        ) {
            when (code.type) {
                AirportFactType.YES_NO -> require(value == "YES" || value == "NO") { "$where: ${code.name} takes YES or NO" }
                AirportFactType.MINUTES_CONNECTION -> requireIntIn(value, 10..360, code, where)
                AirportFactType.LOUNGE_COUNT -> requireIntIn(value, 0..200, code, where)
                AirportFactType.RAIL_MINUTES -> requireIntIn(value, 1..240, code, where)
                AirportFactType.LOCALIZED_KEY -> {
                    require(LOCALIZED_KEY.matches(value)) { "$where: ${code.name} needs a localized key" }
                    require(hasLocalizedKey(shard, value)) { "$where: missing locale key '$value' in every locale" }
                }
            }
        }

        /**
         * Loads the shipped shards through [read] (resource path to text, null when absent). A broken shipped file fails
         * with [AirportKnowledgeContentException] (a server fault). Any other exception, such as a database error from
         * [isActiveIata], propagates unchanged.
         */
        fun loadShipped(read: (String) -> String?, isActiveIata: (String) -> Boolean, today: LocalDate): AirportKnowledgeCatalogue {
            // A failure from the ACTIVE check is a runtime error (for example a database failure), not packaged content:
            // it is rethrown unchanged so the cache does not keep it.
            var activeFailure: Throwable? = null
            val checkActive: (String) -> Boolean = { iata ->
                try {
                    isActiveIata(iata)
                } catch (e: Throwable) {
                    activeFailure = e
                    throw e
                }
            }
            return try {
                fun text(path: String): String = read(path) ?: throw AirportKnowledgeContentException("Missing $path")
                val localesByShard = SHIPPED_SHARDS.associateWith { shard ->
                    SHIPPED_LOCALES.associateWith { locale ->
                        Utf8Properties.parseStrict(text("catalogue/airport-knowledge-i18n/$shard/$locale.properties"))
                    }.also { locales -> requireLocaleParity(shard, locales.mapValues { it.value.keys }) }
                }
                parse(
                    shards = SHIPPED_SHARDS.map { AirportKnowledgeShard(it, text("catalogue/airport-knowledge/$it.tsv")) },
                    isActiveIata = checkActive,
                    hasLocalizedKey = { shard, key -> localesByShard[shard]?.values?.all { !it[key].isNullOrBlank() } == true },
                    today = today,
                    localizedValues = { shard, key ->
                        localesByShard.getValue(shard).mapValues { (_, translations) -> translations.getValue(key) }
                    },
                )
            } catch (e: IllegalArgumentException) {
                if (e === activeFailure) throw e
                throw AirportKnowledgeContentException("Airport Knowledge catalogue is invalid: ${e.message}", e)
            }
        }

        /** Locale files of one shard must carry the same key set; returns that set. */
        fun requireLocaleParity(shard: String, keysByLocale: Map<String, Set<String>>): Set<String> {
            val reference = requireNotNull(keysByLocale["en"]) { "$shard: en.properties is missing" }
            keysByLocale.forEach { (locale, keys) ->
                require(keys == reference) { "$shard: $locale.properties keys differ from en.properties" }
            }
            return reference
        }

        private fun requireIntIn(value: String, range: IntRange, code: AirportFactCode, where: String) {
            val number = if (value.matches(PLAIN_INTEGER)) value.toIntOrNull() else null
            require(number != null && number in range) {
                "$where: ${code.name} must be an integer ${range.first}..${range.last}"
            }
        }
    }
}
