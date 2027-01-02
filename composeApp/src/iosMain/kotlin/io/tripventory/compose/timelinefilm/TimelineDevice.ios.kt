package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import io.tripventory.compose.activeDocumentPickerDelegate
import io.tripventory.compose.topViewController
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeData
import platform.darwin.NSObject
import platform.posix.fclose
import platform.posix.ferror
import platform.posix.fopen
import platform.posix.fread

/** The copy the picker put into the app's temporary folder. It is removed as soon as it has been read. */
@OptIn(ExperimentalForeignApi::class)
private class IosTimelineSource(private val path: String) : TimelineSource {
    override val name = path.substringAfterLast('/')
    override val bytes: Long = (NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0
    override suspend fun read(onPiece: suspend (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(1 shl 18)
        val file = checkNotNull(fopen(path, "rb"))
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val size = buffer.usePinned { fread(it.addressOf(0), 1.convert(), buffer.size.convert(), file) }.toInt()
                if (size == 0) { check(ferror(file) == 0); break }
                onPiece(buffer, size)
                yield()
            }
        } finally {
            fclose(file)
            NSFileManager.defaultManager.removeItemAtPath(path, null)
        }
    }
}

@Composable
internal actual fun rememberTimelineChooser(endings: List<String>, onChosen: (TimelineSource?) -> Unit): () -> Unit {
    val current by rememberUpdatedState(onChosen)
    return remember {
        choose@{
            val callback = current
            if (activeDocumentPickerDelegate != null) return@choose callback(null)
            val presenter = topViewController() ?: return@choose callback(null)
            val picker = UIDocumentPickerViewController(forOpeningContentTypes = endings.mapNotNull { UTType.typeWithFilenameExtension(it) } + UTTypeData, asCopy = true)
            picker.allowsMultipleSelection = false
            val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
                override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                    activeDocumentPickerDelegate = null
                    callback((didPickDocumentsAtURLs.firstOrNull() as? NSURL)?.path?.let(::IosTimelineSource))
                }
                override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                    activeDocumentPickerDelegate = null
                    callback(null)
                }
            }
            activeDocumentPickerDelegate = delegate
            picker.delegate = delegate
            presenter.presentViewController(picker, animated = true, completion = null)
        }
    }
}
