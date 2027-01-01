package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

class CollectionActionPaintTest {
    private fun crop(name: String): BufferedImage =
        requireNotNull(javaClass.getResourceAsStream("/collection-action/$name.png")).use { ImageIO.read(it) }

    @Test
    @Tag("smoke")
    fun `exact synthetic collection failure distinguishes the actual search and add ink from stale shelves`() {
        // Run 53185397847, exact synthetic screenshot: option ink at y988;
        // original click at y716. Crops are only paint evidence, not bounds evidence.
        assertTrue(CollectionActionPaintWitness.hasField(crop("actual-field")))
        assertFalse(CollectionActionPaintWitness.hasField(crop("stale-field")))
        assertTrue(CollectionActionPaintWitness.hasOption(crop("actual-option")))
        assertFalse(CollectionActionPaintWitness.hasOption(crop("stale-option")))
        assertFalse(CollectionActionPaintWitness.hasOption(crop("other-add")))
    }
}
