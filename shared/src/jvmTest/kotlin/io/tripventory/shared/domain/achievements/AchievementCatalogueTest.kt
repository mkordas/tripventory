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
        assertEquals(61, manifest.families.count { !it.oneShot })
        assertEquals(20, manifest.families.count { it.oneShot })
        manifest.families.forEach { family ->
            val tiers = family.tiers.map { it.tier }
            if (family.oneShot) {
                assertEquals(1, tiers.size, "one-shot family ${family.id}")
            } else {
                val total = manifest.setsById.getValue(family.setId).total
                val expectedSize = if (total != null && total < RarityTier.entries.size) total else RarityTier.entries.size
                assertEquals(expectedSize, tiers.size, "family ${family.id}")
                val start = RarityTier.entries.indexOf(tiers.first())
                assertTrue(start >= 0 && start + tiers.size <= RarityTier.entries.size, "family ${family.id}")
                assertEquals(RarityTier.entries.subList(start, start + tiers.size), tiers, "family ${family.id}")
            }
        }
        val nl = manifest.families.single { it.id == "airport_completion_nl" }
        assertEquals(
            listOf(
                AchievementTier(RarityTier.COMMON, 1),
                AchievementTier(RarityTier.UNCOMMON, 2),
                AchievementTier(RarityTier.RARE, 3),
                AchievementTier(RarityTier.EPIC, 4),
                AchievementTier(RarityTier.LEGENDARY, 5),
            ),
            nl.tiers,
        )
        val pl = manifest.families.single { it.id == "airport_completion_pl" }
        assertEquals(6, pl.tiers.size)
        assertEquals(AchievementTier(RarityTier.MYTHIC, 15), pl.tiers.last())
        val kinds = File(catalogueDir, "sets/unesco-kinds.tsv").readLines()
            .filter { it.firstOrNull()?.isDigit() == true }.groupingBy { it.substringAfter('\t') }.eachCount()
        kinds.forEach { (kind, count) ->
            assertEquals(count, manifest.setsById.getValue("UNESCO_$kind").total)
        }
        assertEquals(kinds.values.sum(), manifest.setsById.getValue("UNESCO_SITES").total)
        assertEquals("country_seals", manifest.keyedFamilies.single().id)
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
        val allTitleKeys = manifest.families.map { it.titleKey } + manifest.keyedFamilies.map { it.titleKey }
        listOf("en", "pl").forEach { locale ->
            val backend = Utf8Properties.parseStrict(File(catalogueDir, "achievements-i18n/$locale.properties").readText())
            val ui = Utf8Properties.parseStrict(File(uiDir, "$locale.properties").readText())
            allTitleKeys.forEach { key ->
                assertEquals(backend.getValue(key), ui.getValue(key), "$locale: $key")
            }
        }
    }

    @Test
    fun everyFamilyTitleKeyIsTranslatedInAllSevenLocales() {
        val locales = listOf("en", "pl", "de", "es", "fr", "it", "pt")
        val keysByLocale = locales.associateWith { locale ->
            Utf8Properties.parseStrict(File(catalogueDir, "achievements-i18n/$locale.properties").readText()).keys
        }
        val expected = (manifest.families.map { it.titleKey } + manifest.keyedFamilies.map { it.titleKey }).toSet()
        locales.forEach { locale ->
            assertTrue(keysByLocale.getValue(locale).containsAll(expected), "missing title keys in $locale")
        }
        assertEquals(expected, keysByLocale.getValue("en").filter { it.startsWith("achievement.family.") }.toSet())
    }
}
