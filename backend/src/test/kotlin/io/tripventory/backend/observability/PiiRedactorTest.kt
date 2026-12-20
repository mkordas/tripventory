package io.tripventory.backend.observability

import org.junit.jupiter.api.Assertions.assertEquals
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

class PiiRedactorReviewCasesTest {
    @Test
    fun redactsCoordinatePairsInQueryAndSpaceForms() {
        assertEquals("lat=[redacted-coordinates]", PiiRedactor.redact("lat=48.8566&lon=2.3522"))
        assertEquals("[redacted-coordinates]", PiiRedactor.redact("48.8566 2.3522"))
    }

    @Test
    fun redactsPnrWithDotAndRefWords() {
        assertEquals("PNR.[redacted]", PiiRedactor.redact("PNR.ABC123"))
        assertEquals("PNR ref [redacted]", PiiRedactor.redact("PNR ref ABC123"))
    }

    @Test
    fun redactsApostropheLocalParts() {
        assertEquals("[redacted-email]", PiiRedactor.redact("o'brien@example.com"))
    }
}

class PiiRedactorSecondReviewCasesTest {
    @Test
    fun redactsSharePrefixedTokensInPaths() {
        val token = "tvs_snap_Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
        assertEquals("GET /api/v1/public/snapshots/[redacted-token] 200", PiiRedactor.redact("GET /api/v1/public/snapshots/$token 200"))
    }

    @Test
    fun redactsCoordinatesWithLabelsDegreesAndEncodedCommas() {
        assertEquals("lat: [redacted-coordinates]", PiiRedactor.redact("lat: 48.8566, lon: 2.3522"))
        assertEquals("[redacted-coordinates]", PiiRedactor.redact("48.8566°N, 2.3522°E"))
        assertEquals("[redacted-coordinates]", PiiRedactor.redact("48.85661%2C2.35222"))
    }

    @Test
    fun redactsTypographicPnrQuotesAndUnusualEmailLocalParts() {
        assertEquals("PNR ‘[redacted]’", PiiRedactor.redact("PNR ‘ABC123’"))
        assertEquals("[redacted-email]", PiiRedactor.redact("a!b@x.com"))
    }
}
