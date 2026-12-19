package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UiStringsTest {
    @Test
    fun `every shipped locale has a complete non-key translation for every UI string`() {
        assertEquals(setOf("en", "pl", "de", "es", "fr", "it", "pt"), UiLanguages.supported.map { it.code }.toSet())
        assertTrue(UiStrings.requiredKeys.size >= 350, "Expected externalized i18n .properties packs to load all UI keys")
        assertTrue(UiText.NAV_OVERVIEW in UiStrings.requiredKeys)
        assertTrue(UiText.NAV_FLIGHTS in UiStrings.requiredKeys)
        assertTrue(UiText.NAV_ROAD_TRIPS in UiStrings.requiredKeys)
        assertTrue(UiText.NAV_EXPLORE in UiStrings.requiredKeys)
        assertTrue(UiText.NAV_ACHIEVEMENTS_COMPACT in UiStrings.requiredKeys)

        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            val raw = strings.ownTranslations()
            assertEquals(UiStrings.requiredKeys, raw.keys, "Key parity for ${locale.code}")
            UiStrings.requiredKeys.forEach { key ->
                val value = raw.getValue(key)
                assertTrue(value.isNotBlank() && value != key, "Missing ${locale.code} translation for $key")
            }
        }
    }

    @Test
    fun `every shipped translation preserves the English numbered parameters without fallback`() {
        val placeholder = Regex("\\{\\d+}")
        fun parameters(value: String): List<String> = placeholder.findAll(value).map { it.value }.toList().sorted()
        val expected = UiStrings(UiLanguages.fromTag("en")).ownTranslations().mapValues { parameters(it.value) }
        val errors = buildList {
            UiLanguages.supported.filter { it.code != "en" }.forEach { locale ->
                val translated = UiStrings(locale).ownTranslations()
                expected.forEach { (key, englishParameters) ->
                    val localizedParameters = translated[key]?.let(::parameters)
                    if (localizedParameters != englishParameters) {
                        add("${locale.code}: $key expected $englishParameters, found $localizedParameters")
                    }
                }
            }
        }
        assertTrue(errors.isEmpty(), "${errors.size} translation parameter mismatches: ${errors.take(24).joinToString("; ")}")
    }

    @Test
    fun `compact counts read correctly for zero singular and plural values`() {
        val pl = UiStrings(UiLanguages.fromTag("pl"))
        val en = UiStrings(UiLanguages.fromTag("en"))
        listOf(0, 1, 2, 5, 12, 21, 22, 101).forEach { count ->
            assertEquals("Loty: $count", pl.text("records.value_times", count))
            assertEquals("Flights: $count", en.text("records.value_times", count))
            assertEquals("Kraje: $count", pl.text("road.hl_countries", count))
            assertEquals("Countries: $count", en.text("road.hl_countries", count))
            assertEquals("Podróże: $count", pl.text("road.hl_trips", count))
            assertEquals("Trips: $count", en.text("road.hl_trips", count))
            assertEquals("Loty: $count", pl.text("overview.stat_flights_count", count))
            assertEquals("Flights: $count", en.text("overview.stat_flights_count", count))
            assertEquals("Miejsca: $count · Podróże: $count", pl.text("road.city_trips", count, count))
            assertEquals("Places: $count · Trips: $count", en.text("road.city_trips", count, count))
            assertEquals("Wiersze: $count", pl.text("import_hub.outcome_total", count))
            assertEquals("Rows: $count", en.text("import_hub.outcome_total", count))
            assertEquals("Pozostałe lotniska: $count", pl.text("airport.connections.more", count))
            assertEquals("More airports: $count", en.text("airport.connections.more", count))
        }
    }

    @Test
    fun `Polish copy avoids gendered direct address and first person confirmations`() {
        val raw = UiStrings(UiLanguages.fromTag("pl")).ownTranslations()
        val wordSeparator = Regex("[^A-Za-zĄĆĘŁŃÓŚŹŻąćęłńóśźż]+")
        val forbiddenEndings = listOf("łeś", "łaś", "łbyś", "łabyś")
        val forbiddenConfirmations = setOf("odwiedziłem", "odwiedziłam", "opuściłem", "opuściłam", "byłem", "byłam")
        raw.forEach { (key, value) ->
            val words = value.lowercase().split(wordSeparator)
            assertFalse(words.any { word ->
                forbiddenEndings.any { word.endsWith(it) } || word in forbiddenConfirmations
            }, "Gendered direct address or confirmation in $key: $value")
        }
    }

    @Test
    fun `visit actions distinguish opening the form from saving and missing results from completion`() {
        val pl = UiStrings(UiLanguages.fromTag("pl"))
        val en = UiStrings(UiLanguages.fromTag("en"))
        assertEquals("Dodaj wizytę", pl.text("entity.mark_visited"))
        assertEquals("Zapisz wizytę", pl.text("checkin.confirm"))
        assertEquals("Log visit", en.text("entity.mark_visited"))
        assertEquals("Save visit", en.text("checkin.confirm"))
        listOf(pl, en).forEach { strings ->
            assertFalse(strings.text("entity.set_none_missing") == strings.text("entity.set_complete"))
        }
        // The countdown selects Today, Tomorrow and Yesterday separately; both plural keys only receive >=2.
        listOf(2, 5, 12, 21, 22, 101).forEach { days ->
            assertEquals("Za $days dni", pl.text("flightd.in_days", days))
            assertEquals("Lot $days dni temu", pl.text("flightd.days_ago", days))
            assertEquals("In $days days", en.text("flightd.in_days", days))
            assertEquals("$days days ago", en.text("flightd.days_ago", days))
        }
    }

    @Test
    fun `road trip distance methodology codes localize in every locale without server-side language branches`() {
        fun trip(code: String, measured: Int = 0, missing: Int = 0) = io.tripventory.shared.api.RoadTripDto(
            id = "t", activityId = "a", title = "Trip", captureMode = "HISTORICAL_CITIES", status = "COMPLETED",
            rowVersion = 0, createdAt = "2026-03-04T10:00:00Z", distanceMethodology = code,
            distanceMeasuredLegs = measured, distanceMissingLegs = missing,
        )
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            val texts = listOf(
                localizedDistanceMethodology(strings, trip(io.tripventory.shared.api.RoadTripDistanceMethodology.GPS_TRACK)),
                localizedDistanceMethodology(strings, trip(io.tripventory.shared.api.RoadTripDistanceMethodology.HAVERSINE)),
                localizedDistanceMethodology(strings, trip(io.tripventory.shared.api.RoadTripDistanceMethodology.PARTIAL_HAVERSINE, measured = 3, missing = 1)),
                localizedDistanceMethodology(strings, trip(io.tripventory.shared.api.RoadTripDistanceMethodology.MISSING_COORDINATES)),
                localizedDistanceMethodology(strings, trip(io.tripventory.shared.api.RoadTripDistanceMethodology.UNAVAILABLE)),
            )
            texts.forEach { assertTrue(it.isNotBlank() && !it.startsWith("road.") && !it.startsWith("data."), "${locale.code}: $it") }
            assertEquals(texts.size, texts.toSet().size, "Each methodology needs its own text in ${locale.code}")
            assertTrue(texts[2].contains("3") && texts[2].contains("1"), "Partial text must carry the leg counts in ${locale.code}: ${texts[2]}")
        }
    }

    @Test
    fun `system language resolves from BCP 47 tags and unsupported tags safely fall back to English`() {
        assertEquals("fr", UiLanguages.fromTag("fr-CA").code)
        assertEquals("pt", UiLanguages.fromTag("pt-PT").code)
        assertEquals("pl", UiLanguages.fromTag("pl_PL").code)
        assertEquals("en", UiLanguages.fromTag("ja-JP").code)
        assertEquals("de", UiLanguages.fromCode(UiLanguages.SYSTEM, "de-AT").code)
        assertEquals("fr-CA", UiLanguages.supportedTagOrEnglish("fr-CA"))
        assertEquals("pt-BR", UiLanguages.supportedTagOrEnglish("pt_BR"))
        assertEquals("en", UiLanguages.supportedTagOrEnglish("ja-JP"))
    }

    @Test
    fun `display dates and decimals follow the selected UI locale while API values stay ISO`() {
        assertEquals("June 15, 2027", UiStrings(UiLanguages.fromTag("en")).date("2027-06-15"))
        assertEquals("15.06.2027", UiStrings(UiLanguages.fromTag("pl")).date("2027-06-15"))
        assertEquals("15/06/2027", UiStrings(UiLanguages.fromTag("es")).date("2027-06-15"))
        assertEquals("15.06.2027 · 08:35", UiStrings(UiLanguages.fromTag("de")).dateTime("2027-06-15T08:35:00"))
        assertEquals("12,5", UiStrings(UiLanguages.fromTag("pl")).decimal(12.5))
        assertEquals("12.5", UiStrings(UiLanguages.fromTag("en")).decimal(12.5))
        assertEquals("800.4", UiStrings(UiLanguages.fromTag("en")).decimal(800.426889))
        assertEquals("800,4", UiStrings(UiLanguages.fromTag("pl")).decimal(800.426889))
        assertEquals("-0.4", UiStrings(UiLanguages.fromTag("en")).decimal(-0.42))
        assertEquals("12,345.6", UiStrings(UiLanguages.fromTag("en")).decimal(12345.6))
        assertEquals("12.345", UiStrings(UiLanguages.fromTag("de")).integer(12345L))
        assertEquals("1,234,567", UiStrings(UiLanguages.fromTag("en")).integer(1234567L))
        assertEquals("12\u00A0345", UiStrings(UiLanguages.fromTag("pl")).integer(12345L))
        assertTrue(UiStrings(UiLanguages.fromTag("en")).date("not-a-date") == "not-a-date")
    }

    @Test
    fun `localized text interpolation keeps dynamic data intact`() {
        val polish = UiStrings(UiLanguages.fromTag("pl"))
        assertEquals("Dodano lot LO123 do historii podróży", polish.text(UiTextAviation.FLIGHT_ADDED, "LO123"))
    }

    @Test
    fun `all translation placeholders can be rendered without leaking template markers`() {
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            UiStrings.requiredKeys.forEach { key ->
                val rendered = strings.text(key, "ARG0", "ARG1", "ARG2", "ARG3")
                assertFalse(Regex("\\{\\d+}").containsMatchIn(rendered), "Unfilled template marker in ${locale.code}:$key")
            }
        }
    }

    @Test
    fun `shortMonthName returns 12 distinct localized month labels in every supported locale`() {
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            val labels = (1..12).map { strings.shortMonthName(it) }
            assertEquals(12, labels.distinct().size, "Expected 12 distinct month names for ${locale.code}")
            assertTrue(labels.all { it.isNotBlank() && !it.startsWith("month.short.") })
        }
    }

    @Test
    fun `english copy preserves expected English UI strings and is not overwritten by other locales`() {
        val english = UiStrings(UiLanguages.fromTag("en"))
        assertEquals("Collect the world.", english.text(UiText.APP_TAGLINE))
        assertEquals("Add a flight", english.text(UiTextAviation.FLIGHT_ADD))
        assertEquals("Origin airport or flight number", english.text(UiText.ORIGIN_AIRPORT))
        assertEquals("Destination airport", english.text(UiText.DESTINATION_AIRPORT))
        assertEquals("Search city, airport or IATA code", english.text(UiTextAviation.AIRPORT_SEARCH))
        assertEquals("Departure date", english.text(UiText.DEPARTURE_DATE))
        assertEquals("Search flights", english.text(UiText.SEARCH_FLIGHTS))
        assertEquals("Sync now", english.text(UiText.SYNC_NOW))

        val otherPacks = UiLanguages.supported.filter { it.code != "en" }.map { UiStrings(it) }
        listOf(
            UiTextAviation.FLIGHT_ADD,
            UiTextAviation.FLIGHT_HELP,
            UiText.ORIGIN_AIRPORT,
            UiText.DESTINATION_AIRPORT,
            UiTextAviation.AIRPORT_SEARCH,
            UiText.SEARCH_FLIGHTS,
            UiText.SYNC_NOW
        ).forEach { key ->
            val enText = english.text(key)
            otherPacks.forEach { other ->
                assertFalse(
                    enText == other.text(key),
                    "English text for $key ('$enText') unexpectedly matches ${other.language.code}"
                )
            }
        }
    }
}
