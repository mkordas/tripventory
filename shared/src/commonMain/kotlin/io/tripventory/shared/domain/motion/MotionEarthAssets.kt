package io.tripventory.shared.domain.motion

import io.tripventory.shared.earth.EarthImageryPermissionStatus
import kotlin.time.Instant

/** The trusted local resolver may attest a rights-manifest object; a tile/display cache never qualifies. */
enum class MotionEarthAssetOrigin { LOCAL_RIGHTS_MANIFEST, DISPLAY_CACHE, REMOTE, UNKNOWN }

/** Local resolved facts, not proof that the resolver actually read or licensed the bytes.
 * TV-1248 owns that resolution; no path, URL, or network request is part of this value. */
data class MotionEarthAssetObject(
    val objectId: String,
    val sha256: String,
    val edition: String,
    val credit: String,
    val modifiedVideoPermission: EarthImageryPermissionStatus,
    val origin: MotionEarthAssetOrigin,
    val sourceId: String,
    val manifestSha256: String,
    val byteCount: Long,
    /** Immutable acquisition timestamp of the rights evidence, not the time of each local file open. */
    val accessedAt: Instant,
    val editionExpiresAt: Instant,
    val diskPermission: EarthImageryPermissionStatus,
)

/** Manifest facts pinned to one exact film revision; validate requires the separate stored hash. */
data class MotionEarthAssets(
    val projectRevision: String,
    val objects: List<MotionEarthAssetObject>,
)

enum class MotionEarthAssetIssueReason {
    REVISION_CHANGED,
    INVALID_REVISION,
    PIN_CHANGED,
    TOO_MANY_OBJECTS,
    OBJECT_MISSING,
    UNREFERENCED_OBJECT,
    SOURCE_CHANGED,
    INVALID_OBJECT,
    NOT_LOCAL_RIGHTS_OBJECT,
    EDITION_NOT_CURRENT,
    VIDEO_PERMISSION_NOT_ALLOWED,
    DISK_PERMISSION_NOT_ALLOWED,
    CREDIT_MISSING,
}

/** Null objectId means a film-level problem (e.g. a changed empty film manifest). */
data class MotionEarthAssetIssue(val objectId: String?, val reason: MotionEarthAssetIssueReason)

/** Pure rights/content gate for preparation and immediate pre-encode recheck.
 * The caller must independently resolve actual local bytes and manifest rights at both points. */
object MotionEarthRights {
    const val MAX_OBJECTS = 4096
    private val sha256Pattern = Regex("[0-9a-f]{64}")
    private val objectIdPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

    /** Stable across reorder of valid unique object IDs; every rights fact is pinned. */
    fun canonicalHash(assets: MotionEarthAssets): String {
        require(assets.objects.size <= MAX_OBJECTS)
        val objects = assets.objects.toList()
        require(sha256Pattern.matches(assets.projectRevision))
        require(objects.size <= MAX_OBJECTS && objects.map { it.objectId }.distinct().size == objects.size)
        require(objects.all(::validObjectFields))
        val canonical = buildString {
            fun field(value: String) { append(value.length).append(':').append(value) }
            field("tripventory-motion-earth-assets-v1")
            field(assets.projectRevision)
            field(objects.size.toString())
            objects.sortedBy { it.objectId }.forEach { asset ->
                field(asset.objectId)
                field(asset.sha256)
                field(asset.edition)
                field(asset.credit)
                field(asset.modifiedVideoPermission.name)
                field(asset.origin.name)
                field(asset.sourceId)
                field(asset.manifestSha256)
                field(asset.byteCount.toString())
                field(asset.accessedAt.toString())
                field(asset.editionExpiresAt.toString())
                field(asset.diskPermission.name)
            }
        }
        return Sha256.hex(canonical.encodeToByteArray())
    }

    /** The required set is derived independently from the exact film's selected objects by
     * the shot planner. The expected hash is the one stored at preparation, not recomputed from
     * current assets at encoding. Extra unrelated current registry objects are not exported. */
    fun validate(
        assets: MotionEarthAssets,
        currentProjectRevision: String,
        currentObjects: List<MotionEarthAssetObject>,
        requiredObjectIds: Set<String>,
        expectedPinnedHash: String,
        now: Instant,
    ): List<MotionEarthAssetIssue> {
        if (assets.objects.size > MAX_OBJECTS || currentObjects.size > MAX_OBJECTS || requiredObjectIds.size > MAX_OBJECTS) {
            return listOf(MotionEarthAssetIssue(null, MotionEarthAssetIssueReason.TOO_MANY_OBJECTS))
        }
        val pinnedObjects = assets.objects.toList()
        val currentSnapshot = currentObjects.toList()
        val required = requiredObjectIds.toSet()
        val issues = mutableListOf<MotionEarthAssetIssue>()
        fun issue(id: String?, reason: MotionEarthAssetIssueReason) { issues += MotionEarthAssetIssue(id, reason) }
        // Even a film with no Earth objects must match the exact prepared film revision.
        val revisionTargets: List<String?> = if (pinnedObjects.isEmpty()) listOf(null) else pinnedObjects.map { it.objectId }
        if (!sha256Pattern.matches(assets.projectRevision) || !sha256Pattern.matches(currentProjectRevision)) {
            revisionTargets.forEach { issue(it, MotionEarthAssetIssueReason.INVALID_REVISION) }
        }
        if (assets.projectRevision != currentProjectRevision) {
            revisionTargets.forEach { issue(it, MotionEarthAssetIssueReason.REVISION_CHANGED) }
        }
        val actualHash = runCatching { canonicalHash(assets.copy(objects = pinnedObjects)) }.getOrNull()
        if (!sha256Pattern.matches(expectedPinnedHash) || actualHash != expectedPinnedHash) {
            issue(null, MotionEarthAssetIssueReason.PIN_CHANGED)
        }

        val pinnedIds = pinnedObjects.map { it.objectId }.toSet()
        required.sorted().forEach { id ->
            if (!objectIdPattern.matches(id)) issue(id, MotionEarthAssetIssueReason.INVALID_OBJECT)
            if (id !in pinnedIds) issue(id, MotionEarthAssetIssueReason.OBJECT_MISSING)
        }
        (pinnedIds - required).sorted().forEach { issue(it, MotionEarthAssetIssueReason.UNREFERENCED_OBJECT) }

        val currentById = currentSnapshot.associateBy { it.objectId }
        val duplicateCurrentIds = currentSnapshot.groupingBy { it.objectId }.eachCount().filterValues { it > 1 }.keys
        val seen = mutableSetOf<String>()
        fun checkObject(asset: MotionEarthAssetObject) {
            val id = asset.objectId
            if (!validObjectFields(asset)) issue(id, MotionEarthAssetIssueReason.INVALID_OBJECT)
            if (!validCredit(asset.credit)) issue(id, MotionEarthAssetIssueReason.CREDIT_MISSING)
            if (asset.origin != MotionEarthAssetOrigin.LOCAL_RIGHTS_MANIFEST) {
                issue(id, MotionEarthAssetIssueReason.NOT_LOCAL_RIGHTS_OBJECT)
            }
            if (asset.accessedAt > now || asset.editionExpiresAt <= now) {
                issue(id, MotionEarthAssetIssueReason.EDITION_NOT_CURRENT)
            }
            if (asset.modifiedVideoPermission != EarthImageryPermissionStatus.ALLOWED) {
                issue(id, MotionEarthAssetIssueReason.VIDEO_PERMISSION_NOT_ALLOWED)
            }
            if (asset.diskPermission != EarthImageryPermissionStatus.ALLOWED) {
                issue(id, MotionEarthAssetIssueReason.DISK_PERMISSION_NOT_ALLOWED)
            }
        }
        pinnedObjects.forEach { pinned ->
            val id = pinned.objectId
            if (!seen.add(id) || id in duplicateCurrentIds) {
                issue(id, MotionEarthAssetIssueReason.INVALID_OBJECT)
                return@forEach
            }
            checkObject(pinned)
            val current = currentById[id]
            if (current == null) {
                issue(id, MotionEarthAssetIssueReason.OBJECT_MISSING)
            } else {
                checkObject(current)
                if (pinned != current) issue(id, MotionEarthAssetIssueReason.SOURCE_CHANGED)
            }
        }
        return issues.distinct()
    }

    private fun validObjectFields(asset: MotionEarthAssetObject): Boolean =
        objectIdPattern.matches(asset.objectId) && objectIdPattern.matches(asset.sourceId) &&
            sha256Pattern.matches(asset.sha256) && sha256Pattern.matches(asset.manifestSha256) &&
            asset.byteCount > 0 && asset.accessedAt < asset.editionExpiresAt &&
            validText(asset.edition, 256) && validCredit(asset.credit)

    private fun validCredit(value: String): Boolean = validText(value, 512) && value.any { it.isLetterOrDigit() }

    /** Avoid ambiguous lossy UTF-8 hashes, invisible-only credits and embedded control/bidi overrides. */
    private fun validText(value: String, maxLength: Int): Boolean {
        if (value.length > maxLength || value.isBlank()) return false
        var index = 0
        while (index < value.length) {
            val code = value[index++].code
            if (code in 0..31 || code in 127..159 || code == 0x061c || code in 0x200e..0x200f ||
                code in 0x2028..0x202e || code in 0x2066..0x206f) return false
            if (code in 0xd800..0xdbff) {
                if (index == value.length || value[index++].code !in 0xdc00..0xdfff) return false
            } else if (code in 0xdc00..0xdfff) return false
        }
        return true
    }
}
