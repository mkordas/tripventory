package io.tripventory.compose.explore.map

import io.tripventory.shared.explore.GeoBounds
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
        val sources = listOf(syntheticRegionSource(Clock.System.now()) { TileFetchResult.Ok(png) })
        val view = OfflineRegionTarget.View(GeoBounds(south = 46.0, west = 7.0, north = 47.0, east = 8.0), null)
        try {
            for (account in listOf("synthetic-a", "synthetic-b")) withContext(main) {
                val regions = assertNotNull(OfflineRegionsRuntime.forAccount(account, sources))
                assertEquals(regions, OfflineRegionsRuntime.forAccount(account, sources))
                assertTrue(regions.regions.isEmpty())
                regions.start(view)
                withTimeout(20_000) { while (regions.busy) delay(10) }
                assertEquals(OfflineRegionState.READY, regions.regions.single().state)
                assertTrue(files() > 2)
                assertTrue(OfflineStorageProvider.mapRegionsUsed, account)
                OfflineRegionsRuntime.erase()
                assertEquals(0, files())
                assertFalse(OfflineStorageProvider.mapRegionsUsed)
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
