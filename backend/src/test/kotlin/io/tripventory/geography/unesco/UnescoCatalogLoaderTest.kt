package io.tripventory.geography.unesco

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UnescoCatalogLoaderTest {
    private val sites = UnescoCatalogLoader().sites

    @Test
    fun loadsEveryOfficialPropertyWithAllSevenLocales() {
        assertEquals(1273, sites.size)
        assertTrue(sites.all { it.localizedNames.keys == UnescoCatalogLoader.LOCALES.toSet() })
        assertTrue(sites.all { it.countryCodes.isNotEmpty() })
    }

    @Test
    fun entityIdsAreStableAndUnique() {
        assertEquals(sites.size, sites.map { UnescoCatalogLoader.entityId(it.unescoRef) }.toSet().size)
        assertEquals(UnescoCatalogLoader.entityId("1"), UnescoCatalogLoader.entityId("1"))
    }

    @Test
    fun serialAndTransboundaryPropertiesKeepComponentsOnOneSite() {
        assertEquals(6472, sites.sumOf { it.components.size })
        assertEquals(51, sites.count { it.countryCodes.size > 1 })
        assertEquals(listOf("PSE"), sites.first { it.unescoRef == "148" }.countryCodes)
    }
}
