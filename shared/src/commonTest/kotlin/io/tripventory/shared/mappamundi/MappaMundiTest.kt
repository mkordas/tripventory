package io.tripventory.shared.mappamundi

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MappaMundiTest {
    @Test
    fun emptyAndSingleCountry() {
        assertTrue(mappaMundiLayout(emptyList()).isEmpty())
        val country = MappaMundiCountry("AA", 1.0, 0.5, 1)
        assertTrue(mappaMundiLayout(listOf(country.copy(value = 0))).isEmpty())
        assertEquals(MappaMundiCircle("AA", 1.0, 0.5, 0.3989422804014327), mappaMundiLayout(listOf(country)).single())
        assertFailsWith<IllegalArgumentException> { mappaMundiLayout(listOf(country, country)) }
    }

    @Test
    fun denseCentroidsSeparateInStableOrder() {
        for (size in listOf(2, 60, 249)) {
            val input = List(size) {
                MappaMundiCountry("${'A' + it / 26}${'A' + it % 26}", 1.0, 0.5, 1)
            }
            val result = mappaMundiLayout(input, 42)
            assertEquals(input.map { it.iso }, result.map { it.iso })
            assertEquals(result, mappaMundiLayout(input.reversed(), 42))
            checkLayout(result)
        }
    }

    @Test
    fun dominantCountryAtEdgePreservesAreaRatios() {
        val result = mappaMundiLayout(listOf(
            MappaMundiCountry("AA", 0.0, 0.0, 10000),
            MappaMundiCountry("BB", 0.0, 0.0, 1),
            MappaMundiCountry("CC", 2.0, 1.0, 4),
        ))
        checkLayout(result)
        val areas = result.map { it.radius * it.radius }
        assertEquals(10000.0, areas[0] / areas[1], 1e-9)
        assertEquals(4.0, areas[2] / areas[1], 1e-9)
    }

    private fun checkLayout(result: List<MappaMundiCircle>) {
        for ((i, a) in result.withIndex()) {
            assertTrue(a.radius > 0)
            assertTrue(a.x in (a.radius - 1e-12)..(2 - a.radius + 1e-12))
            assertTrue(a.y in (a.radius - 1e-12)..(1 - a.radius + 1e-12))
            for (j in 0 until i) {
                val b = result[j]
                assertTrue(hypot(a.x - b.x, a.y - b.y) >= a.radius + b.radius - 1e-12, "$a overlaps $b")
            }
        }
    }
}
