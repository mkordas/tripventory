package io.tripventory.compose.explore.map

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertNull
import kotlin.test.assertNotNull

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ExploreMapTileSmokeTest {
    @BeforeTest fun setup() = registerSkikoComposeImplementation()
    @AfterTest fun cleanup() = clearSkikoComposeImplementation()

    @Test
    fun syntheticGridTracksMarkerThenRevealsAtlas() {
        verifyGrid(width = 720, height = 1280, density = Density(2f))
    }

    @Test
    fun syntheticGridTracksSmallMarkerAtOnePhysicalPixelPerDp() {
        verifyGrid(width = 390, height = 844, density = Density(1f))
    }

    @Test
    fun markerPixelOracleAcceptsNativeAntialiasingAndRejectsBadGeometry() {
        // Independent Skiko raster witnesses, not the marker production painter.
        for (density in listOf(1f, 2f)) for (offset in listOf(0f, .5f)) {
            val center = Offset(32f + offset, 32f + offset)
            fun marker(radiusDp: Float?, displacementDp: Float = 0f, pigment: Color = Color(0xFFCED8DB)): String? {
                val bitmap = ImageBitmap(64, 64)
                val canvas = Canvas(bitmap)
                canvas.drawRect(Rect(0f, 0f, 64f, 64f), Paint().apply { color = Color.Magenta })
                if (radiusDp != null) {
                    val drawnCenter = center + Offset(displacementDp * density, 0f)
                    canvas.drawCircle(drawnCenter, 3.5f * density, Paint().apply {
                        color = Color(0xFF061620)
                        isAntiAlias = true
                    })
                    canvas.drawCircle(drawnCenter, radiusDp * density, Paint().apply {
                        color = pigment
                        isAntiAlias = true
                    })
                }
                return inspectSyntheticGridMarker(bitmap.toPixelMap(), center, density)
            }
            assertNull(marker(2f), "Correct 2dp core at DPR $density center $center")
            assertNotNull(marker(null), "Absent marker")
            assertNotNull(marker(1f), "Undersized core")
            assertNotNull(marker(3f), "Oversized core")
            assertNotNull(marker(2f, displacementDp = 2f), "Displaced marker")
            assertNotNull(marker(2f, pigment = Color.Red), "Wrong pigment")
        }
    }

    private fun verifyGrid(width: Int, height: Int, density: Density) {
        val scene = ImageComposeScene(width, height, density) { OsmBasemapSmokeHost() }
        var time = 0L
        try {
            for (stage in listOf("Grid", "Pan", "Zoom", "Offline", "Denied")) {
                var tags = emptyMap<String, SemanticsNode>()
                for (frame in 1..60) {
                    time += 16_666_667
                    scene.render(time).close()
                    tags = buildMap {
                        fun visit(node: SemanticsNode) {
                            node.config.getOrNull(SemanticsProperties.TestTag)?.let { put(it, node) }
                            node.children.forEach(::visit)
                        }
                        scene.semanticsOwners.forEach { visit(it.unmergedRootSemanticsNode) }
                    }
                    if ("grid-$stage-OK" in tags) break
                }
                assertTrue("grid-$stage-OK" in tags, "$stage: ${tags.keys}")
                assertTrue(("explore-map-attribution" in tags) == (stage != "Denied"))
                if (stage != "Denied") {
                    assertTrue(tags.getValue("grid-next").config[SemanticsActions.OnClick].action?.invoke() == true)
                }
            }
        } finally {
            scene.close()
        }
    }
}
