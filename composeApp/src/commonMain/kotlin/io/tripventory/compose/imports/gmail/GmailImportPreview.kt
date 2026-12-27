package io.tripventory.compose.imports.gmail

import io.tripventory.shared.domain.ActivityStatus

/** A closed simulation of the connector-private review queue. Never a source for ordinary imports. */
internal enum class SampleNotice(
    val flight: String,
    val departure: String,
    val route: String = "WAW → LIS",
    val attachment: Boolean = false,
) {
    BOOKING("ZZ 105", "2027-03-16"),
    POSSIBLE_MATCH("ZZ 105", "2027-03-16"),
    REBOOKING("ZZ 207", "2027-03-18"),
    CANCELLATION("ZZ 105", "2027-03-16"),
    ATTACHED_OUTBOUND("ZZ 311", "2027-04-02", attachment = true),
    ATTACHED_RETURN("ZZ 312", "2027-04-09", "LIS → WAW", attachment = true);

    /** Changes, cancellations and possible matches are for comparison only. */
    val plannable: Boolean get() = this == BOOKING || attachment
}

internal enum class PreviewStep { OFF, CONSENT, DENIED, ACCOUNT, REVIEW, ATTACHMENTS, ERASE, ERASED }

internal enum class PreviewAction {
    OPEN, DENY, ALLOW, START, PAUSE, DISCONNECT, CANCEL, ERASE, PASSENGER, PLAN, DISMISS, CLOSE,
    ATTACHMENTS, ATTACHMENTS_ALLOW, ATTACHMENTS_STOP
}

/**
 * No provider, storage, timer, transport or travel mutation capability. Each sample represents
 * a distinct immutable notice ID, even when the displayed fields match. A pause keeps the
 * queue. Resuming must never replay disposed notices or infer acceptance from a later change.
 * Attachments need their own opt-in. Stopping erases their unreviewed notices for good.
 */
internal class GmailImportPreview private constructor(
    val step: PreviewStep,
    val running: Boolean = false,
    val scanned: Boolean = false,
    val inbox: List<SampleNotice> = emptyList(),
    val selected: SampleNotice? = null,
    val passenger: Boolean = false,
    val plans: List<SampleNotice> = emptyList(),
    val attachments: Boolean = false,
    val unread: Boolean = false,
    private val attachmentsChecked: Boolean = false,
) {
    constructor() : this(PreviewStep.OFF)

    val planned: SampleNotice? get() = plans.lastOrNull()
    val receipt: ActivityStatus? get() = planned?.let { ActivityStatus.PLANNED }
    val canPlan: Boolean get() = step == PreviewStep.REVIEW && passenger &&
        selected?.plannable == true && selected in inbox && selected !in plans

    private fun with(
        step: PreviewStep,
        running: Boolean = this.running,
        inbox: List<SampleNotice> = this.inbox,
        selected: SampleNotice? = null,
        passenger: Boolean = false,
        plans: List<SampleNotice> = this.plans,
        attachments: Boolean = this.attachments,
        unread: Boolean = this.unread,
    ): GmailImportPreview {
        // The sample emails with files are checked once, on the first active sync after the opt-in.
        val check = running && attachments && !attachmentsChecked
        return GmailImportPreview(
            step, running, scanned || running,
            if (check) inbox + SampleNotice.entries.filter { it.attachment } else inbox,
            selected, passenger, plans, attachments, unread || check, attachmentsChecked || check,
        )
    }

    fun review(notice: SampleNotice): GmailImportPreview =
        if (step == PreviewStep.ACCOUNT && notice in inbox) with(PreviewStep.REVIEW, selected = notice) else this

    fun act(action: PreviewAction): GmailImportPreview {
        if (action == PreviewAction.CLOSE) return GmailImportPreview()
        return when (step) {
            PreviewStep.OFF, PreviewStep.DENIED, PreviewStep.ERASED ->
                if (action == PreviewAction.OPEN) GmailImportPreview(PreviewStep.CONSENT) else this
            PreviewStep.CONSENT -> when (action) {
                PreviewAction.DENY -> GmailImportPreview(PreviewStep.DENIED)
                PreviewAction.ALLOW -> with(PreviewStep.ACCOUNT)
                else -> this
            }
            PreviewStep.ACCOUNT -> when (action) {
                PreviewAction.START -> if (running) this else with(
                    PreviewStep.ACCOUNT, running = true,
                    inbox = if (scanned) inbox else SampleNotice.entries.filterNot { it.attachment },
                )
                PreviewAction.PAUSE -> with(PreviewStep.ACCOUNT, running = false)
                PreviewAction.DISCONNECT -> with(PreviewStep.ERASE)
                PreviewAction.ATTACHMENTS -> if (attachments) this else with(PreviewStep.ATTACHMENTS)
                PreviewAction.ATTACHMENTS_STOP -> if (attachments) with(
                    PreviewStep.ACCOUNT, inbox = inbox.filterNot { it.attachment }, attachments = false, unread = false,
                ) else this
                else -> this
            }
            PreviewStep.ATTACHMENTS -> when (action) {
                PreviewAction.ATTACHMENTS_ALLOW -> with(PreviewStep.ACCOUNT, attachments = true)
                PreviewAction.CANCEL -> with(PreviewStep.ACCOUNT)
                else -> this
            }
            PreviewStep.ERASE -> when (action) {
                PreviewAction.CANCEL -> with(PreviewStep.ACCOUNT)
                PreviewAction.ERASE -> GmailImportPreview(PreviewStep.ERASED)
                else -> this
            }
            PreviewStep.REVIEW -> when (action) {
                PreviewAction.CANCEL -> with(PreviewStep.ACCOUNT)
                PreviewAction.DISMISS -> with(PreviewStep.ACCOUNT, inbox = inbox.filterNot { it == selected })
                PreviewAction.PASSENGER -> if (selected?.plannable == true) {
                    with(step, selected = selected, passenger = !passenger)
                } else this
                PreviewAction.PLAN -> if (canPlan) with(
                    PreviewStep.ACCOUNT, inbox = inbox.filterNot { it == selected }, plans = plans + listOfNotNull(selected),
                ) else this
                else -> this
            }
        }
    }
}
