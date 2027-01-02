package io.tripventory.shared.telemetry

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FunnelTelemetryModelTest {
    @Test
    fun `allowlist matches the exact closed 15-event set and rejects candidate extensions`() {
        val expected = listOf(
            "onboarding_shown",
            "onboarding_first_flight_added",
            "onboarding_first_country_marked",
            "onboarding_completed",
            "import_started",
            "import_preview_shown",
            "import_commit_succeeded",
            "import_commit_abandoned",
            "feature_opened_explore",
            "feature_opened_sets",
            "feature_opened_flights",
            "feature_opened_road_trips",
            "feature_opened_wrapped",
            "feature_share_created",
            "feature_opened_founder",
        )
        assertEquals(expected, FunnelEvent.entries.map(FunnelEvent::wireName))
        FunnelEvent.entries.forEach { event ->
            assertEquals(event, FunnelEvent.fromWireName(event.wireName))
            assertEquals("""{"event":"${event.wireName}"}""", event.toStrictPayloadJson())
        }
        // Optional share event is disabled by default until TV-718 approval.
        assertFalse(FunnelEvent.FEATURE_SHARE_CREATED.isAllowed(shareEventApproved = false))
        assertTrue(FunnelEvent.FEATURE_SHARE_CREATED.isAllowed(shareEventApproved = true))
        // The founder's pages have their own approval. Neither switch opens the other event.
        assertFalse(FunnelEvent.FEATURE_OPENED_FOUNDER.isAllowed(shareEventApproved = true))
        assertTrue(FunnelEvent.FEATURE_OPENED_FOUNDER.isAllowed(founderEventApproved = true))

        val candidateExtensions = listOf(
            "onboarding_source_chooser_shown",
            "onboarding_first_fact_confirmed",
            "onboarding_world_reveal_shown",
            "import_failed",
            "import_no_eligible_records",
            "feature_opened_collections",
            "feature_opened_trophies",
            "feature_opened_rarity",
            "feature_opened_insights",
            "wrapped_export_succeeded",
            "ONBOARDING_SHOWN",
            " onboarding_shown",
            "onboarding_shown ",
            "",
        )
        candidateExtensions.forEach { rejected ->
            assertNull(FunnelEvent.fromWireName(rejected), "Expected rejection for '$rejected'")
        }
    }

    @Test
    fun `consent state defaults off and fails closed on corrupt or outdated schema values`() {
        assertFalse(FunnelConsentState.DEFAULT_OFF.isOptedIn)
        assertTrue(FunnelConsentState.DEFAULT_OFF.needsOnboardingPrompt)

        listOf(
            null,
            "",
            "OPTED_IN",
            "v0:OPTED_IN",
            "v2:OPTED_IN",
            "v1:UNKNOWN",
            "v1:OPTED_IN:extra",
            "corrupt",
        ).forEach { raw ->
            val decoded = FunnelConsentState.decodeOrDefaultOff(raw)
            assertFalse(decoded.isOptedIn, "Expected fail-closed for '$raw'")
            assertEquals(FunnelConsentChoice.UNDECIDED, decoded.choice)
        }

        val optedIn = FunnelConsentState(FUNNEL_CONSENT_SCHEMA_VERSION, FunnelConsentChoice.OPTED_IN)
        assertEquals(optedIn, FunnelConsentState.decodeOrDefaultOff(FunnelConsentState.encode(optedIn)))
        assertTrue(optedIn.isOptedIn)
        assertFalse(optedIn.needsOnboardingPrompt)
    }

    @Test
    fun `controller is default off and never sends before both capability and opt-in are enabled`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val store = InMemoryFunnelConsentStore()
        val disabledCap = FunnelTelemetryController(
            capability = FunnelCapability(enabled = false),
            consentStore = store,
            transport = { sent += it; FunnelSendOutcome.ACCEPTED },
            scope = this,
        )
        disabledCap.optIn()
        disabledCap.onFeatureEntered(FunnelEvent.FEATURE_OPENED_EXPLORE)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())

        val noConsent = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true),
            consentStore = InMemoryFunnelConsentStore(),
            transport = { sent += it; FunnelSendOutcome.ACCEPTED },
            scope = this,
        )
        noConsent.onFeatureEntered(FunnelEvent.FEATURE_OPENED_EXPLORE)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `onboarding transition guards emit each event once per first-run flow and ignore invalid states`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true),
            consentStore = InMemoryFunnelConsentStore(),
            transport = { sent += it; FunnelSendOutcome.ACCEPTED },
            scope = this,
        )
        controller.optIn()

        // Returning user or demo never triggers onboarding_shown.
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = false)
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true, isDemoOrPublicShare = true)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())

        // First-run chooser emits once even if recomposed twice.
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true)
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true)

        // A preloaded or unrelated non-empty atlas alone cannot finish onboarding.
        controller.onPersonalAtlasPresented(hasFreshActualFacts = true)

        // Planned, duplicate-only, and demo flights do not emit.
        controller.onOnboardingFirstFlightCommitted(isPlanned = true)
        controller.onOnboardingFirstFlightCommitted(isDuplicateOnly = true)
        controller.onOnboardingFirstFlightCommitted(isDemo = true)
        controller.onOnboardingFirstFlightCommitted()
        controller.onOnboardingFirstFlightCommitted()

        // Inferred or non-opted-in manual country marks do not emit.
        controller.onOnboardingFirstCountryMarked(manualMarkingOptedIn = false)
        controller.onOnboardingFirstCountryMarked(manualMarkingOptedIn = true, isInferred = true)
        controller.onOnboardingFirstCountryMarked(manualMarkingOptedIn = true, isDuplicate = true)
        controller.onOnboardingFirstCountryMarked(manualMarkingOptedIn = true)
        controller.onOnboardingFirstCountryMarked(manualMarkingOptedIn = true)

        // Empty or demo completion does not emit; confirmed actual fact completes flow once.
        controller.onPersonalAtlasPresented(hasFreshActualFacts = false)
        controller.onPersonalAtlasPresented(hasFreshActualFacts = true, isDemo = true)
        controller.onPersonalAtlasPresented(hasFreshActualFacts = true)
        controller.onPersonalAtlasPresented(hasFreshActualFacts = true)

        advanceUntilIdle()
        assertEquals(
            listOf(
                FunnelEvent.ONBOARDING_SHOWN,
                FunnelEvent.ONBOARDING_FIRST_FLIGHT_ADDED,
                FunnelEvent.ONBOARDING_FIRST_COUNTRY_MARKED,
                FunnelEvent.ONBOARDING_COMPLETED,
            ),
            sent,
        )
    }

    @Test
    fun `atlas completion never backfills a pre-consent confirmed fact`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = InMemoryFunnelConsentStore(),
            transport = { sent += it; FunnelSendOutcome.ACCEPTED }, scope = this,
        )
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true)
        controller.onOnboardingFirstFlightCommitted()
        controller.optIn()
        controller.onPersonalAtlasPresented(hasFreshActualFacts = true)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
        controller.onOnboardingFirstFlightCommitted()
        controller.onPersonalAtlasPresented(hasFreshActualFacts = true)
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.ONBOARDING_COMPLETED), sent)
    }

    @Test
    fun `manual country completion requires consent before save and the same account epoch`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = InMemoryFunnelConsentStore(),
            transport = { sent += it; FunnelSendOutcome.ACCEPTED }, scope = this,
        )
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true)
        val beforeConsent = controller.captureOnboardingFactEpoch()
        controller.optIn()
        controller.onManualCountryCommitSucceeded(beforeConsent, true, true)
        val oldEpoch = controller.captureOnboardingFactEpoch()
        controller.resetForAccountBoundary()
        controller.optIn()
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true)
        controller.onManualCountryCommitSucceeded(oldEpoch, true, true)
        val fresh = controller.captureOnboardingFactEpoch()
        controller.onManualCountryCommitSucceeded(fresh, false, true)
        controller.onManualCountryCommitSucceeded(fresh, true, false)
        controller.onManualCountryCommitSucceeded(fresh, true, true)
        controller.onManualCountryCommitSucceeded(fresh, true, true)
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.ONBOARDING_SHOWN, FunnelEvent.ONBOARDING_FIRST_COUNTRY_MARKED), sent)
    }

    @Test
    fun `manual flight requires prior consent and a new durable foreground acknowledgement`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = InMemoryFunnelConsentStore(),
            transport = { sent += it; FunnelSendOutcome.ACCEPTED }, scope = this,
        )
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true)
        val beforeConsent = controller.captureOnboardingFactEpoch()
        controller.optIn()
        controller.onManualFlightCommitSucceeded(beforeConsent, true)
        val stale = controller.captureOnboardingFactEpoch()
        controller.resetForAccountBoundary()
        controller.optIn()
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true)
        controller.onManualFlightCommitSucceeded(stale, true)
        val fresh = controller.captureOnboardingFactEpoch()
        controller.onManualFlightCommitSucceeded(fresh, false)
        controller.onManualFlightCommitSucceeded(fresh, true)
        controller.onManualFlightCommitSucceeded(fresh, true)
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.ONBOARDING_SHOWN, FunnelEvent.ONBOARDING_FIRST_FLIGHT_ADDED), sent)
    }

    @Test
    fun `GPX confirmed travel completes atlas without a flight or country event`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = InMemoryFunnelConsentStore(),
            transport = { sent += it; FunnelSendOutcome.ACCEPTED }, scope = this,
        )
        controller.optIn()
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true)
        val attempt = controller.beginImportAttempt()
        controller.onImportPreviewShown(attempt, true)
        advanceUntilIdle() // model distinct foreground transitions, not a simultaneous saturated dispatch
        controller.onImportCommitSucceeded(attempt, 0, confirmedActualTravelRecords = 1)
        controller.onPersonalAtlasPresented(hasFreshActualFacts = true)
        controller.onImportCommitSucceeded(attempt, 1, confirmedActualTravelRecords = 1)
        controller.onImportCommitSucceeded(attempt, 1, confirmedActualTravelRecords = 1)
        controller.onPersonalAtlasPresented(hasFreshActualFacts = true)
        advanceUntilIdle()
        assertEquals(listOf(
            FunnelEvent.ONBOARDING_SHOWN, FunnelEvent.IMPORT_STARTED, FunnelEvent.IMPORT_PREVIEW_SHOWN,
            FunnelEvent.IMPORT_COMMIT_SUCCEEDED, FunnelEvent.ONBOARDING_COMPLETED,
        ), sent)
    }

    @Test
    fun `import attempt guards enforce mutual exclusion and ignore non-explicit abandonment`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true),
            consentStore = InMemoryFunnelConsentStore(),
            transport = { sent += it; FunnelSendOutcome.ACCEPTED },
            scope = this,
        )
        controller.optIn()

        // Attempt 1: preview shown -> partial/successful commit -> later abandon ignored.
        val a1 = controller.beginImportAttempt()
        controller.onImportPreviewShown(a1, hasReviewableRows = false) // empty placeholder ignored
        controller.onImportPreviewShown(a1, hasReviewableRows = true)
        controller.onImportPreviewShown(a1, hasReviewableRows = true) // duplicate ignored
        controller.onImportCommitSucceeded(a1, acceptedNewRecords = 0) // duplicate-only/no-op ignored
        controller.onImportCommitSucceeded(a1, acceptedNewRecords = 3)
        controller.onImportCommitSucceeded(a1, acceptedNewRecords = 1)
        controller.onImportPreviewAbandoned(a1, explicitUserDismissal = true)

        // Let attempt 1 finish; this test targets state transitions, not the separate bounded saturation contract.
        advanceUntilIdle()

        // Attempt 2: preview shown -> non-explicit dismiss ignored -> explicit dismiss emitted once.
        val a2 = controller.beginImportAttempt()
        controller.onImportPreviewShown(a2, hasReviewableRows = true)
        controller.onImportPreviewAbandoned(a2, explicitUserDismissal = false)
        controller.onImportPreviewAbandoned(a2, explicitUserDismissal = true)
        controller.onImportCommitSucceeded(a2, acceptedNewRecords = 2) // mutually exclusive

        advanceUntilIdle()
        assertEquals(
            listOf(
                FunnelEvent.IMPORT_STARTED,
                FunnelEvent.IMPORT_PREVIEW_SHOWN,
                FunnelEvent.IMPORT_COMMIT_SUCCEEDED,
                FunnelEvent.IMPORT_STARTED,
                FunnelEvent.IMPORT_PREVIEW_SHOWN,
                FunnelEvent.IMPORT_COMMIT_ABANDONED,
            ),
            sent,
        )
    }

    @Test
    fun `synchronous transport releases its registered in-flight slot`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true),
            consentStore = InMemoryFunnelConsentStore(),
            transport = { sent += it; FunnelSendOutcome.ACCEPTED },
            scope = CoroutineScope(coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            maxInFlight = 1,
        )
        controller.optIn()
        repeat(5) { assertTrue(controller.dispatch(FunnelEvent.FEATURE_OPENED_EXPLORE)) }
        assertEquals(5, sent.size)
    }

    @Test
    fun `withdrawal cancels in-flight dispatch and account reset clears consent without inheriting`() = runTest {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var cancelled = false
        val store = InMemoryFunnelConsentStore()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true),
            consentStore = store,
            transport = {
                started.complete(Unit)
                try {
                    gate.await()
                    FunnelSendOutcome.ACCEPTED
                } catch (e: kotlinx.coroutines.CancellationException) {
                    cancelled = true
                    throw e
                }
            },
            scope = this,
        )
        controller.optIn()
        controller.onFeatureEntered(FunnelEvent.FEATURE_OPENED_FLIGHTS)
        testScheduler.runCurrent()
        assertTrue(started.isCompleted)

        controller.withdrawConsent()
        advanceUntilIdle()
        assertTrue(cancelled)
        assertFalse(controller.consentState.value.isOptedIn)
        assertEquals(FunnelConsentChoice.DECLINED, store.load().choice)

        // Account switch/sign-out resets choice back to UNDECIDED so next account must choose explicitly.
        controller.optIn()
        assertTrue(controller.consentState.value.isOptedIn)
        controller.resetForAccountBoundary()
        assertEquals(FunnelConsentChoice.UNDECIDED, controller.consentState.value.choice)
        assertEquals(FunnelConsentChoice.UNDECIDED, store.load().choice)
    }

    @Test
    fun `404 or 429 disables sending for current run and optional share stays disabled unless approved`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true, shareEventEnabled = false),
            consentStore = InMemoryFunnelConsentStore(),
            transport = { event ->
                sent += event
                FunnelSendOutcome.DISABLED_OR_RATE_LIMITED
            },
            scope = this,
        )
        controller.optIn()
        controller.onShareSnapshotCreated() // disabled by default
        advanceUntilIdle()
        assertTrue(sent.isEmpty())

        controller.onFeatureEntered(FunnelEvent.FEATURE_OPENED_EXPLORE)
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.FEATURE_OPENED_EXPLORE), sent)

        // Subsequent events in the same run are suppressed after 404/429.
        controller.onFeatureEntered(FunnelEvent.FEATURE_OPENED_SETS)
        advanceUntilIdle()
        assertEquals(1, sent.size)
    }

    @Test
    fun `worker account expiry fences queued dispatch before UI cleanup and explicit new consent`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val sendScheduler = TestCoroutineScheduler()
        val sendScope = CoroutineScope(StandardTestDispatcher(sendScheduler))
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = InMemoryFunnelConsentStore(),
            transport = { sent += it; FunnelSendOutcome.ACCEPTED }, scope = sendScope,
        )
        controller.optIn()
        assertTrue(controller.dispatch(FunnelEvent.FEATURE_OPENED_EXPLORE))
        // A worker-side fence is the only mutable state operation before the UI reset.
        val boundary = withContext(Dispatchers.Default) { controller.fenceAccountBoundary() }
        assertFalse(controller.isSendingActive)
        assertFalse(controller.dispatch(FunnelEvent.FEATURE_OPENED_FLIGHTS))
        controller.completeAccountBoundary(boundary)
        sendScheduler.advanceUntilIdle()
        assertTrue(sent.isEmpty())
        controller.optIn()
        assertTrue(controller.dispatch(FunnelEvent.FEATURE_OPENED_SETS))
        sendScheduler.advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.FEATURE_OPENED_SETS), sent)
        sendScope.cancel()
    }

    @Test
    fun `account cleanup and signout stay fenced through suspension overlapping expiry and failure`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val store = InMemoryFunnelConsentStore()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = store,
            transport = { sent += it; FunnelSendOutcome.ACCEPTED }, scope = this,
        )
        controller.optIn()
        val cleanupStarted = CompletableDeferred<Unit>()
        val allowCleanup = CompletableDeferred<Unit>()
        val signOutStarted = CompletableDeferred<Unit>()
        val allowSignOut = CompletableDeferred<Unit>()
        val boundary = controller.beginAccountBoundary()
        val signOut = launch {
            runCatching {
                controller.withAccountBoundary(boundary) {
                    cleanupStarted.complete(Unit)
                    allowCleanup.await()
                    signOutStarted.complete(Unit)
                    allowSignOut.await()
                    error("synthetic sign-out failure")
                }
            }
        }

        suspend fun assertFenced() {
            controller.optIn()
            assertFalse(controller.isSendingActive)
            assertFalse(controller.consentState.value.isOptedIn)
            assertFalse(store.load().isOptedIn)
            assertFalse(controller.dispatch(FunnelEvent.FEATURE_OPENED_FLIGHTS))
        }

        cleanupStarted.await()
        assertFenced()
        val expiryBoundary = withContext(Dispatchers.Default) { controller.fenceAccountBoundary() }
        controller.completeAccountBoundary(expiryBoundary)
        assertFenced() // Finishing expiry cannot release the still-running sign-out.
        allowCleanup.complete(Unit)
        signOutStarted.await()
        controller.resetForAccountBoundary() // Synchronous namespace change cannot release sign-out either.
        assertFenced()
        val laterExpiry = withContext(Dispatchers.Default) { controller.fenceAccountBoundary() }
        allowSignOut.complete(Unit)
        signOut.join()
        assertFenced() // Older sign-out completion cannot release a newer expiry.
        controller.completeAccountBoundary(boundary) // Stale duplicate completion is a no-op.
        assertFenced()
        controller.completeAccountBoundary(laterExpiry)
        assertFalse(controller.isSendingActive)
        assertFalse(store.load().isOptedIn)
        assertTrue(sent.isEmpty())
        controller.optIn()
        assertTrue(controller.dispatch(FunnelEvent.FEATURE_OPENED_SETS))
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.FEATURE_OPENED_SETS), sent)
    }

    @Test
    fun `storage failure cannot preserve active consent or interrupt account transition`() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val store = FailingConsentStore()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true),
            consentStore = store,
            transport = { sent += it; FunnelSendOutcome.ACCEPTED },
            scope = this,
        )
        assertFalse(controller.isSendingActive)
        controller.optIn()
        assertTrue(controller.isSendingActive)
        controller.onFeatureEntered(FunnelEvent.FEATURE_OPENED_EXPLORE)
        // The already queued send is cancelled before a failed persistent opt-out.
        store.failSave = true
        store.failClear = true
        controller.withdrawConsent()
        assertTrue(controller.consentState.value.storageUnavailable)
        assertFalse(controller.isSendingActive)
        controller.onFeatureEntered(FunnelEvent.FEATURE_OPENED_FLIGHTS)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
        controller.optIn()
        assertFalse(controller.isSendingActive, "An unsuccessful explicit opt-in cannot enable collection")
        controller.resetForAccountBoundary()
        assertFalse(controller.isSendingActive)
        assertTrue(controller.consentState.value.storageUnavailable)
        controller.onFeatureEntered(FunnelEvent.FEATURE_OPENED_SETS)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())

        store.failSave = false
        controller.withdrawConsent()
        assertFalse(controller.consentState.value.storageUnavailable)
        assertEquals(FunnelConsentChoice.DECLINED, store.state.choice)
        assertFalse(controller.isSendingActive)
    }

    @Test
    fun `stale opt in after failed withdrawal or account reset stays inactive after restart`() = runTest {
        val store = FailingConsentStore()
        val sent = mutableListOf<FunnelEvent>()
        fun restart() = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = store,
            transport = { sent += it; FunnelSendOutcome.ACCEPTED }, scope = this,
        )
        val first = restart()
        assertFalse(first.isSendingActive)
        assertFalse(first.consentState.value.needsOnboardingPrompt)
        first.optIn()
        assertTrue(first.isSendingActive)
        store.failSave = true
        store.failClear = true
        first.withdrawConsent()
        assertEquals(FunnelConsentChoice.OPTED_IN, store.state.choice)
        val restored = restart()
        assertFalse(restored.isSendingActive)
        assertTrue(restored.consentState.value.reconfirmationRequired)
        assertFalse(restored.consentState.value.needsOnboardingPrompt)
        restored.onFeatureEntered(FunnelEvent.FEATURE_OPENED_EXPLORE)
        restored.resetForAccountBoundary()
        val nextAccount = restart()
        nextAccount.onFeatureEntered(FunnelEvent.FEATURE_OPENED_FLIGHTS)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
        store.failSave = false
        nextAccount.optIn()
        assertTrue(nextAccount.isSendingActive)
        nextAccount.onFeatureEntered(FunnelEvent.FEATURE_OPENED_SETS)
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.FEATURE_OPENED_SETS), sent)
    }

    @Test
    fun `failed account clear falls back to durable off and failed startup stays off`() = runTest {
        val store = FailingConsentStore()
        store.failClear = true
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = store,
            transport = { error("No request expected") }, scope = this,
        )
        controller.resetForAccountBoundary()
        assertEquals(FunnelConsentChoice.DECLINED, store.state.choice)
        assertFalse(controller.isSendingActive)
        assertTrue(controller.consentState.value.storageUnavailable)
        store.failRead = true
        val restarted = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = store,
            transport = { error("No request expected") }, scope = this,
        )
        assertTrue(restarted.consentState.value.storageUnavailable)
        assertFalse(restarted.isSendingActive)
        restarted.onFeatureEntered(FunnelEvent.FEATURE_OPENED_EXPLORE)
        advanceUntilIdle()
    }

    private class FailingConsentStore : FunnelConsentStore {
        var state = FunnelConsentState(choice = FunnelConsentChoice.OPTED_IN)
        var failRead = false
        var failSave = false
        var failClear = false
        override fun load(): FunnelConsentState = if (failRead) error("Read unavailable") else state
        override fun save(state: FunnelConsentState) {
            if (failSave) error("Write unavailable")
            this.state = state
        }
        override fun clear() {
            if (failClear) error("Clear unavailable")
            state = FunnelConsentState.DEFAULT_OFF
        }
    }

}
