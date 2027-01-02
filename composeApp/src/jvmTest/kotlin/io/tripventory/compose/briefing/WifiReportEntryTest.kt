package io.tripventory.compose.briefing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WifiReportEntryTest {
    @Test fun manualValuesAndOnePublicResultIdAreValidatedLocally() {
        val (values, source) = assertNotNull(wifiManualMetrics("12,50", "0", "25.6", "My result https://www.speedtest.net/my-result/a/123456789012345"))
        assertEquals(listOf(12.5, 0.0, 25.6), values)
        assertEquals("123456789012345", source?.resultId)
        assertNull(wifiManualMetrics("", "", "", ""))
        assertNull(wifiManualMetrics("-1", "2", "", ""))
        assertNull(wifiManualMetrics("NaN", "2", "", ""))
        assertNull(wifiManualMetrics("1e9", "2", "", ""))
        assertNull(wifiManualMetrics("1.234", "2", "", ""))
        assertNull(wifiManualMetrics("1", "", "", "https://www.speedtest.net/result/a/123evil"))
        assertNull(wifiManualMetrics("1", "", "", "https://example.test/result/a/123"))
        assertNull(wifiManualMetrics("1", "", "", "https://www.speedtest.net/result/a/123 https://www.speedtest.net/result/a/456"))
        assertEquals(listOf(1.0, null, null), assertNotNull(wifiManualMetrics("1", "", "", "")).first)
    }
}
