package io.tripventory.compose.globe

import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GlobeCoastsTest {
    private val coasts = runBlocking { assertNotNull(GlobeCoasts.load()) }
    private fun near(lat: Double, lon: Double, range: Double = 0.02) = coasts.near(GlobeView(GlobeCameraPose(GlobeVector.of(lat, lon), range), Size(360f, 640f)))

    @Test
    fun theCoastsAroundAPlaceAreFound() {
        assertTrue(coasts.size > 7000)
        val seychelles = near(-4.5, 55.6).islands
        for ((lat, lon) in listOf(-4.68 to 55.48, -4.33 to 55.73, -4.36 to 55.84))
            assertTrue(seychelles.any { GlobeVector.angle(it.center, GlobeVector.of(lat, lon)) < 0.003 }, "$lat, $lon")
        assertTrue(near(-34.5, -58.0).let { it.land.isNotEmpty() && it.borders.isNotEmpty() }, "Both shores of the River Plate and the border in it")
        val steppe = near(48.0, 68.0)
        assertTrue(steppe.islands.isEmpty() && steppe.land.isNotEmpty())
        val ocean = near(-35.0, -120.0)
        assertTrue(ocean.islands.isEmpty() && ocean.land.isEmpty() && ocean.borders.isEmpty())
    }

    @Test
    fun aCutBetweenTwoSquaresIsNoCoast() {
        // Inland every edge is such a cut.
        val square = near(48.5, 66.5).land.first { GlobeVector.angle(it.center, GlobeVector.of(50.0, 66.0)) < 0.01 }
        for (i in 0 until square.vertexCount) assertTrue(square.seams[i].toInt() and square.seams[(i + 1) % square.vertexCount].toInt() != 0)
    }

    @Test
    fun theyAppearOnlyInLowPictures() {
        assertEquals(0f, GlobeCoasts.alpha(0.3))
        assertEquals(1f, GlobeCoasts.alpha(0.05))
        assertTrue(GlobeCoasts.alpha(0.18) in 0.1f..0.9f)
    }

    @Test
    fun aDamagedFileIsRefusedAndRoundingKeepsTheShape() {
        assertFailsWith<IllegalArgumentException> { GlobeCoasts.decode(ByteArray(20)) }
        val square = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val rounded = GlobeCoasts.rounded(square)
        assertEquals(32, rounded.size)
        assertTrue(rounded.all { it in 0f..1f } && abs(rounded.average() - 0.5) < 1e-6)
    }
}
