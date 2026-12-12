package io.tripventory.motion.application.catalogue

import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFactLimits
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactProvenance
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPrivacyPreset
import io.tripventory.shared.domain.motion.MotionPurpose
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class PublicFactRequest(
    /** Canonical subject keys (e.g. `set:benelux`, `airport:ZUDC`); at most [MAX_SUBJECTS]. */
    val subjects: Set<String>,
    val today: LocalDate,
    val locale: String = "en",
    val maxAgeDays: Long = 3650,
    /** Time-sensitive claims (current memberships, rules) must be re-verified at least this recently. */
    val maxTimeSensitiveAgeDays: Long = 365,
) {
    companion object { const val MAX_SUBJECTS = 25 }
}

data class PublicFactResolution(
    val snapshot: MotionFactSnapshot,
    val attributions: List<PublicFactAttribution>,
    val excluded: List<ExcludedFact>,
)

/**
 * Public-only fact resolver for editorial Motion stories (TV-516). Reads a bounded, in-memory catalogue (no personal data,
 * no database) and emits the same typed [MotionFactSnapshot] contract as the personal path, with
 * [MotionPurpose.EDITORIAL_PUBLIC]. A row is used only with an allowed licence, credit, https source, a fresh as-of date
 * and, for time-sensitive claims, explicit editorial approval; anything else is excluded with a reason, never guessed.
 */
class MotionCatalogueFactResolver(private val records: List<PublicFactRecord>) {
    init {
        val keys = records.map { it.canonicalKey }
        require(keys.size == keys.toSet().size) { "Duplicate public fact key" }
        require(records.none { '|' in it.subject || '|' in it.attribute }) { "Subject/attribute must not contain '|'" }
    }
    private val bySubject = records.groupBy { it.subject }

    fun resolve(request: PublicFactRequest): PublicFactResolution {
        require(request.subjects.size <= PublicFactRequest.MAX_SUBJECTS) { "At most ${PublicFactRequest.MAX_SUBJECTS} subjects" }
        require(request.locale in MotionLimits.locales) { "Unsupported locale ${request.locale}" }
        val excluded = ArrayList<ExcludedFact>()
        val facts = ArrayList<Pair<MotionFact, PublicFactAttribution>>()
        for (subject in request.subjects.sorted()) {
            val rows = bySubject[subject]
            if (rows == null) { excluded += ExcludedFact(subject, "", PublicFactExclusion.UNKNOWN_SUBJECT); continue }
            for (r in rows) {
                val reason = reject(r, request)
                if (reason != null) { excluded += ExcludedFact(r.subject, r.attribute, reason); continue }
                val id = MotionFactIds.derive(SALT, r.canonicalKey)
                val fact = MotionFact(
                    id = id,
                    kind = r.kind,
                    scope = MotionFactScope(r.scope),
                    precision = MotionFactPrecision.EXACT,
                    value = when (r.valueType) {
                        PublicFactValueType.COUNT -> MotionFactValue.Count(r.n, r.of)
                        PublicFactValueType.MEASURE -> MotionFactValue.Measure(r.n, requireNotNull(r.unit))
                    },
                    methodKey = r.methodKey,
                    provenance = MotionFactProvenance(MotionFactSource.PUBLIC_CATALOGUE, r.version),
                    labelKey = r.labelKey,
                    label = r.label,
                    evidenceUrl = r.sourceUrl,
                )
                // Each candidate must pass the shared contract on its own; a malformed row is excluded, never fatal.
                val single = MotionFactSnapshot(MotionFactLimits.SCHEMA_VERSION, MotionPurpose.EDITORIAL_PUBLIC, request.locale, PRIVACY, listOf(fact))
                if (MotionFactValidator.validate(single).isNotEmpty()) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.INVALID); continue }
                if (facts.size >= MotionFactLimits.MAX_FACTS) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.INVALID); continue }
                facts += fact to PublicFactAttribution(id, r.sourceName, r.sourceUrl, r.license, r.credit, r.asOf)
            }
        }
        val sorted = facts.sortedBy { it.first.id }
        val snapshot = MotionFactSnapshot(
            purpose = MotionPurpose.EDITORIAL_PUBLIC,
            locale = request.locale,
            privacy = PRIVACY,
            facts = sorted.map { it.first },
        )
        val errors = MotionFactValidator.validate(snapshot)
        check(errors.isEmpty()) { "Resolved snapshot invalid: ${errors.take(3)}" }
        return PublicFactResolution(snapshot, sorted.map { it.second }, excluded.sortedWith(compareBy({ it.subject }, { it.attribute })))
    }

    private fun reject(r: PublicFactRecord, req: PublicFactRequest): PublicFactExclusion? {
        val valid = MotionFactLimits.keyPattern.matches(r.methodKey) && MotionFactLimits.keyPattern.matches(r.labelKey) &&
            MotionFactLimits.versionPattern.matches(r.version) && r.n >= 0 && (r.of == null || r.of >= r.n) &&
            (r.valueType != PublicFactValueType.MEASURE || r.unit in MotionFactLimits.units) &&
            r.label.length <= MotionFactLimits.MAX_LABEL_CHARS
        return when {
            !valid -> PublicFactExclusion.INVALID
            r.license !in ALLOWED_LICENSES -> PublicFactExclusion.LICENSE_NOT_ALLOWED
            r.license in ATTRIBUTION_LICENSES && r.credit.isBlank() -> PublicFactExclusion.MISSING_CREDIT
            !r.sourceUrl.startsWith("https://") || r.sourceUrl.length > MotionFactLimits.MAX_URL_CHARS ||
                r.sourceUrl.any { it.isWhitespace() } -> PublicFactExclusion.UNSAFE_SOURCE
            r.asOf.isAfter(req.today) -> PublicFactExclusion.INVALID
            ChronoUnit.DAYS.between(r.asOf, req.today) > (if (r.timeSensitive) req.maxTimeSensitiveAgeDays else req.maxAgeDays) -> PublicFactExclusion.STALE
            r.timeSensitive && r.approval != PublicFactApproval.EDITORIAL_APPROVED -> PublicFactExclusion.NEEDS_EDITORIAL_APPROVAL
            else -> null
        }
    }

    companion object {
        private val PRIVACY = MotionPrivacyPolicy(preset = MotionPrivacyPreset.AGGREGATE, showNames = true)
        const val SALT = "motion-public-catalogue-v1"
        /** Licences compatible with freemium/commercial distribution (OD-13); anything else, incl. unknown, is excluded. */
        val ALLOWED_LICENSES = setOf("CC0", "PD", "CC-BY-4.0", "ODbL-1.0")
        val ATTRIBUTION_LICENSES = setOf("CC-BY-4.0", "ODbL-1.0")
    }
}
