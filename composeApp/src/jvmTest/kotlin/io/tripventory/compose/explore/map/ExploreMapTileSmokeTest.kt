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
        // As in the app, one thread changes the state of the map. Without it, loads of the atlas and of the live tiles end on many.
        val thread = OneThread()
        val before = mapImages.used
        val scene = ImageComposeScene(720, 1280, Density(2f), coroutineContext = thread) { OsmBasemapSmokeHost() }
        var time = 0L
        try {
            for (stage in listOf("Grid", "Pan", "Zoom", "Offline", "Denied")) {
                var tags = emptyMap<String, SemanticsNode>()
                val end = System.nanoTime() + 30_000_000_000L
                while (System.nanoTime() < end) {
                    thread.run()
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
                    Thread.sleep(2)
                }
                assertTrue("grid-$stage-OK" in tags, "$stage: ${tags.keys}")
                assertTrue(("explore-map-attribution" in tags) == (stage != "Denied"))
                if (stage != "Denied") {
                    assertTrue(tags.getValue("grid-next").config[SemanticsActions.OnClick].action?.invoke() == true)
                }
            }
        } finally {
            scene.close()
            // Loads that were under way end now and give their memory back, as they do in the app.
            val end = System.nanoTime() + 10_000_000_000L
            while (mapImages.used > before && System.nanoTime() < end) {
                thread.run()
                Thread.sleep(2)
            }
        }
        assertTrue(mapImages.used <= before, "A closed map still holds ${mapImages.used - before} bytes of pictures")
    }
}
