package io.tripventory.compose

import io.tripventory.compose.imports.gmail.GmailImportPreview
import io.tripventory.compose.imports.gmail.PreviewAction
import io.tripventory.compose.imports.gmail.PreviewStep
import io.tripventory.compose.imports.gmail.SampleNotice
import io.tripventory.shared.domain.ActivityStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class GmailImportPreviewTest {
    private val consent = GmailImportPreview().act(PreviewAction.OPEN)
    private val paused = consent.act(PreviewAction.ALLOW)
    private val active = paused.act(PreviewAction.START)

    @Test
    fun denialAndStaleActionsNeverStartAScan() {
        val denied = consent.act(PreviewAction.DENY)
        assertEquals(PreviewStep.DENIED, denied.step)
        for (state in listOf(GmailImportPreview(), consent, denied)) {
            assertSame(state, state.act(PreviewAction.START))
            assertSame(state, state.review(SampleNotice.BOOKING))
        }
        assertSame(denied, denied.act(PreviewAction.ALLOW))
        assertEquals(PreviewStep.ACCOUNT, paused.step)
        assertFalse(paused.running)
        assertFalse(paused.scanned)
        assertTrue(paused.inbox.isEmpty())
        assertTrue(active.running)
        assertNull(active.receipt)
    }

    @Test
    fun passengerApprovalOnlyAppliesToTheSelectedNoticeAndYieldsOnePlan() {
        val booking = active.review(SampleNotice.BOOKING)
        assertSame(booking, booking.act(PreviewAction.PLAN))
        val checked = booking.act(PreviewAction.PASSENGER)
        assertFalse(checked.act(PreviewAction.PASSENGER).canPlan)
        val cancelled = checked.act(PreviewAction.CANCEL)
        assertEquals(active.inbox, cancelled.inbox)
        assertFalse(cancelled.review(SampleNotice.BOOKING).passenger)
        val result = checked.act(PreviewAction.PLAN)
        assertEquals(ActivityStatus.PLANNED, result.receipt)
        assertEquals(SampleNotice.BOOKING, result.planned)
        assertEquals(active.inbox - SampleNotice.BOOKING, result.inbox)
        assertSame(result, result.act(PreviewAction.PLAN))
        assertSame(result, result.review(SampleNotice.BOOKING))
        assertFalse(result.passenger)
    }

    @Test
    fun equalFlightFieldsAndLaterNoticesNeverMergeCancelOrCompleteAPlan() {
        val match = SampleNotice.POSSIBLE_MATCH
        assertEquals(SampleNotice.BOOKING.flight, match.flight)
        assertEquals(SampleNotice.BOOKING.departure, match.departure)
        var account = active.review(SampleNotice.BOOKING).act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
        for (notice in listOf(match, SampleNotice.REBOOKING, SampleNotice.CANCELLATION)) {
            val review = account.review(notice)
            assertEquals(notice, review.selected)
            assertSame(review, review.act(PreviewAction.PASSENGER))
            assertSame(review, review.act(PreviewAction.PLAN))
            account = review.act(PreviewAction.DISMISS).act(PreviewAction.PAUSE)
            assertFalse(account.running)
            account = account.act(PreviewAction.START)
            assertTrue(notice !in account.inbox)
            assertEquals(ActivityStatus.PLANNED, account.receipt)
            assertEquals(SampleNotice.BOOKING, account.planned)
        }
        assertTrue(account.inbox.isEmpty())
    }

    @Test
    fun confirmedDisconnectAndClosingThePreviewDiscardAllSampleState() {
        val plan = active.review(SampleNotice.BOOKING).act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
        assertSame(plan, plan.act(PreviewAction.ERASE))
        val confirm = plan.act(PreviewAction.DISCONNECT)
        val cancel = confirm.act(PreviewAction.CANCEL)
        assertTrue(cancel.running)
        assertEquals(plan.inbox, cancel.inbox)
        val erased = confirm.act(PreviewAction.ERASE)
        assertEquals(PreviewStep.ERASED, erased.step)
        for (state in listOf(erased, plan.act(PreviewAction.CLOSE), erased.act(PreviewAction.ERASE))) {
            assertFalse(state.running || state.scanned || state.passenger)
            assertTrue(state.inbox.isEmpty())
            assertNull(state.selected)
            assertNull(state.receipt)
            for (action in PreviewAction.entries - PreviewAction.OPEN - PreviewAction.CLOSE) {
                assertSame(state, state.act(action))
            }
        }
    }

    private val attached = active.act(PreviewAction.ATTACHMENTS).act(PreviewAction.ATTACHMENTS_ALLOW)
    private val legs = listOf(SampleNotice.ATTACHED_OUTBOUND, SampleNotice.ATTACHED_RETURN)

    @Test
    fun attachmentsStayClosedUntilTheirOwnOptIn() {
        assertTrue(active.inbox.none { it.attachment })
        for (state in listOf(GmailImportPreview(), consent, paused, active)) {
            assertFalse(state.attachments)
            assertSame(state, state.act(PreviewAction.ATTACHMENTS_ALLOW))
            assertSame(state, state.act(PreviewAction.ATTACHMENTS_STOP))
        }
        val declined = active.act(PreviewAction.ATTACHMENTS).act(PreviewAction.CANCEL)
        assertFalse(declined.attachments || declined.unread)
        assertEquals(active.inbox, declined.inbox)
        val waiting = paused.act(PreviewAction.ATTACHMENTS).act(PreviewAction.ATTACHMENTS_ALLOW)
        assertTrue(waiting.attachments && waiting.inbox.isEmpty() && !waiting.running && !waiting.unread)
        assertEquals(SampleNotice.entries.toList(), waiting.act(PreviewAction.START).inbox)
        assertEquals(active.inbox + legs, attached.inbox)
        assertTrue(attached.unread)
    }

    @Test
    fun eachAttachedLegNeedsItsOwnPassengerConfirmation() {
        val first = attached.review(legs[0])
        assertSame(first, first.act(PreviewAction.PLAN))
        val one = first.act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
        assertEquals(listOf(legs[0]), one.plans)
        assertTrue(legs[1] in one.inbox)
        val second = one.review(legs[1])
        assertFalse(second.passenger || second.canPlan)
        assertEquals(legs, second.act(PreviewAction.PASSENGER).act(PreviewAction.PLAN).plans)
    }

    @Test
    fun stoppingAttachmentsErasesOnlyUnreviewedOnesAndNeverReplaysThem() {
        val planned = attached.review(legs[0]).act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
        val stopped = planned.act(PreviewAction.ATTACHMENTS_STOP)
        assertFalse(stopped.attachments || stopped.unread)
        assertTrue(stopped.running)
        assertEquals(active.inbox, stopped.inbox)
        assertEquals(listOf(legs[0]), stopped.plans)
        val again = stopped.act(PreviewAction.ATTACHMENTS).act(PreviewAction.ATTACHMENTS_ALLOW)
            .act(PreviewAction.PAUSE).act(PreviewAction.START)
        assertTrue(again.attachments)
        assertFalse(again.unread)
        assertEquals(active.inbox, again.inbox)
        assertFalse(attached.act(PreviewAction.DISCONNECT).act(PreviewAction.ERASE).attachments)
    }
}
