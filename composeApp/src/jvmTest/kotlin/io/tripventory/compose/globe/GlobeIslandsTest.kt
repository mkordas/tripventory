package io.tripventory.compose.globe

import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GlobeIslandsTest {
    private val islands = runBlocking { assertNotNull(GlobeIslands.load()) }
    private fun near(lat: Double, lon: Double, range: Double) = islands.near(GlobeView(GlobeCameraPose(GlobeVector.of(lat, lon), range), Size(360f, 640f)))

    @Test
    fun theIslandsAroundAPlaceAreFound() {
        assertTrue(islands.size > 5000)
        val seychelles = near(-4.5, 55.6, 0.03)
        for ((lat, lon) in listOf(-4.68 to 55.48, -4.33 to 55.73, -4.36 to 55.84))
            assertTrue(seychelles.any { GlobeVector.angle(it.center, GlobeVector.of(lat, lon)) < 0.003 }, "$lat, $lon")
        assertTrue(seychelles.size < 60, "Only islands nearby are built.")
        assertEquals(0, near(45.0, 88.0, 0.03).size)
    }

    @Test
    fun theyAppearOnlyInLowPictures() {
        assertEquals(0f, GlobeIslands.alpha(0.3))
        assertEquals(1f, GlobeIslands.alpha(0.05))
        assertTrue(GlobeIslands.alpha(0.18) in 0.1f..0.9f)
    }

    @Test
    fun aDamagedFileIsRefusedAndRoundingKeepsTheShape() {
        assertFailsWith<IllegalArgumentException> { GlobeIslands.decode(ByteArray(20)) }
        val square = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val rounded = GlobeIslands.rounded(square)
        assertEquals(32, rounded.size)
        assertTrue(rounded.all { it in 0f..1f } && abs(rounded.average() - 0.5) < 1e-6)
    }
}
