package io.tripventory.compose.telemetry

import io.tripventory.compose.dismissGpxPreview
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.telemetry.FunnelCapability
import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.shared.telemetry.FunnelSendOutcome
import io.tripventory.shared.telemetry.FunnelTelemetryController
import io.tripventory.shared.telemetry.FunnelTransport
import io.tripventory.shared.telemetry.InMemoryFunnelConsentStore
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class FunnelFeatureNavigationTest {
    @Test
    fun theFoundersPagesCountOneEntryAndHisStudioNone() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(FunnelCapability(enabled = true, founderEventEnabled = true), InMemoryFunnelConsentStore(), FunnelTransport {
            sent += it
            FunnelSendOutcome.ACCEPTED
        }, this)
        controller.optIn()
        controller.featureRouteChanged(AppRoute.Overview, AppRoute.Founder("studio"), explicit = true)
        controller.featureRouteChanged(AppRoute.Founder("studio"), AppRoute.Founder(), explicit = true)
        controller.featureRouteChanged(AppRoute.Founder(), AppRoute.Founder("journey", "lake-garda"), explicit = true)
        runCurrent()
        assertEquals(listOf(FunnelEvent.FEATURE_OPENED_FOUNDER), sent)
    }

    @Test
    fun explicitSurfaceChangesCountAndPassiveRoutesAndAliasesDoNot() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(FunnelCapability(enabled = true), InMemoryFunnelConsentStore(), FunnelTransport {
            sent += it
            FunnelSendOutcome.ACCEPTED
        }, this)
        controller.optIn()
        val overview = AppRoute.Overview
        val map = AppRoute.Explore()
        val ledger = AppRoute.Explore("ledger")
        val collections = AppRoute.Explore("collections")
        val alias = AppRoute.Explore("countries")
        controller.featureRouteChanged(overview, map, explicit = false)
        controller.featureRouteChanged(map, ledger, explicit = true)
        controller.featureRouteChanged(ledger, collections, explicit = true)
        controller.featureRouteChanged(collections, alias, explicit = true)
        controller.featureRouteChanged(alias, overview, explicit = false)
        controller.featureRouteChanged(overview, collections, explicit = true)
        controller.featureRouteChanged(collections, AppRoute.Flights, explicit = false)
        controller.featureRouteChanged(AppRoute.Flights, overview, explicit = false)
        controller.featureRouteChanged(overview, AppRoute.Flights, explicit = true)
        controller.onFeatureSurfaceLeft(FunnelEvent.FEATURE_OPENED_WRAPPED)
        controller.onFeatureEntered(FunnelEvent.FEATURE_OPENED_FLIGHTS)
        runCurrent()
        assertEquals(listOf(FunnelEvent.FEATURE_OPENED_SETS, FunnelEvent.FEATURE_OPENED_SETS, FunnelEvent.FEATURE_OPENED_FLIGHTS), sent)
    }

    @Test
    fun gpxDismissalCountsOnlyExplicitReviewableUncommittedAttempt() = runTest {
        val sent = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(FunnelCapability(enabled = true), InMemoryFunnelConsentStore(), FunnelTransport {
            sent += it
            FunnelSendOutcome.ACCEPTED
        }, this)
        controller.optIn()
        val first = controller.beginImportAttempt()
        controller.onImportPreviewShown(first, hasReviewableRows = true)
        dismissGpxPreview(controller, first, ambiguousCommit = false)
        dismissGpxPreview(controller, first, ambiguousCommit = false)
        // Real user attempts are separated by an asynchronous picker/preview. Drain sends
        // between attempts; the production four-request saturation limit remains intact.
        runCurrent()
        val ambiguous = controller.beginImportAttempt()
        controller.onImportPreviewShown(ambiguous, hasReviewableRows = true)
        dismissGpxPreview(controller, ambiguous, ambiguousCommit = true)
        runCurrent()
        val partial = controller.beginImportAttempt()
        controller.onImportPreviewShown(partial, hasReviewableRows = true)
        controller.onImportCommitSucceeded(partial, acceptedNewRecords = 1)
        dismissGpxPreview(controller, partial, ambiguousCommit = false)
        runCurrent()
        assertEquals(1, sent.count { it == FunnelEvent.IMPORT_COMMIT_ABANDONED })
        assertEquals(1, sent.count { it == FunnelEvent.IMPORT_COMMIT_SUCCEEDED })
    }
}
