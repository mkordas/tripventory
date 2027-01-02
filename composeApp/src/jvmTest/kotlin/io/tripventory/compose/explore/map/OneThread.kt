package io.tripventory.compose.explore.map

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import androidx.compose.ui.ImageComposeScene
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/** Runs effects on the thread of the test, as an app does on its main thread. `ImageComposeScene` by itself goes on wherever a background job ended. */
internal class OneThread : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        waiting.add(block)
    }

    fun run() {
        while (true) (waiting.poll() ?: return).run()
    }

    /**
     * Closes [scene] and runs what was under way to its end, as the thread of the app does after a map closes.
     * Without that, those loads keep their share of [mapImages] and the maps of later tests stay empty.
     */
    fun close(scene: ImageComposeScene, before: Long) {
        scene.close()
        val end = System.nanoTime() + 10_000_000_000L
        do {
            run()
            if (mapImages.used <= before) return
            Thread.sleep(2)
        } while (System.nanoTime() < end)
        error("A closed map still holds ${mapImages.used - before} bytes of pictures")
    }
}
