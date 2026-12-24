package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShareCachePolicyTest {
    @Test
    fun expiresOnlyOldIsolatedExports() {
        val name = "export-12345678-ABCD-1234-ABCD-1234567890ab"
        val day = 86_400_000L
        val now = day * 3
        assertTrue(ShareCachePolicy.expired(name, now - day - 1, now))
        assertFalse(ShareCachePolicy.expired(name, now - day, now))
        assertFalse(ShareCachePolicy.expired(name, now, now))
        assertFalse(ShareCachePolicy.expired(name, now + 1, now))
        assertFalse(ShareCachePolicy.expired(name, 0, now))
        assertFalse(ShareCachePolicy.expired("other-" + name, 1, now))
        assertFalse(ShareCachePolicy.expired("export-not-a-uuid", 1, now))
    }
}
