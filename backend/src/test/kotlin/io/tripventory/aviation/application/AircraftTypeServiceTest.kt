package io.tripventory.aviation.application

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AircraftTypeServiceTest {
    @Test
    fun servesEveryCatalogueRowWithALabel() {
        val all = AircraftTypeService().all()
        assertTrue(all.size > 100)
        assertTrue(all.all { it.label.isNotBlank() && it.produced > 0 })
        assertEquals(all.size, all.map { it.icao }.toSet().size)
    }
}
