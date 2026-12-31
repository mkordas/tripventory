package io.tripventory.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TripArtworkParityTest {
    @Test
    fun `all bundled trip glyphs match the original XML artwork exactly`() {
        val root = listOf(File("src/commonMain/composeResources/drawable"),
            File("composeApp/src/commonMain/composeResources/drawable")).first { it.isDirectory }
        val namespace = "http://schemas.android.com/apk/res/android"
        val parser = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        val sources = root.listFiles().orEmpty().filter {
            // The decorative 480×116 summit is an existing separately bundled
            // ImageVector, not one of the 24 dp TripArt glyphs.
            it.name.startsWith("trip_") && it.name.endsWith(".xml") && it.name != "trip_summit.xml"
        }.map { it.name.removePrefix("trip_").removeSuffix(".xml") }.toSet()
        assertEquals(sources, TripArt.entries.map { it.sourceName }.toSet())
        for (art in TripArt.entries) {
            val xml = parser.parse(File(root, "trip_${art.sourceName}.xml")).documentElement
            fun Element.attr(name: String) = getAttributeNS(namespace, name)
            val image = art.image
            assertSame(image, art.image, "Glyph should reuse its bundled vector")
            assertEquals(xml.attr("width").removeSuffix("dp").toFloat().dp, image.defaultWidth)
            assertEquals(xml.attr("height").removeSuffix("dp").toFloat().dp, image.defaultHeight)
            assertEquals(xml.attr("viewportWidth").toFloat(), image.viewportWidth)
            assertEquals(xml.attr("viewportHeight").toFloat(), image.viewportHeight)
            assertTrue(xml.attr("tint").isEmpty())
            assertEquals(Color.Unspecified, image.tintColor)
            val layers = xml.getElementsByTagName("path")
            assertEquals(layers.length, image.root.size)
            assertTrue(layers.length > 0)
            for (index in 0 until layers.length) {
                val expected = layers.item(index) as Element
                val path = image.root[index] as VectorPath
                assertEquals(addPathNodes(expected.attr("pathData")), path.pathData)
                val color = expected.attr("strokeColor").removePrefix("#").toLong(16) or 0xFF000000
                assertEquals(SolidColor(Color(color)), path.stroke)
                assertEquals(expected.attr("strokeWidth").toFloat(), path.strokeLineWidth)
                assertEquals("round", expected.attr("strokeLineCap"))
                assertEquals("round", expected.attr("strokeLineJoin"))
                assertEquals(StrokeCap.Round, path.strokeLineCap)
                assertEquals(StrokeJoin.Round, path.strokeLineJoin)
                assertEquals(PathFillType.NonZero, path.pathFillType)
                assertEquals(1f, path.strokeAlpha)
                assertTrue(expected.attr("fillColor").isEmpty())
                assertNull(path.fill)
            }
        }
    }
}
