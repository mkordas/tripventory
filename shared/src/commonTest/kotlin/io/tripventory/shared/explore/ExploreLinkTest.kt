package io.tripventory.shared.explore

import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.SightScoreDimension
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.journey.GpxCodec
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExploreLinkTest {

    @Test
    fun tooLongPublicLinkIsNotPresentedAsShareable() {
        val codes = (0 until 20).map { "A".repeat(46) + it.toString().padStart(2, '0') }.toSet()
        val result = ExploreLinkCodec.build(
            center = GeoPoint(52.0, 21.0), zoom = 12.0,
            filter = ExploreFilter(categories = codes, setCodes = codes, queryText = "ą".repeat(120)),
            webBaseUrl = "https://example.invalid",
        )
        assertIs<ExploreAreaLinkBuildResult.TooLong>(result)
    }

    private fun samplePlaces(): List<ExplorePlace> = listOf(
        ExplorePlace(
            id = "11111111-1111-1111-1111-111111111111",
            name = "Matterhorn & Hörnli <Hut> \"North\"",
            lat = 45.976574,
            lon = 7.658452,
            categoryCode = "PEAK",
            unescoKind = null,
            rarity = RarityTier.EPIC,
            prominence = 10,
            countryIso3 = listOf("CHE", "ITA"),
            setCodes = listOf("WORLD_PEAKS_VOLCANOES"),
            artKey = "matterhorn",
            componentCount = 1,
            componentPoints = emptyList(),
            autoVisit = AutoVisitMode.SUGGEST,
        ),
        ExplorePlace(
            id = "22222222-2222-2222-2222-222222222222",
            name = "Taj Mahal",
            lat = 27.175144,
            lon = 78.042142,
            categoryCode = "LANDMARK",
            unescoKind = UnescoKind.CULTURAL,
            rarity = RarityTier.LEGENDARY,
            prominence = 5,
            countryIso3 = listOf("IND"),
            setCodes = listOf("WORLD_ICONS_250", "WORLD_UNESCO"),
            artKey = "taj-mahal",
            componentCount = 1,
            componentPoints = emptyList(),
            autoVisit = AutoVisitMode.AUTO,
        ),
        ExplorePlace(
            id = "33333333-3333-3333-3333-333333333333",
            name = "Unmapped Mystery Wonder",
            lat = null,
            lon = null,
            categoryCode = "LANDMARK",
            unescoKind = UnescoKind.MIXED,
            rarity = RarityTier.RARE,
            prominence = 20,
            countryIso3 = listOf("PER"),
            setCodes = emptyList(),
            artKey = null,
            componentCount = 0,
            componentPoints = emptyList(),
            autoVisit = AutoVisitMode.OFF,
        ),
        ExplorePlace(
            id = "44444444-4444-4444-4444-444444444444",
            name = "Fiji Antimeridian Reef",
            lat = -16.812345,
            lon = 179.987654,
            categoryCode = "ISLAND",
            unescoKind = UnescoKind.NATURAL,
            rarity = RarityTier.MYTHIC,
            prominence = 30,
            countryIso3 = listOf("FJI"),
            setCodes = listOf("WORLD_ISLANDS"),
            artKey = null,
            componentCount = 1,
            componentPoints = emptyList(),
            autoVisit = AutoVisitMode.OFF,
        ),
    )

    private fun sampleState(): ExploreState = ExploreState(
        footprintBeenIds = setOf("22222222-2222-2222-2222-222222222222"),
        evidencesByPlace = mapOf(
            "22222222-2222-2222-2222-222222222222" to listOf(
                PlaceEvidence(
                    evidenceId = "priv-ev-secret-999",
                    placeId = "22222222-2222-2222-2222-222222222222",
                    precision = EvidencePrecision.EXACT_DAY,
                    startDate = LocalDate(2025, 3, 14),
                    endDate = LocalDate(2025, 3, 14),
                )
            )
        ),
        wantEpisodesByPlace = mapOf(
            "11111111-1111-1111-1111-111111111111" to listOf(
                WantEpisode(
                    episodeId = "priv-ep-secret-111",
                    placeId = "11111111-1111-1111-1111-111111111111",
                    wantedOn = LocalDate(2026, 1, 10),
                )
            ),
            "22222222-2222-2222-2222-222222222222" to listOf(
                WantEpisode(
                    episodeId = "priv-ep-secret-222",
                    placeId = "22222222-2222-2222-2222-222222222222",
                    wantedOn = LocalDate(2026, 2, 1), // Go again after 2025 visit
                )
            ),
            "33333333-3333-3333-3333-333333333333" to listOf(
                WantEpisode(
                    episodeId = "priv-ep-secret-333",
                    placeId = "33333333-3333-3333-3333-333333333333",
                    wantedOn = LocalDate(2026, 3, 5),
                )
            ),
        ),
    )

    @Test
    fun publicAreaLinkRoundtripPreservesCameraAndPublicFiltersOnly() {
        val filter = ExploreFilter(
            status = ExploreStatusFilter.WANT, // must be stripped
            unescoKinds = setOf(UnescoKind.CULTURAL, UnescoKind.NATURAL),
            categories = setOf("PEAK", "LANDMARK"),
            rarities = setOf(RarityTier.EPIC, RarityTier.LEGENDARY),
            setCodes = setOf("WORLD_ICONS_250"),
            countryIso3 = setOf("CHE", "ITA"),
            continentCodes = setOf("EU"),
            queryText = "Hörnli & Alps",
            autoVisitModes = setOf(AutoVisitMode.AUTO), // must be stripped
            onlyUnmapped = true, // must be stripped
            minimumScoreHundredths = 875,
            minimumScoreDimension = SightScoreDimension.WOW,
            topScoreCount = 100,
            ids = setOf("11111111-1111-1111-1111-111111111111"), // hunt IDs must be stripped
            bestInMonth = 7,
            detourLevels = setOf(DetourWorthiness.WORLD_JOURNEY),
            stepFreeOnly = true,
            excludeHighCrowdRisk = true,
        )
        val built = ExploreLinkCodec.build(
            center = GeoPoint(45.97657, 7.65845),
            zoom = 11.5,
            filter = filter,
            sort = ExploreSort.DATE_WANTED, // personal sort must be stripped
            isLocationDerivedCenter = false,
            webBaseUrl = "https://example.invalid",
        )
        val ready = assertIs<ExploreAreaLinkBuildResult.Ready>(built)
        assertTrue(ready.strippedPrivateCriteria)
        assertNotNull(ready.url)
        assertTrue(ready.url.startsWith("https://example.invalid/#/explore?"))
        // Verify zero private/personal data in URL
        for (forbidden in listOf("status=", "ids=", "WANT", "BEEN", "DATE_WANTED", "11111111", "autoVisit")) {
            assertFalse(ready.hash.contains(forbidden, ignoreCase = true), "Public link leaked $forbidden: ${ready.hash}")
        }

        val parsed = assertNotNull(ExploreLinkCodec.parse(ready.url))
        assertTrue(abs(parsed.center.lat - 45.97657) < 1e-5)
        assertTrue(abs(parsed.center.lon - 7.65845) < 1e-5)
        assertTrue(abs(parsed.zoom - 11.5) < 1e-2)
        assertEquals(ExploreStatusFilter.ALL, parsed.filter.status)
        assertTrue(parsed.filter.ids.isEmpty())
        assertTrue(parsed.filter.autoVisitModes.isEmpty())
        assertFalse(parsed.filter.onlyUnmapped)
        assertEquals(ExploreSort.PROMINENCE, parsed.sort)
        assertEquals(setOf(UnescoKind.CULTURAL, UnescoKind.NATURAL), parsed.filter.unescoKinds)
        assertEquals(setOf("PEAK", "LANDMARK"), parsed.filter.categories)
        assertEquals(setOf(RarityTier.EPIC, RarityTier.LEGENDARY), parsed.filter.rarities)
        assertEquals(setOf("WORLD_ICONS_250"), parsed.filter.setCodes)
        assertEquals(setOf("CHE", "ITA"), parsed.filter.countryIso3)
        assertEquals(setOf("EU"), parsed.filter.continentCodes)
        assertEquals("Hörnli & Alps", parsed.filter.queryText)
        assertEquals(875, parsed.filter.minimumScoreHundredths)
        assertEquals(SightScoreDimension.WOW, parsed.filter.minimumScoreDimension)
        assertEquals(100, parsed.filter.topScoreCount)
        assertEquals(7, parsed.filter.bestInMonth)
        assertEquals(setOf(DetourWorthiness.WORLD_JOURNEY), parsed.filter.detourLevels)
        assertTrue(parsed.filter.stepFreeOnly)
        assertTrue(parsed.filter.excludeHighCrowdRisk)
    }

    @Test
    fun locationDerivedCenterRequiresDeliberateConfirmation() {
        val blocked = ExploreLinkCodec.build(
            center = GeoPoint(52.2297, 21.0122),
            zoom = 12.0,
            isLocationDerivedCenter = true,
            locationCenterConfirmed = false,
        )
        assertIs<ExploreAreaLinkBuildResult.RequiresLocationCenterConfirmation>(blocked)

        val confirmed = ExploreLinkCodec.build(
            center = GeoPoint(52.2297, 21.0122),
            zoom = 12.0,
            isLocationDerivedCenter = true,
            locationCenterConfirmed = true,
        )
        val ready = assertIs<ExploreAreaLinkBuildResult.Ready>(confirmed)
        assertEquals("#/explore?lat=52.2297&lon=21.0122&z=12", ready.hash)
    }

    @Test
    fun publicLinkStripsAndIgnoresUserSpecificQueryParams() {
        val tainted = "#/explore?lat=48.8584&lon=2.2945&z=13&status=BEEN&ids=11111111-1111-1111-1111-111111111111&userId=u-123&token=SYNTH-TOK&sort=DATE_INKED&unesco=CULTURAL"
        val parsed = assertNotNull(ExploreLinkCodec.parse(tainted))
        assertEquals(ExploreStatusFilter.ALL, parsed.filter.status)
        assertTrue(parsed.filter.ids.isEmpty())
        assertEquals(ExploreSort.PROMINENCE, parsed.sort)
        assertEquals(setOf(UnescoKind.CULTURAL), parsed.filter.unescoKinds)
        val reEncoded = ExploreLinkCodec.encodeHash(parsed)
        assertFalse(reEncoded.contains("status"))
        assertFalse(reEncoded.contains("userId"))
        assertFalse(reEncoded.contains("token"))
        assertFalse(reEncoded.contains("DATE_INKED"))
    }

    @Test
    fun malformedOversizedAndInjectionAreaLinksAreRejected() {
        val badInputs = listOf(
            "",
            "   ",
            "#/explore?lat=45.0&lon=7.0", // missing zoom
            "#/explore?lat=91.0&lon=7.0&z=10", // lat out of bounds
            "#/explore?lat=-90.1&lon=7.0&z=10",
            "#/explore?lat=45.0&lon=181.0&z=10", // lon out of bounds
            "#/explore?lat=NaN&lon=7.0&z=10",
            "#/explore?lat=Infinity&lon=7.0&z=10",
            "#/explore?lat=45.0&lon=7.0&z=0.5", // zoom too low
            "#/explore?lat=45.0&lon=7.0&z=25", // zoom too high
            "#/explore?lat=45.0&lat=46.0&lon=7.0&z=10", // duplicate lat
            "#/explore?lat=45.0&lon=7.0&z=10&unesco=INVALID",
            "#/explore?lat=45.0&lon=7.0&z=10&country=<script>alert(1)</script>",
            "#/explore?lat=45.0&lon=7.0&z=10&country=POLAND", // not ISO3
            "#/explore?lat=45.0&lon=7.0&z=10&month=13",
            "#/explore?lat=45.0&lon=7.0&z=10&minScore=1001",
            "#/explore?lat=45.0&lon=7.0&z=10&top=999",
            "#/explore?lat=45.0&lon=7.0&z=10&stepFree=maybe",
            "#/explore?lat=45.0&lon=7.0&z=10&q=%ZZ", // invalid percent-encoding
            "#/explore?lat=45.0&lon=7.0&z=10&q=hello%00world", // null byte after decode
            "#/explore?lat=45.0&lon=7.0&z=10&q=line1%0D%0Aline2", // CRLF injection
            "#/explore?lat=45.0&lon=7.0&z=10\r\nX-Injected: 1",
            "javascript:alert(1)#/explore?lat=45.0&lon=7.0&z=10",
            "data:text/html,<script>alert(1)</script>#/explore?lat=45.0&lon=7.0&z=10",
            "#/explore/collections?lat=45.0&lon=7.0&z=10", // wrong section
            "#/explore?lat=45.0&lon=7.0&z=10&q=" + "a".repeat(ExploreLinkCodec.MAX_QUERY_TEXT_LENGTH + 1),
            "#/explore?lat=45.0&lon=7.0&z=10&" + (1..40).joinToString("&") { "k$it=v$it" }, // > MAX_PARAMS
            "#/explore?lat=45.0&lon=7.0&z=10&country=" + (1..25).joinToString(",") { "AA${'A' + (it % 26)}" }, // > MAX_FACET_VALUES
            "#/explore?lat=45.0&lon=7.0&z=10&x=" + "a".repeat(ExploreLinkCodec.MAX_LINK_LENGTH), // oversized
        )
        for (bad in badInputs) {
            assertNull(ExploreLinkCodec.parse(bad), "Expected malformed/injection input to be rejected: ${bad.take(80)}")
        }
    }

    @Test
    fun appRoutesRoundtripsExploreAreaLink() {
        val hash = "#/explore?lat=45.97657&lon=7.65845&z=11.5&unesco=NATURAL&sort=RARITY"
        val parsed = AppRoutes.parse(hash)
        val explore = assertIs<AppRoute.Explore>(parsed)
        assertNull(explore.section)
        val link = assertNotNull(explore.areaLink)
        assertEquals(setOf(UnescoKind.NATURAL), link.filter.unescoKinds)
        assertEquals(ExploreSort.RARITY, link.sort)
        assertEquals(hash, AppRoutes.toHash(explore))
    }

    @Test
    fun exportRoundtripAllFormatsGpxKmlGeoJsonWithSpecialCharsAndUnicode() {
        val places = samplePlaces()
        val state = sampleState()
        for (format in ExploreExportFormat.entries) {
            val preview = ExploreExportCodec.buildExport(
                places = places,
                state = state,
                options = ExploreExportOptions(
                    scope = ExploreExportScope.DREAM_MAP,
                    format = format,
                    includeStatus = true,
                    includeDates = true,
                    approximateCoordinates = false,
                ),
            )
            // Matterhorn (WANT) + Taj Mahal (GO_AGAIN) exported; Unmapped Mystery Wonder (WANT, null coords) skipped!
            assertEquals(2, preview.exportedCount, "format=$format")
            assertEquals(setOf("Matterhorn & Hörnli <Hut> \"North\"", "Taj Mahal"), preview.previewPlaceNames.toSet(), "format=$format")
            assertEquals(1, preview.skippedUnmappedCount, "format=$format")
            assertTrue(preview.fileName.endsWith(".${format.extension}"))
            // Verify private internal IDs never appear in exported content
            assertFalse(preview.content.contains("priv-ep-secret"), "format=$format leaked episodeId")
            assertFalse(preview.content.contains("priv-ev-secret"), "format=$format leaked evidenceId")

            val roundtripped = when (format) {
                ExploreExportFormat.GPX -> ExploreExportCodec.parseGpx(preview.content)
                ExploreExportFormat.KML -> ExploreExportCodec.parseKml(preview.content)
                ExploreExportFormat.GEOJSON -> ExploreExportCodec.parseGeoJson(preview.content)
            }
            assertEquals(2, roundtripped.size, "roundtrip count for $format")
            if (format == ExploreExportFormat.GPX) {
                val tajWaypoint = preview.content.substringAfter("<name>Taj Mahal</name>").substringBefore("</wpt>")
                assertTrue("<sym>" in tajWaypoint && "<type>" in tajWaypoint)
                assertTrue(tajWaypoint.indexOf("<sym>") < tajWaypoint.indexOf("<type>"), "GPX 1.1 waypoint order")
            }
            val taj = roundtripped.first { it.name == "Taj Mahal" }
            assertEquals("GO_AGAIN", taj.status)
            assertEquals(UnescoKind.CULTURAL, taj.unescoKind)
            assertEquals("2026-02-01", taj.wantedOn)
            assertEquals("2025-03-14", taj.inkedOn)
            assertTrue(abs(taj.latitude - 27.175144) < 1e-5)
            assertTrue(abs(taj.longitude - 78.042142) < 1e-5)

            val matterhorn = roundtripped.first { it.name.startsWith("Matterhorn") }
            assertEquals("Matterhorn & Hörnli <Hut> \"North\"", matterhorn.name)
            assertEquals("WANT", matterhorn.status)
            assertEquals(listOf("CHE", "ITA"), matterhorn.countries)
        }
    }

    @Test
    fun exportPrivacyControlsDefaultExcludeDatesAndSupportApproximateCoordinates() {
        val places = samplePlaces()
        val state = sampleState()
        val defaultOptions = ExploreExportOptions(scope = ExploreExportScope.BEEN, format = ExploreExportFormat.GEOJSON)
        assertFalse(defaultOptions.includeDates)
        val preview = ExploreExportCodec.buildExport(places, state, defaultOptions)
        assertEquals(1, preview.exportedCount) // Taj Mahal (GO_AGAIN counts as Been)
        assertFalse(preview.content.contains("2025-03-14"))
        assertFalse(preview.content.contains("2026-02-01"))

        val approxPreview = ExploreExportCodec.buildExport(
            places = places,
            state = state,
            options = ExploreExportOptions(
                scope = ExploreExportScope.DREAM_MAP,
                format = ExploreExportFormat.GPX,
                includeStatus = false,
                includeDates = false,
                approximateCoordinates = true,
            ),
        )
        val parsed = ExploreExportCodec.parseGpx(approxPreview.content)
        val taj = parsed.first { it.name == "Taj Mahal" }
        assertEquals(27.18, taj.latitude)
        assertEquals(78.04, taj.longitude)
        assertNull(taj.status)
        assertNull(taj.wantedOn)
        assertNull(taj.inkedOn)
    }

    @Test
    fun xmlAndJsonImportRejectXxeOversizedAndMalformedPayloads() {
        val xxeGpx = """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><gpx version="1.1"><wpt lat="1" lon="1"><name>&xxe;</name></wpt></gpx>"""
        assertFailsWith<IllegalArgumentException> { ExploreExportCodec.parseGpx(xxeGpx) }

        val xxeKml = """<?xml version="1.0"?><!DOCTYPE kml [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><kml><Document><Placemark><name>&xxe;</name><Point><coordinates>1,1</coordinates></Point></Placemark></Document></kml>"""
        assertFailsWith<IllegalArgumentException> { ExploreExportCodec.parseKml(xxeKml) }

        val oversized = "<gpx>" + " ".repeat(1000) + "</gpx>"
        assertFailsWith<IllegalArgumentException> { ExploreExportCodec.parseGpx(oversized, maxChars = 100) }
        assertFailsWith<IllegalArgumentException> { ExploreExportCodec.parseKml(oversized, maxChars = 100) }
        assertFailsWith<IllegalArgumentException> { ExploreExportCodec.parseGeoJson("{}", maxChars = 1) }

        // Invalid JSON type rejected
        assertFailsWith<IllegalArgumentException> { ExploreExportCodec.parseGeoJson("""{"type":"Point","coordinates":[0,0]}""") }

        // Control chars stripped from XML escaping
        val escaped = GpxCodec.escapeXml("Safe\u0000Text\u0007<&>'\"")
        assertEquals("SafeText&lt;&amp;&gt;&apos;&quot;", escaped)
        assertEquals("SafeText<&>'\"", GpxCodec.unescapeXml(escaped))
    }
}
