package io.tripventory.compose.motion.export

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.shared.domain.motion.*
import java.io.File
import kotlin.math.log10

internal object MotionPhoneFixture {
    private val fact = MotionFact(
        MotionFactIds.derive("test", "distance"), MotionFactKind.DISTANCE,
        MotionFactScope(MotionFactScopeKind.LIFETIME), MotionFactPrecision.APPROXIMATE,
        MotionFactValue.Measure(12345, "km"), "motion.method.recordedFlightGreatCircle",
        MotionFactProvenance(MotionFactSource.SYNTHETIC, "synthetic-1"), "motion.fact.recordedFlightGreatCircle",
    )
    private val snapshot = MotionFactSnapshot(
        purpose = MotionPurpose.PERSONAL_PRIVATE, locale = "pl", privacy = MotionPrivacyPolicy(), facts = listOf(fact),
    )

    fun request(p: MotionOutputProfile): MotionLocalExportRequest {
        val script = MotionScript(
            1, snapshot.purpose, p.format, snapshot.locale, seed = 1, context = StoryContext(StoryContextKind.LIFETIME),
            privacy = snapshot.privacy, scenes = listOf(
                MotionScene.Hook("hook", 90, headlineKey = "motion.story.hook.lifetime"),
                MotionScene.Stat("beat1", 150, MotionTransition.FADE, 15,
                    headlineKey = "motion.story.lifetime.recordedFlightGreatCircle", factRefs = listOf(fact.id)),
                MotionScene.EndCard("end", 75, headlineKey = "motion.story.end"),
            ),
        )
        val hash = MotionCanonical.hash(script)
        val facts = MotionFactValidator.hash(snapshot)
        val manifest = MotionProjectManifest.hash("test", 2, hash, facts, facts, "utc", "rules", "synthetic-1", p.format)
        val revision = AuthorizedMotionRevision("test", 2, script, hash, facts, facts, "utc", "rules", "synthetic-1",
            manifest, p.format, MotionFactValidator.canonicalJson(snapshot))
        return MotionLocalExportRequest(revision, p, 600, true, "test",
            localExportPin(manifest, "test", true), MotionJobRevision(1, hash))
    }

    fun checkFrames(context: android.content.Context, job: MotionLocalExportRequest, video: File): Double {
        var lowest = Double.POSITIVE_INFINITY
        val p = job.profile
        val source = MotionShareFrames(job, snapshot, TextMeasurer(createFontFamilyResolver(context),
            Density(1f), LayoutDirection.Ltr), FontFamily.Default, 300, false, fullFrame = true)
        val expected = ImageBitmap(p.width, p.height)
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(video.path)
            check(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == null)
            for (n in listOf(0, 157, 599)) {
                source.render(n, expected)
                val decoded = requireNotNull(reader.getFrameAtIndex(n))
                try {
                    check(p.width == decoded.width)
                    check(p.height == decoded.height)
                    val quality = psnr(expected.asAndroidBitmap(), decoded)
                    Log.i("MotionTest", "${p.id} frame=$n PSNR=$quality")
                    check(quality >= 30) { "Frame $n differs from renderer" }
                    lowest = minOf(lowest, quality)
                } finally { decoded.recycle() }
            }
            return lowest
        } finally {
            reader.release()
            expected.asAndroidBitmap().recycle()
        }
    }

    private fun psnr(a: Bitmap, b: Bitmap): Double {
        val left = IntArray(a.width)
        val right = IntArray(a.width)
        var error = 0.0
        for (row in 0 until a.height) {
            a.getPixels(left, 0, a.width, 0, row, a.width, 1)
            b.getPixels(right, 0, a.width, 0, row, a.width, 1)
            for (i in left.indices) for (shift in 0..16 step 8) {
                val d = ((left[i] ushr shift) and 255) - ((right[i] ushr shift) and 255)
                error += d * d
            }
        }
        return 10 * log10(255.0 * 255 * 3 * a.width * a.height / error)
    }
}
