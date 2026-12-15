package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class UnescoPinCategoryTest {
    @Test
    fun `sites get a pin that fits their kind`() {
        val expected = mapOf(
            "Ancient City of Polonnaruwa" to "RUINS",
            "Timgad" to null,
            "Mathildenhöhe Darmstadt" to "MONUMENT",
            "ShUM Sites of Speyer, Worms and Mainz" to "SACRED",
            "Messel Pit Fossil Site" to "LANDSCAPE",
            "Wieliczka Salt Mine" to "INDUSTRIAL",
            "Wooden Churches of the Slovak part of the Carpathian Mountain Area" to "SACRED",
            "Bourges Cathedral" to "SACRED",
            "Monasteries of Haghpat and Sanahin" to "SACRED",
            "Wartburg Castle" to "CASTLE",
            "Old Walled City of Shibam" to "CASTLE",
            "Medina of Tunis" to "OLD_TOWN",
            "Historic Centre of Urbino" to "OLD_TOWN",
            "Canal du Midi" to "INDUSTRIAL",
            "Rock Drawings in Valcamonica" to "PREHISTORIC",
            "Great Smoky Mountains National Park" to "NATIONAL_PARK",
            "Białowieża Forest" to "NATIONAL_PARK",
            "Golestan Palace" to "MONUMENT",
            "Zagori Cultural Landscape" to "LANDSCAPE",
            "Vjetrenica Cave, Ravno" to "CAVE",
            "Galápagos Islands" to "ISLAND",
            "Frontiers of the Roman Empire – The Lower German Limes" to "RUINS"
        )
        expected.forEach { (name, code) -> assertEquals(code, UnescoPinCategory.classify(name), name) }
    }

    @Test
    fun `collection hint refines only generic categories`() {
        assertEquals("ISLAND", UnescoPinCategory.collectionHint("LANDMARK", "Galápagos Islands"))
        assertEquals("OLD_TOWN", UnescoPinCategory.collectionHint("LANDMARK", "City of Quito"))
        assertEquals("SACRED", UnescoPinCategory.collectionHint("LANDMARK", "Aachen Cathedral"))
        assertEquals("RUINS", UnescoPinCategory.collectionHint(null, "Petra"))
        assertEquals("CASTLE", UnescoPinCategory.collectionHint("LANDMARK", "Great Wall of China"))
        assertEquals("MONUMENT", UnescoPinCategory.collectionHint("LANDMARK", "Louvre Museum"))
        assertEquals("SACRED", UnescoPinCategory.collectionHint("LANDMARK", "Notre-Dame de Paris"))
        assertEquals(null, UnescoPinCategory.collectionHint("PARK", "Glacier National Park"))
        assertEquals(null, UnescoPinCategory.collectionHint("LANDMARK", "Timgad"))
    }

    @Test
    fun `rule order puts ruins and churches apart`() {
        assertEquals("RUINS", UnescoPinCategory.classify("Archaeological Area of Pompeii"))
        assertEquals("SACRED", UnescoPinCategory.classify("Romanesque Churches of the Vall de Boí"))
    }
}
