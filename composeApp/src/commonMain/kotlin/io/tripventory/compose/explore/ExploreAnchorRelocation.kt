package io.tripventory.compose.explore

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A gesture takes ownership even while a deep-link relocation is already animating. */
internal suspend fun settleExploreAnchor(interrupted: Flow<Boolean>, relocate: suspend () -> Unit) = coroutineScope {
    val relocation = launch { relocate() }
    val interrupt = launch {
        interrupted.first { it }
        relocation.cancel()
    }
    try {
        relocation.join()
    } finally {
        interrupt.cancel()
    }
}
