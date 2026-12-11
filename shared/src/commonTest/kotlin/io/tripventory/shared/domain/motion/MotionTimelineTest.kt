package io.tripventory.shared.domain.motion

import io.tripventory.shared.domain.motion.MotionFixtures.script
import io.tripventory.shared.domain.motion.MotionFixtures.scene
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MotionTimelineTest {
    @Test
    fun cutsAreHalfOpenAndContiguous() {
        val t = MotionTimelineCompiler.compile(script(scene("a", 150), scene("b", 150)))
        assertEquals(300, t.totalFrames)
        assertEquals(listOf("a"), t.activeAt(149).map { it.timelineScene.scene.id })
        assertEquals(listOf("b"), t.activeAt(150).map { it.timelineScene.scene.id })
        assertEquals(0, t.activeAt(150).single().localFrame)
        assertTrue(t.activeAt(-1).isEmpty() && t.activeAt(300).isEmpty())
    }

    @Test
    fun fadeOverlapShortensTotalAndCrossfadesOpacity() {
        val t = MotionTimelineCompiler.compile(script(scene("a", 150), scene("b", 150, fade = 20), scene("c", 150)))
        assertEquals(430, t.totalFrames)
        assertEquals(130, t.scenes[1].startFrame)
        assertEquals(listOf("a", "b"), t.activeAt(130).map { it.timelineScene.scene.id })
        assertEquals(listOf("a"), t.activeAt(129).map { it.timelineScene.scene.id })
        assertEquals(listOf("b"), t.activeAt(150).map { it.timelineScene.scene.id })
        val mid = t.activeAt(139)
        val sum = mid.sumOf { it.opacityPermille }
        assertEquals(1000, sum, "crossfade opacities must add to full")
        assertEquals(1000, t.activeAt(100).single().opacityPermille)
    }

    @Test
    fun totalFramesAgreesWithCompilerForAnyFadePattern() {
        val rnd = kotlin.random.Random(99)
        repeat(300) {
            val n = 1 + rnd.nextInt(12)
            val scenes = (0 until n).map { i ->
                val fade = if (i > 0 && rnd.nextBoolean()) 1 + rnd.nextInt(15) else 0
                scene("s$i", 60 + rnd.nextInt(300), fade)
            }
            val s = script(*scenes.toTypedArray())
            val t = MotionTimelineCompiler.compile(s)
            assertEquals(MotionTimelineCompiler.totalFrames(s.scenes), t.totalFrames)
            // every frame has 1 or 2 active scenes; contiguous coverage, no gaps
            for (f in 0 until t.totalFrames step 7) assertTrue(t.activeAt(f).size in 1..2, "frame $f")
            assertEquals(1, t.activeAt(t.totalFrames - 1).size)
        }
    }

    @Test
    fun evaluationIsSeekOrderIndependent() {
        val t = MotionTimelineCompiler.compile(script(scene("a", 150), scene("b", 150, fade = 30), scene("c", 150)))
        val forward = (0 until t.totalFrames).map { t.activeAt(it) }
        val reverse = (t.totalFrames - 1 downTo 0).map { t.activeAt(it) }.reversed()
        assertEquals(forward, reverse)
    }

    @Test
    fun easingIsFixedPointMonotonicAndAnchored() {
        for (e in MotionEasing.entries) {
            assertEquals(0, MotionEasingMath.ease(e, 0, 100))
            assertEquals(1000, MotionEasingMath.ease(e, 100, 100))
            var prev = -1
            for (i in 0..100) { val v = MotionEasingMath.ease(e, i, 100); assertTrue(v >= prev); prev = v }
        }
        assertEquals(500, MotionEasingMath.ease(MotionEasing.EASE_IN_OUT_CUBIC, 50, 100))
        assertEquals(32, MotionEasingMath.ease(MotionEasing.EASE_IN_OUT_CUBIC, 20, 100))
        assertEquals(1000, MotionEasingMath.ease(MotionEasing.LINEAR, 500, 100)) // clamped
    }

    @Test
    fun seededRandomIsStableAndOrderIndependent() {
        val a = MotionRandom(42)
        assertEquals(listOf(a.nextLong(), a.nextLong()), MotionRandom(42).let { listOf(it.nextLong(), it.nextLong()) })
        val p1 = MotionParticles.generate(42, "set", 20, 150)
        val p2 = MotionParticles.generate(42, "set", 20, 150)
        assertEquals(p1, p2)
        assertEquals(p1[7], MotionParticles.generate(42, "set", 20, 150)[7])
        assertTrue(p1.all { it.xPermille in 0..1000 && it.yPermille in 0..1000 && it.startFrame + it.lifeFrames <= 150 })
        assertTrue(p1 != MotionParticles.generate(43, "set", 20, 150))
        assertTrue(p1 != MotionParticles.generate(42, "other", 20, 150))
        assertTrue(MotionParticles.generate(5, "x", 30, 20).all { it.startFrame + it.lifeFrames <= 20 })
        assertEquals(MotionLimits.MAX_PARTICLES, MotionParticles.generate(1, "x", 10_000, 100).size)
    }
}
