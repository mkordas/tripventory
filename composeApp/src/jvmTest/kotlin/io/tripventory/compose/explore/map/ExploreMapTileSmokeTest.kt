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
        for (density in listOf(1f, 2f)) for (offset in listOf(0f, .25f, .5f, .75f)) {
            val center = Offset(32f + offset, 32f + offset)
            fun marker(radiusDp: Float?, displacementDp: Float = 0f, pigment: Color = Color(0xFFCED8DB), casingDp: Float = 3.5f): String? {
                val bitmap = ImageBitmap(64, 64)
                val control = ImageBitmap(64, 64)
                val canvas = Canvas(bitmap)
                for (target in listOf(canvas, Canvas(control))) {
                    target.drawRect(Rect(0f, 0f, 64f, 64f), Paint().apply { color = Color(0xFF797E91) })
                }
                if (radiusDp != null) {
                    val drawnCenter = center + Offset(displacementDp * density, 0f)
                    canvas.drawCircle(drawnCenter, casingDp * density, Paint().apply {
                        color = Color(0xFF061620)
                        isAntiAlias = true
                    })
                    canvas.drawCircle(drawnCenter, radiusDp * density, Paint().apply {
                        color = pigment
                        isAntiAlias = true
                    })
                }
                return inspectSyntheticGridMarker(bitmap.toPixelMap(), control.toPixelMap(), center, density)
            }
            assertNull(marker(2f), "Correct 2dp core at DPR $density center $center")
            assertNotNull(marker(null), "Absent marker")
            assertNotNull(marker(1f), "Undersized core")
            assertNotNull(marker(3f), "Oversized core")
            assertNotNull(marker(2f, casingDp = 5f), "Oversized casing")
            assertNotNull(marker(2f, displacementDp = 2f), "Displaced marker")
            assertNotNull(marker(2f, pigment = Color.Red), "Wrong pigment")
        }
    }

    @Test
    fun actualDprOneGridCropDoesNotMistakeBackgroundForOversizedCore() {
        // Exact 8×8 rendered pixels from run 52881973839, XML failure, artifact
        // 18297037352 (sha256 8906ad1adddd4851b612436c2a1973494d39fae12a6f3a134ef5ef5f54db1af2).
        // This historical crop did not capture a control; the test reconstructs
        // only its observed exterior, where the 3.5dp disk cannot paint.
        val rows = listOf(
            "ff04f60c,ff797e91,ffc208d4,ff8c0ca0,ff8c0ca0,ffbf08d1,ff797e91,ff04f60c",
            "ff797e91,ff5a2a76,ff061620,ff061620,ff061620,ff061620,ff582a74,ff797e91",
            "ffbf08d1,ff061620,ff49575f,ffaebabe,ffaebabe,ff49575f,ff061620,ffb609c8",
            "ff880c9d,ff061620,ffaebabe,ffced8db,ffced8db,ffaebabe,ff061620,ff880c9d",
            "ff880c9d,ff061620,ffaebabe,ffced8db,ffced8db,ffaebabe,ff061620,ff880c9d",
            "ffb709ca,ff061620,ff49575f,ffaebabe,ffaebabe,ff49575f,ff061620,ffb709ca",
            "ff797e91,ff3b2357,ff061620,ff061620,ff061620,ff061620,ff3b2357,ff797e91",
            "ff04f60c,ff797e91,ffbc08cf,ff8c0ca0,ff8c0ca0,ffb709ca,ff797e91,ff04f60c",
        )
        val frame = ImageBitmap(16, 16)
        val control = ImageBitmap(16, 16)
        val target = Canvas(frame)
        val background = Canvas(control)
        for ((y, row) in rows.withIndex()) for ((x, argb) in row.split(',').withIndex()) {
            val rect = Rect(x + 4f, y + 4f, x + 5f, y + 5f)
            val paint = Paint().apply { color = Color(argb.toLong(16)); isAntiAlias = false }
            target.drawRect(rect, paint)
            background.drawRect(rect, paint)
        }
        // Outside-casing guard cell relative to the center (-4,-4): exact witnessed
        // background is accepted, but independently altered paint is rejected.
        val center = Offset(8f, 8f)
        assertNull(inspectSyntheticGridMarker(frame.toPixelMap(), control.toPixelMap(), center, 1f))
        target.drawRect(Rect(4f, 4f, 5f, 5f), Paint().apply { color = Color(0xFFCED8DB); isAntiAlias = false })
        assertNotNull(inspectSyntheticGridMarker(frame.toPixelMap(), control.toPixelMap(), center, 1f))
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
