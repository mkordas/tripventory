package io.tripventory.motion.application.authoring

import io.tripventory.shared.domain.motion.MotionAssetKind
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringDraftRevision
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringLimits
import java.util.UUID
import java.util.Collections

/**
 * Server-managed registry of independently approved editorial claim references (OD-12/13/46).
 *
 * External authoring tools may only reference claims already present here; they can never approve claims.
 */
fun interface ApprovedClaimRegistry {
    fun approvedClaimIds(): Set<String>
}

/** Server-managed registry of approved local catalogue asset references. */
fun interface ApprovedAssetRegistry {
    fun approvedAssets(): Map<String, MotionAssetKind>
}

data class StoredAuthoringDraft(
    val draftId: String,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val revisions: List<MotionAuthoringDraftRevision>,
) {
    val latest: MotionAuthoringDraftRevision get() = revisions.last()
}

sealed interface DraftCreateOutcome {
    data class Created(val revision: MotionAuthoringDraftRevision) : DraftCreateOutcome
    data class IdempotentReplay(val revision: MotionAuthoringDraftRevision) : DraftCreateOutcome
    data object IdempotencyConflict : DraftCreateOutcome
    data object LimitExceeded : DraftCreateOutcome
}

sealed interface DraftAppendOutcome {
    data class Appended(val revision: MotionAuthoringDraftRevision) : DraftAppendOutcome
    data object NotFound : DraftAppendOutcome
    data object RevisionConflict : DraftAppendOutcome
    data object LimitExceeded : DraftAppendOutcome
}

/** Bounded immutable draft revision store scoped by product-owner account ID. */
interface MotionAuthoringDraftStore {
    fun create(
        ownerId: UUID,
        draftId: String,
        initial: MotionAuthoringDraftRevision,
        idempotencyKey: String?,
        idempotencyFingerprint: String?,
    ): DraftCreateOutcome

    fun appendRevision(
        ownerId: UUID,
        draftId: String,
        expectedRevision: Int,
        expectedScriptHash: String?,
        next: MotionAuthoringDraftRevision,
    ): DraftAppendOutcome

    fun findDraft(ownerId: UUID, draftId: String): StoredAuthoringDraft?
}

/** Thread-safe bounded in-memory draft store for deterministic provider-free authoring operations. */
class InMemoryMotionAuthoringDraftStore(
    private val maxDraftsPerOwner: Int = MotionAuthoringLimits.MAX_DRAFTS_PER_OWNER,
    private val maxRevisionsPerDraft: Int = MotionAuthoringLimits.MAX_REVISIONS_PER_DRAFT,
) : MotionAuthoringDraftStore {
    private data class IdempotencyRecord(val fingerprint: String, val draftId: String)

    private val lock = Any()
    private val draftsByOwner = LinkedHashMap<UUID, LinkedHashMap<String, StoredAuthoringDraft>>()
    private val idempotencyByOwner = LinkedHashMap<UUID, LinkedHashMap<String, IdempotencyRecord>>()

    override fun create(
        ownerId: UUID,
        draftId: String,
        initial: MotionAuthoringDraftRevision,
        idempotencyKey: String?,
        idempotencyFingerprint: String?,
    ): DraftCreateOutcome = synchronized(lock) {
        val ownerDrafts = draftsByOwner.getOrPut(ownerId) { LinkedHashMap() }
        val ownerKeys = idempotencyByOwner.getOrPut(ownerId) { LinkedHashMap() }
        if (idempotencyKey != null && idempotencyFingerprint != null) {
            val existing = ownerKeys[idempotencyKey]
            if (existing != null) {
                if (existing.fingerprint != idempotencyFingerprint) return DraftCreateOutcome.IdempotencyConflict
                val stored = ownerDrafts[existing.draftId] ?: return DraftCreateOutcome.IdempotencyConflict
                return DraftCreateOutcome.IdempotentReplay(stored.revisions.first())
            }
        }
        if (ownerDrafts.size >= maxDraftsPerOwner) return DraftCreateOutcome.LimitExceeded
        val frozen = initial.immutableCopy()
        val stored = StoredAuthoringDraft(
            draftId = draftId,
            createdAtEpochMillis = frozen.createdAtEpochMillis,
            updatedAtEpochMillis = frozen.createdAtEpochMillis,
            revisions = Collections.unmodifiableList(listOf(frozen)),
        )
        ownerDrafts[draftId] = stored
        if (idempotencyKey != null && idempotencyFingerprint != null) {
            ownerKeys[idempotencyKey] = IdempotencyRecord(idempotencyFingerprint, draftId)
        }
        DraftCreateOutcome.Created(frozen)
    }

    override fun appendRevision(
        ownerId: UUID,
        draftId: String,
        expectedRevision: Int,
        expectedScriptHash: String?,
        next: MotionAuthoringDraftRevision,
    ): DraftAppendOutcome = synchronized(lock) {
        val ownerDrafts = draftsByOwner[ownerId] ?: return DraftAppendOutcome.NotFound
        val current = ownerDrafts[draftId] ?: return DraftAppendOutcome.NotFound
        val latest = current.latest
        if (latest.revision != expectedRevision) return DraftAppendOutcome.RevisionConflict
        if (expectedScriptHash != null && latest.scriptHash != expectedScriptHash) return DraftAppendOutcome.RevisionConflict
        if (current.revisions.size >= maxRevisionsPerDraft) return DraftAppendOutcome.LimitExceeded
        val frozen = next.immutableCopy()
        val updated = current.copy(
            updatedAtEpochMillis = frozen.createdAtEpochMillis,
            revisions = Collections.unmodifiableList(current.revisions + frozen),
        )
        ownerDrafts[draftId] = updated
        DraftAppendOutcome.Appended(frozen)
    }

    override fun findDraft(ownerId: UUID, draftId: String): StoredAuthoringDraft? = synchronized(lock) {
        draftsByOwner[ownerId]?.get(draftId)
    }
}

/** Kotlin's read-only interfaces do not prevent JVM callers from downcasting mutable collections. */
private fun MotionAuthoringDraftRevision.immutableCopy() = copy(
    factSubjects = Collections.unmodifiableSet(LinkedHashSet(factSubjects)),
    resolvedFactIds = Collections.unmodifiableSet(LinkedHashSet(resolvedFactIds)),
    claimRefs = Collections.unmodifiableList(ArrayList(claimRefs)),
    doctorReport = doctorReport.copy(
        coverage = Collections.unmodifiableList(ArrayList(doctorReport.coverage)),
        findings = Collections.unmodifiableList(doctorReport.findings.map { finding ->
            finding.copy(parameters = Collections.unmodifiableMap(LinkedHashMap(finding.parameters)))
        }),
    ),
)
