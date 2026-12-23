package io.tripventory.experience.application

import io.tripventory.explore.application.ExploreIdentity
import io.tripventory.common.NotFoundException
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.infrastructure.jdbc.JdbcEntityDetailRepository
import io.tripventory.shared.api.ExperienceAlternativeDto
import io.tripventory.shared.api.ExperienceCalendarEntryDto
import io.tripventory.shared.api.ExperienceCoverageDto
import io.tripventory.shared.api.ExperienceVariantSeasonDto
import io.tripventory.shared.experience.MonthWindow
import io.tripventory.shared.api.ExperienceVariantDto
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.experience.toCompactSummary
import io.tripventory.shared.api.ExperienceGuideDto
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
        fun factorsFor(variantId: String? = null) = cat.factorsOf(placeKey, variantId).map { rec ->
            val stale = isStaleExperienceDate(rec.verifiedOn, rec.code.freshnessMonths.toLong(), today)
            ExperienceFactorDto(
                code = rec.code,
                polarity = rec.polarity,
                severity = rec.severity,
                detail = if (stale) null else cat.localizedText(rec.shard, rec.detailKey, languageTag),
                sourceUrls = rec.sourceUrls,
                verifiedOn = rec.verifiedOn.toString(),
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
            isStaleExperienceDate(it.verifiedOn, ExperienceCatalogue.PROFILE_FRESHNESS_MONTHS, today)
        }.map { variant ->
            ExperienceVariantDto(
                variantId = requireNotNull(variant.variantId),
                kind = requireNotNull(variant.variantKind),
                bestMonths = variant.bestMonths,
                avoidMonths = variant.avoidMonths,
                bestTimeOfDay = variant.bestTimeOfDay,
                typicalDuration = variant.typicalDuration,
                reliability = variant.reliability,
                signatureExperience = cat.localizedText(variant.shard, variant.signatureExperienceKey, languageTag),
                proTip = cat.localizedText(variant.shard, variant.proTipKey, languageTag),
                bestViewpoint = cat.localizedText(variant.shard, variant.bestViewpointKey, languageTag),
                sourceUrls = variant.sourceUrls,
                verifiedOn = variant.verifiedOn.toString(),
                factors = factorsFor(variant.variantId).filterNot { it.stale },
                label = variant.variantLabel,
            )
        }
        val profileStale = profile != null &&
            isStaleExperienceDate(profile.verifiedOn, ExperienceCatalogue.PROFILE_FRESHNESS_MONTHS, today)
        val dto = if (profile == null || profileStale) {
            ExperienceGuideDto(
                attractionId = attractionId.toString(),
                sourceUrls = profile?.sourceUrls.orEmpty(),
                verifiedOn = profile?.verifiedOn?.toString(),
                stale = profileStale,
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
                typicalDuration = profile.typicalDuration,
                reliability = profile.reliability,
                detourWorthiness = profile.detourWorthiness,
                signatureExperience = cat.localizedText(profile.shard, profile.signatureExperienceKey, languageTag),
                proTip = cat.localizedText(profile.shard, profile.proTipKey, languageTag),
                bestViewpoint = cat.localizedText(profile.shard, profile.bestViewpointKey, languageTag),
                sourceUrls = profile.sourceUrls,
                verifiedOn = profile.verifiedOn.toString(),
                stale = false,
                factors = factors,
                variants = variants,
                alternatives = alternatives,
            )
        }
        return dto.takeIf { it.hasFreshContent }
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

    override fun coverage(today: LocalDate): ExperienceCoverageDto {
        val total = jdbc.queryForObject(
            "SELECT count(*) FROM geo_entity e WHERE ${ExploreIdentity.PUBLISHED}",
            Long::class.java,
        ) ?: 0L
        val guides = activeBoundIds().mapNotNull { source.buildGuide(it, "en", today) }
        val factorCoverage = mutableMapOf<String, Int>()
        guides.forEach { guide ->
            (guide.freshFactors() + guide.variants.flatMap { it.factors })
                .map { it.code.name }.distinct().forEach { code ->
                    factorCoverage[code] = (factorCoverage[code] ?: 0) + 1
                }
        }
        return ExperienceCoverageDto(
            total,
            guides.size,
            guides.count { !it.stale && it.bestMonths.isNotEmpty() || it.variants.any { variant -> variant.bestMonths.isNotEmpty() } },
            factorCoverage.toSortedMap(),
        )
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
