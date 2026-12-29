package io.tripventory.e2e

import com.microsoft.playwright.Page

internal fun waitForCollectionsAnchor(page: Page, mobileNavTop: Double? = null) {
    val list = page.locator("#main-scroll-list")
    // A direct Collections hash intentionally brings the legacy section heading
    // into view (normal tab entry opens the hub at the top). Wait for that real
    // anchor to settle before any wheel input; otherwise its delayed bringIntoView
    // can undo the user's scroll and move the click onto a different card.
    val anchor = page.locator("#explore-section-collections")
    val header = page.locator("#global-header")
    var priorAnchorY: Double? = null
    var stableAnchorSince = 0L
    page.waitForCondition {
        val viewport = list.boundingBox()
        val bounds = if (anchor.count() == 1) anchor.boundingBox() else null
        val headerBounds = if (header.count() == 1) header.boundingBox() else null
        val bottom = viewport?.let { minOf(it.y + it.height, mobileNavTop ?: Double.POSITIVE_INFINITY) }
        // The legacy section label must actually be on screen, not just mounted
        // in the accessibility tree. On a phone the top header must be out of view.
        if (viewport == null || bounds == null || bottom == null || bounds.height <= 0.0 ||
            bounds.y < viewport.y - 1.0 || bounds.y + bounds.height > bottom + 1.0 ||
            (mobileNavTop != null && headerBounds != null && headerBounds.y + headerBounds.height > viewport.y + 1.0)
        ) {
            priorAnchorY = null
            stableAnchorSince = 0L
            false
        } else {
            if (priorAnchorY == null || kotlin.math.abs(requireNotNull(priorAnchorY) - bounds.y) >= 1.0) {
                priorAnchorY = bounds.y
                stableAnchorSince = System.nanoTime()
            }
            System.nanoTime() - stableAnchorSince >= 350_000_000L
        }
    }
}
