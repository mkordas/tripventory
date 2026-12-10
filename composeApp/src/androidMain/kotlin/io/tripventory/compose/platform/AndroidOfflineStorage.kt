package io.tripventory.compose.platform

import io.tripventory.shared.offline.store.OfflineStorageProvider
import io.tripventory.shared.offline.store.PlatformBlobStorage
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Moves the offline cache from SharedPreferences-sized storage to app-private files. Call once from the host
 * activity before `setContent`; opening only creates a folder, so it is cheap on the main thread.
 */
fun initAndroidOfflineStorage(filesDir: File) {
    PlatformBlobStorage.rootDirectory = filesDir
    runBlocking { OfflineStorageProvider.prepare() }
}
