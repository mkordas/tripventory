package io.tripventory.compose.autovisit

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.KtorOfflineMutationTransport
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.explore.InkInMomentController
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.PendingMutation
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoVisitEngineTest {
    private val day = TravelModePolicy.DAY_MS

    private fun TestScope.world(account: String = "account-a", settings: MapSettings = MapSettings(), travel: FakeTravelMode = FakeTravelMode()) =
        AutoVisitWorld(backgroundScope, account, settings, travel)

    private fun transport(world: AutoVisitWorld, serverDate: String? = null, respondTo: (String) -> Pair<HttpStatusCode, String>) = KtorOfflineMutationTransport(
        http = HttpClient(MockEngine { request ->
            val (status, body) = respondTo((request.body as TextContent).text)
            respond(body, status, Headers.build {
                append(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                serverDate?.let { append(HttpHeaders.Date, it) }
            })
        }) { expectSuccess = true; install(ContentNegotiation) { json() } },
        baseUrl = "https://api.test",
        onMutationApplied = { mutation, body -> world.engine.onMutationApplied(mutation, body) },
        onAutomaticDiscarded = { world.engine.onMutationDiscarded(it) },
        maySendAutomatic = { world.engine.maySendAutomatic(it) },
    )

    private val applied = """{"id":"visit-1","activityId":"activity-1","geoEntityId":"$PLACE_A","precision":"EXACT_DAY","startsOn":"2026-09-21"}"""

    // --- Consent --------------------------------------------------------------------------------------------------

    @Test
    fun deniedHistoryRetiresAnOpenDetectionWindowEvenIfReauthorizedBeforeNextFix() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 180))
        val before = world.outbox.pending()
        world.context.historyDenied = true
        world.context.historyGeneration++
        assertNull(world.engine.planTravelMode(POINT_A.first, POINT_A.second))
        // The same authenticated account is granted again before another location arrives.
        // Its previous dwell evidence must not be combined with the new authorization.
        world.context.historyDenied = false
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 180))
        assertTrue(world.receipts().isEmpty())
        assertEquals(before, world.outbox.pending())
        assertEquals(1, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 330))
    }

    @Test
    fun historyDenialWhileReadingForSealDoesNotQueueAVisitOrKillWorker() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 180))
        world.context.beforeExploreState = {
            world.context.historyDenied = true
            world.context.historyGeneration++
        }
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 180))
        assertTrue(world.receipts().isEmpty())
        world.context.beforeExploreState = {}
        world.context.historyDenied = false
        assertEquals(1, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 330))
    }

    @Test
    fun nothingIsDetectedOrMonitoredByDefault() = runTest {
        val world = world()
        for (trigger in AutoVisitTrigger.entries) assertEquals(0, world.stay(trigger))
        world.engine.resume()
        assertTrue(world.outbox.pending().isEmpty())
        assertEquals(listOf<AutoVisitConsent?>(null), world.travel.applied)
        assertEquals(TravelModeStatus.OFF, world.engine.snapshot.value.travelMode)
        assertNull(world.engine.planTravelMode(POINT_A.first, POINT_A.second))
        assertNull(world.engine.tryStartBurst())
    }

    @Test
    fun foregroundAndBackgroundConsentNeverImplyEachOther() = runTest {
        val foreground = world()
        foreground.engine.setForegroundEnabled(true)
        assertEquals(0, foreground.stay(AutoVisitTrigger.GEOFENCE))
        assertNull(foreground.engine.tryStartBurst())
        assertEquals(0, foreground.travel.permissionRequests)
        assertEquals(1, foreground.stay(AutoVisitTrigger.FOREGROUND))

        val background = world("account-b")
        background.engine.startTravelMode(TravelModeDuration.WEEK)
        assertEquals(1, background.travel.permissionRequests)
        assertEquals(0, background.stay(AutoVisitTrigger.FOREGROUND))
        assertEquals(0, background.stay(AutoVisitTrigger.TRIP_RECORDING))
        assertEquals(1, background.stay(AutoVisitTrigger.GEOFENCE))
        assertFalse(background.consents().last().standingForeground)
    }

    @Test
    fun evidenceFromTwoConsentsIsNeverCombined() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 180))
        assertEquals(0, world.stay(AutoVisitTrigger.GEOFENCE, seconds = 180))
        assertTrue(world.receipts().isEmpty())
    }

    @Test
    fun durationsEndAtLocalMidnightAfterDaysOrOnlyWhenTurnedOff() {
        val zone = TimeZone.of("Europe/Warsaw")
        val start = 1_790_000_000_000L // 2026-09-21T16:13:20+02:00
        assertEquals(1_790_028_000_000L, TravelModePolicy.endsAt(start, TravelModeDuration.TODAY, zone))
        assertEquals(start + 7 * day, TravelModePolicy.endsAt(start, TravelModeDuration.WEEK, zone))
        assertEquals(start + 30 * day, TravelModePolicy.endsAt(start, TravelModeDuration.MONTH, zone))
        assertTrue(TravelModePolicy.endsAt(start, TravelModeDuration.UNTIL_OFF, zone) > start + 3_000 * day)
        assertEquals(start + 7 * day, TravelModePolicy.nextReminderAt(start, start))
        assertEquals(start + 14 * day, TravelModePolicy.nextReminderAt(start, start + 7 * day))
    }

    // --- Receipts -------------------------------------------------------------------------------------------------

    @Test
    fun onlyAnExplicitTapOnACurrentSuggestionCanBuildAHereNowRequest() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        val store = AutoVisitStore(world.settings, world.account)
        val suggestion = AutoVisitSuggestion("test-suggestion", PLACE_A, world.now)
        store.save(store.load().copy(suggestions = listOf(suggestion)))
        val engine = world.newEngine()
        assertTrue(world.receipts().isEmpty())
        assertNull(engine.hereNowForSuggestion("missing"))
        world.now = suggestion.detectedAtMs - 1
        assertNull(engine.hereNowForSuggestion(suggestion.id))
        world.now = suggestion.detectedAtMs + 30 * 60_000
        val request = assertNotNull(engine.hereNowForSuggestion(suggestion.id))
        assertEquals(PLACE_A, request.placeId)
        assertEquals(kotlin.time.Instant.fromEpochMilliseconds(world.now).toString(), request.observedAt)
        assertEquals("Europe/Warsaw", request.deviceZone)
        world.now++
        assertNull(engine.hereNowForSuggestion(suggestion.id))
        world.now--
        engine.dismissSuggestion(suggestion.id)
        assertNull(engine.hereNowForSuggestion(suggestion.id))
        assertTrue(world.receipts().isEmpty())
    }

    @Test
    fun receiptMatchesTheServerContractAndCarriesNoCoordinate() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.stay(AutoVisitTrigger.FOREGROUND, accuracyM = 12.0)

        val pending = world.outbox.pending()
        assertEquals(listOf("AUTO_VISIT_CONSENT_UPSERT", "VISIT_CREATE"), pending.map { it.mutationType })
        val visit = world.receipts().single()
        val receipt = visit.autoVisitReceipt
        assertEquals("GPS_AUTOMATIC", visit.source)
        assertEquals("EXACT_DAY", visit.precision)
        assertEquals("2026-09-21", visit.startsOn)
        assertEquals(visit.startsOn, visit.endsOn)
        assertEquals(visit.startsOn, receipt.localDate)
        assertEquals("Europe/Warsaw", receipt.zoneId)
        assertEquals("bundle-1", receipt.profileVersion)
        assertEquals(12.0, receipt.worstAccuracyM)
        assertTrue(receipt.independentFixCount >= 3)
        assertEquals(pending.last().clientMutationId, receipt.detectionId)
        assertEquals(world.consents().single().let { it.epochId to it.epochRevision }, receipt.consentEpochId to receipt.consentEpochRevision)

        val stored = world.settings.map.entries.joinToString { "${it.key}=${it.value}" }
        for (secret in listOf("48.12", "-30.65", "30.65", "latitude", "longitude")) assertFalse(secret in stored, secret)
        assertFalse("48.12" in world.sample().toString())
    }

    @Test
    fun simulatedApproximateAndOldPositionsAreNeverEvidence() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, isMock = true))
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, accuracyM = 2_000.0))
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, accuracyM = Double.POSITIVE_INFINITY))
        repeat(40) {
            assertEquals(0, world.engine.process(world.sample(ageMs = 60_000), AutoVisitTrigger.FOREGROUND).sealed)
            world.now += 10_000
        }
        assertTrue(world.receipts().isEmpty())
    }

    @Test
    fun aPlaceAlreadyVisitedOrQueuedIsNotAwardedAgain() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        assertEquals(1, world.stay(AutoVisitTrigger.FOREGROUND))
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND))
        assertEquals(0, world.stay(AutoVisitTrigger.GEOFENCE))
        world.engine = world.newEngine()
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND))
        assertEquals(1, world.receipts().size)
    }

    @Test
    fun withoutAReviewedEditionNothingIsDetected() = runTest {
        val world = world()
        world.context.edition = null
        world.engine.setForegroundEnabled(true)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND))
        assertNull(world.engine.planTravelMode(POINT_A.first, POINT_A.second))
    }

    // --- Expiry, stop, revoke -------------------------------------------------------------------------------------

    @Test
    fun receiptQueuedOfflineSynchronizesAfterTravelModeExpires() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.TODAY)
        assertEquals(1, world.stay(AutoVisitTrigger.GEOFENCE))
        world.now += 2 * day
        world.engine = world.newEngine()
        world.engine.resume()
        assertNull(world.travel.applied.last())
        assertEquals(TravelModeStatus.OFF, world.engine.snapshot.value.travelMode)
        assertEquals(0, world.stay(AutoVisitTrigger.GEOFENCE, point = POINT_B))

        val sent = mutableListOf<String>()
        val summary = OfflineSyncEngine(world.outbox, transport(world) { sent += it; HttpStatusCode.OK to applied }).syncOnce()
        assertEquals(2, summary.applied)
        assertEquals(0, summary.remaining)
        assertTrue("AUTO_VISIT_CONSENT_UPSERT" in sent[0] && "GPS_AUTOMATIC" in sent[1])
    }

    @Test
    fun normalStopKeepsReceiptsAndOnlyNarrowsTheInterval() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.UNTIL_OFF)
        world.stay(AutoVisitTrigger.GEOFENCE)
        world.engine.stopTravelMode()
        assertEquals(1, world.receipts().size)
        val (started, stopped) = world.consents()
        assertEquals(started.epochId to started.epochRevision, stopped.epochId to stopped.epochRevision)
        assertEquals(started.backgroundStartedAt, stopped.backgroundStartedAt)
        assertTrue(kotlin.time.Instant.parse(stopped.backgroundEndsAt!!) >= kotlin.time.Instant.parse(world.receipts().single().autoVisitReceipt.lastFixAt))
        assertNull(stopped.revokedAt)
        assertNull(world.travel.applied.last())
        assertEquals(0, world.stay(AutoVisitTrigger.GEOFENCE, point = POINT_B))
    }

    @Test
    fun revokeCancelsUnsentReceiptsAndNeverReusesTheEpoch() = runTest {
        val world = world()
        world.outbox.enqueue("VISIT_CREATE", """{"visit":{"geoEntityId":"$PLACE_B","precision":"UNDATED"}}""", world.now)
        world.engine.setForegroundEnabled(true)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.stay(AutoVisitTrigger.GEOFENCE)
        assertEquals(1, world.receipts().size)
        val epoch = world.engine.snapshot.value.consent!!

        world.engine.revoke()
        assertTrue(world.receipts().isEmpty())
        assertEquals(1, world.outbox.pending().count { it.mutationType == "VISIT_CREATE" }, "a visit typed by hand stays")
        assertEquals(epoch.epochId, world.consents().last().epochId)
        assertNotNull(world.consents().last().revokedAt)
        assertNull(world.travel.applied.last())
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND))

        world.engine.setForegroundEnabled(true)
        val renewed = world.engine.snapshot.value.consent!!
        assertNotEquals(epoch.epochId, renewed.epochId)
        assertTrue(renewed.revision > epoch.revision)
    }

    @Test
    fun fullManualQueueCannotPreventTravelModeStop() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        val count = 10_000 - world.outbox.pending().size
        world.outbox.enqueueBatch(List(count) {
            PendingMutation(world.outbox.newClientMutationId(), "VISIT_CREATE", """{"visit":{"geoEntityId":"$PLACE_B","precision":"UNDATED"}}""", createdAtEpochMillis = world.now)
        })
        world.engine.stopTravelMode()
        assertEquals(10_001, world.outbox.pending().size)
        assertEquals(count, world.outbox.pending().count { it.mutationType == "VISIT_CREATE" })
        assertNull(world.travel.applied.last())
        assertNull(world.engine.tryStartBurst())
    }

    @Test
    fun failedQueueWritePersistsWithdrawalAndBlocksStaleTransportUntilRetried() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.stay(AutoVisitTrigger.GEOFENCE)
        val receipt = world.outbox.pending().last()
        world.settings.failedStringWriteKey = "tripventory.offline.outbox.v1.${world.account}"
        assertFailsWith<IllegalStateException> { world.engine.revoke() }
        assertNull(world.engine.snapshot.value.consent)
        assertNull(world.travel.applied.last())
        assertFalse(world.engine.maySendAutomatic(receipt))
        assertEquals(0, world.stay(AutoVisitTrigger.GEOFENCE, point = POINT_B))
        world.engine = world.newEngine()
        assertFalse(world.engine.maySendAutomatic(receipt))
        assertNull(world.engine.snapshot.value.consent)
        world.settings.failedStringWriteKey = null
        world.engine.resume()
        assertTrue(world.receipts().isEmpty())
        assertFalse(world.engine.maySendAutomatic(receipt))
        assertNotNull(world.consents().single().revokedAt)
    }

    @Test
    fun storageFailureCannotLeaveTheLivePlatformArmed() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        val consent = world.outbox.pending().single()
        world.settings.failedStringWriteKey = "tripventory.autovisit.v1.${world.account}"
        assertFailsWith<IllegalStateException> { world.engine.revoke() }
        assertNull(world.engine.snapshot.value.consent)
        assertNull(world.travel.applied.last())
        assertFalse(world.engine.maySendAutomatic(consent))
        // Simulate process death before the primary store recovers. The independent
        // journal must win over the old persisted active permission.
        world.engine = world.newEngine()
        assertNull(world.engine.snapshot.value.consent)
        assertFalse(world.engine.maySendAutomatic(consent))
        assertFailsWith<IllegalStateException> { world.engine.resume() }
        assertNull(world.travel.applied.last())
        world.settings.failedStringWriteKey = null
        world.engine.resume()
        assertNotNull(world.consents().single().revokedAt)
        assertFalse(world.settings.hasKey("tripventory.autovisit.v1.${world.account}.safety"))
    }

    @Test
    fun primaryStoreStillPersistsRevocationWhenIndependentJournalWriteFails() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.settings.failedStringWriteKey = "tripventory.autovisit.v1.${world.account}.safety"
        world.engine.revoke()
        world.engine = world.newEngine()
        assertNull(world.engine.snapshot.value.consent)
        assertNotNull(world.consents().single().revokedAt)
    }

    @Test
    fun staleForegroundCaptureCannotContributeAfterConsentIsReenabled() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        val oldConsent = world.engine.snapshot.value.consent
        world.engine.setForegroundEnabled(false)
        world.now += 30_000
        world.engine.setForegroundEnabled(true)
        // The old registration is invalid even if a platform callback arrives now.
        world.engine.offer(world.sample(), AutoVisitTrigger.FOREGROUND) {
            world.engine.snapshot.value.consent == oldConsent
        }
        testScheduler.runCurrent()
        world.now += 10_000
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 300))
        assertTrue(world.receipts().isEmpty())
    }

    @Test
    fun sensorTimestampBeforeReenabledConsentCannotExtendTripEvidence() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        val oldSample = world.sample()
        world.engine.setForegroundEnabled(false)
        world.now += 30_000
        world.engine.setForegroundEnabled(true)
        // A trip recorder may remain running across the consent toggle.
        assertEquals(0, world.engine.process(oldSample, AutoVisitTrigger.TRIP_RECORDING).sealed)
        assertEquals(0, world.stay(AutoVisitTrigger.TRIP_RECORDING, seconds = 300))
        assertTrue(world.receipts().isEmpty())
    }

    @Test
    fun damagedSafetyJournalRevokesRecoverableEpochWithoutRestoringCapture() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        val old = world.outbox.pending().single()
        val epoch = world.consents().single().epochId
        world.settings.putString("tripventory.autovisit.v1.${world.account}.safety", "{damaged")
        world.engine = world.newEngine()
        assertNull(world.engine.snapshot.value.consent)
        assertFalse(world.engine.maySendAutomatic(old))
        world.engine.resume()
        assertNull(world.engine.snapshot.value.consent)
        assertEquals(epoch, world.consents().single().epochId)
        assertNotNull(world.consents().single().revokedAt)
        assertNull(world.travel.applied.last())
    }

    @Test
    fun erasureStorageFailureDisarmsImmediatelyAndSurvivesRestart() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        val oldConsent = world.outbox.pending().single()
        world.settings.failedStringWriteKey = "tripventory.autovisit.v1.${world.account}"
        assertFailsWith<IllegalStateException> { world.engine.erase() }
        assertNull(world.engine.snapshot.value.consent)
        assertNull(world.travel.applied.last())
        assertFalse(world.engine.maySendAutomatic(oldConsent))
        world.engine = world.newEngine()
        assertNull(world.engine.snapshot.value.consent)
        assertFalse(world.engine.maySendAutomatic(oldConsent))
    }

    @Test
    fun revokeAlsoCancelsReceiptsAfterAnotherDeviceTookOver() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.stay(AutoVisitTrigger.GEOFENCE)
        world.engine.onMutationDiscarded(world.outbox.pending().first())
        assertTrue(world.engine.snapshot.value.needsRenewal)
        world.engine.revoke()
        assertTrue(world.receipts().isEmpty())
        assertFalse(world.engine.snapshot.value.needsRenewal)
    }

    @Test
    fun revokingInTheMiddleOfAStayLeavesNoEvidenceBehind() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.stay(AutoVisitTrigger.FOREGROUND, seconds = 280)
        world.engine.revoke()
        world.engine.setForegroundEnabled(true)
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 60))
    }

    @Test
    fun receiptsTooOldForTheServerAreDroppedOnResume() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.stay(AutoVisitTrigger.FOREGROUND)
        world.now += 13 * day
        world.engine.resume()
        assertEquals(1, world.receipts().size)
        world.now += 2 * day
        world.engine.resume()
        assertTrue(world.receipts().isEmpty())
        assertEquals(1, world.consents().size)
    }

    @Test
    fun switchingOffNeverDependsOnTheOfflineQueue() = runTest {
        val world = world()
        val key = "tripventory.offline.outbox.v1.account-a"
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        world.stay(AutoVisitTrigger.GEOFENCE)
        val epoch = world.engine.snapshot.value.consent!!.epochId
        val readable = world.settings.getString(key, "")

        world.settings.putString(key, "{broken")
        assertFailsWith<IllegalStateException> { world.engine.stopTravelMode() }
        assertNull(world.travel.applied.last())
        assertNull(world.engine.tryStartBurst())
        assertFailsWith<IllegalStateException> { world.engine.revoke() }
        assertNull(world.engine.snapshot.value.consent)
        world.engine.resumeOrRetryLater()
        assertNull(world.travel.applied.last(), "opening the app neither fails nor restores monitoring")
        assertEquals("{broken", world.settings.getString(key, ""), "unreadable edits stay for recovery")
        assertFailsWith<IllegalStateException> { world.engine.setForegroundEnabled(true) }
        assertNull(world.engine.snapshot.value.consent, "no new consent before the old one is withdrawn")

        world.settings.putString(key, readable)
        world.engine = world.newEngine()
        world.engine.resume()
        assertTrue(world.receipts().isEmpty())
        assertEquals(epoch, world.consents().last().epochId)
        assertNotNull(world.consents().last().revokedAt)
        world.engine.resume()
        assertEquals(1, world.consents().count { it.revokedAt != null })
    }

    // --- Accounts and restarts ------------------------------------------------------------------------------------

    @Test
    fun accountSwitchStopsMonitoringAndSharesNothing() = runTest {
        val settings = MapSettings()
        val travel = FakeTravelMode()
        val scopeA = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + kotlinx.coroutines.Job())
        val a = AutoVisitWorld(scopeA, "account-a", settings, travel)
        a.engine.startTravelMode(TravelModeDuration.WEEK)
        a.stay(AutoVisitTrigger.GEOFENCE, seconds = 280)
        a.engine.release()
        assertNull(travel.applied.last())
        assertEquals(0, a.stay(AutoVisitTrigger.GEOFENCE), "a released engine accepts no evidence")
        assertNull(a.engine.tryStartBurst())

        val b = world("account-b", settings, travel)
        b.engine.resume()
        assertNull(b.engine.snapshot.value.consent)
        assertNull(travel.applied.last())
        assertEquals(0, b.stay(AutoVisitTrigger.GEOFENCE))
        assertTrue(b.outbox.pending().isEmpty())
        assertEquals(1, a.consents().size)
    }

    @Test
    fun restartRearmsOnlyWithAValidConsent() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        val consent = world.engine.snapshot.value.consent
        world.travel.applied.clear()
        world.engine = world.newEngine()
        world.engine.resume()
        assertEquals(listOf(consent), world.travel.applied.toList())
        world.now += 8 * day
        world.engine = world.newEngine()
        world.engine.resume()
        assertNull(world.travel.applied.last())
        assertEquals(1, world.travel.permissionRequests, "a restart never asks for permissions")
    }

    @Test
    fun unreadableConsentMeansOff() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.settings.putString("tripventory.autovisit.v1.account-a", "{broken")
        assertNull(world.newEngine().snapshot.value.consent)
    }

    @Test
    fun erasureLeavesNothingBehind() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.stay(AutoVisitTrigger.FOREGROUND)
        world.engine.erase()
        assertTrue(world.outbox.pending().isEmpty())
        assertTrue(world.settings.keys.none { "autovisit" in it })
        assertNull(world.engine.snapshot.value.consent)
    }

    // --- Travel Mode planning -------------------------------------------------------------------------------------

    @Test
    fun sparsePlansRearmFarAwayAndSkipVisitedPlaces() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        val plan = assertNotNull(world.engine.planTravelMode(POINT_A.first, POINT_A.second))
        assertEquals(2, plan.regions.size)
        assertTrue(plan.rearm!!.radiusM >= 50_000.0, "an empty area must not wake the device every kilometre")

        world.stay(AutoVisitTrigger.GEOFENCE)
        val afterVisit = assertNotNull(world.engine.planTravelMode(POINT_A.first, POINT_A.second))
        assertEquals(listOf(POINT_B.first), afterVisit.regions.map { it.latitude })

        val remote = assertNotNull(world.engine.planTravelMode(-60.0, 100.0))
        assertTrue(remote.regions.isEmpty())
        assertNotNull(remote.rearm, "travelling back must still be noticed")
    }

    @Test
    fun aPlannedPositionTheDeviceMayHaveLeftGetsASecondWiderRegion() {
        val near = TravelModeRegion(POINT_A.first, POINT_A.second, 150.0)
        assertNull(TravelModePolicy.outerRearm(near, 1_000))
        assertNull(TravelModePolicy.outerRearm(null, 600_000))
        assertEquals(150.0 + 300 * 85.0, TravelModePolicy.outerRearm(near, 300_000)!!.radiusM)
        assertNull(TravelModePolicy.outerRearm(TravelModeRegion(0.0, 0.0, 100_000.0), 600_000), "already wide enough")
    }

    @Test
    fun burstsAreBoundedByTimeConsentAndAnHourlyBudgetThatSurvivesRestarts() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        assertEquals(world.now + TravelModePolicy.BURST_MAX_MS, world.engine.tryStartBurst())
        assertNull(world.engine.tryStartBurst(), "overlapping regions share one burst and one slot")
        world.engine.endBurst()
        repeat(2) {
            assertNotNull(world.engine.tryStartBurst())
            world.engine.endBurst()
        }
        world.engine = world.newEngine()
        assertNull(world.engine.tryStartBurst())
        world.now += TravelModePolicy.HOUR_MS
        assertNotNull(world.engine.tryStartBurst())
        world.engine.endBurst()

        val end = world.engine.snapshot.value.consent!!.backgroundEndsAtMs!!
        world.now = end - 60_000
        assertEquals(end, world.engine.tryStartBurst(), "a burst never outlives the consent")
        world.now = end
        assertNull(world.engine.tryStartBurst())
    }

    @Test
    fun aConsentChangeReleasesTheRunningBurst() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        assertNotNull(world.engine.tryStartBurst())
        world.engine.stopTravelMode()
        world.now += 1_000
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        assertNotNull(world.engine.tryStartBurst(), "switched on again, the next arrival is not blocked for eight minutes")
    }

    @Test
    fun aRetryThatNeverArrivesBlocksOtherRegionsOnlyBriefly() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        assertNotNull(world.engine.tryStartBurst())
        world.engine.holdBurstForRetry()
        assertNull(world.engine.tryStartBurst())
        world.now += TravelModePolicy.BURST_RETRY_MS
        assertNotNull(world.engine.tryStartBurst())
    }

    @Test
    fun platformRestrictionsAreShownWhileForegroundDetectionContinues() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        for (status in listOf(TravelModeStatus.BACKGROUND_START_DENIED, TravelModeStatus.BACKGROUND_LOCATION_REQUIRED, TravelModeStatus.PRECISE_LOCATION_REQUIRED)) {
            world.engine.reportTravelMode(status)
            assertEquals(status, world.engine.snapshot.value.travelMode)
        }
        assertEquals(1, world.stay(AutoVisitTrigger.FOREGROUND))
        world.engine.stopTravelMode()
        world.engine.reportTravelMode(TravelModeStatus.ACTIVE)
        assertEquals(TravelModeStatus.OFF, world.engine.snapshot.value.travelMode)
    }

    // --- Server answers -------------------------------------------------------------------------------------------

    @Test
    fun firstAcceptanceIsAnnouncedOnceDespiteReplays() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.stay(AutoVisitTrigger.FOREGROUND)
        val mutation = world.outbox.pending().last()
        OfflineSyncEngine(world.outbox, transport(world) { HttpStatusCode.OK to applied }).syncOnce()
        val arrival = world.engine.snapshot.value.arrivals.single()
        assertEquals("visit-1", arrival.visitId)

        world.engine.onMutationApplied(mutation, applied)
        assertEquals(1, world.engine.snapshot.value.arrivals.size)
        assertTrue(world.engine.consumeArrival(arrival.detectionId))
        assertFalse(world.engine.consumeArrival(arrival.detectionId))
        world.engine = world.newEngine()
        world.engine.onMutationApplied(mutation, applied)
        assertTrue(world.engine.snapshot.value.arrivals.isEmpty())
    }

    @Test
    fun manualVisitsAreNotAnnouncedAsAutomatic() = runTest {
        val world = world()
        world.engine.onMutationApplied(
            PendingMutation("33333333-3333-4333-8333-333333333333", "VISIT_CREATE", """{"visit":{"geoEntityId":"$PLACE_A","precision":"UNDATED"}}""", createdAtEpochMillis = world.now), applied,
        )
        assertTrue(world.engine.snapshot.value.arrivals.isEmpty())
    }

    @Test
    fun acceptedReceiptReachesTheInkInMomentOnce() = runTest {
        val world = world()
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val catalogue = world.context.edition!!.catalogue
        world.engine.setForegroundEnabled(true)
        world.stay(AutoVisitTrigger.FOREGROUND)
        val mutation = world.outbox.pending().last()
        OfflineSyncEngine(world.outbox, transport(world) { HttpStatusCode.OK to applied }).syncOnce()
        val controller = InkInMomentController()
        deliverArrivals(world.engine, controller, strings, catalogue)
        assertTrue(controller.visible)
        assertEquals(listOf("visit-1"), controller.events.map { it.visitId })

        val nextScreen = InkInMomentController()
        world.engine.onMutationApplied(mutation, applied)
        deliverArrivals(world.engine, nextScreen, strings, catalogue)
        assertFalse(nextScreen.visible)
    }

    @Test
    fun aRevocationIsSentWithoutWaitingForTheClockRetry() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        var syncs = 0
        backgroundScope.launch { forwardQueuedChanges(world.engine) { syncs++ } }
        testScheduler.runCurrent()
        world.stay(AutoVisitTrigger.FOREGROUND)
        testScheduler.runCurrent()
        assertEquals(1, syncs)
        world.engine.revoke()
        testScheduler.runCurrent()
        assertEquals(2, syncs)
        testScheduler.advanceTimeBy(120_000)
        assertEquals(2, syncs, "nothing is left to retry")
    }

    @Test
    fun refusedReceiptDisappearsWithoutAConflictOrAnAward() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.stay(AutoVisitTrigger.FOREGROUND)
        val summary = OfflineSyncEngine(world.outbox, transport(world) { body ->
            if ("GPS_AUTOMATIC" in body) HttpStatusCode.Conflict to "{}" else HttpStatusCode.OK to "{}"
        }).syncOnce()
        assertEquals(1, summary.applied)
        assertEquals(1, summary.discarded)
        assertEquals(0, summary.conflicts)
        assertEquals(0, summary.remaining)
        assertFalse(world.context.exploreState().project(PLACE_A).isBeen)
        assertTrue(world.engine.snapshot.value.arrivals.isEmpty())
        assertNotNull(world.engine.snapshot.value.consent)
    }

    @Test
    fun aFastDeviceClockDelaysAReceiptWithoutLosingItOrBlockingManualEdits() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        world.stay(AutoVisitTrigger.FOREGROUND)
        world.outbox.enqueue("VISIT_CREATE", """{"visit":{"geoEntityId":"$PLACE_B","precision":"UNDATED"}}""", world.now)
        suspend fun sync(serverDate: String) = OfflineSyncEngine(world.outbox, transport(world, serverDate) { body ->
            if ("GPS_AUTOMATIC" in body) HttpStatusCode.BadRequest to "{}" else HttpStatusCode.OK to "{}"
        }).syncOnce()

        val early = sync("Mon, 21 Sep 2026 14:00:00 GMT")
        assertEquals(listOf(2, 0, 1), listOf(early.applied, early.discarded, early.remaining))
        assertTrue(world.engine.hasQueuedReceipts())
        val refused = sync("Mon, 21 Sep 2026 15:00:00 GMT")
        assertEquals(listOf(0, 1, 0), listOf(refused.applied, refused.discarded, refused.remaining))
    }

    @Test
    fun refusedConsentStopsThisDeviceUntilItIsSwitchedOnAgain() = runTest {
        val world = world()
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        OfflineSyncEngine(world.outbox, transport(world) { HttpStatusCode.Conflict to "{}" }).syncOnce()
        assertNull(world.engine.snapshot.value.consent)
        assertTrue(world.engine.snapshot.value.needsRenewal)
        assertNull(world.travel.applied.last())
        assertEquals(0, world.stay(AutoVisitTrigger.GEOFENCE))
        world.engine.startTravelMode(TravelModeDuration.WEEK)
        assertFalse(world.engine.snapshot.value.needsRenewal)
    }

    @Test
    fun expiredSignInKeepsReceiptsForALaterSync() = runTest {
        for (status in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.TooManyRequests, HttpStatusCode.ServiceUnavailable)) {
            val world = world()
            world.engine.setForegroundEnabled(true)
            world.stay(AutoVisitTrigger.FOREGROUND)
            val summary = OfflineSyncEngine(world.outbox, transport(world) { status to "{}" }).syncOnce()
            assertEquals(2, summary.remaining, "$status")
            assertNotNull(world.engine.snapshot.value.consent)
        }
    }

    // --- Road trips -----------------------------------------------------------------------------------------------

    @Test
    fun tripRecorderPassesEverySampleOnAndAlsoOffersIt() {
        val recorder = object : DeviceLocationRecorder {
            var emit: (DeviceLocationSample) -> Unit = {}
            var stopped = false
            override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) { emit = onSample }
            override fun stop() { stopped = true }
        }
        val offered = mutableListOf<AutoVisitSample>()
        val permissions = mutableListOf<() -> Boolean>()
        val recorded = mutableListOf<DeviceLocationSample>()
        var ended = false
        val wrapped = AutoVisitTripRecorder(recorder, clockMs = { 1_790_000_010_000L }, onStopped = { ended = true }) { sample, allowed -> offered += sample; permissions += allowed }
        wrapped.start("en", { recorded += it }, {})
        fun sample(at: String, age: Long?, mock: Boolean = false) = DeviceLocationSample(
            clientSampleId = "s", recordedAt = at, latitude = 48.0, longitude = -30.0, accuracyMeters = 5.0, ageMillis = age, isMock = mock,
        )
        recorder.emit(sample("2026-09-21T14:13:20Z", age = null))
        recorder.emit(sample("2026-09-21T14:13:20Z", age = 2_000, mock = true))
        recorder.emit(sample("not a time", age = null))
        val oldCallback = recorder.emit
        wrapped.stop()
        assertTrue(permissions.none { it() }, "A queued callback must become invalid when the recording stops")
        oldCallback(sample("2026-09-21T14:13:20Z", age = 0))
        assertEquals(4, recorded.size)
        assertEquals(2, offered.size, "Late callback cannot offer an automatic visit after stop")
        assertContentEquals(listOf(1_790_000_000_000L, 1_790_000_008_000L), offered.map { it.sampleEpochMs })
        assertEquals(listOf(false, true), offered.map { it.isMock })
        assertTrue(recorder.stopped && ended)
    }

    // --- Shared queue ---------------------------------------------------------------------------------------------

    @Test
    fun appAndTravelModeServiceNeverOverwriteEachOthersQueue() = runTest {
        val world = world()
        val other = io.tripventory.shared.offline.OfflineOutbox(world.settings, world.account)
        listOf(world.outbox, other).flatMap { outbox ->
            List(20) { n -> async(kotlinx.coroutines.Dispatchers.Default) { outbox.enqueue("VISIT_CREATE", """{"visit":{"notes":"$n"}}""", n.toLong()) } }
        }.awaitAll()
        assertEquals(40, world.outbox.pending().size)
        assertEquals(40, other.pending().size)
    }

    @Test
    fun retiringCaptureDuringSuspendedReceiptSealPreventsQueueWrite() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 300))
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val resumeSeal = kotlinx.coroutines.CompletableDeferred<Unit>()
        world.context.beforeExploreState = {
            entered.complete(Unit)
            resumeSeal.await()
        }
        val sealing = async { world.engine.process(world.sample(), AutoVisitTrigger.FOREGROUND) }
        entered.await()
        world.engine.closeSession(AutoVisitTrigger.FOREGROUND)
        resumeSeal.complete(Unit)
        assertEquals(0, sealing.await().sealed)
        assertTrue(world.receipts().isEmpty())
    }

    @Test
    fun immediateCloseDiscardsPreviousTriggerEvidenceBeforeNewCapture() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 290))
        world.engine.closeSession(AutoVisitTrigger.FOREGROUND)
        // Do not wait for the asynchronous cleanup. The new capture must start fresh.
        assertEquals(0, world.stay(AutoVisitTrigger.FOREGROUND, seconds = 40))
        assertTrue(world.receipts().isEmpty())
    }

    @Test
    fun liveSamplesAreProcessedInOrder() = runTest {
        val world = world()
        world.engine.setForegroundEnabled(true)
        val changes = world.engine.queuedChanges.value
        val job = backgroundScope.launch { world.engine.queuedChanges.collect {} }
        repeat(33) {
            world.engine.offer(world.sample(), AutoVisitTrigger.FOREGROUND)
            testScheduler.runCurrent()
            world.now += 10_000
        }
        assertEquals(1, world.receipts().size)
        assertEquals(changes + 1, world.engine.queuedChanges.value)
        job.cancel()
    }
}
