package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.tripventory.compose.topViewController
import io.tripventory.shared.domain.timeline.TimelinePhotos
import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSItemProvider
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerConfigurationAssetRepresentationModeCompatible
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.darwin.NSObject
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class)
private fun NSData.start(most: Int): ByteArray {
    val size = minOf(length, most.toULong()).toInt()
    return ByteArray(size).also { out -> if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, size.toULong()) } }
}

/** One photo the person picked. The system picker hands over copies, so the app never asks for the library. */
@OptIn(ExperimentalForeignApi::class)
private class IosTimelinePhoto(private val provider: NSItemProvider) : TimelinePhotoFile {
    private suspend fun data(): NSData = checkNotNull(suspendCancellableCoroutine<NSData?> { wait ->
        provider.loadDataRepresentationForTypeIdentifier("public.image") { data, _ -> if (wait.isActive) wait.resume(data) }
    })

    override suspend fun head(): ByteArray = withContext(Dispatchers.Default) { data().start(256 * 1024) }

    override suspend fun picture(longest: Int): ImageBitmap? = withContext(Dispatchers.Default) {
        val image = UIImage.imageWithData(data()) ?: return@withContext null
        val (w, h) = image.size.useContents { width * image.scale to height * image.scale }
        if (w < 1 || h < 1) return@withContext null
        val scale = (longest / maxOf(w, h)).coerceAtMost(1.0)
        // Drawing it turns the photo upright and leaves its place and time behind.
        UIGraphicsBeginImageContextWithOptions(CGSizeMake(w * scale, h * scale), true, 1.0)
        val upright = try { image.drawInRect(CGRectMake(0.0, 0.0, w * scale, h * scale)); UIGraphicsGetImageFromCurrentImageContext() } finally { UIGraphicsEndImageContext() }
        upright?.let { UIImageJPEGRepresentation(it, 0.95) }?.let { Image.makeFromEncoded(it.start(Int.MAX_VALUE)).toComposeImageBitmap() }
    }
}

/** Kept while the picker is open, because UIKit holds its delegate only weakly. */
private var activePhotoDelegate: NSObject? = null

@Composable
internal actual fun rememberTimelinePhotoChooser(onChosen: (List<TimelinePhotoFile>) -> Unit): (() -> Unit)? {
    val current by rememberUpdatedState(onChosen)
    return remember {
        choose@{
            val callback = current
            if (activePhotoDelegate != null) return@choose callback(emptyList())
            val presenter = topViewController() ?: return@choose callback(emptyList())
            val configuration = PHPickerConfiguration().apply {
                filter = PHPickerFilter.imagesFilter
                selectionLimit = TimelinePhotos.MOST.toLong()
                preferredAssetRepresentationMode = PHPickerConfigurationAssetRepresentationModeCompatible
            }
            val picker = PHPickerViewController(configuration = configuration)
            val delegate = object : NSObject(), PHPickerViewControllerDelegateProtocol {
                override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
                    picker.dismissViewControllerAnimated(true, null)
                    activePhotoDelegate = null
                    callback(didFinishPicking.filterIsInstance<PHPickerResult>().map { IosTimelinePhoto(it.itemProvider) })
                }
            }
            activePhotoDelegate = delegate
            picker.delegate = delegate
            presenter.presentViewController(picker, animated = true, completion = null)
        }
    }
}
