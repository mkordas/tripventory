package io.tripventory.aviation.application

import io.tripventory.achievements.application.AircraftSeatMembership
import io.tripventory.shared.api.AircraftTypeDto
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service

/** The aircraft catalogue as shipped in `catalogue/aircraft-types.tsv`, enriched with availability and seat metadata. Static, so parsed once. */
@Service
class AircraftTypeService {
    private val entries: List<AircraftTypeEntry> by lazy {
        val text = ClassPathResource("catalogue/aircraft-types.tsv").inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        AircraftCatalog.parse(text)
    }

    private val availabilityByIcao: Map<String, AircraftAvailabilityEntry> by lazy {
        val text = ClassPathResource("catalogue/aircraft-availability.tsv").inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        AircraftAvailabilityCatalog.parse(text, entries.mapTo(linkedSetOf()) { it.icao })
    }

    private val seatsByIcao by lazy {
        val text = ClassPathResource("catalogue/aircraft-seat-bounds.tsv").inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        AircraftSeatMembership.parseCatalogue(text, entries.mapTo(linkedSetOf()) { it.icao })
    }

    private val types by lazy {
        entries.map { entry ->
            val avail = availabilityByIcao[entry.icao]
            val seat = seatsByIcao[entry.icao]
            AircraftTypeDto(
                icao = entry.icao,
                label = "${entry.manufacturer} ${entry.model}",
                produced = entry.produced,
                classic = entry.classic,
                manufacturer = entry.manufacturer,
                family = entry.family,
                model = entry.model,
                propulsion = entry.propulsion,
                productionStatus = entry.productionStatus,
                availability = avail?.availability ?: "UNKNOWN",
                collectionScope = avail?.collectionScope ?: "EXTENDED",
                seatCapacity = seat?.seats,
                seatBasis = seat?.basis?.name,
            )
        }
    }

    fun all(): List<AircraftTypeDto> = types
    fun catalogueEntries(): List<AircraftTypeEntry> = entries
    fun availabilityEntries(): Map<String, AircraftAvailabilityEntry> = availabilityByIcao
}
