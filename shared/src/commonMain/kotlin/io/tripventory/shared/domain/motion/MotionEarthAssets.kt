package io.tripventory.shared.domain.motion

import io.tripventory.shared.earth.EarthImageryPermissionStatus

/** Local Earth objects approved for one immutable film project revision. */
data class MotionEarthAssetObject(
    val objectId: String,
    val sha256: String,
    val edition: String,
    val credit: String,
    val modifiedVideoPermission: EarthImageryPermissionStatus,
)

/** Contains only resolved local object facts; paths, URLs and display-cache references are not representable. */
data class MotionEarthAssets(
    val projectRevision: String,
    val objects: List<MotionEarthAssetObject>,
)

enum class MotionEarthAssetIssueReason {
    REVISION_CHANGED,
    INVALID_REVISION,
    OBJECT_MISSING,
    SOURCE_CHANGED,
    INVALID_OBJECT,
    VIDEO_PERMISSION_NOT_ALLOWED,
    CREDIT_MISSING,
}

data class MotionEarthAssetIssue(val objectId: String, val reason: MotionEarthAssetIssueReason)

/** Rights and content checks that must pass both when a film is prepared and immediately before encoding. */
object MotionEarthRights {
    private val sha256Pattern = Regex("[0-9a-f]{64}")
    private val revisionPattern = Regex("[0-9a-f]{64}")
    private val objectIdPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

    /** Stable across input list reordering, while pinning every object fact and the exact project revision. */
    fun canonicalHash(assets: MotionEarthAssets): String {
        val fields = buildList {
            add(assets.projectRevision)
            assets.objects.sortedBy { it.objectId }.forEach { asset ->
                add(asset.objectId)
                add(asset.sha256)
                add(asset.edition)
                add(asset.credit)
                add(asset.modifiedVideoPermission.name)
            }
        }
        val canonical = buildString {
            fields.forEach { append(it.length).append(':').append(it) }
        }
        return Sha256.hex(canonical.encodeToByteArray())
    }

    /** Rechecks pinned asset facts against current local facts before use. */
    fun validate(
        assets: MotionEarthAssets,
        currentProjectRevision: String,
        currentObjects: List<MotionEarthAssetObject>,
    ): List<MotionEarthAssetIssue> {
        val issues = ArrayList<MotionEarthAssetIssue>()
        val currentById = currentObjects.associateBy { it.objectId }
        val duplicateCurrentIds = currentObjects.groupingBy { it.objectId }.eachCount().filterValues { it > 1 }.keys
        val seen = HashSet<String>()

        assets.objects.forEach { pinned ->
            val id = pinned.objectId
            if (!objectIdPattern.matches(id) || !seen.add(id) || id in duplicateCurrentIds) {
                issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.INVALID_OBJECT)
                return@forEach
            }
            if (!revisionPattern.matches(assets.projectRevision) || !revisionPattern.matches(currentProjectRevision)) {
                issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.INVALID_REVISION)
            }
            if (assets.projectRevision != currentProjectRevision) {
                issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.REVISION_CHANGED)
            }
            if (!sha256Pattern.matches(pinned.sha256) || pinned.edition.isBlank()) {
                issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.INVALID_OBJECT)
            }
            if (pinned.credit.isBlank()) {
                issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.CREDIT_MISSING)
            }
            if (pinned.modifiedVideoPermission != EarthImageryPermissionStatus.ALLOWED) {
                issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.VIDEO_PERMISSION_NOT_ALLOWED)
            }

            val current = currentById[id]
            if (current == null) {
                issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.OBJECT_MISSING)
            } else if (pinned != current) {
                if (pinned.credit.isNotBlank() && current.credit.isBlank()) {
                    issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.CREDIT_MISSING)
                } else if (pinned.sha256 != current.sha256 || pinned.edition != current.edition ||
                    pinned.credit != current.credit || pinned.modifiedVideoPermission != current.modifiedVideoPermission
                ) {
                    issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.SOURCE_CHANGED)
                }
                if (current.modifiedVideoPermission != EarthImageryPermissionStatus.ALLOWED) {
                    issues += MotionEarthAssetIssue(id, MotionEarthAssetIssueReason.VIDEO_PERMISSION_NOT_ALLOWED)
                }
            }
        }
        return issues.distinct()
    }
}
