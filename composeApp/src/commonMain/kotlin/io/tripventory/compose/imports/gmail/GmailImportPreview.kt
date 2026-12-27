package io.tripventory.compose.imports.gmail

import io.tripventory.shared.domain.ActivityStatus
import kotlinx.datetime.LocalDate

/** A closed simulation of the connector-private review queue. Never a source for ordinary imports. */
internal enum class SampleNotice(val flight: String, val departure: String, val older: Boolean = false) {
    BOOKING("ZZ 105", "2027-03-16"),
    POSSIBLE_MATCH("ZZ 105", "2027-03-16"),
    REBOOKING("ZZ 207", "2027-03-18"),
    CANCELLATION("ZZ 105", "2027-03-16"),
    // Received months ago. Only the flight date differs: one trip is ahead, one date has passed.
    OLDER_UPCOMING("ZZ 318", "2027-06-12", older = true),
    OLDER_PAST("ZZ 118", "2026-11-21", older = true),
    ;

    val bookable: Boolean get() = this == BOOKING || older
    val past: Boolean get() = LocalDate.parse(departure) < SAMPLE_TODAY
}

internal val SAMPLE_TODAY = LocalDate(2027, 3, 10)
private val SAMPLE_END = LocalDate(2027, 3, 11)

/** Each period is a separate choice beside the daily 90-day sync. A null start means all available mail. */
internal enum class SamplePeriod(val from: LocalDate?) {
    YEAR(LocalDate(2026, 3, 10)),
    FIVE_YEARS(LocalDate(2022, 3, 10)),
    ALL(null),
}

internal enum class SearchStage { SEARCHING, PAUSED, GAP, COMPLETE }
internal enum class RangeStatus { CHECKED, GAP, WAITING }

/** Receipt dates, half-open and newest first. No totals or percentages: the mailbox can't supply them reliably. */
internal data class SampleRange(val status: RangeStatus, val from: LocalDate?, val until: LocalDate)

internal data class SampleSearch(val period: SamplePeriod, val stage: SearchStage) {
    val finished: Boolean get() = stage == SearchStage.GAP || stage == SearchStage.COMPLETE

    val ranges: List<SampleRange> get() = when (stage) {
        SearchStage.SEARCHING, SearchStage.PAUSED -> listOf(
            SampleRange(RangeStatus.CHECKED, LocalDate(2026, 9, 12), SAMPLE_END),
            SampleRange(RangeStatus.WAITING, period.from, LocalDate(2026, 9, 12)),
        )
        SearchStage.GAP -> listOf(
            SampleRange(RangeStatus.CHECKED, LocalDate(2026, 8, 13), SAMPLE_END),
            SampleRange(RangeStatus.GAP, LocalDate(2026, 7, 14), LocalDate(2026, 8, 13)),
            SampleRange(RangeStatus.CHECKED, period.from, LocalDate(2026, 7, 14)),
        )
        SearchStage.COMPLETE -> listOf(SampleRange(RangeStatus.CHECKED, period.from, SAMPLE_END))
    }
}

internal enum class PreviewStep { OFF, CONSENT, DENIED, ACCOUNT, REVIEW, ERASE, ERASED, PERIOD, REMOVE_SEARCH }

internal enum class PreviewAction {
    OPEN, DENY, ALLOW, START, PAUSE, DISCONNECT, CANCEL, ERASE, PASSENGER, PLAN, DISMISS, CLOSE,
    CHOOSE_PERIOD, SEARCH, PAUSE_SEARCH, RESUME_SEARCH, FINISH_SEARCH, REMOVE_SEARCH, DELETE_SEARCH,
}

/**
 * No provider, storage, timer, transport or travel mutation capability. Each sample represents
 * a distinct immutable notice ID, even when the displayed fields match. A pause keeps the
 * queue. Resuming must never replay disposed notices or infer acceptance from a later change.
 *
 * The older-mail search has its own choice, pause and removal. It never changes the daily sync, and
 * the daily sync never starts it. Pausing the account holds both.
 */
internal class GmailImportPreview private constructor(
    val step: PreviewStep,
    val running: Boolean = false,
    val scanned: Boolean = false,
    val inbox: List<SampleNotice> = emptyList(),
    val selected: SampleNotice? = null,
    val passenger: Boolean = false,
    val planned: List<SampleNotice> = emptyList(),
    private val dismissed: Set<SampleNotice> = emptySet(),
    val period: SamplePeriod? = null,
    private val storedSearch: SampleSearch? = null,
) {
    constructor() : this(PreviewStep.OFF)

    val receipt: ActivityStatus? get() = if (planned.isEmpty()) null else ActivityStatus.PLANNED
    val canPlan: Boolean get() = step == PreviewStep.REVIEW && passenger &&
        selected?.bookable == true && selected in inbox && selected !in planned

    val search: SampleSearch? get() = storedSearch?.let {
        if (!running && !it.finished) it.copy(stage = SearchStage.PAUSED) else it
    }
    val canSearch: Boolean get() = running && scanned && storedSearch == null

    private fun next(
        step: PreviewStep = PreviewStep.ACCOUNT,
        running: Boolean = this.running,
        inbox: List<SampleNotice> = this.inbox,
        selected: SampleNotice? = null,
        passenger: Boolean = false,
        planned: List<SampleNotice> = this.planned,
        dismissed: Set<SampleNotice> = this.dismissed,
        period: SamplePeriod? = null,
        search: SampleSearch? = storedSearch,
    ) = GmailImportPreview(
        step, running, scanned || running, inbox, selected, passenger, planned, dismissed, period, search,
    )

    fun review(notice: SampleNotice): GmailImportPreview =
        if (step == PreviewStep.ACCOUNT && notice in inbox) next(PreviewStep.REVIEW, selected = notice) else this

    fun choose(period: SamplePeriod): GmailImportPreview =
        if (step == PreviewStep.PERIOD) next(step, period = period) else this

    fun act(action: PreviewAction): GmailImportPreview {
        if (action == PreviewAction.CLOSE) return GmailImportPreview()
        return when (step) {
            PreviewStep.OFF, PreviewStep.DENIED, PreviewStep.ERASED ->
                if (action == PreviewAction.OPEN) GmailImportPreview(PreviewStep.CONSENT) else this
            PreviewStep.CONSENT -> when (action) {
                PreviewAction.DENY -> GmailImportPreview(PreviewStep.DENIED)
                PreviewAction.ALLOW -> next()
                else -> this
            }
            PreviewStep.ACCOUNT -> account(action)
            PreviewStep.PERIOD -> when (action) {
                PreviewAction.CANCEL -> next()
                PreviewAction.SEARCH -> if (period != null && canSearch) {
                    next(
                        inbox = inbox + SampleNotice.entries.filter { it.older && it !in dismissed && it !in planned },
                        search = SampleSearch(period, SearchStage.SEARCHING),
                    )
                } else this
                else -> this
            }
            PreviewStep.REMOVE_SEARCH -> when (action) {
                PreviewAction.CANCEL -> next()
                PreviewAction.DELETE_SEARCH -> next(inbox = inbox.filterNot { it.older }, search = null)
                else -> this
            }
            PreviewStep.ERASE -> when (action) {
                PreviewAction.CANCEL -> next()
                PreviewAction.ERASE -> GmailImportPreview(PreviewStep.ERASED)
                else -> this
            }
            PreviewStep.REVIEW -> review(action)
        }
    }

    private fun account(action: PreviewAction): GmailImportPreview {
        val stage = search?.stage
        fun move(next: SearchStage) = next(search = storedSearch?.copy(stage = next))
        return when (action) {
            PreviewAction.START -> if (running) this else next(
                running = true, inbox = if (scanned) inbox else SampleNotice.entries.filterNot { it.older },
            )
            PreviewAction.PAUSE -> next(running = false)
            PreviewAction.DISCONNECT -> next(PreviewStep.ERASE)
            PreviewAction.CHOOSE_PERIOD -> if (canSearch) next(PreviewStep.PERIOD) else this
            PreviewAction.PAUSE_SEARCH -> if (stage == SearchStage.SEARCHING) move(SearchStage.PAUSED) else this
            PreviewAction.RESUME_SEARCH -> when {
                !running -> this
                stage == SearchStage.PAUSED -> move(SearchStage.SEARCHING)
                stage == SearchStage.GAP -> move(SearchStage.COMPLETE)
                else -> this
            }
            PreviewAction.FINISH_SEARCH -> if (stage == SearchStage.SEARCHING) move(SearchStage.GAP) else this
            PreviewAction.REMOVE_SEARCH -> if (stage != null) next(PreviewStep.REMOVE_SEARCH) else this
            else -> this
        }
    }

    private fun review(action: PreviewAction): GmailImportPreview {
        val notice = selected ?: return this
        return when (action) {
            PreviewAction.CANCEL -> next()
            PreviewAction.DISMISS -> next(inbox = inbox - notice, dismissed = dismissed + notice)
            PreviewAction.PASSENGER ->
                if (notice.bookable) next(step, selected = notice, passenger = !passenger) else this
            PreviewAction.PLAN -> if (canPlan) next(inbox = inbox - notice, planned = planned + notice) else this
            else -> this
        }
    }
}
