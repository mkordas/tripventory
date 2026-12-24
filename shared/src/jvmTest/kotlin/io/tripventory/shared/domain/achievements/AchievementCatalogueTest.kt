package io.tripventory.shared.domain.achievements

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.resources.Utf8Properties
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Validates the shipped catalogue files; the Gradle working directory is the `shared` module. */
class AchievementCatalogueTest {
    private val catalogueDir = File("../backend/src/main/resources/catalogue").canonicalFile.also {
        check(it.isDirectory) { "Catalogue directory not found at ${it.path}; run this test from the shared module (Gradle does)" }
    }

    private val manifest: AchievementManifest
        get() = AchievementManifest.parse(File(catalogueDir, "achievements.json").readText())

    @Test
    fun shippedManifestParsesWithCollectorLaddersAndCompletionMilestones() {
        assertEquals(45, manifest.families.count { !it.oneShot })
        assertEquals(24, manifest.families.count { it.oneShot })
        manifest.families.forEach { family ->
            if (family.oneShot) assertEquals(1, family.tiers.size)
            else assertEquals(RarityTier.entries, family.tiers.map { it.tier }, "family ${family.id}")
        }
        val kinds = File(catalogueDir, "sets/unesco-kinds.tsv").readLines()
            .filter { it.firstOrNull()?.isDigit() == true }.groupingBy { it.substringAfter('\t') }.eachCount()
        kinds.forEach { (kind, count) ->
            assertEquals(count, manifest.setsById.getValue("UNESCO_$kind").total)
        }
        assertEquals(kinds.values.sum(), manifest.setsById.getValue("UNESCO_SITES").total)
        val completion = manifest.families.single { it.id == "heritage_complete" }
        assertEquals(kinds.values.sum(), completion.tiers.single().threshold)
    }

    @Test
    fun cabinTrophyThresholdsAreDistinctAndUseTheFullRarityLadder() {
        val expected = mapOf(
            100 to RarityTier.UNCOMMON,
            50 to RarityTier.RARE,
            25 to RarityTier.EPIC,
            15 to RarityTier.LEGENDARY,
            5 to RarityTier.MYTHIC,
        )
        val actual = manifest.families.filter { it.id.startsWith("cabin_under_") }
        assertEquals(expected.keys.map { "cabin_under_$it" }.toSet(), actual.map { it.id }.toSet())
        expected.forEach { (limit, rarity) ->
            val family = actual.single { it.id == "cabin_under_$limit" }
            assertEquals("FLOWN_AIRCRAFT_SEATS_LT_$limit", family.setId)
            assertTrue(family.oneShot)
            assertEquals(rarity, family.tiers.single().tier)
            assertEquals(1, family.tiers.single().threshold)
        }
    }

    @Test
    fun polishAndEnglishFamilyTitlesMatchTheUi() {
        val uiDir = File("../composeApp/src/commonMain/composeResources/files/i18n")
        listOf("en", "pl").forEach { locale ->
            val backend = Utf8Properties.parseStrict(File(catalogueDir, "achievements-i18n/$locale.properties").readText())
            val ui = Utf8Properties.parseStrict(File(uiDir, "$locale.properties").readText())
            manifest.families.forEach { family ->
                assertEquals(backend.getValue(family.titleKey), ui.getValue(family.titleKey), "$locale: ${family.id}")
            }
        }
    }

    @Test
    fun everyFamilyTitleKeyIsTranslatedInAllSevenLocales() {
        val locales = listOf("en", "pl", "de", "es", "fr", "it", "pt")
        val keysByLocale = locales.associateWith { locale ->
            Utf8Properties.parseStrict(File(catalogueDir, "achievements-i18n/$locale.properties").readText()).keys
        }
        val expected = manifest.families.map { it.titleKey }.toSet()
        locales.forEach { locale ->
            assertTrue(keysByLocale.getValue(locale).containsAll(expected), "missing title keys in $locale")
        }
        assertEquals(expected, keysByLocale.getValue("en").filter { it.startsWith("achievement.family.") }.toSet())
    }
}
