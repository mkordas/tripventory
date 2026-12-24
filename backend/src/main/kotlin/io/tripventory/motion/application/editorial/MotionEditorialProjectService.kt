@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package io.tripventory.motion.application.editorial

import io.tripventory.common.ConflictException
import io.tripventory.common.ForbiddenException
import io.tripventory.common.InvalidDocumentException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.motion.api.MotionEditorialExcludedFactDto
import io.tripventory.motion.api.MotionEditorialFactAttributionDto
import io.tripventory.motion.api.MotionEditorialFactsResponseDto
import io.tripventory.motion.api.MotionEditorialProjectRevisionDto
import io.tripventory.motion.api.MotionEditorialProjectSummaryDto
import io.tripventory.motion.api.MotionEditorialProjectsResponseDto
import io.tripventory.motion.application.authoring.ApprovedAssetRegistry
import io.tripventory.motion.application.authoring.ApprovedClaimRegistry
import io.tripventory.motion.application.authoring.MotionAuthoringActor
import io.tripventory.motion.application.authoring.MotionProductOwnerAuthorizer
import io.tripventory.motion.application.catalogue.MotionCatalogueFactResolver
import io.tripventory.motion.application.catalogue.PublicFactRequest
import io.tripventory.motion.application.catalogue.PublicFactResolution
import io.tripventory.motion.infrastructure.jdbc.EditorialMotionApprovalRecord
import io.tripventory.motion.infrastructure.jdbc.EditorialMotionProjectRecord
import io.tripventory.motion.infrastructure.jdbc.EditorialMotionRevisionRecord
import io.tripventory.motion.infrastructure.jdbc.JdbcMotionEditorialProjectRepository
import io.tripventory.shared.api.MotionRevisionStatus
import io.tripventory.shared.api.MotionScriptErrorDto
import io.tripventory.shared.api.MotionScriptValidationDto
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionError
import io.tripventory.shared.domain.motion.MotionErrorCode
import io.tripventory.shared.domain.motion.MotionFactLimits
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPrivacyPreset
import io.tripventory.shared.domain.motion.MotionProjectManifest
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTextHash
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringLimits
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringTextPolicy
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.security.MessageDigest
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.HexFormat
import java.util.UUID

/**
 * Product-owner-only editorial Motion projects (OD-20, TV-1267).
 *
 * Enforces deny-by-default server-managed owner authorization on every operation before any lookup or write.
 * Accepts TV-516 public catalogue facts only, rejects personal/raw history references, reuses TV-513 immutable
 * revisions, and requires explicit per-revision approval before issuing a manifest hash.
 */
@Service
class MotionEditorialProjectService(
    private val ownerAuthorizer: MotionProductOwnerAuthorizer,
    private val repository: JdbcMotionEditorialProjectRepository,
    private val factResolver: MotionCatalogueFactResolver,
    private val approvedClaims: ApprovedClaimRegistry,
    private val approvedAssets: ApprovedAssetRegistry,
    private val lock: UserTimelineLock,
    private val transactions: TransactionTemplate,
    private val json: ObjectMapper,
    private val clock: Clock,
    @Value("\${tripventory.motion.catalogue-version:catalogue-2026.12}")
    private val catalogueVersion: String,
    @Value("\${tripventory.motion.editorial.max-projects:50}")
    private val maxProjects: Int = 50,
    @Value("\${tripventory.motion.editorial.max-revisions:100}")
    private val maxRevisions: Int = 100,
    @Value("\${tripventory.motion.editorial.max-bytes:16777216}")
    private val maxBytes: Long = 16_777_216L,
) {
    init {
        require(catalogueVersion.startsWith("catalogue-") && MotionFactLimits.versionPattern.matches(catalogueVersion))
    }

    fun previewFacts(
        actor: MotionAuthoringActor,
        subjects: Set<String>,
        locale: String,
    ): MotionEditorialFactsResponseDto {
        requireOwner(actor, "facts")
        if (locale !in MotionLimits.locales) {
            throw IllegalArgumentException("Unsupported Motion locale")
        }
        validatePublicSubjects(subjects)
        val resolved = resolvePublicFacts(subjects, locale)
        val factsJson = MotionFactValidator.canonicalJson(resolved.snapshot)
        val factsHash = MotionFactValidator.hash(resolved.snapshot)
        val approvedFactsHash = editorialApprovalHash(TIME_ZONE_POLICY, RULES_VERSION, catalogueVersion, factsHash)
        return MotionEditorialFactsResponseDto(
            snapshot = json.readTree(factsJson),
            factsHash = factsHash,
            approvedFactsHash = approvedFactsHash,
            timeZonePolicy = TIME_ZONE_POLICY,
            rulesVersion = RULES_VERSION,
            catalogueVersion = catalogueVersion,
            attributions = resolved.attributions.map { a ->
                MotionEditorialFactAttributionDto(
                    factId = a.factId,
                    sourceName = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.sourceName),
                    sourceUrl = a.sourceUrl,
                    license = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.license, 64),
                    credit = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.credit),
                    asOf = a.asOf.toString(),
                    rightsEvidenceUrl = a.rightsEvidenceUrl,
                    methodology = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.methodology),
                    reviewReference = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.reviewReference, 128),
                    rightsNotes = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.rightsNotes),
                    methodLabel = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.methodLabel),
                )
            },
            excluded = resolved.excluded.map { e ->
                MotionEditorialExcludedFactDto(e.subject, e.attribute, e.reason.name)
            },
        )
    }

    fun list(actor: MotionAuthoringActor): MotionEditorialProjectsResponseDto {
        requireOwner(actor, "list")
        return MotionEditorialProjectsResponseDto(
            repository.list(actor.userId).map {
                MotionEditorialProjectSummaryDto(
                    projectId = it.project.id.toString(),
                    topicRef = it.project.topicRef,
                    currentRevision = it.project.currentRevision,
                    approved = it.approved,
                    createdAt = it.project.createdAt.toString(),
                    updatedAt = it.project.updatedAt.toString(),
                    schemaVersion = it.schemaVersion,
                    format = it.format,
                    locale = it.locale,
                )
            },
        )
    }

    /** [revision] null reads the current revision. */
    fun read(
        actor: MotionAuthoringActor,
        projectId: UUID,
        revision: Int? = null,
    ): MotionEditorialProjectRevisionDto {
        requireOwner(actor, "read")
        val (project, stored, approval) = repository.revision(actor.userId, projectId, revision) ?: throw missing()
        return view(project, stored, approval)
    }

    fun validate(
        actor: MotionAuthoringActor,
        script: String,
        factSubjects: Set<String>,
        approvedFactsHash: String?,
    ): MotionScriptValidationDto {
        requireOwner(actor, "validate")
        if (approvedFactsHash != null) requireSha256(approvedFactsHash, "approvedFactsHash")
        return try {
            validatePublicSubjects(factSubjects)
            val locale = declaredLocaleOrDefault(script)
            val resolved = resolvePublicFacts(factSubjects, locale)
            if (approvedFactsHash != null) {
                requireFactsHashMatches(resolved.snapshot, approvedFactsHash)
            }
            val checked = evaluateScript(script, resolved, expectedTopicRef = null, expectedLocale = locale)
            MotionScriptValidationDto(valid = true, scriptHash = checked.hash)
        } catch (invalid: InvalidDocumentException) {
            MotionScriptValidationDto(
                valid = false,
                errors = invalid.errors.map { MotionScriptErrorDto(it.path, it.code) },
            )
        }
    }

    fun create(
        actor: MotionAuthoringActor,
        rawRequestId: String,
        topicRef: String,
        script: String,
        factSubjects: Set<String>,
        approvedFactsHash: String,
    ): MotionEditorialProjectRevisionDto {
        requireOwner(actor, "create")
        val requestId = parseStrictUuid(rawRequestId)
        validateTopicRef(topicRef)
        requireSha256(approvedFactsHash, "approvedFactsHash")
        validatePublicSubjects(factSubjects)

        val locale = declaredLocaleOrDefault(script)
        val resolved = resolvePublicFacts(factSubjects, locale)
        val checked = evaluateScript(script, resolved, expectedTopicRef = topicRef, expectedLocale = locale)
        val normalizedSubjects = factSubjects.toSortedSet()

        replayedCreate(actor.userId, requestId, topicRef, checked.hash, approvedFactsHash, normalizedSubjects)?.let {
            return read(actor, it)
        }
        requireFactsHashMatches(resolved.snapshot, approvedFactsHash)
        val first = record(UUID.randomUUID(), 1, checked, resolved.snapshot, normalizedSubjects, approvedFactsHash)
        val projectId = locked(actor.userId) {
            replayedCreate(actor.userId, requestId, topicRef, checked.hash, approvedFactsHash, normalizedSubjects)
                ?: run {
                    val use = repository.storageUse(actor.userId)
                    if (use.projects >= maxProjects) {
                        throw quota("You can keep $maxProjects editorial Motion projects. Delete one first.")
                    }
                    requireSpace(use.bytes, first)
                    repository.insertProject(actor.userId, requestId, topicRef, first)
                    first.projectId
                }
        }
        return read(actor, projectId)
    }

    fun revise(
        actor: MotionAuthoringActor,
        projectId: UUID,
        expectedRevision: Int,
        script: String,
        factSubjects: Set<String>,
        approvedFactsHash: String,
    ): MotionEditorialProjectRevisionDto {
        requireOwner(actor, "revise")
        requireSha256(approvedFactsHash, "approvedFactsHash")
        validatePublicSubjects(factSubjects)

        val project = repository.project(actor.userId, projectId) ?: throw missing()
        val locale = declaredLocaleOrDefault(script)
        val resolved = resolvePublicFacts(factSubjects, locale)
        val checked = evaluateScript(script, resolved, expectedTopicRef = project.topicRef, expectedLocale = locale)
        val normalizedSubjects = factSubjects.toSortedSet()

        if (alreadySaved(actor.userId, projectId, expectedRevision, checked.hash, approvedFactsHash, normalizedSubjects)) {
            return read(actor, projectId)
        }
        if (project.currentRevision != expectedRevision) throw stale()
        requireFactsHashMatches(resolved.snapshot, approvedFactsHash)

        val next = record(projectId, expectedRevision + 1, checked, resolved.snapshot, normalizedSubjects, approvedFactsHash)
        locked(actor.userId) {
            val current = repository.project(actor.userId, projectId) ?: throw missing()
            if (!alreadySaved(actor.userId, projectId, expectedRevision, checked.hash, approvedFactsHash, normalizedSubjects)) {
                if (current.currentRevision != expectedRevision) throw stale()
                if (next.revision > maxRevisions) {
                    throw quota("An editorial Motion project can have $maxRevisions revisions. Start a new project.")
                }
                requireSpace(repository.storageUse(actor.userId).bytes, next)
                if (!repository.appendRevision(actor.userId, expectedRevision, next)) throw stale()
            }
        }
        return read(actor, projectId)
    }

    fun approve(
        actor: MotionAuthoringActor,
        projectId: UUID,
        revision: Int,
        expectedScriptHash: String,
        approvedFactsHash: String,
    ): MotionEditorialProjectRevisionDto {
        requireOwner(actor, "approve")
        requireSha256(expectedScriptHash, "expectedScriptHash")
        requireSha256(approvedFactsHash, "approvedFactsHash")

        locked(actor.userId) {
            val (project, stored, existingApproval) = repository.revision(actor.userId, projectId, revision)
                ?: throw missing()
            if (stored.revision != project.currentRevision) throw stale()
            if (stored.scriptHash != expectedScriptHash) {
                throw ConflictException("The revision script hash does not match the stored revision.", "motion_approval_mismatch")
            }
            if (stored.approvedFactsHash != approvedFactsHash) {
                throw ConflictException("Editorial facts changed. Preview and confirm the current facts again.", "motion_facts_changed")
            }
            when (currentStatus(project, stored)) {
                MotionRevisionStatus.FACTS_CHANGED ->
                    throw ConflictException("Editorial facts changed. Preview and confirm the current facts again.", "motion_facts_changed")
                MotionRevisionStatus.RULES_CHANGED ->
                    throw ConflictException("Editorial rules changed. Validate and save a new revision before approving.", "motion_rules_changed")
                MotionRevisionStatus.SUPERSEDED -> throw stale()
                MotionRevisionStatus.CURRENT -> Unit
            }
            if (existingApproval == null) {
                val manifestHash = computeManifestHash(project, stored)
                repository.insertApproval(
                    EditorialMotionApprovalRecord(
                        projectId = project.id,
                        revision = stored.revision,
                        approvedByUserId = actor.userId,
                        scriptHash = stored.scriptHash,
                        factsHash = stored.factsHash,
                        approvedFactsHash = stored.approvedFactsHash,
                        manifestHash = manifestHash,
                        approvedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS),
                    ),
                )
            }
        }
        return read(actor, projectId, revision)
    }

    fun delete(actor: MotionAuthoringActor, projectId: UUID) {
        requireOwner(actor, "delete")
        if (!locked(actor.userId) { repository.delete(actor.userId, projectId) }) throw missing()
    }

    private fun requireOwner(actor: MotionAuthoringActor, operation: String) {
        if (!ownerAuthorizer.isProductOwner(actor)) {
            log.warn("Denied editorial motion access: operation={} configured={}", operation, ownerAuthorizer.isConfigured)
            throw ForbiddenException("Product owner authorization is required")
        }
    }

    private fun replayedCreate(
        ownerId: UUID,
        requestId: UUID,
        topicRef: String,
        scriptHash: String,
        approvedFactsHash: String,
        factSubjects: Set<String>,
    ): UUID? {
        val project = repository.projectForRequest(ownerId, requestId) ?: return null
        val first = repository.revision(ownerId, project.id, 1)?.second
        if (
            project.topicRef != topicRef ||
            first?.scriptHash != scriptHash ||
            first.approvedFactsHash != approvedFactsHash ||
            first.factSubjects != factSubjects
        ) {
            throw ConflictException("This request id was already used for another editorial script.", "motion_request_reused")
        }
        return project.id
    }

    private fun alreadySaved(
        ownerId: UUID,
        projectId: UUID,
        expectedRevision: Int,
        scriptHash: String,
        approvedFactsHash: String,
        factSubjects: Set<String>,
    ): Boolean {
        val latest = repository.revision(ownerId, projectId, null)?.second ?: return false
        return (latest.revision == expectedRevision || latest.revision == expectedRevision + 1) &&
            latest.scriptHash == scriptHash &&
            latest.approvedFactsHash == approvedFactsHash &&
            latest.factSubjects == factSubjects
    }

    private fun validateTopicRef(topicRef: String) {
        if (MotionAuthoringTextPolicy.isPersonalSubjectPrefix(topicRef)) {
            throw InvalidDocumentException(
                "The editorial Motion script is not valid.",
                listOf(InvalidDocumentException.Issue("$.topicRef", MotionErrorCode.PRIVACY_VIOLATION.name)),
            )
        }
        if (!MotionAuthoringLimits.topicRefPattern.matches(topicRef)) {
            throw InvalidDocumentException(
                "The editorial Motion script is not valid.",
                listOf(InvalidDocumentException.Issue("$.topicRef", MotionErrorCode.INVALID_CONTEXT.name)),
            )
        }
    }

    private fun validatePublicSubjects(subjects: Set<String>) {
        if (subjects.size > PublicFactRequest.MAX_SUBJECTS) {
            throw InvalidDocumentException(
                "Too many public fact subjects.",
                listOf(InvalidDocumentException.Issue("$.factSubjects", MotionErrorCode.OUT_OF_RANGE.name)),
            )
        }
        val issues = mutableListOf<InvalidDocumentException.Issue>()
        subjects.forEachIndexed { index, subject ->
            when {
                MotionAuthoringTextPolicy.isPersonalSubjectPrefix(subject) ->
                    issues += InvalidDocumentException.Issue("$.factSubjects[$index]", MotionErrorCode.PRIVACY_VIOLATION.name)
                !MotionAuthoringTextPolicy.isAllowedPublicSubject(subject) ->
                    issues += InvalidDocumentException.Issue("$.factSubjects[$index]", MotionErrorCode.UNSAFE_REFERENCE.name)
            }
        }
        if (issues.isNotEmpty()) {
            throw InvalidDocumentException("Only TV-516 public catalogue subjects are allowed.", issues.take(MotionLimits.MAX_ERRORS))
        }
    }

    private fun resolvePublicFacts(subjects: Set<String>, locale: String): PublicFactResolution {
        val resolution = if (subjects.isEmpty()) {
            PublicFactResolution(
                snapshot = MotionFactSnapshot(
                    schemaVersion = MotionFactLimits.SCHEMA_VERSION,
                    purpose = MotionPurpose.EDITORIAL_PUBLIC,
                    locale = locale,
                    privacy = PUBLIC_PRIVACY,
                    facts = emptyList(),
                ),
                attributions = emptyList(),
                excluded = emptyList(),
            )
        } else {
            factResolver.resolve(PublicFactRequest(subjects, locale))
        }
        check(resolution.snapshot.purpose == MotionPurpose.EDITORIAL_PUBLIC) { "Non-public snapshot resolved" }
        check(resolution.snapshot.locale == locale) { "Catalogue snapshot locale mismatch" }
        check(resolution.snapshot.facts.all { it.provenance.source == MotionFactSource.PUBLIC_CATALOGUE }) {
            "Non-catalogue fact leaked into editorial project"
        }
        return resolution
    }

    private fun requireFactsHashMatches(snapshot: MotionFactSnapshot, approvedFactsHash: String) {
        val currentHash = editorialApprovalHash(
            TIME_ZONE_POLICY,
            RULES_VERSION,
            catalogueVersion,
            MotionFactValidator.hash(snapshot),
        )
        if (currentHash != approvedFactsHash) {
            throw ConflictException("Editorial facts changed. Preview and confirm the current facts again.", "motion_facts_changed")
        }
    }

    private fun evaluateScript(
        scriptJson: String,
        resolved: PublicFactResolution,
        expectedTopicRef: String?,
        expectedLocale: String,
    ): ValidEditorialScript {
        val bindings = MotionCompositionBindings(
            assets = approvedAssets.approvedAssets(),
            facts = resolved.snapshot.facts.associate { it.id to it.kind },
            claimIds = approvedClaims.approvedClaimIds(),
        )
        val decoded = when (val result = MotionScriptDecoder.decodeVersioned(scriptJson, bindings = bindings)) {
            is MotionDocumentResult.Failure -> throw invalid(result.errors.map(::withSchemaPath))
            is MotionDocumentResult.Legacy -> throw invalid(
                listOf(MotionError("$.schemaVersion", MotionErrorCode.UNSUPPORTED_VERSION)),
            )
            is MotionDocumentResult.Composition -> result
        }

        val extraErrors = mutableListOf<MotionError>()
        if (decoded.script.purpose != MotionPurpose.EDITORIAL_PUBLIC) {
            extraErrors += MotionError("$.purpose", MotionErrorCode.PRIVACY_VIOLATION)
        }
        if (decoded.script.context.kind != StoryContextKind.EDITORIAL_TOPIC) {
            extraErrors += MotionError("$.context.kind", MotionErrorCode.PRIVACY_VIOLATION)
        }
        if (decoded.script.privacy.showIdentifiers) {
            extraErrors += MotionError("$.privacy.showIdentifiers", MotionErrorCode.PRIVACY_VIOLATION)
        }
        val ref = decoded.script.context.ref
        if (ref == null || MotionAuthoringTextPolicy.isPersonalSubjectPrefix(ref)) {
            extraErrors += MotionError("$.context.ref", MotionErrorCode.PRIVACY_VIOLATION)
        } else if (expectedTopicRef != null && ref != expectedTopicRef) {
            extraErrors += MotionError("$.context.ref", MotionErrorCode.INVALID_CONTEXT)
        }
        if (decoded.script.locale != expectedLocale) {
            extraErrors += MotionError("$.locale", MotionErrorCode.UNSUPPORTED_LOCALE)
        }
        extraErrors += checkInertEditorialText(decoded.script)

        if (extraErrors.isNotEmpty()) {
            throw invalid(extraErrors.take(MotionLimits.MAX_ERRORS))
        }
        return ValidEditorialScript(
            script = decoded.script,
            canonicalJson = decoded.canonicalJson,
            hash = decoded.hash,
        )
    }

    private fun checkInertEditorialText(script: MotionComposition): List<MotionError> {
        val errors = mutableListOf<MotionError>()
        fun check(value: String?, path: String) {
            if (value != null && !MotionAuthoringTextPolicy.isInertPlainText(value)) {
                errors += MotionError(path, MotionErrorCode.UNSAFE_REFERENCE)
            }
        }
        script.scenes.forEachIndexed { si, scene ->
            scene.nodes.forEachIndexed { ni, node ->
                val base = "$.scenes[$si].nodes[$ni].content"
                when (val c = node.content) {
                    is MotionNodeContent.Text -> c.spans.forEachIndexed { spi, span ->
                        if (span is MotionTextSpan.Editorial) check(span.text, "$base.spans[$spi].text")
                    }
                    is MotionNodeContent.StatCard -> {
                        check(c.label, "$base.label")
                        check(c.unit, "$base.unit")
                        check(c.method, "$base.method")
                    }
                    is MotionNodeContent.Counter -> check(c.value.unit, "$base.value.unit")
                    is MotionNodeContent.Comparison -> {
                        check(c.left.unit, "$base.left.unit")
                        check(c.right.unit, "$base.right.unit")
                    }
                    is MotionNodeContent.RankedRouteMap -> c.routes.forEachIndexed { ri, route ->
                        check(route.originLabel, "$base.routes[$ri].originLabel")
                        check(route.destinationLabel, "$base.routes[$ri].destinationLabel")
                    }
                    is MotionNodeContent.FlagLabel -> check(c.label, "$base.label")
                    else -> Unit
                }
            }
        }
        return errors
    }

    private fun record(
        projectId: UUID,
        revision: Int,
        checked: ValidEditorialScript,
        snapshot: MotionFactSnapshot,
        factSubjects: Set<String>,
        approvedFactsHash: String,
    ): EditorialMotionRevisionRecord = EditorialMotionRevisionRecord(
        projectId = projectId,
        revision = revision,
        schemaVersion = checked.script.schemaVersion,
        format = checked.script.format.name,
        locale = checked.script.locale,
        script = checked.canonicalJson,
        scriptHash = checked.hash,
        facts = MotionFactValidator.canonicalJson(snapshot),
        factsHash = MotionFactValidator.hash(snapshot),
        approvedFactsHash = approvedFactsHash,
        factSubjects = factSubjects,
        timeZonePolicy = TIME_ZONE_POLICY,
        rulesVersion = RULES_VERSION,
        catalogueVersion = catalogueVersion,
        createdAt = clock.instant().truncatedTo(ChronoUnit.MILLIS),
    )

    private fun view(
        project: EditorialMotionProjectRecord,
        stored: EditorialMotionRevisionRecord,
        approval: EditorialMotionApprovalRecord?,
    ): MotionEditorialProjectRevisionDto {
        val status = if (stored.revision != project.currentRevision) {
            MotionRevisionStatus.SUPERSEDED
        } else {
            currentStatus(project, stored)
        }
        val approvalValid = approval != null &&
            approval.scriptHash == stored.scriptHash &&
            approval.factsHash == stored.factsHash &&
            approval.approvedFactsHash == stored.approvedFactsHash
        val manifestHash = if (status == MotionRevisionStatus.CURRENT && approvalValid) {
            computeManifestHash(project, stored)
        } else {
            null
        }
        return MotionEditorialProjectRevisionDto(
            projectId = project.id.toString(),
            topicRef = project.topicRef,
            revision = stored.revision,
            currentRevision = project.currentRevision,
            status = status,
            approved = approvalValid,
            approvedAt = approval?.takeIf { approvalValid }?.approvedAt?.toString(),
            createdAt = stored.createdAt.toString(),
            script = stored.script,
            scriptHash = stored.scriptHash,
            facts = stored.facts,
            factsHash = stored.factsHash,
            approvedFactsHash = stored.approvedFactsHash,
            factSubjects = stored.factSubjects.sorted(),
            timeZonePolicy = stored.timeZonePolicy,
            rulesVersion = stored.rulesVersion,
            catalogueVersion = stored.catalogueVersion,
            manifestHash = manifestHash,
        )
    }

    private fun currentStatus(
        project: EditorialMotionProjectRecord,
        stored: EditorialMotionRevisionRecord,
    ): MotionRevisionStatus {
        if (stored.catalogueVersion != catalogueVersion) return MotionRevisionStatus.FACTS_CHANGED
        if (stored.rulesVersion != RULES_VERSION || stored.timeZonePolicy != TIME_ZONE_POLICY) {
            return MotionRevisionStatus.RULES_CHANGED
        }
        if (!MotionTextHash.matches(stored.script, stored.scriptHash)) return MotionRevisionStatus.RULES_CHANGED
        if (!MotionTextHash.matches(stored.facts, stored.factsHash)) return MotionRevisionStatus.FACTS_CHANGED
        val resolved = runCatching { resolvePublicFacts(stored.factSubjects, stored.locale) }.getOrNull()
            ?: return MotionRevisionStatus.FACTS_CHANGED
        val currentApprovedHash = editorialApprovalHash(
            TIME_ZONE_POLICY,
            RULES_VERSION,
            catalogueVersion,
            MotionFactValidator.hash(resolved.snapshot),
        )
        if (currentApprovedHash != stored.approvedFactsHash) return MotionRevisionStatus.FACTS_CHANGED
        val rechecked = runCatching {
            evaluateScript(stored.script, resolved, expectedTopicRef = project.topicRef, expectedLocale = stored.locale)
        }.getOrNull()
        return if (rechecked?.hash == stored.scriptHash) {
            MotionRevisionStatus.CURRENT
        } else {
            MotionRevisionStatus.RULES_CHANGED
        }
    }

    private fun computeManifestHash(
        project: EditorialMotionProjectRecord,
        stored: EditorialMotionRevisionRecord,
    ): String = MotionProjectManifest.hash(
        project.id.toString(),
        stored.revision,
        stored.scriptHash,
        stored.factsHash,
        stored.approvedFactsHash,
        stored.timeZonePolicy,
        stored.rulesVersion,
        stored.catalogueVersion,
        MotionFormat.valueOf(stored.format),
    )

    private fun declaredLocaleOrDefault(scriptJson: String): String {
        val declared = MotionScriptDecoder.declaredCompositionLocale(scriptJson) ?: "en"
        return if (declared in MotionLimits.locales) declared else "en"
    }

    private fun parseStrictUuid(value: String): UUID =
        runCatching { UUID.fromString(value) }.getOrNull()?.takeIf { it.toString().equals(value, ignoreCase = true) }
            ?: throw IllegalArgumentException("requestId must be a UUID")

    private fun requireSha256(value: String, field: String) {
        if (!MotionAuthoringLimits.sha256HexPattern.matches(value)) {
            throw IllegalArgumentException("$field must be a 64-character lowercase SHA-256 hex digest")
        }
    }

    private fun requireSpace(usedBytes: Long, next: EditorialMotionRevisionRecord) {
        if (usedBytes + next.contentBytes > maxBytes) {
            throw quota("Editorial Motion project storage is full. Delete a project first.")
        }
    }

    private fun invalid(errors: List<MotionError>): InvalidDocumentException = InvalidDocumentException(
        "The editorial Motion script is not valid.",
        // Path and code only: details can repeat parts of the submitted script.
        errors.map { InvalidDocumentException.Issue(it.path, it.code.name) },
    )

    private fun <T : Any> locked(ownerId: UUID, action: () -> T): T = transactions.execute {
        lock.lock(ownerId)
        action()
    }!!

    private fun missing() = NotFoundException("Editorial Motion project was not found")
    private fun stale() = ConflictException("The editorial project has a newer revision. Load it before saving.", "motion_revision_stale")
    private fun quota(message: String) = ConflictException(message, "motion_quota_reached")

    private data class ValidEditorialScript(
        val script: MotionComposition,
        val canonicalJson: String,
        val hash: String,
    )

    companion object {
        private val log = LoggerFactory.getLogger(MotionEditorialProjectService::class.java)
        private val PUBLIC_PRIVACY = MotionPrivacyPolicy(preset = MotionPrivacyPreset.AGGREGATE, showNames = true)
        const val TIME_ZONE_POLICY = "PUBLIC_CATALOGUE_UTC"
        const val RULES_VERSION = "editorial-motion-v1"

        internal fun editorialApprovalHash(
            timeZonePolicy: String,
            rulesVersion: String,
            catalogueVersion: String,
            snapshotHash: String,
        ): String {
            val binding = listOf("tripventory.motion.editorial", timeZonePolicy, rulesVersion, catalogueVersion, snapshotHash)
                .joinToString("\u0000")
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(binding.encodeToByteArray()))
        }

        private val pathStep = Regex("""\.([A-Za-z]+)(?=[.\[]|$)|\[[0-9]{1,6}]""")

        private val schemaFields: Set<String> by lazy {
            buildSet {
                add("type")
                val seen = hashSetOf<Pair<String, List<String>>>()
                fun visit(descriptor: SerialDescriptor) {
                    if (!seen.add(descriptor.serialName to descriptor.elementNames.toList()) && descriptor.kind != StructureKind.LIST) return
                    if (descriptor.kind == StructureKind.CLASS) addAll(descriptor.elementNames)
                    if (descriptor.kind != SerialKind.ENUM) descriptor.elementDescriptors.forEach(::visit)
                }
                visit(MotionComposition.serializer().descriptor)
            }
        }

        /** Stops before any unknown JSON property name so submitted script keys never echo in errors. */
        private fun withSchemaPath(error: MotionError): MotionError {
            var end = 1
            while (end < error.path.length) {
                val step = pathStep.matchAt(error.path, end) ?: break
                val field = step.groupValues[1]
                if (field.isNotEmpty() && field !in schemaFields) break
                end = step.range.last + 1
            }
            return MotionError(error.path.take(end), error.code)
        }
    }
}
