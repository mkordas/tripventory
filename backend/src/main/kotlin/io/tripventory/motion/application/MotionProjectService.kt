package io.tripventory.motion.application

import io.tripventory.common.ConflictException
import io.tripventory.common.InvalidDocumentException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.motion.infrastructure.jdbc.JdbcMotionProjectRepository
import io.tripventory.motion.infrastructure.jdbc.MotionProjectRecord
import io.tripventory.motion.infrastructure.jdbc.MotionRevisionRecord
import io.tripventory.shared.api.MotionProjectRevisionDto
import io.tripventory.shared.api.MotionProjectSummaryDto
import io.tripventory.shared.api.MotionProjectsResponseDto
import io.tripventory.shared.api.MotionRevisionStatus
import io.tripventory.shared.api.MotionScriptErrorDto
import io.tripventory.shared.api.MotionScriptValidationDto
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionProjectManifest
import io.tripventory.shared.domain.motion.MotionProjectRules
import io.tripventory.shared.domain.motion.MotionProjectScript
import io.tripventory.shared.domain.motion.MotionProjectScriptResult
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Private Motion projects with immutable revisions (TV-513).
 *
 * The facts are resolved in their own coherent read before the short write transaction. If travel data changes in
 * between, the revision is stored with the facts its owner approved, and every read compares them with the account again.
 */
@Service
class MotionProjectService(
    private val repository: JdbcMotionProjectRepository,
    private val facts: MotionExportFactsService,
    private val lock: UserTimelineLock,
    private val transactions: TransactionTemplate,
    @Value("\${tripventory.motion.projects.max-per-user:50}") private val maxProjects: Int,
    @Value("\${tripventory.motion.projects.max-revisions:100}") private val maxRevisions: Int,
    @Value("\${tripventory.motion.projects.max-bytes-per-user:16777216}") private val maxBytes: Long,
) {
    private val clock: Clock = Clock.systemUTC()

    fun list(ownerId: UUID) = MotionProjectsResponseDto(
        repository.list(ownerId).map {
            MotionProjectSummaryDto(
                projectId = it.project.id.toString(), currentRevision = it.project.currentRevision,
                createdAt = it.project.createdAt.toString(), updatedAt = it.project.updatedAt.toString(),
                schemaVersion = it.schemaVersion, format = it.format, locale = it.locale, year = it.year,
            )
        },
    )

    /** [revision] null reads the current one. */
    fun read(ownerId: UUID, projectId: UUID, revision: Int? = null): MotionProjectRevisionDto {
        val (project, stored) = repository.revision(ownerId, projectId, revision) ?: throw missing()
        return view(ownerId, project, stored)
    }

    fun validate(ownerId: UUID, script: String, approvedFactsHash: String): MotionScriptValidationDto = try {
        MotionScriptValidationDto(valid = true, scriptHash = authorize(ownerId, script, approvedFactsHash).first.hash)
    } catch (invalid: InvalidDocumentException) {
        MotionScriptValidationDto(valid = false, errors = invalid.errors.map { MotionScriptErrorDto(it.path, it.code) })
    }

    fun create(ownerId: UUID, requestId: UUID, script: String, approvedFactsHash: String): MotionProjectRevisionDto {
        val hash = parse(script).hash
        replayedCreate(ownerId, requestId, hash, approvedFactsHash)?.let { return read(ownerId, it) }
        val (checked, resolved) = authorize(ownerId, script, approvedFactsHash)
        val first = record(UUID.randomUUID(), 1, checked, resolved)
        val projectId = locked(ownerId) {
            replayedCreate(ownerId, requestId, hash, approvedFactsHash) ?: run {
                val use = repository.storageUse(ownerId)
                if (use.projects >= maxProjects) throw quota("You can keep $maxProjects Motion projects. Delete one first.")
                requireSpace(use.bytes, first)
                repository.insertProject(ownerId, requestId, first)
                first.projectId
            }
        }
        return read(ownerId, projectId)
    }

    fun revise(ownerId: UUID, projectId: UUID, expectedRevision: Int, script: String, approvedFactsHash: String): MotionProjectRevisionDto {
        // Ownership first: a foreign project must not reveal itself through a different error.
        val project = repository.project(ownerId, projectId) ?: throw missing()
        val hash = parse(script).hash
        if (alreadySaved(ownerId, projectId, expectedRevision, hash, approvedFactsHash)) return read(ownerId, projectId)
        if (project.currentRevision != expectedRevision) throw stale()
        val (checked, resolved) = authorize(ownerId, script, approvedFactsHash)
        val next = record(projectId, expectedRevision + 1, checked, resolved)
        locked(ownerId) {
            val current = repository.project(ownerId, projectId) ?: throw missing()
            if (!alreadySaved(ownerId, projectId, expectedRevision, hash, approvedFactsHash)) {
                if (current.currentRevision != expectedRevision) throw stale()
                if (next.revision > maxRevisions) throw quota("A Motion project can have $maxRevisions revisions. Start a new project.")
                requireSpace(repository.storageUse(ownerId).bytes, next)
                if (!repository.appendRevision(ownerId, expectedRevision, next)) throw stale()
            }
        }
        return read(ownerId, projectId)
    }

    fun delete(ownerId: UUID, projectId: UUID) {
        if (!locked(ownerId) { repository.delete(ownerId, projectId) }) throw missing()
    }

    /** A lost response is safe to retry: the same request id with the same content is the same project. */
    private fun replayedCreate(ownerId: UUID, requestId: UUID, scriptHash: String, approvedFactsHash: String): UUID? {
        val project = repository.projectForRequest(ownerId, requestId) ?: return null
        val first = repository.revision(ownerId, project.id, 1)?.second
        if (first?.scriptHash != scriptHash || first.approvedFactsHash != approvedFactsHash) {
            throw ConflictException("This request id was already used for another script.", "motion_request_reused")
        }
        return project.id
    }

    /** True for a repeated save and for a save that changes nothing, so neither creates a second identical revision. */
    private fun alreadySaved(ownerId: UUID, projectId: UUID, expectedRevision: Int, scriptHash: String, approvedFactsHash: String): Boolean {
        val latest = repository.revision(ownerId, projectId, null)?.second ?: return false
        return (latest.revision == expectedRevision || latest.revision == expectedRevision + 1) &&
            latest.scriptHash == scriptHash && latest.approvedFactsHash == approvedFactsHash
    }

    /** The script itself selects the period and locale; the server resolves the facts and compares the approval. */
    private fun authorize(ownerId: UUID, script: String, approvedFactsHash: String): Pair<MotionProjectScript, MotionExportFacts> {
        val selector = parse(script)
        val resolved = facts.requireConfirmed(
            ownerId, selector.year, selector.locale, approvedFactsHash, emptySet(),
            selector.context.kind.name, selector.context.ref,
        )
        return valid(MotionProjectRules.check(script, resolved.snapshot)) to resolved
    }

    private fun parse(script: String) = valid(MotionProjectRules.check(script))

    private fun valid(result: MotionProjectScriptResult): MotionProjectScript = when (result) {
        is MotionProjectScriptResult.Valid -> result.script
        is MotionProjectScriptResult.Invalid -> throw InvalidDocumentException(
            "The Motion script is not valid.",
            // Path and code only: details can repeat parts of the submitted script.
            result.errors.map { InvalidDocumentException.Issue(it.path, it.code.name) },
        )
    }

    private fun record(projectId: UUID, revision: Int, script: MotionProjectScript, resolved: MotionExportFacts): MotionRevisionRecord =
        MotionRevisionRecord(
            projectId = projectId, revision = revision, schemaVersion = script.schemaVersion, format = script.format.name,
            locale = script.locale, year = script.year, script = script.canonicalJson, scriptHash = script.hash,
            facts = MotionFactValidator.canonicalJson(resolved.snapshot), factsHash = MotionFactValidator.hash(resolved.snapshot),
            approvedFactsHash = resolved.privacySnapshotHash, timeZonePolicy = resolved.timeZonePolicy,
            rulesVersion = resolved.rulesVersion, catalogueVersion = resolved.catalogueVersion,
            createdAt = clock.instant().truncatedTo(ChronoUnit.MILLIS),
        )

    private fun view(ownerId: UUID, project: MotionProjectRecord, stored: MotionRevisionRecord): MotionProjectRevisionDto {
        val status = if (stored.revision != project.currentRevision) MotionRevisionStatus.SUPERSEDED else currentStatus(ownerId, stored)
        return MotionProjectRevisionDto(
            projectId = project.id.toString(), revision = stored.revision, currentRevision = project.currentRevision, status = status,
            createdAt = stored.createdAt.toString(), script = stored.script, scriptHash = stored.scriptHash,
            facts = stored.facts, factsHash = stored.factsHash, approvedFactsHash = stored.approvedFactsHash,
            timeZonePolicy = stored.timeZonePolicy, rulesVersion = stored.rulesVersion, catalogueVersion = stored.catalogueVersion,
            manifestHash = if (status != MotionRevisionStatus.CURRENT) null else MotionProjectManifest.hash(
                project.id.toString(), stored.revision, stored.scriptHash, stored.factsHash, stored.approvedFactsHash, stored.timeZonePolicy,
                stored.rulesVersion, stored.catalogueVersion, MotionFormat.valueOf(stored.format),
            ),
        )
    }

    private fun currentStatus(ownerId: UUID, stored: MotionRevisionRecord): MotionRevisionStatus {
        val storedContext = (MotionProjectRules.check(stored.script) as? MotionProjectScriptResult.Valid)?.script?.context
        val now = facts.preview(ownerId, stored.year, stored.locale, storedContext?.kind?.name, storedContext?.ref)
        // Manifest eligibility depends on the pinned contract as well as today's fact values.
        if (now.catalogueVersion != stored.catalogueVersion) return MotionRevisionStatus.FACTS_CHANGED
        if (now.rulesVersion != stored.rulesVersion || now.timeZonePolicy != stored.timeZonePolicy) return MotionRevisionStatus.RULES_CHANGED
        if (now.privacySnapshotHash != stored.approvedFactsHash) return MotionRevisionStatus.FACTS_CHANGED
        val checked = MotionProjectRules.check(stored.script, now.snapshot) as? MotionProjectScriptResult.Valid
        return if (checked?.script?.hash == stored.scriptHash) MotionRevisionStatus.CURRENT else MotionRevisionStatus.RULES_CHANGED
    }

    private fun requireSpace(usedBytes: Long, next: MotionRevisionRecord) {
        if (usedBytes + next.contentBytes > maxBytes) throw quota("Motion project storage is full. Delete a project first.")
    }

    /** The user lock also orders these writes with account erasure and with deletion of the same project. */
    private fun <T : Any> locked(ownerId: UUID, action: () -> T): T = transactions.execute {
        lock.lock(ownerId)
        action()
    }!!

    private fun missing() = NotFoundException("Motion project was not found")
    private fun stale() = ConflictException("The project has a newer revision. Load it before saving.", "motion_revision_stale")
    private fun quota(message: String) = ConflictException(message, "motion_quota_reached")
}
