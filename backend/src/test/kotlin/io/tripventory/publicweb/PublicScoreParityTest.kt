package io.tripventory.publicweb

import io.tripventory.explore.application.ApprovedSightScoreSeeds
import io.tripventory.explore.application.ExploreIdentity
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicPlaceScore
import io.tripventory.publicweb.catalogue.PublicWorldMapGeometry
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** TV-1300. The public page and the application show one editorial score. Naming its author changed no value and no order. */
class PublicScoreParityTest {
    private val places = PublicCatalogueFacade(PublicWorldMapGeometry()).places
    private val seeds = ApprovedSightScoreSeeds.entries
    private val targets = ApprovedSightScoreSeeds.publicationTargets(UnescoCatalogLoader().curatedLinks)
    private val byId = targets.flatMap { target -> listOfNotNull(target.binding.expectedId, target.reconciledId).map { it to target.entry } }.toMap()

    /** The lookup the public pages used before: only a rating stored under the page's own `sight:` key. */
    private val before = ClassLoader.getSystemResourceAsStream("catalogue/approved-sight-score-seeds.tsv")!!.bufferedReader().readLines().drop(1)
        .map { it.split('\t') }.associate { it[0] to it.subList(3, 8).joinToString("/") }

    private fun PublicPlaceScore.parts() = listOf(wow, uniqueness, significance, atmosphere, experience).joinToString("/")

    @Test
    fun `a score that was public before has the same five parts`() {
        val kept = places.filter { "sight:${it.slug}" in before }
        assertTrue(kept.isNotEmpty())
        kept.forEach { assertEquals(before.getValue("sight:${it.slug}"), assertNotNull(it.score, it.slug).parts(), it.slug) }
    }

    @Test
    fun `a score is new only where the application rates the same place under another identity`() {
        val added = places.filter { it.score != null && "sight:${it.slug}" !in before }
        assertTrue(added.any { it.slug == "petra" })
        added.forEach { place ->
            val entry = assertNotNull(byId[ExploreIdentity.sightId(place.slug)], place.slug).score
            assertEquals(listOf(entry.wow, entry.uniqueness, entry.significance, entry.atmosphere, entry.experience).joinToString("/"), place.score!!.parts())
        }
        println("Scores already public: ${places.count { "sight:${it.slug}" in before }}. Found through the shared identity: ${added.size}. Without a score: ${places.count { it.score == null }}.")
    }

    @Test
    fun `country pages keep the order of every place whose score was known before`() {
        val added = places.filter { it.score != null && "sight:${it.slug}" !in before }.map { it.slug }.toSet()
        places.flatMap { it.countryKeys }.distinct().forEach { country ->
            val order = { list: List<io.tripventory.publicweb.catalogue.PublicPlace>, score: (io.tripventory.publicweb.catalogue.PublicPlace) -> Double ->
                list.filter { country in it.countryKeys }.sortedByDescending(score).map { it.slug }.filter { it !in added }
            }
            assertEquals(order(places) { place -> place.score?.takeIf { place.slug !in added }?.totalOutOf100 ?: -1.0 }, order(places) { it.score?.totalOutOf100 ?: -1.0 })
        }
    }

    @Test
    fun `no place the application rates stays without its score`() {
        places.filter { it.score == null }.forEach { assertNull(byId[ExploreIdentity.sightId(it.slug)], it.slug) }
    }

    @Test
    fun `the web scale of 100 is ten times the application scale of 10`() {
        assertTrue(seeds.isNotEmpty())
        places.mapNotNull { it.score }.forEach { web ->
            val application = byId.values.first { entry ->
                val score = entry.score
                listOf(score.wow, score.uniqueness, score.significance, score.atmosphere, score.experience).joinToString("/") == web.parts()
            }.score
            assertEquals(application.displayedTenths(null), web.totalOutOf100.roundToInt())
        }
    }

    @Test
    fun `a place in several sets has one page and keeps its place in the set`() {
        assertEquals(places.size, places.map { it.slug }.toSet().size)
        val shared = places.filter { it.setCodes.size > 1 }
        assertTrue(shared.any { it.score != null && it.rankInSet != null })
    }
}
