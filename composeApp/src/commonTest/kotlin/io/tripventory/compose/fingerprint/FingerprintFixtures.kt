package io.tripventory.compose.fingerprint

import io.tripventory.compose.map.WorldMapData
import kotlin.random.Random

/** Invented travel histories. They belong to nobody. */
internal object FingerprintFixtures {
    private val start = ("POL CZE ITA HRV GRC ESP GBR FRA EGY TUR THA USA NOR ISL JPN MEX PER CHL MAR IND LKA IDN ZAF NAM VNM " +
        "KHM AUS NZL CUB BRA ARG GEO ARM JOR KEN TZA MDG CAN KOR CHN").split(" ")

    fun world(count: Int, seed: Int = 7): List<String> {
        val rest = (WorldMapData.selectableKeys - WorldMapData.SUBUNIT_KEYS - "ATA").sorted().filter { it !in start }
        return ((if (seed == 7) start else start.shuffled(Random(seed))) + rest.shuffled(Random(seed))).take(count)
    }
}
