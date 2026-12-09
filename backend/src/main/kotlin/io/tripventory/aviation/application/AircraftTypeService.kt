package io.tripventory.aviation.application

import io.tripventory.shared.api.AircraftTypeDto
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service

/** The aircraft catalogue as shipped in `catalogue/aircraft-types.tsv`, for the Personal Aircraft Fleet shelf (TV-225). Static, so parsed once. */
@Service
class AircraftTypeService {
    private val types: List<AircraftTypeDto> by lazy {
        val text = ClassPathResource("catalogue/aircraft-types.tsv").inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        AircraftCatalog.parse(text).map { AircraftTypeDto(it.icao, "${it.manufacturer} ${it.model}", it.produced, it.classic) }
    }

    fun all(): List<AircraftTypeDto> = types
}
