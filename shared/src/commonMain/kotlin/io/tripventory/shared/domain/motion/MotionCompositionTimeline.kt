package io.tripventory.shared.domain.motion

data class MotionCompositionFrame(
    val sceneId: String,
    val timing: MotionFrameTiming,
    val background: MotionColor?,
    val nodes: List<MotionFrameNode>,
)

data class MotionFrameNode(
    val id: String,
    val content: MotionNodeContent,
    val bounds: MotionBounds,
    val animation: Map<MotionTrackProperty, MotionSampledValue>,
    val children: List<MotionFrameNode>,
)

sealed interface MotionSampledValue {
    data class Scalar(val amount: Int) : MotionSampledValue
    data class Translation(val offset: MotionPoint) : MotionSampledValue

    /** Leave color-token resolution to the renderer's palette. */
    data class Color(val from: MotionColor, val to: MotionColor, val fractionPermille: Int) : MotionSampledValue
}

internal data class MotionPlacedCompositionScene(
    val scene: MotionCompositionScene,
    val start: Int,
    val end: Int,
    val nodes: List<MotionPlacedNode>,
    val tracks: Map<String, List<MotionTrack>>,
)

class MotionCompositionTimeline internal constructor(
    private val scenes: List<MotionPlacedCompositionScene>,
    val totalFrames: Int,
) {
    fun frameStateAt(frame: Int, reducedMotion: Boolean = false): List<MotionCompositionFrame> {
        if (frame !in 0 until totalFrames) return emptyList()
        return scenes.mapIndexedNotNull { index, placed ->
            val next = scenes.getOrNull(index + 1)
            val time = motionFrameTiming(
                frame, placed.start, placed.end, placed.scene.transitionFrames,
                next?.start, next?.scene?.transitionFrames ?: 0, MotionEasing.LINEAR,
            ) ?: return@mapIndexedNotNull null
            MotionCompositionFrame(
                placed.scene.id,
                time,
                placed.scene.background,
                placed.nodes.mapNotNull { evaluate(it, placed, time.localFrame, reducedMotion) },
            )
        }
    }

    /** Exact scene selection painted by the composition renderer, including reduced-motion hard cuts. */
    fun renderedFramesAt(frame: Int, reducedMotion: Boolean = false): List<MotionCompositionFrame> {
        val active = frameStateAt(frame, reducedMotion)
        if (!reducedMotion || active.size <= 1) return active
        return listOf(active.last { it.timing.opacityPermille >= 500 })
    }

    private fun evaluate(
        placed: MotionPlacedNode,
        scene: MotionPlacedCompositionScene,
        frame: Int,
        reduced: Boolean,
    ): MotionFrameNode? {
        val node = placed.node
        if (frame !in node.startFrame until (node.endFrame ?: scene.scene.frames)) return null
        val animation = buildMap {
            for (track in scene.tracks[node.id].orEmpty()) {
                if (reduced && track.property in spatialTracks) continue
                put(track.property, if (reduced) sampleReduced(track) else sample(track.keyframes, frame))
            }
        }
        return MotionFrameNode(node.id, node.content, placed.bounds, animation, placed.children.mapNotNull { evaluate(it, scene, frame, reduced) })
    }

    private fun sampleReduced(track: MotionTrack): MotionSampledValue = when (track.property) {
        MotionTrackProperty.OPACITY, MotionTrackProperty.REVEAL, MotionTrackProperty.PATH_TRACE,
        MotionTrackProperty.PROGRESS -> MotionSampledValue.Scalar(
            track.keyframes.maxOf { (it.value as MotionTrackValue.Scalar).amount },
        )
        else -> sample(track.keyframes, track.keyframes.last().frame)
    }

    private fun sample(keys: List<MotionKeyframe>, frame: Int): MotionSampledValue {
        val index = keys.binarySearchBy(frame) { it.frame }
        val right = if (index >= 0) index else -index - 1
        val from = keys[(right - 1).coerceIn(keys.indices)]
        val to = keys[right.coerceIn(keys.indices)]
        val progress = if (from.frame == to.frame) 0 else MotionEasingMath.ease(to.easing, frame - from.frame, to.frame - from.frame)
        return when (val value = from.value) {
            is MotionTrackValue.Scalar -> MotionSampledValue.Scalar(interpolate(value.amount, (to.value as MotionTrackValue.Scalar).amount, progress))
            is MotionTrackValue.Point -> {
                val end = (to.value as MotionTrackValue.Point).offset
                MotionSampledValue.Translation(MotionPoint(interpolate(value.offset.x, end.x, progress), interpolate(value.offset.y, end.y, progress)))
            }
            is MotionTrackValue.Color -> MotionSampledValue.Color(value.token, (to.value as MotionTrackValue.Color).token, progress)
        }
    }

    private fun interpolate(start: Int, end: Int, progress: Int): Int = start + ((end - start).toLong() * progress / 1000).toInt()

    private companion object {
        val spatialTracks = setOf(MotionTrackProperty.TRANSLATION, MotionTrackProperty.SCALE, MotionTrackProperty.ROTATION)
    }
}
