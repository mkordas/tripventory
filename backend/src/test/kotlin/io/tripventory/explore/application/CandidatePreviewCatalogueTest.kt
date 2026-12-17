package io.tripventory.explore.application

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CandidatePreviewCatalogueTest {
    @Test
    fun `snapshot includes all mapped candidates with unique research and known canonical identities`() {
        val snapshot = CandidatePreviewCatalogue().snapshot
        assertTrue(snapshot.places.size >= 3000)
        assertEquals(64, snapshot.revision.length)
        assertEquals(snapshot.places.size, snapshot.places.map { it.id }.toSet().size)
        val known = snapshot.places.mapNotNull { it.canonicalIdentity }
        assertTrue(known.isNotEmpty())
        assertEquals(known.size, known.toSet().size)
        assertTrue(snapshot.places.all { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 })
        assertEquals("9/11 Memorial", snapshot.places.first { it.id == "9-11-memorial" }.name)
    }
}
