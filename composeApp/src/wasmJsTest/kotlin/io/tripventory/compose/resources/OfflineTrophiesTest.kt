package io.tripventory.compose.resources

import androidx.compose.ui.unit.Density
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageVector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OfflineTrophiesTest {
    @OptIn(ExperimentalResourceApi::class)
    @Test
    fun everyTrophyDecodesWithoutFetchingResources() {
        val trophies = Res.allDrawableResources.filterKeys { it.startsWith("trophy_") }
        assertTrue(trophies.isNotEmpty())
        assertEquals(trophies.values.toSet(), offlineTrophies.keys)
        for ((name, resource) in trophies) {
            val vector = offlineTrophies.getValue(resource).encodeToByteArray().decodeToImageVector(Density(1f))
            assertTrue(vector.root.size > 0, name)
        }
    }
}
