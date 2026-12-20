package io.tripventory.experience

import io.tripventory.experience.application.ExperienceCatalogue
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

/** Startup load of the shipped experience shards with no database: an unknown place answers no guide (`204`). */
class ExperienceCatalogueTest {
    private val catalogue = ExperienceCatalogue(CuratedSightCatalogLoader(), UnescoCatalogLoader())

    @Test
    fun `shipped shards load and an unverified place has no guide`() {
        assertNull(catalogue.guideFor(UUID.fromString("00000000-0000-4000-8000-000000000000"), "en"))
    }
}
