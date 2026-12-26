package io.tripventory.compose.motion.iosencoder

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionFrameRegistry
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.motion.MotionEasing
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.MotionTimeline
import io.tripventory.shared.domain.motion.TimelineScene

/** Synthetic TV-535 contribution. No project, history, text, authoring or file input. */
internal class WrappedMotionProbe(val frames: Int) {
    val profile = MotionOutputProfile.NATIVE_STORY_9_16
    init {
        require(frames in profile.minFrames..profile.maxFrames)
    }

    private val scene = MotionScene.Hook("probe", frames, easing = MotionEasing.LINEAR, headlineKey = "motion.probe")
    private val timeline = MotionTimeline(listOf(TimelineScene(scene, 0, 0, frames, 0)), frames)
    private val snapshot = MotionFactSnapshot(
        purpose = MotionPurpose.PERSONAL_PRIVATE, locale = "en", privacy = MotionPrivacyPolicy(), facts = emptyList(),
    )
    private val registry = MotionFrameRegistry.of(ProbeBars)
    private val scope = CanvasDrawScope()

    fun render(index: Int, bitmap: ImageBitmap) {
        require(index in 0 until frames)
        val input = MotionFrameInput.of(timeline.activeAt(index).single(), profile.format, "en", 0L, snapshot)
        scope.draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(bitmap.width.toFloat(), bitmap.height.toFloat())) {
            registry.draw(this, input)
        }
    }

    // Large flat interiors survive chroma subsampling. A 12-bit counter detects duplicated or dropped frames.
    private object ProbeBars : MotionSceneContribution {
        override val kind = MotionSceneKind.HOOK
        override val capabilities = setOf(MotionCapability.FORMAT_STORY_9_16)

        override fun draw(scope: DrawScope, input: MotionFrameInput) = with(scope) {
            drawRect(Color(0xFFDC3424))
            drawRect(Color(0xFF1844D8), Offset(0f, size.height * .75f), Size(size.width, size.height * .25f))
            val cell = Size(size.width / 12, size.height / 2)
            repeat(12) { bit ->
                val on = (input.localFrame and (1 shl bit)) != 0
                drawRect(if (on) Color.White else Color.Black, Offset(bit * cell.width, size.height / 4), cell)
            }
        }
    }
}
