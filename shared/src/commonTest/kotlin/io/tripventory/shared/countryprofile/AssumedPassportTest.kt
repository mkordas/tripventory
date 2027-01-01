package io.tripventory.shared.countryprofile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AssumedPassportTest {
    @Test
    fun `language and region imply a passport until the traveller decides`() {
        assertEquals("PL", assumedPassport("pl", "en-US"))
        assertEquals("AT", assumedPassport("de", "de-AT"))
        assertEquals("DE", assumedPassport("de", "en-US"))
        assertEquals("GB", assumedPassport("en", "en-GB"))
        assertEquals("BR", assumedPassport("pt", "pt_BR"))
        assertNull(assumedPassport("en", "en"))

        assertEquals("FR", TravellerSettingsDto(passportNationalities = listOf("FR")).activePassport("pl", "pl-PL"))
        assertNull(TravellerSettingsDto(passportDeclined = true).activePassport("pl", "pl-PL"))
    }
}
