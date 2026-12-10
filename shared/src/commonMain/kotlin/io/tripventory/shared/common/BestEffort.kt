package io.tripventory.shared.common

/**
 * Runs a best-effort step whose failure must not reach the caller: cache cleanup after a successful write, or a
 * listener that must not break the others. Non-[Error] failures are dropped; an [Error] (for example OutOfMemoryError)
 * still propagates.
 */
inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (error: Throwable) {
        if (error is Error) throw error
    }
}
