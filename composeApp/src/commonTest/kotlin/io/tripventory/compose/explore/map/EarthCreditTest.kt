package io.tripventory.compose.explore.map

import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiLanguages
import io.tripventory.shared.earth.EarthImageryDecision
import io.tripventory.shared.earth.EarthImageryDescriptor
import io.tripventory.shared.earth.EarthImageryKind
import io.tripventory.shared.earth.EarthImageryPermissions
import io.tripventory.shared.earth.EarthImageryRequest
import io.tripventory.shared.earth.EarthImageryUse
import io.tripventory.shared.explore.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class EarthCreditTest {
    private val bounds = GeoBounds(-80.0, -180.0, 80.0, 180.0)
    private fun decision(
        source: String,
        x: Long = 0,
        edition: String = "ed1",
        kind: EarthImageryKind = EarthImageryKind.AERIAL,
        interval: String? = null,
        mpp: Double = 0.25,
    ) = EarthImageryDecision.Allowed(
        EarthImageryDescriptor(
            source, edition, "https://$source.example/", Instant.fromEpochMilliseconds(0), "layer", "EPSG:3857",
            "matrix", bounds, mpp, interval, "Credit $source", "$source.example", true, null, kind,
            EarthImageryPermissions(), Instant.fromEpochMilliseconds(1000),
        ),
        EarthImageryRequest(source, edition, "layer", "matrix", 5, x, 1, "1x", "default"),
        EarthImageryUse.DISPLAY, bounds,
    )

    @Test
    fun `no drawn pixels means no credit`() {
        assertEquals(emptyList(), creditsFor(emptyList()))
    }

    @Test
    fun `several tiles of one source edition collapse to one line`() {
        val credits = creditsFor(listOf(decision("b", 1), decision("b", 2)))
        assertEquals(1, credits.size)
        assertEquals("Credit b", credits.single().credit)
    }

    @Test
    fun `mixed source frames credit every source and sort stably`() {
        val credits = creditsFor(listOf(decision("zeta"), decision("alpha"), decision("alpha", edition = "ed2")))
        assertEquals(listOf("alpha" to "ed1", "alpha" to "ed2", "zeta" to "ed1"), credits.map { it.sourceId to it.edition })
    }

    @Test
    fun `dropping a source's tiles drops only its credit`() {
        val both = creditsFor(listOf(decision("a"), decision("b")))
        val onlyB = creditsFor(listOf(decision("b")))
        assertEquals(listOf("a", "b"), both.map { it.sourceId })
        assertEquals(listOf("b"), onlyB.map { it.sourceId })
    }

    @Test
    fun `unknown capture date and resolution stay unknown`() {
        val strings = UiStrings(UiLanguages.fromCode("en", "en"))
        val unknown = creditsFor(listOf(decision("a", interval = null))).single()
        assertNull(unknown.captured)
        assertEquals("Edition ed1 · 0.25 m per pixel · Capture date unknown", creditDetail(strings, unknown))
        val known = creditsFor(listOf(decision("a", interval = "2024-06", mpp = 0.25))).single()
        assertEquals("Edition ed1 · 0.25 m per pixel · Captured 2024-06", creditDetail(strings, known))
    }

    @Test
    fun `aerial and satellite are never conflated`() {
        val strings = UiStrings(UiLanguages.fromCode("en", "en"))
        assertEquals("Aerial imagery", creditKindText(strings, EarthImageryKind.AERIAL))
        assertEquals("Satellite imagery", creditKindText(strings, EarthImageryKind.SATELLITE))
    }

    @Test
    fun `metres per pixel render without locale formatting`() {
        assertEquals("0.25", formatMetersPerPixel(0.25))
        assertEquals("0.3", formatMetersPerPixel(0.299))
        assertEquals("1", formatMetersPerPixel(1.0))
        assertEquals("2.5", formatMetersPerPixel(2.5))
        assertEquals("611", formatMetersPerPixel(611.496))
    }
}
