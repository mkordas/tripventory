package io.tripventory.motion.application.catalogue

import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import java.time.LocalDate

enum class PublicFactValueType { COUNT, MEASURE, PRESENT, UNKNOWN }

enum class PublicFactVerification { PENDING, VERIFIED }

enum class PublicFactApproval { NONE, EDITORIAL_APPROVED }

/** One verified public fact row from `catalogue/motion-public-facts.tsv`; never personal data. */
data class PublicFactRecord(
    val subject: String,
    val attribute: String,
    val kind: MotionFactKind,
    val valueType: PublicFactValueType,
    val n: Long?,
    val of: Long?,
    val unit: String?,
    val scope: MotionFactScopeKind,
    val label: String,
    val labelKey: String,
    val methodKey: String,
    val version: String,
    val sourceUrl: String,
    val sourceName: String,
    val asOf: LocalDate,
    val license: String,
    val credit: String,
    val timeSensitive: Boolean,
    val approval: PublicFactApproval,
    val verification: PublicFactVerification = PublicFactVerification.PENDING,
    val rightsEvidenceUrl: String = "",
    val methodology: String = "",
    val reviewReference: String = "",
    val rightsApproved: Boolean = false,
    val rightsNotes: String = "",
    val assetSha256: String = "",
    val route: PublicRouteEvidence? = null,
) {
    /** Canonical key behind the opaque fact id: stable, never a localized label. */
    val canonicalKey: String get() = "$subject|$attribute"
}

/** Why a row was left out of a story; unknown or unverifiable claims are excluded, never guessed. */
enum class PublicFactExclusion {
    UNKNOWN_SUBJECT,
    LICENSE_NOT_ALLOWED,
    MISSING_CREDIT,
    UNSAFE_SOURCE,
    STALE,
    NEEDS_EDITORIAL_APPROVAL,
    UNVERIFIED,
    MISSING_RIGHTS_EVIDENCE,
    CANONICAL_MISMATCH,
    LIMIT_EXCEEDED,
    UNKNOWN_VALUE,
    INVALID,
    STALE_AIRLINE_LISTING,
    EXPIRED_SCHEDULE,
    SEASONAL_CLOSURE,
    MISSING_TIMETABLE,
    UNSUPPORTED_SCHEDULE,
    UNSUPPORTED_DISTANCE_METHOD,
    AMBIGUOUS_AIRPORT,
    UNREVIEWED_GLOBAL_SCOPE,
    UNSUPPORTED_SCOPE,
}

data class ExcludedFact(val subject: String, val attribute: String, val reason: PublicFactExclusion)

data class PublicFactAttribution(val factId: String, val sourceName: String, val sourceUrl: String, val license: String, val credit: String, val asOf: LocalDate, val rightsEvidenceUrl: String, val methodology: String, val reviewReference: String, val rightsNotes: String, val methodLabel: String)

/** No unused column may silently change or disappear from a claim. */
internal fun PublicFactRecord.hasValidValueShape(): Boolean = when (valueType) {
    PublicFactValueType.COUNT -> n != null && n >= 0 && unit == null && (of == null || of >= n) &&
        kind in setOf(MotionFactKind.COUNT, MotionFactKind.SET_PROGRESS, MotionFactKind.MEMBERSHIP, MotionFactKind.RECORD)
    PublicFactValueType.MEASURE -> when (kind) {
        MotionFactKind.DISTANCE -> n != null && n > 0 && of == null && unit in setOf("m", "km", "mi")
        else -> n != null && of == null && unit != null && (n >= 0 || (unit == "m" && kind == MotionFactKind.RECORD))
    }
    PublicFactValueType.PRESENT -> n == null && of == null && unit == null && kind in setOf(MotionFactKind.ENTITY, MotionFactKind.MEMBERSHIP)
    PublicFactValueType.UNKNOWN -> n == null && of == null && unit == null
}
