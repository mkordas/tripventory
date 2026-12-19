package io.tripventory.shared.explore

import kotlin.test.Test
import kotlin.test.assertEquals

class ExploreFacetSearchTest {
    private val saoTome = "STP" to "São Tomé and Príncipe"
    private val curacao = "CUW" to "Curaçao"
    private val options = listOf(saoTome, curacao, "FRA" to "France")
    private fun find(query: String) = filterExploreOptionsByQuery(options, query, { it.first }, { it.second })

    @Test
    fun `country picker matches codes and accents without changing original labels or order`() {
        assertEquals(listOf(saoTome), find(" Sao Tome "))
        assertEquals(listOf(saoTome), find("Sa\u0303o Tome\u0301"))
        assertEquals(listOf(curacao), find("curacao"))
        assertEquals(listOf(curacao), find("cuw"))
        assertEquals(options, find("   "))
        assertEquals(emptyList(), find("Norway"))
    }
}
