package io.tripventory.compose.explore.map

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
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
}
