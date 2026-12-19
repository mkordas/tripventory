package io.tripventory.shared.explore.autovisit

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.GeoPoint
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the place's reviewed point represents (`EXPLORE_ARCHITECTURE.md#profiles`). */
@Serializable
enum class VisitPointRole { VISIT_ZONE, ENTRANCE, REPRESENTATIVE }

/** Why a reviewed profile is switched off. */
@Serializable
enum class VisitOffReason { UNSAFE, CLOSED, INACCESSIBLE }

/** Reviewed false-positive surface that a fix's accuracy disc must not touch. */
@Serializable
enum class VisitExclusionKind { ROAD, HOTEL, BUILDING, INACCESSIBLE, OTHER }

/** A circle in metres. Visit and suggestion circles carry the reviewed evidence that the whole circle is appropriate. */
@Serializable
data class VisitCircle(val lat: Double, val lon: Double, val radiusM: Double, val justification: String? = null)

/**
 * One geometry: either a [circle] or a polygon given as [rings] (outer ring then holes) of `[lon, lat]` positions.
 * A multipolygon is several zones. Rings crossing the antimeridian use continuous longitudes beyond ±180.
 */
@Serializable
data class VisitZone(val id: String, val circle: VisitCircle? = null, val rings: List<List<List<Double>>>? = null)

@Serializable
data class VisitExclusion(
    val id: String,
    val kind: VisitExclusionKind,
    val circle: VisitCircle? = null,
    val rings: List<List<List<Double>>>? = null
) {
    val zone: VisitZone get() = VisitZone(id, circle, rings)
}

@Serializable
data class VisitSource(val url: String, val licence: String, val attribution: String)

/**
 * Individually reviewed automatic-visit profile for one canonical place (TV-819).
 *
 * [mode] is the reviewed request; the effective mode is always resolved by [VisitModeResolver], which
 * caps it by class, transboundary, serial, large-area and geometry rules. [version] increases whenever
 * the reviewed content changes, so receipts can name the exact profile they were captured under.
 */
@Serializable
data class VisitProfile(
    val geoEntityId: String,
    val version: Int,
    val mode: AutoVisitMode,
    val pointRole: VisitPointRole,
    val offReason: VisitOffReason? = null,
    val visitZones: List<VisitZone> = emptyList(),
    val suggestionZones: List<VisitZone> = emptyList(),
    val exclusions: List<VisitExclusion> = emptyList(),
    /** The reviewer checked roads, adjacent hotels/buildings and inaccessible areas against [visitZones]. */
    val exclusionsReviewed: Boolean = false,
    val dwellSeconds: Int = DEFAULT_DWELL_SECONDS,
    val maxAccuracyM: Double = DEFAULT_MAX_ACCURACY_M,
    val maxSpeedMps: Double = DEFAULT_MAX_SPEED_MPS,
    /** Explicit reviewed overlap pairs; the relation must be declared on both profiles. */
    val compatibleWith: List<String> = emptyList(),
    val sources: List<VisitSource> = emptyList(),
    val reviewedOn: String? = null,
    val reviewer: String? = null
) {
    /** Structural, review and geometry problems; a profile with any problem resolves to `OFF`. */
    fun problems(): List<String> = buildList {
        if (!UUID.matches(geoEntityId)) add("geoEntityId is not a canonical UUID")
        if (version < 1) add("version must be >= 1")
        if (mode == AutoVisitMode.OFF) {
            if (visitZones.isNotEmpty() || suggestionZones.isNotEmpty()) add("OFF profile must not carry zones")
        } else {
            if (offReason != null) add("offReason is only valid for OFF")
            if (reviewedOn == null || !DATE.matches(reviewedOn)) add("reviewedOn must be an ISO date")
            if (reviewer.isNullOrBlank()) add("reviewer is required")
            if (sources.isEmpty()) add("at least one rights-checked source is required")
            sources.forEach { s ->
                if (!s.url.startsWith("https://")) add("source url must be https")
                if (s.licence.isBlank() || s.attribution.isBlank()) add("source licence and attribution are required")
            }
        }
        if (mode == AutoVisitMode.AUTO && visitZones.isEmpty()) add("AUTO requires a reviewed visit zone")
        if (mode == AutoVisitMode.SUGGEST && visitZones.isEmpty() && suggestionZones.isEmpty()) {
            add("SUGGEST requires a reviewed suggestion or visit zone")
        }
        val ids = (visitZones + suggestionZones).map { it.id } + exclusions.map { it.id }
        if (ids.any { it.isBlank() } || ids.toSet().size != ids.size) add("zone ids must be unique and non-blank")
        (visitZones + suggestionZones).forEach { z ->
            VisitGeometry.problem(z)?.let { add("zone ${z.id}: $it") }
            if (z.circle != null && z.circle.justification.isNullOrBlank()) add("zone ${z.id}: circle needs justification")
        }
        exclusions.forEach { e -> VisitGeometry.problem(e.zone)?.let { add("exclusion ${e.id}: $it") } }
        if (dwellSeconds !in 60..3_600) add("dwellSeconds out of range")
        if (!(maxAccuracyM in 5.0..50.0)) add("maxAccuracyM out of range")
        if (!(maxSpeedMps in 0.5..5.0)) add("maxSpeedMps out of range")
        if (compatibleWith.any { !UUID.matches(it) || it == geoEntityId } || compatibleWith.toSet().size != compatibleWith.size) {
            add("compatibleWith must list distinct other canonical ids")
        }
    }

    /**
     * True when the entire accuracy disc around [point] lies inside one of [zones] and is disjoint from every
     * reviewed exclusion. Invalid input or geometry is never inside.
     */
    fun containsDisc(point: GeoPoint, accuracyM: Double, zones: List<VisitZone> = visitZones): Boolean {
        if (!point.isValid || !accuracyM.isFinite() || accuracyM < 0.0) return false
        if (exclusions.any { VisitGeometry.problem(it.zone) != null || !VisitGeometry.discDisjoint(it.zone, point, accuracyM) }) {
            return false
        }
        return zones.any { VisitGeometry.problem(it) == null && VisitGeometry.discInside(it, point, accuracyM) }
    }

    /** Reviewed suggestion containment: any suggestion or visit zone, exclusions still apply. */
    fun suggestsAt(point: GeoPoint, accuracyM: Double): Boolean = containsDisc(point, accuracyM, suggestionZones + visitZones)

    companion object {
        const val DEFAULT_DWELL_SECONDS = 300
        const val DEFAULT_MAX_ACCURACY_M = 25.0
        const val DEFAULT_MAX_SPEED_MPS = 3.0
        private val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        private val DATE = Regex("^\\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])$")
    }
}

/** Defaults and the strongest mode a place class may ever reach (`gps-visit-classes.tsv`). */
data class VisitClass(
    val key: String,
    val maxMode: AutoVisitMode,
    val dwellSeconds: Int,
    val maxAccuracyM: Double,
    val maxSpeedMps: Double
)

/** Facts the resolver needs about the canonical place; read at snapshot time, never inferred. */
data class VisitPlaceFacts(
    val geoEntityId: String,
    val lifecycleStatus: String,
    val categoryCode: String?,
    val unescoKind: String?,
    val countryCount: Int,
    val componentCount: Int
) {
    /** Class key: the place category, else the UNESCO kind; null means no reviewed class applies. */
    val classKey: String?
        get() = categoryCode ?: unescoKind?.let { "UNESCO_$it" }
}

enum class VisitModeReason {
    QUALIFIED, NO_PROFILE, INVALID_PROFILE, NOT_ACTIVE, PROFILE_OFF, CLASS_OFF,
    UNREVIEWED_CLASS, CLASS_SUGGEST_ONLY, TRANSBOUNDARY, SERIAL, LARGE_AREA,
    REPRESENTATIVE_POINT, EXCLUSIONS_UNREVIEWED
}

/** Effective mode with its reason and the effective (strictest) thresholds. */
data class ResolvedVisitProfile(
    val mode: AutoVisitMode,
    val reason: VisitModeReason,
    val profile: VisitProfile?,
    val dwellSeconds: Int = VisitProfile.DEFAULT_DWELL_SECONDS,
    val maxAccuracyM: Double = VisitProfile.DEFAULT_MAX_ACCURACY_M,
    val maxSpeedMps: Double = VisitProfile.DEFAULT_MAX_SPEED_MPS
)

/** Pure resolution of the effective mode; class defaults alone never qualify anything. */
object VisitModeResolver {
    /** Zones whose extent exceeds this are large areas and stay suggestion-only. */
    const val LARGE_AREA_METERS = 1_500.0

    /**
     * [classCap] is the class maximum: the server passes the class from `gps-visit-classes.tsv`
     * (null = unreviewed class); a client re-checking a server-resolved profile passes its received mode.
     */
    fun resolve(profile: VisitProfile?, facts: VisitPlaceFacts, visitClass: VisitClass?, classCap: AutoVisitMode? = null): ResolvedVisitProfile {
        if (profile == null) return off(VisitModeReason.NO_PROFILE, null)
        if (profile.geoEntityId != facts.geoEntityId || profile.problems().isNotEmpty()) return off(VisitModeReason.INVALID_PROFILE, profile)
        if (facts.lifecycleStatus != "ACTIVE") return off(VisitModeReason.NOT_ACTIVE, profile)
        if (profile.mode == AutoVisitMode.OFF) return off(VisitModeReason.PROFILE_OFF, profile)
        val cap = classCap ?: visitClass?.maxMode
        if (cap == AutoVisitMode.OFF) return off(VisitModeReason.CLASS_OFF, profile)

        var mode = profile.mode
        var reason = VisitModeReason.QUALIFIED
        fun suggestOnly(why: VisitModeReason) {
            if (mode == AutoVisitMode.AUTO) {
                mode = AutoVisitMode.SUGGEST
                reason = why
            }
        }
        when {
            classCap == null && visitClass == null -> suggestOnly(VisitModeReason.UNREVIEWED_CLASS)
            cap == AutoVisitMode.SUGGEST -> suggestOnly(VisitModeReason.CLASS_SUGGEST_ONLY)
        }
        if (facts.countryCount > 1) suggestOnly(VisitModeReason.TRANSBOUNDARY)
        if (facts.componentCount > 1) suggestOnly(VisitModeReason.SERIAL)
        if (profile.pointRole == VisitPointRole.REPRESENTATIVE) suggestOnly(VisitModeReason.REPRESENTATIVE_POINT)
        if (!profile.exclusionsReviewed) suggestOnly(VisitModeReason.EXCLUSIONS_UNREVIEWED)
        if (profile.visitZones.any { VisitGeometry.extentMeters(it) > LARGE_AREA_METERS }) suggestOnly(VisitModeReason.LARGE_AREA)
        if (mode == AutoVisitMode.SUGGEST && profile.suggestionZones.isEmpty() && profile.visitZones.isEmpty()) {
            return off(VisitModeReason.INVALID_PROFILE, profile)
        }
        return ResolvedVisitProfile(
            mode = mode,
            reason = reason,
            profile = profile,
            dwellSeconds = maxOf(profile.dwellSeconds, visitClass?.dwellSeconds ?: profile.dwellSeconds),
            maxAccuracyM = minOf(profile.maxAccuracyM, visitClass?.maxAccuracyM ?: profile.maxAccuracyM),
            maxSpeedMps = minOf(profile.maxSpeedMps, visitClass?.maxSpeedMps ?: profile.maxSpeedMps)
        )
    }

    private fun off(reason: VisitModeReason, profile: VisitProfile?) = ResolvedVisitProfile(AutoVisitMode.OFF, reason, profile)
}

/** A loaded, versioned profile bundle. [version] is the content hash recorded in `gps-visit-profiles/index.json`. */
class VisitProfileBundle(
    val version: String,
    val classes: Map<String, VisitClass>,
    profiles: List<VisitProfile>
) {
    val profiles: Map<String, VisitProfile>

    init {
        require(version.isNotBlank()) { "profile bundle version is required" }
        val byId = profiles.associateBy { it.geoEntityId }
        require(byId.size == profiles.size) { "duplicate visit profile ids" }
        profiles.forEach { p ->
            p.compatibleWith.forEach { other ->
                require(byId[other]?.compatibleWith?.contains(p.geoEntityId) == true) {
                    "compatibility ${p.geoEntityId} -> $other must be declared on both profiles"
                }
            }
        }
        this.profiles = byId
    }

    fun resolve(facts: VisitPlaceFacts): ResolvedVisitProfile =
        VisitModeResolver.resolve(profiles[facts.geoEntityId], facts, facts.classKey?.let(classes::get))

    /** Explicit reviewed compatibility; overlapping places without it only suggest. */
    fun compatible(a: String, b: String): Boolean = profiles[a]?.compatibleWith?.contains(b) == true

    companion object {
        val CLASS_HEADER = listOf("class_key", "max_mode", "dwell_seconds", "max_accuracy_m", "max_speed_mps", "rationale")
        private val json = Json { ignoreUnknownKeys = false }

        fun parseClasses(tsv: String): Map<String, VisitClass> {
            val rows = tsv.lineSequence().filter { it.isNotBlank() }.map { it.split('\t') }.toList()
            require(rows.firstOrNull() == CLASS_HEADER) { "unexpected gps-visit-classes.tsv header" }
            val classes = rows.drop(1).map { c ->
                require(c.size == CLASS_HEADER.size && c[5].isNotBlank()) { "malformed class row ${c.firstOrNull()}" }
                VisitClass(
                    key = c[0],
                    maxMode = AutoVisitMode.valueOf(c[1]),
                    dwellSeconds = c[2].toInt(),
                    maxAccuracyM = c[3].toDouble(),
                    maxSpeedMps = c[4].toDouble()
                )
            }
            require(classes.map { it.key }.toSet().size == classes.size) { "duplicate class key" }
            return classes.associateBy { it.key }
        }

        /** Parses `gps-visit-profiles/index.json`, written by `scripts/generate-gps-visit-profiles.py`. */
        fun parseIndex(text: String): VisitProfileIndex = json.decodeFromString(VisitProfileIndex.serializer(), text)

        /** Parses one shard: `{"schemaVersion":1,"shard":"x","profiles":[...]}`. */
        fun parseShard(text: String): List<VisitProfile> = json.decodeFromString(VisitProfileShard.serializer(), text).also {
            require(it.schemaVersion == 1) { "unsupported visit profile schema ${it.schemaVersion}" }
            require(it.profiles.all { p -> p.geoEntityId.startsWith(it.shard) }) { "profile outside shard ${it.shard}" }
        }.profiles
    }
}

/** Generated bundle index: content version, shard names and per-profile version/content hash. */
@Serializable
data class VisitProfileIndex(
    val schemaVersion: Int,
    val bundleVersion: String,
    val shards: List<String>,
    val profiles: Map<String, IndexedVisitProfile>
)

@Serializable
data class IndexedVisitProfile(val version: Int, val sha256: String)

@Serializable
internal data class VisitProfileShard(val schemaVersion: Int, val shard: String, val profiles: List<VisitProfile>)
