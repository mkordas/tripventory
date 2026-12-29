package io.tripventory.e2e

import com.microsoft.playwright.Page

/**
 * Explore can expose thousands of semantics nodes. Resolve the real control once,
 * then sample both bounds on the browser's clock instead of running a full
 * Playwright shadow-tree search for every frame. Do not scroll the map itself.
 */
internal fun Page.visibleExploreCenter(id: String): Pair<Double, Double> {
    val tool = locator("#$id")
    tool.waitFor()
    val point = tool.evaluate(
        """button => new Promise(resolve => {
            const root = button.getRootNode();
            const end = performance.now() + 15000;
            let anchor, since, samples;
            function sample(now) {
                if (now >= end) return resolve([]);
                const node = root.getElementById(button.id);
                const list = root.getElementById('main-scroll-list');
                const b = node?.getBoundingClientRect(), l = list?.getBoundingClientRect();
                if (node?.isConnected && list?.isConnected && b.width > 0 && b.height > 0 &&
                    !root.getElementById('offline-copy-notice') &&
                    node.getAttribute('aria-disabled') !== 'true' && getComputedStyle(node).visibility === 'visible' &&
                    b.top >= Math.max(0, l.top + 8) && b.bottom <= Math.min(innerHeight, l.bottom - 8) &&
                    b.left >= Math.max(0, l.left) && b.right <= Math.min(innerWidth, l.right)) {
                    const box = [b.x,b.y,b.width,b.height,l.x,l.y,l.width,l.height];
                    if (!anchor || box.some((v,i) => Math.abs(v - anchor[i]) >= 1)) {
                        anchor = box; since = now; samples = 0;
                    } else if (++samples >= 3 && now - since >= 350) {
                        return resolve([b.x + b.width / 2, b.y + b.height / 2]);
                    }
                } else anchor = null;
                requestAnimationFrame(sample);
            }
            requestAnimationFrame(sample);
        })""",
    ) as List<*>
    check(point.size == 2) { "Explore control did not settle inside its visible viewport: $id" }
    return (point[0] as Number).toDouble() to (point[1] as Number).toDouble()
}

internal fun Page.clickVisibleExploreTool(id: String, touch: Boolean = false) {
    val (x, y) = visibleExploreCenter(id)
    if (touch) touchscreen().tap(x, y) else mouse().click(x, y)
}
