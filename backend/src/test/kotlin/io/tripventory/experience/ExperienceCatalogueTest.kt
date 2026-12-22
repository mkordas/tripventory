package io.tripventory.experience

import io.tripventory.experience.api.ExperienceController
import io.tripventory.experience.application.ExperienceCatalogue
import io.tripventory.experience.application.ExperienceGuideParser
import io.tripventory.experience.application.ExperienceGuideService
import io.tripventory.experience.application.requireUniqueExperienceCopyKeys
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import java.util.UUID

/** Startup load of the shipped experience shards with no database: an unknown place answers no guide (`204`). */
class ExperienceCatalogueTest {
    private val catalogue = ExperienceCatalogue(CuratedSightCatalogLoader(), UnescoCatalogLoader())

    @Test
    fun `shipped shards load and an unverified place has no guide`() {
        assertNull(catalogue.guideFor(UUID.fromString("00000000-0000-4000-8000-000000000000"), "en"))
    }

    @Test
    fun `the matterhorn anchor answers exactly the facts its official page states`() {
        val id = CuratedSightCatalogLoader().allEntries.single { it.slug == "matterhorn" }.geoEntityId
        val guide = requireNotNull(catalogue.guideFor(id, "en"))
        assertEquals(listOf("CLEAR_SKY"), guide.signatureConditions)
        assertNull(guide.weatherSensitivity)
        assertEquals(listOf("https://zermatt.swiss/en/discover-experience/must-sees"), guide.sourceUrls)
        assertEquals("2026-12-21", guide.verifiedOn)
        assertNull(guide.bestMonths)
        assertNull(guide.reservation)
    }

    @Test
    fun `the basilica guide requires the timed ticket without giving the whole serial property a guide`() {
        val id = CuratedSightCatalogLoader().allEntries.single { it.slug == "sagrada-familia" }.geoEntityId
        val guide = requireNotNull(catalogue.guideFor(id, "en"))
        assertEquals("REQUIRED", guide.reservation)
        assertEquals(listOf("https://sagradafamilia.org/en/sagrada-familia-ticket"), guide.sourceUrls)
        assertNull(guide.typicalDurationMin)
        assertNull(catalogue.guideFor(UnescoCatalogLoader.entityId("320"), "en"))
    }

    @Test
    fun `the caves guide publishes the standard route duration and steps`() {
        val id = CuratedSightCatalogLoader().allEntries.single { it.slug == "skocjan-caves" }.geoEntityId
        val guide = requireNotNull(catalogue.guideFor(id, "en"))
        assertNull(guide.typicalDurationMin)
        assertTrue(requireNotNull(guide.signatureExperience).contains("October through April"))
        val translations = CuratedSightCatalogLoader.SUPPORTED_LOCALES.map { locale ->
            requireNotNull(catalogue.guideFor(id, locale)?.signatureExperience)
        }
        assertEquals(7, translations.distinct().size)
        assertEquals(guide, catalogue.guideFor(id, "unsupported"))
        assertEquals(listOf("STEPS"), guide.access)
        assertNull(guide.reservation)
    }

    @Test
    fun `locale copy keys cannot be shared across directories`() {
        requireUniqueExperienceCopyKeys(mapOf("anchors" to setOf("signature.one"), "recent" to setOf("signature.two")))
        val error = assertThrows(IllegalArgumentException::class.java) {
            requireUniqueExperienceCopyKeys(
                linkedMapOf("anchors" to setOf("signature.shared"), "recent" to setOf("signature.shared"))
            )
        }
        assertTrue(error.message.orEmpty().contains("'signature.shared'"))
        assertTrue(error.message.orEmpty().contains("'anchors'"))
        assertTrue(error.message.orEmpty().contains("'recent'"))
    }

    @Test
    fun `endpoint rechecks that a guide still belongs to an active attraction`() {
        val id = CuratedSightCatalogLoader().allEntries.single { it.slug == "matterhorn" }.geoEntityId
        val checked = mutableListOf<UUID>()
        var active = true
        val controller = ExperienceController(ExperienceGuideService(catalogue) { checked += it; active })
        val published = controller.experience(id, "pl-PL")
        assertEquals(200, published.statusCode.value())
        assertEquals(listOf(HttpHeaders.ACCEPT_LANGUAGE), published.headers.vary)
        assertEquals(listOf("CLEAR_SKY"), published.body?.signatureConditions)
        active = false
        val retired = controller.experience(id, "en")
        assertEquals(204, retired.statusCode.value())
        assertEquals(listOf(HttpHeaders.ACCEPT_LANGUAGE), retired.headers.vary)
        val missing = controller.experience(UUID(0L, 0L), "en")
        assertEquals(204, missing.statusCode.value())
        assertEquals(listOf(HttpHeaders.ACCEPT_LANGUAGE), missing.headers.vary)
        assertEquals(listOf(id, id), checked, "No database lookup is needed for an entity without guide data")
    }

    private fun fixture(id: String, key: String = "", weather: String = "LOW"): String {
        val columns = MutableList(15) { "" }
        columns[0] = id
        columns[5] = key
        columns[7] = weather
        columns[13] = "https://example.test/"
        columns[14] = "2025-01-01"
        return ExperienceGuideParser.HEADER + "\n" + columns.joinToString("\t")
    }

    @Test
    fun `empty facts still require a unique known canonical attraction`() {
        val blank = fixture("skocjan-caves", weather = "")
        catalogue.validate(mapOf("one" to blank), emptyMap())
        assertThrows(IllegalArgumentException::class.java) {
            catalogue.validate(mapOf("one" to fixture("unknown-sight", weather = "")), emptyMap())
        }
        listOf("skocjan-caves", "unesco-390").forEach { duplicate ->
            assertThrows(IllegalArgumentException::class.java) {
                catalogue.validate(mapOf("one" to blank, "two" to fixture(duplicate)), emptyMap())
            }
        }
    }

    @Test
    fun `unknown identities and duplicate canonical aliases fail before publication`() {
        listOf("not-a-real-attraction", "unesco-99999999").forEach { id ->
            assertThrows(IllegalArgumentException::class.java) {
                catalogue.validate(mapOf("test" to fixture(id)), emptyMap())
            }
        }
        val error = assertThrows(IllegalArgumentException::class.java) {
            catalogue.validate(mapOf("one" to fixture("skocjan-caves"), "two" to fixture("unesco-390")), emptyMap())
        }
        assertTrue(error.message.orEmpty().contains("one.tsv"))
        assertTrue(error.message.orEmpty().contains("two.tsv"))
    }

    @Test
    fun `all seven translations are required with no blank orphan or misplaced keys`() {
        val shards = mapOf("test" to fixture("matterhorn", "tip"))
        val valid = CuratedSightCatalogLoader.SUPPORTED_LOCALES.associateWith { mapOf("tip" to "copy") }
        catalogue.validate(shards, mapOf("test" to valid))
        listOf(valid - "pl", valid + ("pl" to mapOf("tip" to " ")),
            valid + ("pl" to mapOf("tip" to "copy", "unused" to "unused"))).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                catalogue.validate(shards, mapOf("test" to invalid))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            catalogue.validate(shards, mapOf("test" to valid, "orphan" to valid))
        }
    }
}
