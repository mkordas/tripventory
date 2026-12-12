package io.tripventory.motion.application.catalogue

import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import java.time.LocalDate

enum class PublicFactValueType { COUNT, MEASURE }

enum class PublicFactApproval { NONE, EDITORIAL_APPROVED }

/** One verified public fact row from `catalogue/motion-public-facts.tsv`; never personal data. */
data class PublicFactRecord(
    val subject: String,
    val attribute: String,
    val kind: MotionFactKind,
    val valueType: PublicFactValueType,
    val n: Long,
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
) {
    /** Canonical key behind the opaque fact id: stable, never a localized label. */
    val canonicalKey: String get() = "$subject|$attribute"
}

/** Why a row was left out of a story; unknown or unverifiable claims are excluded, never guessed. */
enum class PublicFactExclusion { UNKNOWN_SUBJECT, LICENSE_NOT_ALLOWED, MISSING_CREDIT, UNSAFE_SOURCE, STALE, NEEDS_EDITORIAL_APPROVAL, INVALID }

data class ExcludedFact(val subject: String, val attribute: String, val reason: PublicFactExclusion)

data class PublicFactAttribution(val factId: String, val sourceName: String, val sourceUrl: String, val license: String, val credit: String, val asOf: LocalDate)
