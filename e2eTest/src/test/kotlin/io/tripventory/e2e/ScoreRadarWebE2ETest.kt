package io.tripventory.e2e

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.BoundingBox
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The inline score radar turns, magnifies and resets in place, and never takes scrolling from the page. */
class ScoreRadarWebE2ETest : WebE2ESupport() {
    private val radar get() = page.locator("#sight-score-radar")

    @Test
    @Tag("smoke")
    fun `mouse turns magnifies and resets the radar while the wheel scrolls the page`() = withFailureArtifact {
        val box = openRadar()
        settledPixels(box)
        captureEvidence("sight-score-radar-rest-wide")
        // Mouse releases focus the chart and its rounded focus ring reaches the clip corners.
        // Compare equal focus states: the post-reset chart must be pixel-identical to this
        // actual focused canonical pose, without hiding any part of the 3D geometry.
        page.mouse().click(box.centerX, box.centerY)
        val rest = settledPixels(box)

        page.mouse().move(box.centerX, box.centerY)
        page.mouse().down()
        for (step in 1..10) page.mouse().move(box.centerX + step * 6, box.centerY + step * 3)
        page.mouse().up()
        val turned = settledPixels(box)
        assertFalse(rest.contentEquals(turned), "Dragging did not turn the radar")
        assertInPlace(box)
        captureEvidence("sight-score-radar-turned-wide")

        page.mouse().move(box.centerX, box.centerY)
        page.keyboard().down("Control")
        repeat(6) { page.mouse().wheel(0.0, -100.0) }
        page.keyboard().up("Control")
        assertFalse(turned.contentEquals(settledPixels(box)), "Ctrl + wheel did not magnify the radar")
        assertInPlace(box)
        captureEvidence("sight-score-radar-zoomed-wide")

        page.mouse().dblclick(box.centerX, box.centerY)
        assertArrayEquals(rest, settledPixels(box), "Double click must restore the exact resting view")

        // No Tab or programmatic DOM focus: the chart itself must focus after a real mouse click.
        page.mouse().click(box.centerX, box.centerY)
        page.keyboard().press("ArrowRight")
        val keyTurn = settledPixels(box)
        assertFalse(rest.contentEquals(keyTurn), "Arrow key did not turn the chart after click")
        page.keyboard().press("Equal")
        assertFalse(keyTurn.contentEquals(settledPixels(box)), "Plus key did not magnify the chart")
        page.keyboard().press("Home")
        assertArrayEquals(rest, settledPixels(box), "Home must restore the exact resting view")
        assertInPlace(box)

        page.mouse().wheel(0.0, 60.0)
        page.waitForCondition { bounds().y < box.y - 20 }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `touch turns and pinches the radar while a vertical swipe scrolls the page`() = withFailureArtifact {
        val box = openRadar()
        val rest = settledPixels(box)
        captureEvidence("sight-score-radar-rest-phone")

        touch(listOf(0.0 to 0.0), listOf(70.0 to 30.0), box)
        val turned = settledPixels(box)
        assertFalse(rest.contentEquals(turned), "A sideways drag did not turn the radar")
        assertInPlace(box)
        captureEvidence("sight-score-radar-turned-phone")

        touch(listOf(-20.0 to 0.0, 20.0 to 0.0), listOf(-60.0 to 0.0, 60.0 to 0.0), box)
        assertFalse(turned.contentEquals(settledPixels(box)), "A pinch did not magnify the radar")
        assertInPlace(box)
        captureEvidence("sight-score-radar-zoomed-phone")

        page.touchscreen().tap(box.centerX, box.centerY)
        page.touchscreen().tap(box.centerX, box.centerY)
        assertArrayEquals(rest, settledPixels(box), "Double tap must restore the exact resting view")

        touch(listOf(0.0 to 40.0), listOf(0.0 to -60.0), box)
        page.waitForCondition { bounds().y < box.y - 20 }

        if (evidenceRequested("sight-score-radar-rest-compact")) {
            page.setViewportSize(360, 800)
            page.waitForCondition {
                val list = page.locator("#main-scroll-list").boundingBox()
                list != null && list.width <= 361.0
            }
            val compact = locateRadar()
            settledPixels(compact)
            captureEvidence("sight-score-radar-rest-compact")
        }
    }

    private fun openRadar(): BoundingBox {
        page.navigate("$webBaseUrl/#/explore/d6347f0c-a9dc-8e1b-dc49-837ce4a3035e")
        return locateRadar()
    }

    private fun locateRadar(): BoundingBox {
        radar.waitFor()
        // The entire chart must be above the fixed mobile navigation, not just DOM-visible.
        val mobile = requireNotNull(page.viewportSize()).width < 600
        val bottomInset = if (mobile) 96.0 else 0.0
        radar.scrollComposeInMainList(browserBottomInset = bottomInset)
        assertThat(radar).isVisible()
        val hint = page.locator("#sight-score-radar-hint")
        assertThat(hint).containsText(if (mobile) "pinch to zoom" else "Ctrl/Cmd + wheel to zoom")
        val box = bounds()
        assertTrue(box.width > 200 && box.height > 180, "Radar lost its footprint: ${box.width} x ${box.height}")
        assertTrue(box.y >= 0 && box.y + box.height <= requireNotNull(page.viewportSize()).height - bottomInset,
            "Radar is behind fixed chrome: $box")
        return box
    }

    private fun bounds(): BoundingBox = checkNotNull(radar.boundingBox())

    private val BoundingBox.centerX get() = x + width / 2
    private val BoundingBox.centerY get() = y + height / 2

    private fun assertInPlace(box: BoundingBox) {
        val now = bounds()
        assertEquals(listOf(box.x, box.y, box.width, box.height), listOf(now.x, now.y, now.width, now.height),
            "Manipulating the radar moved or resized its place on the page")
    }

    /** The canvas has no DOM state for the pose, so wait for three identical consecutive frames. */
    private fun settledPixels(box: BoundingBox): ByteArray {
        var previous: ByteArray? = null
        var current = ByteArray(0)
        var stable = 0
        page.waitForCondition {
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            previous = current
            // Compare interior chart pixels; desktop callers also keep the focus state identical.
            val inset = 5.0
            current = page.screenshot(Page.ScreenshotOptions().setClip(
                box.x + inset, box.y + inset, box.width - 2 * inset, box.height - 2 * inset,
            ))
            stable = if (current.contentEquals(previous)) stable + 1 else 0
            stable >= 2
        }
        return current
    }

    /** Real browser touches, relative to the radar center. */
    private fun touch(from: List<Pair<Double, Double>>, to: List<Pair<Double, Double>>, box: BoundingBox) {
        val devtools = page.context().newCDPSession(page)
        fun send(type: String, progress: Double?) = devtools.send("Input.dispatchTouchEvent", JsonObject().apply {
            addProperty("type", type)
            add("touchPoints", JsonArray().apply {
                if (progress != null) from.zip(to).forEachIndexed { id, (start, end) ->
                    add(JsonObject().apply {
                        addProperty("id", id)
                        addProperty("x", box.centerX + start.first + (end.first - start.first) * progress)
                        addProperty("y", box.centerY + start.second + (end.second - start.second) * progress)
                    })
                }
            })
        })
        try {
            send("touchStart", 0.0)
            for (step in 1..10) send("touchMove", step / 10.0)
            send("touchEnd", null)
        } finally {
            devtools.detach()
        }
    }
}
