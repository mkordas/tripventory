package io.tripventory.experience.application

import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceReliability
import io.tripventory.shared.api.FactorPolarity
import io.tripventory.shared.api.FactorSeverity
import io.tripventory.shared.api.MonthRangeDto
import io.tripventory.shared.api.VisitTimeOfDay
import io.tripventory.shared.experience.MonthWindow
import io.tripventory.shared.resources.Utf8Properties
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

/** Parsed core visit profile row from `catalogue/experience/<shard>.tsv`. */
data class ExperienceProfileRecord(
    val placeKey: String,
    val shard: String,
    val bestMonths: List<MonthRangeDto>,
    val avoidMonths: List<MonthRangeDto>,
    val bestTimeOfDay: VisitTimeOfDay?,
    val typicalDuration: DurationRangeDto?,
    val reliability: ExperienceReliability?,
    val detourWorthiness: DetourWorthiness?,
    val signatureExperienceKey: String?,
    val proTipKey: String?,
    val bestViewpointKey: String?,
    val sourceUrls: List<String>,
    val verifiedOn: LocalDate,
)

/** Parsed factor row from `catalogue/experience-factors/<shard>.tsv`. */
data class ExperienceFactorRecord(
    val placeKey: String,
    val shard: String,
    val code: ExperienceFactorCode,
    val polarity: FactorPolarity,
    val severity: FactorSeverity,
    val detailKey: String?,
    val sourceUrls: List<String>,
    val verifiedOn: LocalDate,
)

/** Packaged-content error for invalid or missing shipped Experience Intelligence files. */
class ExperienceContentException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** One raw shard bundle containing profile TSV, optional factor TSV, and 7-locale message packs. */
data class ExperienceShardInput(
    val name: String,
    val profilesTsv: String,
    val factorsTsv: String,
    val locales: Map<String, Map<String, String>>,
)

/**
 * Strict read-only Place Experience Intelligence catalogue.
 * Empty cells stay null (unknown, never defaulted). [parse] fails immediately on any malformed row,
 * overlapping month range, missing locale key, duplicate identity/key, or oversized shard.
 */
class ExperienceCatalogue private constructor(
    private val profilesByKey: Map<String, ExperienceProfileRecord>,
    private val factorsByKey: Map<String, Map<ExperienceFactorCode, ExperienceFactorRecord>>,
    private val localesByShard: Map<String, Map<String, Map<String, String>>>,
) {
    internal val recordedPlaceKeys: Set<String>
        get() = profilesByKey.keys + factorsByKey.keys

    fun profileOf(placeKey: String): ExperienceProfileRecord? = profilesByKey[placeKey]

    fun factorsOf(placeKey: String): List<ExperienceFactorRecord> =
        factorsByKey[placeKey].orEmpty().values.sortedBy { it.code.ordinal }

    /** Resolves [key] in [shard] for [languageTag] with fallback to English; null if key is null or absent. */
    fun localizedText(shard: String, key: String?, languageTag: String): String? {
        if (key == null) return null
        val shardLocales = localesByShard[shard] ?: return null
        val base = languageTag.substringBefore('-').substringBefore('_').lowercase()
        return shardLocales[base]?.get(key) ?: shardLocales["en"]?.get(key)
    }

    companion object {
        const val PROFILE_HEADER =
            "place_key\tbest_months\tavoid_months\tbest_time_of_day\ttypical_duration_min\t" +
                "reliability\tdetour_worthiness\tsignature_experience\tpro_tip\tbest_viewpoint\tsource\tverified_on"
        const val FACTOR_HEADER =
            "place_key\tfactor\tpolarity\tseverity\tdetail_key\tsource\tverified_on"
        const val IDENTITIES_HEADER = "place_key\tgeo_entity_id"
        const val MAX_SHARD_BYTES = 512 * 1024
        const val MAX_TEXT_CODE_POINTS = 140
        const val PROFILE_FRESHNESS_MONTHS = 36L

        val SHIPPED_SHARDS = listOf("anchors")
        val SHIPPED_LOCALES = listOf("de", "en", "es", "fr", "it", "pl", "pt")

        val PLACE_KEY_REGEX = Regex("(curated|unesco|sight):[a-z0-9]+(?:-[a-z0-9]+)*")
        private val LOCALIZED_KEY_REGEX = Regex("[A-Za-z0-9._-]+")
        private val DURATION_REGEX = Regex("^([1-9][0-9]*)-([1-9][0-9]*)$")

        private fun validSource(url: String): Boolean = runCatching { URI(url) }
            .getOrNull()?.let { it.scheme == "https" && !it.host.isNullOrBlank() && it.rawUserInfo == null } == true

        /** Parses and strictly validates `catalogue/experience-identities.tsv` (`place_key -> UUID`, 1:1). */
        fun parseBindings(text: String): Map<String, UUID> {
            val lines = text.removePrefix("\uFEFF").split('\n').map { it.removeSuffix("\r") }
            require(lines.firstOrNull() == IDENTITIES_HEADER) {
                "experience-identities.tsv header must be exactly: $IDENTITIES_HEADER"
            }
            val bindings = LinkedHashMap<String, UUID>()
            val seenIds = HashSet<UUID>()
            lines.forEachIndexed { index, line ->
                if (index == 0 || line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val where = "experience-identities.tsv line ${index + 1}"
                val cols = line.split('\t')
                require(cols.size == 2) { "$where: expected 2 tab-separated columns" }
                val (key, rawId) = cols
                require(PLACE_KEY_REGEX.matches(key)) { "$where: invalid place_key '$key'" }
                val uuid = try {
                    UUID.fromString(rawId)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException("$where: invalid UUID '$rawId'", e)
                }
                require(uuid.toString() == rawId) { "$where: expected canonical lowercase UUID '$rawId'" }
                require(bindings.putIfAbsent(key, uuid) == null) { "$where: duplicate place_key '$key'" }
                require(seenIds.add(uuid)) { "$where: duplicate geo_entity_id '$rawId'" }
            }
            return bindings
        }

        /** Parses and strictly validates all shards in file-name order. */
        fun parse(
            shards: List<ExperienceShardInput>,
            isKnownPlaceKey: (String) -> Boolean,
            today: LocalDate,
        ): ExperienceCatalogue {
            val profilesByKey = LinkedHashMap<String, ExperienceProfileRecord>()
            val factorsByKey = LinkedHashMap<String, MutableMap<ExperienceFactorCode, ExperienceFactorRecord>>()
            val localesByShard = LinkedHashMap<String, Map<String, Map<String, String>>>()
            val keyOwners = HashMap<String, String>()

            for (shard in shards.sortedBy { it.name }) {
                val enKeys = requireLocaleParityAndCaps(shard.name, shard.locales)
                for (key in enKeys) {
                    val prev = keyOwners.put(key, shard.name)
                    require(prev == null) { "Localized key '$key' defined in both '$prev' and '${shard.name}'" }
                }
                localesByShard[shard.name] = shard.locales

                val beforeProfiles = profilesByKey.keys.toSet()
                val beforeFactors = factorsByKey.mapValues { it.value.keys.toSet() }
                parseProfilesShard(shard, enKeys, isKnownPlaceKey, today, profilesByKey)
                parseFactorsShard(shard, enKeys, isKnownPlaceKey, today, factorsByKey)
                val usedKeys = HashSet<String>()
                profilesByKey.forEach { (pk, rec) ->
                    if (pk !in beforeProfiles) {
                        rec.signatureExperienceKey?.let(usedKeys::add)
                        rec.proTipKey?.let(usedKeys::add)
                        rec.bestViewpointKey?.let(usedKeys::add)
                    }
                }
                factorsByKey.forEach { (pk, map) ->
                    val prev = beforeFactors[pk].orEmpty()
                    map.forEach { (code, rec) ->
                        if (code !in prev) rec.detailKey?.let(usedKeys::add)
                    }
                }
                val orphans = enKeys - usedKeys
                require(orphans.isEmpty()) { "${shard.name}: orphan locale keys ${orphans.sorted()}" }
            }
            return ExperienceCatalogue(profilesByKey, factorsByKey, localesByShard)
        }

        private fun requireLocaleParityAndCaps(shard: String, locales: Map<String, Map<String, String>>): Set<String> {
            val reference = requireNotNull(locales["en"]) { "$shard: en.properties is missing" }
            val expectedLocales = SHIPPED_LOCALES.toSet()
            require(locales.keys == expectedLocales) { "$shard: locale set ${locales.keys} must equal $expectedLocales" }
            for ((locale, entries) in locales) {
                require(entries.keys == reference.keys) { "$shard: $locale.properties keys differ from en.properties" }
                for ((key, value) in entries) {
                    require(value.isNotBlank()) { "$shard/$locale.properties: empty value for '$key'" }
                    require(value.codePointCount(0, value.length) <= MAX_TEXT_CODE_POINTS) {
                        "$shard/$locale.properties: '$key' exceeds $MAX_TEXT_CODE_POINTS characters"
                    }
                }
            }
            return reference.keys
        }

        private fun parseProfilesShard(
            shard: ExperienceShardInput,
            enKeys: Set<String>,
            isKnownPlaceKey: (String) -> Boolean,
            today: LocalDate,
            out: MutableMap<String, ExperienceProfileRecord>,
        ) {
            require(shard.profilesTsv.toByteArray(Charsets.UTF_8).size <= MAX_SHARD_BYTES) {
                "experience/${shard.name}.tsv exceeds 512 KB"
            }
            val lines = shard.profilesTsv.removePrefix("\uFEFF").split('\n').map { it.removeSuffix("\r") }
            require(lines.firstOrNull() == PROFILE_HEADER) {
                "experience/${shard.name}.tsv header must be exactly: $PROFILE_HEADER"
            }
            lines.forEachIndexed { index, line ->
                if (index == 0 || line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val where = "experience/${shard.name}.tsv line ${index + 1}"
                val cols = line.split('\t')
                require(cols.size == 12) { "$where: expected 12 tab-separated columns" }
                val placeKey = cols[0]
                require(PLACE_KEY_REGEX.matches(placeKey)) { "$where: invalid place_key '$placeKey'" }
                require(isKnownPlaceKey(placeKey)) { "$where: unknown place_key '$placeKey'" }
                require(placeKey !in out) { "$where: duplicate profile for '$placeKey'" }

                val bestMonths = MonthWindow.parseRanges(cols[1])
                val avoidMonths = MonthWindow.parseRanges(cols[2])
                require((MonthWindow.toBitmask(bestMonths) and MonthWindow.toBitmask(avoidMonths)) == 0) {
                    "$where: best_months and avoid_months overlap for '$placeKey'"
                }
                val bestTime = cols[3].takeIf { it.isNotEmpty() }?.let { raw ->
                    VisitTimeOfDay.entries.firstOrNull { it.name == raw }
                        ?: throw IllegalArgumentException("$where: unknown best_time_of_day '$raw'")
                }
                val duration = cols[4].takeIf { it.isNotEmpty() }?.let { raw ->
                    val m = DURATION_REGEX.matchEntire(raw)
                        ?: throw IllegalArgumentException("$where: invalid typical_duration_min '$raw'")
                    DurationRangeDto(m.groupValues[1].toInt(), m.groupValues[2].toInt())
                }
                val reliability = cols[5].takeIf { it.isNotEmpty() }?.let { raw ->
                    ExperienceReliability.entries.firstOrNull { it.name == raw }
                        ?: throw IllegalArgumentException("$where: unknown reliability '$raw'")
                }
                val detour = cols[6].takeIf { it.isNotEmpty() }?.let { raw ->
                    DetourWorthiness.entries.firstOrNull { it.name == raw }
                        ?: throw IllegalArgumentException("$where: unknown detour_worthiness '$raw'")
                }
                val signatureKey = validateLocalizedKey(cols[7], enKeys, where, "signature_experience")
                val proTipKey = validateLocalizedKey(cols[8], enKeys, where, "pro_tip")
                val viewpointKey = validateLocalizedKey(cols[9], enKeys, where, "best_viewpoint")

                val hasAnyField = bestMonths.isNotEmpty() || avoidMonths.isNotEmpty() || bestTime != null ||
                    duration != null || reliability != null || detour != null ||
                    signatureKey != null || proTipKey != null || viewpointKey != null
                require(hasAnyField) { "$where: profile row for '$placeKey' has no populated fields" }

                val sources = parseSources(cols[10], where)
                val verifiedOn = parseVerifiedOn(cols[11], today, where)

                out[placeKey] = ExperienceProfileRecord(
                    placeKey = placeKey,
                    shard = shard.name,
                    bestMonths = bestMonths,
                    avoidMonths = avoidMonths,
                    bestTimeOfDay = bestTime,
                    typicalDuration = duration,
                    reliability = reliability,
                    detourWorthiness = detour,
                    signatureExperienceKey = signatureKey,
                    proTipKey = proTipKey,
                    bestViewpointKey = viewpointKey,
                    sourceUrls = sources,
                    verifiedOn = verifiedOn,
                )
            }
        }

        private fun parseFactorsShard(
            shard: ExperienceShardInput,
            enKeys: Set<String>,
            isKnownPlaceKey: (String) -> Boolean,
            today: LocalDate,
            out: MutableMap<String, MutableMap<ExperienceFactorCode, ExperienceFactorRecord>>,
        ) {
            require(shard.factorsTsv.toByteArray(Charsets.UTF_8).size <= MAX_SHARD_BYTES) {
                "experience-factors/${shard.name}.tsv exceeds 512 KB"
            }
            val lines = shard.factorsTsv.removePrefix("\uFEFF").split('\n').map { it.removeSuffix("\r") }
            require(lines.firstOrNull() == FACTOR_HEADER) {
                "experience-factors/${shard.name}.tsv header must be exactly: $FACTOR_HEADER"
            }
            lines.forEachIndexed { index, line ->
                if (index == 0 || line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val where = "experience-factors/${shard.name}.tsv line ${index + 1}"
                val cols = line.split('\t')
                require(cols.size == 7) { "$where: expected 7 tab-separated columns" }
                val placeKey = cols[0]
                require(PLACE_KEY_REGEX.matches(placeKey)) { "$where: invalid place_key '$placeKey'" }
                require(isKnownPlaceKey(placeKey)) { "$where: unknown place_key '$placeKey'" }
                val code = ExperienceFactorCode.entries.firstOrNull { it.name == cols[1] }
                    ?: throw IllegalArgumentException("$where: unknown factor '${cols[1]}'")
                val polarity = FactorPolarity.entries.firstOrNull { it.name == cols[2] }
                    ?: throw IllegalArgumentException("$where: unknown polarity '${cols[2]}'")
                val severity = FactorSeverity.entries.firstOrNull { it.name == cols[3] }
                    ?: throw IllegalArgumentException("$where: unknown severity '${cols[3]}'")
                val detailKey = validateLocalizedKey(cols[4], enKeys, where, "detail_key")
                val sources = parseSources(cols[5], where)
                val verifiedOn = parseVerifiedOn(cols[6], today, where)

                val bucket = out.getOrPut(placeKey) { LinkedHashMap() }
                require(code !in bucket) { "$where: duplicate factor $code for '$placeKey'" }
                bucket[code] = ExperienceFactorRecord(
                    placeKey = placeKey,
                    shard = shard.name,
                    code = code,
                    polarity = polarity,
                    severity = severity,
                    detailKey = detailKey,
                    sourceUrls = sources,
                    verifiedOn = verifiedOn,
                )
            }
        }

        private fun validateLocalizedKey(raw: String, enKeys: Set<String>, where: String, column: String): String? {
            if (raw.isEmpty()) return null
            require(LOCALIZED_KEY_REGEX.matches(raw)) { "$where: invalid $column key '$raw'" }
            require(raw in enKeys) { "$where: missing locale key '$raw' in shard" }
            return raw
        }

        private fun parseSources(raw: String, where: String): List<String> {
            require(raw.isNotBlank()) { "$where: source is required" }
            val urls = raw.split('|')
            require(urls.all(::validSource)) { "$where: sources must be |-separated https URLs with a host and no user info" }
            return urls.distinct()
        }

        private fun parseVerifiedOn(raw: String, today: LocalDate, where: String): LocalDate {
            val date = try {
                LocalDate.parse(raw)
            } catch (e: DateTimeParseException) {
                throw IllegalArgumentException("$where: verified_on must be yyyy-MM-dd", e)
            }
            require(!date.isAfter(today)) { "$where: verified_on $date is after $today" }
            return date
        }

        /** Loads all shipped shards via [read] (classpath resource path -> text, null when absent). */
        fun loadShipped(
            read: (String) -> String?,
            isKnownPlaceKey: (String) -> Boolean,
            today: LocalDate,
            shards: List<String> = SHIPPED_SHARDS,
        ): ExperienceCatalogue {
            val orderedShards = shards.distinct().sorted()
            if (orderedShards.isEmpty() || "anchors" !in orderedShards) {
                throw ExperienceContentException("Missing anchors shard")
            }
            var keyCheckFailure: Throwable? = null
            val checkedKey: (String) -> Boolean = { key ->
                try {
                    isKnownPlaceKey(key)
                } catch (e: Throwable) {
                    keyCheckFailure = e
                    throw e
                }
            }
            return try {
                fun text(path: String): String = read(path) ?: throw ExperienceContentException("Missing $path")
                val inputs = orderedShards.map { shard ->
                    val profilesRaw = read("catalogue/experience/$shard.tsv")
                    val factorsRaw = read("catalogue/experience-factors/$shard.tsv")
                    if (profilesRaw == null && factorsRaw == null) {
                        throw ExperienceContentException("Missing catalogue/experience/$shard.tsv")
                    }
                    val locales = SHIPPED_LOCALES.associateWith { locale ->
                        Utf8Properties.parseStrict(text("catalogue/experience-i18n/$shard/$locale.properties"))
                    }
                    ExperienceShardInput(
                        name = shard,
                        profilesTsv = profilesRaw ?: PROFILE_HEADER,
                        factorsTsv = factorsRaw ?: FACTOR_HEADER,
                        locales = locales,
                    )
                }
                parse(inputs, checkedKey, today)
            } catch (e: IllegalArgumentException) {
                if (e === keyCheckFailure) throw e
                throw ExperienceContentException("Experience Intelligence catalogue is invalid: ${e.message}", e)
            }
        }
    }
}
