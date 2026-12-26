package io.tripventory.shared.domain.motion

import kotlinx.serialization.Serializable

/**
 * Typed motion fact snapshot contract (TV-534).
 *
 * Pure data: the redacted, bounded input a motion renderer may see. It is built by adapters (TV-504 local
 * Wrapped, TV-512 server, TV-516 editorial) and never loads data itself. Two shapes share one type but
 * different rules: [MotionPurpose.EDITORIAL_PUBLIC] snapshots may carry names and evidence; personal
 * snapshots ([MotionPurpose.PERSONAL_PRIVATE]) are structurally redacted: no free text, no evidence,
 * only locale keys and opaque ids. Unknown is a value of its own and never equals zero.
 */
@Serializable
data class MotionFactSnapshot(
    val schemaVersion: Int = MotionFactLimits.SCHEMA_VERSION,
    val purpose: MotionPurpose,
    val locale: String,
    val privacy: MotionPrivacyPolicy,
    val facts: List<MotionFact>,
) {
    val factIds: Set<String> get() = facts.mapTo(LinkedHashSet()) { it.id }
}

@Serializable
data class MotionFact(
    /** Opaque stable id, see [MotionFactIds]. Never a name, IATA code or localized label. */
    val id: String,
    val kind: MotionFactKind,
    val scope: MotionFactScope,
    val precision: MotionFactPrecision,
    val value: MotionFactValue,
    /** Locale-catalogue key of the methodology note, e.g. `motion.method.countries.un`. */
    val methodKey: String,
    val provenance: MotionFactProvenance,
    /** Locale-catalogue key naming the subject (always allowed). */
    val labelKey: String? = null,
    /** Literal display name; public editorial snapshots only, and only when `privacy.showNames`. */
    val label: String? = null,
    /** Public evidence URL; public editorial snapshots only. */
    val evidenceUrl: String? = null,
)

@Serializable
enum class MotionFactKind { COUNT, ENTITY, SET_PROGRESS, RECORD, DISTANCE, MEMBERSHIP }

@Serializable
enum class MotionFactScopeKind { LIFETIME, CURRENT, YEAR }

@Serializable
data class MotionFactScope(val kind: MotionFactScopeKind, val year: Int? = null)

/** How firmly the value is known; [UNKNOWN] pairs only with [MotionFactValue.Unknown]. */
@Serializable
enum class MotionFactPrecision { EXACT, APPROXIMATE, UNKNOWN }

@Serializable
enum class MotionFactSource { USER_CONFIRMED, DERIVED_READ_TIME, IMPORTED, PUBLIC_CATALOGUE, SYNTHETIC }

@Serializable
data class MotionFactProvenance(
    val source: MotionFactSource,
    /** Catalogue / rule version pin, e.g. `catalogue-2026.12`. Opaque, no free text. */
    val version: String,
)

@Serializable
sealed class MotionFactValue {
    /** A known count; zero is a real, known zero. */
    @Serializable
    @kotlinx.serialization.SerialName("COUNT")
    data class Count(val n: Long, val of: Long? = null) : MotionFactValue()

    /** A known measure in an integer unit (e.g. `km`). */
    @Serializable
    @kotlinx.serialization.SerialName("MEASURE")
    data class Measure(val amount: Long, val unit: String) : MotionFactValue()

    /** Nothing is shown about the subject beyond its [MotionFact.labelKey]. */
    @Serializable
    @kotlinx.serialization.SerialName("PRESENT")
    data object Present : MotionFactValue()

    /** Honest unknown: data absent, not loaded or not vetted. Never rendered as zero. */
    @Serializable
    @kotlinx.serialization.SerialName("UNKNOWN")
    data object Unknown : MotionFactValue()
}

object MotionFactLimits {
    const val SCHEMA_VERSION = 1
    const val MAX_FACTS = 500
    const val MAX_LABEL_CHARS = 80
    const val MAX_URL_CHARS = 200
    const val MAX_COUNT = 1_000_000_000L
    /** Locale-catalogue keys only: `motion.` prefix, so no free text can pose as a key. */
    val keyPattern = Regex("motion(\\.[A-Za-z][A-Za-z0-9]*){1,5}")
    val units: Set<String> = setOf("km", "mi", "m", "count", "pct")
    val versionPattern = Regex("(catalogue-[0-9]{4}\\.[0-9]{2}|synthetic-[0-9]{1,3})")
    val idPattern = Regex("f[0-9a-f]{20}")
}

/** Deterministic opaque ids: same canonical key and salt give the same id; the id reveals nothing. */
object MotionFactIds {
    /** @param canonicalKey stable canonical id (never a localized label); @param salt per-snapshot-family pin. */
    fun derive(salt: String, canonicalKey: String): String =
        "f" + Sha256.hex("$salt\u0000$canonicalKey".encodeToByteArray()).take(20)
}

object MotionFactValidator {
    fun validate(s: MotionFactSnapshot): List<MotionError> {
        val errors = ArrayList<MotionError>()
        fun err(path: String, code: MotionErrorCode, detail: String = "") { errors += MotionError(path, code, detail) }

        if (s.schemaVersion != MotionFactLimits.SCHEMA_VERSION) err("$.schemaVersion", MotionErrorCode.UNSUPPORTED_VERSION)
        if (s.locale !in MotionLimits.locales) err("$.locale", MotionErrorCode.UNSUPPORTED_LOCALE, s.locale)
        if (s.privacy.showIdentifiers) err("$.privacy.showIdentifiers", MotionErrorCode.PRIVACY_VIOLATION)
        if (s.facts.size > MotionFactLimits.MAX_FACTS) {
            err("$.facts", MotionErrorCode.TOO_MANY, "max ${MotionFactLimits.MAX_FACTS}")
        }
        val personal = s.purpose == MotionPurpose.PERSONAL_PRIVATE
        val seen = HashSet<String>()
        s.facts.take(MotionFactLimits.MAX_FACTS).forEachIndexed { i, f ->
            val b = "$.facts[$i]"
            when {
                !MotionFactLimits.idPattern.matches(f.id) -> err("$b.id", MotionErrorCode.UNSAFE_REFERENCE, "derived opaque id expected")
                !seen.add(f.id) -> err("$b.id", MotionErrorCode.DUPLICATE_ID, f.id)
            }
            if (!MotionFactLimits.keyPattern.matches(f.methodKey)) err("$b.methodKey", MotionErrorCode.INVALID_HEADLINE_KEY)
            if (f.labelKey != null && !MotionFactLimits.keyPattern.matches(f.labelKey)) {
                err("$b.labelKey", MotionErrorCode.INVALID_HEADLINE_KEY)
            }
            if (!MotionFactLimits.versionPattern.matches(f.provenance.version)) err("$b.provenance.version", MotionErrorCode.INVALID_ID)

            val yearOk = (f.scope.kind == MotionFactScopeKind.YEAR) == (f.scope.year != null) &&
                (f.scope.year == null || f.scope.year in 1900..2200)
            if (!yearOk) err("$b.scope", MotionErrorCode.INVALID_CONTEXT, "year iff YEAR scope")

            val unknownValue = f.value is MotionFactValue.Unknown
            if (unknownValue != (f.precision == MotionFactPrecision.UNKNOWN)) {
                err("$b.precision", MotionErrorCode.INVALID_CONTEXT, "UNKNOWN precision iff Unknown value")
            }
            when (val v = f.value) {
                is MotionFactValue.Count -> if (v.n !in 0..MotionFactLimits.MAX_COUNT || (v.of != null && v.of !in v.n..MotionFactLimits.MAX_COUNT)) {
                    err("$b.value", MotionErrorCode.OUT_OF_RANGE)
                }
                is MotionFactValue.Measure -> {
                    val minimum = if (!personal && v.unit == "m" && f.kind == MotionFactKind.RECORD) -MotionFactLimits.MAX_COUNT else 0L
                    if (v.amount !in minimum..MotionFactLimits.MAX_COUNT) err("$b.value.amount", MotionErrorCode.OUT_OF_RANGE)
                    if (v.unit !in MotionFactLimits.units) err("$b.value.unit", MotionErrorCode.INVALID_ENUM)
                }
                MotionFactValue.Present, MotionFactValue.Unknown -> Unit
            }

            // Redaction boundary: free text only for public editorial facts with names enabled.
            val textAllowed = !personal && s.privacy.showNames
            if (f.label != null) {
                when {
                    !textAllowed -> err("$b.label", MotionErrorCode.PRIVACY_VIOLATION, "literal label not allowed")
                    f.label.isBlank() || f.label.length > MotionFactLimits.MAX_LABEL_CHARS -> err("$b.label", MotionErrorCode.OUT_OF_RANGE)
                }
            }
            if (f.evidenceUrl != null) {
                when {
                    personal -> err("$b.evidenceUrl", MotionErrorCode.PRIVACY_VIOLATION, "no evidence on personal facts")
                    !f.evidenceUrl.startsWith("https://") || f.evidenceUrl.length > MotionFactLimits.MAX_URL_CHARS ||
                        f.evidenceUrl.any { it.isWhitespace() || it.code < 0x20 } ->
                        err("$b.evidenceUrl", MotionErrorCode.UNSAFE_REFERENCE)
                }
            }
            val source = f.provenance.source
            val sourceOk = when (source) {
                MotionFactSource.SYNTHETIC -> true // fixtures only; adapters never emit it
                MotionFactSource.PUBLIC_CATALOGUE -> !personal
                else -> personal // user-derived facts never enter public editorial snapshots
            }
            if (!sourceOk) err("$b.provenance.source", MotionErrorCode.PRIVACY_VIOLATION, "$source not allowed for ${s.purpose}")

            val value = f.value
            val shapeOk = value is MotionFactValue.Unknown || when (f.kind) {
                MotionFactKind.COUNT -> value is MotionFactValue.Count && value.of == null
                MotionFactKind.SET_PROGRESS -> value is MotionFactValue.Count && value.of != null
                MotionFactKind.MEMBERSHIP -> value is MotionFactValue.Count && value.of != null || value is MotionFactValue.Present
                MotionFactKind.DISTANCE -> value is MotionFactValue.Measure
                MotionFactKind.ENTITY -> value is MotionFactValue.Present
                MotionFactKind.RECORD -> value is MotionFactValue.Measure || value is MotionFactValue.Count
            }
            if (!shapeOk) err("$b.value", MotionErrorCode.INVALID_CONTEXT, "${f.kind} cannot hold this value")
        }
        return errors
    }

    /** Canonical, key-sorted JSON of a validated snapshot; stable across runs. */
    fun canonicalJson(s: MotionFactSnapshot): String =
        MotionCanonical.render(MotionCanonical.json.encodeToJsonElement(MotionFactSnapshot.serializer(), s))

    /** Decodes a canonical JSON snapshot returned by the server. */
    fun decodeCanonical(jsonText: String): MotionFactSnapshot =
        MotionCanonical.json.decodeFromString(MotionFactSnapshot.serializer(), jsonText)

    fun hash(s: MotionFactSnapshot): String = Sha256.hex(canonicalJson(s).encodeToByteArray())
}
