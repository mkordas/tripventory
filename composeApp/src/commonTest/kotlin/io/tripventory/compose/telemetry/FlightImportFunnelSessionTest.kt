package io.tripventory.compose.telemetry

import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvImportRowDto
import io.tripventory.shared.telemetry.FunnelCapability
import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.shared.telemetry.FunnelSendOutcome
import io.tripventory.shared.telemetry.FunnelTelemetryController
import io.tripventory.shared.telemetry.InMemoryFunnelConsentStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class FlightImportFunnelSessionTest {
    private val ready = CsvImportPreviewDto("batch", "PREVIEWED", listOf(CsvImportRowDto(1, "", "READY")))
    private val committed = ready.copy(status = "COMMITTED", rows = listOf(CsvImportRowDto(1, "", "COMMITTED")), newlyCommittedCount = 1)

    @Test
    fun onlyExplicitAttemptWithRenderedPreviewAndNewCommitCounts() = runTest {
        val events = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true),
            consentStore = InMemoryFunnelConsentStore(),
            transport = { events += it; FunnelSendOutcome.ACCEPTED },
            scope = this,
        )
        controller.optIn()
        val session = FlightImportFunnelSession(controller)
        session.previewRendered(ready) // restored preview, no explicit attempt
        session.commitResult(committed)
        session.start(retry = false)
        session.start(retry = true)
        session.bindPreview(ready)
        session.previewRendered(ready.copy(rows = emptyList()))
        session.previewRendered(ready)
        session.previewRendered(ready)
        session.commitResult(committed.copy(batchId = "other"))
        session.commitResult(committed.copy(newlyCommittedCount = null))
        session.commitResult(committed.copy(status = "PARTIALLY_COMMITTED", newlyCommittedCount = 0))
        session.commitResult(committed)
        session.commitResult(committed)
        session.dismiss()
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.IMPORT_STARTED, FunnelEvent.IMPORT_PREVIEW_SHOWN, FunnelEvent.IMPORT_COMMIT_SUCCEEDED), events)
    }

    @Test
    fun onlyActualFlightFromCurrentAttemptAdvancesOnboarding() = runTest {
        val events = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true), consentStore = InMemoryFunnelConsentStore(),
            transport = { events += it; FunnelSendOutcome.ACCEPTED }, scope = this,
        )
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true)
        controller.optIn()
        controller.onOnboardingSourceChooserShown(isFirstRunFlow = true) // no retroactive shown event
        val session = FlightImportFunnelSession(controller)
        session.start(false)
        session.bindPreview(ready)
        session.previewRendered(ready)
        session.commitResult(committed.copy(newlyConfirmedActualCount = 0))
        advanceUntilIdle()
        assertEquals(false, FunnelEvent.ONBOARDING_SHOWN in events)
        assertEquals(false, FunnelEvent.ONBOARDING_FIRST_FLIGHT_ADDED in events)
        session.start(false)
        session.bindPreview(ready)
        session.previewRendered(ready)
        session.commitResult(committed.copy(newlyConfirmedActualCount = 1))
        session.commitResult(committed.copy(newlyConfirmedActualCount = 1))
        advanceUntilIdle()
        assertEquals(1, events.count { it == FunnelEvent.ONBOARDING_FIRST_FLIGHT_ADDED })
    }

    @Test
    fun abandonIsExplicitAndWithdrawalOrAccountSwitchDropsOldCallbacks() = runTest {
        val events = mutableListOf<FunnelEvent>()
        val controller = FunnelTelemetryController(
            capability = FunnelCapability(enabled = true),
            consentStore = InMemoryFunnelConsentStore(),
            transport = { events += it; FunnelSendOutcome.ACCEPTED },
            scope = this,
        )
        val off = FlightImportFunnelSession(controller)
        off.start(retry = false)
        controller.optIn()
        off.start(retry = true)
        off.bindPreview(ready)
        off.previewRendered(ready)
        off.commitResult(committed)
        val session = FlightImportFunnelSession(controller)
        session.start(retry = false)
        session.bindPreview(ready)
        session.previewRendered(ready)
        session.dismiss()
        session.commitResult(committed)
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.IMPORT_STARTED, FunnelEvent.IMPORT_PREVIEW_SHOWN, FunnelEvent.IMPORT_COMMIT_ABANDONED), events)
        events.clear()
        session.start(retry = false)
        session.bindPreview(ready)
        advanceUntilIdle()
        controller.resetForAccountBoundary()
        controller.optIn()
        session.previewRendered(ready)
        session.commitResult(committed)
        session.forget()
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.IMPORT_STARTED), events)

        events.clear()
        session.start(retry = false)
        session.bindPreview(ready)
        session.previewRendered(ready)
        session.commitAmbiguous()
        session.commitResult(committed.copy(status = "PARTIALLY_COMMITTED", newlyCommittedCount = 0))
        session.dismiss()
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.IMPORT_STARTED, FunnelEvent.IMPORT_PREVIEW_SHOWN), events)

        events.clear()
        session.start(retry = false)
        session.bindPreview(ready)
        session.previewRendered(ready)
        session.commitResult(committed.copy(newlyCommittedCount = 0))
        session.dismiss()
        advanceUntilIdle()
        assertEquals(listOf(FunnelEvent.IMPORT_STARTED, FunnelEvent.IMPORT_PREVIEW_SHOWN), events)
    }
}
