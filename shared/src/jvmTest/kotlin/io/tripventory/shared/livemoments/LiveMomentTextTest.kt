package io.tripventory.shared.livemoments

import io.tripventory.shared.resources.Utf8Properties
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LiveMomentTextTest {
    private val catalogueDir = File("../backend/src/main/resources/catalogue").canonicalFile
    private val templates = LiveMomentText.LOCALES.associateWith { locale ->
        Utf8Properties.parseStrict(File(catalogueDir, "live-moments-i18n/$locale.properties").readText())
    }
    private val keys = LiveMomentKind.entries.map { "live.${it.name}" } +
        listOf("live.digest", "live.generic", "live.countries", "live.completed")
    private val placeholder = Regex("\\{[A-Za-z]+}")
    private val allowedPlaceholders = mapOf(
        "live.AT_ATTRACTION" to setOf("{place}", "{time}"),
        "live.ARRIVED_CITY" to setOf("{place}", "{time}"),
        "live.LANDED" to setOf("{place}", "{time}"),
        "live.UPCOMING_COUNTRY" to setOf("{place}"),
        "live.NEW_COUNTRY" to setOf("{ordinal}", "{denominator}", "{place}"),
        "live.COLLECTION_MILESTONE" to setOf("{place}", "{count}"),
        "live.digest" to setOf("{name}", "{count}"),
        "live.generic" to emptySet(),
        "live.countries" to emptySet(),
        "live.completed" to setOf("{place}"),
    )

    @Test
    fun localePacksHaveTheSameKeysAndPlaceholders() {
        val english = templates.getValue("en")
        LiveMomentText.LOCALES.forEach { locale ->
            val pack = templates.getValue(locale)
            assertEquals(keys.toSet(), pack.keys, "keys in $locale")
            keys.forEach { key ->
                val actual = placeholder.findAll(pack.getValue(key)).map { it.value }.toSet()
                assertEquals(allowedPlaceholders.getValue(key), actual, "$key in $locale")
                if (key == "live.digest") {
                    pack.getValue(key).split('|').forEach { form ->
                        val formPlaceholders = placeholder.findAll(form.substringAfter('=')).map { it.value }.toSet()
                        assertEquals(allowedPlaceholders.getValue(key), formPlaceholders, "$key in $locale: ${form.substringBefore('=')}")
                    }
                } else {
                    assertEquals(
                        placeholder.findAll(english.getValue(key)).map { it.value }.toSet(),
                        actual,
                        "$key in $locale",
                    )
                }
            }
        }
    }

    @Test
    fun everyKindRendersInEveryLocale() {
        LiveMomentText.LOCALES.forEach { locale ->
            LiveMomentKind.entries.forEach { kind ->
                val values = when (kind) {
                    LiveMomentKind.AT_ATTRACTION,
                    LiveMomentKind.ARRIVED_CITY,
                    LiveMomentKind.LANDED,
                    -> LiveMomentTextValues(placeName = "Lisbon", localTime = "10:30")
                    LiveMomentKind.UPCOMING_COUNTRY -> LiveMomentTextValues(placeName = "Portugal")
                    LiveMomentKind.NEW_COUNTRY -> LiveMomentTextValues(
                        placeName = "Portugal",
                        ordinal = 44,
                        denominator = 193,
                    )
                    LiveMomentKind.COLLECTION_MILESTONE -> LiveMomentTextValues(
                        placeName = "Nordic countries",
                        count = 5,
                    )
                }
                val text = assertNotNull(
                    LiveMomentText.renderMoment(kind, values, templates, locale),
                    "$kind in $locale",
                )
                assertFalse(placeholder.containsMatchIn(text), "$kind in $locale")
            }
        }
    }

    @Test
    fun newCountryUsesTheRequiredEnglishAndPolishText() {
        val values = LiveMomentTextValues(placeName = "Portugal", ordinal = 44, denominator = 193)
        assertEquals("Country #44 of 193: Portugal", LiveMomentText.renderMoment(LiveMomentKind.NEW_COUNTRY, values, templates, "en"))
        assertEquals("Kraj nr 44 z 193: Portugalia", LiveMomentText.renderMoment(LiveMomentKind.NEW_COUNTRY, values.copy(placeName = "Portugalia"), templates, "pl"))
        assertEquals(
            "Maria · Country #44 of 193: Portugal",
            LiveMomentText.renderMoment(LiveMomentKind.NEW_COUNTRY, values.copy(displayName = "Maria"), templates, "en"),
        )
    }

    @Test
    fun digestUsesTheCorrectPluralForm() {
        val expected = mapOf(
            "en" to Triple("Maria · 1 new moment", "Maria · 2 new moments", "Maria · 5 new moments"),
            "pl" to Triple("Maria · 1 nowa chwila na żywo", "Maria · 2 nowe chwile na żywo", "Maria · 5 nowych chwil na żywo"),
            "de" to Triple("Maria · 1 neuer Live-Moment", "Maria · 2 neue Live-Momente", "Maria · 5 neue Live-Momente"),
            "es" to Triple("Maria · 1 momento en directo", "Maria · 2 momentos en directo", "Maria · 5 momentos en directo"),
            "fr" to Triple("Maria · 1 nouveau moment en direct", "Maria · 2 nouveaux moments en direct", "Maria · 5 nouveaux moments en direct"),
            "it" to Triple("Maria · 1 nuovo momento in diretta", "Maria · 2 nuovi momenti in diretta", "Maria · 5 nuovi momenti in diretta"),
            "pt" to Triple("Maria · 1 novo momento em direto", "Maria · 2 novos momentos em direto", "Maria · 5 novos momentos em direto"),
        )
        expected.forEach { (locale, forms) ->
            val (one, two, five) = forms
            assertEquals(one, LiveMomentText.renderDigest(1, "Maria", templates, locale), "one in $locale")
            assertEquals(two, LiveMomentText.renderDigest(2, "Maria", templates, locale), "two in $locale")
            assertEquals(five, LiveMomentText.renderDigest(5, "Maria", templates, locale), "five in $locale")
        }
        assertEquals("Maria · 12 nowych chwil na żywo", LiveMomentText.renderDigest(12, "Maria", templates, "pl"))
        assertEquals("Maria · 22 nowe chwile na żywo", LiveMomentText.renderDigest(22, "Maria", templates, "pl"))
    }

    @Test
    fun ordinalsUseLocaleNumberFormatting() {
        val values = LiveMomentTextValues(placeName = "Portugal", ordinal = 12345, denominator = 19300)
        assertEquals("Country #12,345 of 19,300: Portugal", LiveMomentText.renderMoment(LiveMomentKind.NEW_COUNTRY, values, templates, "en"))
        assertEquals(
            "Kraj nr 12${160.toChar()}345 z 19${160.toChar()}300: Portugalia",
            LiveMomentText.renderMoment(LiveMomentKind.NEW_COUNTRY, values.copy(placeName = "Portugalia"), templates, "pl"),
        )
    }

    @Test
    fun substitutionFailsClosedAndDoesNotRescanInsertedText() {
        val values = LiveMomentTextValues(placeName = "Odd {place} Field", localTime = "10:30")
        assertEquals("At Odd {place} Field at 10:30", LiveMomentText.renderMoment(LiveMomentKind.AT_ATTRACTION, values, templates, "en"))
        assertNull(LiveMomentText.renderMoment(LiveMomentKind.AT_ATTRACTION, values.copy(localTime = null), templates, "en"))
        assertNull(LiveMomentText.renderMoment(LiveMomentKind.AT_ATTRACTION, values, templates - "pl", "pl"))
        assertEquals("Na miejscu: Odd {place} Field · 10:30", LiveMomentText.renderMoment(LiveMomentKind.AT_ATTRACTION, values, templates - "en", "pl"))
    }

    @Test
    fun blankRequiredValuesFailClosedButOptionalNameCanBeOmitted() {
        val valid = LiveMomentTextValues(placeName = "Kraków", localTime = "10:30")
        for (locale in LiveMomentText.LOCALES) {
            for (blank in listOf("", " ", "\t")) {
                assertNull(LiveMomentText.renderMoment(LiveMomentKind.AT_ATTRACTION, valid.copy(placeName = blank), templates, locale))
                assertNull(LiveMomentText.renderMoment(LiveMomentKind.AT_ATTRACTION, valid.copy(localTime = blank), templates, locale))
                assertNull(LiveMomentText.renderDigest(1, blank, templates, locale))
                assertEquals(
                    LiveMomentText.renderMoment(LiveMomentKind.AT_ATTRACTION, valid, templates, locale),
                    LiveMomentText.renderMoment(LiveMomentKind.AT_ATTRACTION, valid.copy(displayName = blank), templates, locale),
                )
            }
        }
        assertEquals("Na miejscu: Kraków · 10:30", LiveMomentText.renderMoment(LiveMomentKind.AT_ATTRACTION, valid, templates, "pl"))
    }

    @Test
    fun rejectsImpossibleCountryAndNegativeCountsWithoutInventingText() {
        val valid = LiveMomentTextValues(placeName = "Portugal", ordinal = 44, denominator = 193)
        for (locale in LiveMomentText.LOCALES) {
            for (ordinal in listOf(Int.MIN_VALUE, -1, 0, 194)) {
                assertNull(LiveMomentText.renderMoment(LiveMomentKind.NEW_COUNTRY, valid.copy(ordinal = ordinal), templates, locale))
            }
            assertNull(LiveMomentText.renderMoment(LiveMomentKind.NEW_COUNTRY, valid.copy(denominator = 0), templates, locale))
            for (count in listOf(Int.MIN_VALUE, -1)) {
                assertNull(LiveMomentText.renderDigest(count, "Maria", templates, locale))
                assertNull(LiveMomentText.renderMoment(LiveMomentKind.COLLECTION_MILESTONE, LiveMomentTextValues(placeName = "Collection", count = count), templates, locale))
            }
        }
    }

    @Test
    fun upcomingCountryDescribesTravelNotVisitCredit() {
        val values = LiveMomentTextValues(placeName = "Japan")
        assertEquals("On the way to a new country: Japan", LiveMomentText.renderMoment(LiveMomentKind.UPCOMING_COUNTRY, values, templates, "en"))
        assertEquals("W drodze do nowego kraju: Japonia", LiveMomentText.renderMoment(LiveMomentKind.UPCOMING_COUNTRY, values.copy(placeName = "Japonia"), templates, "pl"))
        assertEquals("Przyjazd: Kraków · 10:30", LiveMomentText.renderMoment(LiveMomentKind.ARRIVED_CITY, LiveMomentTextValues(placeName = "Kraków", localTime = "10:30"), templates, "pl"))
    }

    @Test
    fun unsupportedLocaleFallsBackToEnglish() {
        assertEquals("New live moment", LiveMomentText.renderGeneric(templates, "xx"))
        assertEquals("New live moment", LiveMomentText.renderGeneric(templates, "en-US"))
    }

    /** The Live Odyssey page (TV-1053) renders moments from copies of the server templates in the client packs. */
    @Test
    fun clientPacksCarryTheSameMomentTemplatesAsTheServer() {
        val clientDir = File("../composeApp/src/commonMain/composeResources/files/i18n").canonicalFile
        val momentKeys = LiveMomentKind.entries.map { "live.${it.name}" } + "live.completed"
        LiveMomentText.LOCALES.forEach { locale ->
            val client = Utf8Properties.parseStrict(File(clientDir, "$locale.properties").readText())
            momentKeys.forEach { key ->
                assertEquals(templates.getValue(locale).getValue(key), client[key], "$key in $locale")
            }
        }
    }
}
