package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.art.ArtLod
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.Postmark
import io.tripventory.compose.art.drawPlaceArt
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.art.PlaceArtCommand
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.art.PlaceArtLayerId
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionScene

/** A local COLLECTION_REVEAL variant. A script cannot choose a resource path or supply a stamp. */
internal class PlaceInkInScene(
    private val env: MotionSceneEnvironment,
    private val fact: MotionFact,
    private val drawing: PlaceArtDrawing,
) : MotionSceneContribution {
    override val kind = MotionSceneKind.COLLECTION_REVEAL
    override val capabilities = MotionSceneRegistry.basicCapabilities

    override fun reject(scene: MotionScene): String? =
        if (scene is MotionScene.CollectionReveal && scene.particles == 0 &&
            scene.factRefs == listOf(fact.id) && scene.frames in CollectionRevealScene.MIN_FRAMES..CollectionRevealScene.MAX_FRAMES
        ) null else "Expected one miniature"

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        if (!input.publicNamesAllowed || input.facts.singleOrNull() != fact || reject(input.scene) != null) return
        val title = env.text.resolve(requireNotNull(fact.labelKey), input.locale) ?: return
        val painter = MotionScenePainter(scope, env, input)
        painter.background()
        painter.passportFrame()
        painter.brand()
        val b = painter.bounds
        val h = b.height
        painter.text(title, b.top + h * 0.12f, 104f, 42f, FontWeight.ExtraBold, Color.White, 1,
            floor = b.top + h * 0.28f)
        val side = minOf(b.width * 0.94f, h * 0.68f)
        val left = b.center.x - side / 2
        val top = b.top + h * 0.61f - side / 2
        val progress = (input.progressPermille / 800f).coerceAtMost(1f)
        with(scope) {
            inset(left, top, size.width - left - side, size.height - top - side) {
                drawPlaceArt(
                    drawing.withParallax(4f * progress * (1f - progress)), null, InkState.INKED, ArtLod.PLATE, darkTheme = true,
                    progress = progress, plateBackground = false,
                    postmark = if (input.progressPermille >= 850) Postmark(title) else null,
                )
            }
        }
    }
}

/** Offset the scene's transient input only. The canonical drawing and renderer stay unchanged. */
internal fun PlaceArtDrawing.withParallax(amount: Float): PlaceArtDrawing {
    if (amount == 0f) return this
    return copy(layers = layers.map { layer ->
        val dx = amount * when (layer.id) {
            PlaceArtLayerId.BACKDROP -> -2.5f
            PlaceArtLayerId.SUBJECT, PlaceArtLayerId.DETAIL -> 0.6f
            PlaceArtLayerId.ACCENT -> 1.5f
        }
        val dy = -dx * 0.5f
        layer.copy(shapes = layer.shapes.map { shape ->
            shape.copy(commands = shape.commands.map { command ->
                when (command) {
                    is PlaceArtCommand.MoveTo -> command.copy(x = command.x + dx, y = command.y + dy)
                    is PlaceArtCommand.LineTo -> command.copy(x = command.x + dx, y = command.y + dy)
                    is PlaceArtCommand.QuadTo -> command.copy(
                        cx = command.cx + dx, cy = command.cy + dy, x = command.x + dx, y = command.y + dy,
                    )
                    is PlaceArtCommand.CubicTo -> command.copy(
                        c1x = command.c1x + dx, c1y = command.c1y + dy,
                        c2x = command.c2x + dx, c2y = command.c2y + dy,
                        x = command.x + dx, y = command.y + dy,
                    )
                    PlaceArtCommand.Close -> command
                }
            })
        })
    })
}
