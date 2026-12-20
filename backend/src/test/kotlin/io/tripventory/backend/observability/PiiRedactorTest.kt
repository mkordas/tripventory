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
