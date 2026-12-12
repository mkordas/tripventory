package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ProfileFirstNameTest {
    @Test fun givenNameWinsAndIsTrimmed() =
        assertEquals("Zoë", ProfileFirstName.fromGoogleClaims("  Zoë ", "Zoë Quinn Smith"))

    @Test fun fallsBackToFirstWordOfName() =
        assertEquals("Michał", ProfileFirstName.fromGoogleClaims(null, "  Michał   Kordas "))

    @Test fun blankGivenNameFallsBackToName() =
        assertEquals("Ana", ProfileFirstName.fromGoogleClaims("   ", "Ana Maria"))

    @Test fun neitherClaimStaysEmpty() {
        assertNull(ProfileFirstName.fromGoogleClaims(null, null))
        assertNull(ProfileFirstName.fromGoogleClaims(" ", "  "))
    }

    @Test fun surrogatePairsCountOnce() {
        val emoji = "😀"
        val hundred = emoji.repeat(100)
        assertEquals(100, ProfileFirstName.codePointCount(hundred))
        assertEquals(hundred, ProfileFirstName.normalizeUserInput(hundred))
        assertFailsWith<IllegalArgumentException> { ProfileFirstName.normalizeUserInput(hundred + "a") }
    }

    @Test fun googleValueIsTruncatedNotRejected() {
        val long = "a".repeat(150)
        assertEquals(100, ProfileFirstName.fromGoogleClaims(long, null)!!.length)
    }

    @Test fun userBlankMeansClear() {
        assertNull(ProfileFirstName.normalizeUserInput("  "))
        assertNull(ProfileFirstName.normalizeUserInput(null))
        assertEquals("Łukasz", ProfileFirstName.normalizeUserInput(" Łukasz "))
    }

    @Test fun controlCharactersAreRejectedOrStripped() {
        assertFailsWith<IllegalArgumentException> { ProfileFirstName.normalizeUserInput("a\u0000b") }
        assertEquals("ab", ProfileFirstName.fromGoogleClaims("a\u0000b", null))
        assertNull(ProfileFirstName.fromGoogleClaims("\u0000", null))
    }
}
