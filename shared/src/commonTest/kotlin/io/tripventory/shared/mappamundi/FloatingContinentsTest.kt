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
        assertPackedCircles(places, input) // full enclosing-disk separation, independent of approximate lobes
        assertTrue(places.all { it.x - it.scale >= -1e-9 && it.x + it.scale <= 2 + 1e-9 && it.y - it.scale >= -1e-9 && it.y + it.scale <= 1 + 1e-9 })
    }

    @Test
    fun emptyAndDominantInputsStayBounded() {
        assertTrue(floatingContinents(emptyList()).isEmpty())
        val input = listOf(country("A", 0.0, 0.0, 10_000), country("B", 0.01, 0.0, 1))
        val places = floatingContinents(input)
        assertTrue(places.all { it.scale <= 0.44 + 1e-9 })
        assertPackedCircles(places, input)
        assertEquals(places, floatingContinents(input.reversed()))
    }

    @Test
    fun coincidentAnchorsUseTwoDimensionalPackingWithoutDroppingOrOverlappingAnyCountry() {
        // The contact solver can only move along x for these circles. Even its
        // final shrunken scale would need more than the world's width.
        val input = (0 until 120).map {
            FloatingCountry("C" + it.toString().padStart(3, '0'), 1.0, 0.5, 1, PI, floatArrayOf(0f, 0f, 1f))
        }
        val places = floatingContinents(input)
        assertEquals(input.map { it.key }, places.map { it.key })
        assertEquals(places, floatingContinents(input.reversed()))
        assertTrue(places.map { it.y }.distinct().size > 1, "An exhausted collinear solve must use a true 2D fallback")
        assertPackedCircles(places, input)
        assertTrue(places.all { it.scale == places.first().scale })

        // Relative area survives the fallback with unequal values and outlines.
        val unequal = input.mapIndexed { index, country ->
            FloatingCountry(country.key, country.x, country.y, if (index == 0) 4 else 1,
                if (index == 1) PI / 2 else PI, floatArrayOf(0f, 0f, 1f))
        }
        val weighted = floatingContinents(unequal)
        assertEquals(unequal.map { it.key }, weighted.map { it.key })
        assertEquals(weighted, floatingContinents(unequal.reversed()))
        assertPackedCircles(weighted, unequal)
        val areas = weighted.zip(unequal).map { (place, country) -> country.area * place.scale * place.scale }
        assertEquals(4.0, areas[0] / areas[2], 1e-9)
        assertEquals(1.0, areas[1] / areas[2], 1e-9)
    }

    private fun assertPackedCircles(places: List<FloatingPlace>, input: List<FloatingCountry>) {
        val byKey = input.associateBy { it.key }
        assertEquals(input.filter { it.value > 0 }.map { it.key }.sorted(), places.map { it.key })
        fun radius(place: FloatingPlace) = byKey.getValue(place.key).coverRadius * place.scale
        fun renderedRadius(place: FloatingPlace) = byKey.getValue(place.key).coverRadius * place.scale.toFloat().toDouble()
        for (place in places) {
            val r = radius(place)
            assertTrue(place.scale.isFinite() && place.scale > 0.0 && place.x.isFinite() && place.y.isFinite())
            assertTrue(place.scale.toFloat().isFinite() && place.scale.toFloat() > 0f)
            assertTrue(place.x - r >= 0.0 && place.x + r <= 2.0 && place.y - r >= 0.0 && place.y + r <= 1.0,
                "${place.key} exceeds its complete enclosing disk bounds")
            val x = place.x.toFloat().toDouble()
            val y = place.y.toFloat().toDouble()
            val rendered = renderedRadius(place)
            assertTrue(x - rendered >= 0.0 && x + rendered <= 2.0 && y - rendered >= 0.0 && y + rendered <= 1.0,
                "${place.key} exceeds its bounds after renderer Float conversion")
        }
        for (i in places.indices) for (j in 0 until i) {
            val a = places[i]
            val b = places[j]
            assertTrue(hypot(a.x - b.x, a.y - b.y) > radius(a) + radius(b) + 0.00018,
                "${a.key} touches ${b.key} without the numerical safety margin")
            val dx = a.x.toFloat().toDouble() - b.x.toFloat().toDouble()
            val dy = a.y.toFloat().toDouble() - b.y.toFloat().toDouble()
            assertTrue(hypot(dx, dy) > renderedRadius(a) + renderedRadius(b),
                "${a.key} touches ${b.key} after renderer Float conversion")
        }
    }

    @Test
    fun lobeReachBeyondUnitRadiusAndInvalidNumericsAreHandledExplicitly() {
        // Their outline fits the unit radius but the conservative enclosing lobe extends past it.
        val lobe = floatArrayOf(1f, 0f, 0.25f)
        val opposite = floatArrayOf(-1f, 0f, 0.25f)
        val input = listOf(
            FloatingCountry("A", 0.65, 0.5, 1, PI, lobe),
            FloatingCountry("B", 1.08, 0.5, 1, PI, opposite)
        )
        val places = floatingContinents(input)
        val (a, b) = places
        assertTrue(hypot(a.x + a.scale - (b.x - b.scale), a.y - b.y) >= (a.scale + b.scale) * 0.25 - 1e-9)
        assertPackedCircles(places, input)
        assertEquals(places, floatingContinents(input.reversed()))
        assertFailsWith<IllegalArgumentException> { FloatingCountry("X", Double.NaN, 0.5, 1, PI, lobe) }
        assertFailsWith<IllegalArgumentException> { FloatingCountry("X", 1.0, 0.5, 1, Double.POSITIVE_INFINITY, lobe) }
        assertFailsWith<IllegalArgumentException> { FloatingCountry("X", 1.0, 0.5, 1, PI, floatArrayOf(0f, 0f, Float.NaN)) }
        assertFailsWith<IllegalArgumentException> {
            floatingContinents(listOf(FloatingCountry("X", 1.0, 0.5, 1, Double.MIN_VALUE, floatArrayOf(0f, 0f, 1f))))
        }
        assertFailsWith<IllegalArgumentException> {
            // The Double area would be positive, but the actual renderer scale underflows to Float zero.
            floatingContinents(listOf(FloatingCountry("X", 1.0, 0.5, 1, 1e300, floatArrayOf(0f, 0f, 1f))))
        }
    }

    @Test
    fun approximateLobesCannotCertifyOverlappingFullOutlines() {
        // Deliberately incomplete inner lobe: the outline could have a corner
        // outside it. Two visible unit outlines must still never intersect.
        val incompleteCover = floatArrayOf(0f, 0f, 0.05f)
        val input = listOf(
            FloatingCountry("A", 0.85, 0.5, 1, PI, incompleteCover),
            FloatingCountry("B", 1.05, 0.5, 1, PI, incompleteCover),
        )
        val places = floatingContinents(input)
        assertEquals(listOf("A", "B"), places.map { it.key })
        assertPackedCircles(places, input)
        assertEquals(places, floatingContinents(input.reversed()))
    }
}
