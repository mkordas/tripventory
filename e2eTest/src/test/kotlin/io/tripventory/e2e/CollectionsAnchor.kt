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
    // The heading can be visible even before the relocation coroutine starts.
    // Wait for the product's actual completion marker, not a time-based guess.
    val settled = page.locator("#explore-collections-anchor-settled")
    val nodes = list.or(anchor).or(header).or(settled)
    var priorAnchorY: Double? = null
    var stableAnchorSince = 0L
    page.waitForCondition {
        // Read optional header and required controls atomically; lazy detachment can
        // otherwise block a boundingBox lookup after a successful count.
        val sample = nodes.evaluateAll("""(nodes) => {
            const rect = id => {
                const matching = nodes.filter(n => n.id === id && n.isConnected && n.getClientRects().length);
                if (matching.length !== 1) return [];
                const b = matching[0].getBoundingClientRect();
                return [b.y, b.height];
            };
            const list = rect("main-scroll-list"), anchor = rect("explore-section-collections");
            if (rect("explore-collections-anchor-settled").length !== 2) return [];
            const headers = nodes.filter(n => n.id === "global-header");
            if (list.length !== 2 || anchor.length !== 2 || headers.length > 1) return [];
            const header = rect("global-header");
            return [...list, ...anchor, ...header];
        }""") as? List<*> ?: return@waitForCondition false
        if (sample.size != 4 && sample.size != 6) {
            priorAnchorY = null
            stableAnchorSince = 0L
            return@waitForCondition false
        }
        val values = sample.map { (it as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return@waitForCondition false }
        data class VerticalBounds(val y: Double, val height: Double)
        val viewport = VerticalBounds(values[0], values[1])
        val bounds = VerticalBounds(values[2], values[3])
        val headerBounds = if (values.size == 6) VerticalBounds(values[4], values[5]) else null
        val bottom = minOf(viewport.y + viewport.height, mobileNavTop ?: Double.POSITIVE_INFINITY)
        // The legacy section label must actually be on screen, not just mounted
        // in the accessibility tree. On a phone the top header must be out of view.
        if (viewport.height <= 0.0 || bounds.height <= 0.0 ||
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
