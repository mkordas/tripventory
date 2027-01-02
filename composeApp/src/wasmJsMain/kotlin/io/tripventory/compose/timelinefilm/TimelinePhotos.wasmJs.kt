package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.tripventory.shared.domain.timeline.TimelinePhotos
import kotlin.js.Promise
import kotlinx.coroutines.await
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray

@JsFun("""(most, onChosen) => {
  const input = document.createElement('input');
  input.type = 'file'; input.accept = 'image/*'; input.multiple = true;
  input.style.position = 'fixed'; input.style.opacity = '0'; input.style.pointerEvents = 'none';
  input.setAttribute('data-testid', 'timeline-photo-files');
  let done = false;
  const finish = (files) => { if (done) return; done = true; input.remove(); onChosen(files); };
  input.addEventListener('change', () => finish(Array.from(input.files || []).slice(0, most)), { once: true });
  input.addEventListener('cancel', () => finish([]), { once: true });
  document.body.appendChild(input); input.click();
}""")
private external fun choosePhotos(most: Int, onChosen: (JsArray<JsAny>) -> Unit)

@JsFun("(f) => f.slice(0, 262144).arrayBuffer()")
private external fun headOf(file: JsAny): Promise<ArrayBuffer>

/** The browser turns the photo upright and makes it smaller, so the full picture never enters the memory of the app. */
@JsFun("""async (file, longest) => {
  try {
    const full = await createImageBitmap(file, { imageOrientation: 'from-image' });
    const k = Math.min(1, longest / Math.max(full.width, full.height));
    const w = Math.max(1, Math.round(full.width * k)), h = Math.max(1, Math.round(full.height * k));
    const canvas = document.createElement('canvas'); canvas.width = w; canvas.height = h;
    const c = canvas.getContext('2d'); c.imageSmoothingQuality = 'high'; c.drawImage(full, 0, 0, w, h); full.close();
    const data = c.getImageData(0, 0, w, h).data.buffer; canvas.width = 0;
    return { w, h, data };
  } catch (e) { return null; }
}""")
private external fun smaller(file: JsAny, longest: Int): Promise<JsAny?>
@JsFun("(r) => r.w") private external fun widthOf(r: JsAny): Int
@JsFun("(r) => r.h") private external fun heightOf(r: JsAny): Int
@JsFun("(r) => r.data") private external fun dataOf(r: JsAny): ArrayBuffer

private class WebTimelinePhoto(private val file: JsAny) : TimelinePhotoFile {
    override suspend fun head(): ByteArray = Int8Array(headOf(file).await<ArrayBuffer>()).toByteArray()
    override suspend fun picture(longest: Int): ImageBitmap? {
        val small = smaller(file, longest).await<JsAny?>() ?: return null
        val w = widthOf(small); val h = heightOf(small)
        return Image.makeRaster(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), Int8Array(dataOf(small)).toByteArray(), w * 4).toComposeImageBitmap()
    }
}

@Composable
internal actual fun rememberTimelinePhotoChooser(onChosen: (List<TimelinePhotoFile>) -> Unit): (() -> Unit)? {
    val current by rememberUpdatedState(onChosen)
    return remember { { val callback = current; choosePhotos(TimelinePhotos.MOST) { files -> callback((0 until files.length).mapNotNull { files[it] }.map(::WebTimelinePhoto)) } } }
}
