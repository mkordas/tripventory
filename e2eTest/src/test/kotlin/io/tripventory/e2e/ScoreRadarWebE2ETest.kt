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
    }

    private fun openRadar(): BoundingBox {
        page.navigate("$webBaseUrl/#/explore/d6347f0c-a9dc-8e1b-dc49-837ce4a3035e")
        radar.waitFor()
        radar.scrollComposeInMainList()
        assertThat(radar).isVisible()
        settledPixels(bounds())
        val box = bounds()
        assertTrue(box.width > 200 && box.height > 180, "Radar lost its footprint: ${box.width} x ${box.height}")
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

    /** The canvas has no DOM state for the pose, so wait for two identical consecutive frames. */
    private fun settledPixels(box: BoundingBox): ByteArray {
        var previous: ByteArray? = null
        var current = ByteArray(0)
        page.waitForCondition {
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            previous = current
            current = page.screenshot(Page.ScreenshotOptions().setClip(box.x, box.y, box.width, box.height))
            current.contentEquals(previous)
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
