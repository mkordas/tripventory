package io.tripventory.experience.application

import io.tripventory.shared.api.TravelAdvisoryLevel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ExperienceTextsTest {
    private fun resource(path: String): String? = javaClass.getResource("/$path")?.readText()

    @Test
    fun `falls back to English until the queue has published a locale`() {
        val files = mutableMapOf(
            "catalogue/experience-editorial/text-01/en.properties" to "experience.tip.a=Go early\n",
            "catalogue/experience-editorial/text-01/pl.properties" to "experience.tip.a=Idź rano\n",
        )
        assertEquals("Go early", ExperienceTexts.load(files::get).of("curated:a", "tip", "de-DE"))
        files["catalogue/experience-i18n/text-01/de.properties"] = "experience.tip.a=Früh gehen\n"
        val texts = ExperienceTexts.load(files::get)
        assertEquals("Früh gehen", texts.of("curated:a", "tip", "de-DE"))
        assertEquals("Idź rano", texts.of("curated:a", "tip", "pl"))
        assertNull(texts.of("curated:a", "view", "pl"))
    }

    @Test
    fun `rejects copy authored in only one editorial language`() {
        val files = mapOf("catalogue/experience-editorial/text-01/en.properties" to "experience.tip.a=Go early\n")
        assertThrows(IllegalArgumentException::class.java) { ExperienceTexts.load(files::get) }
    }

    @Test
    fun `every shipped attraction has a description and a tip`() {
        val source = ExperienceCatalogueSource()
        val today = LocalDate.now(java.time.ZoneOffset.UTC)
        val ids = source.boundEntityIds
        assertTrue(ids.size > 1_500)
        ids.forEach { id ->
            val guide = requireNotNull(source.buildGuide(id, "pl", today))
            assertNotNull(guide.signatureExperience ?: guide.estimatedProfile?.about, "$id has no description")
            assertNotNull(guide.proTip ?: guide.estimatedProfile?.proTip, "$id has no tip")
        }
    }

    @Test
    fun `guide copy for an estimated sight stays apart from sourced fields`() {
        val source = ExperienceCatalogueSource()
        val id = requireNotNull(resource("catalogue/experience-identities.tsv")).lineSequence()
            .first { it.startsWith("unesco:1229\t") }.substringAfter('\t')
        val guide = requireNotNull(source.buildGuide(java.util.UUID.fromString(id), "pl", LocalDate.now(java.time.ZoneOffset.UTC)))
        assertNull(guide.signatureExperience)
        assertTrue(guide.factors.isEmpty())
        val estimate = requireNotNull(guide.estimatedProfile)
        assertNotNull(estimate.about)
        assertTrue(estimate.factors.isNotEmpty() && estimate.factors.all { it.sourceUrls.isEmpty() && it.verifiedOn.isEmpty() })
        assertEquals(TravelAdvisoryLevel.DO_NOT_TRAVEL, guide.advisory?.level)
    }

    @Test
    fun `editorial caution does not repeat undated official warning categories`() {
        val texts = ExperienceTexts.load(::resource)
        for (ref in listOf("190", "1400", "1475", "1745")) {
            val placeKey = "unesco:$ref"
            assertEquals(
                "Check current official travel advice before planning a visit; avoid travel where restrictions apply.",
                texts.of(placeKey, "tip", "en"),
            )
            assertEquals(
                "Przed planowaniem wizyty sprawdź aktualne oficjalne zalecenia; unikaj podróży tam, gdzie obowiązują ograniczenia.",
                texts.of(placeKey, "tip", "pl"),
            )
        }
    }

    @Test
    fun `travel advice goes stale instead of staying current forever`() {
        val advisories = TravelAdvisories.parse(
            "# strict-alert-status-v2\nplace_key\tlevel\tsource\tchecked_on\n" +
                "unesco:1\tDO_NOT_TRAVEL\thttps://www.gov.uk/foreign-travel-advice/syria\t2026-01-01\n" +
                "unesco:2\tNO_WARNING\thttps://www.gov.uk/foreign-travel-advice/spain\t2026-01-01\n",
        )
        val fresh = requireNotNull(advisories.of("unesco:1", LocalDate.of(2026, 2, 15)))
        assertEquals(TravelAdvisoryLevel.DO_NOT_TRAVEL, fresh.level)
        assertTrue(!fresh.stale)
        assertTrue(requireNotNull(advisories.of("unesco:1", LocalDate.of(2026, 2, 16))).stale)
        assertEquals(TravelAdvisoryLevel.NO_WARNING, advisories.of("unesco:2", LocalDate.of(2026, 2, 15))?.level)
        assertNull(advisories.of("unesco:2", LocalDate.of(2026, 2, 16)))
        assertNull(advisories.of("unesco:2", LocalDate.of(2025, 12, 31)))
        val legacy = TravelAdvisories.parse(
            "place_key\tlevel\tsource\tchecked_on\n" +
                "unesco:1\tDO_NOT_TRAVEL\thttps://www.gov.uk/foreign-travel-advice/syria\t2026-01-01\n" +
                "unesco:2\tNO_WARNING\thttps://www.gov.uk/foreign-travel-advice/spain\t2026-01-01\n",
        )
        assertNull(legacy.of("unesco:2", LocalDate.of(2026, 1, 1)))
        assertTrue(requireNotNull(legacy.of("unesco:1", LocalDate.of(2026, 1, 1))).stale)
        assertNotNull(TravelAdvisories.parse(requireNotNull(resource("catalogue/travel-advisory.tsv"))))
    }
}
