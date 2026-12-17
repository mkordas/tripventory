package io.tripventory.compose.wrapped

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import io.tripventory.compose.achievements.AccountScopedAchievements
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class WrappedAccountScopeTest {
    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }

    @Test
    fun accountChangeDisposesRememberedConsentAndCancelsOldScreenLoads() = runTest {
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(1)
                return onFrame(testScheduler.currentTime * 1_000_000L)
            }
        }
        val recomposer = Recomposer(coroutineContext + clock)
        val runner = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(NoNodes(), recomposer)
        val account = mutableStateOf("A")
        val results = mutableListOf<String>()
        val entered = mutableListOf<Pair<String, Boolean>>()
        try {
            composition.setContent {
                val id = account.value
                AccountScopedAchievements(id) {
                    val permission = remember { mutableStateOf(false) }
                    val scope = rememberCoroutineScope()
                    LaunchedEffect(Unit) {
                        entered += id to permission.value
                        if (id == "A") permission.value = true
                        // Same coroutine-scope lifetime as the explicit Open Wrapped action.
                        scope.launch {
                            delay(if (id == "A") 1000 else 10)
                            results += id
                        }
                    }
                }
            }
            runCurrent()
            assertEquals(listOf("A" to false), entered)
            account.value = "B"
            Snapshot.sendApplyNotifications()
            advanceTimeBy(1100)
            runCurrent()
            assertEquals(listOf("A" to false, "B" to false), entered)
            assertEquals(listOf("B"), results)
        } finally {
            composition.dispose()
            recomposer.cancel()
            runner.join()
        }
    }
}
