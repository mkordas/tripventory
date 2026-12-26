package io.tripventory.compose.imports.gmail

import io.tripventory.shared.domain.ActivityStatus

/** A closed simulation of the connector-private review queue. Never a source for ordinary imports. */
internal enum class SampleNotice(val flight: String, val departure: String) {
    BOOKING("ZZ 105", "2027-03-16"),
    POSSIBLE_MATCH("ZZ 105", "2027-03-16"),
    REBOOKING("ZZ 207", "2027-03-18"),
    CANCELLATION("ZZ 105", "2027-03-16"),
}

internal enum class PreviewStep { OFF, CONSENT, DENIED, ACCOUNT, REVIEW, ERASE, ERASED }

internal enum class PreviewAction {
    OPEN, DENY, ALLOW, START, PAUSE, DISCONNECT, CANCEL, ERASE, PASSENGER, PLAN, DISMISS, CLOSE
}

/**
 * No provider, storage, timer, transport or travel mutation capability. Each sample represents
 * a distinct immutable notice ID, even when the displayed fields match. A pause keeps the
 * queue. Resuming must never replay disposed notices or infer acceptance from a later change.
 */
internal class GmailImportPreview private constructor(
    val step: PreviewStep,
    val running: Boolean = false,
    val scanned: Boolean = false,
    val inbox: List<SampleNotice> = emptyList(),
    val selected: SampleNotice? = null,
    val passenger: Boolean = false,
    val planned: SampleNotice? = null,
) {
    constructor() : this(PreviewStep.OFF)

    val receipt: ActivityStatus? get() = planned?.let { ActivityStatus.PLANNED }
    val canPlan: Boolean get() = step == PreviewStep.REVIEW && passenger &&
        selected == SampleNotice.BOOKING && selected in inbox && planned == null

    fun review(notice: SampleNotice): GmailImportPreview =
        if (step == PreviewStep.ACCOUNT && notice in inbox) {
            GmailImportPreview(PreviewStep.REVIEW, running, scanned, inbox, notice, planned = planned)
        } else this

    fun act(action: PreviewAction): GmailImportPreview {
        fun account(
            active: Boolean = running,
            rows: List<SampleNotice> = inbox,
            plan: SampleNotice? = planned,
        ) = GmailImportPreview(PreviewStep.ACCOUNT, active, scanned || active, rows, planned = plan)

        if (action == PreviewAction.CLOSE) return GmailImportPreview()
        return when (step) {
            PreviewStep.OFF, PreviewStep.DENIED, PreviewStep.ERASED ->
                if (action == PreviewAction.OPEN) GmailImportPreview(PreviewStep.CONSENT) else this
            PreviewStep.CONSENT -> when (action) {
                PreviewAction.DENY -> GmailImportPreview(PreviewStep.DENIED)
                PreviewAction.ALLOW -> account()
                else -> this
            }
            PreviewStep.ACCOUNT -> when (action) {
                PreviewAction.START -> if (running) this else account(
                    active = true,
                    rows = if (scanned) inbox else SampleNotice.entries.toList(),
                )
                PreviewAction.PAUSE -> account(active = false)
                PreviewAction.DISCONNECT -> GmailImportPreview(
                    PreviewStep.ERASE, running, scanned, inbox, planned = planned,
                )
                else -> this
            }
            PreviewStep.ERASE -> when (action) {
                PreviewAction.CANCEL -> account()
                PreviewAction.ERASE -> GmailImportPreview(PreviewStep.ERASED)
                else -> this
            }
            PreviewStep.REVIEW -> when (action) {
                PreviewAction.CANCEL -> account()
                PreviewAction.DISMISS -> account(rows = inbox.filterNot { it == selected })
                PreviewAction.PASSENGER -> if (selected == SampleNotice.BOOKING) {
                    GmailImportPreview(step, running, scanned, inbox, selected, !passenger, planned)
                } else this
                PreviewAction.PLAN -> if (canPlan) {
                    account(rows = inbox.filterNot { it == selected }, plan = selected)
                } else this
                else -> this
            }
        }
    }
}
