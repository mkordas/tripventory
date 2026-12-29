package io.tripventory.shared.domain.motion.authoring

import io.tripventory.shared.domain.motion.MotionError
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorReport
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorStatus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Closed set of bounded external-authoring operations (TV-520).
 *
 * Explicitly excludes claim approval, personal-data reads, arbitrary code execution,
 * autonomous rendering/export, and social publication.
 */
@Serializable
enum class MotionAuthoringOperation {
    CAPABILITIES,
    QUERY_FACTS,
    CREATE_DRAFT,
    VALIDATE_DRAFT,
    REVISE_DRAFT,
    GET_STATUS,
}

/**
 * External authoring can only produce unapproved drafts; claim/fact/editorial approval
 * remains an explicit owner action outside external authoring tools.
 */
@Serializable
enum class MotionAuthoringApprovalState {
    UNAPPROVED_DRAFT,
}

/** Machine-readable fail-closed denial codes for external authoring operations. */
@Serializable
enum class MotionAuthoringDenialCode {
    FORBIDDEN_NOT_PRODUCT_OWNER,
    PERSONAL_DATA_PROHIBITED,
    INVALID_REQUEST,
    INVALID_SCRIPT,
    UNAPPROVED_CLAIM,
    INVALID_FACT_REFERENCE,
    UNSUPPORTED_OPERATION,
    REVISION_CONFLICT,
    DRAFT_NOT_FOUND,
    LIMIT_EXCEEDED,
    IDEMPOTENCY_CONFLICT,
}

object MotionAuthoringLimits {
    const val MAX_SUBJECTS_PER_QUERY = 25
    const val MAX_REVISIONS_PER_DRAFT = 50
    const val MAX_DRAFTS_PER_OWNER = 100
    const val MAX_PATCH_OPS_PER_REVISION = 20
    const val MAX_TOPIC_REF_LENGTH = 64
    const val MAX_IDEMPOTENCY_KEY_LENGTH = 64
    const val MAX_SUBJECT_KEY_LENGTH = 96
    const val MAX_METADATA_CHARS = 240

    val topicRefPattern = MotionLimits.refPattern
    val idempotencyKeyPattern = Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}")
    val draftIdPattern = Regex("[a-z0-9-]{8,64}")
    val sha256HexPattern = Regex("[0-9a-f]{64}")

    /** Subject prefixes that belong to private/personal user history and are prohibited in editorial authoring. */
    val forbiddenPersonalSubjectPrefixes: Set<String> = setOf(
        "user:",
        "personal:",
        "account:",
        "flight:",
        "visit:",
        "trip:",
        "history:",
        "wrapped:",
        "private:",
        "gps:",
        "booking:",
    )

    /** Only public catalogue subject namespaces may be queried by external editorial authoring. */
    val allowedPublicSubjectPrefixes: Set<String> = setOf(
        "set:",
        "airport:",
        "entity:",
        "route:",
    )
}

/** Pure text and subject boundary helpers that keep authored text and catalogue metadata inert. */
object MotionAuthoringTextPolicy {
    private val AIRPORT_SUBJECT = Regex("[A-Z0-9-]{1,16}")
    private val SET_SUBJECT = Regex("[A-Za-z0-9_-]{1,60}")
    private val ROUTE_SUBJECT = Regex("[A-Za-z0-9_-]{1,60}")
    private val ENTITY_SUBJECT = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    fun isBidiControl(c: Char): Boolean =
        c in '\u202A'..'\u202E' ||
            c in '\u2066'..'\u2069' ||
            c == '\u200E' ||
            c == '\u200F' ||
            c == '\u061C'

    /**
     * Plain inert Unicode text: valid UTF-16 surrogate pairs, no ISO control characters,
     * no Unicode BiDi override/isolate controls, and no angle brackets (`<` / `>`).
     */
    fun isInertPlainText(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val ch = text[index++]
            if (ch.isHighSurrogate()) {
                if (index == text.length || !text[index++].isLowSurrogate()) return false
            } else if (ch.isLowSurrogate() || ch.isISOControl() || isBidiControl(ch) || ch == '<' || ch == '>') {
                return false
            }
        }
        return true
    }

    /**
     * Normalizes catalogue metadata (source names, credits, methodology notes) into single-line
     * inert plain text by removing control/BiDi characters and collapsing whitespace.
     */
    fun sanitizeInertMetadata(text: String, maxLength: Int = MotionAuthoringLimits.MAX_METADATA_CHARS): String {
        if (text.isEmpty() || maxLength <= 0) return ""
        val out = StringBuilder(minOf(text.length, maxLength))
        var pendingSpace = false
        var index = 0
        while (index < text.length && out.length < maxLength) {
            val ch = text[index++]
            when {
                ch.isHighSurrogate() -> {
                    if (index < text.length && text[index].isLowSurrogate()) {
                        val low = text[index++]
                        if (pendingSpace && out.isNotEmpty() && out.length + 1 < maxLength) {
                            out.append(' ')
                        }
                        pendingSpace = false
                        if (out.length + 2 <= maxLength) {
                            out.append(ch).append(low)
                        } else {
                            break
                        }
                    }
                }
                ch.isLowSurrogate() || isBidiControl(ch) -> Unit
                ch.isISOControl() || ch.isWhitespace() || ch == '<' || ch == '>' -> pendingSpace = true
                else -> {
                    if (pendingSpace && out.isNotEmpty()) {
                        out.append(' ')
                        if (out.length >= maxLength) break
                    }
                    pendingSpace = false
                    out.append(ch)
                }
            }
        }
        return out.toString().trim()
    }

    fun isPersonalSubjectPrefix(subject: String): Boolean {
        val lowered = subject.lowercase()
        return MotionAuthoringLimits.forbiddenPersonalSubjectPrefixes.any { lowered.startsWith(it) }
    }

    fun isAllowedPublicSubject(subject: String): Boolean {
        if (subject.length !in 1..MotionAuthoringLimits.MAX_SUBJECT_KEY_LENGTH) return false
        if (subject.any { it.isISOControl() || it.isWhitespace() || isBidiControl(it) }) return false
        if ('|' in subject || ".." in subject || '/' in subject || '\\' in subject) return false
        if (isPersonalSubjectPrefix(subject)) return false
        return when {
            subject.startsWith("airport:") -> AIRPORT_SUBJECT.matches(subject.substringAfter(':'))
            subject.startsWith("set:") -> SET_SUBJECT.matches(subject.substringAfter(':'))
            subject.startsWith("route:") -> ROUTE_SUBJECT.matches(subject.substringAfter(':'))
            subject.startsWith("entity:") -> ENTITY_SUBJECT.matches(subject.substringAfter(':'))
            else -> false
        }
    }
}

data class MotionAuthoringFailure(
    val code: MotionAuthoringDenialCode,
    val message: String,
    val scriptErrors: List<MotionError> = emptyList(),
)

sealed interface MotionAuthoringResult<out T> {
    data class Success<T>(val value: T) : MotionAuthoringResult<T>
    data class Denied(val failure: MotionAuthoringFailure) : MotionAuthoringResult<Nothing>
}

data class MotionAuthoringCapabilities(
    val schemaVersion: Int,
    val capabilityVersion: String,
    val renderCapabilityVersion: String?,
    val schemaJson: String,
    val capabilitiesJson: String,
    val allowedOperations: Set<MotionAuthoringOperation>,
    val maxSubjectsPerQuery: Int,
    val maxScriptBytes: Int,
    val maxRevisionsPerDraft: Int,
    val maxDraftsPerOwner: Int,
    val maxPatchOpsPerRevision: Int,
    val aiProviderEnabled: Boolean = false,
    val renderEnabled: Boolean = false,
    val publishEnabled: Boolean = false,
    val personalDataAllowed: Boolean = false,
)

data class MotionAuthoringFactQuery(
    val subjects: Set<String>,
    val locale: String = "en",
)

data class MotionAuthoringFactAttribution(
    val factId: String,
    val sourceName: String,
    val sourceUrl: String,
    val license: String,
    val credit: String,
    val asOfIso: String,
    val rightsEvidenceUrl: String,
    val methodology: String,
    val reviewReference: String,
    val rightsNotes: String,
    val methodLabel: String,
    val inertDataOnly: Boolean = true,
)

data class MotionAuthoringExcludedFact(
    val subject: String,
    val attribute: String,
    val reason: String,
)

data class MotionAuthoringFactQueryResponse(
    val snapshot: MotionFactSnapshot,
    val snapshotHash: String,
    val attributions: List<MotionAuthoringFactAttribution>,
    val excluded: List<MotionAuthoringExcludedFact>,
)

data class MotionAuthoringValidateRequest(
    val scriptJson: String,
    val factSubjects: Set<String> = emptySet(),
    val locale: String = "en",
)

data class MotionAuthoringValidationResponse(
    val valid: Boolean,
    val canonicalHash: String?,
    val errors: List<MotionError>,
    val doctorReport: MotionDoctorReport,
    val factSnapshotHash: String,
    val excludedFacts: List<MotionAuthoringExcludedFact>,
)

data class MotionAuthoringCreateDraftRequest(
    val topicRef: String,
    val scriptJson: String,
    val factSubjects: Set<String> = emptySet(),
    val idempotencyKey: String? = null,
)

/** Safe typed revision operations; arbitrary code or untyped patch expressions are prohibited. */
@Serializable
sealed interface MotionAuthoringRevisionOp {
    @Serializable
    @SerialName("REPLACE_SCRIPT")
    data class ReplaceScript(val scriptJson: String) : MotionAuthoringRevisionOp

    @Serializable
    @SerialName("SET_FORMAT")
    data class SetFormat(val format: MotionFormat) : MotionAuthoringRevisionOp

    @Serializable
    @SerialName("SET_LOCALE")
    data class SetLocale(val locale: String) : MotionAuthoringRevisionOp

    @Serializable
    @SerialName("UPDATE_SCENE_FRAMES")
    data class UpdateSceneFrames(val sceneId: String, val frames: Int) : MotionAuthoringRevisionOp

    @Serializable
    @SerialName("UPDATE_EDITORIAL_TEXT")
    data class UpdateEditorialText(
        val sceneId: String,
        val nodeId: String,
        val spanIndex: Int,
        val text: String,
    ) : MotionAuthoringRevisionOp

    @Serializable
    @SerialName("REORDER_SCENES")
    data class ReorderScenes(val sceneIds: List<String>) : MotionAuthoringRevisionOp

    @Serializable
    @SerialName("REMOVE_SCENE")
    data class RemoveScene(val sceneId: String) : MotionAuthoringRevisionOp

    @Serializable
    @SerialName("UPDATE_CLAIM_REFS")
    data class UpdateClaimRefs(val claimRefs: List<String>) : MotionAuthoringRevisionOp
}

data class MotionAuthoringReviseDraftRequest(
    val draftId: String,
    val expectedRevision: Int,
    val expectedScriptHash: String? = null,
    val operations: List<MotionAuthoringRevisionOp>,
    val factSubjects: Set<String>? = null,
)

data class MotionAuthoringDraftRevision(
    val draftId: String,
    val topicRef: String,
    val revision: Int,
    val canonicalJson: String,
    val scriptHash: String,
    val factSnapshotHash: String,
    val factSubjects: Set<String>,
    val resolvedFactIds: Set<String>,
    val claimRefs: List<String>,
    val format: MotionFormat,
    val locale: String,
    val approvalState: MotionAuthoringApprovalState,
    val doctorReport: MotionDoctorReport,
    val createdAtEpochMillis: Long,
    val renderAllowed: Boolean = false,
    val publishAllowed: Boolean = false,
)

data class MotionAuthoringDraftStatus(
    val draftId: String,
    val topicRef: String,
    val currentRevision: Int,
    val scriptHash: String,
    val factSnapshotHash: String,
    val format: MotionFormat,
    val locale: String,
    val approvalState: MotionAuthoringApprovalState,
    val doctorStatus: MotionDoctorStatus,
    val errorCount: Int,
    val warnCount: Int,
    val revisionCount: Int,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val renderAllowed: Boolean = false,
    val publishAllowed: Boolean = false,
)
