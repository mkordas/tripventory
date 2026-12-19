package io.tripventory.shared.api

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaceArtDtoBackwardCompatibilityTest {
    @Test
    fun `legacy achievement payloads decode without member artwork`() {
        val tier = Json.decodeFromString<AchievementTierDto>(
            """{"tier":"COMMON","threshold":5,"unlocked":true,"evidenceIds":["place-1"]}"""
        )

        assertEquals(emptyList(), tier.evidenceArt)
    }

    @Test
    fun `legacy discovery payloads decode without artwork`() {
        val prompt = Json.decodeFromString<DiscoveryPromptDto>(
            """{"key":"NEARBY_WONDER|place-1","kind":"NEARBY_WONDER","flightId":"flight-1"}"""
        )

        assertNull(prompt.artKey)
    }
}
