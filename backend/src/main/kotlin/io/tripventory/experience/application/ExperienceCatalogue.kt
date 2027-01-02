package io.tripventory.experience.application

import io.tripventory.shared.api.AlternativeReason
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceVariantKind
import io.tripventory.shared.api.ExperienceVariantLabel
import io.tripventory.shared.api.ExperienceReliability
import io.tripventory.shared.api.ExperienceMeasurementDto
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.FactorPolarity
import io.tripventory.shared.api.FactorSeverity
import io.tripventory.shared.api.MonthRangeDto
import io.tripventory.shared.api.VisitTimeOfDay
import io.tripventory.shared.api.acceptsMeasurement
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
    val verifiedOn: LocalDate?,
    val variantId: String? = null,
    val variantKind: ExperienceVariantKind? = null,
    val variantLabel: ExperienceVariantLabel? = null,
    val editorialDuration: DurationRangeDto? = null,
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
    val verifiedOn: LocalDate?,
    val factState: FactorFactState? = null,
    val measurement: ExperienceMeasurementDto? = null,
)

/** Parsed attraction-to-attraction alternative row. */
data class ExperienceAlternativeRecord(
    val placeKey: String,
    val shard: String,
    val alternativePlaceKey: String,
    val reason: AlternativeReason,
    val noteKey: String,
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
    val alternativesTsv: String = ExperienceCatalogue.ALTERNATIVE_HEADER,
)

/**
 * Strict read-only Place Experience Intelligence catalogue.
 * Empty cells stay null (unknown, never defaulted). [parse] fails immediately on any malformed row,
 * overlapping month range, missing locale key, duplicate identity/key, or oversized shard.
 */
class ExperienceCatalogue private constructor(
    private val profilesByKey: Map<String, ExperienceProfileRecord>,
    private val factorsByKey: Map<String, Map<ExperienceFactorCode, ExperienceFactorRecord>>,
    private val alternativesByPlace: Map<String, List<ExperienceAlternativeRecord>>,
    private val localesByShard: Map<String, Map<String, Map<String, String>>>,
) {
    internal val recordedPlaceKeys: Set<String>
        get() = (profilesByKey.keys + factorsByKey.keys + alternativesByPlace.keys +
            alternativesByPlace.values.flatMap { records -> records.map { it.alternativePlaceKey } })
            .map { it.substringBefore('#') }.toSet()

    fun profileOf(placeKey: String): ExperienceProfileRecord? = profilesByKey[placeKey]

    private val variantsByPlace = profilesByKey.values.filter { it.variantId != null }.groupBy { it.placeKey }

    fun variantsOf(placeKey: String): List<ExperienceProfileRecord> =
        variantsByPlace[placeKey].orEmpty().sortedBy { it.variantId }

    fun factorsOf(placeKey: String, variantId: String? = null): List<ExperienceFactorRecord> =
        factorsByKey[variantKey(placeKey, variantId)].orEmpty().values.sortedBy { it.code.ordinal }

    fun alternativesOf(placeKey: String): List<ExperienceAlternativeRecord> =
        alternativesByPlace[placeKey].orEmpty()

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
        const val EXTENDED_PROFILE_HEADER = "$PROFILE_HEADER\tvariant_id\tvariant_kind"
        const val LABELED_PROFILE_HEADER = "$EXTENDED_PROFILE_HEADER\tvariant_label"
        const val EDITORIAL_PROFILE_HEADER = "$LABELED_PROFILE_HEADER\teditorial_duration_min"
        const val FACTOR_HEADER =
            "place_key\tfactor\tpolarity\tseverity\tdetail_key\tsource\tverified_on"
        const val EXTENDED_FACTOR_HEADER = "$FACTOR_HEADER\tfact_state\tmeasurement"
        const val VARIANT_FACTOR_HEADER = "$EXTENDED_FACTOR_HEADER\tvariant_id"
        const val ALTERNATIVE_HEADER =
            "place_key\talternative_place_key\treason\tnote_key\tsource\tverified_on"
        const val IDENTITIES_HEADER = "place_key\tgeo_entity_id"
        const val MAX_SHARD_BYTES = 512 * 1024
        const val MAX_TEXT_CODE_POINTS = 140
        const val PROFILE_FRESHNESS_MONTHS = 12L
        const val ALTERNATIVE_FRESHNESS_MONTHS = 24L

        val SHIPPED_SHARDS = listOf("anchors")
        val SHIPPED_LOCALES = listOf("de", "en", "es", "fr", "it", "pl", "pt")

        val PLACE_KEY_REGEX = Regex("(curated|unesco|sight):[a-z0-9]+(?:-[a-z0-9]+)*")
        private fun variantKey(placeKey: String, variantId: String?): String =
            if (variantId == null) placeKey else "$placeKey#$variantId"

        private fun variantId(raw: String?, where: String): String? =
            raw?.takeIf { it.isNotEmpty() }?.also {
                require(it.matches(Regex("[a-z0-9]+(?:-[a-z0-9]+)*"))) { "$where: invalid variant id" }
            }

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
            val alternativesByPlace = LinkedHashMap<String, MutableList<ExperienceAlternativeRecord>>()
            val localesByShard = LinkedHashMap<String, Map<String, Map<String, String>>>()
            val keyOwners = HashMap<String, String>()
            val seenAlternativePairs = HashSet<Pair<String, String>>()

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
                parseAlternativesShard(
                    shard, enKeys, isKnownPlaceKey, today, alternativesByPlace, seenAlternativePairs, usedKeys,
                )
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
            require(factorsByKey.keys.filter { '#' in it }.all { it in profilesByKey }) { "Variant factor without matching variant profile" }
            return ExperienceCatalogue(profilesByKey, factorsByKey, alternativesByPlace, localesByShard)
        }

        private fun requireLocaleParityAndCaps(shard: String, locales: Map<String, Map<String, String>>): Set<String> {
            if (locales.isEmpty()) return emptySet() // Structured-only shards need no localized files.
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
            val editorial = lines.firstOrNull() == EDITORIAL_PROFILE_HEADER
            val labeled = editorial || lines.firstOrNull() == LABELED_PROFILE_HEADER
            val extended = labeled || lines.firstOrNull() == EXTENDED_PROFILE_HEADER
            require(extended || lines.firstOrNull() == PROFILE_HEADER) {
                "experience/${shard.name}.tsv header must be exactly: $PROFILE_HEADER"
            }
            lines.forEachIndexed { index, line ->
                if (index == 0 || line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val where = "experience/${shard.name}.tsv line ${index + 1}"
                val cols = line.split('\t')
                require(cols.size == if (editorial) 16 else if (labeled) 15 else if (extended) 14 else 12) { "$where: incorrect number of profile columns" }
                val placeKey = cols[0]
                require(PLACE_KEY_REGEX.matches(placeKey)) { "$where: invalid place_key '$placeKey'" }
                require(isKnownPlaceKey(placeKey)) { "$where: unknown place_key '$placeKey'" }
                val variantId = variantId(cols.getOrNull(12), where)
                val variantKind = cols.getOrNull(13)?.takeIf { it.isNotEmpty() }?.let { raw ->
                    ExperienceVariantKind.entries.firstOrNull { it.name == raw }
                        ?: throw IllegalArgumentException("$where: unknown variant kind")
                }
                require((variantId == null) == (variantKind == null)) { "$where: variant id and kind must appear together" }
                val variantLabel = cols.getOrNull(14)?.takeIf { it.isNotEmpty() }?.let { raw ->
                    ExperienceVariantLabel.entries.firstOrNull { it.name == raw }
                        ?: throw IllegalArgumentException("$where: unknown variant label")
                }
                require(variantLabel == null || variantId != null) { "$where: variant label requires a variant" }
                val storageKey = variantKey(placeKey, variantId)
                require(storageKey !in out) { "$where: duplicate profile for '$storageKey'" }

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
                    signatureKey != null || proTipKey != null || viewpointKey != null || variantLabel != null
                require(hasAnyField) { "$where: profile row for '$placeKey' has no populated fields" }

                // A profile without a source is an editorial estimate and claims no verification link.
                val sources = if (cols[10].isEmpty()) emptyList() else parseSources(cols[10], where)
                val verifiedOn = if (sources.isEmpty()) {
                    require(cols[11].isEmpty() && variantId == null && signatureKey == null && proTipKey == null && viewpointKey == null) {
                        "$where: an editorial estimate cannot claim verification, variant or sourced prose"
                    }
                    null
                } else parseVerifiedOn(cols[11], today, where)

                val editorialDuration = cols.getOrNull(15)?.takeIf { it.isNotEmpty() }?.let { raw ->
                    require(verifiedOn != null && variantId == null && duration != null) {
                        "$where: a duration overlay requires a separate sourced primary duration"
                    }
                    val match = DURATION_REGEX.matchEntire(raw)
                        ?: throw IllegalArgumentException("$where: invalid editorial_duration_min '$raw'")
                    DurationRangeDto(match.groupValues[1].toInt(), match.groupValues[2].toInt()).also {
                        require(it != duration) { "$where: duplicate editorial duration" }
                    }
                }

                out[storageKey] = ExperienceProfileRecord(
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
                    variantId = variantId,
                    variantKind = variantKind,
                    variantLabel = variantLabel,
                    editorialDuration = editorialDuration,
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
            val variants = lines.firstOrNull() == VARIANT_FACTOR_HEADER
            val extended = variants || lines.firstOrNull() == EXTENDED_FACTOR_HEADER
            require(extended || lines.firstOrNull() == FACTOR_HEADER) {
                "experience-factors/${shard.name}.tsv header must be exactly: $FACTOR_HEADER"
            }
            lines.forEachIndexed { index, line ->
                if (index == 0 || line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val where = "experience-factors/${shard.name}.tsv line ${index + 1}"
                val cols = line.split('\t')
                require(cols.size == if (variants) 10 else if (extended) 9 else 7) { "$where: incorrect number of factor columns" }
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
                // Editorial estimates carry no source; a stated source is still validated.
                val sources = if (cols[5].isEmpty()) emptyList() else parseSources(cols[5], where)
                val variant = variantId(cols.getOrNull(9), where)
                val verifiedOn = if (sources.isEmpty()) {
                    require(cols[6].isEmpty() && variant == null && detailKey == null &&
                        cols.getOrNull(7).isNullOrEmpty() && cols.getOrNull(8).isNullOrEmpty()) {
                        "$where: editorial factor cannot claim verification, variant, sourced prose or measured facts"
                    }
                    null
                } else parseVerifiedOn(cols[6], today, where)

                val factState = cols.getOrNull(7)?.takeIf { it.isNotEmpty() }?.let { raw ->
                    FactorFactState.entries.firstOrNull { it.name == raw }
                        ?: throw IllegalArgumentException("$where: unknown fact state '$raw'")
                }
                val measurement = cols.getOrNull(8)?.takeIf { it.isNotEmpty() }?.let { parseMeasurement(it, where) }
                require(measurement == null || code.acceptsMeasurement(measurement.unit)) {
                    "$where: measurement unit ${measurement?.unit} is not valid for factor $code"
                }
                if (code == ExperienceFactorCode.ADMISSION_PRICE && measurement?.unit == ExperienceMeasureUnit.CURRENCY_MINOR) {
                    require(measurement.currency == "USD") { "$where: ADMISSION_PRICE must be stored in USD" }
                }
                require(measurement == null || factState !in setOf(FactorFactState.ABSENT, FactorFactState.NOT_APPLICABLE)) {
                    "$where: absent or inapplicable factor cannot carry a measurement"
                }

                val storageKey = variantKey(placeKey, variant)
                val bucket = out.getOrPut(storageKey) { LinkedHashMap() }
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
                    factState = factState,
                    measurement = measurement,
                )
            }
        }

        private fun parseAlternativesShard(
            shard: ExperienceShardInput,
            enKeys: Set<String>,
            isKnownPlaceKey: (String) -> Boolean,
            today: LocalDate,
            out: MutableMap<String, MutableList<ExperienceAlternativeRecord>>,
            seenPairs: MutableSet<Pair<String, String>>,
            usedKeys: MutableSet<String>,
        ) {
            require(shard.alternativesTsv.toByteArray(Charsets.UTF_8).size <= MAX_SHARD_BYTES) {
                "experience-alternatives/${shard.name}.tsv exceeds 512 KB"
            }
            val lines = shard.alternativesTsv.removePrefix("\uFEFF").split('\n').map { it.removeSuffix("\r") }
            require(lines.firstOrNull() == ALTERNATIVE_HEADER) {
                "experience-alternatives/${shard.name}.tsv header must be exactly: $ALTERNATIVE_HEADER"
            }
            lines.forEachIndexed { index, line ->
                if (index == 0 || line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val where = "experience-alternatives/${shard.name}.tsv line ${index + 1}"
                val cols = line.split('\t')
                require(cols.size == 6) { "$where: incorrect number of alternative columns" }
                val placeKey = cols[0]
                val alternativePlaceKey = cols[1]
                require(PLACE_KEY_REGEX.matches(placeKey)) { "$where: invalid place_key '$placeKey'" }
                require(PLACE_KEY_REGEX.matches(alternativePlaceKey)) {
                    "$where: invalid alternative_place_key '$alternativePlaceKey'"
                }
                require(isKnownPlaceKey(placeKey)) { "$where: unknown place_key '$placeKey'" }
                require(isKnownPlaceKey(alternativePlaceKey)) {
                    "$where: unknown alternative_place_key '$alternativePlaceKey'"
                }
                require(placeKey != alternativePlaceKey) { "$where: alternative cannot link to itself" }
                val reason = AlternativeReason.entries.firstOrNull { it.name == cols[2] }
                    ?: throw IllegalArgumentException("$where: unknown alternative reason '${cols[2]}'")
                val noteKey = cols[3]
                require(noteKey.isNotBlank()) { "$where: note_key is required" }
                require(LOCALIZED_KEY_REGEX.matches(noteKey)) { "$where: invalid note_key '$noteKey'" }
                require(noteKey in enKeys) { "$where: missing locale key '$noteKey' in shard" }
                val pair = placeKey to alternativePlaceKey
                require(pair !in seenPairs) { "$where: duplicate alternative for '$placeKey' -> '$alternativePlaceKey'" }
                seenPairs.add(pair)
                usedKeys.add(noteKey)
                val sources = parseSources(cols[4], where)
                val verifiedOn = parseVerifiedOn(cols[5], today, where)
                out.getOrPut(placeKey) { mutableListOf() }.add(
                    ExperienceAlternativeRecord(
                        placeKey = placeKey,
                        shard = shard.name,
                        alternativePlaceKey = alternativePlaceKey,
                        reason = reason,
                        noteKey = noteKey,
                        sourceUrls = sources,
                        verifiedOn = verifiedOn,
                    ),
                )
            }
        }

        private fun parseMeasurement(raw: String, where: String): ExperienceMeasurementDto {
            val parts = raw.split(':')
            require(parts.size == 3 || parts.size == 5) { "$where: expected UNIT:min:max[:currency:scale]" }
            val unit = ExperienceMeasureUnit.entries.firstOrNull { it.name == parts[0] }
                ?: throw IllegalArgumentException("$where: invalid measurement unit")
            return ExperienceMeasurementDto(
                unit,
                parts[1].toLongOrNull() ?: throw IllegalArgumentException("$where: invalid minimum"),
                parts[2].toLongOrNull() ?: throw IllegalArgumentException("$where: invalid maximum"),
                parts.getOrNull(3),
                parts.getOrNull(4)?.toIntOrNull(),
            )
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
                val inputs = orderedShards.map { shard ->
                    val profilesRaw = read("catalogue/experience/$shard.tsv")
                    val factorsRaw = read("catalogue/experience-factors/$shard.tsv")
                    val alternativesRaw = read("catalogue/experience-alternatives/$shard.tsv")
                    if (profilesRaw == null && factorsRaw == null && alternativesRaw == null) {
                        throw ExperienceContentException("Missing catalogue/experience/$shard.tsv")
                    }
                    val locales = SHIPPED_LOCALES.mapNotNull { locale ->
                        read("catalogue/experience-i18n/$shard/$locale.properties")?.let { locale to Utf8Properties.parseStrict(it) }
                    }.toMap()
                    ExperienceShardInput(
                        name = shard,
                        profilesTsv = profilesRaw ?: PROFILE_HEADER,
                        factorsTsv = factorsRaw ?: FACTOR_HEADER,
                        locales = locales,
                        alternativesTsv = alternativesRaw ?: ALTERNATIVE_HEADER,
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
