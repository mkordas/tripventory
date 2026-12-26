package io.tripventory.shared.domain.motion

import io.tripventory.shared.earth.EarthImageryPermissionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MotionEarthRightsTest {
    private val revision = "a".repeat(64)
    private val first = MotionEarthAssetObject(
        objectId = "earth-object-1",
        sha256 = "1".repeat(64),
        edition = "edition-2026-01",
        credit = "Imagery provider",
        modifiedVideoPermission = EarthImageryPermissionStatus.ALLOWED,
    )
    private val second = first.copy(objectId = "earth-object-2", sha256 = "2".repeat(64))

    @Test
    fun `canonical hash ignores object order and pins each asset fact`() {
        val assets = MotionEarthAssets(revision, listOf(first, second))
        assertEquals(
            MotionEarthRights.canonicalHash(assets),
            MotionEarthRights.canonicalHash(assets.copy(objects = listOf(second, first))),
        )
        listOf(
            first.copy(sha256 = "3".repeat(64)),
            first.copy(edition = "edition-2026-02"),
            first.copy(credit = "Different provider"),
            first.copy(modifiedVideoPermission = EarthImageryPermissionStatus.DENIED),
        ).forEach { changed ->
            assertTrue(
                MotionEarthRights.canonicalHash(assets) !=
                    MotionEarthRights.canonicalHash(assets.copy(objects = listOf(changed, second))),
            )
        }
    }

    @Test
    fun `validation accepts unchanged local assets for the pinned revision`() {
        val assets = MotionEarthAssets(revision, listOf(first, second))
        assertTrue(MotionEarthRights.validate(assets, revision, listOf(first, second)).isEmpty())
    }

    @Test
    fun `recheck blocks changed source revision rights and missing credit by object id`() {
        val assets = MotionEarthAssets(revision, listOf(first, second))
        val current = listOf(
            first.copy(sha256 = "3".repeat(64)),
            second.copy(modifiedVideoPermission = EarthImageryPermissionStatus.DENIED, credit = ""),
        )
        val issues = MotionEarthRights.validate(assets, "b".repeat(64), current)
        assertTrue(issues.contains(MotionEarthAssetIssue("earth-object-1", MotionEarthAssetIssueReason.REVISION_CHANGED)))
        assertTrue(issues.contains(MotionEarthAssetIssue("earth-object-1", MotionEarthAssetIssueReason.SOURCE_CHANGED)))
        assertTrue(issues.contains(MotionEarthAssetIssue("earth-object-2", MotionEarthAssetIssueReason.REVISION_CHANGED)))
        assertTrue(issues.contains(MotionEarthAssetIssue("earth-object-2", MotionEarthAssetIssueReason.CREDIT_MISSING)))
        assertTrue(issues.contains(MotionEarthAssetIssue("earth-object-2", MotionEarthAssetIssueReason.VIDEO_PERMISSION_NOT_ALLOWED)))
    }

    @Test
    fun `recheck blocks removed and malformed objects`() {
        val assets = MotionEarthAssets(
            revision,
            listOf(first, first.copy(objectId = ""), first.copy(objectId = "https://example.test/tile"), second),
        )
        val issues = MotionEarthRights.validate(assets, revision, listOf(first))
        assertTrue(issues.contains(MotionEarthAssetIssue("earth-object-2", MotionEarthAssetIssueReason.OBJECT_MISSING)))
        assertTrue(issues.contains(MotionEarthAssetIssue("", MotionEarthAssetIssueReason.INVALID_OBJECT)))
        assertTrue(issues.contains(MotionEarthAssetIssue("https://example.test/tile", MotionEarthAssetIssueReason.INVALID_OBJECT)))
    }
}
