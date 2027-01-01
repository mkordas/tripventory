package io.tripventory.compose.explore.map

import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

/** The process-wide holder on the real file store: whose areas are on disk, and what erasure leaves. */
@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
class OfflineRegionsRuntimeTest {
    @Test
    fun erasureAlsoCoversAnAccountThatSignedInAfterAnEarlierErasure() = runBlocking {
        val directory = Files.createTempDirectory("tv-regions").toFile()
        val previousDirectory = System.getProperty("tripventory.offline.dir")
        val previouslyUsed = OfflineStorageProvider.mapRegionsUsed
        System.setProperty("tripventory.offline.dir", directory.path)
        val main = newSingleThreadContext("regions-main")
        Dispatchers.setMain(main)
        fun files() = File(directory, "tripventory-map-regions").listFiles().orEmpty().size
        val png = ByteArray(33).also { bytes ->
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(bytes)
            bytes[18] = 1
            bytes[22] = 1
        }
        val sources = listOf(syntheticRegionSource(Clock.System.now(), listOf(SyntheticPack("CHE", 6.0, 45.8, 10.5, 47.8) { png })))
        try {
            withContext(main) {
                val account = "synthetic-a"
                val generation = Any()
                OfflineRegionsRuntime.syncAccount(account, generation)
                val first = assertNotNull(OfflineRegionsRuntime.forAccount(account, sources, generation))
                assertEquals(first, OfflineRegionsRuntime.forAccount(account, sources, generation))
                first.start("CHE")
                withTimeout(20_000) { while (first.busy) delay(10) }
                assertEquals(OfflineRegionState.READY, first.regions.single().state)
                assertTrue(files() > 2)
                assertTrue(OfflineStorageProvider.mapRegionsUsed)
                // Same subject, new login: old callback and old decoded map must be fenced.
                val freshGeneration = Any()
                OfflineRegionsRuntime.syncAccount(account, freshGeneration)
                assertTrue(first.closed)
                assertEquals(0, files())
                assertFalse(OfflineStorageProvider.mapRegionsUsed)
                assertNull(OfflineRegionsRuntime.forAccount(account, sources, generation))
                val second = assertNotNull(OfflineRegionsRuntime.forAccount(account, sources, freshGeneration))
                assertTrue(second.regions.isEmpty())
                second.start("CHE")
                withTimeout(20_000) { while (second.busy) delay(10) }
                assertTrue(files() > 2)
                // Account changes independently of opening Explore on the new account.
                OfflineRegionsRuntime.syncAccount("synthetic-b", null)
                assertTrue(second.closed)
                assertEquals(0, files())
                assertFalse(OfflineStorageProvider.mapRegionsUsed)
                assertNull(OfflineRegionsRuntime.forAccount(account, sources, freshGeneration))
                val third = assertNotNull(OfflineRegionsRuntime.forAccount("synthetic-b", sources))
                third.start("CHE")
                withTimeout(20_000) { while (third.busy) delay(10) }
                assertEquals(OfflineRegionState.READY, third.regions.single().state)
                OfflineRegionsRuntime.erase()
                assertEquals(0, files())
                assertFalse(OfflineStorageProvider.mapRegionsUsed)
                assertNull(OfflineRegionsRuntime.forAccount("synthetic-b", sources))
                OfflineRegionsRuntime.syncAccount(null)
            }
        } finally {
            Dispatchers.resetMain()
            main.close()
            OfflineStorageProvider.mapRegionsUsed = previouslyUsed
            if (previousDirectory == null) System.clearProperty("tripventory.offline.dir")
            else System.setProperty("tripventory.offline.dir", previousDirectory)
            directory.deleteRecursively()
        }
    }
}
