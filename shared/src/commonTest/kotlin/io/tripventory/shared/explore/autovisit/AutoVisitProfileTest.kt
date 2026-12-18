package io.tripventory.shared.explore.autovisit

import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic fixtures only; no real place is qualified by these tests (TV-819). */
class AutoVisitProfileTest {
    private val a = "a0000000-0000-4000-8000-000000000001"
    private val b = "a0000000-0000-4000-8000-000000000002"
    private fun square(w: Double, s: Double, e: Double, n: Double) =
        listOf(listOf(listOf(w, s), listOf(e, s), listOf(e, n), listOf(w, n), listOf(w, s)))

    private val road = VisitExclusion("road", VisitExclusionKind.ROAD, circle = VisitCircle(48.857, 2.295, 20.0))
    private val hotel = VisitExclusion("hotel", VisitExclusionKind.HOTEL, rings = square(2.298, 48.860, 2.2995, 48.8607))

    private fun profile(
        id: String = a,
        mode: AutoVisitMode = AutoVisitMode.AUTO,
        zones: List<VisitZone> = listOf(VisitZone("grounds", rings = square(2.29, 48.857, 2.30, 48.861))),
        role: VisitPointRole = VisitPointRole.VISIT_ZONE,
        exclusionsReviewed: Boolean = true,
        compatibleWith: List<String> = emptyList(),
        offReason: VisitOffReason? = null
    ) = VisitProfile(
        geoEntityId = id,
        version = 1,
        mode = mode,
        pointRole = role,
        offReason = offReason,
        visitZones = if (mode == AutoVisitMode.OFF) emptyList() else zones,
        exclusions = listOf(road, hotel),
        exclusionsReviewed = exclusionsReviewed,
        compatibleWith = compatibleWith,
        sources = if (mode == AutoVisitMode.OFF) emptyList() else listOf(VisitSource("https://example.org/plan", "CC BY 4.0", "Synthetic")),
        reviewedOn = "2026-12-01".takeIf { mode != AutoVisitMode.OFF },
        reviewer = "fixture-reviewer".takeIf { mode != AutoVisitMode.OFF }
    )

    private fun facts(
        id: String = a,
        category: String? = "LANDMARK",
        unesco: String? = null,
        countries: Int = 1,
        components: Int = 0,
        lifecycle: String = "ACTIVE"
    ) = VisitPlaceFacts(id, lifecycle, category, unesco, countries, components)

    private val classes = VisitProfileBundle.parseClasses(
        """
        class_key	max_mode	dwell_seconds	max_accuracy_m	max_speed_mps	rationale
        LANDMARK	AUTO	300	25	3.0	compact
        UNESCO_CULTURAL	AUTO	300	25	3.0	compact
        PEAK	SUGGEST	300	25	3.0	summit
        CAVE	SUGGEST	300	25	3.0	underground
        """.trimIndent()
    )

    private fun resolve(p: VisitProfile?, f: VisitPlaceFacts = facts()) =
        VisitModeResolver.resolve(p, f, f.classKey?.let(classes::get))

    @Test
    fun `AutoVisit qualified compact landmark with reviewed zone and exclusions is AUTO`() {
        val r = resolve(profile())
        assertEquals(AutoVisitMode.AUTO, r.mode)
        assertEquals(VisitModeReason.QUALIFIED, r.reason)
        assertEquals(300, r.dwellSeconds)
        assertTrue(profile().containsDisc(GeoPoint(48.859, 2.295), 20.0))
    }

    @Test
    fun `AutoVisit accuracy disc overlapping a road or hotel is never inside`() {
        val p = profile()
        assertFalse(p.containsDisc(GeoPoint(48.8573, 2.295), 20.0), "disc touches the road exclusion")
        assertFalse(p.containsDisc(GeoPoint(48.86035, 2.29875), 10.0), "fix inside the adjacent hotel")
        assertTrue(p.containsDisc(GeoPoint(48.8595, 2.2965), 10.0))
        assertFalse(p.containsDisc(GeoPoint(48.8595, 2.2965), Double.NaN))
        assertFalse(p.containsDisc(GeoPoint(91.0, 2.2965), 10.0))
    }

    @Test
    fun `AutoVisit adjacent attractions do not both contain a disc straddling their shared edge`() {
        val left = profile()
        val right = profile(id = b, zones = listOf(VisitZone("east", rings = square(2.30, 48.857, 2.31, 48.861))))
        val edge = GeoPoint(48.859, 2.2999)
        assertFalse(left.containsDisc(edge, 15.0))
        assertFalse(right.containsDisc(edge, 15.0))
        assertTrue(left.containsDisc(GeoPoint(48.859, 2.2990), 15.0))
        assertFalse(right.containsDisc(GeoPoint(48.859, 2.2990), 15.0))
    }

    @Test
    fun `AutoVisit nested places need explicit compatibility on both profiles`() {
        val outer = profile(compatibleWith = listOf(b))
        val inner = profile(id = b, zones = listOf(VisitZone("nave", rings = square(2.294, 48.858, 2.296, 48.859))), compatibleWith = listOf(a))
        val bundle = VisitProfileBundle("v1", classes, listOf(outer, inner))
        assertTrue(bundle.compatible(a, b) && bundle.compatible(b, a))
        assertFalse(VisitProfileBundle("v1", classes, listOf(profile(), profile(id = b))).compatible(a, b))
        assertFailsWith<IllegalArgumentException> { VisitProfileBundle("v1", classes, listOf(outer, profile(id = b))) }
        assertFailsWith<IllegalArgumentException> { VisitProfileBundle("v1", classes, listOf(profile(), profile())) }
    }

    @Test
    fun `AutoVisit antimeridian zone contains fixes on both sides of 180 degrees`() {
        val zone = VisitZone("fiji", rings = square(179.99, -16.80, 180.01, -16.79))
        assertNull(VisitGeometry.problem(zone))
        assertTrue(VisitGeometry.discInside(zone, GeoPoint(-16.795, -179.995), 20.0))
        assertTrue(VisitGeometry.discInside(zone, GeoPoint(-16.795, 179.995), 20.0))
        assertFalse(VisitGeometry.discInside(zone, GeoPoint(-16.795, -179.98), 20.0))
        assertTrue(VisitGeometry.discDisjoint(zone, GeoPoint(-16.795, -179.98), 20.0))
        assertFalse(VisitGeometry.discInside(zone, GeoPoint(16.795, 0.005), 20.0), "far side of the globe")
        val jump = VisitZone("bad", rings = listOf(listOf(listOf(179.9, 0.0), listOf(-179.9, 0.0), listOf(-179.9, 0.1), listOf(179.9, 0.1), listOf(179.9, 0.0))))
        assertEquals("ring longitudes must be continuous", VisitGeometry.problem(jump))
    }

    @Test
    fun `AutoVisit invalid zone or exclusion geometry resolves OFF and contains nothing`() {
        val bowtie = VisitZone("bow", rings = listOf(listOf(listOf(0.0, 0.0), listOf(2.0, 1.0), listOf(2.0, 0.0), listOf(0.0, 2.0), listOf(0.0, 0.0))))
        val bad = profile(zones = listOf(bowtie))
        assertEquals("ring self-intersects", VisitGeometry.problem(bowtie))
        assertEquals(AutoVisitMode.OFF, resolve(bad).mode)
        assertEquals(VisitModeReason.INVALID_PROFILE, resolve(bad).reason)
        assertFalse(bad.containsDisc(GeoPoint(0.5, 0.4), 1.0))
        val badExclusion = profile().copy(exclusions = listOf(VisitExclusion("x", VisitExclusionKind.OTHER)))
        assertEquals(AutoVisitMode.OFF, resolve(badExclusion).mode)
        assertFalse(badExclusion.containsDisc(GeoPoint(48.859, 2.295), 20.0))
        val circle = profile(zones = listOf(VisitZone("c", circle = VisitCircle(48.859, 2.295, 60.0))))
        assertEquals(AutoVisitMode.OFF, resolve(circle).mode, "circle without justification")
        val justified = profile(zones = listOf(VisitZone("c", circle = VisitCircle(48.859, 2.295, 60.0, "walled courtyard"))))
        assertEquals(AutoVisitMode.AUTO, resolve(justified).mode)
    }

    @Test
    fun `AutoVisit rejects holes that cross the boundary or overlap other holes`() {
        fun ring(vararg xy: Pair<Int, Int>) = xy.map { (x, y) -> listOf(x.toDouble(), y.toDouble()) }
        val outer = ring(0 to 0, 6 to 0, 6 to 6, 4 to 6, 4 to 2, 2 to 2, 2 to 6, 0 to 6, 0 to 0)
        val crossing = ring(1 to 5, 5 to 5, 3 to 1, 1 to 5)
        assertEquals("hole outside outer ring", VisitGeometry.problem(VisitZone("concave", rings = listOf(outer, crossing))))

        val squareOuter = square(0.0, 0.0, 10.0, 10.0)
        val first = square(2.0, 2.0, 5.0, 5.0)
        val badHoles = listOf(square(4.0, 4.0, 6.0, 6.0), square(3.0, 3.0, 4.0, 4.0), square(5.0, 3.0, 6.0, 4.0))
        badHoles.forEach { hole ->
            val geometry = squareOuter + first + hole
            assertEquals("holes overlap or touch", VisitGeometry.problem(VisitZone("overlap", rings = geometry)))
            val untrusted = profile().copy(exclusions = listOf(VisitExclusion("bad", VisitExclusionKind.ROAD, rings = geometry)))
            assertEquals(AutoVisitMode.OFF, resolve(untrusted).mode)
            assertFalse(untrusted.containsDisc(GeoPoint(48.859, 2.295), 20.0))
        }
        val disjoint = squareOuter + first + square(6.0, 6.0, 8.0, 8.0)
        assertNull(VisitGeometry.problem(VisitZone("valid", rings = disjoint)))
    }

    @Test
    fun `AutoVisit unsafe or closed places are OFF`() {
        val unsafe = profile(mode = AutoVisitMode.OFF, offReason = VisitOffReason.UNSAFE)
        assertEquals(VisitModeReason.PROFILE_OFF, resolve(unsafe).reason)
        assertEquals(AutoVisitMode.OFF, resolve(profile(), facts(lifecycle = "CLOSED")).mode)
        assertEquals(VisitModeReason.NO_PROFILE, resolve(null).reason)
    }

    @Test
    fun `AutoVisit transboundary peak cave serial representative and unreviewed classes only suggest`() {
        assertEquals(VisitModeReason.TRANSBOUNDARY, resolve(profile(), facts(countries = 2)).reason)
        assertEquals(VisitModeReason.CLASS_SUGGEST_ONLY, resolve(profile(), facts(category = "PEAK")).reason)
        assertEquals(VisitModeReason.CLASS_SUGGEST_ONLY, resolve(profile(), facts(category = "CAVE")).reason)
        assertEquals(VisitModeReason.SERIAL, resolve(profile(), facts(category = null, unesco = "CULTURAL", components = 3)).reason)
        assertEquals(VisitModeReason.REPRESENTATIVE_POINT, resolve(profile(role = VisitPointRole.REPRESENTATIVE)).reason)
        assertEquals(VisitModeReason.EXCLUSIONS_UNREVIEWED, resolve(profile(exclusionsReviewed = false)).reason)
        assertEquals(VisitModeReason.UNREVIEWED_CLASS, resolve(profile(), facts(category = "NEW_CLASS")).reason)
        val large = profile(zones = listOf(VisitZone("park", rings = square(2.2, 48.8, 2.3, 48.9))))
        assertEquals(VisitModeReason.LARGE_AREA, resolve(large).reason)
        listOf(facts(countries = 2), facts(category = "PEAK"), facts(category = "NEW_CLASS")).forEach {
            assertEquals(AutoVisitMode.SUGGEST, resolve(profile(), it).mode)
        }
        assertEquals(AutoVisitMode.AUTO, resolve(profile(), facts(category = null, unesco = "CULTURAL")).mode)
    }

    @Test
    fun `AutoVisit no mode without an individually reviewed safe zone`() {
        assertEquals(AutoVisitMode.OFF, resolve(profile(zones = emptyList())).mode)
        assertEquals(AutoVisitMode.OFF, resolve(profile().copy(reviewer = null)).mode)
        assertEquals(AutoVisitMode.OFF, resolve(profile().copy(sources = emptyList())).mode)
        assertEquals(AutoVisitMode.OFF, resolve(profile().copy(sources = listOf(VisitSource("http://x", "CC0", "x")))).mode)
        assertEquals(AutoVisitMode.OFF, resolve(profile(id = b)).mode, "profile keyed to another place")
        val suggest = profile(mode = AutoVisitMode.SUGGEST, zones = emptyList())
        assertEquals(AutoVisitMode.OFF, resolve(suggest).mode)
        val reviewedSuggest = suggest.copy(suggestionZones = listOf(VisitZone("plaza", rings = square(2.29, 48.857, 2.30, 48.861))))
        assertEquals(AutoVisitMode.SUGGEST, resolve(reviewedSuggest).mode)
        assertTrue(reviewedSuggest.suggestsAt(GeoPoint(48.859, 2.295), 20.0))
        assertFalse(reviewedSuggest.containsDisc(GeoPoint(48.859, 2.295), 20.0), "suggestion zones never award")
    }

    @Test
    fun `AutoVisit snapshot profile is invalidated by a stale bundle or an unqualified shipped profile`() {
        fun snapshot(meta: ExploreMetadata) = PlaceSnapshotDto(
            "s1",
            listOf(
                PlaceSnapshotEntryDto(
                    geoEntityId = a, entityType = "ATTRACTION", name = "Fixture", latitude = 48.859, longitude = 2.295,
                    categoryCode = "LANDMARK", worldSetCodes = listOf("WORLD_ICONS_250"), explore = meta
                )
            ),
            ExploreEdition(1, mapOf("1" to "CULTURAL"), visitProfileVersion = "p1")
        )
        val good = ExploreMetadata(1, countryIso3s = listOf("FRA"), profileVersion = "p1", autoVisit = "AUTO", visitProfile = profile())
        // The edition needs its UNESCO roster; give the fixture place that reference.
        val withRef = { m: ExploreMetadata -> snapshot(m.copy(unescoRef = "1", unescoKind = "CULTURAL")).let { s ->
            s.copy(places = s.places.map { it.copy(worldSetCodes = listOf("WORLD_UNESCO")) })
        } }
        val current = assertNotNull(ExploreCatalogue.from(withRef(good), "en", profileVersion = "p1"))
        assertEquals(AutoVisitMode.AUTO, current.places.single().autoVisit)
        assertEquals(profile(), current.visitProfile(a))
        val stale = assertNotNull(ExploreCatalogue.from(withRef(good), "en", profileVersion = "p0"))
        assertEquals(AutoVisitMode.OFF, stale.places.single().autoVisit)
        assertNull(stale.visitProfile(a))
        for (invalidProfile in listOf(null, profile(id = b), profile().copy(reviewer = null))) {
            for (serverMode in listOf("SUGGEST", "AUTO")) {
                val invalid = good.copy(visitProfile = invalidProfile, autoVisit = serverMode)
                val safe = assertNotNull(ExploreCatalogue.from(withRef(invalid), "en", profileVersion = "p1"))
                assertEquals(AutoVisitMode.OFF, safe.places.single().autoVisit)
                assertNull(safe.visitProfile(a))
            }
        }
        val downgraded = good.copy(visitProfile = profile(role = VisitPointRole.REPRESENTATIVE))
        assertEquals(AutoVisitMode.SUGGEST, ExploreCatalogue.from(withRef(downgraded), "en", profileVersion = "p1")!!.places.single().autoVisit)
        val serverSuggest = good.copy(autoVisit = "SUGGEST")
        assertEquals(AutoVisitMode.SUGGEST, ExploreCatalogue.from(withRef(serverSuggest), "en", profileVersion = "p1")!!.places.single().autoVisit)
    }

    @Test
    fun `AutoVisit shard and index parse with version metadata`() {
        val shard = """{"schemaVersion":1,"shard":"a","profiles":[{"geoEntityId":"$a","version":2,"mode":"OFF","pointRole":"VISIT_ZONE","offReason":"CLOSED"}]}"""
        val parsed = VisitProfileBundle.parseShard(shard).single()
        assertEquals(VisitOffReason.CLOSED, parsed.offReason)
        assertEquals(emptyList(), parsed.problems())
        assertFailsWith<IllegalArgumentException> { VisitProfileBundle.parseShard(shard.replace("\"shard\":\"a\"", "\"shard\":\"b\"")) }
        val index = VisitProfileBundle.parseIndex("""{"schemaVersion":1,"bundleVersion":"abc","shards":["a"],"profiles":{"$a":{"version":2,"sha256":"00"}}}""")
        assertEquals(2, index.profiles.getValue(a).version)
    }
}
