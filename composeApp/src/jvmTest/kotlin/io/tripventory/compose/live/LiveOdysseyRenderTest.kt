package io.tripventory.compose.live

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.unit.Density
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.PublicLiveMomentDto
import io.tripventory.shared.api.PublicLivePageDto
import io.tripventory.shared.livemoments.LiveMomentKind
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Renders the Live Odyssey page offscreen at the phone and wide sizes, with 100 % and 200 % text, and writes PNGs under
 * `build/live-odyssey/` for review. The assertions only prove that something non-blank is drawn; the design verdict is
 * made on the captures.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class LiveOdysseyRenderTest {
    private fun moment(id: String, kind: LiveMomentKind, place: String, time: String, art: String? = null) =
        PublicLiveMomentDto(id, kind, "live.${kind.name}", null, place, time, null, null, null, null, null, art)

    private val page = PublicLivePageDto(
        linkId = "l", expiresAt = "2026-12-30T10:00:00Z", cursor = "c", notification = "n", generic = "g",
        moments = listOf(
            moment("1", LiveMomentKind.AT_ATTRACTION, "Matterhorn", "14:05", "sight-matterhorn"),
            moment("2", LiveMomentKind.ARRIVED_CITY, "Zermatt", "11:40"),
            moment("3", LiveMomentKind.LANDED, "Zurich Airport (ZRH)", "09:10"),
        ),
    )

    private fun render(name: String, width: Int, height: Int, fontScale: Float, source: LiveOdysseySource) {
        val strings = UiStrings(UiLanguages.supported.first { it.code == "en" })
        val scene = ImageComposeScene(width, height, density = Density(1f, fontScale)) {
            CompositionLocalProvider(LocalUiStrings provides strings) {
                TripventoryTheme {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        LiveOdysseyPage("AbC-123_def456GHI789jklMNO0pqrstuv", source)
                    }
                }
            }
        }
        try {
            repeat(30) { scene.render(it * 50_000_000L) }
            val bytes = scene.render(2_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes
            val dir = File("build/live-odyssey").also { it.mkdirs() }
            File(dir, "$name.png").writeBytes(bytes)
            assertTrue(bytes.size > 4_000, "$name renders content")
        } finally {
            scene.close()
        }
    }

    @Test
    fun rendersEveryStateAtPhoneWideAndLargeText() {
        val ready = LiveOdysseySource { LiveOdysseyResult.Page(page) }
        val gone = LiveOdysseySource { LiveOdysseyResult.Gone }
        render("live-odyssey-phone", 390, 844, 1f, ready)
        render("live-odyssey-phone-200", 390, 844, 2f, ready)
        render("live-odyssey-expired-phone", 390, 844, 1f, gone)
        render("live-odyssey-wide", 1440, 900, 1f, ready)
    }
}
