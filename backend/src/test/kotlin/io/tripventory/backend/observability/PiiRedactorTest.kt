package io.tripventory.backend.observability

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PiiRedactorTest {
    @Test
    fun redactsNonAsciiEmailLocalParts() {
        assertEquals("[redacted-email]", PiiRedactor.redact("michał.kowalski@example.pl"))
        assertEquals("kontakt [redacted-email].", PiiRedactor.redact("kontakt żółw@przykład.pl."))
    }

    @Test
    fun redactsPnrWithCommonSeparatorsAndQuotes() {
        assertEquals("PNR code [redacted]", PiiRedactor.redact("PNR code ABC123"))
        assertEquals("PNR/[redacted]", PiiRedactor.redact("PNR/ABC123"))
        assertEquals("PNR '[redacted]'", PiiRedactor.redact("PNR 'ABC123'"))
        assertEquals("pnr: [redacted]", PiiRedactor.redact("pnr: ABC123"))
    }

    @Test
    fun redactsQuotedBearerTokens() {
        assertEquals("Bearer [redacted]", PiiRedactor.redact("Bearer \"abc.def.ghi\""))
        assertEquals("Bearer [redacted]", PiiRedactor.redact("bearer abc.def.ghi"))
    }

    @Test
    fun keepsUuidsAndClassNames() {
        val text = "id=3f1c2a9e-8b7d-4e6f-9a0b-1c2d3e4f5a6b at io.tripventory.visits.VisitRepository.kt:42"
        assertEquals(text, PiiRedactor.redact(text))
    }
}

class PiiRedactorCoordinatePnrTest {
    @Test
    fun redactsCoordinatePairsInQueryLabelledAndSpaceForms() {
        assertCoordinatesHidden("lat=48.8566&lon=2.3522")
        assertCoordinatesHidden("48.8566 2.3522")
        assertCoordinatesHidden("lat: 48.8566, lon: 2.3522")
        assertCoordinatesHidden("lat 48.8566 lon 2.3522")
    }

    @Test
    fun redactsDegreeAndEncodedSeparatorForms() {
        assertCoordinatesHidden("48.8566°N, 2.3522°E")
        assertCoordinatesHidden("48.85661%2C2.35222")
        assertCoordinatesHidden("48.85661%2c2.35222")
        assertCoordinatesHidden("48.85661%252C2.35222")
        assertCoordinatesHidden("48.85661%2C%202.35222")
    }

    @Test
    fun redactsEveryPnrLabelForm() {
        assertEquals("PNR reference [redacted]", PiiRedactor.redact("PNR reference ABC123"))
        assertEquals("PNR ref [redacted]", PiiRedactor.redact("PNR ref ABC123"))
        assertEquals("PNR: reference [redacted]", PiiRedactor.redact("PNR: reference ABC123"))
        assertEquals("PNR.[redacted]", PiiRedactor.redact("PNR.ABC123"))
        assertEquals("PNR(ABC123)".replace("ABC123", "[redacted]"), PiiRedactor.redact("PNR(ABC123)"))
        assertEquals("PNR ‘[redacted]’", PiiRedactor.redact("PNR ‘ABC123’"))
    }

    @Test
    fun leavesNonBookingWordsAndWrongLengthValuesAlone() {
        // A token of 5 or more characters after a booking label is a reference, whatever its length; shorter ones are left alone.
        assertEquals("PNR ABCD", PiiRedactor.redact("PNR ABCD"))
        assertEquals("PNR [redacted]", PiiRedactor.redact("PNR ABCDEFGHIJKLMNOP"))
        assertEquals("PNR [redacted]", PiiRedactor.redact("PNR ABC1234"))
    }

    @Test
    fun redactsApostropheAndUnusualEmailLocalParts() {
        assertEquals("[redacted-email]", PiiRedactor.redact("o'brien@example.com"))
        assertEquals("[redacted-email]", PiiRedactor.redact("a!b@x.com"))
    }
}

class PiiRedactorShareTokenTest {
    @Test
    fun redactsSharePrefixedTokensInPathsAndPercentEncodedForms() {
        val token = "tvs_snap_Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
        assertEquals("GET /api/v1/public/snapshots/[redacted-token] 200", PiiRedactor.redact("GET /api/v1/public/snapshots/$token 200"))
        assertEquals("/s/[redacted-token]", PiiRedactor.redact("/s/tvs%5Fsnap%5FQz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"))
    }

    @Test
    fun redactsBearerTokensWithColons() {
        assertEquals("Bearer [redacted]", PiiRedactor.redact("Bearer abc:def"))
    }
}

/** Coordinate values are gone: no decimal number with two or more decimals survives, and the marker is there. */
private fun assertCoordinatesHidden(input: String) {
    val out = PiiRedactor.redact(input)
    assertFalse(Regex("""\d+[.,]\d{2,}""").containsMatchIn(out), "coordinate visible in: $out")
    assertTrue(out.contains("[redacted-coordinates]"), out)
}
