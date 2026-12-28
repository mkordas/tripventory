package io.tripventory.imports.application.mailbox

import java.io.InputStream
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

internal enum class DocumentType(val limit: Int) {
    CALENDAR(64 * 1024),
    PDF(2 * 1024 * 1024)
}

/**
 * Turns a PDF that already passed [PdfGate] into text lines. No production implementation exists: a library
 * needs its own approval and must run outside this process, without network, files or inherited secrets.
 * See docs/architecture/BOOKING_ATTACHMENTS.md.
 */
internal fun interface PdfTextReader {
    fun lines(document: ByteArray): List<String>
}

/** Carries only a generic category. Never add document content, names or a cause. */
internal class DocumentRejected(val outcome: MailOutcome) : RuntimeException(null, null, false, false)

internal class DocumentFile(val part: String, val type: DocumentType)
internal class DocumentSelection(val files: List<DocumentFile>, val failure: MailOutcome? = null, val unopened: Int = 0)
internal class DocumentRead(val outcome: MailOutcome, val notices: List<MailNotice> = emptyList())

/** Bounded, deterministic and offline. Works on bytes in memory and keeps nothing after a call returns. */
internal class BookingDocuments(
    private val template: MailboxTemplate,
    private val pdf: PdfTextReader? = null,
    private val timeoutMillis: Long = 5_000,
    workers: Int = 2
) {
    // A reader that ignores interruption keeps its slot, so stuck threads cannot pile up.
    private val slots = Semaphore(workers)

    /** Attachments carry more risk than text, so an unverified sender is not enough to open one. */
    fun eligible(meta: MailMetadata, body: InlineMail) =
        body.attachmentOrEmbedded && body.depth in 0..8 && meta.authentication == MailAuthentication.ALIGNED

    /** Decides from declared data alone. Anything not selected here is never requested. */
    fun select(parts: List<MailPart>): DocumentSelection {
        if (parts.size > MAX_PARTS) return DocumentSelection(emptyList(), MailOutcome.DOCUMENT_OVERSIZE)
        val supported = parts.mapNotNull { part -> type(part)?.let { part to it } }
        if (supported.size > MAX_FILES || supported.any { (part, type) -> part.size !in 0..type.limit } ||
            supported.sumOf { it.first.size } > MAX_TOTAL
        ) return DocumentSelection(emptyList(), MailOutcome.DOCUMENT_OVERSIZE)
        val files = supported.filter { it.second != DocumentType.PDF || pdf != null }
        return DocumentSelection(files.map { DocumentFile(it.first.id, it.second) }, unopened = supported.size - files.size)
    }

    private fun type(part: MailPart): DocumentType? {
        if (part.embedded || part.depth !in 0..8) return null
        val declared = part.contentType.lowercase().split(';').map(String::trim)
        if (declared.drop(1).any { it.startsWith("charset") && it !in charsets }) return null
        val extension = fileName.matchEntire(part.name)?.groupValues?.get(1)?.lowercase()
        return when {
            declared.first() == "application/pdf" && extension == "pdf" -> DocumentType.PDF
            declared.first() == "text/calendar" && extension == "ics" -> DocumentType.CALENDAR
            else -> null
        }
    }

    fun read(type: DocumentType, stream: InputStream, meta: MailMetadata): DocumentRead {
        // The declared size is only a claim, so the transfer is bounded again here.
        val bytes = stream.use { it.readNBytes(type.limit + 1) }
        if (bytes.size > type.limit) return DocumentRead(MailOutcome.DOCUMENT_OVERSIZE)
        // Parsing normally takes milliseconds, so a full wait means stuck readers. Count the file as unread
        // rather than holding up the rest of this mailbox, or the shared queue, behind them.
        if (!slots.tryAcquire()) return DocumentRead(MailOutcome.DOCUMENT_TIMEOUT)
        // Publish the slot release before completing a normal/failed parse, so a sequential
        // caller cannot observe a temporarily occupied slot after its previous read returned.
        val released = AtomicBoolean(false)
        fun releaseOnce() {
            if (released.compareAndSet(false, true)) slots.release()
        }
        val task = FutureTask {
            try {
                parse(type, bytes, meta)
            } finally {
                releaseOnce()
            }
        }
        try {
            Thread.ofPlatform().daemon().name("booking-document").start {
                try {
                    task.run()
                } finally {
                    // Covers cancellation before the callable ever starts.
                    releaseOnce()
                }
            }
        } catch (failure: Throwable) {
            releaseOnce()
            throw failure
        }
        return try {
            DocumentRead(MailOutcome.DOCUMENT_PROPOSED, task.get(timeoutMillis, TimeUnit.MILLISECONDS))
        } catch (_: TimeoutException) {
            task.cancel(true)
            DocumentRead(MailOutcome.DOCUMENT_TIMEOUT)
        } catch (failure: ExecutionException) {
            // Parser errors may quote the document. Keep the category and drop the rest.
            DocumentRead((failure.cause as? DocumentRejected)?.outcome ?: MailOutcome.DOCUMENT_UNSUPPORTED)
        }
    }

    private fun parse(type: DocumentType, bytes: ByteArray, meta: MailMetadata): List<MailNotice> {
        val notices = when (type) {
            DocumentType.CALENDAR -> CalendarDocument.events(bytes).map { event ->
                template.notice(meta, event.text)?.takeIf(event::agrees) ?: throw unsupported()
            }
            DocumentType.PDF -> {
                PdfGate.check(bytes)
                val lines = checkNotNull(pdf).lines(bytes)
                if (lines.size > MAX_LEGS) throw DocumentRejected(MailOutcome.DOCUMENT_OVERSIZE)
                lines.map { template.notice(meta, it) ?: throw unsupported() }
            }
        }
        return notices.ifEmpty { throw unsupported() }
    }

    /** One review item per leg. Exact copies collapse; anything contradictory loses its segment identity. */
    fun combine(id: String, selection: DocumentSelection, reads: List<DocumentRead>): MailRecord {
        val failures = reads.map { it.outcome }.filter { it != MailOutcome.DOCUMENT_PROPOSED } +
            List(selection.unopened) { MailOutcome.DOCUMENT_UNSUPPORTED } + listOfNotNull(selection.failure)
        val notices = reads.flatMap { it.notices }.distinctBy { it.content() }
        val rejected = when {
            notices.size > MAX_LEGS -> MailOutcome.DOCUMENT_OVERSIZE
            // A whole-booking cancellation next to other legs does not say which came last.
            notices.size > 1 && notices.any { it.suggestion.wholeBooking } -> MailOutcome.DOCUMENT_UNSUPPORTED
            notices.isEmpty() -> failures.maxOrNull() ?: MailOutcome.UNSUPPORTED
            else -> null
        }
        if (rejected != null) return MailRecord(id, MailExtraction(rejected))
        val legs = notices.map { notice ->
            val unclear = notices.any { it !== notice && it.conflicts(notice) }
            MailNotice(
                notice.suggestion.copy(attachment = true, unread = failures.size),
                notice.reference, notice.segment.takeUnless { unclear }, notice.replaces.takeUnless { unclear },
                notice.order, notice.group
            )
        }
        return MailRecord(id, MailExtraction(MailOutcome.DOCUMENT_PROPOSED, legs.first()), legs.drop(1))
    }

    private fun MailNotice.content() = listOf(suggestion, reference, segment, replaces, order, group)

    /** The same leg twice, or one booking whose segments cannot be told apart. */
    private fun MailNotice.conflicts(other: MailNotice): Boolean {
        if (suggestion.leg != null && suggestion.leg == other.suggestion.leg) return true
        if (reference != other.reference) return false
        // A replaced segment also counts, whether two changes compete for it or its old version is listed too.
        val mine = setOf(segment, replaces ?: segment)
        val theirs = setOf(other.segment, other.replaces ?: other.segment)
        return null in mine || null in theirs || mine.any { it in theirs }
    }

    companion object {
        /** Raise when the disclosed access changes. Earlier opt-ins then stop applying. */
        const val CONSENT = 1
        const val MAX_PARTS = 50
        const val MAX_FILES = 4
        const val MAX_LEGS = 8
        const val MAX_TOTAL = 4L * 1024 * 1024
        /** Lease time needed to fetch, wait for and parse one file. */
        const val FILE_SECONDS = 20L
        private val charsets = setOf("charset=utf-8", "charset=\"utf-8\"", "charset=us-ascii", "charset=\"us-ascii\"")
        private val fileName = Regex("""[^/\\\p{Cc}\p{Cf}]{1,116}\.(pdf|ics)""", RegexOption.IGNORE_CASE)
        internal fun unsupported() = DocumentRejected(MailOutcome.DOCUMENT_UNSUPPORTED)
    }
}
