package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StoryFlagRenderingTest {
    @Test
    fun regionalIndicatorsUseOnlyCanonicalAvailableArtwork() {
        assertEquals("IT", regionalFlagIso2("🇮🇹"))
        assertEquals("PL", regionalFlagIso2("🇵🇱"))
        assertNull(regionalFlagIso2("IT"))
        assertNull(regionalFlagIso2("🇮"))
        assertNull(regionalFlagIso2("🇮A"))
        assertEquals("ITA", tripFlagArtworkKey("🇮🇹"))
        assertEquals("AUT", tripFlagArtworkKey("🇦🇹"))
        assertEquals("POL", tripFlagArtworkKey("🇵🇱"))
        assertEquals("NORWAY", tripFlagArtworkKey("🇳🇴"))
        assertEquals("ITA", tripFlagArtworkKey("asset:ITA"))
        assertNull(tripFlagArtworkKey("🇫🇷"))
        assertNull(tripFlagArtworkKey("asset:NOT_REAL"))
        assertNull(tripFlagArtworkKey("🇧🇶"))
    }
}
