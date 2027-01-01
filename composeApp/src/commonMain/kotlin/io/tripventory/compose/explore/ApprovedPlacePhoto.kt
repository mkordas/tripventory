package io.tripventory.compose.explore

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.api.FounderIdentity
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.decodeToImageBitmap

private const val PHOTO_PATH = "files/place-photos/"
private const val MAX_PHOTO_BYTES = 160 * 1024
private const val MAX_PHOTO_DIMENSION = 768
private val hashPattern = Regex("[0-9a-f]{64}")
private val idPattern = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
private val licenseLinks = mapOf(
    "CC0" to "https://creativecommons.org/publicdomain/zero/1.0/",
    "Public domain" to "https://creativecommons.org/publicdomain/mark/1.0/",
    "CC BY 4.0" to "https://creativecommons.org/licenses/by/4.0/",
    "CC BY-SA 4.0" to "https://creativecommons.org/licenses/by-sa/4.0/",
    "CC BY 3.0" to "https://creativecommons.org/licenses/by/3.0/",
    "CC BY-SA 3.0" to "https://creativecommons.org/licenses/by-sa/3.0/",
    "CC BY 2.0" to "https://creativecommons.org/licenses/by/2.0/",
    "CC BY-SA 2.0" to "https://creativecommons.org/licenses/by-sa/2.0/",
)

/** The founder's own photographs, released by him for Tripventory (TV-1301). They name their author and never another source. */
private const val OWN_LICENSE = "© Michał Kordas"

internal data class ApprovedPlacePhoto(
    val entityId: String,
    val hash: String,
    val creator: String,
    val license: String,
    val licenseUrl: String,
    val sourceUrl: String,
    val changes: String,
    val reviewReference: String,
)

internal fun parseApprovedPlacePhotos(manifest: String): Map<String, ApprovedPlacePhoto> {
    val lines = manifest.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "entity_id\tsha256\tcreator\tlicense\tlicense_url\tsource_url\tchanges\treview_reference")
    require(lines.size <= 65)
    val entries = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 8 && f.all { it.isNotBlank() && it.length <= 2048 })
        require(idPattern.matches(f[0]) && hashPattern.matches(f[1]))
        if (f[3] == OWN_LICENSE) require(f[2] == FounderIdentity.NAME && f[4] == FounderIdentity.INSTAGRAM_URL && f[5] == FounderIdentity.INSTAGRAM_URL)
        else {
            require(licenseLinks[f[3]] == f[4])
            require(f[5].startsWith("https://commons.wikimedia.org/wiki/File:") && f[5].none { it.isWhitespace() })
        }
        ApprovedPlacePhoto(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7])
    }
    require(entries.map { it.entityId }.toSet().size == entries.size)
    return entries.associateBy { it.entityId }
}

private data class LoadedPhoto(val metadata: ApprovedPlacePhoto, val bitmap: ImageBitmap)

/**
 * Detail-only fallback: approved, bundled thumbnails; no calls to upstream
 * hosts, photos on map pins or memory exports, or uncapped remote image loading.
 */
@Composable
internal fun ApprovedPlacePhotoFallback(entityId: String, placeName: String) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    val loaded by produceState<LoadedPhoto?>(null, entityId) {
        value = null
        value = try {
            val manifest = readBundledResourceBytes(PHOTO_PATH + "approved.tsv")
            val photo = manifest.takeIf { it.size <= 256 * 1024 }
                ?.let { parseApprovedPlacePhotos(it.decodeToString())[entityId] }
            if (photo == null) null else {
                val bytes = readBundledResourceBytes(PHOTO_PATH + photo.hash + ".jpg")
                if (bytes.size > MAX_PHOTO_BYTES) null else {
                    val bitmap = bytes.decodeToImageBitmap()
                    if (bitmap.width !in 1..MAX_PHOTO_DIMENSION || bitmap.height !in 1..MAX_PHOTO_DIMENSION) null
                    else LoadedPhoto(photo, bitmap)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    // A previous entity's asynchronous load must never be shown under a new entity.
    val photo = loaded?.takeIf { it.metadata.entityId == entityId } ?: return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Image(
            bitmap = photo.bitmap,
            contentDescription = placeName,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().sizeIn(maxWidth = 640.dp).heightIn(max = 240.dp)
                .clip(RoundedCornerShape(14.dp)).testTag("approved-place-photo"),
        )
        Text(strings.text(UiTextWorld.SIGHT_PHOTO_CREDIT, photo.metadata.creator, photo.metadata.license, photo.metadata.changes),
            style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { runCatching { uriHandler.openUri(photo.metadata.sourceUrl) } }) {
            Text(strings.text(UiTextWorld.SIGHT_PHOTO_SOURCE))
        }
        if (photo.metadata.license != OWN_LICENSE) TextButton(onClick = { runCatching { uriHandler.openUri(photo.metadata.licenseUrl) } }) {
            Text(photo.metadata.license)
        }
    }
}
