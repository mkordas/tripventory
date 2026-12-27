package io.tripventory.compose

import io.tripventory.compose.imports.gmail.GmailImportPreview
import io.tripventory.compose.imports.gmail.PreviewAction
import io.tripventory.compose.imports.gmail.PreviewStep
import io.tripventory.compose.imports.gmail.RangeStatus
import io.tripventory.compose.imports.gmail.SAMPLE_TODAY
import io.tripventory.compose.imports.gmail.SampleNotice
import io.tripventory.compose.imports.gmail.SamplePeriod
import io.tripventory.compose.imports.gmail.SearchStage
import io.tripventory.shared.domain.ActivityStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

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
        assertEquals(listOf(SampleNotice.BOOKING), result.planned)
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
            assertEquals(listOf(SampleNotice.BOOKING), account.planned)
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

    private fun older(period: SamplePeriod = SamplePeriod.YEAR) =
        active.act(PreviewAction.CHOOSE_PERIOD).choose(period).act(PreviewAction.SEARCH)

    @Test
    fun olderSearchNeedsARunningSyncAndItsOwnExplicitPeriod() {
        for (state in listOf(GmailImportPreview(), consent, paused, active.act(PreviewAction.PAUSE))) {
            assertSame(state, state.act(PreviewAction.CHOOSE_PERIOD))
            assertSame(state, state.act(PreviewAction.SEARCH))
        }
        assertNull(active.search)
        assertTrue(active.inbox.none { it.older })
        val choice = active.act(PreviewAction.CHOOSE_PERIOD)
        assertNull(choice.period)
        assertSame(choice, choice.act(PreviewAction.SEARCH))
        assertNull(choice.choose(SamplePeriod.ALL).act(PreviewAction.CANCEL).search)
        assertNull(choice.choose(SamplePeriod.ALL).act(PreviewAction.CANCEL).act(PreviewAction.CHOOSE_PERIOD).period)
        val search = older(SamplePeriod.FIVE_YEARS)
        assertEquals(SamplePeriod.FIVE_YEARS, search.search?.period)
        assertEquals(active.inbox, search.inbox.take(active.inbox.size))
        assertSame(search, search.act(PreviewAction.CHOOSE_PERIOD))
    }

    @Test
    fun everyDateIsCheckedWaitingOrAGapUntilTheGapIsCheckedAgain() {
        for (period in SamplePeriod.entries) {
            val running = older(period)
            val finished = running.act(PreviewAction.FINISH_SEARCH)
            val complete = finished.act(PreviewAction.RESUME_SEARCH)
            for (state in listOf(running, running.act(PreviewAction.PAUSE_SEARCH), finished, complete)) {
                val ranges = assertNotNull(state.search).ranges
                assertEquals(LocalDate(2027, 3, 11), ranges.first().until)
                assertEquals(period.from, ranges.last().from)
                assertTrue(ranges.zipWithNext().all { (newer, earlier) -> newer.from == earlier.until })
            }
            assertTrue(assertNotNull(running.search).ranges.any { it.status == RangeStatus.WAITING })
            assertEquals(SearchStage.GAP, finished.search?.stage)
            assertEquals(1, finished.search?.ranges?.count { it.status == RangeStatus.GAP })
            assertEquals(listOf(RangeStatus.CHECKED), complete.search?.ranges?.map { it.status })
            assertSame(complete, complete.act(PreviewAction.RESUME_SEARCH))
        }
    }

    @Test
    fun pausingEitherSyncNeverRestartsOrStopsTheOther() {
        val held = older().act(PreviewAction.PAUSE_SEARCH)
        assertTrue(held.running)
        assertEquals(SearchStage.PAUSED, held.act(PreviewAction.PAUSE).act(PreviewAction.START).search?.stage)
        val accountPaused = older().act(PreviewAction.PAUSE)
        assertEquals(SearchStage.PAUSED, accountPaused.search?.stage)
        for (action in listOf(PreviewAction.RESUME_SEARCH, PreviewAction.FINISH_SEARCH, PreviewAction.PAUSE_SEARCH)) {
            assertSame(accountPaused, accountPaused.act(action))
        }
        assertEquals(SearchStage.SEARCHING, accountPaused.act(PreviewAction.START).search?.stage)
    }

    @Test
    fun removingTheSearchKeepsPlansDismissalsAndDailyNotices() {
        val upcoming = older().review(SampleNotice.OLDER_UPCOMING)
        assertSame(upcoming, upcoming.act(PreviewAction.PLAN))
        val plan = upcoming.act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
        assertEquals(ActivityStatus.PLANNED, plan.receipt)
        val confirm = plan.act(PreviewAction.REMOVE_SEARCH)
        assertEquals(plan.inbox, confirm.act(PreviewAction.CANCEL).inbox)
        val removed = confirm.act(PreviewAction.DELETE_SEARCH)
        assertNull(removed.search)
        assertTrue(removed.running)
        assertEquals(active.inbox, removed.inbox)
        assertEquals(listOf(SampleNotice.OLDER_UPCOMING), removed.planned)

        val dismissed = older().review(SampleNotice.OLDER_PAST).act(PreviewAction.DISMISS)
            .act(PreviewAction.REMOVE_SEARCH).act(PreviewAction.DELETE_SEARCH)
        val again = dismissed.act(PreviewAction.CHOOSE_PERIOD).choose(SamplePeriod.ALL).act(PreviewAction.SEARCH)
        assertEquals(listOf(SampleNotice.OLDER_UPCOMING), again.inbox.filter { it.older })
        val erased = plan.act(PreviewAction.DISCONNECT).act(PreviewAction.ERASE)
        assertNull(erased.search)
        assertNull(erased.receipt)
    }

    @Test
    fun anOlderEmailCanDescribeAFutureTripAndAPastDateIsNeverAFlownFlight() {
        assertTrue(LocalDate.parse(SampleNotice.OLDER_UPCOMING.departure) > SAMPLE_TODAY)
        assertFalse(SampleNotice.OLDER_UPCOMING.past)
        assertTrue(SampleNotice.OLDER_PAST.past)
        val plan = older().review(SampleNotice.OLDER_PAST).act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
        assertEquals(ActivityStatus.PLANNED, plan.receipt)
        assertEquals(listOf(SampleNotice.OLDER_PAST), plan.planned)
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
        assertEquals(active.inbox + legs, waiting.act(PreviewAction.START).inbox)
        assertEquals(active.inbox + legs, attached.inbox)
        assertTrue(attached.unread)
    }

    @Test
    fun eachAttachedLegNeedsItsOwnPassengerConfirmation() {
        val first = attached.review(legs[0])
        assertSame(first, first.act(PreviewAction.PLAN))
        val one = first.act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
        assertEquals(listOf(legs[0]), one.planned)
        assertTrue(legs[1] in one.inbox)
        val second = one.review(legs[1])
        assertFalse(second.passenger || second.canPlan)
        assertEquals(legs, second.act(PreviewAction.PASSENGER).act(PreviewAction.PLAN).planned)
    }

    @Test
    fun stoppingAttachmentsErasesOnlyUnreviewedOnesAndNeverReplaysThem() {
        val planned = attached.review(legs[0]).act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
        val stopped = planned.act(PreviewAction.ATTACHMENTS_STOP)
        assertFalse(stopped.attachments || stopped.unread)
        assertTrue(stopped.running)
        assertEquals(active.inbox, stopped.inbox)
        assertEquals(listOf(legs[0]), stopped.planned)
        val again = stopped.act(PreviewAction.ATTACHMENTS).act(PreviewAction.ATTACHMENTS_ALLOW)
            .act(PreviewAction.PAUSE).act(PreviewAction.START)
        assertTrue(again.attachments)
        assertFalse(again.unread)
        assertEquals(active.inbox, again.inbox)
        assertFalse(attached.act(PreviewAction.DISCONNECT).act(PreviewAction.ERASE).attachments)
    }

    @Test
    fun historicalAndAttachmentPermissionsAreIndependentAndDisposedRowsNeverReplay() {
        val both = older().act(PreviewAction.ATTACHMENTS).act(PreviewAction.ATTACHMENTS_ALLOW)
        assertTrue(both.running && both.attachments && both.unread)
        assertEquals(SearchStage.SEARCHING, both.search?.stage)
        assertEquals(active.inbox + listOf(SampleNotice.OLDER_UPCOMING, SampleNotice.OLDER_PAST) + legs, both.inbox)
        val approved = both.review(SampleNotice.ATTACHED_OUTBOUND).act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
            .review(SampleNotice.OLDER_UPCOMING).act(PreviewAction.PASSENGER).act(PreviewAction.PLAN)
        val plans = listOf(SampleNotice.ATTACHED_OUTBOUND, SampleNotice.OLDER_UPCOMING)
        assertEquals(plans, approved.planned)
        val removedSearch = approved.act(PreviewAction.REMOVE_SEARCH).act(PreviewAction.DELETE_SEARCH)
        assertTrue(removedSearch.running && removedSearch.attachments && removedSearch.unread)
        assertNull(removedSearch.search)
        assertEquals(active.inbox + SampleNotice.ATTACHED_RETURN, removedSearch.inbox)
        assertEquals(plans, removedSearch.planned)
        val restartedSearch = removedSearch.act(PreviewAction.CHOOSE_PERIOD).choose(SamplePeriod.ALL).act(PreviewAction.SEARCH)
        assertTrue(SampleNotice.OLDER_PAST in restartedSearch.inbox)
        assertTrue(SampleNotice.OLDER_UPCOMING !in restartedSearch.inbox)
        val stopped = restartedSearch.act(PreviewAction.ATTACHMENTS_STOP)
        assertTrue(stopped.running)
        assertFalse(stopped.attachments || stopped.unread)
        assertEquals(SearchStage.SEARCHING, stopped.search?.stage)
        assertEquals(active.inbox + SampleNotice.OLDER_PAST, stopped.inbox)
        assertEquals(plans, stopped.planned)
        val reenabled = stopped.act(PreviewAction.ATTACHMENTS).act(PreviewAction.ATTACHMENTS_ALLOW)
            .act(PreviewAction.PAUSE).act(PreviewAction.START)
        assertTrue(reenabled.attachments && reenabled.running)
        assertFalse(reenabled.unread)
        assertEquals(stopped.inbox, reenabled.inbox)
        assertEquals(plans, reenabled.planned)
        val erased = reenabled.act(PreviewAction.DISCONNECT).act(PreviewAction.ERASE)
        assertFalse(erased.attachments || erased.running || erased.unread)
        assertNull(erased.search)
        assertTrue(erased.inbox.isEmpty() && erased.planned.isEmpty())
    }
}
