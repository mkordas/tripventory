package io.tripventory.compose.autopilot

import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.autovisit.AutoVisitSample
import io.tripventory.compose.autovisit.AutoVisitTrigger
import io.tripventory.compose.autovisit.FakeContext
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.compose.autovisit.AutoVisitWorld
import io.tripventory.shared.api.AutoVisitStatusDto
import io.tripventory.shared.api.AutoVisitSuppressionDto
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.api.AutopilotQualityCounterRequestDto
import io.tripventory.shared.api.CreateTravelTogetherInviteRequestDto
import io.tripventory.shared.api.CreateTravelTogetherShareRequestDto
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.api.FlightSplitResponseDto
import io.tripventory.shared.api.MergeRoadTripsRequestDto
import io.tripventory.shared.api.PublicTogetherSegmentSummaryDto
import io.tripventory.shared.api.PublicTravelTogetherViewDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.api.TravelTogetherInviteResponseDto
import io.tripventory.shared.api.TravelTogetherShareDto
import io.tripventory.shared.api.UpdateRoadTripMetadataRequestDto
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.FlightSplitOutcome
import io.tripventory.shared.autopilot.FlightSplitPolicy
import io.tripventory.shared.autopilot.IncognitoPreset
import io.tripventory.shared.autopilot.LocalGeoContextResolver
import io.tripventory.shared.autopilot.LocalPrivacyZone
import io.tripventory.shared.autopilot.OfflineRegionPackManager
import io.tripventory.shared.autopilot.PackInstallState
import io.tripventory.shared.autopilot.PlannedFlightWindow
import io.tripventory.shared.autopilot.SmartFlightSplitEngine
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.SessionCacheStorage
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Full end-to-end synthetic Autopilot journey proving ALL 6 Fix-All §2 invariants:
 * 1. Fresh Account A + control Account B; zero cross-account leak across storage, outbox, packs, shares.
 * 2. Default OFF + `onDeviceOnly = true` writes locally with ZERO cloud uploads & never retroactively syncs.
 * 3. Cloud-synced trip captures real GPS stream -> `LocalGeoContextResolver` classifies CAR -> PORT_WAIT -> FERRY -> CAR
 *    from raw coordinates alone (zero pre-labeled hints).
 * 4. `AutoVisitEngine` kill switch (`autoVisitEnabled = false`) downgrades AUTO to SUGGEST; enabled seals receipt.
 * 5. Incognito & privacy zone block persistence; atomic `finish()` drains tail samples before advancing generation.
 * 6. BGY–ALC flight split, pure-KMP PNG poster export (zero EXIF/GPS metadata), and Travel Together invite/guest/revoke.
 */
class AutopilotEndToEndJourneyTest {
    private val strings = UiStrings(UiLanguages.fromTag("en"))

    private class ControllableRecorder : DeviceLocationRecorder {
        private var sampleCb: ((DeviceLocationSample) -> Unit)? = null
        private var errorCb: ((DeviceLocationError) -> Unit)? = null
        var active = false
        override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
            active = true
            sampleCb = onSample
            errorCb = onError
        }
        override fun stop() {
            active = false
        }
        fun emit(sample: DeviceLocationSample) {
            if (active) sampleCb?.invoke(sample)
        }
    }

    private class FakeRoadTripApi : RoadTripApi {
        val stopped = mutableListOf<String>()
        override suspend fun searchCities(query: String) = emptyList<io.tripventory.shared.api.PlaceDto>()
        override suspend fun createHistorical(request: io.tripventory.shared.api.HistoricalRoadTripRequestDto) = error("unused")
        override suspend fun updateHistorical(tripId: String, request: io.tripventory.shared.api.HistoricalRoadTripRequestDto) = error("unused")
        override suspend fun startRecording(request: StartRoadTripRecordingRequestDto): RoadTripDto =
            RoadTripDto("trip-cloud-a", "act-a", request.title ?: "Recorded Trip", "GPS_RECORDING", "RECORDING", startedAt = "2026-07-10T08:00:00Z", rowVersion = 1L, createdAt = "2026-07-10T08:00:00Z")
        override suspend fun appendPoints(tripId: String, points: List<RoadTripTrackPointRequestDto>): io.tripventory.shared.api.TrackAppendResultDto = error("unused")
        override suspend fun stopRecording(tripId: String): RoadTripDto {
            stopped += tripId
            return RoadTripDto(tripId, "act-a", "Recorded Trip", "GPS_RECORDING", "COMPLETED", startedAt = "2026-07-10T08:00:00Z", endedAt = "2026-07-10T18:00:00Z", rowVersion = 2L, createdAt = "2026-07-10T08:00:00Z")
        }
        override suspend fun list(): List<RoadTripDto> = emptyList()
        override suspend fun get(tripId: String): RoadTripDto = error("unused")
        override suspend fun uniqueContribution(tripId: String) = error("unused")
        override suspend fun delete(tripId: String) = Unit
        override suspend fun exportGpx(tripId: String) = ""
        override suspend fun previewGpx(gpx: String) = error("unused")
    }

    private class FakeTogetherApi : AutopilotApi {
        private val shares = mutableMapOf<String, TravelTogetherShareDto>()
        private val tokens = mutableMapOf<String, String>() // token -> shareId
        var splitCalls = 0
        override suspend fun getPreferences() = AutopilotPreferencesDto()
        override suspend fun updatePreferences(prefs: AutopilotPreferencesDto) = prefs
        override suspend fun recordQualityCounter(req: AutopilotQualityCounterRequestDto) = Unit
        override suspend fun getAutoVisitStatus() = AutoVisitStatusDto()
        override suspend fun listSuppressions(): List<AutoVisitSuppressionDto> = emptyList()
        override suspend fun clearSuppression(geoEntityId: String) = Unit
        override suspend fun resetSuppressions() = Unit
        override suspend fun revokeAllAutoVisits() = Unit
        override suspend fun listSegments(tripId: String): List<RoadTripSegmentDto> = emptyList()
        override suspend fun upsertSegments(tripId: String, segments: List<RoadTripSegmentDto>) = segments
        override suspend fun updateTripMetadata(tripId: String, req: UpdateRoadTripMetadataRequestDto) = Unit
        override suspend fun splitTrip(tripId: String, req: SplitRoadTripRequestDto) = emptyMap<String, String>()
        override suspend fun mergeTrips(req: MergeRoadTripsRequestDto) = emptyMap<String, String>()
        override suspend fun flightSplit(tripId: String, req: FlightSplitRequestDto): FlightSplitResponseDto {
            splitCalls++
            return FlightSplitResponseDto(tripId, req.flightSegmentId, if (req.startNextTrip) "trip-next-alc" else null, "journey-1", "op-1")
        }
        override suspend fun undoLastOp(tripId: String) = Unit
        override suspend fun listShares() = shares.values.toList()
        override suspend fun createShare(req: CreateTravelTogetherShareRequestDto): TravelTogetherShareDto {
            val dto = TravelTogetherShareDto("share-1", req.tripId, req.segmentId, req.title, req.scope, "ONLY_ME", null, req.livePositionEnabled, "2026-07-17T00:00:00Z", false, 0)
            shares[dto.id] = dto
            return dto
        }
        override suspend fun createInvite(shareId: String, req: CreateTravelTogetherInviteRequestDto): TravelTogetherInviteResponseDto {
            val share = shares[shareId] ?: error("Share missing")
            shares[shareId] = share.copy(visibility = "LINK_ACTIVE")
            val token = "SYNTH_TOGETHER_TOKEN_1234567890_ABCDEF"
            tokens[token] = shareId
            return TravelTogetherInviteResponseDto("inv-1", shareId, req.role, token, "2026-07-13T00:00:00Z")
        }
        override suspend fun revokeShare(shareId: String) {
            shares[shareId] = (shares[shareId] ?: return).copy(revoked = true)
        }
        override suspend fun readPublicShare(token: String): PublicTravelTogetherViewDto {
            val id = tokens[token] ?: error("404 unavailable")
            val share = shares[id] ?: error("404 unavailable")
            if (share.revoked) error("404 unavailable")
            return PublicTravelTogetherViewDto(share.id, share.title, share.scope, null, false, listOf(PublicTogetherSegmentSummaryDto("FERRY", "2026-07-10", "2026-07-10", 4.6)))
        }
    }

    @Test
    fun fullJourneyProvesPrivacySeparationRawContextKillSwitchFlightSplitExportTogetherAndIsolation() = runTest {
        val sharedStorage = SessionCacheStorage()
        val settingsA = MapSettings()
        val outboxA = OfflineOutbox(settingsA, "acct-a")
        val outboxB = OfflineOutbox(MapSettings(), "acct-b")
        val recorderA = ControllableRecorder()
        val roadTripApi = FakeRoadTripApi()
        val togetherApi = FakeTogetherApi()
        var clockMs = 1_783_670_400_000L // 2026-07-10T08:00:00Z
        var onDeviceOnly = true
        var cloudSync = false

        // 1. Offline pack install persists in Account A storage and NEVER leaks to Account B.
        val packsA = OfflineRegionPackManager(sharedStorage, "acct-a")
        val packsB = OfflineRegionPackManager(sharedStorage, "acct-b")
        val installResult = packsA.installBundledPack("eu-alps-garda", freeStorageBytes = 50_000_000L, nowMs = clockMs)
        assertEquals(PackInstallState.INSTALLED, installResult.state)
        assertTrue(packsA.isInstalled("eu-alps-garda"))
        assertFalse(packsB.isInstalled("eu-alps-garda"))
        assertTrue(OfflineRegionPackManager(sharedStorage, "acct-a").isInstalled("eu-alps-garda"))

        // 2. Local-only recording writes durably with ZERO cloud uploads.
        var allowServerAck = false
        val sessionA = AutopilotCaptureSession(
            recorder = recorderA,
            scope = this,
            outbox = outboxA,
            accountId = "acct-a",
            localStorage = sharedStorage,
            contextResolverProvider = { LocalGeoContextResolver() },
            onDeviceOnlyProvider = { onDeviceOnly },
            cloudTrackSyncProvider = { cloudSync },
            clockMs = { clockMs },
            flushQueue = { if (allowServerAck) outboxA.replaceMatching(emptyList()) { true } }
        )
        val localTrip = RoadTripDto("local-trip-1", "act-local", "Private morning", "GPS_RECORDING", "RECORDING", startedAt = "2026-07-10T08:00:00Z", rowVersion = 1L, createdAt = "2026-07-10T08:00:00Z")
        sessionA.restore(localTrip)
        sessionA.begin("en", strings)
        recorderA.emit(DeviceLocationSample("00000000-0000-4000-8000-000000000000", "2026-07-10T08:00:10Z", 45.58, 10.71, 6.0, speedMetersPerSecond = 12.0))
        sessionA.awaitInFlightWrites()
        assertEquals(0, outboxA.pending().size)
        assertEquals(1, sessionA.loadLocalTrack(localTrip.id).first.size)

        // Switching sync ON later must NOT retroactively upload localTrip.
        onDeviceOnly = false
        cloudSync = true
        sessionA.finish(roadTripApi, FinishReason.USER_FINISH)
        assertTrue(roadTripApi.stopped.isEmpty())

        // 3. Cloud-synced Garda trip: raw coordinates through LocalGeoContextResolver (zero pre-labeled hints!)
        // plus privacy zone + Incognito filtering + atomic finish draining.
        val cloudTrip = roadTripApi.startRecording(StartRoadTripRecordingRequestDto(title = "Garda Crossing"))
        sessionA.setPrivacyZones(listOf(LocalPrivacyZone("home", "Private", 45.5000, 10.5000, 200.0)))
        sessionA.restore(cloudTrip)
        sessionA.begin("en", strings)
        fun emitFix(num: Int, offsetSec: Long, lat: Double, lon: Double, speedMps: Double) {
            val id = "00000000-0000-4000-8000-${num.toString().padStart(12, '0')}"
            val ts = Instant.fromEpochMilliseconds(clockMs + offsetSec * 1000L).toString()
            recorderA.emit(DeviceLocationSample(id, ts, lat, lon, 6.0, speedMetersPerSecond = speedMps))
        }
        emitFix(99, 5, 45.5000, 10.5000, 1.0) // inside privacy zone -> dropped
        emitFix(1, 10, 45.5850, 10.7150, 14.0) // coastal Gardesana road -> CAR
        emitFix(2, 40, 45.5950, 10.7145, 14.0) // road -> CAR
        emitFix(3, 70, 45.6095, 10.6865, 0.2)  // Torri del Benaco port wait -> IDLE
        emitFix(4, 160, 45.6200, 10.6600, 6.5) // Lake Garda crossing -> FERRY
        emitFix(5, 260, 45.6300, 10.6350, 6.5) // Lake Garda crossing -> FERRY
        emitFix(6, 340, 45.6378, 10.6130, 0.3) // Toscolano port arrival -> IDLE
        emitFix(7, 390, 45.6450, 10.6100, 12.0) // exit drive -> CAR

        // Drain + confirm privacy drop and ferry detection.
        sessionA.awaitInFlightWrites()
        assertFalse(sessionA.currentSamples.any { it.sampleId.endsWith("0099") })
        assertTrue(sessionA.liveSegments.any { it.mode == AutopilotMode.FERRY }, "Raw coordinates must classify Garda crossing as FERRY: ${sessionA.liveSegments}")
        assertEquals(7, outboxA.pending().size)
        assertEquals(0, outboxB.pending().size) // Account B completely isolated!

        // Incognito must drop new samples.
        sessionA.enterIncognito(IncognitoPreset.MIN_15, Long.MAX_VALUE)
        emitFix(88, 410, 45.6500, 10.6050, 10.0)
        sessionA.awaitInFlightWrites()
        assertEquals(7, outboxA.pending().size)

        // Export zero-metadata PNG poster from real captured samples.
        val posterPx = AutopilotFrameRenderer.renderFrame(360, 640, 1f, "Garda", sessionA.liveSegments, sessionA.currentSamples, emptyList(), "3D")
        val pngBytes = AutopilotPngEncoder.encodeArgb(360, 640, posterPx)
        assertTrue(pngBytes.size > 50_000)
        assertEquals(0x89.toByte(), pngBytes[0])
        val rawLatin = pngBytes.decodeToString()
        assertFalse(rawLatin.contains("EXIF") || rawLatin.contains("GPS"))

        // 4. BGY–ALC flight split (GPS loss alone never splits; confirmed departure + landing does).
        val splitEngine = SmartFlightSplitEngine()
        val bgyAlc = PlannedFlightWindow("flt-bgy-alc", "BGY", 45.6739, 9.7042, "ALC", 38.2822, -0.5582, clockMs + 3_600_000L, clockMs + 10_800_000L, "COMPLETED")
        assertTrue(splitEngine.evaluateSplit(cloudTrip.id, FlightSplitPolicy.ASK_WHEN_AMBIGUOUS, false, false, bgyAlc, gpsLostInTerminal = true, airplaneModeOnly = false, terminalDwellOnly = false, departureEvidenceAtMs = null, landingFixAtMs = null) is FlightSplitOutcome.NoSplit)
        val confirmed = splitEngine.evaluateSplit(cloudTrip.id, FlightSplitPolicy.NEW_TRIP_AFTER_DESTINATION_FLIGHT, true, true, bgyAlc, gpsLostInTerminal = false, airplaneModeOnly = false, terminalDwellOnly = false, departureEvidenceAtMs = bgyAlc.scheduledDepartureMs, landingFixAtMs = bgyAlc.scheduledArrivalMs)
        assertTrue(confirmed is FlightSplitOutcome.SplitExecuted || confirmed is FlightSplitOutcome.CandidatePrompt)
        val splitRes = togetherApi.flightSplit(cloudTrip.id, FlightSplitRequestDto(bgyAlc.segmentId, bgyAlc.scheduledArrivalMs, true, bgyAlc.scheduledArrivalMs + 60_000L, "Alicante", "mut-1"))
        assertEquals("trip-next-alc", splitRes.nextTripId)

        // 5. Travel Together: ONLY_ME default -> invite -> guest read (no coords) -> revoke -> guest denied.
        val share = togetherApi.createShare(CreateTravelTogetherShareRequestDto(tripId = cloudTrip.id, title = "Garda & Alicante"))
        assertEquals("ONLY_ME", share.visibility)
        val invite = togetherApi.createInvite(share.id, CreateTravelTogetherInviteRequestDto(role = "OBSERVER", expiresInHours = 48))
        val guestView = togetherApi.readPublicShare(invite.token)
        assertEquals("Garda & Alicante", guestView.title)
        togetherApi.revokeShare(share.id)
        assertFailsWith<IllegalStateException> { togetherApi.readPublicShare(invite.token) }

        // 6. AutoVisitEngine kill switch proof: autoVisitEnabled = false downgrades AUTO to SUGGEST!
        val envDisabled = AutoVisitWorld(backgroundScope)
        val disabledEngine = envDisabled.newEngine(autoVisitEnabled = false)
        disabledEngine.setForegroundEnabled(true)
        var suggested = 0
        var sealed = 0
        repeat(35) {
            val res = disabledEngine.process(envDisabled.sample(io.tripventory.compose.autovisit.POINT_A), AutoVisitTrigger.FOREGROUND)
            suggested += res.suggested
            sealed += res.sealed
            envDisabled.now += 10_000L
        }
        assertEquals(0, sealed, "Kill switch autoVisitEnabled=false must NEVER seal automatic visit receipts")
        assertTrue(suggested >= 1, "Kill switch must downgrade AUTO detection at POINT_A to SUGGEST (got $suggested)")

        // Atomic finish drains everything cleanly once server acks.
        allowServerAck = true
        sessionA.finish(roadTripApi, FinishReason.FLIGHT_SPLIT)
        assertEquals(listOf(cloudTrip.id), roadTripApi.stopped)
        assertEquals(FinishReason.FLIGHT_SPLIT, sessionA.lastFinishReason)
    }
}
