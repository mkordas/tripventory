package io.tripventory.explore.application

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFails

class ApprovedSightScoreSeedsTest {
    @Test
    fun `owner approval does not collapse research scopes into matching UNESCO aliases`() {
        val entries = ApprovedSightScoreSeeds.entries.associateBy { it.researchId }
        assertEquals(50, entries.size)
        assertEquals(19, entries.values.count { it.binding != null })
        listOf("angkor-wat", "menga-dolmen", "ha-long-bay", "colosseum").forEach {
            assertNull(entries.getValue(it).binding)
            assertTrue(it in ApprovedSightScoreSeeds.ownerScores)
        }
        assertEquals("1645", entries.getValue("dholavira").binding?.externalId)
        assertEquals("TRIPVENTORY_CURATED_SIGHT", entries.getValue("matterhorn").binding?.sourceCode)
    }

    @Test
    fun `curated binding must explicitly name the same subject and score limits hold`() {
        val header = "id\tbinding\tdecision\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"
        assertFails { ApprovedSightScoreSeeds.parse(listOf(header,
            "ha-long-bay\tcurated:cat-ba-island\twrong scope\t900\t900\t900\t900\t900\thttps://example.invalid\tfiction")) }
        assertFails { ApprovedSightScoreSeeds.parse(listOf(header,
            "x\tcurated:x\tdeliberate\t1001\t900\t900\t900\t900\thttps://example.invalid\tfiction")) }
    }
}
