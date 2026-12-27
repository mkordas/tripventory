package io.tripventory.shared.domain.motion

import io.tripventory.shared.earth.EarthImageryPermissionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

class MotionEarthRightsTest {
    private val revision = "a".repeat(64)
    private val accessed = Instant.parse("2026-12-01T00:00:00Z")
    private val now = Instant.parse("2026-12-26T00:00:00Z")
    private val expires = Instant.parse("2027-01-01T00:00:00Z")
    private val first = MotionEarthAssetObject(
        objectId = "earth-object-1",
        sha256 = "1".repeat(64),
        edition = "edition-2026-01",
        credit = "Imagery provider",
        modifiedVideoPermission = EarthImageryPermissionStatus.ALLOWED,
        origin = MotionEarthAssetOrigin.LOCAL_RIGHTS_MANIFEST,
        sourceId = "local-imagery",
        manifestSha256 = "f".repeat(64),
        byteCount = 512,
        accessedAt = accessed,
        editionExpiresAt = expires,
        diskPermission = EarthImageryPermissionStatus.ALLOWED,
    )
    private val second = first.copy(objectId = "earth-object-2", sha256 = "2".repeat(64))
    private val ids = setOf(first.objectId, second.objectId)

    private fun validate(
        assets: MotionEarthAssets, current: List<MotionEarthAssetObject>,
        currentRevision: String = revision, required: Set<String> = assets.objects.map { it.objectId }.toSet(),
        pin: String = MotionEarthRights.canonicalHash(assets), time: Instant = now,
    ) = MotionEarthRights.validate(assets, currentRevision, current, required, pin, time)

    @Test
    fun `canonical hash ignores object order and pins each asset fact`() {
        val assets = MotionEarthAssets(revision, listOf(first, second))
        assertEquals(MotionEarthRights.canonicalHash(assets),
            MotionEarthRights.canonicalHash(assets.copy(objects = listOf(second, first))))
        listOf(
            first.copy(sha256 = "3".repeat(64)),
            first.copy(edition = "edition-2026-02"),
            first.copy(credit = "Different provider"),
            first.copy(modifiedVideoPermission = EarthImageryPermissionStatus.DENIED),
            first.copy(origin = MotionEarthAssetOrigin.DISPLAY_CACHE),
            first.copy(sourceId = "other-source"),
            first.copy(manifestSha256 = "e".repeat(64)),
            first.copy(byteCount = 513),
            first.copy(accessedAt = now),
            first.copy(editionExpiresAt = Instant.parse("2027-02-01T00:00:00Z")),
            first.copy(diskPermission = EarthImageryPermissionStatus.DENIED),
        ).forEach { changed ->
            assertTrue(MotionEarthRights.canonicalHash(assets) !=
                MotionEarthRights.canonicalHash(assets.copy(objects = listOf(changed, second))))
        }
    }

    @Test
    fun `validation accepts unchanged local rights facts for the pinned exact revision`() {
        val assets = MotionEarthAssets(revision, listOf(first, second))
        assertTrue(validate(assets,listOf(second,first),required=ids).isEmpty())
    }

    @Test
    fun `changed or invalid film revision cannot pass with an empty manifest`() {
        val empty = MotionEarthAssets(revision, emptyList())
        assertTrue(validate(empty,emptyList()).isEmpty())
        assertTrue(validate(empty,emptyList(),currentRevision="b".repeat(64)).contains(
            MotionEarthAssetIssue(null,MotionEarthAssetIssueReason.REVISION_CHANGED)))
        val invalid = empty.copy(projectRevision = "invalid")
        assertTrue(validate(invalid,emptyList(),currentRevision="invalid",pin="0".repeat(64)).contains(
            MotionEarthAssetIssue(null,MotionEarthAssetIssueReason.INVALID_REVISION)))
    }

    @Test
    fun `independent required ids and stored hash prevent omitted or silently changed pinned objects`() {
        val original = MotionEarthAssets(revision,listOf(first,second))
        val pin = MotionEarthRights.canonicalHash(original)
        val missing = original.copy(objects=listOf(first))
        val omittedIssues = validate(missing,listOf(first,second),required=ids,pin=pin)
        assertTrue(omittedIssues.contains(MotionEarthAssetIssue(second.objectId,MotionEarthAssetIssueReason.OBJECT_MISSING)))
        assertTrue(omittedIssues.contains(MotionEarthAssetIssue(null,MotionEarthAssetIssueReason.PIN_CHANGED)))
        assertTrue(validate(original,listOf(first,second),required=setOf(first.objectId),pin=pin).contains(
            MotionEarthAssetIssue(second.objectId,MotionEarthAssetIssueReason.UNREFERENCED_OBJECT)))
        val changed = first.copy(sha256="3".repeat(64))
        val altered = original.copy(objects=listOf(changed,second))
        assertTrue(validate(altered,listOf(changed,second),required=ids,pin=pin).contains(
            MotionEarthAssetIssue(null,MotionEarthAssetIssueReason.PIN_CHANGED)))
    }

    @Test
    fun `recheck blocks changed source revision rights and missing credit by object id`() {
        val assets = MotionEarthAssets(revision,listOf(first,second))
        val current = listOf(first.copy(sha256="3".repeat(64)),
            second.copy(modifiedVideoPermission=EarthImageryPermissionStatus.DENIED,credit=""))
        val issues = validate(assets,current,currentRevision="b".repeat(64))
        assertTrue(issues.contains(MotionEarthAssetIssue(first.objectId,MotionEarthAssetIssueReason.REVISION_CHANGED)))
        assertTrue(issues.contains(MotionEarthAssetIssue(first.objectId,MotionEarthAssetIssueReason.SOURCE_CHANGED)))
        assertTrue(issues.contains(MotionEarthAssetIssue(second.objectId,MotionEarthAssetIssueReason.CREDIT_MISSING)))
        assertTrue(issues.contains(MotionEarthAssetIssue(second.objectId,MotionEarthAssetIssueReason.VIDEO_PERMISSION_NOT_ALLOWED)))
    }

    @Test
    fun `expired and future dated rights fail even when hashes and facts match`() {
        val assets = MotionEarthAssets(revision,listOf(first))
        for (time in listOf(expires, Instant.parse("2027-01-01T00:00:01Z"), Instant.parse("2026-11-30T00:00:00Z"))) {
            assertTrue(validate(assets,listOf(first),time=time).contains(
                MotionEarthAssetIssue(first.objectId,MotionEarthAssetIssueReason.EDITION_NOT_CURRENT)))
        }
        assertTrue(validate(assets,listOf(first),time=accessed).isEmpty())
    }

    @Test
    fun `display cache remote and unknown origin cannot claim local rights and both permissions must allow`() {
        for (origin in listOf(MotionEarthAssetOrigin.DISPLAY_CACHE,MotionEarthAssetOrigin.REMOTE,MotionEarthAssetOrigin.UNKNOWN)) {
            val objectFacts = first.copy(origin=origin)
            val assets = MotionEarthAssets(revision,listOf(objectFacts))
            assertTrue(validate(assets,listOf(objectFacts)).contains(
                MotionEarthAssetIssue(first.objectId,MotionEarthAssetIssueReason.NOT_LOCAL_RIGHTS_OBJECT)))
        }
        for (permission in listOf(EarthImageryPermissionStatus.DENIED,EarthImageryPermissionStatus.UNKNOWN)) {
            val noDisk = first.copy(diskPermission=permission)
            val noVideo = second.copy(modifiedVideoPermission=permission)
            val assets = MotionEarthAssets(revision,listOf(noDisk,noVideo))
            val issues = validate(assets,listOf(noDisk,noVideo))
            assertTrue(issues.contains(MotionEarthAssetIssue(first.objectId,MotionEarthAssetIssueReason.DISK_PERMISSION_NOT_ALLOWED)))
            assertTrue(issues.contains(MotionEarthAssetIssue(second.objectId,MotionEarthAssetIssueReason.VIDEO_PERMISSION_NOT_ALLOWED)))
        }
    }

    @Test
    fun `nonvisible or malformed credit and invalid identity bounds cannot produce a valid pin`() {
        val good = MotionEarthAssets(revision,listOf(first))
        val pin = MotionEarthRights.canonicalHash(good)
        for (credit in listOf(" ", "\u200b", "\u0000Provider", "Provider\u202e", "\ud800", "a".repeat(513))) {
            val invalid = first.copy(credit=credit)
            val assets = good.copy(objects=listOf(invalid))
            assertFailsWith<IllegalArgumentException> { MotionEarthRights.canonicalHash(assets) }
            assertTrue(validate(assets,listOf(invalid),pin=pin).contains(
                MotionEarthAssetIssue(first.objectId,MotionEarthAssetIssueReason.CREDIT_MISSING)))
        }
        for (invalid in listOf(first.copy(objectId="https://example.test/tile"),first.copy(sourceId="remote/path"),
            first.copy(objectId="a".repeat(129)),first.copy(byteCount=0),first.copy(manifestSha256="bad"))) {
            val assets=good.copy(objects=listOf(invalid))
            assertFailsWith<IllegalArgumentException> { MotionEarthRights.canonicalHash(assets) }
            assertTrue(validate(assets,listOf(invalid),pin=pin).contains(
                MotionEarthAssetIssue(invalid.objectId,MotionEarthAssetIssueReason.INVALID_OBJECT)))
        }
    }

    @Test
    fun `bidi controls and line separators are rejected but natural RTL credit is accepted`() {
        val valid = MotionEarthAssets(revision,listOf(first))
        val pin = MotionEarthRights.canonicalHash(valid)
        val controls = listOf(0x061c) + (0x200e..0x200f) + (0x2028..0x202e) + (0x2066..0x206f)
        for (code in controls) {
            val mixed = first.copy(credit="Provider"+code.toChar()+" credit")
            val assets = valid.copy(objects = listOf(mixed))
            assertFailsWith<IllegalArgumentException> { MotionEarthRights.canonicalHash(assets) }
            assertTrue(validate(assets,listOf(mixed),pin=pin).contains(
                MotionEarthAssetIssue(first.objectId,MotionEarthAssetIssueReason.CREDIT_MISSING)),
                "Control U+"+code.toString(16))
        }
        for (credit in listOf("الصور الجوية","תצלומי אוויר")) {
            val rtl = first.copy(credit=credit)
            val assets = valid.copy(objects=listOf(rtl))
            assertTrue(validate(assets,listOf(rtl)).isEmpty())
        }
    }

    @Test
    fun `duplicate missing and oversized sets fail closed without accepting arbitrary ordering`() {
        val assets = MotionEarthAssets(revision,listOf(first,second))
        val issues = validate(assets,listOf(first,first))
        assertTrue(issues.contains(MotionEarthAssetIssue(first.objectId,MotionEarthAssetIssueReason.INVALID_OBJECT)))
        assertTrue(issues.contains(MotionEarthAssetIssue(second.objectId,MotionEarthAssetIssueReason.OBJECT_MISSING)))
        val duplicate=assets.copy(objects=listOf(first,first))
        assertFailsWith<IllegalArgumentException> { MotionEarthRights.canonicalHash(duplicate) }
        assertTrue(validate(duplicate,listOf(first),pin=MotionEarthRights.canonicalHash(assets)).contains(
            MotionEarthAssetIssue(first.objectId,MotionEarthAssetIssueReason.INVALID_OBJECT)))
        val tooMany=(0..MotionEarthRights.MAX_OBJECTS).map { "object-$it" }.toSet()
        assertTrue(validate(assets,listOf(first,second),required=tooMany).contains(
            MotionEarthAssetIssue(null,MotionEarthAssetIssueReason.TOO_MANY_OBJECTS)))
    }
}
