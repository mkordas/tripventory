package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.options.BoundingBox
import java.time.Duration
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * Capture the real painted target after a layout/route transition. The semantic rectangle
 * can lead the canvas on software-rendered CI. A fixed geometric anchor and three matching
 * nonblank frames, with the pane and target checked again after every screenshot, admit one
 * physical gesture. No click retries, DOM activation or hidden navigation are used.
 */
internal fun Locator.requirePaintedRouteTarget(
    paneId: String? = null,
    bottomInset: Double = 0.0,
    minimumHeight: Double = 0.0,
    minimumStableMillis: Long = 700L,
): BoundingBox {
    require(bottomInset.isFinite() && bottomInset >= 0.0 && minimumHeight.isFinite() && minimumHeight >= 0.0 && minimumStableMillis >= 0)
    require(paneId == null || paneId.matches(Regex("[a-z0-9-]+")))
    val page = page()
    val deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos()
    fun remaining(cap: Double): Double? = ((deadline - System.nanoTime()) / 1e6)
        .takeIf { it > 0.0 }?.coerceIn(1.0, cap)
    // Resolve the exact target through Playwright's strict locator, then sample the
    // target, its unique clipping pane and browser viewport in one DOM layout read.
    // Separate boundingBox calls can straddle a Compose reflow under loaded Wasm.
    data class Geometry(val target: BoundingBox, val pane: BoundingBox, val viewport: BoundingBox)
    fun geometry(): Geometry? {
        val timeout = remaining(3000.0) ?: return null
        val raw = try {
            evaluate(
                """
                (element, paneId) => {
                    if (!element.isConnected || element.ownerDocument.defaultView !== window.top) return null;
                    const rect = node => {
                        if (!node.isConnected || !node.getClientRects().length ||
                            getComputedStyle(node).visibility !== 'visible' ||
                            node.closest('[inert], [aria-hidden=true]')) return null;
                        const r = node.getBoundingClientRect();
                        return [r.x, r.y, r.width, r.height];
                    };
                    const viewport = [0, 0, window.innerWidth, window.innerHeight];
                    const target = rect(element);
                    if (!target) return null;
                    if (paneId == null) return [...target, ...viewport, ...viewport];
                    const panes = element.getRootNode().querySelectorAll('#' + paneId);
                    if (panes.length !== 1) return null;
                    const pane = rect(panes[0]);
                    return pane ? [...target, ...pane, ...viewport] : null;
                }
                """.trimIndent(),
                paneId, Locator.EvaluateOptions().setTimeout(timeout),
            ) as? List<*> ?: return null
        } catch (_: TimeoutError) { return null }
        if (System.nanoTime() >= deadline || raw.size != 12) return null
        val values = raw.map { (it as? Number)?.toDouble()?.takeIf(Double::isFinite) ?: return null }
        fun box(offset: Int) = BoundingBox().apply {
            x = values[offset]; y = values[offset + 1]
            width = values[offset + 2]; height = values[offset + 3]
        }
        return Geometry(box(0), box(4), box(8))
    }
    fun same(a: BoundingBox?, b: BoundingBox) = a != null &&
        abs(a.x - b.x) < 1.0 && abs(a.y - b.y) < 1.0 &&
        abs(a.width - b.width) < 1.0 && abs(a.height - b.height) < 1.0
    var anchor: BoundingBox? = null
    var paneAnchor: BoundingBox? = null
    var viewportAnchor: BoundingBox? = null
    var previous: ByteArray? = null
    var stableSince = 0L
    var samples = 0
    var result: BoundingBox? = null
    fun reset() { anchor = null; paneAnchor = null; viewportAnchor = null; previous = null; samples = 0 }
    page.waitForCondition({
        val before = geometry()
        val target = before?.target
        val clip = before?.pane
        val viewport = before?.viewport
        if (target == null || clip == null || viewport == null || target.width <= 0.0 || target.height <= 0.0 ||
            clip.width <= 0.0 || clip.height <= 0.0 || viewport.width <= 0.0 || viewport.height <= 0.0 ||
            target.height < minimumHeight || target.x < maxOf(0.0, clip.x) ||
            target.x + target.width > minOf(viewport.width, clip.x + clip.width) ||
            target.y < maxOf(0.0, clip.y) ||
            target.y + target.height > minOf(viewport.height - bottomInset, clip.y + clip.height)
        ) {
            reset(); return@waitForCondition false
        }
        val timeout = remaining(2500.0) ?: return@waitForCondition false
        val frame = try {
            page.screenshot(Page.ScreenshotOptions().setTimeout(timeout)
                .setClip(target.x, target.y, target.width, target.height))
        } catch (_: TimeoutError) {
            reset(); return@waitForCondition false
        }
        val after = geometry()
        val current = after?.target
        val currentPane = after?.pane
        val currentViewport = after?.viewport
        if (current == null || currentPane == null || currentViewport == null ||
            !same(target, current) || !same(clip, currentPane) || !same(viewport, currentViewport)
        ) {
            reset(); return@waitForCondition false
        }
        if (!same(anchor, current) || !same(paneAnchor, currentPane) || !same(viewportAnchor, currentViewport) ||
            previous?.contentEquals(frame) != true
        ) {
            anchor = current; paneAnchor = currentPane; viewportAnchor = currentViewport
            previous = frame; samples = 1; stableSince = System.nanoTime()
            return@waitForCondition false
        }
        samples++
        if (samples < 3 || System.nanoTime() - stableSince < minimumStableMillis * 1_000_000L ||
            System.nanoTime() >= deadline) return@waitForCondition false
        val image = ImageIO.read(frame.inputStream()) ?: return@waitForCondition false
        val colors = mutableSetOf<Int>()
        for (y in 0 until image.height step 2) for (x in 0 until image.width step 2) {
            colors.add(image.getRGB(x, y))
            if (colors.size >= 8) break
        }
        if (colors.size < 8 || System.nanoTime() >= deadline) return@waitForCondition false
        result = current
        true
    }, Page.WaitForConditionOptions().setTimeout(30_000.0))
    return checkNotNull(result)
}

internal fun Locator.clickPaintedRouteTarget(paneId: String? = null, bottomInset: Double = 0.0) {
    val hit = requirePaintedRouteTarget(paneId, bottomInset)
    check(isEnabled()) { "Compose target is disabled: $this" }
    page().mouse().click(hit.x + hit.width / 2.0, hit.y + hit.height / 2.0)
}
