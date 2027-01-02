package io.tripventory.geography.application

import io.tripventory.briefing.currentVerifiedDetails
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.AirportFactDto
import io.tripventory.shared.api.AirportKnowledgeDto
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.util.UUID

/** A fact is stale when it was verified more than 24 months before [today]; stale facts render as unknown. */
internal fun isStaleFact(verifiedOn: LocalDate, today: LocalDate): Boolean =
    verifiedOn.isBefore(today.minusMonths(24))

internal fun AirportFactRecord.toDto(today: LocalDate, languageTag: String = "en"): AirportFactDto {
    val stale = isStaleFact(verifiedOn, today)
    val language = LanguagePreferences.fromAcceptLanguage(languageTag)
    val text = if (!stale && code.type == AirportFactType.LOCALIZED_KEY) {
        localizedValues[language.exactTag] ?: localizedValues[language.baseTag] ?: localizedValues["en"]
    } else null
    return AirportFactDto(
        code = code.name,
        value = if (stale) null else value,
        sourceUrls = listOf(sourceUrl),
        verifiedOn = verifiedOn.toString(),
        stale = stale,
        localizedText = text,
    )
}

/**
 * Caches a successful load for the life of the process. A packaged-content failure is remembered only for the day it
 * was seen: a shipped verification date can become valid on a later day (a date after today is rejected), so that day
 * loads again. Any other failure, such as a database error, is not cached, so the next request retries.
 */
internal class ShippedCatalogueCache(private val load: (today: LocalDate) -> AirportKnowledgeCatalogue) {
    private val lock = Any()
    private var loaded: AirportKnowledgeCatalogue? = null
    private var contentFailure: AirportKnowledgeContentException? = null
    private var failedOn: LocalDate? = null

    fun get(today: LocalDate): AirportKnowledgeCatalogue = synchronized(lock) {
        loaded ?: run {
            val failed = contentFailure
            if (failed != null && failedOn == today) throw failed
            try {
                load(today).also {
                    loaded = it
                    contentFailure = null
                    failedOn = null
                }
            } catch (e: AirportKnowledgeContentException) {
                contentFailure = e
                failedOn = today
                throw e
            }
        }
    }
}

/** Loads the shipped catalogue from the classpath, once per successful load. */
@Component
class AirportKnowledgeCatalogueSource {
    private val bindings by lazy {
        val path = "catalogue/airport-knowledge-identities.tsv"
        val text = classpathText(path) ?: throw AirportKnowledgeContentException("Missing $path")
        try {
            parseAirportKnowledgeBindings(text)
        } catch (e: IllegalArgumentException) {
            throw AirportKnowledgeContentException("Invalid $path: ${e.message}", e)
        }
    }

    private val cache = ShippedCatalogueCache { today ->
        AirportKnowledgeCatalogue.loadShipped(
            read = ::classpathText,
            // Packaged facts must not become unreadable if one airport is absent from the local database.
            isActiveIata = { it in bindings },
            today = today,
        ).also {
            if (it.recordedIataCodes != bindings.keys) {
                throw AirportKnowledgeContentException("Airport knowledge facts and identity bindings must cover the same IATA codes")
            }
        }
    }

    internal fun factsFor(iata: String, airportId: UUID, today: LocalDate): List<AirportFactRecord> {
        val facts = catalogue(today)
        // IATA codes can change hands: only the verified physical airport may inherit these facts.
        if (bindings[iata] != airportId) return emptyList()
        return facts.factsOf(iata)
    }

    /** The catalogue as of [today]; shipped rows verified after [today] are rejected as packaged content. */
    fun catalogue(today: LocalDate): AirportKnowledgeCatalogue = cache.get(today)

    private fun classpathText(path: String): String? =
        AirportKnowledgeCatalogueSource::class.java.classLoader.getResourceAsStream(path)?.use { String(it.readBytes(), Charsets.UTF_8) }

}

/** The read the HTTP layer depends on; the service implements it and tests substitute a fake. */
interface AirportKnowledgeReader {
    fun knowledge(identifier: String, today: LocalDate, languageTag: String = "en"): AirportKnowledgeDto

    fun knowledgeWithDetails(
        identifier: String,
        today: LocalDate,
        languageTag: String = "en",
        includeDetails: Boolean = false,
    ): AirportKnowledgeDto = knowledge(identifier, today, languageTag)

    fun knowledgeBatch(
        iataCodes: List<String>,
        today: LocalDate,
        languageTag: String = "en",
        includeDetails: Boolean = false,
    ): io.tripventory.shared.api.AirportKnowledgeBatchResponseDto {
        val bounded = iataCodes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct().take(50)
        return io.tripventory.shared.api.AirportKnowledgeBatchResponseDto(
            items = bounded.map { code ->
                runCatching {
                    io.tripventory.shared.api.AirportKnowledgeBatchItemDto(
                        iata = code,
                        status = "OK",
                        knowledge = knowledgeWithDetails(code, today, languageTag, includeDetails),
                    )
                }.getOrElse {
                    io.tripventory.shared.api.AirportKnowledgeBatchItemDto(
                        iata = code,
                        status = if (it is io.tripventory.common.NotFoundException) "NOT_FOUND" else "ERROR",
                    )
                }
            },
        )
    }
}

@Service
class AirportKnowledgeService(
    private val airports: AirportCatalogService,
    private val source: AirportKnowledgeCatalogueSource,
    private val briefingSource: io.tripventory.briefing.AirportBriefingCatalogueSource? = null,
    private val communityService: io.tripventory.briefing.BriefingCommunityService? = null,
    private val flags: io.tripventory.briefing.BriefingFeatureFlags? = null,
) : AirportKnowledgeReader {
    /** The facts of an airport as of [today]. An airport without recorded facts returns an empty list (all unknown). */
    override fun knowledge(identifier: String, today: LocalDate, languageTag: String): AirportKnowledgeDto {
        val airport = airports.requireByIataCode(identifier)
        val iata = requireNotNull(airport.iataCode)
        if (airport.lifecycleStatus != "ACTIVE") return AirportKnowledgeDto(emptyList())
        val facts = source.factsFor(iata, airport.geoEntityId, today).map { it.toDto(today, languageTag) }
        return AirportKnowledgeDto(facts, airport.geoEntityId.toString().takeIf { facts.isNotEmpty() })
    }

    override fun knowledgeWithDetails(
        identifier: String,
        today: LocalDate,
        languageTag: String,
        includeDetails: Boolean,
    ): AirportKnowledgeDto {
        if (!includeDetails) return knowledge(identifier, today, languageTag)
        val airport = airports.requireByIataCode(identifier)
        val iata = requireNotNull(airport.iataCode)
        if (airport.lifecycleStatus != "ACTIVE") return AirportKnowledgeDto(emptyList())
        val facts = source.factsFor(iata, airport.geoEntityId, today).map { it.toDto(today, languageTag) }
        val detailsEnabled = flags?.details ?: true
        val briefing = if (detailsEnabled) briefingSource?.briefingFor(iata, airport.geoEntityId)?.currentVerifiedDetails(today) else null
        val baggageAgg = if (flags?.baggageStats == true) communityService?.getBaggageAggregates(iata, expectedAirportId = airport.geoEntityId) else null
        val wifiAgg = if (flags?.wifiReports == true) communityService?.getWifiAggregates(iata, expectedAirportId = airport.geoEntityId) else null
        val airportId = airport.geoEntityId.toString().takeIf {
            facts.isNotEmpty() || briefing != null || !baggageAgg.isNullOrEmpty() || !wifiAgg.isNullOrEmpty()
        }
        return AirportKnowledgeDto(
            facts = facts,
            airportId = airportId,
            catalogueVersion = briefingSource?.catalogueVersion().takeIf { briefing != null },
            briefing = briefing,
            baggageAggregates = baggageAgg?.takeIf { it.isNotEmpty() },
            wifiAggregates = wifiAgg?.takeIf { it.isNotEmpty() },
        )
    }
}

internal fun parseAirportKnowledgeBindings(text: String): Map<String, UUID> {
    val lines = text.removePrefix("\uFEFF").lineSequence().toList()
    require(lines.firstOrNull() == "iata\tgeo_entity_id") { "Wrong identity-binding header" }
    val bindings = linkedMapOf<String, UUID>()
    val seenIds = mutableSetOf<UUID>()
    for ((index, line) in lines.drop(1).withIndex()) {
        if (line.isEmpty()) continue
        val columns = line.split('\t')
        val where = "line ${index + 2}"
        require(columns.size == 2 && columns[0].matches(Regex("[A-Z0-9]{3}"))) { "$where: invalid IATA binding" }
        val airportId = UUID.fromString(columns[1])
        require(airportId.toString() == columns[1]) { "$where: expected a canonical geo-entity UUID" }
        require(seenIds.add(airportId) && bindings.putIfAbsent(columns[0], airportId) == null) {
            "$where: duplicate IATA or airport identity"
        }
    }
    return bindings
}
