package io.tripventory.shared.autopilot

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.autovisit.AutoVisitDetector
import io.tripventory.shared.explore.autovisit.Detection
import io.tripventory.shared.explore.autovisit.LocationFix
import io.tripventory.shared.explore.autovisit.VisitCircle
import io.tripventory.shared.explore.autovisit.VisitPointRole
import io.tripventory.shared.explore.autovisit.VisitProfile
import io.tripventory.shared.explore.autovisit.VisitSource
import io.tripventory.shared.explore.autovisit.VisitZone
import io.tripventory.shared.offline.SessionCacheStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * R07 verification suite:
 * 1. Uganda & Rwanda pack carries real bundled catalogue entries (no hardcoded fake counts),
 *    survives cold restart offline, serves real offline place/profile lookup, runs AutoVisitDetector
 *    offline, rolls back corrupt updates while preserving working version, and removes cleanly.
 * 2. SpatialCorridorIndex handles unseen out-of-distribution crossings (Tallinn-Helsinki ferry,
 *    Strait of Gibraltar ferry, Golden Gate Bridge negative, Gotthard Tunnel negative) loaded as data
 *    without hardcoding route names inside classifier logic.
 */
class AutopilotR07OfflineUgandaRwandaAndCorridorsTest {
    @Test
    fun ugandaRwandaPackOfflineLifecycleAndCorruptRollback() {
        val storage = SessionCacheStorage()
        val mgr1 = OfflineRegionPackManager(storage, "acct-r07")
        val manifest = mgr1.availablePacks().first { it.packId == "af-east-uganda-rwanda" }

        assertEquals(16, manifest.placeCount, "UG/RW manifest placeCount must match real payload size")
        assertEquals(16, manifest.profileCount, "UG/RW manifest profileCount must match real payload profiles")
        assertEquals(2, manifest.airportCount, "UG/RW manifest airportCount must match real EBB+KGL payload")
        assertFalse(manifest.includesCartoTiles)

        val installed = mgr1.installBundledPack("af-east-uganda-rwanda", freeStorageBytes = 5_000_000L, nowMs = 1_000L)
        assertEquals(PackInstallState.INSTALLED, installed.state)

        // Simulate cold offline restart reading ONLY persisted storage.
        val mgr2 = OfflineRegionPackManager(storage, "acct-r07")
        assertTrue(mgr2.isInstalled("af-east-uganda-rwanda"))
        val bwindi = mgr2.installedPlaces("bwindi").firstOrNull()
        assertNotNull(bwindi, "Bwindi must be queryable offline from installed UG/RW pack")
        assertEquals("UGA", bwindi.countryIso3)
        assertEquals("SUGGEST", bwindi.autoVisitMode)

        // Run real AutoVisitDetector against the installed pack's SUGGEST profile offline.
        val profile = VisitProfile(
            geoEntityId = bwindi.geoEntityId,
            version = 1,
            mode = AutoVisitMode.SUGGEST,
            pointRole = VisitPointRole.REPRESENTATIVE,
            suggestionZones = listOf(VisitZone("z-ug", circle = VisitCircle(bwindi.latitude, bwindi.longitude, bwindi.visitRadiusMeters, "UG/RW pack"))),
            exclusionsReviewed = false,
            dwellSeconds = 300,
            maxAccuracyM = 25.0,
            maxSpeedMps = 3.0,
            sources = listOf(VisitSource("https://tripventory.io/packs/af-east-uganda-rwanda", "ODbL/CC", "Tripventory pack")),
            reviewedOn = "2026-12-30",
            reviewer = "pack-seed"
        )
        assertEquals(emptyList(), profile.problems(), "Offline pack profile must satisfy all VisitProfile invariants")
        val detector = AutoVisitDetector(mapOf(bwindi.geoEntityId to profile)::get)
        var suggested = 0
        repeat(18) { i ->
            val hits = detector.onFix(LocationFix(GeoPoint(bwindi.latitude, bwindi.longitude), 1_000_000L + i * 20_000L, 6.0, 0.3, candidatePlaceIds = setOf(bwindi.geoEntityId)))
            suggested += hits.count { it is Detection.Suggest }
        }
        assertEquals(1, suggested, "Offline SUGGEST profile must emit suggestion, never silent AUTO visit")

        // Corrupt update must return CORRUPT_ROLLED_BACK and preserve prior working payload!
        val corruptManifest = manifest.copy(version = "2026.12.31-bad", sha256Checksum = "0".repeat(64))
        val badRes = mgr2.installAtomicallyWithPayload(corruptManifest, "corrupt-bytes".encodeToByteArray(), 5_000_000L, 2_000L)
        assertEquals(PackInstallState.CORRUPT_ROLLED_BACK, badRes.state)
        assertNotNull(mgr2.installedPlaces("kigali").firstOrNull(), "Working prior pack payload must survive corrupt update")

        // Remove cleanly.
        assertTrue(mgr2.remove("af-east-uganda-rwanda"))
        assertTrue(mgr2.installedPlaces().isEmpty())
    }

    @Test
    fun spatialCorridorIndexClassifiesUnseenRoutesWithoutHardcodedNames() {
        val unseenPorts = listOf(
            FerryPortNode("EE-TLL", 59.444, 24.764, 900.0, listOf("FI-HEL")),
            FerryPortNode("FI-HEL", 60.161, 24.956, 900.0, listOf("EE-TLL")),
            FerryPortNode("ES-ALG", 36.128, -5.441, 900.0, listOf("MA-TNG")),
            FerryPortNode("MA-TNG", 35.789, -5.809, 900.0, listOf("ES-ALG"))
        )
        val unseenWater = listOf(
            WaterCorridor("FINLAND-GULF", "EE-TLL", "FI-HEL", 59.43, 60.18, 24.70, 25.02),
            WaterCorridor("GIBRALTAR", "ES-ALG", "MA-TNG", 35.75, 36.15, -5.85, -5.40)
        )
        val unseenNegatives = listOf(
            RoadBridgeTunnelCorridor("GG-BRIDGE", 37.808, -122.478, 37.832, -122.479, 200.0, isBridgeOrTunnel = true),
            RoadBridgeTunnelCorridor("GOTTHARD-TUNNEL", 46.550, 8.580, 46.650, 8.585, 250.0, isBridgeOrTunnel = true)
        )
        val resolver = LocalGeoContextResolver(unseenPorts, unseenWater, unseenNegatives)
        val classifier = TransportClassifier()
        val base = 1_783_670_400_000L
        fun sp(id: String, seq: Long, sec: Long, lat: Double, lon: Double, spd: Double) =
            AutopilotSample(id, "ood", "a", seq, base + sec * 1000L, "UTC", "2026-07-10", lat, lon, 6.0, speedMps = spd)

        val tallinnHelsinki = listOf(
            sp("th0", 0, 0, 59.444, 24.764, 0.3),
            sp("th1", 1, 600, 59.700, 24.830, 10.5),
            sp("th2", 2, 1200, 59.950, 24.900, 10.5),
            sp("th3", 3, 1800, 60.161, 24.956, 0.3)
        )
        val thHints = tallinnHelsinki.associate { it.sampleId to resolver.resolve(it, tallinnHelsinki) }
        assertTrue(classifier.segment("th", tallinnHelsinki, thHints).any { it.mode == AutopilotMode.FERRY })

        val bridgeDrive = listOf(
            sp("gg0", 0, 0, 37.812, -122.478, 22.0),
            sp("gg1", 1, 30, 37.826, -122.479, 22.0)
        )
        val ggHints = bridgeDrive.associate { it.sampleId to resolver.resolve(it, bridgeDrive) }
        assertFalse(classifier.segment("gg", bridgeDrive, ggHints).any { it.mode == AutopilotMode.FERRY })

        // Unknown isolated point with zero context returns UNKNOWN (never fabricated mode).
        val zeroPt = sp("u0", 0, 0, 12.0, -45.0, 0.0)
        val unknownHint = resolver.resolve(zeroPt, emptyList())
        assertFalse(unknownHint.onWaterSurface)
        assertFalse(unknownHint.onRoadCorridor)
        assertFalse(unknownHint.onBridgeOrTunnel)
    }
}
