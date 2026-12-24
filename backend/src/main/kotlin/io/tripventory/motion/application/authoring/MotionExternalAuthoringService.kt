package io.tripventory.motion.application.authoring

import io.tripventory.motion.application.catalogue.MotionCatalogueFactResolver
import io.tripventory.motion.application.catalogue.PublicFactRequest
import io.tripventory.motion.application.catalogue.PublicFactResolution
import io.tripventory.shared.domain.motion.MotionAuthoringPack
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionError
import io.tripventory.shared.domain.motion.MotionErrorCode
import io.tripventory.shared.domain.motion.MotionFactLimits
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPrivacyPreset
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringApprovalState
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringCapabilities
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringCreateDraftRequest
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringDenialCode
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringDraftRevision
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringDraftStatus
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringExcludedFact
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringFactAttribution
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringFactQuery
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringFactQueryResponse
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringFailure
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringLimits
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringOperation
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringResult
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringReviseDraftRequest
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringRevisionOp
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringTextPolicy
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringValidateRequest
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringValidationResponse
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorCoverage
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorCoverageState
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorFamily
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorFinding
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorReport
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorSeverity
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorStatic
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorStatus
import java.security.MessageDigest
import java.time.Clock
import java.util.HexFormat
import java.util.UUID

/**
 * Deterministic, provider-free external-authoring domain service for the product owner (TV-520).
 *
 * Exposes only bounded public editorial operations: capabilities, approved public fact queries,
 * draft creation, validation, safe typed revisions, and read-only draft status.
 * Never invokes any LLM/AI provider, reads personal travel history, executes arbitrary code,
 * approves editorial claims, renders video, or publishes content.
 */
class MotionExternalAuthoringService(
    private val ownerAuthorizer: MotionProductOwnerAuthorizer,
    private val factResolver: MotionCatalogueFactResolver,
    private val approvedClaims: ApprovedClaimRegistry,
    private val approvedAssets: ApprovedAssetRegistry,
    private val draftStore: MotionAuthoringDraftStore,
    private val clock: Clock = Clock.systemUTC(),
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    private val cachedSchemaJson: String by lazy { MotionAuthoringPack.schemaJson() }
    private val cachedCapabilitiesJson: String by lazy { MotionAuthoringPack.capabilitiesJson() }

    fun capabilities(actor: MotionAuthoringActor): MotionAuthoringResult<MotionAuthoringCapabilities> {
        requireOwner(actor)?.let { return it }
        return MotionAuthoringResult.Success(
            MotionAuthoringCapabilities(
                schemaVersion = MotionCompositionLimits.SCHEMA_VERSION,
                capabilityVersion = MotionCompositionLimits.CAPABILITY_VERSION,
                renderCapabilityVersion = null,
                schemaJson = cachedSchemaJson,
                capabilitiesJson = cachedCapabilitiesJson,
                allowedOperations = ALLOWED_OPERATIONS,
                maxSubjectsPerQuery = MotionAuthoringLimits.MAX_SUBJECTS_PER_QUERY,
                maxScriptBytes = MotionLimits.MAX_SCRIPT_BYTES,
                maxRevisionsPerDraft = MotionAuthoringLimits.MAX_REVISIONS_PER_DRAFT,
                maxDraftsPerOwner = MotionAuthoringLimits.MAX_DRAFTS_PER_OWNER,
                maxPatchOpsPerRevision = MotionAuthoringLimits.MAX_PATCH_OPS_PER_REVISION,
                aiProviderEnabled = false,
                renderEnabled = false,
                publishEnabled = false,
                personalDataAllowed = false,
            ),
        )
    }

    fun queryFacts(
        actor: MotionAuthoringActor,
        query: MotionAuthoringFactQuery,
    ): MotionAuthoringResult<MotionAuthoringFactQueryResponse> {
        requireOwner(actor)?.let { return it }
        if (query.subjects.isEmpty()) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "At least one public subject is required")
        }
        validateSubjects(query.subjects)?.let { return it }
        if (query.locale !in MotionLimits.locales) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Unsupported locale")
        }
        val resolved = resolvePublicFacts(query.subjects, query.locale)
        return MotionAuthoringResult.Success(
            MotionAuthoringFactQueryResponse(
                snapshot = resolved.snapshot,
                snapshotHash = MotionFactValidator.hash(resolved.snapshot),
                attributions = resolved.attributions.map { a ->
                    MotionAuthoringFactAttribution(
                        factId = a.factId,
                        sourceName = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.sourceName),
                        sourceUrl = a.sourceUrl,
                        license = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.license, 64),
                        credit = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.credit),
                        asOfIso = a.asOf.toString(),
                        rightsEvidenceUrl = a.rightsEvidenceUrl,
                        methodology = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.methodology),
                        reviewReference = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.reviewReference, 128),
                        rightsNotes = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.rightsNotes),
                        methodLabel = MotionAuthoringTextPolicy.sanitizeInertMetadata(a.methodLabel),
                        inertDataOnly = true,
                    )
                },
                excluded = resolved.excluded.map { e ->
                    MotionAuthoringExcludedFact(e.subject, e.attribute, e.reason.name)
                },
            ),
        )
    }

    fun validateDraft(
        actor: MotionAuthoringActor,
        request: MotionAuthoringValidateRequest,
    ): MotionAuthoringResult<MotionAuthoringValidationResponse> {
        requireOwner(actor)?.let { return it }
        validateSubjects(request.factSubjects)?.let { return it }
        if (request.locale !in MotionLimits.locales) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Unsupported locale")
        }
        val resolved = resolvePublicFacts(request.factSubjects, request.locale)
        val factSnapshotHash = MotionFactValidator.hash(resolved.snapshot)
        val excludedFacts = resolved.excluded.map { MotionAuthoringExcludedFact(it.subject, it.attribute, it.reason.name) }
        val evaluation = evaluateScript(
            scriptJson = request.scriptJson,
            resolved = resolved,
            expectedTopicRef = null,
            expectedLocale = request.locale,
        )
        return when (evaluation) {
            is ScriptEvaluation.Valid -> MotionAuthoringResult.Success(
                MotionAuthoringValidationResponse(
                    valid = true,
                    canonicalHash = evaluation.hash,
                    errors = emptyList(),
                    doctorReport = evaluation.doctorReport,
                    factSnapshotHash = factSnapshotHash,
                    excludedFacts = excludedFacts,
                ),
            )
            is ScriptEvaluation.Invalid -> MotionAuthoringResult.Success(
                MotionAuthoringValidationResponse(
                    valid = false,
                    canonicalHash = null,
                    errors = evaluation.errors,
                    doctorReport = evaluation.doctorReport,
                    factSnapshotHash = factSnapshotHash,
                    excludedFacts = excludedFacts,
                ),
            )
        }
    }

    fun createDraft(
        actor: MotionAuthoringActor,
        request: MotionAuthoringCreateDraftRequest,
    ): MotionAuthoringResult<MotionAuthoringDraftRevision> {
        requireOwner(actor)?.let { return it }
        if (!MotionAuthoringLimits.topicRefPattern.matches(request.topicRef)) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid topicRef")
        }
        if (request.idempotencyKey?.let { !MotionAuthoringLimits.idempotencyKeyPattern.matches(it) } == true) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid idempotencyKey")
        }
        validateSubjects(request.factSubjects)?.let { return it }

        val locale = MotionScriptDecoder.declaredCompositionLocale(request.scriptJson) ?: "en"
        val resolved = resolvePublicFacts(request.factSubjects, locale)
        val evaluation = evaluateScript(
            scriptJson = request.scriptJson,
            resolved = resolved,
            expectedTopicRef = request.topicRef,
            expectedLocale = locale,
        )
        val valid = when (evaluation) {
            is ScriptEvaluation.Valid -> evaluation
            is ScriptEvaluation.Invalid -> return denied(evaluation.denialCode, evaluation.message, evaluation.errors)
        }
        if (valid.script.revision != 1) {
            return denied(
                MotionAuthoringDenialCode.INVALID_SCRIPT,
                "Initial draft must declare revision 1",
                listOf(MotionError("$.revision", MotionErrorCode.OUT_OF_RANGE, "1 required for initial draft")),
            )
        }
        val factSnapshotHash = MotionFactValidator.hash(resolved.snapshot)
        val draftId = idGenerator()
        val now = clock.millis()
        val initial = MotionAuthoringDraftRevision(
            draftId = draftId,
            topicRef = request.topicRef,
            revision = 1,
            canonicalJson = valid.canonicalJson,
            scriptHash = valid.hash,
            factSnapshotHash = factSnapshotHash,
            factSubjects = request.factSubjects.toSortedSet(),
            resolvedFactIds = resolved.snapshot.factIds,
            claimRefs = valid.script.claimRefs,
            format = valid.script.format,
            locale = valid.script.locale,
            approvalState = MotionAuthoringApprovalState.UNAPPROVED_DRAFT,
            doctorReport = valid.doctorReport,
            createdAtEpochMillis = now,
            renderAllowed = false,
            publishAllowed = false,
        )
        val fingerprint = request.idempotencyKey?.let {
            sha256Hex(listOf(request.topicRef, valid.hash, request.factSubjects.sorted().joinToString(",")).joinToString("\u0000"))
        }
        return when (val outcome = draftStore.create(actor.userId, draftId, initial, request.idempotencyKey, fingerprint)) {
            is DraftCreateOutcome.Created -> MotionAuthoringResult.Success(outcome.revision)
            is DraftCreateOutcome.IdempotentReplay -> MotionAuthoringResult.Success(outcome.revision)
            DraftCreateOutcome.IdempotencyConflict -> denied(
                MotionAuthoringDenialCode.IDEMPOTENCY_CONFLICT,
                "Idempotency key was already used for a different draft payload",
            )
            DraftCreateOutcome.LimitExceeded -> denied(
                MotionAuthoringDenialCode.LIMIT_EXCEEDED,
                "Maximum drafts per owner exceeded",
            )
        }
    }

    fun reviseDraft(
        actor: MotionAuthoringActor,
        request: MotionAuthoringReviseDraftRequest,
    ): MotionAuthoringResult<MotionAuthoringDraftRevision> {
        requireOwner(actor)?.let { return it }
        if (!MotionAuthoringLimits.draftIdPattern.matches(request.draftId)) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid draftId")
        }
        if (request.expectedRevision < 1) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "expectedRevision must be >= 1")
        }
        if (request.expectedScriptHash?.let { !MotionAuthoringLimits.sha256HexPattern.matches(it) } == true) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid expectedScriptHash")
        }
        if (request.operations.isEmpty()) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "At least one revision operation is required")
        }
        if (request.operations.size > MotionAuthoringLimits.MAX_PATCH_OPS_PER_REVISION) {
            return denied(MotionAuthoringDenialCode.LIMIT_EXCEEDED, "Too many revision operations")
        }
        if (request.operations.any { it is MotionAuthoringRevisionOp.ReplaceScript } && request.operations.size > 1) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "ReplaceScript cannot be combined with patch operations")
        }
        request.factSubjects?.let { validateSubjects(it)?.let { failure -> return failure } }

        val stored = draftStore.findDraft(actor.userId, request.draftId)
            ?: return denied(MotionAuthoringDenialCode.DRAFT_NOT_FOUND, "Draft not found")
        val latest = stored.latest
        if (latest.revision != request.expectedRevision) {
            return denied(MotionAuthoringDenialCode.REVISION_CONFLICT, "Draft revision mismatch")
        }
        if (request.expectedScriptHash != null && latest.scriptHash != request.expectedScriptHash) {
            return denied(MotionAuthoringDenialCode.REVISION_CONFLICT, "Draft script hash mismatch")
        }
        if (stored.revisions.size >= MotionAuthoringLimits.MAX_REVISIONS_PER_DRAFT) {
            return denied(MotionAuthoringDenialCode.LIMIT_EXCEEDED, "Maximum revisions per draft exceeded")
        }

        val targetSubjects = request.factSubjects ?: latest.factSubjects
        validateSubjects(targetSubjects)?.let { return it }
        val nextRevision = latest.revision + 1
        val candidateJson = when (val first = request.operations.first()) {
            is MotionAuthoringRevisionOp.ReplaceScript -> first.scriptJson
            else -> {
                val baseComposition = decodeStoredComposition(latest.canonicalJson)
                    ?: return denied(MotionAuthoringDenialCode.INVALID_SCRIPT, "Stored draft could not be decoded")
                val patched = applyTypedOperations(baseComposition, request.operations)
                    .let { result ->
                        when (result) {
                            is MotionAuthoringResult.Success -> result.value.copy(revision = nextRevision)
                            is MotionAuthoringResult.Denied -> return result
                        }
                    }
                MotionCanonical.toCanonicalJson(patched)
            }
        }

        val locale = MotionScriptDecoder.declaredCompositionLocale(candidateJson) ?: latest.locale
        val resolved = resolvePublicFacts(targetSubjects, locale)
        val evaluation = evaluateScript(
            scriptJson = candidateJson,
            resolved = resolved,
            expectedTopicRef = latest.topicRef,
            expectedLocale = locale,
        )
        val valid = when (evaluation) {
            is ScriptEvaluation.Valid -> evaluation
            is ScriptEvaluation.Invalid -> return denied(evaluation.denialCode, evaluation.message, evaluation.errors)
        }
        if (valid.script.revision != nextRevision) {
            return denied(
                MotionAuthoringDenialCode.REVISION_CONFLICT,
                "Revised script must declare revision $nextRevision",
                listOf(MotionError("$.revision", MotionErrorCode.OUT_OF_RANGE, "expected revision $nextRevision")),
            )
        }

        val next = MotionAuthoringDraftRevision(
            draftId = latest.draftId,
            topicRef = latest.topicRef,
            revision = nextRevision,
            canonicalJson = valid.canonicalJson,
            scriptHash = valid.hash,
            factSnapshotHash = MotionFactValidator.hash(resolved.snapshot),
            factSubjects = targetSubjects.toSortedSet(),
            resolvedFactIds = resolved.snapshot.factIds,
            claimRefs = valid.script.claimRefs,
            format = valid.script.format,
            locale = valid.script.locale,
            approvalState = MotionAuthoringApprovalState.UNAPPROVED_DRAFT,
            doctorReport = valid.doctorReport,
            createdAtEpochMillis = clock.millis(),
            renderAllowed = false,
            publishAllowed = false,
        )
        return when (val outcome = draftStore.appendRevision(actor.userId, latest.draftId, request.expectedRevision, request.expectedScriptHash, next)) {
            is DraftAppendOutcome.Appended -> MotionAuthoringResult.Success(outcome.revision)
            DraftAppendOutcome.NotFound -> denied(MotionAuthoringDenialCode.DRAFT_NOT_FOUND, "Draft not found")
            DraftAppendOutcome.RevisionConflict -> denied(MotionAuthoringDenialCode.REVISION_CONFLICT, "Concurrent revision conflict")
            DraftAppendOutcome.LimitExceeded -> denied(MotionAuthoringDenialCode.LIMIT_EXCEEDED, "Maximum revisions per draft exceeded")
        }
    }

    fun getDraftStatus(
        actor: MotionAuthoringActor,
        draftId: String,
    ): MotionAuthoringResult<MotionAuthoringDraftStatus> {
        requireOwner(actor)?.let { return it }
        if (!MotionAuthoringLimits.draftIdPattern.matches(draftId)) {
            return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid draftId")
        }
        val stored = draftStore.findDraft(actor.userId, draftId)
            ?: return denied(MotionAuthoringDenialCode.DRAFT_NOT_FOUND, "Draft not found")
        val latest = stored.latest
        return MotionAuthoringResult.Success(
            MotionAuthoringDraftStatus(
                draftId = stored.draftId,
                topicRef = latest.topicRef,
                currentRevision = latest.revision,
                scriptHash = latest.scriptHash,
                factSnapshotHash = latest.factSnapshotHash,
                format = latest.format,
                locale = latest.locale,
                approvalState = latest.approvalState,
                doctorStatus = latest.doctorReport.status,
                errorCount = latest.doctorReport.errorCount,
                warnCount = latest.doctorReport.warnCount,
                revisionCount = stored.revisions.size,
                createdAtEpochMillis = stored.createdAtEpochMillis,
                updatedAtEpochMillis = stored.updatedAtEpochMillis,
                renderAllowed = false,
                publishAllowed = false,
            ),
        )
    }

    private fun requireOwner(actor: MotionAuthoringActor): MotionAuthoringResult.Denied? =
        if (ownerAuthorizer.isProductOwner(actor)) null
        else denied(MotionAuthoringDenialCode.FORBIDDEN_NOT_PRODUCT_OWNER, "Product owner authorization is required")

    private fun validateSubjects(subjects: Set<String>): MotionAuthoringResult.Denied? {
        if (subjects.size > MotionAuthoringLimits.MAX_SUBJECTS_PER_QUERY) {
            return denied(MotionAuthoringDenialCode.LIMIT_EXCEEDED, "At most ${MotionAuthoringLimits.MAX_SUBJECTS_PER_QUERY} subjects allowed")
        }
        for (subject in subjects) {
            if (MotionAuthoringTextPolicy.isPersonalSubjectPrefix(subject)) {
                return denied(MotionAuthoringDenialCode.PERSONAL_DATA_PROHIBITED, "Personal data subjects are prohibited in editorial authoring")
            }
            if (!MotionAuthoringTextPolicy.isAllowedPublicSubject(subject)) {
                return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid public catalogue subject")
            }
        }
        return null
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
        // Defense-in-depth invariant: editorial authoring never emits personal facts.
        check(resolution.snapshot.purpose == MotionPurpose.EDITORIAL_PUBLIC) { "Non-public snapshot resolved" }
        check(resolution.snapshot.locale == locale) { "Catalogue snapshot locale mismatch" }
        check(resolution.snapshot.facts.none { it.provenance.source in PERSONAL_FACT_SOURCES }) {
            "Personal fact source leaked into public authoring"
        }
        return resolution
    }

    private fun evaluateScript(
        scriptJson: String,
        resolved: PublicFactResolution,
        expectedTopicRef: String?,
        expectedLocale: String?,
    ): ScriptEvaluation {
        val bindings = MotionCompositionBindings(
            assets = approvedAssets.approvedAssets(),
            facts = resolved.snapshot.facts.associate { it.id to it.kind },
            claimIds = approvedClaims.approvedClaimIds(),
        )
        val decoded = when (val result = MotionScriptDecoder.decodeVersioned(scriptJson, bindings = bindings)) {
            is MotionDocumentResult.Failure -> {
                val doctor = MotionDoctorStatic.analyze(scriptJson, bindings)
                return ScriptEvaluation.Invalid(
                    denialCode = mapDenialCode(result.errors),
                    message = "MotionScript v2 validation failed",
                    errors = result.errors,
                    doctorReport = doctor,
                )
            }
            is MotionDocumentResult.Legacy -> {
                val err = MotionError("$.schemaVersion", MotionErrorCode.UNSUPPORTED_VERSION, "MotionScript v2 required")
                return ScriptEvaluation.Invalid(
                    denialCode = MotionAuthoringDenialCode.INVALID_SCRIPT,
                    message = "External editorial authoring requires MotionScript v2",
                    errors = listOf(err),
                    doctorReport = blockedDoctorReport(listOf(err)),
                )
            }
            is MotionDocumentResult.Composition -> result
        }

        val extraErrors = mutableListOf<MotionError>()
        if (decoded.script.purpose != MotionPurpose.EDITORIAL_PUBLIC) {
            extraErrors += MotionError("$.purpose", MotionErrorCode.PRIVACY_VIOLATION, "editorial public purpose required")
        }
        if (decoded.script.context.kind != StoryContextKind.EDITORIAL_TOPIC) {
            extraErrors += MotionError("$.context.kind", MotionErrorCode.PRIVACY_VIOLATION, "editorial topic context required")
        }
        if (decoded.script.privacy.showIdentifiers) {
            extraErrors += MotionError("$.privacy.showIdentifiers", MotionErrorCode.PRIVACY_VIOLATION, "identifiers prohibited")
        }
        if (expectedTopicRef != null && decoded.script.context.ref != expectedTopicRef) {
            extraErrors += MotionError("$.context.ref", MotionErrorCode.INVALID_CONTEXT, "context ref must match draft topicRef")
        }
        if (expectedLocale != null && decoded.script.locale != expectedLocale) {
            extraErrors += MotionError("$.locale", MotionErrorCode.UNSUPPORTED_LOCALE, "script locale must match request locale")
        }
        extraErrors += checkInertEditorialText(decoded.script)

        if (extraErrors.isNotEmpty()) {
            return ScriptEvaluation.Invalid(
                denialCode = mapDenialCode(extraErrors),
                message = "Editorial authoring policy check failed",
                errors = extraErrors,
                doctorReport = blockedDoctorReport(extraErrors),
            )
        }

        val doctorReport = MotionDoctorStatic.analyze(decoded.canonicalJson, bindings)
        check(doctorReport.status != MotionDoctorStatus.PASS) { "Static Motion Doctor must never emit PASS" }
        return ScriptEvaluation.Valid(
            script = decoded.script,
            canonicalJson = decoded.canonicalJson,
            hash = decoded.hash,
            doctorReport = doctorReport,
        )
    }

    private fun checkInertEditorialText(script: MotionComposition): List<MotionError> {
        val errors = mutableListOf<MotionError>()
        fun check(value: String?, path: String) {
            if (value != null && !MotionAuthoringTextPolicy.isInertPlainText(value)) {
                errors += MotionError(path, MotionErrorCode.UNSAFE_REFERENCE, "inert plain text required")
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

    private fun applyTypedOperations(
        base: MotionComposition,
        operations: List<MotionAuthoringRevisionOp>,
    ): MotionAuthoringResult<MotionComposition> {
        var current = base
        for (op in operations) {
            current = when (op) {
                is MotionAuthoringRevisionOp.ReplaceScript ->
                    return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "ReplaceScript cannot be combined with patch operations")
                is MotionAuthoringRevisionOp.SetFormat -> current.copy(format = op.format)
                is MotionAuthoringRevisionOp.SetLocale -> {
                    if (op.locale !in MotionLimits.locales) {
                        return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Unsupported locale")
                    }
                    current.copy(locale = op.locale)
                }
                is MotionAuthoringRevisionOp.UpdateSceneFrames -> {
                    if (!MotionLimits.sceneIdPattern.matches(op.sceneId)) return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid scene reference")
                    val idx = current.scenes.indexOfFirst { it.id == op.sceneId }
                    if (idx < 0) return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Unknown sceneId: ${op.sceneId}")
                    val updated = current.scenes.toMutableList()
                    updated[idx] = updated[idx].copy(frames = op.frames)
                    current.copy(scenes = updated)
                }
                is MotionAuthoringRevisionOp.UpdateEditorialText -> {
                    if (op.text.length > MotionCompositionLimits.MAX_LITERAL_CHARS_PER_SPAN) {
                        return denied(MotionAuthoringDenialCode.LIMIT_EXCEEDED, "Editorial span is too long")
                    }
                    if (!MotionAuthoringTextPolicy.isInertPlainText(op.text)) {
                        return denied(MotionAuthoringDenialCode.INVALID_SCRIPT, "Editorial text must be inert plain text")
                    }
                    if (!MotionLimits.sceneIdPattern.matches(op.sceneId) || !MotionLimits.sceneIdPattern.matches(op.nodeId)) {
                        return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid scene or node reference")
                    }
                    val sIdx = current.scenes.indexOfFirst { it.id == op.sceneId }
                    if (sIdx < 0) return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Unknown sceneId: ${op.sceneId}")
                    val scene = current.scenes[sIdx]
                    val nIdx = scene.nodes.indexOfFirst { it.id == op.nodeId }
                    if (nIdx < 0) return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Unknown nodeId: ${op.nodeId}")
                    val node = scene.nodes[nIdx]
                    val textContent = node.content as? MotionNodeContent.Text
                        ?: return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Target node is not a TEXT node")
                    if (op.spanIndex !in textContent.spans.indices) {
                        return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "spanIndex out of bounds")
                    }
                    val span = textContent.spans[op.spanIndex] as? MotionTextSpan.Editorial
                        ?: return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Target span is not an EDITORIAL span")
                    val spans = textContent.spans.toMutableList().apply { set(op.spanIndex, span.copy(text = op.text)) }
                    val nodes = scene.nodes.toMutableList().apply { set(nIdx, node.copy(content = textContent.copy(spans = spans))) }
                    val scenes = current.scenes.toMutableList().apply { set(sIdx, scene.copy(nodes = nodes)) }
                    current.copy(scenes = scenes)
                }
                is MotionAuthoringRevisionOp.ReorderScenes -> {
                    if (op.sceneIds.size > MotionLimits.MAX_SCENES || op.sceneIds.any { !MotionLimits.sceneIdPattern.matches(it) }) {
                        return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid scene references")
                    }
                    val byId = current.scenes.associateBy { it.id }
                    if (op.sceneIds.size != current.scenes.size || op.sceneIds.toSet() != byId.keys) {
                        return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "ReorderScenes must be an exact permutation of existing scenes")
                    }
                    current.copy(scenes = op.sceneIds.map { byId.getValue(it) })
                }
                is MotionAuthoringRevisionOp.RemoveScene -> {
                    if (!MotionLimits.sceneIdPattern.matches(op.sceneId)) return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid scene reference")
                    val remaining = current.scenes.filterNot { it.id == op.sceneId }
                    if (remaining.size == current.scenes.size) {
                        return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Unknown sceneId: ${op.sceneId}")
                    }
                    current.copy(scenes = remaining)
                }
                is MotionAuthoringRevisionOp.UpdateClaimRefs -> {
                    if (op.claimRefs.size > MotionCompositionLimits.MAX_CLAIMS) return denied(MotionAuthoringDenialCode.LIMIT_EXCEEDED, "Too many claim references")
                    if (op.claimRefs.any { !MotionLimits.refPattern.matches(it) }) return denied(MotionAuthoringDenialCode.INVALID_REQUEST, "Invalid claim reference")
                    current.copy(claimRefs = op.claimRefs.toList())
                }
            }
        }
        return MotionAuthoringResult.Success(current)
    }

    private fun decodeStoredComposition(canonicalJson: String): MotionComposition? =
        (
            MotionScriptDecoder.decodeVersioned(
                text = canonicalJson,
                bindings = MotionCompositionBindings(assets = approvedAssets.approvedAssets()),
            ) as? MotionDocumentResult.Composition
            )?.script

    private fun mapDenialCode(errors: List<MotionError>): MotionAuthoringDenialCode = when {
        errors.any { it.code == MotionErrorCode.PRIVACY_VIOLATION } -> MotionAuthoringDenialCode.PERSONAL_DATA_PROHIBITED
        errors.any { it.code == MotionErrorCode.UNKNOWN_CLAIM_REF } -> MotionAuthoringDenialCode.UNAPPROVED_CLAIM
        errors.any { it.code == MotionErrorCode.UNKNOWN_FACT_REF || it.code == MotionErrorCode.INCOMPATIBLE_FACT_KIND } ->
            MotionAuthoringDenialCode.INVALID_FACT_REFERENCE
        else -> MotionAuthoringDenialCode.INVALID_SCRIPT
    }

    private fun blockedDoctorReport(errors: List<MotionError>): MotionDoctorReport {
        val findings = errors.take(MotionDoctorStatic.MAX_FINDINGS).map { err ->
            val code = "MD-STRUCT-${err.code.name}"
            MotionDoctorFinding(
                ruleCode = code,
                ruleVersion = 1,
                severity = MotionDoctorSeverity.ERROR,
                family = MotionDoctorFamily.STRUCTURE,
                path = err.path,
                messageKey = "motion.doctor.${code.lowercase()}",
            )
        }
        return MotionDoctorReport(
            reportVersion = MotionDoctorStatic.REPORT_VERSION,
            rulesetVersion = MotionDoctorStatic.RULESET_VERSION,
            manifestHash = null,
            status = MotionDoctorStatus.BLOCKED,
            coverage = listOf(
                MotionDoctorCoverage("structure", MotionDoctorCoverageState.CHECKED),
                MotionDoctorCoverage("capability", MotionDoctorCoverageState.CHECKED),
                MotionDoctorCoverage("parameters", MotionDoctorCoverageState.NOT_CHECKED, "blocked by editorial policy"),
                MotionDoctorCoverage("complexity", MotionDoctorCoverageState.NOT_CHECKED, "blocked by editorial policy"),
            ),
            findings = findings,
            omittedFindings = (errors.size - findings.size).coerceAtLeast(0),
            errorCount = errors.size,
            warnCount = 0,
        )
    }

    private fun denied(
        code: MotionAuthoringDenialCode,
        message: String,
        scriptErrors: List<MotionError> = emptyList(),
    ): MotionAuthoringResult.Denied = MotionAuthoringResult.Denied(MotionAuthoringFailure(code, message, scriptErrors))

    private fun sha256Hex(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()))

    private sealed interface ScriptEvaluation {
        data class Valid(
            val script: MotionComposition,
            val canonicalJson: String,
            val hash: String,
            val doctorReport: MotionDoctorReport,
        ) : ScriptEvaluation

        data class Invalid(
            val denialCode: MotionAuthoringDenialCode,
            val message: String,
            val errors: List<MotionError>,
            val doctorReport: MotionDoctorReport,
        ) : ScriptEvaluation
    }

    companion object {
        private val PUBLIC_PRIVACY = MotionPrivacyPolicy(preset = MotionPrivacyPreset.AGGREGATE, showNames = true)
        private val PERSONAL_FACT_SOURCES = setOf(
            MotionFactSource.USER_CONFIRMED,
            MotionFactSource.DERIVED_READ_TIME,
            MotionFactSource.IMPORTED,
        )
        val ALLOWED_OPERATIONS: Set<MotionAuthoringOperation> = setOf(
            MotionAuthoringOperation.CAPABILITIES,
            MotionAuthoringOperation.QUERY_FACTS,
            MotionAuthoringOperation.CREATE_DRAFT,
            MotionAuthoringOperation.VALIDATE_DRAFT,
            MotionAuthoringOperation.REVISE_DRAFT,
            MotionAuthoringOperation.GET_STATUS,
        )
    }
}
