package io.tripventory.shared.mappamundi

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.*

class FloatingContinentsTest {
    /** A dumbbell: two touching lobes, so its outline is far from a circle. */
    private val lobes = floatArrayOf(-0.5f, 0f, 0.5f, 0.5f, 0f, 0.5f)
    private fun country(key: String, x: Double, y: Double, value: Int) = FloatingCountry(key, x, y, value, PI / 2, lobes)

    @Test
    fun areasAreProportionalAndZeroValuesAreLeftOut() {
        val places = floatingContinents(listOf(country("A", 0.5, 0.5, 4), country("B", 1.5, 0.5, 1), country("C", 1.0, 0.5, 0)))
        assertEquals(listOf("A", "B"), places.map { it.key })
        assertEquals(2.0, places[0].scale / places[1].scale, 1e-9)
        assertEquals(0.5, places[0].x, 1e-9, "Free countries stay at home")
    }

    @Test
    fun crowdedNeighboursDetachWithoutOverlapAndRepeatExactly() {
        val input = (0 until 60).map { country("C${10 + it}", 1.0 + it % 8 * 0.02, 0.2 + it / 8 * 0.02, 1 + it % 5) }
        val places = floatingContinents(input)
        assertEquals(places, floatingContinents(input.reversed()))
        for (a in places) for (b in places) if (a.key < b.key) for (i in lobes.indices step 3) for (j in lobes.indices step 3) {
            val distance = hypot(a.x + lobes[i] * a.scale - b.x - lobes[j] * b.scale, a.y + lobes[i + 1] * a.scale - b.y - lobes[j + 1] * b.scale)
            assertTrue(distance >= lobes[i + 2] * a.scale + lobes[j + 2] * b.scale - 1e-6, "${a.key} overlaps ${b.key}")
        }
        assertTrue(places.all { it.x - it.scale >= -1e-9 && it.x + it.scale <= 2 + 1e-9 && it.y - it.scale >= -1e-9 && it.y + it.scale <= 1 + 1e-9 })
    }

    @Test
    fun emptyAndDominantInputsStayBounded() {
        assertTrue(floatingContinents(emptyList()).isEmpty())
        val places = floatingContinents(listOf(country("A", 0.0, 0.0, 10_000), country("B", 0.01, 0.0, 1)))
        assertTrue(places.all { it.scale <= 0.44 + 1e-9 })
    }
}
