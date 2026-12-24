package io.tripventory.motion.application.catalogue

import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFactLimits
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactProvenance
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPrivacyPreset
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringTextPolicy
import java.net.URI
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class PublicFactRequest(
    /** Canonical subject keys (e.g. `set:benelux`, `airport:ZUDC`); at most [MAX_SUBJECTS]. */
    val subjects: Set<String>,
    val locale: String = "en",
) {
    companion object { const val MAX_SUBJECTS = 25 }
}

data class PublicFactResolution(
    val snapshot: MotionFactSnapshot,
    val attributions: List<PublicFactAttribution>,
    val excluded: List<ExcludedFact>,
    val geometryByFactId: Map<String, EntityGeometryDto> = emptyMap(),
)

/**
 * Public-only fact resolver for editorial Motion stories (TV-516). Reads a bounded, in-memory review catalogue and reconciles it with public canonical data (no personal data) and emits the same typed [MotionFactSnapshot] contract as the personal path, with
 * [MotionPurpose.EDITORIAL_PUBLIC]. A row is used only with an allowed licence, credit, https source, a fresh as-of date
 * and, for time-sensitive claims, explicit editorial approval; anything else is excluded with a reason, never guessed.
 */
class MotionCatalogueFactResolver(
    records: List<PublicFactRecord>,
    private val canonical: PublicFactCanonicalLookup,
    private val clock: Clock = Clock.systemUTC(),
) {
    init {
        val keys = records.map { it.canonicalKey }
        require(keys.size == keys.toSet().size) { "Duplicate public fact key" }
        require(records.none { '|' in it.subject || '|' in it.attribute }) { "Subject/attribute must not contain '|'" }
    }
    private val bySubject = records.sortedBy { it.canonicalKey }.groupBy { it.subject }

    fun resolve(request: PublicFactRequest): PublicFactResolution {
        require(request.subjects.size <= PublicFactRequest.MAX_SUBJECTS) { "At most ${PublicFactRequest.MAX_SUBJECTS} subjects" }
        require(request.locale in MotionLimits.locales) { "Unsupported locale ${request.locale}" }
        require(request.subjects.all { it.length in 1..96 && it.none { c -> c.isISOControl() || c.isWhitespace() } }) { "Invalid subject key" }
        val today = LocalDate.now(clock)
        val excluded = ArrayList<ExcludedFact>()
        val facts = ArrayList<Pair<MotionFact, PublicFactAttribution>>()
        val geometry = LinkedHashMap<String, EntityGeometryDto>()
        var geometryPoints = 0
        for (subject in request.subjects.sorted()) {
            val rows = bySubject[subject]
            if (rows == null) { excluded += ExcludedFact(subject, "", PublicFactExclusion.UNKNOWN_SUBJECT); continue }
            for (r in rows) {
                val reason = reject(r, today)
                if (reason != null) { excluded += ExcludedFact(r.subject, r.attribute, reason); continue }
                if (r.valueType == PublicFactValueType.UNKNOWN) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.UNKNOWN_VALUE); continue }
                if (facts.size >= MotionFactLimits.MAX_FACTS) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.LIMIT_EXCEEDED); continue }
                val methodLabel = PublicFactLabels.get(request.locale, r.methodKey)
                if (methodLabel == null) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.INVALID); continue }
                val canonicalSubject = canonical.find(r, request.locale)
                if (canonicalSubject == null) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.CANONICAL_MISMATCH); continue }
                val asset = canonicalSubject.geometry
                if ((r.attribute == "geometry") != (asset != null)) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.CANONICAL_MISMATCH); continue }
                val pointCount = asset?.let { it.points.size + it.components.size + it.outlines.sumOf { ring -> ring.size } } ?: 0
                if (geometryPoints + pointCount > MAX_GEOMETRY_POINTS) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.LIMIT_EXCEEDED); continue }
                val id = MotionFactIds.derive(SALT, "${canonicalSubject.key}|${r.attribute}")
                if (facts.any { it.first.id == id }) { excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.INVALID); continue }
                val fact = MotionFact(
                    id = id,
                    kind = r.kind,
                    scope = MotionFactScope(r.scope),
                    precision = if (r.attribute == "elevation" && r.unit == "m") MotionFactPrecision.APPROXIMATE else MotionFactPrecision.EXACT,
                    value = when (r.valueType) {
                        PublicFactValueType.COUNT -> MotionFactValue.Count(requireNotNull(r.n), r.of)
                        PublicFactValueType.MEASURE -> MotionFactValue.Measure(requireNotNull(r.n), requireNotNull(r.unit))
                        PublicFactValueType.PRESENT -> MotionFactValue.Present
                        PublicFactValueType.UNKNOWN -> MotionFactValue.Unknown
                    },
                    methodKey = r.methodKey,
                    provenance = MotionFactProvenance(MotionFactSource.PUBLIC_CATALOGUE, r.version),
                    labelKey = r.labelKey,
                    label = PublicFactLabels.get(request.locale, r.labelKey) ?: canonicalSubject.label,
                    evidenceUrl = r.sourceUrl,
                )
                // Each candidate must pass the shared contract on its own; a malformed row is excluded, never fatal.
                val single = MotionFactSnapshot(MotionFactLimits.SCHEMA_VERSION, MotionPurpose.EDITORIAL_PUBLIC, request.locale, PRIVACY, listOf(fact))
                if (fact.label?.let { !MotionAuthoringTextPolicy.isInertPlainText(it) } == true || MotionFactValidator.validate(single).isNotEmpty()) {
                    excluded += ExcludedFact(r.subject, r.attribute, PublicFactExclusion.INVALID)
                    continue
                }
                asset?.let { geometry[id] = it; geometryPoints += pointCount }
                facts += fact to PublicFactAttribution(id, r.sourceName, r.sourceUrl, r.license, r.credit, r.asOf, r.rightsEvidenceUrl, r.methodology, r.reviewReference, r.rightsNotes, methodLabel)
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
        return PublicFactResolution(snapshot, sorted.map { it.second }, excluded.sortedWith(compareBy({ it.subject }, { it.attribute })), geometry.toSortedMap())
    }

    private fun reject(r: PublicFactRecord, today: LocalDate): PublicFactExclusion? {
        val valid = MotionFactLimits.keyPattern.matches(r.methodKey) && MotionFactLimits.keyPattern.matches(r.labelKey) &&
            MotionFactLimits.versionPattern.matches(r.version) && r.hasValidValueShape() &&
            (r.valueType != PublicFactValueType.MEASURE || r.unit in MotionFactLimits.units) &&
            r.label.isNotBlank() && r.label.length <= MotionFactLimits.MAX_LABEL_CHARS && r.sourceName.isNotBlank()
        return when {
            !valid -> PublicFactExclusion.INVALID
            r.license !in ALLOWED_LICENSES -> PublicFactExclusion.LICENSE_NOT_ALLOWED
            r.license in ATTRIBUTION_LICENSES && r.credit.isBlank() -> PublicFactExclusion.MISSING_CREDIT
            !safeHttps(r.sourceUrl) -> PublicFactExclusion.UNSAFE_SOURCE
            r.asOf.isAfter(today) -> PublicFactExclusion.INVALID
            ChronoUnit.DAYS.between(r.asOf, today) > (if (r.timeSensitive || r.scope == MotionFactScopeKind.CURRENT) 365L else 3650L) -> PublicFactExclusion.STALE
            (r.timeSensitive || r.scope == MotionFactScopeKind.CURRENT) && r.approval != PublicFactApproval.EDITORIAL_APPROVED -> PublicFactExclusion.NEEDS_EDITORIAL_APPROVAL
            r.verification != PublicFactVerification.VERIFIED || r.reviewReference.isBlank() || r.methodology.isBlank() -> PublicFactExclusion.UNVERIFIED
            !r.rightsApproved || !safeHttps(r.rightsEvidenceUrl) || (r.license == "ODbL-1.0" && r.rightsNotes.isBlank()) -> PublicFactExclusion.MISSING_RIGHTS_EVIDENCE
            else -> null
        }
    }

    private fun safeHttps(value: String): Boolean {
        if (value.length > MotionFactLimits.MAX_URL_CHARS || value.any { it.isWhitespace() || it.isISOControl() }) return false
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }

    companion object {
        private val PRIVACY = MotionPrivacyPolicy(preset = MotionPrivacyPreset.AGGREGATE, showNames = true)
        private const val MAX_GEOMETRY_POINTS = 50_000
        const val SALT = "motion-public-catalogue-v1"
        /** Licences compatible with freemium/commercial distribution (OD-13); anything else, incl. unknown, is excluded. */
        val ALLOWED_LICENSES = setOf("CC0", "PD", "CC-BY-4.0", "ODbL-1.0")
        val ATTRIBUTION_LICENSES = setOf("CC-BY-4.0", "ODbL-1.0")
    }
}
