package io.tripventory.experience.application

import io.tripventory.explore.application.ExploreIdentity
import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.common.NotFoundException
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.infrastructure.jdbc.JdbcEntityDetailRepository
import io.tripventory.shared.api.ExperienceAlternativeDto
import io.tripventory.shared.api.ExperienceCalendarEntryDto
import io.tripventory.shared.api.ExperienceCoverageDto
import io.tripventory.shared.api.ExperienceCoverageGroupDto
import io.tripventory.shared.api.ExperienceVariantSeasonDto
import io.tripventory.shared.experience.MonthWindow
import io.tripventory.shared.api.ExperienceVariantDto
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.experience.toCompactSummary
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.EstimatedExperienceProfileDto
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.util.UUID

/** True when [verifiedOn] is strictly older than [months] before [today]. */
internal fun isStaleExperienceDate(verifiedOn: LocalDate, months: Long, today: LocalDate): Boolean =
    verifiedOn.isBefore(today.minusMonths(months))

/**
 * Day-bound cache for packaged Experience Intelligence content.
 * Content errors are remembered only for the day seen so future-dated rows re-check on later days;
 * runtime errors (e.g., database failures) are never cached.
 */
internal class ShippedExperienceCache(private val load: (today: LocalDate) -> ExperienceCatalogue) {
    private val lock = Any()
    private var loaded: ExperienceCatalogue? = null
    private var contentFailure: ExperienceContentException? = null
    private var failedOn: LocalDate? = null

    fun get(today: LocalDate): ExperienceCatalogue = synchronized(lock) {
        loaded ?: run {
            val failed = contentFailure
            if (failed != null && failedOn == today) throw failed
            try {
                load(today).also {
                    loaded = it
                    contentFailure = null
                    failedOn = null
                }
            } catch (e: ExperienceContentException) {
                contentFailure = e
                failedOn = today
                throw e
            }
        }
    }
}

/** Loads the shipped Experience Intelligence shards and canonical identity bindings from the classpath. */
@Component
class ExperienceCatalogueSource {
    private val texts by lazy { ExperienceTexts.load(::classpathText) }

    private val advisories by lazy {
        TravelAdvisories.parse(
            classpathText("catalogue/travel-advisory.tsv")
                ?: throw ExperienceContentException("Missing catalogue/travel-advisory.tsv"),
        )
    }

    private val bindings: Map<String, UUID> by lazy {
        val path = "catalogue/experience-identities.tsv"
        val text = classpathText(path) ?: throw ExperienceContentException("Missing $path")
        try {
            ExperienceCatalogue.parseBindings(text).onEach { (key, id) -> ExploreIdentity.requireExact(key, id) }
        } catch (e: IllegalArgumentException) {
            throw ExperienceContentException("Invalid $path: ${e.message}", e)
        }
    }

    private val keyByEntityId: Map<UUID, String> by lazy {
        bindings.entries.associate { (key, id) -> id to key }
    }

    internal val boundEntityIds: Set<UUID> get() = keyByEntityId.keys

    private val cache = ShippedExperienceCache { today ->
        ExperienceCatalogue.loadShipped(
            read = ::classpathText,
            isKnownPlaceKey = { it in bindings },
            today = today,
            shards = discoverShippedShards(),
        ).also { catalogue ->
            if (catalogue.recordedPlaceKeys != bindings.keys) {
                throw ExperienceContentException(
                    "Experience Intelligence facts and identity bindings must cover the same place keys",
                )
            }
        }
    }

    private fun discoverShippedShards(): List<String> {
        val resolver = PathMatchingResourcePatternResolver(ExperienceCatalogueSource::class.java.classLoader)
        val discovered = listOf(
            "classpath*:catalogue/experience/*.tsv",
            "classpath*:catalogue/experience-factors/*.tsv",
            "classpath*:catalogue/experience-alternatives/*.tsv",
        ).flatMap { pattern ->
            resolver.getResources(pattern).mapNotNull { it.filename?.removeSuffix(".tsv") }
        }
        return (ExperienceCatalogue.SHIPPED_SHARDS + discovered).distinct().sorted()
    }

    fun catalogue(today: LocalDate): ExperienceCatalogue = cache.get(today)

    // Coverage and snapshot summaries measure authored guide content independently of recommendations.
    internal fun buildGuide(
        attractionId: UUID,
        languageTag: String,
        today: LocalDate,
        includeAlternatives: Boolean = false,
    ): ExperienceGuideDto? {
        val cat = catalogue(today)
        val placeKey = keyByEntityId[attractionId] ?: return null
        val profile = cat.profileOf(placeKey)
        val (unsourced, sourced) = cat.factorsOf(placeKey).partition { it.sourceUrls.isEmpty() }
        fun factorsFor(variantId: String? = null) = (if (variantId == null) sourced else cat.factorsOf(placeKey, variantId))
            .filter { it.sourceUrls.isNotEmpty() && it.verifiedOn != null }.map { rec ->
            val verifiedOn = requireNotNull(rec.verifiedOn)
            val stale = isStaleExperienceDate(verifiedOn, rec.code.freshnessMonths.toLong(), today)
            ExperienceFactorDto(
                code = rec.code,
                polarity = rec.polarity,
                severity = rec.severity,
                detail = if (stale) null else cat.localizedText(rec.shard, rec.detailKey, languageTag),
                sourceUrls = rec.sourceUrls,
                verifiedOn = verifiedOn.toString(),
                stale = stale,
                factState = if (stale) null else rec.factState,
                measurement = if (stale) null else rec.measurement,
            )
        }
        val factors = factorsFor()
        val alternatives = if (!includeAlternatives) emptyList() else cat.alternativesOf(placeKey).mapNotNull { record ->
            val stale = isStaleExperienceDate(
                record.verifiedOn,
                ExperienceCatalogue.ALTERNATIVE_FRESHNESS_MONTHS,
                today,
            )
            if (stale) return@mapNotNull null
            ExperienceAlternativeDto(
                targetAttractionId = requireNotNull(bindings[record.alternativePlaceKey]) {
                    "Missing binding for alternative '${record.alternativePlaceKey}'"
                }.toString(),
                targetName = null,
                reason = record.reason,
                note = cat.localizedText(record.shard, record.noteKey, languageTag),
                sourceUrls = record.sourceUrls,
                verifiedOn = record.verifiedOn.toString(),
            )
        }
        val variants = cat.variantsOf(placeKey).filterNot {
            it.verifiedOn == null || isStaleExperienceDate(it.verifiedOn, ExperienceCatalogue.PROFILE_FRESHNESS_MONTHS, today)
        }.map { variant ->
            ExperienceVariantDto(
                variantId = requireNotNull(variant.variantId),
                kind = requireNotNull(variant.variantKind),
                bestMonths = variant.bestMonths,
                avoidMonths = variant.avoidMonths,
                bestTimeOfDay = variant.bestTimeOfDay,
                typicalDuration = variant.typicalDuration?.takeIf { it.maxMinutes <= DurationRangeDto.LEGACY_MAX_MINUTES },
                multiDayDuration = variant.typicalDuration?.takeIf { it.maxMinutes > DurationRangeDto.LEGACY_MAX_MINUTES },
                reliability = variant.reliability,
                signatureExperience = cat.localizedText(variant.shard, variant.signatureExperienceKey, languageTag),
                proTip = cat.localizedText(variant.shard, variant.proTipKey, languageTag),
                bestViewpoint = cat.localizedText(variant.shard, variant.bestViewpointKey, languageTag),
                sourceUrls = variant.sourceUrls,
                verifiedOn = requireNotNull(variant.verifiedOn).toString(),
                factors = factorsFor(variant.variantId).filterNot { it.stale },
                label = variant.variantLabel,
            )
        }
        val profileStale = profile?.verifiedOn?.let {
            isStaleExperienceDate(it, ExperienceCatalogue.PROFILE_FRESHNESS_MONTHS, today)
        } == true
        val hints = profile?.let {
            if (it.verifiedOn == null) EstimatedExperienceProfileDto(it.bestMonths, it.avoidMonths, it.bestTimeOfDay,
                it.typicalDuration, it.reliability, it.detourWorthiness)
            else it.editorialDuration?.let { duration -> EstimatedExperienceProfileDto(duration = duration) }
        }
        // Guide copy and unsourced conditions are editorial, so they only ever travel with the estimate.
        fun copyFor(field: String, sourcedKey: String?) =
            if (sourcedKey == null) texts.of(placeKey, field, languageTag) else null
        val estimate = (hints ?: EstimatedExperienceProfileDto()).copy(
            about = copyFor("about", profile?.signatureExperienceKey),
            proTip = copyFor("tip", profile?.proTipKey),
            viewpoint = copyFor("view", profile?.bestViewpointKey),
            factors = unsourced.map { ExperienceFactorDto(it.code, it.polarity, it.severity, verifiedOn = "") },
        ).takeIf { it != EstimatedExperienceProfileDto() }
        val dto = if (profile == null || profileStale || profile.verifiedOn == null) {
            ExperienceGuideDto(
                attractionId = attractionId.toString(),
                sourceUrls = profile?.sourceUrls.orEmpty(),
                verifiedOn = profile?.verifiedOn?.toString(),
                stale = profileStale,
                estimatedProfile = estimate,
                factors = factors,
                variants = variants,
                alternatives = alternatives,
            )
        } else {
            ExperienceGuideDto(
                attractionId = attractionId.toString(),
                bestMonths = profile.bestMonths,
                avoidMonths = profile.avoidMonths,
                bestTimeOfDay = profile.bestTimeOfDay,
                typicalDuration = profile.typicalDuration?.takeIf { it.maxMinutes <= DurationRangeDto.LEGACY_MAX_MINUTES },
                multiDayDuration = profile.typicalDuration?.takeIf { it.maxMinutes > DurationRangeDto.LEGACY_MAX_MINUTES },
                reliability = profile.reliability,
                detourWorthiness = profile.detourWorthiness,
                signatureExperience = cat.localizedText(profile.shard, profile.signatureExperienceKey, languageTag),
                proTip = cat.localizedText(profile.shard, profile.proTipKey, languageTag),
                bestViewpoint = cat.localizedText(profile.shard, profile.bestViewpointKey, languageTag),
                sourceUrls = profile.sourceUrls,
                verifiedOn = requireNotNull(profile.verifiedOn).toString(),
                stale = false,
                estimatedProfile = estimate,
                factors = factors,
                variants = variants,
                alternatives = alternatives,
            )
        }
        return dto.copy(advisory = advisories.of(placeKey, today)).takeIf { it.hasFreshContent }
    }

    private fun classpathText(path: String): String? =
        ExperienceCatalogueSource::class.java.classLoader.getResourceAsStream(path)
            ?.use { String(it.readBytes(), Charsets.UTF_8) }
}

/** Read interface used by [io.tripventory.experience.api.ExperienceController] and fake-backed tests. */
interface ExperienceGuideReader {
    fun guide(attractionId: UUID, language: LanguagePreferences, today: LocalDate): ExperienceGuideDto?
    fun guides(attractionIds: Collection<UUID>, language: LanguagePreferences, today: LocalDate): Map<UUID, ExperienceGuideDto> =
        attractionIds.distinct().mapNotNull { id -> guide(id, language, today)?.let { id to it } }.toMap()
    fun calendar(today: LocalDate): List<ExperienceCalendarEntryDto> = emptyList()
    fun coverage(today: LocalDate): ExperienceCoverageDto = ExperienceCoverageDto(0, 0, 0, emptyMap())
}

/** Indexed PK lookup for entity type/lifecycle, then O(1) read of packaged Experience Intelligence. */
@Service
class ExperienceService(
    private val jdbc: JdbcTemplate,
    private val source: ExperienceCatalogueSource,
) : ExperienceGuideReader {

    private data class CoverageRow(
        val id: UUID,
        val category: String,
        val continents: List<String>,
    )

    private fun activeBoundIds(requestedIds: Collection<UUID> = source.boundEntityIds): List<UUID> =
        requestedIds.distinct().filter { it in source.boundEntityIds }.chunked(500).flatMap { ids ->
            val marks = ids.joinToString(",") { "?" }
            jdbc.query(
                "SELECT id FROM geo_entity e WHERE ${ExploreIdentity.PUBLISHED} AND e.id IN ($marks)",
                { rs, _ -> rs.getObject("id", UUID::class.java) },
                *ids.toTypedArray(),
            )
        }

    private fun activeAttractionNames(
        attractionIds: Collection<UUID>,
        language: LanguagePreferences,
    ): Map<UUID, String> =
        attractionIds.distinct().chunked(500).flatMap { ids ->
            val marks = ids.joinToString(",") { "?" }
            jdbc.query(
                """SELECT e.id, ${JdbcEntityDetailRepository.nameSql("e")} AS display_name
                   FROM geo_entity e WHERE ${ExploreIdentity.PUBLISHED} AND e.id IN ($marks)""",
                { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("display_name") },
                language.exactTag, language.baseTag, language.exactTag, language.baseTag,
                *ids.toTypedArray(),
            )
        }.toMap()

    private fun resolveAlternatives(
        guide: ExperienceGuideDto,
        targetNames: Map<UUID, String>,
    ): ExperienceGuideDto = if (guide.alternatives.isEmpty()) guide else guide.copy(
        alternatives = guide.alternatives.mapNotNull { alternative ->
            val targetId = UUID.fromString(alternative.targetAttractionId)
            targetNames[targetId]?.let { name -> alternative.copy(targetName = name) }
        },
    )

    override fun guides(
        attractionIds: Collection<UUID>,
        language: LanguagePreferences,
        today: LocalDate,
    ): Map<UUID, ExperienceGuideDto> {
        return resolvedGuides(activeBoundIds(attractionIds), language, today)
    }

    private fun resolvedGuides(ids: Collection<UUID>, language: LanguagePreferences, today: LocalDate): Map<UUID, ExperienceGuideDto> {
        val rawGuides = ids.mapNotNull { id ->
            source.buildGuide(id, language.baseTag, today, includeAlternatives = true)?.let { id to it }
        }
        val targetNames = activeAttractionNames(
            rawGuides.flatMap { (_, guide) -> guide.alternatives.map { UUID.fromString(it.targetAttractionId) } },
            language,
        )
        return rawGuides.mapNotNull { (id, guide) ->
            resolveAlternatives(guide, targetNames).takeIf { it.hasFreshContent }?.let { id to it }
        }.toMap()
    }

    override fun calendar(today: LocalDate): List<ExperienceCalendarEntryDto> =
        activeBoundIds().mapNotNull { id ->
            val guide = source.buildGuide(id, "en", today) ?: return@mapNotNull null
            val summary = guide.toCompactSummary() ?: return@mapNotNull null
            val variantSeasons = guide.variants.filter { it.bestMonths.isNotEmpty() }.map {
                ExperienceVariantSeasonDto(
                    it.variantId, it.kind, MonthWindow.toBitmask(it.bestMonths), MonthWindow.toBitmask(it.avoidMonths),
                    label = it.label,
                )
            }
            if (summary.bestMonthsMask == 0 && variantSeasons.isEmpty()) null
            else ExperienceCalendarEntryDto(id.toString(), summary, variantSeasons)
        }.sortedBy { it.attractionId }

    private val continents by lazy { ContinentCatalogLoader.loadResource() }

    override fun coverage(today: LocalDate): ExperienceCoverageDto {
        val rows = activeCoverageRows()
        val eligibleIds = rows.map { it.id }.toSet()
        val activeIds = source.boundEntityIds.filterTo(LinkedHashSet()) { it in eligibleIds }
        val guides = activeIds.mapNotNull { source.buildGuide(it, "en", today) }.filter { it.hasVerifiedContent }
        val factorCoverage = mutableMapOf<String, Int>()
        guides.forEach { guide ->
            (guide.freshFactors() + guide.variants.flatMap { it.factors })
                .map { it.code.name }.distinct().forEach { code ->
                    factorCoverage[code] = (factorCoverage[code] ?: 0) + 1
                }
        }
        val freshGuideIds = guides.map { UUID.fromString(it.attractionId) }.toSet()
        val knownSeasonIds = guides.filter {
            !it.stale && it.bestMonths.isNotEmpty() || it.variants.any { variant -> variant.bestMonths.isNotEmpty() }
        }.map { UUID.fromString(it.attractionId) }.toSet()

        fun group(ids: Set<UUID>): ExperienceCoverageGroupDto = ExperienceCoverageGroupDto(
            ids.size,
            (ids intersect freshGuideIds).size,
            (ids intersect knownSeasonIds).size,
        )
        // Use the same reviewed canonical ordering as Explore. Never fill missing ratings with arbitrary UUIDs.
        val top1000Ids = jdbc.query(
            """SELECT s.geo_entity_id
                 FROM current_sight_score s
                 JOIN geo_entity e ON e.id = s.geo_entity_id
                WHERE ${ExploreIdentity.PUBLISHED}
                ORDER BY s.score_ordinal
                LIMIT 1000""".trimIndent(),
            { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) },
        ).toSet()

        return ExperienceCoverageDto(
            rows.size.toLong(),
            guides.size,
            knownSeasonIds.size,
            factorCoverage.toSortedMap(),
            rows.flatMap { row ->
                row.continents.ifEmpty { listOf("UNKNOWN") }.map { continent -> continent to row }
            }.groupBy({ it.first }, { it.second })
                .mapValues { (_, continentRows) -> group(continentRows.map { it.id }.toSet()) }
                .toSortedMap(),
            rows.groupBy { it.category }.mapValues { (_, categoryRows) ->
                group(categoryRows.map { it.id }.toSet())
            }.toSortedMap(),
            group(top1000Ids),
            (source.boundEntityIds - activeIds).sorted().map { it.toString() },
        )
    }

    private fun activeCoverageRows(): List<CoverageRow> {
        val categories = mutableMapOf<UUID, String>()
        val territories = mutableMapOf<UUID, MutableSet<String>>()
        jdbc.query(
            """SELECT e.id, pd.category_code, tu.iso_3166_1_alpha3 AS iso3
                 FROM geo_entity e
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
                 LEFT JOIN geo_entity_relationship rel
                   ON rel.child_geo_entity_id = e.id
                  AND rel.relationship_type IN ('CONTAINS', 'PART_OF', 'LOCATED_IN')
                 LEFT JOIN territorial_unit_detail tu
                   ON tu.geo_entity_id = rel.parent_geo_entity_id
                  AND tu.unit_kind IN ('SOVEREIGN_STATE', 'DEPENDENT_TERRITORY', 'DE_FACTO_ENTITY', 'DISPUTED_AREA')
                WHERE ${ExploreIdentity.PUBLISHED}
                ORDER BY e.id, iso3""".trimIndent(),
        ) { rs, _ ->
            val id = rs.getObject("id", UUID::class.java)
            categories[id] = rs.getString("category_code")?.takeIf { it.isNotBlank() } ?: "UNKNOWN"
            rs.getString("iso3")?.takeIf { it.isNotBlank() }?.let { iso3 ->
                territories.getOrPut(id) { mutableSetOf() }.add(iso3)
            }
        }
        return categories.keys.sorted().map { id ->
            val continentNames = territories[id].orEmpty()
                .mapNotNull { iso3 -> continents.assignmentOf(iso3)?.productContinent?.name }
                .distinct()
                .sorted()
            CoverageRow(
                id = id,
                category = categories.getValue(id),
                continents = continentNames,
            )
        }
    }

    override fun guide(attractionId: UUID, language: LanguagePreferences, today: LocalDate): ExperienceGuideDto? {
        val row = jdbc.query(
            """SELECT (${ExploreIdentity.PUBLISHED}) AS published FROM geo_entity e
                WHERE id = ? AND lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')""".trimIndent(),
            { rs, _ -> rs.getBoolean("published") },
            attractionId,
        ).firstOrNull() ?: throw NotFoundException("Place not found")

        if (!row) return null
        return resolvedGuides(listOf(attractionId), language, today)[attractionId]
    }
}
