package io.tripventory.geography.application

import io.tripventory.shared.api.AirportFactDto
import io.tripventory.shared.api.AirportKnowledgeDto
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import java.time.LocalDate

/** A fact is stale when it was verified more than 24 months before [today]; stale facts render as unknown. */
internal fun isStaleFact(verifiedOn: LocalDate, today: LocalDate): Boolean =
    verifiedOn.isBefore(today.minusMonths(24))

internal fun AirportFactRecord.toDto(today: LocalDate): AirportFactDto {
    val stale = isStaleFact(verifiedOn, today)
    return AirportFactDto(
        code = code.name,
        value = if (stale) null else value,
        sourceUrls = listOf(sourceUrl),
        verifiedOn = verifiedOn.toString(),
        stale = stale,
    )
}

/** Loads the shards once from the classpath; a broken shard fails the first read, never a partial store. */
@Component
class AirportKnowledgeCatalogueSource(private val catalog: AirportCatalog) {
    private val loaded: AirportKnowledgeCatalogue by lazy { load() }

    fun catalogue(): AirportKnowledgeCatalogue = loaded

    private fun load(): AirportKnowledgeCatalogue = AirportKnowledgeCatalogue.loadShipped(
        read = ::classpathText,
        isActiveIata = { iata -> catalog.findByIataCode(iata)?.lifecycleStatus == "ACTIVE" },
    )

    private fun classpathText(path: String): String? =
        AirportKnowledgeCatalogueSource::class.java.classLoader.getResourceAsStream(path)?.use { String(it.readBytes(), Charsets.UTF_8) }

}

@Service
class AirportKnowledgeService(
    private val airports: AirportCatalogService,
    private val source: AirportKnowledgeCatalogueSource,
) {
    /** The facts of an airport as of [today]. An airport without recorded facts returns an empty list (all unknown). */
    fun knowledge(identifier: String, today: LocalDate): AirportKnowledgeDto {
        val iata = requireNotNull(airports.requireByIataCode(identifier).iataCode)
        return AirportKnowledgeDto(source.catalogue().factsOf(iata).map { it.toDto(today) })
    }
}
