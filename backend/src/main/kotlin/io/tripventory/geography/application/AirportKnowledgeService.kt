package io.tripventory.geography.application

import io.tripventory.shared.api.AirportFactDto
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.resources.Utf8Properties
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

    /** A broken shipped shard is a server fault (500), not a client error: it is reported as an IllegalStateException. */
    private fun load(): AirportKnowledgeCatalogue = try {
        val keysByShard = SHARDS.associateWith { shard ->
            AirportKnowledgeCatalogue.requireLocaleParity(
                shard,
                LOCALES.associateWith { locale ->
                    Utf8Properties.parseStrict(resource("catalogue/airport-knowledge-i18n/$shard/$locale.properties")).keys
                },
            )
        }
        val shards = SHARDS.map { AirportKnowledgeShard(it, resource("catalogue/airport-knowledge/$it.tsv")) }
        AirportKnowledgeCatalogue.parse(
            shards = shards,
            isActiveIata = { iata -> catalog.findByIataCode(iata)?.lifecycleStatus == "ACTIVE" },
            hasLocalizedKey = { shard, key -> keysByShard[shard]?.contains(key) == true },
        )
    } catch (e: IllegalArgumentException) {
        throw IllegalStateException("Airport Knowledge catalogue is invalid: ${e.message}", e)
    }

    private fun resource(path: String): String {
        val stream = checkNotNull(AirportKnowledgeCatalogueSource::class.java.classLoader.getResourceAsStream(path)) {
            "Missing $path"
        }
        return String(stream.use { it.readBytes() }, Charsets.UTF_8)
    }

    private companion object {
        val SHARDS = listOf("anchors", "top-001-050", "top-051-100", "top-101-200")
        val LOCALES = listOf("de", "en", "es", "fr", "it", "pl", "pt")
    }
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
