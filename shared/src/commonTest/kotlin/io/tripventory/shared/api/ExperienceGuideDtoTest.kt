package io.tripventory.shared.api

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExperienceGuideDtoTest {
    @Test
    fun omittedFactsStayUnknown() {
        val guide = Json.decodeFromString(ExperienceGuideDto.serializer(), "{}")
        assertNull(guide.reservation)
        assertNull(guide.weatherSensitivity)
        assertNull(guide.sourceUrls)
        assertNull(guide.verifiedOn)
    }

    @Test
    fun localizedEvidenceSurvivesRoundTrip() {
        val guide = ExperienceGuideDto(
            signatureExperience = "Ścieżka przy wodospadzie",
            access = listOf("STEPS"),
            sourceUrls = listOf("https://example.test/route"),
            verifiedOn = "2026-01-01",
        )
        val serializer = ExperienceGuideDto.serializer()
        assertEquals(guide, Json.decodeFromString(serializer, Json.encodeToString(serializer, guide)))
    }
}
