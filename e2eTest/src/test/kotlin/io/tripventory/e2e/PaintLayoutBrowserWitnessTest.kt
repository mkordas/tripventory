package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class PaintLayoutBrowserWitnessTest {
    @Test @Tag("smoke")
    fun `layout admits only uniquely visible identity and refuses occlusion`() {
        BrowserSession().use { session ->
            session.browser.newPage().use { page ->
                fun sample(extra: String = "", allowNotice: Boolean = false,
                           targetStyle: String = ""): List<*> {
                    page.setContent("""
                        <div id="main-scroll-list" style="position:absolute;left:0;top:0;width:400px;height:400px"></div>
                        <div id="target" style="position:absolute;left:40px;top:80px;width:100px;height:40px;$targetStyle"></div>
                        $extra
                    """.trimIndent())
                    return page.locator("#target, #other, #main-scroll-list, #offline-copy-notice")
                        .evaluateAll(paintLayoutBrowserExpression, mapOf(
                            "containerId" to "main-scroll-list", "allowSettledNotice" to allowNotice,
                            "nationalParksLayoutWitness" to false, "seasonalOptionLayoutWitness" to false,
                        )) as List<*>
                }
                val normal = sample()
                assertEquals(8, normal.size)
                val hidden = """<div id="main-scroll-list" style="visibility:hidden;width:10px;height:10px"></div>
                    <div id="offline-copy-notice" style="display:none"></div>"""
                assertEquals(normal, sample(hidden))
                assertEquals(listOf("ambiguous target identity"), sample("""<div id="other" style="display:none"></div>"""))
                assertEquals(listOf("ambiguous target identity"), sample("""<div id="target" style="display:none"></div>"""))
                assertEquals(listOf("ambiguous target identity"),
                    sample("""<div id="target" style="width:20px;height:20px"></div>"""))
                assertEquals(listOf("visible layout is missing or ambiguous"),
                    sample(targetStyle = "visibility:hidden"))
                val notice = """<div id="offline-copy-notice" style="position:absolute;left:0;top:0;width:400px;height:30px"></div>"""
                assertEquals(listOf("visible notice is not permitted"), sample(notice))
                assertEquals(12, sample(notice, allowNotice = true).size)
                val covered = notice.replace("height:30px", "height:100px")
                assertEquals(listOf("visible notice overlaps target"), sample(covered, allowNotice = true))
                assertTrue(sample("""<div id="offline-copy-notice" style="display:none"></div>""").size == 8)
            }
        }
    }

    @Test @Tag("smoke")
    fun `post crop frame rejects even subpixel clipping of the latest target`() {
        fun contained(x: Double = 40.0, y: Double = 80.0, width: Double = 100.0,
                      height: Double = 40.0, right: Double = 140.0, bottom: Double = 120.0) =
            paintedTargetFullyFramed(x, y, width, height, 40.0, 40.0, 80.0, right, bottom)
        assertTrue(contained()) // exact full fit
        assertFalse(contained(x = 39.9)) // target shifts across the pane's left edge
        assertFalse(contained(y = 79.9)) // target shifts across the pane's top edge
        assertFalse(contained(right = 139.9)) // viewport/pane narrows
        assertFalse(contained(bottom = 119.9)) // viewport shrinks or bottom dock moves
        assertFalse(contained(height = 39.9)) // no longer satisfies the target height
        assertFalse(contained(width = 0.0))
        assertFalse(contained(height = 0.0))
    }
}
