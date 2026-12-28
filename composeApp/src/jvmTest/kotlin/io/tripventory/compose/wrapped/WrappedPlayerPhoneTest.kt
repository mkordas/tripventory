package io.tripventory.compose.wrapped

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.motion.LocalMotionAppInForeground
import io.tripventory.compose.motion.MobileVectorPlaybackSmokeHost
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A phone shows the whole picture and the whole player at once, also with the bars that iOS keeps for itself. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class WrappedPlayerPhoneTest {
    @BeforeTest fun start() = registerSkikoComposeImplementation()
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    @Test
    fun playButtonIsWhollyVisibleUnderThePicture() {
        for ((height, bars) in listOf(844 to (47 to 34), 874 to (62 to 34), 667 to (20 to 0), 640 to (24 to 48))) {
            val scene = ImageComposeScene(390, height, Density(1f)) {
                CompositionLocalProvider(LocalMotionAppInForeground provides true) {
                    Box(Modifier.padding(top = bars.first.dp, bottom = bars.second.dp)) { MobileVectorPlaybackSmokeHost() }
                }
            }
            try {
                fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
                fun find(tag: String) = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.all() }
                    .firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                var time = 0L
                fun frame() { time += 16_666_667; scene.render(time).close(); Thread.sleep(3) }
                var waited = 0
                while (find("motion-play") == null && waited++ < 2_000) frame()
                repeat(20) { frame() }
                for (tag in listOf("motion-preview", "motion-play", "motion-replay")) {
                    val node = checkNotNull(find(tag)) { "$tag is missing" }
                    assertEquals(node.size.height.toFloat(), node.boundsInRoot.height, 1f, "$tag is cut off on a screen $height high")
                }
            } finally {
                scene.close()
            }
        }
    }
}
