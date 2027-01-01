package io.tripventory.compose.wrapped.film

import io.tripventory.compose.globe.isoFlagEmoji
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.domain.wrapped.YearMapEvidence
import io.tripventory.shared.domain.wrapped.YearMapHistory
import io.tripventory.shared.domain.wrapped.YearMapPlanner

/** Invented years. They belong to nobody. */
internal object YearMapFixture {
    private val EARLIER = "ITA DEU FRA ESP PRT AUT CZE SVK HUN HRV GRC GBR IRL NOR SWE DNK NLD BEL CHE USA THA".split(' ')

    fun row(key: String, first: String?, status: String = "NEW", last: String? = first, stays: Int = 1, coarse: Boolean = false) =
        YearMapEvidence(key, status, isoFlagEmoji(key), first, last, stays, coarse)
    private fun before(keys: List<String>) = keys.map { row(it, "2019-05-01") }

    /** 21 countries before the year; Japan in March, Italy again in May, Peru in September, Japan again in November: 2 new, 3 in the year, 23 in total. */
    val demo: YearMapHistory = YearMapPlanner.plan(2026, listOf(row("JPN", "2026-03-04", last = "2026-11-20", stays = 2), row("ITA", "2026-05-10", "REVISITED"), row("PER", "2026-09-02")), before(EARLIER))
    val one: YearMapHistory = YearMapPlanner.plan(2026, listOf(row("NOR", "2026-07-04", "REVISITED")), before(EARLIER))
    val islands: YearMapHistory = YearMapPlanner.plan(2026, listOf(row("MDV", "2026-01-12"), row("PLW", "2026-04-02"), row("FJI", "2026-08-08"), row("MLT", "2026-10-01"), row("VAT", "2026-10-09")), before(EARLIER))
    val busy: YearMapHistory = YearMapPlanner.plan(2026, listOf(
        row("FRA", "2026-01-03", "REVISITED"), row("MAR", "2026-01-15"), row("SEN", "2026-02-01"), row("GHA", "2026-02-09"), row("DEU", "2026-03-02", "REVISITED"),
        row("TUR", "2026-04-04"), row("GEO", "2026-04-11"), row("ARM", "2026-04-19"), row("VNM", "2026-05-02"), row("KHM", "2026-05-09"), row("LAO", "2026-05-13"), row("IDN", "2026-05-20"),
        row("AUS", "2026-06-03"), row("NZL", "2026-06-15"), row("ITA", "2026-07-07", "REVISITED"), row("BRA", "2026-08-02"), row("ARG", "2026-08-12"), row("CHL", "2026-08-20"),
        row("BOL", "2026-09-01"), row("MEX", "2026-10-02"), row("GTM", "2026-10-10"), row("CAN", "2026-11-04"), row("ISL", "2026-12-01"),
    ), before(EARLIER + "POL LTU LVA EST FIN ROU BGR SRB SVN MNE".split(' ')))
    val returns: YearMapHistory = YearMapPlanner.plan(2026, listOf(row("ITA", "2026-02-10", "REVISITED"), row("THA", "2026-11-02", "REVISITED")), before(EARLIER))
    /** Two neighbours in Europe, as on the review screenshots. */
    val europe: YearMapHistory = YearMapPlanner.plan(2025, listOf(row("DEU", "2025-05-01", "REVISITED"), row("FRA", "2025-05-02")), before(listOf("DEU", "POL")))
    /** 133 countries of one year, more than any real one: the widest figures and the densest map. */
    val crowd: YearMapHistory = YearMapPlanner.plan(2026, WorldMapData.rings.map { it.countryKey }.distinct()
        .filter { it.length == 3 && it !in EARLIER && it != "ATA" }.sorted().take(133).mapIndexed { i, key -> row(key, "2026-${(i / 12 + 1).toString().padStart(2, '0')}-${(i % 12 + 1).toString().padStart(2, '0')}") }, before(EARLIER))
    /** A visit without certain history and a country without a date. */
    val uncertain: YearMapHistory = YearMapPlanner.plan(2026, listOf(row("JPN", "2026-03-04"), row("ESP", "2026-05-10", "FIRST_UNKNOWN"), row("ITA", "2026-08-02", "REVISITED")), before(EARLIER), undated = listOf(row("CUB", null)))
}
