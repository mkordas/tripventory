package io.tripventory.imports.application.mailbox

import java.util.UUID

internal const val DAY = 86_400L
internal enum class ScanPhase { BASELINE, CATCH_UP, INCREMENTAL }
internal enum class SyncResult { PAUSED, PARTIAL, COMPLETE, BACKOFF, STALLED, RECONNECT_REQUIRED, UNAVAILABLE }

internal data class MailScan(
    val started: Long,
    val from: Long,
    val until: Long,
    val low: String,
    val phase: ScanPhase,
    val high: String? = null,
    val version: Int = MailboxTemplate.VERSION,
    val historyPage: String? = null,
    val searchPage: String? = null,
    val sliceStart: Long = from,
    val width: Long = until - from,
    val restarts: Int = 0,
    val historyWitness: String? = null,
    val partialWitness: String? = null,
    val recentHistory: List<String> = emptyList(),
    val emptyHistory: Int = 0,
    val emptySearch: Int = 0,
    val recentPages: List<String> = emptyList(),
    val lastEvent: String = low
) {
    fun window() = ReceiptWindow(sliceStart, minOf(until, sliceStart + width), version)
}

internal data class MailboxState(
    val credentialVersion: Long,
    val generation: Long = 0,
    val lease: UUID? = null,
    val deadline: Long = 0,
    val result: SyncResult = SyncResult.PAUSED,
    val checkpoint: String? = null,
    val scan: MailScan? = null,
    val gap: Boolean = false,
    val retries: Int = 0,
    val pagesAttempted: Int = 0,
    val nextRun: Long = 0,
    val lastComplete: Long? = null,
    val expires: Long,
    /** Version of the separate attachment opt-in. Null or outdated means attachments stay closed. */
    val attachments: Int? = null
)

internal class MailPermit(
    val owner: MailboxOwner, val generation: Long, val credentialVersion: Long,
    val lease: UUID, val deadline: Long
)

/** [more] holds further legs of the same message. Each becomes its own review item. */
internal class MailRecord(val id: String, val extraction: MailExtraction, val more: List<MailNotice> = emptyList())

/** All operations except provider I/O run inside a short owner-locked transaction. */
internal interface MailboxTransaction {
    val now: Long
    var state: MailboxState
    fun witness(parts: List<String>): String
    fun seen(ids: Set<String>): Set<String>
    fun record(record: MailRecord)
    fun review(): List<MailReview>
    fun dismiss(id: UUID): Boolean
    /** Emails whose attachments could not be read at all. A partly read one says so on its own items. */
    fun unreadDocuments(): Int
    /**
     * Erases everything read from attachments. The message itself stays marked as checked, exactly as
     * ordinary sync would have left it, so a later opt-in cannot bring anything back.
     */
    fun eraseDocuments()
    fun purge()
}

internal interface MailboxStore {
    fun register(user: UUID, credentialVersion: Long): MailboxOwner?
    fun <T> locked(owner: MailboxOwner, action: MailboxTransaction.() -> T): T?
    fun expire()
}
