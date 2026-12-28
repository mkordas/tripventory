package io.tripventory.imports.application.mailbox

import java.io.InputStream
import java.util.UUID

/** An already-authorized connection. No sign-in, token, URL, attachment or arbitrary search API. */
internal data class MailboxOwner(val user: UUID, val connection: UUID)

internal class ReceiptWindow(val from: Long, val until: Long, val templateVersion: Int) {
    // Conservative search overlap. The worker checks exact internal receipt time again.
    val afterSeconds = from - 1
    val beforeSeconds = until + 1
}

internal class MailPage<T>(val items: List<T>, val next: String? = null)
internal enum class MailEvent { ADDED, LABEL_ADDED, LABEL_REMOVED, DELETED }
internal class MailChange(val watermark: String, val id: String, val event: MailEvent)
internal enum class MailAuthentication { ALIGNED, UNKNOWN, FAILED }

/** Authentication is provider evidence only. Never infer it from message-supplied headers. */
internal class MailMetadata(
    val receivedSecond: Long,
    val from: String,
    val currentQueryMatch: Boolean,
    val spamOrTrash: Boolean,
    val forwarded: Boolean,
    val authentication: MailAuthentication,
    val revision: String
)

internal class InlineMail(
    val contentType: String,
    val depth: Int,
    val attachmentOrEmbedded: Boolean,
    val decoded: InputStream
)

/**
 * All methods are bound to [connection]. Adapters must bound responses before decoding, enforce
 * the deadline, and abort a body read if revision or eligibility changes. Null means gone.
 * Search lists only supported notices, excluding spam/trash. History is chronological.
 */
internal interface MailboxPort {
    val connection: UUID
    fun watermark(deadline: Long): String
    fun search(window: ReceiptWindow, token: String?, limit: Int, deadline: Long): MailPage<String>
    fun history(after: String, token: String?, limit: Int, deadline: Long): MailPage<MailChange>
    fun metadata(id: String, window: ReceiptWindow, deadline: Long): MailMetadata?
    fun inline(id: String, revision: String, deadline: Long): InlineMail?
    fun cancelOutstanding()
}

/** One leaf part as declared by the provider. Everything here is untrusted, transient and never logged. */
internal class MailPart(
    val id: String,
    val contentType: String,
    val name: String,
    val size: Long,
    val depth: Int,
    /** Inside a forwarded or embedded message. Never opened. */
    val embedded: Boolean = false
)

/**
 * Optional capability, off by default. A plain [MailboxPort] cannot list or open attachments, so the
 * initial release has no path to them. Both calls bind to the message revision; null means gone.
 * [open] must stop the transfer after [limit] bytes and enforce the deadline.
 */
internal interface AttachmentPort : MailboxPort {
    fun parts(id: String, revision: String, deadline: Long): List<MailPart>?
    fun open(id: String, revision: String, part: String, limit: Int, deadline: Long): InputStream?
}

internal sealed class MailFailure : RuntimeException() {
    class Revoked : MailFailure()
    class ExpiredHistory : MailFailure()
    class InvalidPage : MailFailure()
    class Temporary(val retryAfterSeconds: Long = 0) : MailFailure()
}
