package io.tripventory.compose.explore.map

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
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
