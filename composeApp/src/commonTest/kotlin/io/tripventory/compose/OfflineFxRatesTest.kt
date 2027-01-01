package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.compose.countryprofile.offlineFxHint
import io.tripventory.shared.countryprofile.FxFreshness
import io.tripventory.shared.countryprofile.FxRateRowDto
import io.tripventory.shared.countryprofile.FxRatesResponseDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class OfflineFxRatesTest {
    private val cache = OfflineReadCache(MapSettings()).also {
        it.save("fx_home_table", FxRatesResponseDto.serializer(),
            FxRatesResponseDto("PLN", listOf(FxRateRowDto("PLN", "ZAR", "2026-12-23", 4.0, "NBP"))))
    }

    @Test
    fun `saved home table is inverted and dated`() {
        val hint = offlineFxHint(cache, "ZAR", "PLN", Instant.parse("2026-12-24T00:00:00Z"))
        assertTrue(abs(checkNotNull(hint.rate) - 0.25) < 1e-9)
        assertEquals("2026-12-23", hint.publicationDate)
    }

    @Test
    fun `old or foreign tables give no rate`() {
        assertEquals(FxFreshness.EXPIRED_SUPPRESSED, offlineFxHint(cache, "ZAR", "PLN", Instant.parse("2027-01-10T00:00:00Z")).freshness)
        assertNull(offlineFxHint(cache, "ZAR", "EUR", Instant.parse("2026-12-24T00:00:00Z")).rate)
    }
}
