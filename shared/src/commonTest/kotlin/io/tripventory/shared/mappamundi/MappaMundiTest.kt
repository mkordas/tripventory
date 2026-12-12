package io.tripventory.shared.mappamundi

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MappaMundiTest {
    @Test
    fun emptySingleAndZeroMeasures() {
        assertTrue(mappaMundiLayout(emptyList()).isEmpty())
        val country = MappaMundiCountry("AA", 1.0, 0.5, 1)
        assertTrue(mappaMundiLayout(listOf(country.copy(value = 0))).isEmpty())
        val single = mappaMundiLayout(listOf(country, country.copy(iso = "BB", value = 0))).single()
        assertEquals("AA", single.iso)
        assertEquals(1.0, single.x)
        assertEquals(0.5, single.y)
        assertEquals(sqrt(0.5 / PI), single.radius, 1e-12)
        assertFailsWith<IllegalArgumentException> { mappaMundiLayout(listOf(country, country)) }
        assertFailsWith<IllegalArgumentException> { mappaMundiLayout(listOf(country, country.copy(value = 0))) }
    }

    @Test
    fun rejectsInvalidInputs() {
        for (invalid in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.01, 2.01)) {
            assertFailsWith<IllegalArgumentException> { MappaMundiCountry("AA", invalid, 0.5, 1) }
        }
        for (invalid in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.01, 1.01)) {
            assertFailsWith<IllegalArgumentException> { MappaMundiCountry("AA", 1.0, invalid, 1) }
        }
        assertFailsWith<IllegalArgumentException> { MappaMundiCountry(" ", 1.0, 0.5, 1) }
        assertFailsWith<IllegalArgumentException> { MappaMundiCountry("AA", 1.0, 0.5, -1) }
    }

    @Test
    fun denseCentroidsSeparateInStableOrder() {
        for (size in listOf(2, 60, 249)) {
            verify(List(size) { MappaMundiCountry(key(it), 1.0, 0.5, 1) }, 42)
        }
    }

    @Test
    fun distinctAndNearlyCollinearCentroidsSeparate() {
        for (size in listOf(60, 249)) {
            for (offset in listOf(0.0, 1e-10)) {
                verify(List(size) {
                    MappaMundiCountry(key(it), 0.5 + it.toDouble() / size, 0.5 + offset * (it % 2), 1)
                }, 42)
            }
        }
    }

    @Test
    fun dominantCountryAtEdgePreservesAreaRatios() {
        val result = verify(listOf(
            MappaMundiCountry("AA", 0.0, 0.0, 10000),
            MappaMundiCountry("BB", 0.0, 0.0, 1),
            MappaMundiCountry("CC", 2.0, 1.0, 4),
        ))
        val areas = result.map { it.radius * it.radius }
        assertEquals(10000.0, areas[0] / areas[1], 1e-9)
        assertEquals(4.0, areas[2] / areas[1], 1e-9)
        verify(List(249) {
            MappaMundiCountry(key(it), 0.0, 0.0, if (it == 0) Int.MAX_VALUE else 1)
        }, 42)
        verify(listOf(
            MappaMundiCountry("AA", 0.0, 0.0, Int.MAX_VALUE),
            MappaMundiCountry("BB", 2.0, 1.0, Int.MAX_VALUE),
        ))
    }

    @Test
    fun isolatedCountriesKeepTheirCentroids() {
        val input = listOf(
            MappaMundiCountry("AA", 0.0, 0.0, 1),
            MappaMundiCountry("BB", 1.5, 0.65, 1),
        )
        val result = verify(input)
        val radius = sqrt(0.25 / PI)
        assertEquals(radius, result[0].x, 1e-12)
        assertEquals(radius, result[0].y, 1e-12)
        assertEquals(1.5, result[1].x, 1e-12)
        assertEquals(0.65, result[1].y, 1e-12)
        assertEquals(radius, result[1].radius, 1e-12)
    }

    @Test
    fun isolatedCountriesAtBottomAndRightEdgesAreClampedLocally() {
        val result = verify(listOf(
            MappaMundiCountry("AA", 0.0, 0.0, 1),
            MappaMundiCountry("BB", 2.0, 1.0, 1),
        ))
        val radius = sqrt(0.25 / PI)
        assertEquals(radius, result[0].x, 1e-12)
        assertEquals(radius, result[0].y, 1e-12)
        assertEquals(2.0 - radius, result[1].x, 1e-12)
        assertEquals(1.0 - radius, result[1].y, 1e-12)
        result.forEach { assertEquals(radius, it.radius, 1e-12) }
    }

    @Test
    fun randomizedGlobalAndClusteredLayouts() {
        for (seed in 0..5) {
            val random = Random(seed)
            val clustered = seed % 2 == 0
            val input = List(60) {
                val x = if (clustered) 1.0 + random.nextDouble() * 0.1 else random.nextDouble() * 2
                val y = if (clustered) 0.1 + random.nextDouble() * 0.05 else random.nextDouble()
                MappaMundiCountry(key(it), x, y, random.nextInt(0, 100))
            }
            verify(input, seed)
        }
    }

    private fun key(index: Int): String = "${'A' + index / 26}${'A' + index % 26}"

    private fun verify(input: List<MappaMundiCountry>, seed: Int = 0): List<MappaMundiCircle> {
        val result = mappaMundiLayout(input, seed)
        val positive = input.filter { it.value > 0 }.sortedBy { it.iso }
        assertEquals(positive.map { it.iso }, result.map { it.iso })
        assertEquals(result, mappaMundiLayout(input.reversed(), seed))
        for ((i, a) in result.withIndex()) {
            assertTrue(a.radius.isFinite() && a.radius > 0)
            assertTrue(a.x in (a.radius - 1e-12)..(2 - a.radius + 1e-12))
            assertTrue(a.y in (a.radius - 1e-12)..(1 - a.radius + 1e-12))
            val expectedRatio = positive[i].value.toDouble() / positive[0].value
            val actualRatio = (a.radius / result[0].radius) * (a.radius / result[0].radius)
            assertEquals(expectedRatio, actualRatio, expectedRatio * 1e-12)
            for (j in 0 until i) {
                val b = result[j]
                assertTrue(hypot(a.x - b.x, a.y - b.y) >= a.radius + b.radius - 1e-12, "$a overlaps $b")
            }
        }
        return result
    }
}
