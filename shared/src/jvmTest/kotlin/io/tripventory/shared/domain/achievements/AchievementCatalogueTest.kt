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
    fun shippedManifestParsesWithEighteenFamiliesOfSixTiers() {
        assertEquals(18, manifest.families.size)
        manifest.families.forEach { family ->
            assertEquals(RarityTier.entries, family.tiers.map { it.tier }, "family ${family.id}")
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
