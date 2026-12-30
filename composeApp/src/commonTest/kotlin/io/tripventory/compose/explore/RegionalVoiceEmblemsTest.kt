package io.tripventory.compose.explore

import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegionalVoiceEmblemsTest {
    @Test
    fun allStagedEditionsHaveUnique24dpEmblemsWithPathData() {
        val expectedCodes = setOf(
            "catalan-quartet",
            "celtic-six",
            "cantonese-arc",
            "french-footsteps",
            "tamil-triangle",
            "papiamento-trio",
            "german-trails",
        )
        assertEquals(expectedCodes, RegionalVoiceEmblems.STAGED_EMBLEM_CODES)

        val names = mutableSetOf<String>()
        for (code in expectedCodes) {
            val icon = assertNotNull(RegionalVoiceEmblems.forEdition(code), "Missing emblem for $code")
            assertEquals(24.dp, icon.defaultWidth)
            assertEquals(24.dp, icon.defaultHeight)
            assertEquals(24f, icon.viewportWidth)
            assertEquals(24f, icon.viewportHeight)
            assertTrue(names.add(icon.name), "Duplicate emblem name ${icon.name}")
            val hasPath = hasNonEmptyPath(icon.root)
            assertTrue(hasPath, "Emblem $code has empty path nodes")
        }
        assertNull(RegionalVoiceEmblems.forEdition("unknown-regional-edition"))
    }

    private fun hasNonEmptyPath(group: VectorGroup): Boolean =
        group.any { node ->
            when (node) {
                is VectorPath -> node.pathData.isNotEmpty()
                is VectorGroup -> hasNonEmptyPath(node)
                else -> false
            }
        }
}
