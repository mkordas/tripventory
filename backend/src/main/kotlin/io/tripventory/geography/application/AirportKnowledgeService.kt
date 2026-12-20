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

/**
 * Caches the loaded catalogue for the life of the process. A packaged-content failure is cached too (it cannot change
 * without a new build). Any other failure, such as a database error, is not cached, so the next request retries.
 */
internal class ShippedCatalogueCache(private val load: () -> AirportKnowledgeCatalogue) {
    private val lock = Any()
    private var loaded: AirportKnowledgeCatalogue? = null
    private var contentFailure: AirportKnowledgeContentException? = null

    fun get(): AirportKnowledgeCatalogue = synchronized(lock) {
        val cached = loaded
        if (cached != null) return cached
        val failed = contentFailure
        if (failed != null) throw failed
        try {
            val fresh = load()
            loaded = fresh
            fresh
        } catch (e: AirportKnowledgeContentException) {
            contentFailure = e
            throw e
        }
    }
}

/** Loads the shipped catalogue from the classpath, once per successful load. */
@Component
class AirportKnowledgeCatalogueSource(private val catalog: AirportCatalog) {
    private val cache = ShippedCatalogueCache {
        AirportKnowledgeCatalogue.loadShipped(
            read = ::classpathText,
            isActiveIata = { iata -> catalog.findByIataCode(iata)?.lifecycleStatus == "ACTIVE" },
        )
    }

    fun catalogue(): AirportKnowledgeCatalogue = cache.get()

    private fun classpathText(path: String): String? =
        AirportKnowledgeCatalogueSource::class.java.classLoader.getResourceAsStream(path)?.use { String(it.readBytes(), Charsets.UTF_8) }

}

/** The read the HTTP layer depends on; the service implements it and tests substitute a fake. */
interface AirportKnowledgeReader {
    fun knowledge(identifier: String, today: LocalDate): AirportKnowledgeDto
}

@Service
class AirportKnowledgeService(
    private val airports: AirportCatalogService,
    private val source: AirportKnowledgeCatalogueSource,
) : AirportKnowledgeReader {
    /** The facts of an airport as of [today]. An airport without recorded facts returns an empty list (all unknown). */
    override fun knowledge(identifier: String, today: LocalDate): AirportKnowledgeDto {
        val iata = requireNotNull(airports.requireByIataCode(identifier).iataCode)
        return AirportKnowledgeDto(source.catalogue().factsOf(iata).map { it.toDto(today) })
    }
}
