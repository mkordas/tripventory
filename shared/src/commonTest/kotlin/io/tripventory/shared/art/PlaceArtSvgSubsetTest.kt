package io.tripventory.shared.art

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PlaceArtSvgSubsetTest {
    private val validSvg = """
        <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96" data-accents="terracotta,gold">
          <g id="backdrop">
            <circle cx="48" cy="48" r="40" class="t-light" />
          </g>
          <g id="subject">
            <path d="M20 80 L48 12 L76 80 Z" class="t-ink" />
          </g>
          <g id="detail">
            <rect x="40" y="54" width="16" height="26" rx="2" class="t-paper" />
            <line x1="36" y1="44" x2="60" y2="44" class="t-shade" fill="none" stroke-width="1.5" />
          </g>
          <g id="accent">
            <ellipse cx="48" cy="28" rx="4" ry="3" class="t-a1" />
            <polyline points="28,76 48,70 68,76" class="t-a2" fill="none" stroke-width="2" />
            <polygon points="46,12 48,6 50,12" class="fill-t-a2 stroke-t-ink" stroke-width="1.5" />
          </g>
        </svg>
    """.trimIndent()

    @Test
    fun parsesValidSubsetWithAllLayersAndBasicShapes() {
        val drawing = PlaceArtSvgSubset.parse("sight-test", validSvg)
        assertEquals("sight-test", drawing.artKey)
        assertEquals(PlaceArtAccentHue.TERRACOTTA, drawing.accent1)
        assertEquals(PlaceArtAccentHue.GOLD, drawing.accent2)
        assertEquals(
            listOf(PlaceArtLayerId.BACKDROP, PlaceArtLayerId.SUBJECT, PlaceArtLayerId.DETAIL, PlaceArtLayerId.ACCENT),
            drawing.layers.map { it.id }
        )
        assertEquals(7, drawing.pathCount)
        assertTrue(drawing.commandCount > 15)
        val polyShape = drawing.layer(PlaceArtLayerId.ACCENT)!!.shapes.last()
        assertEquals(PlaceArtToken.ACCENT_2, polyShape.fill)
        assertEquals(PlaceArtToken.INK, polyShape.stroke)
        assertEquals(PlaceArtStrokeWidth.THIN, polyShape.strokeWidth)
    }

    @Test
    fun parsesRelativeCommandsSmoothCurvesAndArcs() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96">
              <g id="subject">
                <path d="M16 70 h12 v-20 c4 -10 16 -10 20 0 s16 10 20 0 q4 -8 8 0 t8 0 a8 8 0 0 1 -8 8 z" class="t-ink" />
              </g>
            </svg>
        """.trimIndent()
        val drawing = PlaceArtSvgSubset.parse("sight-curves", svg)
        val cmds = drawing.layer(PlaceArtLayerId.SUBJECT)!!.shapes.single().commands
        assertTrue(cmds.any { it is PlaceArtCommand.CubicTo })
        assertTrue(cmds.any { it is PlaceArtCommand.QuadTo })
        assertEquals(PlaceArtCommand.Close, cmds.last())
    }

    @Test
    fun rejectsWrongOrMissingViewBox() {
        val err = assertFailsWith<PlaceArtParseException> {
            PlaceArtSvgSubset.parse("bad-vb", """<svg viewBox="0 0 24 24"><g id="subject"><rect x="2" y="2" width="10" height="10" class="t-ink"/></g></svg>""")
        }
        assertTrue(err.message!!.contains("viewBox=\"0 0 96 96\""), err.message)
    }

    @Test
    fun rejectsOutOfOrderAndDuplicateLayers() {
        val outOfOrder = """
            <svg viewBox="0 0 96 96">
              <g id="subject"><rect x="10" y="10" width="20" height="20" class="t-ink"/></g>
              <g id="backdrop"><circle cx="48" cy="48" r="30" class="t-light"/></g>
            </svg>
        """.trimIndent()
        val err = assertFailsWith<PlaceArtParseException> { PlaceArtSvgSubset.parse("bad-order", outOfOrder) }
        assertTrue(err.message!!.contains("out of order"), err.message)

        val missingSubject = """
            <svg viewBox="0 0 96 96">
              <g id="backdrop"><circle cx="48" cy="48" r="30" class="t-light"/></g>
            </svg>
        """.trimIndent()
        val err2 = assertFailsWith<PlaceArtParseException> { PlaceArtSvgSubset.parse("no-subject", missingSubject) }
        assertTrue(err2.message!!.contains("subject"), err2.message)
    }

    @Test
    fun rejectsRawColoursAndInvalidStrokeWidths() {
        val rawFill = """<svg viewBox="0 0 96 96"><g id="subject"><rect x="10" y="10" width="20" height="20" class="t-ink" fill="#123456"/></g></svg>"""
        assertTrue(assertFailsWith<PlaceArtParseException> { PlaceArtSvgSubset.parse("raw-fill", rawFill) }.message!!.contains("Raw fill"))

        val rawStroke = """<svg viewBox="0 0 96 96"><g id="subject"><line x1="10" y1="10" x2="80" y2="80" class="t-ink" stroke="red" stroke-width="2"/></g></svg>"""
        assertTrue(assertFailsWith<PlaceArtParseException> { PlaceArtSvgSubset.parse("raw-stroke", rawStroke) }.message!!.contains("Raw stroke"))

        val badWidth = """<svg viewBox="0 0 96 96"><g id="subject"><line x1="10" y1="10" x2="80" y2="80" class="t-ink" fill="none" stroke-width="2.5"/></g></svg>"""
        assertTrue(assertFailsWith<PlaceArtParseException> { PlaceArtSvgSubset.parse("bad-sw", badWidth) }.message!!.contains("1.5, 2, 3"))
    }

    @Test
    fun rejectsDisallowedElementsAttributesAndExternalRefs() {
        val cases = listOf(
            """<svg viewBox="0 0 96 96"><defs><linearGradient id="g"/></defs><g id="subject"><rect x="1" y="1" width="10" height="10" class="t-ink"/></g></svg>""",
            """<svg viewBox="0 0 96 96"><g id="subject"><text x="10" y="10" class="t-ink">Hi</text></g></svg>""",
            """<svg viewBox="0 0 96 96"><g id="subject"><image x="0" y="0" width="10" height="10"/></g></svg>""",
            """<svg viewBox="0 0 96 96"><g id="subject"><script>alert(1)</script></g></svg>""",
            """<svg viewBox="0 0 96 96"><g id="subject"><rect x="10" y="10" width="20" height="20" class="t-ink" style="fill:red"/></g></svg>""",
            """<svg viewBox="0 0 96 96"><g id="subject"><rect x="10" y="10" width="20" height="20" class="t-ink" transform="rotate(10)"/></g></svg>""",
            """<!DOCTYPE svg><svg viewBox="0 0 96 96"><g id="subject"><rect x="10" y="10" width="20" height="20" class="t-ink"/></g></svg>"""
        )
        for ((idx, svg) in cases.withIndex()) {
            assertFailsWith<PlaceArtParseException>("Case $idx should fail") {
                PlaceArtSvgSubset.parse("bad-$idx", svg)
            }
        }
    }

    @Test
    fun rejectsOversizedSourcePathBudgetAndCommandBudget() {
        val hugeComment = "a".repeat(6200)
        val oversized = """<svg viewBox="0 0 96 96"><!--$hugeComment--><g id="subject"><rect x="10" y="10" width="20" height="20" class="t-ink"/></g></svg>"""
        assertTrue(assertFailsWith<PlaceArtParseException> { PlaceArtSvgSubset.parse("huge", oversized) }.message!!.contains("exceeding limit"))

        val manyRects = buildString {
            append("<svg viewBox=\"0 0 96 96\"><g id=\"subject\">")
            repeat(61) { append("<rect x=\"1\" y=\"1\" width=\"2\" height=\"2\" class=\"t-ink\"/>") }
            append("</g></svg>")
        }
        assertTrue(assertFailsWith<PlaceArtParseException> { PlaceArtSvgSubset.parse("many-paths", manyRects) }.message!!.contains("path budget"))

        val tinyCmdBudget = PlaceArtBudget(maxCommands = 4)
        assertTrue(
            assertFailsWith<PlaceArtParseException> {
                PlaceArtSvgSubset.parse("cmd-budget", validSvg, budget = tinyCmdBudget)
            }.message!!.contains("command budget")
        )
    }

    @Test
    fun rejectsMalformedXmlAndInvalidAccents() {
        assertFailsWith<PlaceArtParseException> {
            PlaceArtSvgSubset.parse("unclosed", """<svg viewBox="0 0 96 96"><g id="subject"><rect x="1" y="1" width="5" height="5" class="t-ink"/></svg>""")
        }
        assertFailsWith<PlaceArtParseException> {
            PlaceArtSvgSubset.parse("bad-accent", """<svg viewBox="0 0 96 96" data-accents="neonpink"><g id="subject"><rect x="1" y="1" width="5" height="5" class="t-ink"/></g></svg>""")
        }
    }

    @Test
    fun parsesAndPacksCanonicalManifestAccents() {
        val expected = listOf("ochre", "terracotta", "crimson", "amber", "olive", "forest", "teal", "cobalt", "slate", "plum", "copper", "ice")
        assertEquals(expected.toSet(), PlaceArtAccentHue.CANONICAL_ATLAS_KEYS)
        for (pair in listOf("amber,forest", "copper,ice")) {
            val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96" data-accents="$pair"><g id="subject"><rect x="10" y="10" width="20" height="20" class="t-ink"/></g></svg>"""
            val parsed = PlaceArtSvgSubset.parse("sight-$pair", svg)
            val pack = PlaceArtPack.write(listOf(parsed))
            val index = PlaceArtPackIndex.decode(pack.indexBytes)
            val decoded = PlaceArtPack.decodeEntry(pack.chunks.single().bytes, index.entryFor(parsed.artKey)!!)
            assertEquals(parsed.accent1, decoded.accent1)
            assertEquals(parsed.accent2, decoded.accent2)
        }
    }
}
