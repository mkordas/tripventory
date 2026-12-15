package io.tripventory.compose

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightRelativeDateTest {
    private fun label(start: String, today: String, language: String = "en", status: String = "COMPLETED") =
        flightRelativeDateLabel(LocalDate.parse(start), LocalDate.parse(today), status, UiStrings(UiLanguages.fromTag(language)))

    @Test
    fun `old flights show calendar years and remaining days`() {
        assertEquals("6 years and 228 days ago", label("2020-05-01", "2026-12-15"))
        assertEquals("6 lat i 228 dni temu", label("2020-05-01", "2026-12-15", "pl"))
        assertEquals("2 lata i 1 dzień temu", label("2020-02-28", "2022-03-01", "pl"))
        assertEquals("1 rok temu", label("2020-02-29", "2021-02-28", "pl"))
        assertEquals("1 year and 1 day ago", label("2020-02-29", "2021-03-01"))
        assertEquals("Flew 365 days ago", label("2019-03-01", "2020-02-29"))
    }

    @Test
    fun `relative dates do not claim unconfirmed or cancelled flights were flown`() {
        assertEquals("Flew today", label("2026-12-15", "2026-12-15"))
        assertEquals("Flew yesterday", label("2026-12-14", "2026-12-15"))
        assertEquals("Scheduled tomorrow", label("2026-12-16", "2026-12-15", status = "PLANNED"))
        assertNull(label("2020-05-01", "2026-12-15", status = "CANCELLED"))
        assertNull(label("2020-05-01", "2026-12-15", status = "UNCONFIRMED"))
        assertNull(label("2020-05-01", "2026-12-15", status = "PLANNED"))
        assertEquals("Scheduled tomorrow", label("2026-12-16", "2026-12-15", status = "CONFIRMED"))
        assertEquals("6 years and 228 days ago", label("2020-05-01", "2026-12-15", status = "DIVERTED"))
        assertEquals("12 lat temu", label("2014-12-15", "2026-12-15", "pl"))
        assertEquals("22 lata temu", label("2004-12-15", "2026-12-15", "pl"))
    }

    @Test
    fun `old flight labels resolve in every shipped language`() {
        UiLanguages.supported.forEach { locale ->
            val text = label("2020-05-01", "2026-12-15", locale.code).orEmpty()
            assertTrue(text.contains("6") && text.contains("228") && !text.contains("flightd.") && !text.contains("{"), "${locale.code}: $text")
        }
    }
}
