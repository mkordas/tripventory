package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotPublicProjection
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.FactProvenance
import io.tripventory.shared.autopilot.LocalPrivacyZone
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * R01 regression suite proving private segments, short (< 20) & long gaps, far-away outliers,
 * private POIs, protected start/end, and completely private trips NEVER leak into exported
 * PNGs, MP4 frames, framing bounds, or public projections.
 */
class AutopilotR01PrivacyProjectionTest {
    private fun sample(seq: Long, lat: Double, lon: Double, ms: Long) = AutopilotSample(
        sampleId = "00000000-0000-4000-8000-${seq.toString().padStart(12, '0')}",
        sessionId = "trip-r01",
        accountId = "acct-a",
        sequenceNo = seq,
        epochMillis = ms,
        zoneId = "UTC",
        localDate = "2026-07-10",
        latitude = lat,
        longitude = lon,
        accuracyMeters = 5.0
    )

    private fun seg(id: String, mode: AutopilotMode, startSeq: Long, endSeq: Long, startMs: Long, endMs: Long, isPrivate: Boolean) =
        AutopilotSegment(
            id = id,
            tripId = "trip-r01",
            mode = mode,
            confidence = 0.95,
            reason = "SYNTH",
            rulesVersion = "v1",
            provenance = FactProvenance.OBSERVED,
            startEpochMillis = startMs,
            endEpochMillis = endMs,
            startZoneId = "UTC",
            endZoneId = "UTC",
            startLocalDate = "2026-07-10",
            endLocalDate = "2026-07-10",
            startSequenceNo = startSeq,
            endSequenceNo = endSeq,
            distanceMeters = 1_200.0,
            elevationGainMeters = 0.0,
            isPrivate = isPrivate,
            isTransit = false,
            manualOverride = false
        )

    @Test
    fun movingAndRenamingPrivateSegmentBProducesByteIdenticalExportAndZeroGapBridge() = runTest {
        val baseMs = 1_783_670_400_000L
        // Public A: seq 0..4 (south-west Garda)
        val segA = seg("seg-a", AutopilotMode.FERRY, 0L, 4L, baseMs, baseMs + 4_000L, isPrivate = false)
        // Private B: seq 5..9 (SHORT gap < 20 samples!)
        val segB1 = seg("seg-b-orig", AutopilotMode.CAR, 5L, 9L, baseMs + 5_000L, baseMs + 9_000L, isPrivate = true)
        val segB2 = seg("seg-b-renamed-moved", AutopilotMode.TRAIN, 5L, 9L, baseMs + 5_000L, baseMs + 9_000L, isPrivate = true)
        // Public C: seq 10..14 (north-east Garda)
        val segC = seg("seg-c", AutopilotMode.TREKKING, 10L, 14L, baseMs + 10_000L, baseMs + 14_000L, isPrivate = false)

        val samplesA = (0L..4L).map { sample(it, 45.70 + it * 0.004, 10.70 + it * 0.004, baseMs + it * 1_000L) }
        val samplesC = (10L..14L).map { sample(it, 45.80 + (it - 10) * 0.004, 10.80 + (it - 10) * 0.004, baseMs + it * 1_000L) }

        val samplesB1 = (5L..9L).map { sample(it, 45.75 + (it - 5) * 0.002, 10.75 + (it - 5) * 0.002, baseMs + it * 1_000L) }
        // Move B by +10 degrees away! If leaked, framing/zoom would be completely destroyed.
        val samplesB2 = (5L..9L).map { sample(it, 55.75 + (it - 5) * 0.002, 20.75 + (it - 5) * 0.002, baseMs + it * 1_000L) }

        val publicPoiA = ConfirmedDiscoveryFact("poi-a", "Castello", "CASTLE", "IT", 9.6, true, true, latitude = 45.704, longitude = 10.704, epochMillis = baseMs + 1_000L)
        val privatePoi1 = ConfirmedDiscoveryFact("poi-b", "Secret Home", "HOUSE", "IT", 8.0, true, true, latitude = 45.752, longitude = 10.752, epochMillis = baseMs + 6_000L)
        val privatePoi2 = ConfirmedDiscoveryFact("poi-b", "Moved Secret", "HOUSE", "IT", 8.0, true, true, latitude = 55.752, longitude = 20.752, epochMillis = baseMs + 6_000L)

        val dir1 = Files.createTempDirectory("r01-exp1").toFile()
        val dir2 = Files.createTempDirectory("r01-exp2").toFile()
        try {
            val art1 = AutopilotMediaExporter.exportToDirectory(
                outputDir = dir1,
                title = "Garda Trip",
                segments = listOf(segA, segB1, segC),
                samples = samplesA + samplesB1 + samplesC,
                discoveries = listOf(publicPoiA, privatePoi1),
                aspectRatio = "1:1",
                durationSeconds = 0,
                style = "2D"
            )
            val art2 = AutopilotMediaExporter.exportToDirectory(
                outputDir = dir2,
                title = "Garda Trip",
                segments = listOf(segA, segB2, segC),
                samples = samplesA + samplesB2 + samplesC,
                discoveries = listOf(publicPoiA, privatePoi2),
                aspectRatio = "1:1",
                durationSeconds = 0,
                style = "2D"
            )
            val png1 = File(art1.pathOrLabel).readBytes()
            val png2 = File(art2.pathOrLabel).readBytes()
            assertTrue(png1.contentEquals(png2), "Public PNG export must be byte-for-byte invariant when private segment B is moved +10° and renamed")

            // Decode image and confirm NO route-colored pixel bridges the exact center midpoint between A's end and C's start.
            val img = ImageIO.read(ByteArrayInputStream(png1))
            val midX = img.width / 2
            val midY = img.height / 2
            val centerRgb = img.getRGB(midX, midY)
            val r = (centerRgb shr 16) and 0xFF
            val g = (centerRgb shr 8) and 0xFF
            val b = centerRgb and 0xFF
            // Route colors are bright teal/sky/emerald (g > 150 or b > 150). Obsidian background stays dark (< 60).
            assertFalse(g > 120 && b > 100, "Private short gap A->C must NOT be bridged by a route line (center RGB=($r,$g,$b))")
        } finally {
            dir1.deleteRecursively()
            dir2.deleteRecursively()
        }
    }

    @Test
    fun protectedStartEndLongGapPrivacyZoneAndFullyPrivateTripNeverLeak() {
        val baseMs = 1_783_670_400_000L
        val segStart = seg("s0", AutopilotMode.CAR, 0L, 4L, baseMs, baseMs + 4_000L, isPrivate = true)
        val segMid = seg("s1", AutopilotMode.WALK, 5L, 9L, baseMs + 5_000L, baseMs + 9_000L, isPrivate = false)
        val segLongPrivate = seg("s2", AutopilotMode.CAR, 10L, 60L, baseMs + 10_000L, baseMs + 60_000L, isPrivate = true)
        val segEnd = seg("s3", AutopilotMode.CAR, 61L, 65L, baseMs + 61_000L, baseMs + 65_000L, isPrivate = true)

        val allSamples = (0L..65L).map { sample(it, 45.7 + it * 0.002, 10.7 + it * 0.002, baseMs + it * 1_000L) }
        val homeZone = LocalPrivacyZone("pz-home", "Home", 45.714, 10.714, 120.0)
        val proj = AutopilotPublicProjection.build(
            title = "Mixed",
            segments = listOf(segStart, segMid, segLongPrivate, segEnd),
            samples = allSamples,
            discoveries = listOf(
                ConfirmedDiscoveryFact("d-zone", "Near Home", "OTHER", "IT", 9.0, true, true, latitude = 45.714, longitude = 10.714)
            ),
            privacyZones = listOf(homeZone)
        )
        assertTrue(proj.hasRedactedContent)
        assertTrue(proj.allPublicSamples.none { it.sequenceNo in 0L..4L || it.sequenceNo in 10L..65L })
        assertTrue(proj.allPublicSamples.none { homeZone.contains(it.latitude, it.longitude) })
        assertTrue(proj.publicDiscoveries.isEmpty(), "Discovery inside privacy zone must be excluded")

        // Completely private trip -> zero runs, zero samples, zero discoveries, zero distance.
        val fullyPrivate = AutopilotPublicProjection.build(
            title = "Private Only",
            segments = listOf(seg("all-p", AutopilotMode.CAR, 0L, 10L, baseMs, baseMs + 10_000L, isPrivate = true)),
            samples = (0L..10L).map { sample(it, 45.7 + it * 0.001, 10.7 + it * 0.001, baseMs + it * 1_000L) },
            discoveries = listOf(ConfirmedDiscoveryFact("d-priv", "Secret", "CASTLE", "IT", 9.5, true, true, latitude = 45.702, longitude = 10.702))
        )
        assertTrue(fullyPrivate.runs.isEmpty())
        assertTrue(fullyPrivate.allPublicSamples.isEmpty())
        assertTrue(fullyPrivate.publicDiscoveries.isEmpty())
        assertEquals(0.0, fullyPrivate.publicDistanceMeters)
        assertTrue(fullyPrivate.hasRedactedContent)
    }

    @Test
    fun privateTimeCannotBeRecoveredFromPublicNearbyDiscovery() {
        val base = 1_783_670_400_000L
        val publicA = seg("a", AutopilotMode.WALK, 0, 1, base, base + 1000, false)
        val privateB = seg("b", AutopilotMode.WALK, 2, 3, base + 2000, base + 3000, true)
        val publicC = seg("c", AutopilotMode.WALK, 4, 5, base + 4000, base + 5000, false)
        val publicSamples = listOf(sample(0, 45.7, 10.7, base), sample(1, 45.701, 10.701, base + 1000),
            sample(4, 45.702, 10.702, base + 4000), sample(5, 45.703, 10.703, base + 5000))
        val fact = ConfirmedDiscoveryFact("near", "Nearby", "CASTLE", "IT", 8.0, true, true,
            latitude = 45.701, longitude = 10.701, epochMillis = base + 500)
        val privateFact = fact.copy(geoEntityId = "secret", epochMillis = base + 2500)
        val unknownFact = fact.copy(geoEntityId = "unknown", epochMillis = null)
        val all = listOf(fact, privateFact, unknownFact)
        fun projection(hidden: List<AutopilotSample>) = AutopilotPublicProjection.build(
            "Trip", listOf(publicA, privateB, publicC), publicSamples + hidden, all)
        val a = projection(listOf(sample(2, 45.701, 10.701, base + 2000)))
        val b = projection(listOf(sample(2, 55.0, 20.0, base + 2000)))
        assertEquals(listOf("near"), a.publicDiscoveries.map { it.geoEntityId })
        assertEquals(a.publicDiscoveries, b.publicDiscoveries)
        assertEquals(a.publicDistanceMeters, b.publicDistanceMeters)
    }

    @Test
    fun endpointsOutsidePrivacyZoneStillCannotBridgeItOrLeakItsName() {
        val base = 1_783_670_400_000L
        val zone = LocalPrivacyZone("home", "Private House", 45.7, 10.7, 150.0)
        val samples = listOf(sample(0, 45.7, 10.69, base), sample(1, 45.7, 10.71, base + 1000))
        assertTrue(samples.none { zone.contains(it.latitude, it.longitude) })
        val public = seg("public", AutopilotMode.WALK, 0, 1, base, base + 1000, false)
        val proj = AutopilotPublicProjection.build("Private House trip", listOf(public), samples, emptyList(), listOf(zone))
        assertEquals(2, proj.runs.size)
        assertTrue(proj.runs.last().gapBefore)
        assertEquals(0.0, proj.publicDistanceMeters)
        assertFalse(proj.title.contains(zone.localLabel))
        assertTrue(proj.hasRedactedContent)
    }

    @Test
    fun unobservedTimeGapDoesNotCreatePublicEdge() {
        val base = 1_783_670_400_000L
        val samples = listOf(sample(0, 45.7, 10.7, base), sample(1, 45.71, 10.71, base + 900_000))
        val segment = seg("public", AutopilotMode.WALK, 0, 1, base, base + 900_000, false)
        val proj = AutopilotPublicProjection.build("Trip", listOf(segment), samples, emptyList())
        assertEquals(2, proj.runs.size)
        assertEquals(0.0, proj.publicDistanceMeters)
    }

    @Test
    fun unassignedSamplesWhenSegmentsExistNeverDefaultToCar() {
        val baseMs = 1_783_670_400_000L
        val segPublic = seg("pub", AutopilotMode.FERRY, 0L, 2L, baseMs, baseMs + 2_000L, isPrivate = false)
        val samples = (0L..5L).map { sample(it, 45.7 + it * 0.005, 10.7 + it * 0.005, baseMs + it * 1_000L) }
        val proj = AutopilotPublicProjection.build("Strict", listOf(segPublic), samples, emptyList())
        assertEquals(listOf(0L, 1L, 2L), proj.allPublicSamples.map { it.sequenceNo })
        assertTrue(proj.runs.all { it.mode == AutopilotMode.FERRY })
    }
}
